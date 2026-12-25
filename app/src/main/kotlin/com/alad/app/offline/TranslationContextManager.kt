package com.alad.app.offline

import java.util.ArrayDeque

/**
 * Short rolling dialogue memory for offline localization.
 *
 * VoxNexus is a translation model and cannot consume system prompts, so it receives
 * the current utterance only. EuroLLM is instruction-tuned and receives bounded
 * dialogue context plus translation/localization rules.
 */
class TranslationContextManager(private val enabled: Boolean) {
    private data class Turn(val source: String, val czech: String)
    private val history = ArrayDeque<Turn>()

    @Synchronized
    fun remember(source: String, czech: String) {
        if (!enabled || source.isBlank() || czech.isBlank()) return
        history.addLast(Turn(source.trim(), czech.trim()))
        while (history.size > MAX_TURNS) history.removeFirst()
    }

    @Synchronized
    fun buildEuroLlmPrompt(source: String, sourceLanguage: String): String {
        val languageName = when (sourceLanguage) {
            "en" -> "English"
            "ru" -> "Russian"
            else -> error("Unsupported EuroLLM source language: $sourceLanguage")
        }

        // Match the exact ChatML translation pattern published in the official
        // EuroLLM-1.7B-Instruct model card. Keep subtitle prompts short and avoid
        // extra persona/context instructions that can derail this MT fine-tune.
        return buildString {
            append("<|im_start|>system\n<|im_end|>\n")
            append("<|im_start|>user\n")
            append("Translate the following ").append(languageName).append(" source text to Czech:\n")
            append(languageName).append(": ").append(source.trim().take(MAX_SOURCE_CHARS)).append("\n")
            append("Czech: <|im_end|>\n")
            append("<|im_start|>assistant\n")
        }
    }

    fun cleanOutput(raw: String): String {
        var result = raw.trim()
        result = result.replace(Regex("(?i)^(czech|čeština|český překlad)\\s*:\\s*"), "")
        result = result.trim().trim('"', '“', '”', '„', ' ')
        result = result.replace(Regex("\\s+"), " ")
        return result
    }

    @Synchronized
    fun clear() = history.clear()

    companion object {
        private const val MAX_TURNS = 2
        private const val MAX_SOURCE_CHARS = 420
    }
}
