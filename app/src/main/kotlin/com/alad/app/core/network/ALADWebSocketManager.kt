package com.alad.app.core.network

import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import okhttp3.*
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

class ALADWebSocketManager(private val client: OkHttpClient) {
    @Volatile
    private var webSocket: WebSocket? = null

    var onBinaryMessageReceived: (suspend (ByteArray, () -> Boolean) -> Unit)? = null
    var onTextMessageReceived: ((String) -> Unit)? = null
    var onSourceTextReceived: ((String) -> Unit)? = null
    var onTurnComplete: (() -> Unit)? = null
    var onOutputInterrupted: (() -> Unit)? = null
    var onStatusChanged: ((String) -> Unit)? = null

    companion object {
        private const val TAG = "ALADWebSocketManager"
        private const val GEMINI_WS_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        // Keep 100ms source frames. Buffer up to 500ms of short device/network
        // scheduling jitter without allowing an unbounded stale-audio backlog.
        private const val MAX_CAPTURE_SEND_QUEUE_CHUNKS = 5
        private const val MAX_PENDING_AUDIO_CHUNKS = 8
        private const val MAX_OUTPUT_AUDIO_DECODE_QUEUE_PARTS = 64
        // Cap OkHttp's unsent WebSocket audio backlog near one second.
        private const val MAX_WEBSOCKET_QUEUE_BYTES = 48L * 1024L
        // Briefly wait for OkHttp's send queue to drain before forcing a reconnect.
        private const val WEBSOCKET_BACKPRESSURE_WAIT_MS = 200L
        private const val WEBSOCKET_BACKPRESSURE_POLL_MS = 10L
        private const val RECONNECT_BASE_DELAY_MS = 1_000L
        // Keep outages recoverable for live speech; stale input is discarded instead of replayed.
        private const val RECONNECT_MAX_DELAY_MS = 5_000L
    }

    @Volatile
    private var isSetupComplete = false

    @Volatile
    private var currentVoicePersona = "AUTO"

    @Volatile
    private var currentTargetLang = "cs"

    @Volatile
    private var currentTargetDialect = ""

    @Volatile
    private var currentApiKey = ""

    @Volatile
    private var sessionHandle: String? = null

    @Volatile
    private var manuallyDisconnected = true

    @Volatile
    private var reconnectScheduled = false

    @Volatile
    private var reconnectAttempts = 0

    private val reconnectHandler = Handler(Looper.getMainLooper())
    private var reconnectRunnable: Runnable? = null

    private val audioQueueLock = Any()
    private val pendingAudio = mutableListOf<String>()

    private data class QueuedInputAudio(
        val generation: Long,
        val pcmData: ByteArray
    )

    private data class QueuedOutputAudio(
        val base64Data: String,
        val generation: Long
    )

    private val inputAudioGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val outputAudioGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    @Volatile
    private var inputAudioChannel: Channel<QueuedInputAudio>? = null

    @Volatile
    private var outputAudioDecodeChannel: Channel<QueuedOutputAudio>? = null

    private var inputAudioScope: CoroutineScope? = null
    private var inputAudioSenderJob: Job? = null
    private var outputAudioDecodeJob: Job? = null

    @Volatile
    private var sessionStartedAtMs = 0L

    @Volatile
    private var firstInputAudioSentAtMs = 0L

    @Volatile
    private var firstOutputAudioReceived = false

    @Volatile
    private var firstOutputTextReceived = false

    // After an interruption, suppress any late fragments from the cancelled
    // generation until Live API confirms that turn has completed.
    @Volatile
    private var ignoringOutputUntilTurnComplete = false

    /**
     * Starts a new Gemini Live session. Source language is intentionally left to
     * automatic detection by the Live Translate model.
     */
    @Suppress("UNUSED_PARAMETER")
    @Synchronized
    fun connect(
        apiKey: String,
        sourceLang: String,
        targetLang: String,
        voicePersona: String = "AUTO",
        dubbingMode: String = "HYBRID",
        targetDialect: String = ""
    ) {
        currentApiKey = apiKey
        currentTargetLang = targetLang
        currentVoicePersona = voicePersona.takeIf { it.isNotBlank() } ?: "AUTO"
        currentTargetDialect = targetDialect

        manuallyDisconnected = false
        sessionHandle = null
        reconnectAttempts = 0
        sessionStartedAtMs = android.os.SystemClock.elapsedRealtime()
        firstInputAudioSentAtMs = 0L
        firstOutputAudioReceived = false
        firstOutputTextReceived = false
        ignoringOutputUntilTurnComplete = false
        cancelPendingReconnect()

        val previousSocket = webSocket
        webSocket = null
        previousSocket?.cancel()

        synchronized(audioQueueLock) {
            isSetupComplete = false
            pendingAudio.clear()
        }

        startInputAudioPipeline()
        openSocket(resumeHandle = null)
    }

    /**
     * Voice settings are part of Gemini session setup. A real change therefore
     * starts a fresh session; it must not pretend that changing a local player
     * property can alter the voice generated by Gemini.
     */
    @Synchronized
    fun updateVoicePersona(voicePersona: String) {
        val normalized = voicePersona.takeIf { it.isNotBlank() } ?: "AUTO"
        if (normalized == currentVoicePersona || manuallyDisconnected) return

        currentVoicePersona = normalized
        // A resumed session keeps its original generation configuration.
        // Start fresh so the newly selected voice is actually applied.
        sessionHandle = null
        // Replace any already-scheduled resume (which may contain the old setup).
        cancelPendingReconnect()
        Log.i(TAG, "Applying Gemini voice mode: $normalized")
        scheduleReconnect(delayMs = 250L, attemptResume = false)
    }

    @Synchronized
    private fun openSocket(resumeHandle: String?) {
        if (manuallyDisconnected) return

        synchronized(audioQueueLock) {
            isSetupComplete = false
        }

        val request = Request.Builder()
            .url("$GEMINI_WS_URL?key=$currentApiKey")
            .build()

        val newSocket = client.newWebSocket(request, object : WebSocketListener() {
            private fun isCurrent(candidate: WebSocket): Boolean {
                return candidate === this@ALADWebSocketManager.webSocket && !manuallyDisconnected
            }

            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (!isCurrent(webSocket)) return

                Log.d(TAG, "Connected to Gemini Live API")
                onStatusChanged?.invoke("Connected")
                sendGeminiSetup(
                    targetLang = currentTargetLang,
                    voicePersona = currentVoicePersona,
                    targetDialect = currentTargetDialect,
                    resumeHandle = resumeHandle
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (!isCurrent(webSocket)) return
                handleServerMessage(text, resumeHandle)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (!isCurrent(webSocket)) return
                handleServerMessage(bytes.utf8(), resumeHandle)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (!isCurrent(webSocket)) return

                synchronized(audioQueueLock) {
                    isSetupComplete = false
                }
                Log.d(TAG, "Closing: $code $reason")
                onStatusChanged?.invoke("Disconnected: $reason")

                if (!manuallyDisconnected && !reconnectScheduled) {
                    scheduleReconnect(delayMs = 500L)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!isCurrent(webSocket)) return

                synchronized(audioQueueLock) {
                    isSetupComplete = false
                }
                Log.w(TAG, "Gemini Live socket closed: $code $reason")
                if (!manuallyDisconnected && !reconnectScheduled) {
                    onStatusChanged?.invoke("Gemini connection closed; reconnecting")
                    scheduleReconnect(delayMs = 750L)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!isCurrent(webSocket)) return

                synchronized(audioQueueLock) {
                    isSetupComplete = false
                }
                Log.e(TAG, "WebSocket error", t)
                onStatusChanged?.invoke("Connection lost; reconnecting")
                scheduleReconnect()
            }
        })

        webSocket = newSocket
    }

    private fun handleServerMessage(message: String, resumeHandleUsed: String?) {
        try {
            val json = JSONObject(message)

            val resumptionUpdate = json.optJSONObject("sessionResumptionUpdate")
                ?: json.optJSONObject("session_resumption_update")

            if (resumptionUpdate != null) {
                val newHandle = resumptionUpdate.optString(
                    "newHandle",
                    resumptionUpdate.optString("new_handle", "")
                )
                val resumable = resumptionUpdate.optBoolean("resumable", false)

                if (resumable && newHandle.isNotBlank()) {
                    sessionHandle = newHandle
                    Log.d(TAG, "Gemini session resumption handle updated")
                } else if (!resumable) {
                    sessionHandle = null
                }
            }

            val goAway = json.optJSONObject("goAway") ?: json.optJSONObject("go_away")
            if (goAway != null) {
                val timeLeft = goAway.optString("timeLeft", goAway.optString("time_left", "unknown"))
                Log.w(TAG, "Gemini Live requested reconnect. Time left: $timeLeft")
                onStatusChanged?.invoke("Reconnecting to Gemini Live")
                scheduleReconnect(delayMs = 1_000L)
                return
            }

            val serverContent = json.optJSONObject("serverContent")
                ?: json.optJSONObject("server_content")

            if (serverContent != null) {
                val interrupted = serverContent.optBoolean("interrupted", false)
                val turnComplete = serverContent.optBoolean("turnComplete", false) ||
                    serverContent.optBoolean("turn_complete", false)
                if (interrupted) {
                    // Invalidate queued and in-flight PCM before accepting output from
                    // the next turn. The player also flushes bytes already in AudioTrack.
                    ignoringOutputUntilTurnComplete = true
                    flushOutputAudioForInterruption()
                    onOutputInterrupted?.invoke()
                    Log.i(TAG, "Waiting for interrupted Gemini turn to close before accepting new output")
                }

                // Preserve any source transcript carried by the interruption message.
                val inputTranscription = serverContent.optJSONObject("inputTranscription")
                    ?: serverContent.optJSONObject("input_transcription")
                val sourceText = inputTranscription?.optString("text", "").orEmpty()
                if (sourceText.isNotEmpty()) onSourceTextReceived?.invoke(sourceText)

                // Never publish leftover generated text/audio from the cancelled turn.
                val suppressCancelledOutput = interrupted || ignoringOutputUntilTurnComplete
                if (!suppressCancelledOutput) {
                    val outputTranscription = serverContent.optJSONObject("outputTranscription")
                        ?: serverContent.optJSONObject("output_transcription")
                    val canonicalTranslatedText = outputTranscription?.optString("text", "").orEmpty()
                    val hasCanonicalOutputTranscription = canonicalTranslatedText.isNotEmpty()

                    val modelTurn = serverContent.optJSONObject("modelTurn")
                        ?: serverContent.optJSONObject("model_turn")
                    val parts = modelTurn?.optJSONArray("parts")
                    val fallbackTextChunks = mutableListOf<String>()

                    if (parts != null && !hasCanonicalOutputTranscription) {
                        for (i in 0 until parts.length()) {
                            val part = parts.getJSONObject(i)
                            if (part.has("text")) {
                                val textDelta = part.optString("text", "")
                                if (textDelta.isNotEmpty()) fallbackTextChunks += textDelta
                            }
                        }
                    }

                    if (hasCanonicalOutputTranscription) {
                        if (!firstOutputTextReceived) {
                            firstOutputTextReceived = true
                            val now = android.os.SystemClock.elapsedRealtime()
                            val latency = if (sessionStartedAtMs > 0L) now - sessionStartedAtMs else -1L
                            Log.i(TAG, "First translated subtitle received after " + latency + "ms")
                        }
                        onTextMessageReceived?.invoke(canonicalTranslatedText)
                    } else {
                        fallbackTextChunks.forEach { textDelta ->
                            if (!firstOutputTextReceived) {
                                firstOutputTextReceived = true
                                val now = android.os.SystemClock.elapsedRealtime()
                                val latency = if (sessionStartedAtMs > 0L) now - sessionStartedAtMs else -1L
                                Log.i(TAG, "First translated subtitle received after " + latency + "ms")
                            }
                            onTextMessageReceived?.invoke(textDelta)
                        }
                    }

                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val part = parts.getJSONObject(i)
                            val inlineData = part.optJSONObject("inlineData")
                                ?: part.optJSONObject("inline_data")
                            if (inlineData != null) {
                                val base64Data = inlineData.optString("data", "")
                                if (base64Data.isNotEmpty()) {
                                    if (!firstOutputAudioReceived) {
                                        firstOutputAudioReceived = true
                                        val now = android.os.SystemClock.elapsedRealtime()
                                        val fromSessionStart = if (sessionStartedAtMs > 0L) now - sessionStartedAtMs else -1L
                                        val fromFirstInput = if (firstInputAudioSentAtMs > 0L) now - firstInputAudioSentAtMs else -1L
                                        Log.i(TAG, "First translated audio received: session=" + fromSessionStart + "ms, afterFirstInput=" + fromFirstInput + "ms")
                                    }
                                    enqueueTranslatedAudio(base64Data)
                                }
                            }
                        }
                    }
                }

                if (turnComplete) {
                    onTurnComplete?.invoke()
                    if (ignoringOutputUntilTurnComplete) {
                        ignoringOutputUntilTurnComplete = false
                        Log.i(TAG, "Interrupted Gemini turn closed; subsequent output is enabled")
                    }
                }
            } else if (json.has("setupComplete") || json.has("setup_complete")) {
                var reconnectAfterFlush = false
                synchronized(audioQueueLock) {
                    // Flush the short pending window in order. Keep setup marked unavailable
                    // until the flush succeeds, so new capture frames cannot overtake it.
                    val queuedAudio = pendingAudio.toList()
                    pendingAudio.clear()
                    var sentCount = 0
                    while (sentCount < queuedAudio.size && sendAudioNow(queuedAudio[sentCount])) {
                        sentCount++
                    }

                    if (sentCount < queuedAudio.size) {
                        for (index in sentCount until queuedAudio.size) {
                            pendingAudio.add(queuedAudio[index])
                            if (pendingAudio.size > MAX_PENDING_AUDIO_CHUNKS) {
                                pendingAudio.removeAt(0)
                            }
                        }
                        isSetupComplete = false
                        reconnectAfterFlush = true
                    } else {
                        isSetupComplete = true
                    }
                }

                if (reconnectAfterFlush) {
                    Log.w(TAG, "Audio queue flush failed; reconnecting without dropping the pending window")
                    scheduleReconnect(delayMs = 250L)
                } else {
                    reconnectAttempts = 0
                    Log.d(TAG, "Gemini Setup Complete - Ready for audio streaming")
                    onStatusChanged?.invoke("Gemini Ready")
                }
            } else if (json.has("error")) {
                val errMessage = json.optJSONObject("error")
                    ?.optString("message", "Unknown error")
                    ?: "Unknown error"
                Log.e(TAG, "API Error: $errMessage")

                // If the server rejects a saved resume handle, retry once as a fresh session.
                if (!resumeHandleUsed.isNullOrBlank() && !isSetupComplete) {
                    sessionHandle = null
                    onStatusChanged?.invoke("Resuming failed; starting a fresh Gemini session")
                    scheduleReconnect(delayMs = 750L, attemptResume = false)
                } else {
                    onStatusChanged?.invoke("Error: $errMessage")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing Gemini Live message", e)
        }
    }

    @Synchronized
    private fun scheduleReconnect(
        delayMs: Long? = null,
        attemptResume: Boolean = true
    ) {
        if (manuallyDisconnected || reconnectScheduled) return

        // Do not permanently give up after a few transient network interruptions.
        // Back off to 15 seconds, then keep retrying until the user stops dubbing
        // or a new connection completes setup successfully.
        val exponent = reconnectAttempts.coerceAtMost(4)
        val backoffDelay = (RECONNECT_BASE_DELAY_MS * (1 shl exponent))
            .coerceAtMost(RECONNECT_MAX_DELAY_MS)
        val actualDelay = (delayMs ?: backoffDelay).coerceIn(250L, RECONNECT_MAX_DELAY_MS)
        reconnectAttempts = (reconnectAttempts + 1).coerceAtMost(5)
        reconnectScheduled = true
        synchronized(audioQueueLock) {
            isSetupComplete = false
        }

        val handleToResume = if (attemptResume) sessionHandle else null
        Log.w(TAG, "Scheduling Gemini Live reconnect in ${actualDelay}ms (attempt ${reconnectAttempts}, resume=${!handleToResume.isNullOrBlank()})")
        onStatusChanged?.invoke("Connection interrupted; reconnecting")

        // cancel() discards OkHttp's unsent audio queue immediately. close() would
        // wait behind that queue and could replay seconds/minutes of stale speech.
        val staleSocket = webSocket
        webSocket = null
        staleSocket?.cancel()

        val task = Runnable {
            val shouldReconnect = synchronized(this) {
                reconnectRunnable = null
                reconnectScheduled = false
                !manuallyDisconnected
            }

            if (shouldReconnect) {
                openSocket(resumeHandle = handleToResume)
            }
        }

        reconnectRunnable = task
        reconnectHandler.postDelayed(task, actualDelay)
    }

    @Synchronized
    private fun cancelPendingReconnect() {
        reconnectRunnable?.let { reconnectHandler.removeCallbacks(it) }
        reconnectRunnable = null
        reconnectScheduled = false
    }

    private fun sendGeminiSetup(
        targetLang: String,
        voicePersona: String,
        targetDialect: String,
        resumeHandle: String?
    ) {
        val targetLangCode = targetLang.split("-")[0]

        val dialectInstruction = com.alad.app.presentation.main.supportedDialects[targetLangCode]
            ?.find { it.code.equals(targetDialect, ignoreCase = true) }
            ?.promptInstruction
            ?: if (targetDialect.isNotEmpty()) {
                "Speak and translate in $targetDialect dialect"
            } else {
                ""
            }

        val setupPayload = JSONObject().apply {
            put("setup", JSONObject().apply {
                put("model", "models/gemini-4-live-translate")
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))

                    // Gemini 4 mirrors each speaker's original tone, pitch and pacing
                    // when speechConfig is omitted. A preset voice forces one voice for everyone.
                    if (!voicePersona.equals("AUTO", ignoreCase = true)) {
                        put("speechConfig", JSONObject().apply {
                            put("voiceConfig", JSONObject().apply {
                                put("prebuiltVoiceConfig", JSONObject().apply {
                                    put("voiceName", voicePersona)
                                })
                            })
                        })
                    }

                    put("translationConfig", JSONObject().apply {
                        put("targetLanguageCode", targetLangCode)
                        put("echoTargetLanguage", true)
                    })
                })

                // This is a one-way media dubbing session, not a conversational assistant.
                // New source speech must not cancel the translated audio currently being
                // generated for the previous source segment.
                put("realtimeInputConfig", JSONObject().apply {
                    put("activityHandling", "NO_INTERRUPTION")
                })

                // Gemini accepts translation-focused system guidance only at session setup.
                // Keep language-specific instructions aligned with the selected target language.
                val czechPronunciationInstruction =
                    if (targetLangCode == "cs") {
                        "CZECH PRONUNCIATION REQUIREMENTS: Speak standard, fluent Czech with all " +
                            "diacritical marks fully respected. Clearly distinguish č /tʃ/ from c /ts/, " +
                            "š /ʃ/ from s, ž /ʒ/ from z, and especially ř /r̝/ from ordinary r, ž or z. " +
                            "Produce the Czech ř naturally in words such as řeka, dobře, tři, příští " +
                            "and přirozeně; do not replace it with r, ž, z or a sequence of separate " +
                            "sounds. Pronounce ť /c/, ď /ɟ/ and ň /ɲ/ as the proper soft Czech " +
                            "consonants. Preserve the correct sound of ě and the Czech letter groups " +
                            "dě, tě, ně, bě, pě, vě and mě. Keep long and short vowels distinct " +
                            "(á, é, í, ó, ú, ů, ý versus their short forms), and pronounce every " +
                            "syllable clearly without dropping consonants in difficult clusters. " +
                            "Use natural Czech first-syllable stress and fluent connected speech; " +
                            "do not spell out letters, over-articulate, slow down unnaturally, or " +
                            "change the wording to avoid a difficult sound. The spoken audio must " +
                            "match the Czech words and diacritics in the translated transcript. " +
                            "Examples to pronounce correctly and naturally include čtyři, člověk, " +
                            "příště, řešení, přestřelka, nejšťastnější, křižovatka and zřejmě."
                    } else {
                        ""
                    }

                // A fixed preset is optional. When AUTO is selected, omit speechConfig
                // entirely so Gemini 4 Live Translate can use its built-in per-speaker
                // tone, pacing and pitch matching.
                val voiceDeliveryInstruction =
                    if (voicePersona.equals("AUTO", ignoreCase = true)) {
                        ""
                    } else {
                        "Use the selected Gemini preset voice $voicePersona consistently for all speakers. " +
                            "Keep the preset identity stable while preserving each line's emotional intent " +
                            "and intensity through natural translated phrasing. Do not flatten expressive " +
                            "dialogue into neutral narration or exaggerate emotion. "
                    }

                val baseTranslationInstruction =
                    "You are a professional real-time interpreter. Translate the spoken content faithfully " +
                    "into the selected target language. Preserve meaning, speaker intent, names, facts, " +
                    "humor, sarcasm and conversational rhythm. Treat audible emotional intent as part of " +
                    "the meaning: preserve whether a line is neutral, amused, excited, frustrated, angry, " +
                    "worried, sad, frightened, reassuring, intimate, sarcastic, ironic, uncertain or urgent. " +
                    "Keep the same emotional intensity and preserve changes in emotion across the exchange. " +
                    "Do not flatten expressive dialogue into neutral narration, but do not exaggerate, invent " +
                    "or add emotion that is not supported by the source. Reflect emotional intent through " +
                    "natural target-language wording, register, emphasis, interjections and sentence rhythm. " +
                    "Do not add emotion labels, stage directions or explanatory notes. Do not summarize, " +
                    "explain, add information or translate word-for-word. Rebuild sentence structure naturally " +
                    "for a native speaker. Keep wording concise for live dubbing without dropping meaning. " +
                    "Distinguish speakers from the audio and context; preserve who is speaking, who is " +
                    "being addressed, singular/plural address and each speaker's identity consistently. " +
                    voiceDeliveryInstruction +
                    czechPronunciationInstruction + " " +
                    "Use natural spoken register appropriate to the scene, not forced slang. " +
                    "For live dubbing, do not treat an audio chunk boundary as a sentence boundary. " +
                    "Use the continuing conversation and all available utterance context. " +
                    "Speak promptly when a complete, meaningful clause is clear, but never turn a " +
                    "fragment into a guessed sentence. If the speaker is mid-sentence, preserve only " +
                    "the meaning that is actually audible and continue naturally when more speech " +
                    "arrives. Never invent names, actions, results, subjects or endings. " +
                    "Do not replace uncertain source words with plausible commentary. " +
                    "Avoid duplicate clauses when audio chunks overlap."

                // Use a dedicated native-language profile for each supported target.
                val targetLanguageInstruction =
                    if (targetLangCode == "cs") {
                        CzechLocalizationInstructions.PROMPT
                    } else {
                        TargetLanguageLocalizationInstructions.forTarget(targetLangCode)
                    }

                val domainInstruction = DomainLocalizationInstructions.forTarget(targetLangCode)

                val localizationInstruction =
                    baseTranslationInstruction + "\n\n" + targetLanguageInstruction +
                    (if (domainInstruction.isNotBlank()) "\n\n" + domainInstruction else "") +
                    (if (dialectInstruction.isNotEmpty()) "\n\n" + dialectInstruction + "." else "") +
                    "\nMaintain clear, natural pacing and high intelligibility."

                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().apply {
                        put("text", localizationInstruction)
                    }))
                })

                // For the native v1beta WebSocket, transcription fields belong at setup root.
                put("inputAudioTranscription", JSONObject())
                put("outputAudioTranscription", JSONObject())

                // A null handle starts a new session and requests resumption updates.
                put("sessionResumption", JSONObject().apply {
                    if (resumeHandle.isNullOrBlank()) {
                        put("handle", JSONObject.NULL)
                    } else {
                        put("handle", resumeHandle)
                    }
                })
            })
        }

        webSocket?.send(setupPayload.toString())
    }

    /**
     * Starts a bounded input pipeline for each Live session. AudioRecord's urgent
     * capture thread only enqueues immutable 40ms PCM frames; Base64/JSON work and
     * WebSocket queue management run independently on Dispatchers.IO.
     */
    @Synchronized
    private fun startInputAudioPipeline() {
        stopInputAudioPipeline()

        val generation = inputAudioGeneration.incrementAndGet()
        val channel = Channel<QueuedInputAudio>(
            capacity = MAX_CAPTURE_SEND_QUEUE_CHUNKS,
            onBufferOverflow = BufferOverflow.DROP_OLDEST
        )
        // Do not discard older translated speech if decoding briefly falls behind.
        // The downstream suspending player queue provides bounded backpressure.
        val outputChannel = Channel<QueuedOutputAudio>(capacity = MAX_OUTPUT_AUDIO_DECODE_QUEUE_PARTS)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        inputAudioChannel = channel
        outputAudioDecodeChannel = outputChannel
        inputAudioScope = scope
        inputAudioSenderJob = scope.launch {
            for (frame in channel) {
                if (frame.generation != inputAudioGeneration.get() || manuallyDisconnected) {
                    continue
                }
                try {
                    sendCapturedAudioNow(frame)
                } catch (e: Exception) {
                    Log.e(TAG, "Could not forward captured audio frame", e)
                }
            }
        }
        outputAudioDecodeJob = scope.launch {
            for (queuedAudio in outputChannel) {
                if (queuedAudio.generation != outputAudioGeneration.get()) continue
                try {
                    val audioBytes = Base64.decode(queuedAudio.base64Data, Base64.DEFAULT)
                    if (
                        audioBytes.isNotEmpty() &&
                        !manuallyDisconnected &&
                        queuedAudio.generation == outputAudioGeneration.get()
                    ) {
                        onBinaryMessageReceived?.invoke(audioBytes) {
                            queuedAudio.generation == outputAudioGeneration.get()
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Could not decode streamed translated audio part", e)
                }
            }
        }
        Log.d(TAG, "Low-latency input and output audio workers started (generation=" + generation + ")")
    }

    @Synchronized
    private fun stopInputAudioPipeline() {
        inputAudioGeneration.incrementAndGet()
        outputAudioGeneration.incrementAndGet()
        ignoringOutputUntilTurnComplete = false
        inputAudioChannel?.close()
        inputAudioChannel = null
        outputAudioDecodeChannel?.close()
        outputAudioDecodeChannel = null
        inputAudioSenderJob?.cancel()
        inputAudioSenderJob = null
        outputAudioDecodeJob?.cancel()
        outputAudioDecodeJob = null
        inputAudioScope?.cancel()
        inputAudioScope = null
    }

    private fun enqueueTranslatedAudio(base64Audio: String) {
        val channel = outputAudioDecodeChannel ?: return
        val queuedAudio = QueuedOutputAudio(
            base64Data = base64Audio,
            generation = outputAudioGeneration.get()
        )
        val result = channel.trySend(queuedAudio)
        if (result.isFailure) {
            Log.e(TAG, "Translated audio decode queue is full or closed; output part could not be queued")
        }
    }

    private fun flushOutputAudioForInterruption() {
        val newGeneration = outputAudioGeneration.incrementAndGet()
        var removedParts = 0
        val channel = outputAudioDecodeChannel
        if (channel != null) {
            while (true) {
                val result = channel.tryReceive()
                if (result.isSuccess) removedParts++ else break
            }
        }
        Log.i(TAG, "Gemini interrupted output; generation=$newGeneration, clearedDecodeParts=$removedParts")
    }

    fun sendAudioData(pcmData: ByteArray) {
        if (pcmData.isEmpty() || manuallyDisconnected) return
        val channel = inputAudioChannel ?: return
        val frame = QueuedInputAudio(
            generation = inputAudioGeneration.get(),
            pcmData = pcmData
        )
        val result = channel.trySend(frame)
        if (result.isFailure) {
            Log.w(TAG, "Could not enqueue captured audio frame; dropping it")
        }
    }

    private suspend fun sendCapturedAudioNow(frame: QueuedInputAudio) {
        if (frame.pcmData.isEmpty() ||
            frame.generation != inputAudioGeneration.get() ||
            manuallyDisconnected
        ) {
            return
        }

        val base64Audio = Base64.encodeToString(frame.pcmData, Base64.NO_WRAP)
        val shouldQueue = synchronized(audioQueueLock) {
            if (frame.generation != inputAudioGeneration.get() || manuallyDisconnected) {
                return
            }
            if (!isSetupComplete) {
                if (pendingAudio.size >= MAX_PENDING_AUDIO_CHUNKS) {
                    pendingAudio.removeAt(0)
                    Log.w(TAG, "Oldest pre-setup audio frame discarded after pending window filled")
                }
                pendingAudio.add(base64Audio)
                true
            } else {
                false
            }
        }

        if (shouldQueue) return

        // A brief OkHttp queue spike should not immediately tear down the socket.
        // Wait a bounded time for the writer to drain; the capture channel can absorb
        // a short scheduling/network pause while preserving the original frame order.
        val estimatedPayloadBytes = base64Audio.length.toLong() + 160L
        val retryDeadline = android.os.SystemClock.elapsedRealtime() +
            WEBSOCKET_BACKPRESSURE_WAIT_MS
        var sent = false

        while (!manuallyDisconnected && frame.generation == inputAudioGeneration.get()) {
            val socket = webSocket ?: break
            if (socket.queueSize() + estimatedPayloadBytes <= MAX_WEBSOCKET_QUEUE_BYTES) {
                if (sendAudioNow(base64Audio)) {
                    sent = true
                    break
                }
                if (webSocket !== socket) break
            }

            if (android.os.SystemClock.elapsedRealtime() >= retryDeadline) break
            delay(WEBSOCKET_BACKPRESSURE_POLL_MS)
        }

        if (!sent && !manuallyDisconnected && frame.generation == inputAudioGeneration.get()) {
            synchronized(audioQueueLock) {
                if (!manuallyDisconnected && frame.generation == inputAudioGeneration.get()) {
                    isSetupComplete = false
                    if (pendingAudio.size >= MAX_PENDING_AUDIO_CHUNKS) {
                        pendingAudio.removeAt(0)
                        Log.w(TAG, "Oldest pre-reconnect audio frame discarded after pending window filled")
                    }
                    pendingAudio.add(base64Audio)
                }
            }
            if (!manuallyDisconnected && frame.generation == inputAudioGeneration.get()) {
                Log.w(TAG, "Audio send queue remained congested; reconnecting after bounded backpressure wait")
                scheduleReconnect(delayMs = 250L)
            }
        }
    }

    private fun sendAudioNow(base64Audio: String): Boolean {
        val inputPayload = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("audio", JSONObject().apply {
                    put("mimeType", "audio/pcm;rate=16000")
                    put("data", base64Audio)
                })
            })
        }

        val socket = webSocket ?: return false
        val payload = inputPayload.toString()
        val payloadBytes = payload.toByteArray(Charsets.UTF_8).size.toLong()
        val queuedBytes = socket.queueSize()

        if (queuedBytes + payloadBytes > MAX_WEBSOCKET_QUEUE_BYTES) {
            Log.w(
                TAG,
                "Realtime input backlog reached ${queuedBytes} bytes; dropping stale socket queue and reconnecting"
            )
            return false
        }

        val sent = socket.send(payload)
        if (!sent) {
            Log.w(TAG, "Audio frame could not be queued on the current WebSocket")
        } else if (firstInputAudioSentAtMs == 0L) {
            firstInputAudioSentAtMs = android.os.SystemClock.elapsedRealtime()
            val startupLatency = if (sessionStartedAtMs > 0L) {
                firstInputAudioSentAtMs - sessionStartedAtMs
            } else {
                -1L
            }
            Log.i(TAG, "First source audio sent to Gemini after " + startupLatency + "ms")
        }
        return sent
    }

    @Synchronized
    fun disconnect() {
        manuallyDisconnected = true
        stopInputAudioPipeline()
        cancelPendingReconnect()
        synchronized(audioQueueLock) {
            isSetupComplete = false
            pendingAudio.clear()
        }
        sessionHandle = null

        val oldSocket = webSocket
        webSocket = null
        // Do not drain queued source audio after the user has stopped dubbing.
        oldSocket?.cancel()
        onStatusChanged?.invoke("Disconnected")
    }
}
