package com.alad.app.offline

/** Receives incremental translation output. Return false to cancel the native operation. */
fun interface PartialListener {
    fun onPartial(text: String): Boolean
}

class NativeResult(
    val text: String,
    val nInputTokens: Int,
    val nOutputTokens: Int,
    val truncated: Boolean,
    val cancelled: Boolean,
    val encodeMs: Double,
    val firstTokenMs: Double,
    val decodeMs: Double,
    val totalMs: Double
)

class VoxNexusMtException(val status: Int, message: String) : RuntimeException(message)

internal object NativeBridge {
    init { System.loadLibrary("voxnexus_mt_jni") }

    @JvmStatic external fun init(libDir: String, modelPath: String, nThreads: Int, nThreadsBatch: Int): Long
    @JvmStatic external fun free(handle: Long)
    @JvmStatic external fun languages(handle: Long): Array<String>
    @JvmStatic external fun translate(handle: Long, text: String, source: String, target: String, listener: PartialListener?): NativeResult
    @JvmStatic external fun cancel(handle: Long)
    @JvmStatic external fun version(): String
    @JvmStatic external fun cpuVariant(): String
}

/** One native model handle. Calls must be serialized by the caller. */
class VoxNexusEngine private constructor(private val handle: Long) : AutoCloseable {
    val languages: List<String> = NativeBridge.languages(handle).toList()

    fun translate(text: String, source: String, target: String, listener: PartialListener? = null): NativeResult =
        NativeBridge.translate(handle, text, source, target, listener)

    fun cancel() = NativeBridge.cancel(handle)

    override fun close() = NativeBridge.free(handle)

    companion object {
        val version: String get() = NativeBridge.version()
        val cpuVariant: String get() = NativeBridge.cpuVariant()

        fun open(nativeLibraryDir: String, modelPath: String): VoxNexusEngine =
            VoxNexusEngine(NativeBridge.init(nativeLibraryDir, modelPath, 0, 0))
    }
}
