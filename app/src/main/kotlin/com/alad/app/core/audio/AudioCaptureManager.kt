package com.alad.app.core.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.util.Log

class AudioCaptureManager {
    @Volatile
    private var audioRecord: AudioRecord? = null

    @Volatile
    private var captureThread: Thread? = null

    @Volatile
    private var isRecording = false

    companion object {
        private const val TAG = "AudioCaptureManager"
        const val SAMPLE_RATE = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        val MIN_BUFFER_SIZE = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        const val CHUNK_SIZE = 3200 // 100ms of 16kHz 16-bit mono PCM; keep the current low-latency input format.
        private const val RECOVERY_BASE_DELAY_MS = 250L
        private const val RECOVERY_MAX_DELAY_MS = 5_000L
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(mediaProjection: MediaProjection, appUid: Int): AudioRecord? {
        var recorder: AudioRecord? = null
        return try {
            val configBuilder = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)

            if (appUid > 0) configBuilder.excludeUid(appUid)

            val config = configBuilder.build()
            val format = AudioFormat.Builder()
                .setEncoding(AUDIO_FORMAT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(CHANNEL_CONFIG)
                .build()

            // Keep the existing shallow 200ms AudioRecord buffer unchanged.
            val bufferSize = maxOf(MIN_BUFFER_SIZE, CHUNK_SIZE * 2)
            val created = AudioRecord.Builder()
                .setAudioFormat(format)
                .setAudioPlaybackCaptureConfig(config)
                .setBufferSizeInBytes(bufferSize)
                .build()
            recorder = created

            if (created.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize! State: ${created.state}")
                created.release()
                return null
            }

            created.startRecording()
            if (created.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                Log.e(TAG, "AudioRecord did not enter RECORDSTATE_RECORDING")
                created.release()
                return null
            }
            created
        } catch (e: Exception) {
            try {
                recorder?.release()
            } catch (_: Exception) {
            }
            Log.e(TAG, "Could not create or start AudioRecord", e)
            null
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun startCapture(
        mediaProjection: MediaProjection,
        appUid: Int,
        onAudioData: (ByteArray) -> Unit
    ): Boolean {
        if (isRecording) return true

        val initialRecorder = createRecorder(mediaProjection, appUid) ?: return false
        audioRecord = initialRecorder
        isRecording = true
        Log.d(TAG, "AudioPlaybackCapture started successfully. Recording state: ${initialRecorder.recordingState}")

        val worker = Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ByteArray(CHUNK_SIZE)
            var chunksRead = 0
            var consecutiveRecoveryFailures = 0
            var activeRecorder: AudioRecord? = initialRecorder

            try {
                while (isRecording) {
                    val currentRecorder = activeRecorder
                    if (currentRecorder == null) {
                        consecutiveRecoveryFailures++
                        val delayMs = recoveryDelay(consecutiveRecoveryFailures)
                        activeRecorder = restartRecorder(
                            mediaProjection,
                            appUid,
                            failedRecorder = null,
                            delayMs = delayMs
                        )
                        continue
                    }

                    val read = try {
                        currentRecorder.read(buffer, 0, buffer.size)
                    } catch (e: Exception) {
                        if (isRecording) Log.e(TAG, "AudioRecord read threw; attempting recovery", e)
                        AudioRecord.ERROR_DEAD_OBJECT
                    }

                    when {
                        read > 0 -> {
                            consecutiveRecoveryFailures = 0
                            chunksRead++
                            if (chunksRead % 100 == 0) {
                                Log.d(TAG, "Captured 100 chunks of size $read ($CHUNK_SIZE expected)")
                            }
                            try {
                                onAudioData(buffer.copyOf(read))
                            } catch (e: Exception) {
                                Log.e(TAG, "Audio callback failed; stopping capture thread", e)
                                break
                            }
                        }

                        read < 0 -> {
                            if (!isRecording) break
                            consecutiveRecoveryFailures++
                            val delayMs = recoveryDelay(consecutiveRecoveryFailures)
                            Log.w(
                                TAG,
                                "AudioRecord read error $read; rebuilding capture (attempt $consecutiveRecoveryFailures)"
                            )
                            activeRecorder = restartRecorder(
                                mediaProjection,
                                appUid,
                                failedRecorder = currentRecorder,
                                delayMs = delayMs
                            )
                        }

                        else -> {
                            try {
                                Thread.sleep(5)
                            } catch (_: InterruptedException) {
                                if (!isRecording) break
                            }
                        }
                    }
                }
            } finally {
                var recorderToRelease: AudioRecord? = null
                synchronized(this) {
                    if (isRecording) {
                        Log.w(TAG, "Audio capture worker ended unexpectedly")
                        isRecording = false
                    }
                    if (activeRecorder != null && audioRecord === activeRecorder) {
                        recorderToRelease = audioRecord
                        audioRecord = null
                    }
                    if (captureThread === Thread.currentThread()) {
                        captureThread = null
                    }
                }
                releaseRecorder(recorderToRelease)
            }
        }, "AudioCaptureThread")

        captureThread = worker
        worker.start()
        return true
    }

    private fun recoveryDelay(attempt: Int): Long {
        val exponent = (attempt - 1).coerceIn(0, 4)
        return (RECOVERY_BASE_DELAY_MS * (1L shl exponent)).coerceAtMost(RECOVERY_MAX_DELAY_MS)
    }

    private fun restartRecorder(
        mediaProjection: MediaProjection,
        appUid: Int,
        failedRecorder: AudioRecord?,
        delayMs: Long
    ): AudioRecord? {
        synchronized(this) {
            if (!isRecording) return null
            if (failedRecorder != null && audioRecord === failedRecorder) {
                audioRecord = null
            }
        }

        releaseRecorder(failedRecorder)

        try {
            Thread.sleep(delayMs)
        } catch (_: InterruptedException) {
            if (!isRecording) return null
        }

        synchronized(this) {
            if (!isRecording) return null
            val replacement = createRecorder(mediaProjection, appUid) ?: return null
            if (!isRecording) {
                releaseRecorder(replacement)
                return null
            }
            audioRecord = replacement
            Log.i(TAG, "AudioRecord capture recovered and resumed")
            return replacement
        }
    }

    private fun releaseRecorder(recorder: AudioRecord?) {
        if (recorder == null) return
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (_: Exception) {
        }
        try {
            recorder.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing AudioRecord", e)
        }
    }

    fun stopCapture() {
        val (recorder, worker) = synchronized(this) {
            isRecording = false
            val activeRecorder = audioRecord
            audioRecord = null
            val activeThread = captureThread
            captureThread = null
            activeRecorder to activeThread
        }

        try {
            if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                // stop() unblocks a blocking AudioRecord.read() on the capture thread.
                recorder.stop()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping audioRecord", e)
        }

        worker?.interrupt()
        if (worker != null && worker !== Thread.currentThread()) {
            try {
                worker.join(750)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        try {
            recorder?.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing audioRecord", e)
        }
    }
}
