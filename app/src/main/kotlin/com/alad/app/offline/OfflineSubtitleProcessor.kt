package com.alad.app.offline

import android.content.Context
import android.util.Log
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline subtitles only: PCM16 mono/16 kHz -> Vosk EN/RU -> VoxNexus MT -> VOXO subtitle callback.
 * Audio capture callbacks only enqueue frames; ASR and translation never block AudioRecord.
 */
class OfflineSubtitleProcessor(
    context: Context,
    private val sourceLanguage: String,
    private val targetLanguage: String,
    private val onSubtitle: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onError: (Throwable) -> Unit
) : Closeable {
    private val appContext = context.applicationContext
    private val store = OfflineModelStore(appContext)
    private val queue = ArrayBlockingQueue<ByteArray>(40)
    private val running = AtomicBoolean(false)
    // Bound pending translations so slow native inference cannot grow memory indefinitely.
    private val translatorExecutor = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(6),
        { r -> Thread(r, "VOXO-Offline-Translate").apply { isDaemon = true } },
        { task, executor ->
            if (!executor.isShutdown) {
                executor.queue.poll()
                Log.w(TAG, "Translation backlog full; dropped the oldest pending sentence")
                executor.execute(task)
            }
        }
    )
    @Volatile private var worker: Thread? = null
    @Volatile private var voskModel: Model? = null
    @Volatile private var recognizer: Recognizer? = null
    @Volatile private var engine: VoxNexusEngine? = null
    @Volatile private var engineSourceLanguage = ""
    @Volatile private var engineTargetLanguage = ""

    fun start() {
        require(sourceLanguage == "en" || sourceLanguage == "ru") {
            "Offline speech recognition currently supports English and Russian."
        }
        require(targetLanguage == "cs") { "VoxNexus offline subtitles are currently configured for Czech output." }
        // VoxNexus does NOT use ISO-639-1 codes ("en", "cs"). Its API requires
        // FLORES codes; passing short codes makes every translation fail.
        engineSourceLanguage = when (sourceLanguage) {
            "en" -> "eng_Latn"
            "ru" -> "rus_Cyrl"
            else -> error("Unsupported offline source language: $sourceLanguage")
        }
        engineTargetLanguage = "ces_Latn"
        check(store.hasSpeechModel(sourceLanguage)) { "Import the Vosk ${sourceLanguage.uppercase()} speech model first." }
        check(store.hasTranslationModel()) { "Import the VoxNexus Q4_0 translation model first." }

        try {
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            voskModel = Model(store.speechModel(sourceLanguage).absolutePath)
            recognizer = Recognizer(voskModel, 16000.0f)
            engine = VoxNexusEngine.open(appContext.applicationInfo.nativeLibraryDir, store.translationModel.absolutePath)
            val languages = engine!!.languages
            check(engineSourceLanguage in languages && engineTargetLanguage in languages) {
                "The imported VoxNexus model is missing the required language pair " +
                    "$engineSourceLanguage → $engineTargetLanguage. Model languages: ${languages.joinToString()}"
            }
        } catch (e: Throwable) {
            recognizer?.close()
            recognizer = null
            voskModel?.close()
            voskModel = null
            engine?.close()
            engine = null
            throw e
        }
        running.set(true)
        worker = Thread(::processAudio, "VOXO-Offline-ASR").apply { isDaemon = true; start() }
        onStatus("Offline subtitles active")
    }

    /** Non-blocking capture-thread entry point. Returns false if the bounded queue is saturated. */
    fun offer(pcm16: ByteArray): Boolean {
        if (!running.get() || pcm16.isEmpty()) return false
        return queue.offer(pcm16.copyOf())
    }

    private fun processAudio() {
        try {
            while (running.get() || queue.isNotEmpty()) {
                val frame = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                val asr = recognizer ?: break
                if (asr.acceptWaveForm(frame, frame.size)) {
                    val text = JSONObject(asr.result).optString("text").trim()
                    if (text.isNotBlank()) translate(text)
                }
            }
            val finalText = recognizer?.finalResult?.let { JSONObject(it).optString("text").trim() }.orEmpty()
            if (finalText.isNotBlank() && running.get()) translate(finalText)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Throwable) {
            if (running.get()) {
                Log.e(TAG, "Offline speech pipeline failed", e)
                onError(e)
            }
        }
    }

    private fun translate(text: String) {
        translatorExecutor.execute {
            try {
                val result = engine?.translate(text, engineSourceLanguage, engineTargetLanguage)
                val translated = result?.text?.trim().orEmpty()
                if (translated.isNotBlank() && running.get()) onSubtitle(translated)
            } catch (e: Throwable) {
                if (running.get()) {
                    Log.e(TAG, "Offline translation failed", e)
                    onError(e)
                }
            }
        }
    }

    override fun close() {
        running.set(false)
        worker?.interrupt()
        worker?.join(1500)
        worker = null
        // Cancel a native inference before releasing its model handle.
        engine?.cancel()
        translatorExecutor.shutdownNow()
        translatorExecutor.awaitTermination(1500, TimeUnit.MILLISECONDS)
        recognizer?.close()
        recognizer = null
        voskModel?.close()
        voskModel = null
        engine?.close()
        engine = null
        queue.clear()
    }

    companion object { private const val TAG = "VOXO-Offline" }
}
