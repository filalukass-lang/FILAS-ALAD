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
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class AudioPlayerManager(private val context: Context) {
    private data class QueuedAudioChunk(
        val pcmData: ByteArray,
        val isStillCurrent: () -> Boolean
    )

    @Volatile
    private var audioTrack: AudioTrack? = null

    private var audioManager: AudioManager? = null
    private val trackLock = Any()

    private val playerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    // Track queued PCM in bytes so the live path can bound waiting audio by duration,
    // not just by an arbitrary number of model parts.
    private val queuedAudioBytes = AtomicLong(0L)
    private val queuedAudioChunkCount = AtomicInteger(0)
    // Live dubbing must prefer current commentary over replaying a growing stale backlog.
    private val audioChannel = Channel<QueuedAudioChunk>(
        capacity = MAX_QUEUED_AUDIO_CHUNKS,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
        onUndeliveredElement = { dropped ->
            queuedAudioBytes.addAndGet(-dropped.pcmData.size.toLong())
            queuedAudioChunkCount.decrementAndGet()
        }
    )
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
        private const val MAX_QUEUED_AUDIO_CHUNKS = 24
        private const val MAX_QUEUED_AUDIO_DURATION_MS = 1_200L
        private const val MAX_QUEUED_AUDIO_BYTES = SAMPLE_RATE * 2L * MAX_QUEUED_AUDIO_DURATION_MS / 1_000L
        private const val WRITE_STALL_TIMEOUT_MS = 1800L
        private const val MAX_TRACK_RECOVERY_ATTEMPTS = 2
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
                queuedAudioBytes.addAndGet(-queuedChunk.pcmData.size.toLong())
                queuedAudioChunkCount.decrementAndGet()
                if (!queuedChunk.isStillCurrent()) continue
                val chunk = queuedChunk.pcmData
                if (isDubbingMuted || currentVolume <= 0.01f || chunk.isEmpty()) continue

                try {
                    // Keep the model's PCM untouched. AudioTrack applies the selected
                    // dubbing volume exactly once through setVolume().
                    writeChunk(chunk, queuedChunk.isStillCurrent)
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

    private suspend fun writeChunk(data: ByteArray, isStillCurrent: () -> Boolean) {
        var track = ensureAudioTrack() ?: run {
            Log.w(TAG, "AudioTrack unavailable; dropping stale translated audio chunk")
            return
        }

        var offset = 0
        var lastProgressAt = SystemClock.elapsedRealtime()
        var recoveryAttempts = 0

        while (offset < data.size && playerScope.isActive && isStillCurrent()) {
            val written = try {
                synchronized(trackLock) {
                    if (!isStillCurrent()) return
                    track.write(
                        data,
                        offset,
                        data.size - offset,
                        AudioTrack.WRITE_NON_BLOCKING
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "AudioTrack write threw an exception", e)
                AudioTrack.ERROR_DEAD_OBJECT
            }

            // The generation may have changed while AudioTrack.write was returning.
            // Do not recreate a track or retry a chunk that has already been interrupted.
            if (!isStillCurrent()) return

            when {
                written > 0 -> {
                    offset += written
                    recoveryAttempts = 0
                    lastProgressAt = SystemClock.elapsedRealtime()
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
                        if (recoveryAttempts >= MAX_TRACK_RECOVERY_ATTEMPTS) {
                            Log.e(TAG, "AudioTrack remained stalled after $recoveryAttempts recoveries; dropping stale chunk")
                            return
                        }
                        track = recreateAudioTrack(track) ?: return
                        recoveryAttempts++
                        lastProgressAt = now
                    } else {
                        delay(WRITE_RETRY_DELAY_MS)
                    }
                }

                written == AudioTrack.ERROR_DEAD_OBJECT -> {
                    if (recoveryAttempts >= MAX_TRACK_RECOVERY_ATTEMPTS) {
                        Log.e(TAG, "AudioTrack died after $recoveryAttempts recoveries; dropping stale chunk")
                        return
                    }
                    track = recreateAudioTrack(track) ?: return
                    recoveryAttempts++
                    lastProgressAt = SystemClock.elapsedRealtime()
                }

                else -> {
                    Log.e(TAG, "AudioTrack write returned error $written")
                    if (recoveryAttempts >= MAX_TRACK_RECOVERY_ATTEMPTS) return
                    track = recreateAudioTrack(track) ?: return
                    recoveryAttempts++
                    lastProgressAt = SystemClock.elapsedRealtime()
                }
            }
        }
    }

    suspend fun playAudioData(data: ByteArray, isStillCurrent: () -> Boolean) {
        if (!isStarted || data.isEmpty() || !isStillCurrent()) return

        // AudioTrack is configured for mono PCM16. An odd trailing byte is not a
        // complete sample and must not shift sample alignment in the next write.
        val pcmData = if (data.size % 2 == 0) {
            data
        } else {
            Log.w(TAG, "Discarding one incomplete trailing PCM16 byte")
            data.copyOf(data.size - 1)
        }
        if (pcmData.isEmpty()) return

        queuedAudioBytes.addAndGet(pcmData.size.toLong())
        queuedAudioChunkCount.incrementAndGet()
        val result = audioChannel.trySend(QueuedAudioChunk(pcmData, isStillCurrent))
        if (result.isFailure) {
            queuedAudioBytes.addAndGet(-pcmData.size.toLong())
            queuedAudioChunkCount.decrementAndGet()
            Log.d(TAG, "Audio output queue is closed while stopping the player")
            return
        }

        trimQueuedAudioToLatencyBudget()
    }

    /**
     * Keep no more than about 1.2 seconds of translated PCM waiting in the
     * software queue. If the device cannot play as fast as Gemini emits audio,
     * discard the oldest complete parts instead of letting the dub drift further
     * and further behind the live source.
     */
    private fun trimQueuedAudioToLatencyBudget() {
        var droppedChunks = 0
        var queuedBytes = queuedAudioBytes.get()

        // Always preserve the newest part, even if a single model part is longer
        // than the budget. Only evict older complete parts when a newer part exists.
        while (queuedBytes > MAX_QUEUED_AUDIO_BYTES && queuedAudioChunkCount.get() > 1) {
            val result = audioChannel.tryReceive()
            if (!result.isSuccess) break
            val removed = result.getOrNull() ?: break
            queuedBytes = queuedAudioBytes.addAndGet(-removed.pcmData.size.toLong())
            queuedAudioChunkCount.decrementAndGet()
            droppedChunks++
        }

        if (droppedChunks > 0) {
            val queuedDurationMs = queuedBytes.coerceAtLeast(0L) * 1_000L / (SAMPLE_RATE * 2L)
            Log.w(
                TAG,
                "Live audio backlog trimmed: droppedChunks=$droppedChunks, queuedDuration=${queuedDurationMs}ms"
            )
        }
    }

    /**
     * Drops queued and already-written-but-not-presented PCM after Gemini interrupts
     * the turn. The same lock guards non-blocking writes and the hardware flush.
     */
    fun flushPendingAudio() {
        var removedChunks = 0
        while (true) {
            val result = audioChannel.tryReceive()
            if (result.isSuccess) {
                val removed = result.getOrNull() ?: break
                queuedAudioBytes.addAndGet(-removed.pcmData.size.toLong())
                queuedAudioChunkCount.decrementAndGet()
                removedChunks++
            } else {
                break
            }
        }

        synchronized(trackLock) {
            val track = audioTrack
            if (track != null && isStarted) {
                try {
                    track.pause()
                    track.flush()
                    track.play()
                } catch (e: Exception) {
                    Log.e(TAG, "Could not flush interrupted translated audio", e)
                }
            }
        }
        Log.i(TAG, "Flushed interrupted translated audio; removedQueueChunks=$removedChunks")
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
