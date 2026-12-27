package com.alad.app.offline

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import java.io.Closeable
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Offline subtitles only: PCM16 mono/16 kHz -> streaming Zipformer English or Whisper Russian
 * -> VoxNexus MT -> VOXO subtitle callback.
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
) : Closeable {
    private class TranslationTask(
        val isPartial: Boolean,
        private val onDiscard: () -> Unit,
        private val action: () -> Unit
    ) : Runnable {
        private val discarded = AtomicBoolean(false)

        override fun run() = action()

        fun discard() {
            if (discarded.compareAndSet(false, true)) onDiscard()
        }
    }

    private val appContext = context.applicationContext
    private val store = OfflineModelStore(appContext)
    // Keep at most ~3 seconds of 100ms audio; live captions must prefer current speech.
    private val queue = ArrayBlockingQueue<ByteArray>(30)
    private val droppedAudioFrames = AtomicLong(0)
    private val processedAudioFrames = AtomicLong(0)
    private val lastAudioFrameNanos = AtomicLong(0)
    @Volatile private var audioInputWatchdogTask: ScheduledFuture<*>? = null
    private val running = AtomicBoolean(false)
    // Keep a small bounded backlog so consecutive finished game lines are not
    // displaced by every new interim hypothesis.
    private val translatorExecutor = ThreadPoolExecutor(
        1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(8),
        { r -> Thread(r, "VOXO-Offline-Translate").apply { isDaemon = true } },
        { task, executor ->
            val incoming = task as? TranslationTask
            if (executor.isShutdown) {
                incoming?.discard()
            } else {
                // Prefer dropping stale interim work. Final sentence tasks are kept
                // ahead of live partials and have their pending counter released if
                // capacity forces an older final to be discarded.
                var queuedPartial = executor.queue.firstOrNull {
                    (it as? TranslationTask)?.isPartial == true
                }
                while (queuedPartial != null && executor.queue.remove(queuedPartial)) {
                    (queuedPartial as? TranslationTask)?.discard()
                    queuedPartial = executor.queue.firstOrNull {
                        (it as? TranslationTask)?.isPartial == true
                    }
                }

                if (incoming?.isPartial == true) {
                    Log.w(TAG, "Offline translation backlog contains final turns; dropped newest interim update")
                    incoming.discard()
                } else {
                    val dropped = executor.queue.poll()
                    (dropped as? TranslationTask)?.discard()
                    if (executor.queue.offer(task)) {
                        if (dropped != null) {
                            Log.w(TAG, "Translation backlog full; discarded the oldest pending final sentence")
                            onStatus("Offline: fronta překladů je plná; starší čekající replika byla přeskočena.")
                        }
                    } else {
                        Log.e(TAG, "Translation queue rejected a final sentence")
                        incoming?.discard()
                        onStatus("Offline: fronta překladů je plná. Zkus chvíli počkat.")
                    }
                }
            }
        }
    )
    // Native inference must never leave the offline translator looking active forever.
    // This watchdog is private to the offline pipeline; the online engine is untouched.
    private val translationWatchdog = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "VOXO-Offline-Translation-Watchdog").apply { isDaemon = true }
    }
    @Volatile private var worker: Thread? = null
    @Volatile private var engine: VoxNexusEngine? = null
    @Volatile private var speechEngine: OfflineAsrEngine? = null
    @Volatile private var engineSourceLanguage = ""
    @Volatile private var engineTargetLanguage = ""
    private val translationRequestSequence = AtomicLong(0L)
    private val partialTranslationSequence = AtomicLong(0L)
    private val activeTranslationRequestId = AtomicLong(0L)
    private val activeTranslationIsPartial = AtomicBoolean(false)
    private val finalTranslationsPending = AtomicLong(0L)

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
        check(store.hasTranslationModel()) {
            "Import the VoxNexus Q4_0 translation model first."
        }
        onStatus("Offline: kontroluji dostupnou paměť telefonu…")
        ensureVoxNexusMemoryHeadroom()

        try {
            onStatus("Offline: načítám rozpoznávání řeči ${sourceLanguage.uppercase()}…")
            // Do not silently fall back to the old Vosk Mini model: it waits for
            // endpoint silence and misses many short game-dialogue turns.
            speechEngine = when {
                sourceLanguage == "en" && store.hasVoxNexusEnglishAsr() ->
                    VoxNexusEnglishAsr(store.englishAsrDir)
                sourceLanguage == "ru" && store.hasWhisperRussianAsr() ->
                    WhisperRussianAsr(store.russianAsrDir)
                else -> error(
                    if (sourceLanguage == "en") {
                        "Import the full English Streaming Zipformer ASR model (4 files, approximately 180 MiB)."
                    } else {
                        "Import Russian Whisper Base (encoder, decoder and tokens) first."
                    }
                )
            }

            onStatus("Offline: rozpoznávání připraveno, načítám VoxNexus MT…")
            engine = VoxNexusEngine.open(
                appContext.applicationInfo.nativeLibraryDir,
                store.translationModel.absolutePath
            )
            val languages = engine!!.languages
            check(engineSourceLanguage in languages && engineTargetLanguage in languages) {
                "The imported VoxNexus model is missing the required language pair " +
                    "$engineSourceLanguage → $engineTargetLanguage. Model languages: ${languages.joinToString()}"
            }
            onStatus("Offline: VoxNexus MT připraven, spouštím živé titulky…")
        } catch (e: Throwable) {
            speechEngine?.close()
            speechEngine = null
            engine?.close()
            engine = null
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
        val frame = pcm16.copyOf()
        var accepted = queue.offer(frame)
        if (!accepted) {
            // Drop the oldest stale frame and keep the newest live audio.
            queue.poll()
            accepted = queue.offer(frame)
            val drops = droppedAudioFrames.incrementAndGet()
            if (drops == 1L || drops % 20L == 0L) {
                Log.w(TAG, "Offline audio queue saturated; dropped $drops stale PCM frames")
                onStatus("Offline: doháním živý zvuk; starší bloky byly přeskočeny ($drops).")
            }
        }
        return accepted
    }

    /**
     * Estimate memory needed by VoxNexus MT + the selected ASR model before native
     * initialization. Android may kill a process on native allocation pressure before
     * Kotlin can catch it, so refuse an obviously unsafe load with a readable status.
     */
    private fun ensureVoxNexusMemoryHeadroom() {
        val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
        val memory = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memory)
        val asrBytes = when {
            sourceLanguage == "en" && store.hasVoxNexusEnglishAsr() ->
                listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt")
                    .sumOf { File(store.englishAsrDir, it).length() }
            sourceLanguage == "ru" && store.hasWhisperRussianAsr() ->
                listOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt")
                    .sumOf { File(store.russianAsrDir, it).length() }
            else -> 0L
        }
        val requiredBytes = store.translationModel.length() + asrBytes + 256L * 1024L * 1024L
        Log.i(TAG, "VoxNexus preflight: available=${memory.availMem / (1024L * 1024L)} MiB, " +
            "model=${store.translationModel.length() / (1024L * 1024L)} MiB, " +
            "ASR=${asrBytes / (1024L * 1024L)} MiB, lowMemory=${memory.lowMemory}")
        check(!memory.lowMemory && memory.availMem >= requiredBytes) {
            val availableMb = memory.availMem / (1024L * 1024L)
            val requiredMb = requiredBytes / (1024L * 1024L)
            "VoxNexus nebyl spuštěn kvůli ochraně VOXO: volná RAM ${availableMb} MB, " +
                "odhad pro překladač, ASR a rezervu ${requiredMb} MB. Zavři náročné aplikace a zkus to znovu."
        }
    }

    private fun processAudio() {
        var consecutiveAsrErrors = 0
        val hypothesisTracker = StreamingHypothesisTracker()
        var lastPartialTranslation = ""
        var lastPartialTranslationNanos = 0L

        try {
            while (running.get() || queue.isNotEmpty()) {
                val frame = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                val frames = processedAudioFrames.incrementAndGet()
                if (frames % 60L == 0L &&
                    translatorExecutor.activeCount == 0 &&
                    translatorExecutor.queue.isEmpty()
                ) {
                    onStatus(
                        if (queue.isEmpty()) "Offline: poslouchám " + sourceLanguage.uppercase() + " a čekám na další repliku…"
                        else "Offline: rozpoznávám řeč (" + queue.size + " bloků čeká)…"
                    )
                }

                try {
                    val selectedAsr = speechEngine ?: error("Offline ASR engine is not initialized.")
                    val updates = selectedAsr.accept(frame)
                    updates.forEach { update ->
                        val cleaned = update.text.trim()
                        if (cleaned.isBlank()) return@forEach

                        if (update.isFinal) {
                            Log.i(TAG, "ASR final ${cleaned.length} characters: ${cleaned.take(120)}")
                            // Final text always wins over interim hypotheses, even if it is
                            // identical to the last partial. It closes the visible subtitle turn.
                            translate(cleaned, isPartialAsr = false)
                            hypothesisTracker.reset()
                            lastPartialTranslation = ""
                            lastPartialTranslationNanos = 0L
                        } else {
                            val stableText = hypothesisTracker.update(cleaned)
                            val stableWordCount = stableText.split(WORD_SEPARATOR).count { it.isNotBlank() }
                            val submittedWordCount =
                                lastPartialTranslation.split(WORD_SEPARATOR).count { it.isNotBlank() }
                            val now = System.nanoTime()
                            val enoughNewWords = lastPartialTranslation.isBlank() ||
                                stableWordCount - submittedWordCount >= PARTIAL_MIN_NEW_WORDS
                            val intervalElapsed = lastPartialTranslationNanos == 0L ||
                                TimeUnit.NANOSECONDS.toMillis(now - lastPartialTranslationNanos) >=
                                PARTIAL_TRANSLATION_INTERVAL_MS
                            val extendsLastRequest = lastPartialTranslation.isBlank() ||
                                stableText.startsWith("$lastPartialTranslation ", ignoreCase = true)

                            if (stableWordCount >= PARTIAL_MIN_WORDS &&
                                enoughNewWords &&
                                intervalElapsed &&
                                extendsLastRequest
                            ) {
                                Log.d(TAG, "ASR stable interim ${stableText.length} characters")
                                lastPartialTranslation = stableText
                                lastPartialTranslationNanos = now
                                translate(stableText, isPartialAsr = true)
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
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Throwable) {
            if (running.get()) {
                Log.e(TAG, "Offline speech pipeline failed", e)
                onError(e)
            }
        }
    }

    private fun translate(text: String, isPartialAsr: Boolean) {
        if (!running.get() || text.isBlank()) return
        // Final turns are never invalidated by a later utterance. While any final
        // translation is queued or running, suppress new interim MT requests.
        if (isPartialAsr && finalTranslationsPending.get() > 0L) return

        val requestId = translationRequestSequence.incrementAndGet()
        val partialRequestId = partialTranslationSequence.incrementAndGet()
        if (!isPartialAsr) finalTranslationsPending.incrementAndGet()

        // A final turn or a newer interim supersedes an in-flight interim translation.
        // Never cancel an already-final sentence; final jobs are processed in order.
        if (activeTranslationIsPartial.get()) {
            engine?.cancel()
        }

        val language = "VoxNexus"
        val queuedAhead = translatorExecutor.queue.size + translatorExecutor.activeCount
        if (queuedAhead > 0) {
            onStatus("Offline: replika čeká na překlad $language (ve frontě $queuedAhead)…")
        } else {
            onStatus("Offline: $language připravuje český překlad…")
        }
        Log.d(TAG, "Queueing $language translation #$requestId for ${text.length} characters (partial=$isPartialAsr)")

        translatorExecutor.execute(
            TranslationTask(
                isPartial = isPartialAsr,
                onDiscard = {
                    if (!isPartialAsr) finalTranslationsPending.decrementAndGet()
                }
            ) {
            if (!running.get()) {
                if (!isPartialAsr) finalTranslationsPending.decrementAndGet()
                return@TranslationTask
            }
            if (isPartialAsr && (
                partialRequestId != partialTranslationSequence.get() ||
                    finalTranslationsPending.get() > 0L
            )) return@TranslationTask

            if (isPartialAsr) {
                activeTranslationRequestId.set(requestId)
                activeTranslationIsPartial.set(true)
            } else {
                activeTranslationIsPartial.set(false)
            }
            onStatus("Offline: $language právě překládá do češtiny…")
            val startedAt = System.nanoTime()
            var lastPartial = ""
            val publishPartial: (String) -> Unit = { rawPartial ->
                val partial = OfflineTranslationTextCleaner.cleanOutput(rawPartial)
                val requestIsCurrent = !isPartialAsr || (
                    partialRequestId == partialTranslationSequence.get() &&
                        finalTranslationsPending.get() == 0L
                )
                if (requestIsCurrent && partial.isNotBlank() &&
                    partial != lastPartial && running.get()
                ) {
                    // VoxNexus reports cumulative snapshots. Ignore stale
                    // shorter snapshots so the visible caption can only grow.
                    if (lastPartial.isBlank() || partial.startsWith(lastPartial, ignoreCase = true)) {
                        lastPartial = partial
                        onPartialSubtitle(partial)
                        onStatus("Offline: $language průběžně vytváří české titulky…")
                    }
                }
            }

            try {
                val resultText = translateWithVoxNexus(text, publishPartial)
                val translated = OfflineTranslationTextCleaner.cleanOutput(resultText).ifBlank { lastPartial }
                val finalText = translated.ifBlank { lastPartial }
                check(finalText.isNotBlank()) {
                    "$language nevrátil žádný český text. Zkontroluj zvolený GGUF model a jeho jazykovou podporu."
                }
                val requestIsCurrent = !isPartialAsr || (
                    partialRequestId == partialTranslationSequence.get() &&
                        finalTranslationsPending.get() == 0L
                )
                if (running.get() && requestIsCurrent) {
                    val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                    Log.i(TAG, "$language translated ${text.length} source characters into ${finalText.length} Czech characters in ${elapsedMs}ms (partial=$isPartialAsr)")
                    if (isPartialAsr) onPartialSubtitle(finalText) else onSubtitle(finalText)
                    onStatus(
                        if (isPartialAsr) "Offline: průběžný český titulek aktualizován (${elapsedMs} ms)…"
                        else "Offline: český titulek hotov (${elapsedMs} ms). Poslouchám další repliku…"
                    )
                }
            } catch (e: Throwable) {
                val requestIsCurrent = !isPartialAsr || (
                    partialRequestId == partialTranslationSequence.get() &&
                        finalTranslationsPending.get() == 0L
                )
                if (running.get() && requestIsCurrent) {
                    Log.e(TAG, "$language translation failed", e)
                    if (lastPartial.isNotBlank()) {
                        onPartialSubtitle(lastPartial)
                    }
                    onError(e)
                }
            } finally {
                if (isPartialAsr && activeTranslationRequestId.get() == requestId) {
                    activeTranslationIsPartial.set(false)
                    activeTranslationRequestId.set(0L)
                }
                if (!isPartialAsr) {
                    finalTranslationsPending.decrementAndGet()
                }
            }
        })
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

    override fun close() {
        running.set(false)
        val activeWorker = worker
        worker = null
        activeWorker?.interrupt()

        // Request cancellation immediately, but never block Service.onStartCommand
        // or the UI thread while native inference is winding down.
        engine?.cancel()
        audioInputWatchdogTask?.cancel(false)
        audioInputWatchdogTask = null
        translationWatchdog.shutdownNow()
        translatorExecutor.shutdownNow().forEach { task ->
            (task as? TranslationTask)?.discard()
        }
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
            } else {
                // A native ASR decode cannot be freed while its worker is still inside JNI.
                Log.e(TAG, "ASR worker did not stop in time; retaining native ASR handles to avoid use-after-free")
            }

            if (translationsStopped) {
                engine?.close()
                engine = null
            } else {
                // Safety first; the OS reclaims remaining handles at process exit.
                Log.e(TAG, "Native translation did not stop in time; retaining its model handles")
            }
        }, "VOXO-Offline-Cleanup").apply {
            isDaemon = true
            start()
        }
    }

    companion object {
        private const val TAG = "VOXO-Offline"
        private const val TRANSLATION_TIMEOUT_SECONDS = 20L
        private const val AUDIO_INPUT_TIMEOUT_SECONDS = 5L
        private const val MAX_CONSECUTIVE_ASR_ERRORS = 5
        private const val PARTIAL_MIN_WORDS = 3
        private const val PARTIAL_MIN_NEW_WORDS = 2
        private const val PARTIAL_TRANSLATION_INTERVAL_MS = 1_200L
        private val WORD_SEPARATOR = Regex("\\s+")
    }
}
