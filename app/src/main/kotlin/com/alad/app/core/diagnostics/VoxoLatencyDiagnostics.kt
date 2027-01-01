package com.alad.app.core.diagnostics

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class VoxoLatencySnapshot(
    val isRunning: Boolean = false,
    val statusMessage: String = "Měření není spuštěné.",
    val capturedFrames: Long = 0L,
    val capturedBytes: Long = 0L,
    val inputQueueChunks: Int = 0,
    val inputQueueHighWater: Int = 0,
    val maxInputQueueWaitMs: Long = 0L,
    val inputFramesSent: Long = 0L,
    val inputFramesDropped: Long = 0L,
    val websocketQueueHighWaterBytes: Long = 0L,
    val outputTextUpdates: Long = 0L,
    val outputAudioParts: Long = 0L,
    val firstTextLatencyMs: Long? = null,
    val firstAudioLatencyMs: Long? = null,
    val decodeQueueParts: Int = 0,
    val decodeQueueDurationMs: Long = 0L,
    val decodeQueueHighWaterMs: Long = 0L,
    val decodeQueueRejected: Long = 0L,
    val decodedAudioBytes: Long = 0L,
    val playerQueueParts: Int = 0,
    val playerQueueDurationMs: Long = 0L,
    val playerQueueHighWaterMs: Long = 0L,
    val playerChunksWritten: Long = 0L,
    val audioTrackBytesWritten: Long = 0L,
    val audioTrackWriteMaxMs: Long = 0L,
    val logEventsDropped: Long = 0L
)

/**
 * Passive measurements only: timestamps, queue counts and PCM byte lengths.
 * Never stores audio samples, captions, or API keys. Diagnostic writes happen
 * on a dedicated IO worker so the audio callbacks do not perform file IO.
 */
object VoxoLatencyDiagnostics {
    private const val LOG_DIR = "voxo-diagnostics"
    private const val OUTPUT_SAMPLE_RATE = 24_000
    private val lock = Any()
    private val mutableSnapshot = MutableStateFlow(VoxoLatencySnapshot())
    val snapshot: StateFlow<VoxoLatencySnapshot> = mutableSnapshot.asStateFlow()

    @Volatile
    private var enabled = false

    private var firstInputSentAtMs = 0L
    private var eventChannel: Channel<String>? = null
    private var writerJob: Job? = null
    private var writerScope: CoroutineScope? = null
    private var currentLogFile: File? = null

    fun start(context: Context) {
        synchronized(lock) {
            if (enabled) return
            val directory = File(context.applicationContext.filesDir, LOG_DIR)
            if (!directory.exists() && !directory.mkdirs()) {
                mutableSnapshot.value = VoxoLatencySnapshot(
                    statusMessage = "Nepodařilo se vytvořit úložiště diagnostiky."
                )
                return
            }

            val file = File(directory, "voxo-latency-" + System.currentTimeMillis() + ".csv")
            val channel = Channel<String>(capacity = 4096)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            currentLogFile = file
            eventChannel = channel
            writerScope = scope
            firstInputSentAtMs = 0L
            enabled = true
            mutableSnapshot.value = VoxoLatencySnapshot(
                isRunning = true,
                statusMessage = "Měření běží. Připoj online dabing a pusť YouTube."
            )

            writerJob = scope.launch {
                try {
                    file.bufferedWriter(Charsets.UTF_8).use { writer ->
                        writer.appendLine("elapsed_realtime_ms,event,details")
                        var bufferedLines = 0
                        for (line in channel) {
                            writer.appendLine(line)
                            bufferedLines++
                            if (bufferedLines >= 10) {
                                writer.flush()
                                bufferedLines = 0
                            }
                        }
                        writer.flush()
                    }
                } catch (error: Exception) {
                    synchronized(lock) {
                        mutableSnapshot.value = mutableSnapshot.value.copy(
                            statusMessage = "Chyba zápisu diagnostiky: " + error.message
                        )
                    }
                }
            }
        }
        event("diagnostics_started", "input=PCM16_mono_16kHz;output=PCM16_mono_24kHz;audio_content=not_recorded")
    }

    fun stop() {
        val channel = synchronized(lock) {
            if (!enabled) return
            enabled = false
            mutableSnapshot.value = mutableSnapshot.value.copy(
                isRunning = false,
                statusMessage = "Měření zastaveno. Soubor je připravený k exportu."
            )
            val snapshot = mutableSnapshot.value
            val summary = listOf(
                "captured_frames=${snapshot.capturedFrames}",
                "captured_bytes=${snapshot.capturedBytes}",
                "input_queue_high_water=${snapshot.inputQueueHighWater}",
                "input_queue_max_wait_ms=${snapshot.maxInputQueueWaitMs}",
                "input_sent=${snapshot.inputFramesSent}",
                "input_dropped=${snapshot.inputFramesDropped}",
                "websocket_queue_high_water_bytes=${snapshot.websocketQueueHighWaterBytes}",
                "first_text_latency_ms=${snapshot.firstTextLatencyMs ?: -1L}",
                "first_audio_latency_ms=${snapshot.firstAudioLatencyMs ?: -1L}",
                "decode_queue_high_water_ms=${snapshot.decodeQueueHighWaterMs}",
                "decode_queue_rejected=${snapshot.decodeQueueRejected}",
                "output_audio_parts=${snapshot.outputAudioParts}",
                "player_queue_high_water_ms=${snapshot.playerQueueHighWaterMs}",
                "audio_track_bytes_written=${snapshot.audioTrackBytesWritten}",
                "audio_track_write_max_ms=${snapshot.audioTrackWriteMaxMs}",
                "diagnostic_events_dropped=${snapshot.logEventsDropped}"
            ).joinToString(";")
            eventChannel?.trySend(csvRow(SystemClock.elapsedRealtime(), "diagnostics_summary", summary))
            eventChannel.also { eventChannel = null }
        }
        channel?.close()
    }

    suspend fun readCompletedReport(): String? {
        val (job, file) = synchronized(lock) { writerJob to currentLogFile }
        job?.join()
        return withContext(Dispatchers.IO) {
            file?.takeIf { it.isFile && it.length() > 0L }?.readText(Charsets.UTF_8)
        }
    }

    fun recordGeminiSessionStarted() {
        if (!enabled) return
        synchronized(lock) { firstInputSentAtMs = 0L }
        event("gemini_session_started", "")
    }

    fun recordInputCaptured(bytes: Long) {
        if (!enabled) return
        update { it.copy(capturedFrames = it.capturedFrames + 1L, capturedBytes = it.capturedBytes + bytes) }
        val count = mutableSnapshot.value.capturedFrames
        if (count == 1L || count % 10L == 0L) {
            event("input_capture_sample", "frames=$count;total_bytes=" + mutableSnapshot.value.capturedBytes)
        }
    }

    fun recordInputEnqueued() {
        if (!enabled) return
        var depth = 0
        update {
            depth = it.inputQueueChunks + 1
            it.copy(inputQueueChunks = depth, inputQueueHighWater = maxOf(it.inputQueueHighWater, depth))
        }
        if (depth >= 2) event("input_queue_depth", "pending_frames=$depth")
    }

    fun recordInputDequeued(queuedAtElapsedRealtimeMs: Long) {
        if (!enabled) return
        val waitMs = (SystemClock.elapsedRealtime() - queuedAtElapsedRealtimeMs).coerceAtLeast(0L)
        update {
            it.copy(
                inputQueueChunks = (it.inputQueueChunks - 1).coerceAtLeast(0),
                maxInputQueueWaitMs = maxOf(it.maxInputQueueWaitMs, waitMs)
            )
        }
        if (waitMs >= 50L) event("input_queue_wait", "wait_ms=$waitMs")
    }

    fun recordInputDropped(bytes: Long) {
        if (!enabled) return
        update {
            it.copy(
                inputQueueChunks = (it.inputQueueChunks - 1).coerceAtLeast(0),
                inputFramesDropped = it.inputFramesDropped + 1L
            )
        }
        event("input_frame_undelivered", "bytes=$bytes")
    }

    fun recordInputSent(websocketQueueBytes: Long) {
        if (!enabled) return
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (firstInputSentAtMs == 0L) firstInputSentAtMs = now
            mutableSnapshot.value = mutableSnapshot.value.copy(
                inputFramesSent = mutableSnapshot.value.inputFramesSent + 1L,
                websocketQueueHighWaterBytes = maxOf(mutableSnapshot.value.websocketQueueHighWaterBytes, websocketQueueBytes)
            )
        }
        event("input_sent_to_gemini", "websocket_queue_bytes=$websocketQueueBytes")
    }

    fun recordGeminiTextReceived(charCount: Int) {
        if (!enabled) return
        val latency = synchronized(lock) {
            if (firstInputSentAtMs > 0L) (SystemClock.elapsedRealtime() - firstInputSentAtMs).coerceAtLeast(0L) else null
        }
        update {
            it.copy(
                outputTextUpdates = it.outputTextUpdates + 1L,
                firstTextLatencyMs = it.firstTextLatencyMs ?: latency
            )
        }
        event("gemini_text_received", "chars=$charCount;first_response_ms=" + (latency ?: -1L))
    }

    fun recordGeminiAudioPartReceived(estimatedPcmBytes: Long) {
        if (!enabled) return
        val latency = synchronized(lock) {
            if (firstInputSentAtMs > 0L) (SystemClock.elapsedRealtime() - firstInputSentAtMs).coerceAtLeast(0L) else null
        }
        update {
            it.copy(
                outputAudioParts = it.outputAudioParts + 1L,
                firstAudioLatencyMs = it.firstAudioLatencyMs ?: latency
            )
        }
        event(
            "gemini_audio_part_received",
            "estimated_pcm_bytes=$estimatedPcmBytes;estimated_audio_ms=" + pcm16MonoDurationMs(estimatedPcmBytes, OUTPUT_SAMPLE_RATE) + ";first_response_ms=" + (latency ?: -1L)
        )
    }

    fun recordDecodeQueueEnqueued(estimatedPcmBytes: Long) {
        if (!enabled) return
        var pendingMs = 0L
        var parts = 0
        val partMs = pcm16MonoDurationMs(estimatedPcmBytes, OUTPUT_SAMPLE_RATE)
        update {
            pendingMs = it.decodeQueueDurationMs + partMs
            parts = it.decodeQueueParts + 1
            it.copy(
                decodeQueueParts = parts,
                decodeQueueDurationMs = pendingMs,
                decodeQueueHighWaterMs = maxOf(it.decodeQueueHighWaterMs, pendingMs)
            )
        }
        event("decode_queue_enqueued", "parts=$parts;pending_audio_ms=$pendingMs;part_audio_ms=$partMs")
    }

    fun recordDecodeQueueDequeued(estimatedPcmBytes: Long, queuedAtElapsedRealtimeMs: Long) {
        if (!enabled) return
        val waitMs = (SystemClock.elapsedRealtime() - queuedAtElapsedRealtimeMs).coerceAtLeast(0L)
        val duration = pcm16MonoDurationMs(estimatedPcmBytes, OUTPUT_SAMPLE_RATE)
        var pendingMs = 0L
        var parts = 0
        update {
            pendingMs = (it.decodeQueueDurationMs - duration).coerceAtLeast(0L)
            parts = (it.decodeQueueParts - 1).coerceAtLeast(0)
            it.copy(
                decodeQueueParts = parts,
                decodeQueueDurationMs = pendingMs
            )
        }
        event("decode_queue_dequeued", "parts=$parts;pending_audio_ms=$pendingMs;part_audio_ms=$duration;wait_ms=$waitMs")
    }

    fun recordDecodeQueueRejected(estimatedPcmBytes: Long) {
        if (!enabled) return
        val duration = pcm16MonoDurationMs(estimatedPcmBytes, OUTPUT_SAMPLE_RATE)
        update {
            it.copy(
                decodeQueueParts = (it.decodeQueueParts - 1).coerceAtLeast(0),
                decodeQueueDurationMs = (it.decodeQueueDurationMs - duration).coerceAtLeast(0L),
                decodeQueueRejected = it.decodeQueueRejected + 1L
            )
        }
        event("decode_queue_rejected", "estimated_audio_ms=$duration")
    }

    fun recordOutputAudioDecoded(bytes: Long) {
        if (!enabled) return
        update { it.copy(decodedAudioBytes = it.decodedAudioBytes + bytes) }
        event("output_audio_decoded", "pcm_bytes=$bytes;audio_ms=" + pcm16MonoDurationMs(bytes, OUTPUT_SAMPLE_RATE))
    }

    fun recordPlayerEnqueued(bytes: Long) {
        if (!enabled) return
        var pendingMs = 0L
        var parts = 0
        val partMs = pcm16MonoDurationMs(bytes, OUTPUT_SAMPLE_RATE)
        update {
            pendingMs = it.playerQueueDurationMs + partMs
            parts = it.playerQueueParts + 1
            it.copy(
                playerQueueParts = parts,
                playerQueueDurationMs = pendingMs,
                playerQueueHighWaterMs = maxOf(it.playerQueueHighWaterMs, pendingMs)
            )
        }
        event("player_queue_enqueued", "parts=$parts;pending_audio_ms=$pendingMs;part_audio_ms=$partMs")
    }

    fun recordPlayerDequeued(bytes: Long) {
        if (!enabled) return
        val duration = pcm16MonoDurationMs(bytes, OUTPUT_SAMPLE_RATE)
        var pendingMs = 0L
        var parts = 0
        update {
            pendingMs = (it.playerQueueDurationMs - duration).coerceAtLeast(0L)
            parts = (it.playerQueueParts - 1).coerceAtLeast(0)
            it.copy(
                playerQueueParts = parts,
                playerQueueDurationMs = pendingMs
            )
        }
        event("player_queue_dequeued", "parts=$parts;pending_audio_ms=$pendingMs;part_audio_ms=$duration")
    }

    fun recordPlayerQueueDiscarded(bytes: Long) {
        if (!enabled) return
        val duration = pcm16MonoDurationMs(bytes, OUTPUT_SAMPLE_RATE)
        update {
            it.copy(
                playerQueueParts = (it.playerQueueParts - 1).coerceAtLeast(0),
                playerQueueDurationMs = (it.playerQueueDurationMs - duration).coerceAtLeast(0L)
            )
        }
        event("player_queue_discarded", "audio_ms=$duration")
    }

    fun recordAudioTrackWrite(inputBytes: Long, writtenBytes: Long, durationMs: Long) {
        if (!enabled) return
        update {
            it.copy(
                playerChunksWritten = it.playerChunksWritten + 1L,
                audioTrackBytesWritten = it.audioTrackBytesWritten + writtenBytes,
                audioTrackWriteMaxMs = maxOf(it.audioTrackWriteMaxMs, durationMs)
            )
        }
        event(
            "audio_track_write",
            "input_bytes=$inputBytes;written_bytes=$writtenBytes;write_call_ms=$durationMs;accepted_audio_ms=" + pcm16MonoDurationMs(writtenBytes, OUTPUT_SAMPLE_RATE)
        )
    }

    private inline fun update(transform: (VoxoLatencySnapshot) -> VoxoLatencySnapshot) {
        synchronized(lock) {
            mutableSnapshot.value = transform(mutableSnapshot.value)
        }
    }

    private fun event(name: String, details: String) {
        val channel = synchronized(lock) { if (enabled) eventChannel else null } ?: return
        if (channel.trySend(csvRow(SystemClock.elapsedRealtime(), name, details)).isFailure) {
            update { it.copy(logEventsDropped = it.logEventsDropped + 1L) }
        }
    }

    private fun csvRow(elapsedMs: Long, event: String, details: String): String =
        "$elapsedMs,${csv(event)},${csv(details)}"

    private fun csv(value: String): String = "\"${value.replace("\"", "\"\"")}\""

    internal fun estimateBase64DecodedBytes(base64: String): Long {
        if (base64.isEmpty()) return 0L
        val padding = when {
            base64.endsWith("==") -> 2L
            base64.endsWith("=") -> 1L
            else -> 0L
        }
        return (base64.length.toLong() * 3L / 4L - padding).coerceAtLeast(0L)
    }

    internal fun pcm16MonoDurationMs(bytes: Long, sampleRate: Int): Long {
        if (bytes <= 0L || sampleRate <= 0) return 0L
        return bytes * 1000L / (sampleRate.toLong() * 2L)
    }
}
