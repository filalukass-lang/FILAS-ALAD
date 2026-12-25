package com.alad.app.offline

import java.io.Closeable

/** Small JNI wrapper around the llama.cpp library already bundled for VoxNexus. */
internal class EuroLlmBridge {
    external fun load(nativeLibraryDir: String, modelPath: String, threadCount: Int): Long
    external fun translate(handle: Long, prompt: String, maxTokens: Int): String
    external fun cancel(handle: Long)
    external fun close(handle: Long)

    companion object {
        init { System.loadLibrary("eurollm_jni") }
    }
}

/** Optional context-aware Czech translator backed by a user-imported EuroLLM GGUF. */
class EuroLlmEngine private constructor(
    private val bridge: EuroLlmBridge,
    private var handle: Long
) : Closeable {
    @Synchronized
    fun translate(prompt: String): String {
        check(handle != 0L) { "EuroLLM is not loaded." }
        return bridge.translate(handle, prompt, 180).trim()
    }

    fun cancel() {
        val current = handle
        if (current != 0L) bridge.cancel(current)
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            bridge.close(handle)
            handle = 0L
        }
    }

    companion object {
        fun open(nativeLibraryDir: String, modelPath: String, threadCount: Int = 3): EuroLlmEngine {
            val bridge = EuroLlmBridge()
            val handle = bridge.load(nativeLibraryDir, modelPath, threadCount)
            check(handle != 0L) {
                "EuroLLM could not be loaded. Check the GGUF file and available memory."
            }
            return EuroLlmEngine(bridge, handle)
        }
    }
}
