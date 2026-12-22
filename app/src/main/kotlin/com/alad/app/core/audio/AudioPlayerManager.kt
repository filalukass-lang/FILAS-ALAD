package com.alad.app.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AudioPlayerManager(private val context: Context) {
    @Volatile
    private var audioTrack: AudioTrack? = null

    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private val trackLock = Any()

    private val playerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    // A real-time translator must not play minutes-old speech after an output stall.
    // Drop the oldest queued chunks when the device cannot keep up.
    private val audioChannel = Channel<ByteArray>(
        capacity = MAX_QUEUED_AUDIO_CHUNKS,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private var playbackJob: Job? = null

    private var initialMusicVolume: Int = -1
    private var maxMusicVolume: Int = 15

    @Volatile
    private var isStarted: Boolean = false

    companion object {
        private const val TAG = "AudioPlayerManager"
        private const val SAMPLE_RATE = 24000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        private const val MAX_QUEUED_AUDIO_CHUNKS = 24
        private const val WRITE_STALL_TIMEOUT_MS = 1200L
        private const val WRITE_RETRY_DELAY_MS = 5L
        private const val MIN_TRACK_BUFFER_BYTES = 8192
    }

    @Volatile
    private var currentVolume: Float = 1.0f

    @Volatile
    private var isDubbingMuted: Boolean = false

    @Volatile
    private var currentVoicePersona: String = "Knox"

    fun setVoicePersona(persona: String) {
        currentVoicePersona = persona
        Log.d(TAG, "Active voice persona set to: $persona")
    }

    @Synchronized
    fun start() {
        if (isStarted) return
        isStarted = true
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        try {
            initialMusicVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
            maxMusicVolume = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
            if (initialMusicVolume <= 0) {
                initialMusicVolume = (maxMusicVolume * 0.7f).toInt().coerceAtLeast(1)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not query STREAM_MUSIC volume", e)
        }

        val audioAttributes = createAudioAttributes()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(audioAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener { }
                .build()

            audioManager?.requestAudioFocus(focusRequest!!)
        } else {
            @Suppress("DEPRECATION")
            audioManager?.requestAudioFocus(
                { },
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            )
        }

        synchronized(trackLock) {
            audioTrack = createAudioTrack()
        }

        playbackJob = playerScope.launch {
            for (chunk in audioChannel) {
                if (isDubbingMuted || currentVolume <= 0.01f || chunk.isEmpty()) {
                    continue
                }

                try {
                    // Preserve Google's selected voice timbre. This stage only applies
                    // the app's volume control and a soft PCM limiter.
                    val gain = currentVolume.coerceIn(0f, 1f).let { it * it * 1.35f }
                    val processedChunk = ByteArray(chunk.size)
                    val numSamples = chunk.size / 2

                    for (i in 0 until numSamples) {
                        val byteIndex = i * 2
                        val low = chunk[byteIndex].toInt() and 0xFF
                        val high = chunk[byteIndex + 1].toInt()
                        val sample = ((high shl 8) or low).toShort().toFloat()
                        val scaled = (sample * gain).coerceIn(-32767f, 32767f).toInt()
                        processedChunk[byteIndex] = (scaled and 0xFF).toByte()
                        processedChunk[byteIndex + 1] = ((scaled shr 8) and 0xFF).toByte()
                    }

                    writeChunk(processedChunk)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error preparing or writing audio chunk", e)
                }
            }
        }
    }

    private fun createAudioAttributes(): AudioAttributes {
        return AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    private fun createAudioTrack(): AudioTrack? {
        return try {
            val minBufferSize = AudioTrack.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
            val bufferSize = maxOf(
                minBufferSize.takeIf { it > 0 } ?: MIN_TRACK_BUFFER_BYTES,
                MIN_TRACK_BUFFER_BYTES
            )

            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(CHANNEL_CONFIG)
                .setEncoding(AUDIO_FORMAT)
                .build()

            val track = AudioTrack.Builder()
                .setAudioAttributes(createAudioAttributes())
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                Log.e(TAG, "AudioTrack failed to initialize")
                track.release()
                null
            } else {
                track.setVolume(if (isDubbingMuted) 0f else currentVolume)
                track.play()
                track
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not create AudioTrack", e)
            null
        }
    }

    private fun ensureAudioTrack(): AudioTrack? {
        audioTrack?.let { return it }
        synchronized(trackLock) {
            audioTrack?.let { return it }
            val created = createAudioTrack()
            audioTrack = created
            return created
        }
    }

    private fun recreateAudioTrack(failedTrack: AudioTrack): AudioTrack? {
        synchronized(trackLock) {
            val current = audioTrack
            if (current !== failedTrack) return current

            audioTrack = null
            try {
                failedTrack.stop()
            } catch (_: Exception) {
                // A dead AudioTrack may reject stop(); release it regardless.
            }
            try {
                failedTrack.release()
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing failed AudioTrack", e)
            }

            val replacement = createAudioTrack()
            audioTrack = replacement
            if (replacement != null) {
                Log.i(TAG, "AudioTrack recreated after an output error")
            }
            return replacement
        }
    }

    private suspend fun writeChunk(data: ByteArray) {
        var track = ensureAudioTrack() ?: run {
            Log.w(TAG, "AudioTrack unavailable; dropping stale translated audio chunk")
            return
        }

        var offset = 0
        var lastProgressAt = SystemClock.elapsedRealtime()
        var recoveryAttempted = false

        while (offset < data.size && playerScope.isActive) {
            val written = try {
                track.write(
                    data,
                    offset,
                    data.size - offset,
                    AudioTrack.WRITE_NON_BLOCKING
                )
            } catch (e: Exception) {
                Log.e(TAG, "AudioTrack write threw an exception", e)
                AudioTrack.ERROR_DEAD_OBJECT
            }

            when {
                written > 0 -> {
                    offset += written
                    lastProgressAt = SystemClock.elapsedRealtime()
                }

                written == 0 -> {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastProgressAt >= WRITE_STALL_TIMEOUT_MS) {
                        if (recoveryAttempted) {
                            Log.e(TAG, "AudioTrack remained stalled after recovery; dropping stale chunk")
                            return
                        }
                        track = recreateAudioTrack(track) ?: return
                        recoveryAttempted = true
                        lastProgressAt = now
                    } else {
                        delay(WRITE_RETRY_DELAY_MS)
                    }
                }

                written == AudioTrack.ERROR_DEAD_OBJECT -> {
                    if (recoveryAttempted) {
                        Log.e(TAG, "AudioTrack died again after recovery; dropping stale chunk")
                        return
                    }
                    track = recreateAudioTrack(track) ?: return
                    recoveryAttempted = true
                    lastProgressAt = SystemClock.elapsedRealtime()
                }

                else -> {
                    Log.e(TAG, "AudioTrack write returned error $written")
                    if (recoveryAttempted) return
                    track = recreateAudioTrack(track) ?: return
                    recoveryAttempted = true
                    lastProgressAt = SystemClock.elapsedRealtime()
                }
            }
        }
    }

    fun playAudioData(data: ByteArray) {
        if (!isStarted || data.isEmpty()) return
        val result = audioChannel.trySend(data)
        if (result.isFailure) {
            Log.w(TAG, "Audio output queue is closed; dropping audio chunk")
        }
    }

    fun setDubbingAudio(volume: Float, isMuted: Boolean) {
        currentVolume = volume.coerceIn(0f, 1f)
        isDubbingMuted = isMuted
        val targetHardwareVolume = if (isMuted) 0f else currentVolume
        try {
            synchronized(trackLock) {
                audioTrack?.setVolume(targetHardwareVolume)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error setting dubbing volume", e)
        }
    }

    fun setOriginalMediaAudio(volumeRatio: Float, isMuted: Boolean) {
        try {
            val baseVol = if (initialMusicVolume > 0) initialMusicVolume else (maxMusicVolume * 0.7f).toInt()
            val targetVolume = if (isMuted) {
                0
            } else {
                (baseVol * volumeRatio.coerceIn(0f, 1f)).toInt().coerceIn(0, maxMusicVolume)
            }
            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
        } catch (e: Exception) {
            Log.w(TAG, "Error adjusting STREAM_MUSIC volume", e)
        }
    }

    @Synchronized
    fun stop() {
        isStarted = false

        if (initialMusicVolume >= 0) {
            try {
                audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, initialMusicVolume, 0)
            } catch (e: Exception) {
                Log.w(TAG, "Error restoring STREAM_MUSIC volume", e)
            }
        }

        audioChannel.close()
        playbackJob?.cancel()
        playbackJob = null
        playerScope.cancel()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager?.abandonAudioFocus { }
        }

        synchronized(trackLock) {
            val track = audioTrack
            audioTrack = null
            try {
                track?.stop()
                track?.release()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping audioTrack", e)
            }
        }
    }
}
