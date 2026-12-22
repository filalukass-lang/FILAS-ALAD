package com.alad.app.core.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.util.Log

class AudioCaptureManager {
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
        const val CHUNK_SIZE = 3200 // 100ms of 16kHz 16-bit mono PCM, recommended by Gemini 4 Live Translate
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun startCapture(
        mediaProjection: MediaProjection,
        appUid: Int,
        onAudioData: (ByteArray) -> Unit
    ) {
        if (isRecording) return

        var recorder: AudioRecord? = null
        try {
            val configBuilder = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)

            if (appUid > 0) {
                configBuilder.excludeUid(appUid)
            }

            val config = configBuilder.build()

            val format = AudioFormat.Builder()
                .setEncoding(AUDIO_FORMAT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(CHANNEL_CONFIG)
                .build()

            // Keep enough AudioRecord headroom for two 100ms chunks without a needlessly deep input buffer.
            val bufferSize = maxOf(MIN_BUFFER_SIZE, CHUNK_SIZE * 2)

            val createdRecorder = AudioRecord.Builder()
                .setAudioFormat(format)
                .setAudioPlaybackCaptureConfig(config)
                .setBufferSizeInBytes(bufferSize)
                .build()
            recorder = createdRecorder

            if (createdRecorder.state != AudioRecord.STATE_INITIALIZED) {
                Log.e(TAG, "AudioRecord failed to initialize! State: ${createdRecorder.state}")
                createdRecorder.release()
                recorder = null
                return
            }

            createdRecorder.startRecording()
            audioRecord = createdRecorder
            isRecording = true
            Log.d(TAG, "AudioPlaybackCapture started successfully. Recording state: ${createdRecorder.recordingState}")

            val worker = Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
                val buffer = ByteArray(CHUNK_SIZE)
                var chunksRead = 0

                try {
                    while (isRecording) {
                        val read = try {
                            createdRecorder.read(buffer, 0, buffer.size)
                        } catch (e: Exception) {
                            if (isRecording) {
                                Log.e(TAG, "AudioRecord read failed", e)
                            }
                            break
                        }

                        when {
                            read > 0 -> {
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
                                if (isRecording) {
                                    Log.e(TAG, "AudioRecord returned read error: $read")
                                }
                                break
                            }
                            else -> {
                                // Avoid a tight CPU loop if AudioRecord temporarily returns no data.
                                try {
                                    Thread.sleep(5)
                                } catch (_: InterruptedException) {
                                    Thread.currentThread().interrupt()
                                    break
                                }
                            }
                        }
                    }
                } finally {
                    if (isRecording) {
                        Log.w(TAG, "Audio capture thread ended unexpectedly")
                        isRecording = false
                    }
                    if (captureThread === Thread.currentThread()) {
                        captureThread = null
                    }
                }
            }, "AudioCaptureThread")
            captureThread = worker
            worker.start()
        } catch (e: Exception) {
            isRecording = false
            try {
                recorder?.let { failedRecorder ->
                    if (failedRecorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        failedRecorder.stop()
                    }
                    failedRecorder.release()
                }
            } catch (releaseError: Exception) {
                Log.w(TAG, "Error releasing AudioRecord after startup failure", releaseError)
            }
            audioRecord = null
            Log.e(TAG, "Error starting capture", e)
        }
    }

    @Synchronized
    fun stopCapture() {
        isRecording = false
        val recorder = audioRecord
        audioRecord = null

        if (recorder != null) {
            try {
                if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    // stop() unblocks a blocking AudioRecord.read() on the capture thread.
                    recorder.stop()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping audioRecord", e)
            }
        }

        val worker = captureThread
        captureThread = null
        if (worker != null && worker !== Thread.currentThread()) {
            try {
                worker.join(750)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        if (recorder != null) {
            try {
                recorder.release()
            } catch (e: Exception) {
                Log.w(TAG, "Error releasing audioRecord", e)
            }
        }
    }
}
