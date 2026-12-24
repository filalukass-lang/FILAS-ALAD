package com.alad.app.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AudioPlayerManager(private val context: Context) {

    private data class QueuedPlaybackChunk(
        val audioData: ByteArray,
        val captionText: String?
    )

    @Volatile
    var onCaptionReadyForPlayback: ((String) -> Unit)? = null

    @Volatile
    private var audioTrack: AudioTrack? = null

    private var audioManager: AudioManager? = null
    private val trackLock = Any()

    private val playerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    // Preserve the order of generated speech. A bounded suspending queue applies
    // backpressure instead of silently deleting the beginning of spoken phrases.
    private val audioChannel = Channel<QueuedPlaybackChunk>(capacity = MAX_QUEUED_AUDIO_CHUNKS)
    private var playbackJob: Job? = null

    private var initialMusicVolume: Int = -1
    private var maxMusicVolume: Int = 15

    @Volatile
    private var isStarted: Boolean = false

    private var playbackStartedAtMs: Long = 0L

    @Volatile
    private var firstOutputWriteLogged: Boolean = false

    companion object {
        private const val TAG = "AudioPlayerManager"
        private const val SAMPLE_RATE = 24000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_OUT_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        // Keep a small number of model parts queued. Do not split a complete
        // returned speech part into tiny frames here: it may arrive in one burst.
        private const val MAX_QUEUED_AUDIO_CHUNKS = 12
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
        playbackStartedAtMs = SystemClock.elapsedRealtime()
        firstOutputWriteLogged = false
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

        try {
            initialMusicVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: -1
            maxMusicVolume = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
        } catch (e: Exception) {
            Log.w(TAG, "Could not query STREAM_MUSIC volume", e)
        }

        // VOXO is a speech overlay mixed over a foreground game's audio. Do not
        // request transient audio focus: that would compete with the game and can
        // make the dub pause until the user returns to VOXO.
        synchronized(trackLock) {
            audioTrack = createAudioTrack()
        }

        playbackJob = playerScope.launch {
            for (queuedChunk in audioChannel) {
                val chunk = queuedChunk.audioData
                if (chunk.isEmpty()) continue

                try {
                    if (isDubbingMuted || currentVolume <= 0.01f) {
                        // Captions remain useful while the user has muted AI speech.
                        queuedChunk.captionText?.takeIf { it.isNotBlank() }?.let {
                            onCaptionReadyForPlayback?.invoke(it)
                        }
                        continue
                    }

                    // Reveal the caption only when its matching PCM first reaches
                    // AudioTrack, not when Gemini's earlier text event arrives.
                    val onFirstPcmWrite: (() -> Unit)? = queuedChunk.captionText
                        ?.takeIf { it.isNotBlank() }
                        ?.let { caption ->
                            {
                                onCaptionReadyForPlayback?.invoke(caption)
                                Unit
                            }
                        }

                    // Keep the model's PCM untouched. AudioTrack applies the selected
                    // dubbing volume exactly once through setVolume().
                    writeChunk(chunk, onFirstPcmWrite)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error preparing or writing audio chunk", e)
                }
            }
        }
    }

    private fun createAudioAttributes(): AudioAttributes {
        // Preserve the known-good #150 route. VOXO's AI speech stays on the
        // assistant/voice-command usage and keeps its direct AudioTrack gain.
        // Do not move it to STREAM_ACCESSIBILITY: that stream was silent on the
        // tested Xiaomi device and broke the working translated output.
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

    private suspend fun writeChunk(data: ByteArray, onFirstPcmWrite: (() -> Unit)? = null) {
        var track = ensureAudioTrack() ?: run {
            Log.w(TAG, "AudioTrack unavailable; dropping stale translated audio chunk")
            return
        }

        var offset = 0
        var lastProgressAt = SystemClock.elapsedRealtime()
        var recoveryAttempted = false
        var captionNotified = false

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
                    if (!captionNotified) {
                        captionNotified = true
                        onFirstPcmWrite?.invoke()
                    }
                    if (!firstOutputWriteLogged) {
                        firstOutputWriteLogged = true
                        val firstWriteDelay = if (playbackStartedAtMs > 0L) {
                            lastProgressAt - playbackStartedAtMs
                        } else {
                            -1L
                        }
                        Log.i(TAG, "First translated PCM reached AudioTrack after " + firstWriteDelay + "ms")
                    }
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

    suspend fun playAudioData(data: ByteArray, captionText: String? = null) {
        if (!isStarted || data.isEmpty()) return
        try {
            audioChannel.send(QueuedPlaybackChunk(data, captionText))
        } catch (_: kotlinx.coroutines.channels.ClosedSendChannelException) {
            // Normal during shutdown: do not report a player stop as an audio failure.
            Log.d(TAG, "Audio output queue closed while stopping the player")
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
        val manager = audioManager ?: return
        if (initialMusicVolume < 0 || maxMusicVolume <= 0) {
            Log.w(TAG, "Original media volume baseline unavailable; not changing system volume")
            return
        }

        try {
            // Only STREAM_MUSIC is attenuated here. VOXO's assistant AudioTrack
            // remains on the known-good independent usage and its own setVolume().
            // A squared curve gives finer control over the quiet range.
            val ratio = if (isMuted) 0f else volumeRatio.coerceIn(0f, 1f)
            val curve = ratio * ratio
            val targetVolume = when {
                ratio <= 0f -> 0
                initialMusicVolume <= 0 -> 0
                else -> (initialMusicVolume * curve)
                    .roundToInt()
                    .coerceIn(1, maxMusicVolume)
            }

            manager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
            val actualVolume = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (actualVolume != targetVolume) {
                Log.w(
                    TAG,
                    "Original media volume was not applied: requested=$targetVolume actual=$actualVolume"
                )
            } else {
                Log.d(
                    TAG,
                    "Original media volume applied: $actualVolume/$maxMusicVolume"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error adjusting original media volume", e)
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
