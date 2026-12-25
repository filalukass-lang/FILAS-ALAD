package com.alad.app.offline

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.Closeable
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Offline subtitles only: PCM16 mono/16 kHz -> VoxNexus English ASR / Whisper Russian / Vosk fallback
 * -> selectable VoxNexus MT or EuroLLM -> VOXO subtitle callback.
 * Audio capture callbacks only enqueue frames; ASR and translation never block AudioRecord.
 */
class OfflineSubtitleProcessor(
    context: Context,
    private val sourceLanguage: String,
    private val targetLanguage: String,
    private val onSubtitle: (String) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onError: (Throwable) -> Unit,
    private val onPartialSubtitle: (String) -> Unit = {},
    private val translationEngine: String = "VOXNEXUS",
    contextEnabled: Boolean = true
) : Closeable {
    private val appContext = context.applicationContext
    private val store = OfflineModelStore(appContext)
    // 12 seconds of 100ms PCM frames: enough headroom for CPU-bound Whisper ASR.
    private val queue = ArrayBlockingQueue<ByteArray>(120)
    private val droppedAudioFrames = AtomicLong(0)
    private val processedAudioFrames = AtomicLong(0)
    private val lastAudioFrameNanos = AtomicLong(0)
    @Volatile private var audioInputWatchdogTask: ScheduledFuture<*>? = null
    private val running = AtomicBoolean(false)
    // Bound pending translations so slow native inference cannot grow memory indefinitely.
    private val translatorExecutor = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(2),
        { r -> Thread(r, "VOXO-Offline-Translate").apply { isDaemon = true } },
        { task, executor ->
            if (!executor.isShutdown) {
                val dropped = executor.queue.poll()
                if (executor.queue.offer(task)) {
                    if (dropped != null) {
                        Log.w(TAG, "Translation backlog full; dropped the oldest pending sentence")
                        onStatus("Offline: překladač nestíhá, přeskočil starší repliku a zpracovává novější.")
                    } else {
                        Log.d(TAG, "Translation queue slot became available during rejection handling; kept the new sentence")
                    }
                } else {
                    Log.e(TAG, "Translation queue rejected a sentence")
                    onStatus("Offline: fronta překladů je plná. Zkrať prodlevu nebo zvol rychlejší překladač.")
                }
            }
        }
    )
    // Native inference must never leave either offline translator looking active forever.
    // This watchdog is private to the offline pipeline; the online engine is untouched.
    private val translationWatchdog = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "VOXO-Offline-Translation-Watchdog").apply { isDaemon = true }
    }
    @Volatile private var worker: Thread? = null
    @Volatile private var voskModel: Model? = null
    @Volatile private var recognizer: Recognizer? = null
    @Volatile private var engine: VoxNexusEngine? = null
    @Volatile private var euroLlmEngine: EuroLlmEngine? = null
    @Volatile private var speechEngine: OfflineAsrEngine? = null
    @Volatile private var engineSourceLanguage = ""
    @Volatile private var engineTargetLanguage = ""
    private val contextManager = TranslationContextManager(contextEnabled)
    private val useEuroLlm = translationEngine.equals("EUROLLM", ignoreCase = true)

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
        if (useEuroLlm) {
            check(store.hasEuroLlmModel()) { "Import the EuroLLM 1.7B Q4 GGUF model first." }
        } else {
            check(store.hasTranslationModel()) { "Import the VoxNexus Q4_0 translation model first." }
        }

        try {
            // Prefer the new recognition models. Keep Vosk available for compatibility
            // with users who already imported the earlier ZIP models.
            speechEngine = when {
                sourceLanguage == "en" && store.hasVoxNexusEnglishAsr() ->
                    VoxNexusEnglishAsr(store.englishAsrDir)
                sourceLanguage == "ru" && store.hasWhisperRussianAsr() ->
                    WhisperRussianAsr(store.russianAsrDir)
                store.hasSpeechModel(sourceLanguage) -> null
                else -> error(
                    if (sourceLanguage == "en") {
                        "Import English Zipformer ASR (encoder, decoder, joiner and tokens) or the legacy Vosk English ZIP."
                    } else {
                        "Import Whisper Base Russian (encoder, decoder and tokens) or the legacy Vosk Russian ZIP."
                    }
                )
            }

            if (speechEngine == null) {
                LibVosk.setLogLevel(LogLevel.WARNINGS)
                voskModel = Model(store.speechModel(sourceLanguage).absolutePath)
                recognizer = Recognizer(voskModel, 16000.0f)
            }

            if (useEuroLlm) {
                ensureEuroLlmMemoryHeadroom()
                euroLlmEngine = EuroLlmEngine.open(
                    appContext.applicationInfo.nativeLibraryDir,
                    store.euroLlmModel.absolutePath,
                    threadCount = 2
                )
            } else {
                engine = VoxNexusEngine.open(
                    appContext.applicationInfo.nativeLibraryDir,
                    store.translationModel.absolutePath
                )
                val languages = engine!!.languages
                check(engineSourceLanguage in languages && engineTargetLanguage in languages) {
                    "The imported VoxNexus model is missing the required language pair " +
                        "$engineSourceLanguage → $engineTargetLanguage. Model languages: ${languages.joinToString()}"
                }
            }
        } catch (e: Throwable) {
            speechEngine?.close()
            speechEngine = null
            recognizer?.close()
            recognizer = null
            voskModel?.close()
            voskModel = null
            engine?.close()
            engine = null
            euroLlmEngine?.close()
            euroLlmEngine = null
            throw e
        }
        running.set(true)
        lastAudioFrameNanos.set(System.nanoTime())
        audioInputWatchdogTask = translationWatchdog.scheduleAtFixedRate({
            val silenceMs = TimeUnit.NANOSECONDS.toMillis(
                System.nanoTime() - lastAudioFrameNanos.get()
            )
            if (running.get() &&
                silenceMs >= AUDIO_INPUT_TIMEOUT_SECONDS * 1_000L &&
                translatorExecutor.activeCount == 0
            ) {
                onStatus("Offline: nepřichází zvukový vstup. Zkontroluj zachytávání zvuku, oprávnění mikrofonu a hlasitost reproduktoru.")
            }
        }, AUDIO_INPUT_TIMEOUT_SECONDS, AUDIO_INPUT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        worker = Thread(::processAudio, "VOXO-Offline-ASR").apply { isDaemon = true; start() }
        onStatus("Offline: poslouchám ${sourceLanguage.uppercase()}…")
    }

    /** Non-blocking capture-thread entry point. Returns false if the bounded queue is saturated. */
    fun offer(pcm16: ByteArray): Boolean {
        if (!running.get() || pcm16.isEmpty()) return false
        lastAudioFrameNanos.set(System.nanoTime())
        val accepted = queue.offer(pcm16.copyOf())
        if (!accepted) {
            val drops = droppedAudioFrames.incrementAndGet()
            if (drops == 1L || drops % 20L == 0L) {
                Log.w(TAG, "Offline audio queue full; dropped $drops PCM frames")
                onStatus("Offline: rozpoznávání nestíhá zvuk (${queue.size} čekajících bloků, zahozeno $drops).")
            }
        }
        return accepted
    }

    /**
     * EuroLLM is a 1.7B native model. On a phone that is simultaneously running a game
     * and ASR, attempting to map/load it with low available RAM can trigger Android's
     * low-memory killer and terminate the whole process before Kotlin can catch anything.
     * Refuse the load early with a readable status instead of risking a process death.
     */
    private fun ensureEuroLlmMemoryHeadroom() {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val requiredBytes = store.euroLlmModel.length() + MIN_EUROLLM_EXTRA_RAM_BYTES
        check(!memory.lowMemory && memory.availMem >= requiredBytes) {
            val availableMb = memory.availMem / (1024L * 1024L)
            val requiredMb = requiredBytes / (1024L * 1024L)
            "EuroLLM nebyl spuštěn kvůli ochraně VOXO: telefon má nyní ${availableMb} MB volné RAM, " +
                "ale pro bezpečné načtení modelu potřebuje přibližně ${requiredMb} MB. " +
                "Zavři ostatní aplikace nebo použij VoxNexus."
        }
    }

    private fun processAudio() {
        var consecutiveAsrErrors = 0
        try {
            while (running.get() || queue.isNotEmpty()) {
                val frame = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                val frames = processedAudioFrames.incrementAndGet()
                if (frames % 60L == 0L &&
                    translatorExecutor.activeCount == 0 &&
                    translatorExecutor.queue.isEmpty()
                ) {
                    onStatus(
                        if (queue.isEmpty()) "Offline: poslouchám ${sourceLanguage.uppercase()} a čekám na další repliku…"
                        else "Offline: rozpoznávám řeč (${queue.size} bloků čeká)…"
                    )
                }

                try {
                    val selectedAsr = speechEngine
                    if (selectedAsr != null) {
                        val recognized = selectedAsr.accept(frame)
                        recognized.forEach { text ->
                            val cleaned = text.trim()
                            if (cleaned.isNotBlank()) {
                                Log.i(TAG, "ASR recognized ${cleaned.length} characters: ${cleaned.take(100)}")
                                translate(cleaned)
                            }
                        }
                    } else {
                        val asr = recognizer ?: break
                        if (asr.acceptWaveForm(frame, frame.size)) {
                            val text = JSONObject(asr.result).optString("text").trim()
                            if (text.isNotBlank()) {
                                Log.i(TAG, "Vosk ASR recognized ${text.length} characters")
                                translate(text)
                            }
                        }
                    }
                    consecutiveAsrErrors = 0
                } catch (frameError: Throwable) {
                    consecutiveAsrErrors++
                    Log.e(TAG, "Offline ASR failed on audio frame (consecutive error $consecutiveAsrErrors)", frameError)
                    onStatus("Offline: chyba rozpoznávání řeči ($consecutiveAsrErrors/5). Zpracování se pokouší obnovit…")
                    if (consecutiveAsrErrors >= MAX_CONSECUTIVE_ASR_ERRORS) {
                        throw IllegalStateException(
                            "Offline ASR selhalo ${MAX_CONSECUTIVE_ASR_ERRORS}× po sobě: ${frameError.message}",
                            frameError
                        )
                    }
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
        if (!running.get() || text.isBlank()) return
        val language = if (useEuroLlm) "EuroLLM" else "VoxNexus"
        val queuedAhead = translatorExecutor.queue.size + translatorExecutor.activeCount
        if (queuedAhead > 0) {
            onStatus("Offline: replika čeká na překlad $language (ve frontě $queuedAhead)…")
        } else {
            onStatus("Offline: $language připravuje český překlad…")
        }
        Log.d(TAG, "Queueing $language translation for ${text.length} characters")

        translatorExecutor.execute {
            onStatus("Offline: $language právě překládá do češtiny…")
            val startedAt = System.nanoTime()
            var lastPartial = ""
            val publishPartial: (String) -> Unit = { rawPartial ->
                val partial = contextManager.cleanOutput(rawPartial)
                if (partial.isNotBlank() && partial != lastPartial && running.get()) {
                    // Both native providers report cumulative snapshots. Ignore stale
                    // shorter snapshots so the visible caption can only grow.
                    if (lastPartial.isBlank() || partial.startsWith(lastPartial, ignoreCase = true)) {
                        lastPartial = partial
                        onPartialSubtitle(partial)
                        onStatus("Offline: $language průběžně vytváří české titulky…")
                    }
                }
            }

            try {
                val translated = if (useEuroLlm) {
                    val prompt = contextManager.buildEuroLlmPrompt(text, sourceLanguage)
                    contextManager.cleanOutput(
                        translateWithEuroLlm(prompt, onPartial = publishPartial)
                    )
                } else {
                    val resultText = translateWithVoxNexus(text, publishPartial)
                    contextManager.cleanOutput(resultText).ifBlank { lastPartial }
                }

                val finalText = translated.ifBlank { lastPartial }
                check(finalText.isNotBlank()) {
                    "$language nevrátil žádný český text. Zkontroluj zvolený GGUF model a jeho jazykovou podporu."
                }
                if (running.get()) {
                    contextManager.remember(text, finalText)
                    val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                    Log.i(TAG, "$language translated ${text.length} source characters into ${finalText.length} Czech characters in ${elapsedMs}ms")
                    onSubtitle(finalText)
                    onStatus("Offline: český titulek hotov (${elapsedMs} ms). Poslouchám další repliku…")
                }
            } catch (e: Throwable) {
                if (running.get()) {
                    Log.e(TAG, "$language translation failed", e)
                    if (lastPartial.isNotBlank()) {
                        onSubtitle(lastPartial)
                    }
                    onError(e)
                }
            }
        }
    }

    private fun translateWithVoxNexus(text: String, onPartial: (String) -> Unit): String {
        val activeEngine = engine ?: error("VoxNexus MT is not loaded.")
        val timedOut = AtomicBoolean(false)
        val timeoutTask = translationWatchdog.schedule({
            timedOut.set(true)
            Log.e(TAG, "VoxNexus subtitle inference exceeded ${TRANSLATION_TIMEOUT_SECONDS}s; cancelling native generation")
            activeEngine.cancel()
        }, TRANSLATION_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        try {
            val result = activeEngine.translate(
                text,
                engineSourceLanguage,
                engineTargetLanguage,
                PartialListener { partial ->
                    onPartial(partial)
                    true
                }
            )
            check(!timedOut.get()) {
                "VoxNexus překlad překročil limit ${TRANSLATION_TIMEOUT_SECONDS} sekund a byl zastaven."
            }
            return result.text
        } catch (error: Throwable) {
            if (timedOut.get()) {
                throw IllegalStateException(
                    "VoxNexus překlad překročil limit ${TRANSLATION_TIMEOUT_SECONDS} sekund a byl bezpečně zastaven.",
                    error
                )
            }
            throw error
        } finally {
            timeoutTask.cancel(false)
        }
    }

    private fun translateWithEuroLlm(prompt: String, onPartial: (String) -> Unit): String {
        val activeEngine = euroLlmEngine ?: error("EuroLLM is not loaded.")
        val timedOut = AtomicBoolean(false)
        val timeoutTask = translationWatchdog.schedule({
            timedOut.set(true)
            Log.e(TAG, "EuroLLM subtitle inference exceeded ${TRANSLATION_TIMEOUT_SECONDS}s; cancelling native generation")
            activeEngine.cancel()
        }, TRANSLATION_TIMEOUT_SECONDS, TimeUnit.SECONDS)

        try {
            val result = activeEngine.translate(prompt, EUROLLM_MAX_OUTPUT_TOKENS) { rawPartial ->
                val partial = contextManager.cleanOutput(rawPartial)
                if (partial.isNotBlank() && running.get()) onPartial(partial)
            }
            check(!timedOut.get()) {
                "EuroLLM překlad překročil limit ${TRANSLATION_TIMEOUT_SECONDS} sekund. Zkus kratší repliku nebo ověř model."
            }
            return result
        } catch (error: Throwable) {
            if (timedOut.get()) {
                throw IllegalStateException(
                    "EuroLLM překlad překročil limit ${TRANSLATION_TIMEOUT_SECONDS} sekund a byl bezpečně zastaven.",
                    error
                )
            }
            throw error
        } finally {
            timeoutTask.cancel(false)
        }
    }

    override fun close() {
        running.set(false)
        val activeWorker = worker
        worker = null
        activeWorker?.interrupt()

        // Request cancellation immediately, but never block Service.onStartCommand
        // or the UI thread while native inference is winding down.
        engine?.cancel()
        euroLlmEngine?.cancel()
        audioInputWatchdogTask?.cancel(false)
        audioInputWatchdogTask = null
        translationWatchdog.shutdownNow()
        translatorExecutor.shutdownNow()
        queue.clear()

        Thread({
            var workerStopped = true
            try {
                activeWorker?.join(30_000)
                workerStopped = activeWorker?.isAlive != true
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                workerStopped = false
            }

            val translationsStopped = try {
                translatorExecutor.awaitTermination(30, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }

            if (workerStopped) {
                speechEngine?.close()
                speechEngine = null
                recognizer?.close()
                recognizer = null
                voskModel?.close()
                voskModel = null
            } else {
                // A native ASR decode cannot be freed while its worker is still inside JNI.
                Log.e(TAG, "ASR worker did not stop in time; retaining native ASR handles to avoid use-after-free")
            }

            if (translationsStopped) {
                engine?.close()
                engine = null
                euroLlmEngine?.close()
                euroLlmEngine = null
            } else {
                // Safety first; the OS reclaims remaining handles at process exit.
                Log.e(TAG, "Native translation did not stop in time; retaining its model handles")
            }
            contextManager.clear()
        }, "VOXO-Offline-Cleanup").apply {
            isDaemon = true
            start()
        }
    }

    companion object {
        private const val TAG = "VOXO-Offline"
        private const val EUROLLM_MAX_OUTPUT_TOKENS = 64
        private const val TRANSLATION_TIMEOUT_SECONDS = 60L
        private const val AUDIO_INPUT_TIMEOUT_SECONDS = 5L
        private const val MIN_EUROLLM_EXTRA_RAM_BYTES = 320L * 1024L * 1024L
        private const val MAX_CONSECUTIVE_ASR_ERRORS = 5
    }
}
