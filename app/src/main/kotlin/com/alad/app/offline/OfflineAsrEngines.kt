package com.alad.app.offline

import android.util.Log
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineStream
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.Closeable
import java.io.File
import java.util.ArrayDeque
import kotlin.math.sqrt

/**
 * Speech recognizers share the app's PCM16 mono 16 kHz capture format.
 * English uses VoxNexus' streaming Zipformer2 transducer via sherpa-onnx.
 * Russian uses the multilingual Whisper Base INT8 ONNX export via sherpa-onnx.
 *
 * The 2.0.4 Android artifact exposes Java Builder APIs (not the Kotlin data
 * class constructors), so every configuration is built through its Builder.
 */
internal interface OfflineAsrEngine : Closeable {
    fun accept(pcm16: ByteArray): List<String>
}

internal class VoxNexusEnglishAsr(modelDir: File) : OfflineAsrEngine {
    private val featureConfig = FeatureConfig.builder()
        .setSampleRate(SAMPLE_RATE)
        .setFeatureDim(FEATURE_DIM)
        .setDither(0.0f)
        .build()

    private val transducerConfig = OnlineTransducerModelConfig.builder()
        .setEncoder(File(modelDir, "encoder.onnx").absolutePath)
        .setDecoder(File(modelDir, "decoder.onnx").absolutePath)
        .setJoiner(File(modelDir, "joiner.onnx").absolutePath)
        .build()

    private val modelConfig = OnlineModelConfig.builder()
        .setTransducer(transducerConfig)
        .setTokens(File(modelDir, "tokens.txt").absolutePath)
        .setNumThreads(2)
        .setProvider("cpu")
        .setModelType("zipformer2")
        .build()

    private val endpointConfig = EndpointConfig.builder()
        .setRule1(
            EndpointRule.builder()
                .setMustContainNonSilence(false)
                .setMinTrailingSilence(1.0f)
                .setMinUtteranceLength(0.0f)
                .build()
        )
        .setRule2(
            EndpointRule.builder()
                .setMustContainNonSilence(true)
                .setMinTrailingSilence(0.65f)
                .setMinUtteranceLength(0.0f)
                .build()
        )
        .setRule3(
            EndpointRule.builder()
                .setMustContainNonSilence(false)
                .setMinTrailingSilence(0.0f)
                .setMinUtteranceLength(12.0f)
                .build()
        )
        .build()

    private val recognizer = OnlineRecognizer(
        OnlineRecognizerConfig.builder()
            .setFeatureConfig(featureConfig)
            .setOnlineModelConfig(modelConfig)
            .setEndpointConfig(endpointConfig)
            .setEnableEndpoint(true)
            .setDecodingMethod("modified_beam_search")
            .setMaxActivePaths(4)
            .build()
    )
    private val stream: OnlineStream = recognizer.createStream()

    @Synchronized
    override fun accept(pcm16: ByteArray): List<String> {
        if (pcm16.isEmpty()) return emptyList()
        val samples = pcm16ToFloat(pcm16)
        stream.acceptWaveform(samples, SAMPLE_RATE)
        while (recognizer.isReady(stream)) recognizer.decode(stream)

        if (recognizer.isEndpoint(stream)) {
            // Match the sherpa-onnx Android reference demo's endpoint tail flush.
            // This lets the streaming transducer finish its last wordpieces before
            // we read and reset the stream, without adding the full 1.5 s EOF pad
            // on every live utterance.
            stream.acceptWaveform(FloatArray(SAMPLE_RATE * 8 / 10), SAMPLE_RATE)
            while (recognizer.isReady(stream)) recognizer.decode(stream)
            val text = recognizer.getResult(stream).text.trim()
            recognizer.reset(stream)
            return if (text.isNotBlank()) listOf(text) else emptyList()
        }
        return emptyList()
    }

    override fun close() {
        try { stream.release() } catch (_: Exception) {}
        try { recognizer.release() } catch (_: Exception) {}
    }
}

internal class WhisperRussianAsr(modelDir: File) : OfflineAsrEngine {
    private val featureConfig = FeatureConfig.builder()
        .setSampleRate(SAMPLE_RATE)
        .setFeatureDim(FEATURE_DIM)
        .setDither(0.0f)
        .build()

    private val whisperConfig = OfflineWhisperModelConfig.builder()
        .setEncoder(File(modelDir, "base-encoder.int8.onnx").absolutePath)
        .setDecoder(File(modelDir, "base-decoder.int8.onnx").absolutePath)
        .setLanguage("ru")
        .setTask("transcribe")
        .setTailPaddings(1000)
        .build()

    private val modelConfig = OfflineModelConfig.builder()
        .setWhisper(whisperConfig)
        .setTokens(File(modelDir, "base-tokens.txt").absolutePath)
        .setNumThreads(2)
        .setProvider("cpu")
        .setModelType("whisper")
        .build()

    private val recognizer = OfflineRecognizer(
        OfflineRecognizerConfig.builder()
            .setFeatureConfig(featureConfig)
            .setOfflineModelConfig(modelConfig)
            .setDecodingMethod("greedy_search")
            .build()
    )

    // Retain float chunks rather than boxing every sample. Keep 200 ms pre-roll so
    // the first consonant is not lost while the simple energy VAD opens.
    private val pendingChunks = ArrayList<FloatArray>()
    private val preRoll = ArrayDeque<FloatArray>()
    private var pendingSamples = 0
    private var silenceSamples = 0

    @Synchronized
    override fun accept(pcm16: ByteArray): List<String> {
        if (pcm16.isEmpty()) return emptyList()
        val samples = pcm16ToFloat(pcm16)
        val speech = rms(samples) >= SPEECH_RMS_THRESHOLD
        if (speech) silenceSamples = 0 else silenceSamples += samples.size

        if (pendingSamples == 0 && !speech) {
            preRoll.addLast(samples)
            while (preRoll.size > PRE_ROLL_CHUNKS) preRoll.removeFirst()
            return emptyList()
        }
        if (pendingSamples == 0) {
            while (preRoll.isNotEmpty()) {
                val leadIn = preRoll.removeFirst()
                pendingChunks += leadIn
                pendingSamples += leadIn.size
            }
        }
        // Keep trailing silence in the segment for Whisper's acoustic context.
        pendingChunks += samples
        pendingSamples += samples.size

        val longEnoughToFlush = silenceSamples >= (SAMPLE_RATE * TRAILING_SILENCE_SECONDS).toInt()
        val reachedSafetyLimit = pendingSamples >= SAMPLE_RATE * MAX_SEGMENT_SECONDS
        if (!longEnoughToFlush && !reachedSafetyLimit) return emptyList()

        val result = decodePending()
        pendingChunks.clear()
        pendingSamples = 0
        silenceSamples = 0
        preRoll.clear()
        return if (result.isNotBlank()) listOf(result) else emptyList()
    }

    private fun decodePending(): String {
        if (pendingSamples < SAMPLE_RATE / 2) return ""
        val joined = FloatArray(pendingSamples)
        var offset = 0
        for (chunk in pendingChunks) {
            chunk.copyInto(joined, destinationOffset = offset)
            offset += chunk.size
        }
        val stream: OfflineStream = recognizer.createStream()
        return try {
            stream.acceptWaveform(joined, SAMPLE_RATE)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.trim()
        } catch (e: Exception) {
            Log.e(TAG, "Whisper Base inference failed", e)
            ""
        } finally {
            stream.release()
        }
    }

    override fun close() {
        synchronized(this) {
            pendingChunks.clear()
            pendingSamples = 0
            preRoll.clear()
        }
        recognizer.release()
    }

    companion object {
        private const val TAG = "VOXO-WhisperRU"
        private const val SPEECH_RMS_THRESHOLD = 0.008f
        private const val TRAILING_SILENCE_SECONDS = 0.65f
        private const val MAX_SEGMENT_SECONDS = 10
        private const val PRE_ROLL_CHUNKS = 2
    }
}

internal fun pcm16ToFloat(bytes: ByteArray): FloatArray {
    val count = bytes.size / 2
    val output = FloatArray(count)
    var source = 0
    for (i in 0 until count) {
        val sample = (bytes[source].toInt() and 0xff) or (bytes[source + 1].toInt() shl 8)
        output[i] = sample.toShort().toFloat() / 32768.0f
        source += 2
    }
    return output
}

private fun rms(samples: FloatArray): Float {
    if (samples.isEmpty()) return 0f
    var energy = 0.0
    for (sample in samples) energy += sample.toDouble() * sample.toDouble()
    return sqrt(energy / samples.size).toFloat()
}

private const val SAMPLE_RATE = 16000
private const val FEATURE_DIM = 80
