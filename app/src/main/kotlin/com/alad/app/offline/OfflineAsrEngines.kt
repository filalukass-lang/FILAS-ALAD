package com.alad.app.offline

import android.util.Log
import java.io.Closeable
import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Modifier
import java.util.ArrayDeque
import kotlin.math.sqrt

/**
 * Speech recognizers share the app's PCM16 mono 16 kHz capture format.
 *
 * The sherpa-onnx Android Maven artifact has shipped more than one public
 * configuration surface (Java setters, Java builders and Kotlin wrappers).
 * This adapter binds to the API actually present in the resolved Android AAR.
 */
internal data class AsrUpdate(
    val text: String,
    val isFinal: Boolean
)

internal interface OfflineAsrEngine : Closeable {
    fun accept(pcm16: ByteArray): List<AsrUpdate>
}

private class SherpaOnnxRuntime {
    companion object { private const val PACKAGE = "com.k2fsa.sherpa.onnx" }

    private fun type(name: String): Class<*> = Class.forName("$PACKAGE.$name")

    private fun compatible(parameter: Class<*>, value: Any): Boolean {
        if (parameter.isAssignableFrom(value.javaClass)) return true
        return when (parameter) {
            java.lang.Integer.TYPE -> value is Int
            java.lang.Float.TYPE -> value is Float
            java.lang.Double.TYPE -> value is Double
            java.lang.Long.TYPE -> value is Long
            java.lang.Boolean.TYPE -> value is Boolean
            else -> false
        }
    }

    private fun setterNames(property: String): List<String> {
        val cap = property.replaceFirstChar { it.uppercase() }
        return if (property == "modelConfig") {
            listOf("setModelConfig", "setOnlineModelConfig", "setOfflineModelConfig")
        } else {
            listOf("set$cap")
        }
    }

    private fun applyProperties(target: Any, properties: Map<String, Any>) {
        for ((property, value) in properties) {
            val method = target.javaClass.methods.firstOrNull { candidate ->
                candidate.name in setterNames(property) &&
                    candidate.parameterCount == 1 &&
                    compatible(candidate.parameterTypes[0], value)
            }
            if (method != null) {
                method.invoke(target, value)
                continue
            }
            val field = runCatching {
                target.javaClass.getDeclaredField(property).apply { isAccessible = true }
            }.getOrNull()
            if (field != null && !Modifier.isFinal(field.modifiers) && compatible(field.type, value)) {
                field.set(target, value)
                continue
            }
            throw IllegalStateException(
                "sherpa-onnx ${target.javaClass.simpleName} has no compatible setter for '$property'."
            )
        }
    }

    private fun config(name: String, properties: Map<String, Any>): Any {
        val clazz = type(name)
        val builder = clazz.methods.firstOrNull {
            it.name == "builder" && Modifier.isStatic(it.modifiers) && it.parameterCount == 0
        }?.let { it.invoke(null) }

        if (builder != null) {
            applyProperties(builder, properties)
            val build = builder.javaClass.methods.firstOrNull {
                it.name == "build" && it.parameterCount == 0
            } ?: error("sherpa-onnx $name builder does not expose build().")
            return build.invoke(builder)
        }

        val constructor = clazz.declaredConstructors.firstOrNull { it.parameterCount == 0 }
            ?: throw IllegalStateException(
                "Unsupported sherpa-onnx Android API for $name: no builder() or no-argument constructor."
            )
        constructor.isAccessible = true
        val instance = constructor.newInstance()
        applyProperties(instance, properties)
        return instance
    }

    private fun createRecognizer(name: String, config: Any): Any {
        val clazz = type(name)
        val constructors: Array<Constructor<*>> = clazz.declaredConstructors
        val oneArg = constructors.firstOrNull {
            it.parameterCount == 1 && it.parameterTypes[0].isAssignableFrom(config.javaClass)
        }
        if (oneArg != null) {
            oneArg.isAccessible = true
            return oneArg.newInstance(config)
        }
        // Models imported by the user are stored as ordinary files in app-private storage.
        // A non-null AssetManager makes sherpa-onnx resolve model paths inside APK assets,
        // which cannot find those files. Passing null selects the documented newFromFile path.
        val fileBased = constructors.firstOrNull {
            it.parameterCount == 2 &&
                it.parameterTypes[0].name == "android.content.res.AssetManager" &&
                it.parameterTypes[1].isAssignableFrom(config.javaClass)
        }
        if (fileBased != null) {
            fileBased.isAccessible = true
            return fileBased.newInstance(null, config)
        }
        throw IllegalStateException(
            "Unsupported sherpa-onnx Android API for $name: no compatible constructor for ${config.javaClass.simpleName}."
        )
    }

    private fun call(target: Any, name: String, vararg args: Any): Any? {
        val method = target.javaClass.methods.firstOrNull { candidate ->
            candidate.name == name &&
                candidate.parameterCount == args.size &&
                candidate.parameterTypes.indices.all { compatible(candidate.parameterTypes[it], args[it]) }
        } ?: throw IllegalStateException(
            "sherpa-onnx method ${target.javaClass.simpleName}.$name is unavailable."
        )
        return method.invoke(target, *args)
    }

    private fun callOptional(target: Any, names: List<String>, vararg args: Any): Any? {
        val method = target.javaClass.methods.firstOrNull { candidate ->
            candidate.name in names &&
                candidate.parameterCount == args.size &&
                candidate.parameterTypes.indices.all { compatible(candidate.parameterTypes[it], args[it]) }
        } ?: return null
        return method.invoke(target, *args)
    }

    private fun resultText(result: Any?): String {
        if (result == null) return ""
        val method = result.javaClass.methods.firstOrNull {
            it.name in listOf("getText", "text") && it.parameterCount == 0
        }
        if (method != null) return (method.invoke(result) as? String).orEmpty()
        val field = runCatching {
            result.javaClass.getDeclaredField("text").apply { isAccessible = true }
        }.getOrNull()
        return (field?.get(result) as? String).orEmpty()
    }

    private fun endpointRule(
        mustContainNonSilence: Boolean,
        minTrailingSilence: Float,
        minUtteranceLength: Float
    ): Any {
        val clazz = type("EndpointRule")
        val constructor = clazz.declaredConstructors.firstOrNull { it.parameterCount == 3 }
            ?: error("sherpa-onnx EndpointRule constructor is unavailable.")
        constructor.isAccessible = true
        return constructor.newInstance(
            mustContainNonSilence,
            minTrailingSilence,
            minUtteranceLength
        )
    }

    private fun streamingEndpointConfig(): Any = config(
        "EndpointConfig",
        mapOf(
            // Faster endpointing for short game dialogue; keep a longer rule for
            // natural pauses inside a sentence so we do not split every clause.
            "rule1" to endpointRule(false, 0.85f, 0.0f),
            "rule2" to endpointRule(true, 0.55f, 0.0f),
            "rule3" to endpointRule(false, 0.0f, 20.0f)
        )
    )

    inner class StreamingEnglish(modelDir: File) : Closeable {
        private val transducer = config(
            "OnlineTransducerModelConfig",
            mapOf(
                "encoder" to File(modelDir, "encoder.onnx").absolutePath,
                "decoder" to File(modelDir, "decoder.onnx").absolutePath,
                "joiner" to File(modelDir, "joiner.onnx").absolutePath
            )
        )
        private val model = config(
            "OnlineModelConfig",
            mapOf(
                "transducer" to transducer,
                "tokens" to File(modelDir, "tokens.txt").absolutePath,
                "numThreads" to 2,
                "provider" to "cpu",
                "modelType" to "zipformer"
            )
        )
        private val recognizerConfig = config(
            "OnlineRecognizerConfig",
            mapOf(
                "modelConfig" to model,
                "decodingMethod" to "modified_beam_search",
                "maxActivePaths" to 4,
                "endpointConfig" to streamingEndpointConfig(),
                "enableEndpoint" to true
            )
        )
        private val recognizer = createRecognizer("OnlineRecognizer", recognizerConfig)
        private val stream = callOptional(recognizer, listOf("createStream"), "")
            ?: call(recognizer, "createStream")
            ?: error("Unable to create sherpa-onnx online stream.")

        private var segmentSamples = 0
        private var lastHypothesis = ""

        @Synchronized
        fun accept(pcm16: ByteArray): List<AsrUpdate> {
            if (pcm16.isEmpty()) return emptyList()
            call(stream, "acceptWaveform", pcm16ToFloat(pcm16), SAMPLE_RATE)
            segmentSamples += pcm16.size / 2
            while ((call(recognizer, "isReady", stream) as? Boolean) == true) {
                call(recognizer, "decode", stream)
            }

            val endpointReached = (call(recognizer, "isEndpoint", stream) as? Boolean) == true
            // A hard cap is only a safety net for continuous game audio. Normal turns
            // finish earlier using the short endpoint rules above.
            val segmentLimitReached = segmentSamples >= SAMPLE_RATE * MAX_STREAMING_SEGMENT_SECONDS

            // sherpa-onnx exposes the current streaming hypothesis through getResult().
            // Read it after EVERY input block (100 ms), rather than waiting for an endpoint.
            val currentText = resultText(call(recognizer, "getResult", stream)).trim()
            if (endpointReached || segmentLimitReached) {
                if (segmentLimitReached && !endpointReached) {
                    callOptional(stream, listOf("inputFinished"))
                    while ((call(recognizer, "isReady", stream) as? Boolean) == true) {
                        call(recognizer, "decode", stream)
                    }
                }
                val finalText = resultText(call(recognizer, "getResult", stream)).trim()
                call(recognizer, "reset", stream)
                segmentSamples = 0
                lastHypothesis = ""
                return if (finalText.isNotBlank()) {
                    listOf(AsrUpdate(finalText, isFinal = true))
                } else {
                    emptyList()
                }
            }

            if (currentText.isNotBlank() && currentText != lastHypothesis) {
                lastHypothesis = currentText
                return listOf(AsrUpdate(currentText, isFinal = false))
            }
            return emptyList()
        }

        override fun close() {
            runCatching { callOptional(stream, listOf("release", "close")) }
            runCatching { callOptional(recognizer, listOf("release", "close")) }
        }
    }

    inner class OfflineWhisper(modelDir: File) : Closeable {
        private val whisper = config(
            "OfflineWhisperModelConfig",
            mapOf(
                "encoder" to File(modelDir, "base-encoder.int8.onnx").absolutePath,
                "decoder" to File(modelDir, "base-decoder.int8.onnx").absolutePath,
                "language" to "ru",
                "task" to "transcribe",
                "tailPaddings" to 1000
            )
        )
        private val model = config(
            "OfflineModelConfig",
            mapOf(
                "whisper" to whisper,
                "tokens" to File(modelDir, "base-tokens.txt").absolutePath,
                "numThreads" to 2,
                "provider" to "cpu",
                "modelType" to "whisper"
            )
        )
        private val recognizerConfig = config(
            "OfflineRecognizerConfig",
            mapOf("modelConfig" to model, "decodingMethod" to "greedy_search")
        )
        private val recognizer = createRecognizer("OfflineRecognizer", recognizerConfig)

        fun decode(samples: FloatArray): String {
            val stream = call(recognizer, "createStream")
                ?: error("Could not create Whisper stream.")
            return try {
                call(stream, "acceptWaveform", samples, SAMPLE_RATE)
                call(recognizer, "decode", stream)
                resultText(call(recognizer, "getResult", stream)).trim()
            } finally {
                callOptional(stream, listOf("release", "close"))
            }
        }

        override fun close() {
            runCatching { callOptional(recognizer, listOf("release", "close")) }
        }
    }
}

internal class VoxNexusEnglishAsr(modelDir: File) : OfflineAsrEngine {
    private val engine = SherpaOnnxRuntime().StreamingEnglish(modelDir)
    override fun accept(pcm16: ByteArray): List<AsrUpdate> = engine.accept(pcm16)
    override fun close() = engine.close()
}

internal class WhisperRussianAsr(modelDir: File) : OfflineAsrEngine {
    private val engine = SherpaOnnxRuntime().OfflineWhisper(modelDir)
    private val pendingChunks = ArrayList<FloatArray>()
    private val preRoll = ArrayDeque<FloatArray>()
    private var pendingSamples = 0
    private var silenceSamples = 0

    @Synchronized
    override fun accept(pcm16: ByteArray): List<AsrUpdate> {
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
        pendingChunks += samples
        pendingSamples += samples.size

        val silenceDone = silenceSamples >= (SAMPLE_RATE * TRAILING_SILENCE_SECONDS).toInt()
        val safetyLimit = pendingSamples >= SAMPLE_RATE * MAX_SEGMENT_SECONDS
        if (!silenceDone && !safetyLimit) return emptyList()

        val result = try {
            decodePending()
        } finally {
            // Always reset the segment after a decode attempt. A single native ASR
            // failure must not poison every subsequent utterance with stale audio.
            pendingChunks.clear()
            pendingSamples = 0
            silenceSamples = 0
            preRoll.clear()
        }
        return if (result.isNotBlank()) listOf(AsrUpdate(result, isFinal = true)) else emptyList()
    }

    private fun decodePending(): String {
        if (pendingSamples < SAMPLE_RATE / 2) return ""
        val joined = FloatArray(pendingSamples)
        var offset = 0
        for (chunk in pendingChunks) {
            chunk.copyInto(joined, destinationOffset = offset)
            offset += chunk.size
        }
        val decoded = engine.decode(joined).trim()
        if (decoded.isBlank()) {
            Log.w(TAG, "Whisper Base completed an audio segment without recognized words")
        }
        return decoded
    }

    override fun close() {
        synchronized(this) {
            pendingChunks.clear()
            pendingSamples = 0
            preRoll.clear()
        }
        engine.close()
    }

    companion object {
        private const val TAG = "VOXO-WhisperRU"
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
private const val MAX_STREAMING_SEGMENT_SECONDS = 12
private const val SPEECH_RMS_THRESHOLD = 0.004f
private const val TRAILING_SILENCE_SECONDS = 0.45f
private const val MAX_SEGMENT_SECONDS = 6
private const val PRE_ROLL_CHUNKS = 2
