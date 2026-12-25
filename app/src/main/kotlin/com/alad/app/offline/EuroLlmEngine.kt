package com.alad.app.offline

import java.io.Closeable

/** JNI callback used to publish cumulative, word-boundary-safe partial subtitles. */
internal class EuroLlmPartialSink(private val onPartial: (String) -> Unit) {
    fun emit(text: String) {
        onPartial(text)
    }
}

/** Small JNI wrapper around the llama.cpp library already bundled for VoxNexus. */
internal class EuroLlmBridge {
    external fun load(nativeLibraryDir: String, modelPath: String, threadCount: Int): Long
    external fun translate(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        partialSink: EuroLlmPartialSink
    ): String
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
    fun translate(
        prompt: String,
        maxTokens: Int = DEFAULT_MAX_TOKENS,
        onPartial: (String) -> Unit = {}
    ): String {
        check(handle != 0L) { "EuroLLM is not loaded." }
        require(maxTokens in 16..96) { "EuroLLM output limit must be between 16 and 96 tokens." }
        val sink = EuroLlmPartialSink(onPartial)
        val result = bridge.translate(handle, prompt, maxTokens, sink).trim()
        val errorPrefix = "[[VOXO_EUROLLM_ERROR:"
        if (result.startsWith(errorPrefix) && result.endsWith("]]")) {
            val detail = result.removePrefix(errorPrefix).removeSuffix("]]").trim()
            throw IllegalStateException("EuroLLM inference failed: $detail")
        }
        check(result.isNotBlank()) {
            "EuroLLM returned an empty translation. The GGUF model may be incompatible or its response was empty."
        }
        return result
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
        private const val DEFAULT_MAX_TOKENS = 64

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
