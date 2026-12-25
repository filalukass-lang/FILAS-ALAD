package com.alad.app.core.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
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
        private const val MIN_CAPTURE_RMS = 90f
        private const val QUIET_FALLBACK_CHUNKS = 35 // 3.5s of quiet at 100ms per audio frame
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(
        mediaProjection: MediaProjection,
        appUid: Int,
        useMicrophone: Boolean = false
    ): AudioRecord? {
        var recorder: AudioRecord? = null
        return try {
            val format = AudioFormat.Builder()
                .setEncoding(AUDIO_FORMAT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(CHANNEL_CONFIG)
                .build()

            // Keep the existing shallow 200ms AudioRecord buffer unchanged.
            val bufferSize = maxOf(MIN_BUFFER_SIZE, CHUNK_SIZE * 2)
            val builder = AudioRecord.Builder().setAudioFormat(format)
            if (useMicrophone) {
                // Offline-only fallback for games that block playback capture.
                // The caller must play the source audio through the phone speaker.
                builder.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            } else {
                val configBuilder = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                if (appUid > 0) configBuilder.excludeUid(appUid)
                builder.setAudioPlaybackCaptureConfig(configBuilder.build())
            }
            val created = builder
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
        enableMicrophoneFallback: Boolean = false,
        onCaptureStatus: (String) -> Unit = {},
        onAudioData: (ByteArray) -> Unit
    ): Boolean {
        if (isRecording) return true

        val playbackRecorder = createRecorder(mediaProjection, appUid, useMicrophone = false)
        val microphoneRecorder = if (playbackRecorder == null && enableMicrophoneFallback) {
            createRecorder(mediaProjection, appUid, useMicrophone = true)
        } else {
            null
        }
        val startedUsingMicrophone = playbackRecorder == null && microphoneRecorder != null
        val initialRecorder = playbackRecorder ?: microphoneRecorder ?: return false
        audioRecord = initialRecorder
        if (startedUsingMicrophone) {
            runCatching { onCaptureStatus("Offline: interní zvuk hry není dostupný. Používám mikrofon; přehrávej zvuk z reproduktoru telefonu.") }
        } else if (enableMicrophoneFallback) {
            runCatching { onCaptureStatus("Offline: čekám na zvuk hry…") }
        }
        isRecording = true
        Log.d(TAG, "AudioPlaybackCapture started successfully. Recording state: ${initialRecorder.recordingState}")

        val worker = Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buffer = ByteArray(CHUNK_SIZE)
            var chunksRead = 0
            var consecutiveRecoveryFailures = 0
            var activeRecorder: AudioRecord? = initialRecorder
            var usingMicrophone = startedUsingMicrophone
            var quietChunks = 0
            var microphoneQuietChunks = 0
            var captureStatusReported = startedUsingMicrophone
            var microphoneSilenceReported = false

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
                            delayMs = delayMs,
                            useMicrophone = usingMicrophone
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
                            val frame = buffer.copyOf(read)
                            if (enableMicrophoneFallback) {
                                val rms = AudioUtils.calculateRms(frame)
                                if (!usingMicrophone) {
                                    if (rms < MIN_CAPTURE_RMS) quietChunks++ else {
                                        quietChunks = 0
                                        if (!captureStatusReported) {
                                            captureStatusReported = true
                                            runCatching { onCaptureStatus("Offline: zvuk hry zachycen, rozpoznávám angličtinu…") }
                                        }
                                    }

                                    // Some games mark playback as non-capturable. AudioRecord can
                                    // still start successfully but deliver only silence. Switch
                                    // once to the microphone instead of leaving VOXO silently idle.
                                    if (quietChunks >= QUIET_FALLBACK_CHUNKS) {
                                        val micRecorder = createRecorder(mediaProjection, appUid, useMicrophone = true)
                                        if (micRecorder != null && isRecording) {
                                            val previousRecorder = activeRecorder
                                            activeRecorder = micRecorder
                                            synchronized(this) {
                                                if (isRecording) audioRecord = micRecorder
                                            }
                                            releaseRecorder(previousRecorder)
                                            usingMicrophone = true
                                            quietChunks = 0
                                            runCatching {
                                                onCaptureStatus("Offline: hra neposílá zachytitelný interní zvuk. VOXO přešlo na mikrofon; použij reproduktor telefonu.")
                                            }
                                        } else {
                                            if (micRecorder != null) releaseRecorder(micRecorder)
                                            quietChunks = 0
                                            runCatching {
                                                onCaptureStatus("Offline: interní zvuk hry je tichý a mikrofonní záloha se nespustila. Zkontroluj oprávnění mikrofonu.")
                                            }
                                        }
                                    }
                                } else {
                                    if (rms < MIN_CAPTURE_RMS) microphoneQuietChunks++ else {
                                        microphoneQuietChunks = 0
                                        if (!captureStatusReported) {
                                            captureStatusReported = true
                                            runCatching { onCaptureStatus("Offline: mikrofon zachycuje zvuk, rozpoznávám angličtinu…") }
                                        }
                                    }
                                    if (microphoneQuietChunks >= QUIET_FALLBACK_CHUNKS && !microphoneSilenceReported) {
                                        microphoneSilenceReported = true
                                        runCatching { onCaptureStatus("Offline: mikrofon zatím neslyší zvuk hry. Zvyš hlasitost a přehrávej hru přes reproduktor telefonu.") }
                                    }
                                }
                            }
                            try {
                                onAudioData(frame)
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
                                delayMs = delayMs,
                                useMicrophone = usingMicrophone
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
        delayMs: Long,
        useMicrophone: Boolean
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
            val replacement = createRecorder(mediaProjection, appUid, useMicrophone = useMicrophone) ?: return null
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
