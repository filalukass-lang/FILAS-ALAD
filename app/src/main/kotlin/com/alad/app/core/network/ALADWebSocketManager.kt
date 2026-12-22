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
    private var currentVoicePersona = "Charon"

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
        voicePersona: String = "Charon",
        dubbingMode: String = "HYBRID",
        targetDialect: String = ""
    ) {
        currentApiKey = apiKey
        currentTargetLang = targetLang
        currentVoicePersona = voicePersona.takeUnless { it.isBlank() || it.equals("AUTO", ignoreCase = true) } ?: "Charon"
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

                // Gemini accepts translation-focused system guidance only at session setup.
                // Keep language-specific instructions aligned with the selected target language.
                val baseTranslationInstruction =
                    "You are a professional real-time interpreter. Translate the spoken content faithfully " +
                    "into the selected target language. Preserve meaning, speaker intent, names, facts, " +
                    "emotion, humor, sarcasm and conversational rhythm. Do not summarize, explain, add " +
                    "information, or translate word-for-word. Rebuild sentence structure naturally for " +
                    "a native speaker. Keep wording concise for live dubbing without dropping meaning. " +
                    "Distinguish speakers from the audio and context; preserve who is speaking, who is " +
                    "being addressed, singular/plural address, and each speaker's identity consistently. " +
                    "Use natural spoken register appropriate to the scene, not forced slang."

                val czechLocalizationInstruction = if (targetLangCode == "cs") {
                    " Output must sound like contemporary native Czech, not translated English. Use natural " +
                    "Czech word order, idioms, declension, aspect, prepositions and correct agreement. " +
                    "Prefer a natural Czech phrase over an English calque. Match the source's level of " +
                    "formality and intensity: colloquial Czech for casual conversation, proper standard " +
                    "Czech for formal speech, and believable Czech slang for slang or trash talk without " +
                    "overdoing it. Preserve profanity and emotional force at roughly the same level. " +
                    "CZECH GENDER AGREEMENT: infer the current speaker's gender from clear voice and context, " +
                    "and keep it consistent. A woman speaking about herself uses feminine forms where " +
                    "Czech grammar requires them (for example 'všimla jsem si', 'byla jsem', 'řekla jsem'); " +
                    "a man uses masculine forms ('všiml jsem si', 'byl jsem', 'řekl jsem'). Apply correct " +
                    "gender and number to references to other people too. Never swap who did or experienced " +
                    "something. Preserve the addressee and whether the speaker is talking to a man, woman " +
                    "or group. If gender is genuinely unclear, rephrase naturally instead of guessing. " +
                    "For excited sports commentary, use energetic, concise Czech phrasing that sounds like " +
                    "a real Czech commentator, without inventing calls or outcomes. " +
                    "If the audio clearly concerns UFC, MMA or combat sports, use established Czech fight " +
                    "commentary terminology contextually: takedown = strh; single-leg/double-leg = strh za " +
                    "jednu/obě nohy; clinch = klinč; ground-and-pound = údery na zemi; submission = submise " +
                    "or a context-appropriate attempt to finish; tap out = odklepat / vzdát se; armbar = " +
                    "páka na loket; rear-naked choke = škrcení zezadu; guillotine = gilotina; triangle " +
                    "choke = triangl / trojúhelníkové škrcení; knockout/KO = knockout; TKO = technický " +
                    "knockout; southpaw = levák / postoj leváka; orthodox stance = klasický postoj; " +
                    "leg kick = kop na nohu; body shot = úder na tělo; octagon = oktagon; round = kolo; " +
                    "walkout = nástup; corner = roh; title fight = titulový zápas; pound-for-pound = " +
                    "žebříček napříč váhami. This is a contextual glossary, not a rigid word-for-word " +
                    "replacement list: choose the Czech term that accurately describes the action. " +
                    "Keep fighter names, nicknames, UFC and organization names unchanged. Do not invent " +
                    "fighter names, statistics, strikes, submissions or results."
                } else {
                    ""
                }

                val localizationInstruction =
                    baseTranslationInstruction + czechLocalizationInstruction +
                    (if (dialectInstruction.isNotEmpty()) " $dialectInstruction." else "") +
                    " Maintain clear, natural pacing and high intelligibility."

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
