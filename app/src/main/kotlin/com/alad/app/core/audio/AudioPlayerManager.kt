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

    @Volatile
    private var hasAudioFocus = true

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        handleAudioFocusChange(focusChange)
    }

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
        // Keep output latency bounded even when Gemini delivers a large audio part.
        // Each queue item is 80ms of 24kHz mono PCM; ten items cap app-side backlog at 800ms.
        private const val OUTPUT_FRAME_BYTES = 3_840
        private const val MAX_QUEUED_AUDIO_CHUNKS = 10
        private const val WRITE_STALL_TIMEOUT_MS = 1200L
        private const val WRITE_RETRY_DELAY_MS = 5L
        private const val MIN_TRACK_BUFFER_BYTES = 4096
    }

    @Volatile
    private var currentVolume: Float = 1.0f

    @Volatile
    private var isDubbingMuted: Boolean = false

    @Synchronized
    fun start() {
        if (isStarted) return
        isStarted = true
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        try {
            initialMusicVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
            maxMusicVolume = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
        } catch (e: Exception) {
            Log.w(TAG, "Could not query STREAM_MUSIC volume", e)
        }

        val audioAttributes = createAudioAttributes()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(audioAttributes)
                .setAcceptsDelayedFocusGain(true)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()

            val focusResult = audioManager?.requestAudioFocus(focusRequest!!)
                ?: AudioManager.AUDIOFOCUS_REQUEST_FAILED
            hasAudioFocus = focusResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            val focusResult = audioManager?.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            ) ?: AudioManager.AUDIOFOCUS_REQUEST_FAILED
            hasAudioFocus = focusResult == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }

        synchronized(trackLock) {
            audioTrack = createAudioTrack()
        }

        playbackJob = playerScope.launch {
            for (chunk in audioChannel) {
                if (!hasAudioFocus || isDubbingMuted || currentVolume <= 0.01f || chunk.isEmpty()) {
                    continue
                }

                try {
                    // Keep the model's PCM untouched. AudioTrack applies the selected
                    // dubbing volume exactly once through setVolume().
                    writeChunk(chunk)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error preparing or writing audio chunk", e)
                }
            }
        }
    }

    private fun handleAudioFocusChange(focusChange: Int) {
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE,
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK -> {
                hasAudioFocus = true
                synchronized(trackLock) {
                    try {
                        val track = audioTrack ?: createAudioTrack()?.also { audioTrack = it }
                        if (track != null && track.state == AudioTrack.STATE_INITIALIZED) {
                            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                                track.pause()
                            }
                            // The game may have been in the foreground while Android
                            // withheld audio focus. Never play the buffered old dialogue later.
                            track.flush()
                            track.setVolume(if (isDubbingMuted) 0f else currentVolume)
                            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                                track.play()
                            }
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not resume live audio after focus gain", e)
                    }
                }
                Log.i(TAG, "Audio focus regained; stale output buffer flushed")
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                synchronized(trackLock) {
                    try {
                        audioTrack?.setVolume(if (isDubbingMuted) 0f else currentVolume * 0.25f)
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not duck translated audio", e)
                    }
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                synchronized(trackLock) {
                    try {
                        audioTrack?.let { track ->
                            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                                track.pause()
                            }
                            track.flush()
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not pause and flush translated audio on focus loss", e)
                    }
                }
                Log.w(TAG, "Audio focus lost; live output is discarded until focus returns")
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
                if (hasAudioFocus) {
                    track.play()
                }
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

        while (offset < data.size && playerScope.isActive && hasAudioFocus) {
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
        if (!isStarted || !hasAudioFocus || data.size < 2) return

        // Split model output into short aligned PCM frames. A single large model part
        // must never occupy the player queue for several seconds.
        val usableSize = data.size - (data.size % 2)
        var offset = 0
        while (offset < usableSize) {
            val end = minOf(offset + OUTPUT_FRAME_BYTES, usableSize)
            val frame = data.copyOfRange(offset, end)
            val result = audioChannel.trySend(frame)
            if (result.isFailure) {
                Log.w(TAG, "Audio output queue is closed; dropping translated PCM frame")
                return
            }
            offset = end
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
            // A captured value of 0 is intentional and must not be replaced by a fallback.
            val baseVol = if (initialMusicVolume >= 0) initialMusicVolume else (maxMusicVolume * 0.7f).toInt()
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
