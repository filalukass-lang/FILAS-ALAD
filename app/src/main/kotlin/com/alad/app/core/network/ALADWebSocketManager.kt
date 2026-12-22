package com.alad.app.core.network

import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import okhttp3.*
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

class ALADWebSocketManager(private val client: OkHttpClient) {
    @Volatile
    private var webSocket: WebSocket? = null

    var onBinaryMessageReceived: ((ByteArray) -> Unit)? = null
    var onTextMessageReceived: ((String) -> Unit)? = null
    var onSourceTextReceived: ((String) -> Unit)? = null
    var onTurnComplete: (() -> Unit)? = null
    var onStatusChanged: ((String) -> Unit)? = null

    companion object {
        private const val TAG = "ALADWebSocketManager"
        private const val GEMINI_WS_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        private const val MAX_PENDING_AUDIO_CHUNKS = 20
        private const val MAX_RECONNECT_ATTEMPTS = 3
    }

    @Volatile
    private var isSetupComplete = false

    @Volatile
    private var currentVoicePersona = "Puck"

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
        voicePersona: String = "Puck",
        dubbingMode: String = "HYBRID",
        targetDialect: String = ""
    ) {
        currentApiKey = apiKey
        currentTargetLang = targetLang
        currentVoicePersona = voicePersona
        currentTargetDialect = targetDialect

        manuallyDisconnected = false
        sessionHandle = null
        reconnectAttempts = 0
        cancelPendingReconnect()

        val previousSocket = webSocket
        webSocket = null
        previousSocket?.cancel()

        synchronized(audioQueueLock) {
            isSetupComplete = false
            pendingAudio.clear()
        }

        openSocket(resumeHandle = null)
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
                // 1. Output transcription: translated text for live subtitles.
                val outputTranscription = serverContent.optJSONObject("outputTranscription")
                    ?: serverContent.optJSONObject("output_transcription")
                if (outputTranscription != null) {
                    val translatedText = outputTranscription.optString("text", "")
                    if (translatedText.isNotEmpty()) {
                        Log.d(TAG, "Live subtitle output received")
                        onTextMessageReceived?.invoke(translatedText)
                    }
                }

                // 2. Input transcription: source speech transcript.
                val inputTranscription = serverContent.optJSONObject("inputTranscription")
                    ?: serverContent.optJSONObject("input_transcription")
                if (inputTranscription != null) {
                    val sourceText = inputTranscription.optString("text", "")
                    if (sourceText.isNotEmpty()) {
                        onSourceTextReceived?.invoke(sourceText)
                    }
                }

                // 3. Model turn parts: audio PCM chunks and optional text parts.
                val modelTurn = serverContent.optJSONObject("modelTurn")
                    ?: serverContent.optJSONObject("model_turn")
                val parts = modelTurn?.optJSONArray("parts")
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val part = parts.getJSONObject(i)

                        if (part.has("text")) {
                            val textDelta = part.optString("text", "")
                            if (textDelta.isNotEmpty()) {
                                onTextMessageReceived?.invoke(textDelta)
                            }
                        }

                        val inlineData = part.optJSONObject("inlineData")
                            ?: part.optJSONObject("inline_data")
                        if (inlineData != null) {
                            val base64Data = inlineData.optString("data", "")
                            if (base64Data.isNotEmpty()) {
                                val audioBytes = Base64.decode(base64Data, Base64.DEFAULT)
                                onBinaryMessageReceived?.invoke(audioBytes)
                            }
                        }
                    }
                }

                // 4. Check for turn completion.
                val turnComplete = serverContent.optBoolean("turnComplete", false)
                    || serverContent.optBoolean("turn_complete", false)
                if (turnComplete) {
                    onTurnComplete?.invoke()
                }
            } else if (json.has("setupComplete") || json.has("setup_complete")) {
                synchronized(audioQueueLock) {
                    // Flush queued audio before marking the queue available to new frames.
                    // This preserves the original PCM order across a reconnect.
                    pendingAudio.forEach { sendAudioNow(it) }
                    pendingAudio.clear()
                    isSetupComplete = true
                }

                reconnectAttempts = 0
                Log.d(TAG, "Gemini Setup Complete - Ready for audio streaming")
                onStatusChanged?.invoke("Gemini Ready")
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
        delayMs: Long = 1_000L,
        attemptResume: Boolean = true
    ) {
        if (manuallyDisconnected || reconnectScheduled) return

        if (reconnectAttempts >= MAX_RECONNECT_ATTEMPTS) {
            onStatusChanged?.invoke("Error: Gemini connection could not be restored")
            return
        }

        reconnectAttempts += 1
        reconnectScheduled = true
        synchronized(audioQueueLock) {
            isSetupComplete = false
        }

        val handleToResume = if (attemptResume) sessionHandle else null
        webSocket?.close(1000, "Reconnecting Gemini Live session")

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
        reconnectHandler.postDelayed(task, delayMs)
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

                    put("speechConfig", JSONObject().apply {
                        put("voiceConfig", JSONObject().apply {
                            put("prebuiltVoiceConfig", JSONObject().apply {
                                put("voiceName", voicePersona)
                            })
                        })
                    })

                    put("translationConfig", JSONObject().apply {
                        put("targetLanguageCode", targetLangCode)
                        put("echoTargetLanguage", true)
                    })
                })

                // Always provide Czech localization guidance, even when no dialect is selected.
                // This is especially important for grammatical gender in first-person speech.
                val localizationInstruction =
                    "You are a professional real-time dialogue translator and voice dubber. " +
                    "Translate the meaning and intent faithfully into natural, idiomatic spoken Czech, " +
                    "as a native Czech speaker would actually say it. Do not translate word-for-word. " +
                    "Preserve each character's personality, emotion, register, humor, sarcasm, " +
                    "relationships and conversational rhythm. Use colloquial Czech when the character " +
                    "speaks casually; use standard Czech when the character is formal. " +
                    "CRITICAL CZECH GRAMMAR: preserve the gender of the person speaking. " +
                    "When a female character refers to herself in the first person, use feminine Czech " +
                    "forms where grammar requires them (for example, 'všimla jsem si', 'byla jsem', " +
                    "'řekla jsem'); when a male character refers to himself, use masculine forms. " +
                    "Determine this from the current speaker's voice and the dialogue context, and keep " +
                    "the same speaker's grammatical gender consistent across turns. Do not assign the " +
                    "listener's gender to the speaker. Do not change who did, said, felt or experienced " +
                    "something. Preserve names and the original meaning. If the speaker's gender is " +
                    "genuinely unclear, rephrase naturally to avoid inventing a gender rather than " +
                    "guessing. Keep the translation concise enough for real-time subtitles and dubbing. " +
                    (if (dialectInstruction.isNotEmpty()) "$dialectInstruction. " else "") +
                    "Maintain natural pacing and high clarity."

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

    fun sendAudioData(pcmData: ByteArray) {
        val base64Audio = Base64.encodeToString(pcmData, Base64.NO_WRAP)
        val shouldQueue = synchronized(audioQueueLock) {
            if (!isSetupComplete) {
                pendingAudio.add(base64Audio)
                if (pendingAudio.size > MAX_PENDING_AUDIO_CHUNKS) {
                    pendingAudio.removeAt(0)
                }
                true
            } else {
                false
            }
        }

        if (!shouldQueue) {
            sendAudioNow(base64Audio)
        }
    }

    private fun sendAudioNow(base64Audio: String) {
        val inputPayload = JSONObject().apply {
            put("realtimeInput", JSONObject().apply {
                put("audio", JSONObject().apply {
                    put("mimeType", "audio/pcm;rate=16000")
                    put("data", base64Audio)
                })
            })
        }

        val socket = webSocket
        if (socket == null || !socket.send(inputPayload.toString())) {
            Log.w(TAG, "Audio frame could not be queued on the current WebSocket")
        }
    }

    @Synchronized
    fun disconnect() {
        manuallyDisconnected = true
        cancelPendingReconnect()
        synchronized(audioQueueLock) {
            isSetupComplete = false
            pendingAudio.clear()
        }
        sessionHandle = null

        val oldSocket = webSocket
        webSocket = null
        oldSocket?.close(1000, "User requested stop")
        onStatusChanged?.invoke("Disconnected")
    }
}
