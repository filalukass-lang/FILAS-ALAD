package com.alad.app.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlin.math.roundToInt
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
    private val trackLock = Any()

    private val playerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    // A real-time translator must not play minutes-old speech after an output stall.
    // Drop the oldest queued chunks when the device cannot keep up.
    private val audioChannel = Channel<ByteArray>(
        capacity = MAX_QUEUED_AUDIO_CHUNKS,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    private var playbackJob: Job? = null

    // The original video/game uses STREAM_MUSIC. VOXO speech is routed through
    // STREAM_ACCESSIBILITY so the two output levels can be controlled separately.
    private var initialMusicVolume: Int = -1
    private var maxMusicVolume: Int = 15
    private var initialAccessibilityVolume: Int = -1
    private var maxAccessibilityVolume: Int = 15
    private var accessibilityVolumeConfigured: Boolean = false

    @Volatile
    private var isStarted: Boolean = false

    companion object {
        private const val TAG = "AudioPlayerManager"
        private const val SAMPLE_RATE = 24000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // Keep a small number of model parts queued. Do not split a complete
        // returned speech part into tiny frames here: it may arrive in one burst.
        private const val MAX_QUEUED_AUDIO_CHUNKS = 4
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
            val manager = audioManager ?: error("AudioManager unavailable")
            initialMusicVolume = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            maxMusicVolume = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                initialAccessibilityVolume = manager.getStreamVolume(AudioManager.STREAM_ACCESSIBILITY)
                maxAccessibilityVolume = manager.getStreamMaxVolume(AudioManager.STREAM_ACCESSIBILITY)
                configureAccessibilityOutputVolume()
            }

            Log.i(TAG, "Audio mixer initialized with independent media and speech output streams")
        } catch (e: Exception) {
            Log.e(TAG, "Could not initialize independent media/speech volume streams", e)
        }

        // VOXO is a speech overlay mixed over a foreground game's audio. Do not
        // request transient audio focus: that would compete with the game and can
        // make the dub pause until the user returns to VOXO.
        synchronized(trackLock) {
            audioTrack = createAudioTrack()
        }

        playbackJob = playerScope.launch {
            for (chunk in audioChannel) {
                if (isDubbingMuted || currentVolume <= 0.01f || chunk.isEmpty()) {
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

    /**
     * Accessibility output is its own Android volume stream. Some devices leave
     * that stream at zero even while media volume is audible, which makes the
     * translated AudioTrack effectively silent. Seed it from the user's current
     * media volume for this dubbing session, then restore its original value.
     */
    private fun configureAccessibilityOutputVolume() {
        val manager = audioManager ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            initialMusicVolume < 0 ||
            initialAccessibilityVolume < 0 ||
            maxMusicVolume <= 0 ||
            maxAccessibilityVolume <= 0
        ) {
            Log.w(TAG, "Independent accessibility volume stream is unavailable")
            return
        }

        val mediaLevel = initialMusicVolume.toFloat() / maxMusicVolume.toFloat()
        val targetAccessibilityVolume = (mediaLevel * maxAccessibilityVolume)
            .roundToInt()
            .coerceIn(0, maxAccessibilityVolume)

        try {
            manager.setStreamVolume(AudioManager.STREAM_ACCESSIBILITY, targetAccessibilityVolume, 0)
            val actual = manager.getStreamVolume(AudioManager.STREAM_ACCESSIBILITY)
            accessibilityVolumeConfigured = actual == targetAccessibilityVolume
            Log.i(TAG, "VOXO speech stream volume configured and verified")
            if (!accessibilityVolumeConfigured) {
                Log.w(TAG, "Device did not apply the requested accessibility volume; translated speech may be quiet")
            }
        } catch (e: Exception) {
            accessibilityVolumeConfigured = false
            Log.e(TAG, "Could not set independent VOXO speech volume", e)
        }
    }

    private fun createAudioAttributes(): AudioAttributes {
        // Route VOXO to the dedicated accessibility output stream. The stream
        // volume is initialized separately and restored when the session stops.
        return AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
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
        val targetTrackGain = if (isMuted) 0f else currentVolume

        try {
            synchronized(trackLock) {
                audioTrack?.setVolume(targetTrackGain)
            }
            Log.d(TAG, "VOXO speech gain updated")
        } catch (e: Exception) {
            Log.e(TAG, "Error setting translated speech gain", e)
        }
    }

    fun setOriginalMediaAudio(volumeRatio: Float, isMuted: Boolean) {
        val manager = audioManager ?: return
        if (initialMusicVolume < 0 || maxMusicVolume <= 0) {
            Log.w(TAG, "Original media volume is unavailable; leaving the system volume unchanged")
            return
        }

        try {
            // Use a perceptual curve: the lower half of the slider gets finer
            // control, so 30% means distinctly quieter rather than 30% of the
            // integer system steps. The saved hardware baseline remains untouched.
            val ratio = if (isMuted) 0f else volumeRatio.coerceIn(0f, 1f)
            val perceptualRatio = ratio * ratio
            val targetVolume = when {
                ratio <= 0f || initialMusicVolume <= 0 -> 0
                else -> (initialMusicVolume * perceptualRatio)
                    .roundToInt()
                    .coerceIn(1, maxMusicVolume)
            }

            manager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
            val actualVolume = manager.getStreamVolume(AudioManager.STREAM_MUSIC)

            if (actualVolume != targetVolume) {
                Log.e(TAG, "Original media volume was not applied; device returned a different level")
            } else {
                Log.i(TAG, "Original media volume applied and verified")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to adjust original media volume", e)
        }
    }

    @Synchronized
    fun stop() {
        isStarted = false

        // Stop VOXO playback before restoring the independent hardware streams.
        audioChannel.close()
        playbackJob?.cancel()
        playbackJob = null
        playerScope.cancel()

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

        // Always restore exactly the volume levels that were active before VOXO.
        // This prevents a stopped translation from leaving either system stream changed.
        audioManager?.let { manager ->
            if (initialMusicVolume >= 0) {
                try {
                    manager.setStreamVolume(AudioManager.STREAM_MUSIC, initialMusicVolume, 0)
                    Log.i(TAG, "Restored original media volume")
                } catch (e: Exception) {
                    Log.e(TAG, "Error restoring STREAM_MUSIC volume", e)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                accessibilityVolumeConfigured &&
                initialAccessibilityVolume >= 0
            ) {
                try {
                    manager.setStreamVolume(
                        AudioManager.STREAM_ACCESSIBILITY,
                        initialAccessibilityVolume,
                        0
                    )
                    Log.i(TAG, "Restored original accessibility volume")
                } catch (e: Exception) {
                    Log.e(TAG, "Error restoring accessibility speech volume", e)
                }
            }
        }

        initialMusicVolume = -1
        initialAccessibilityVolume = -1
        accessibilityVolumeConfigured = false
        audioManager = null
    }
}
