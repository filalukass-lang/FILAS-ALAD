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
        // Keep only a tiny, recent context window. Long prompts are expensive on
        // mobile CPU and do not help a single subtitle enough to justify the delay.
        val context = if (enabled && history.isNotEmpty()) {
            history.takeLast(MAX_TURNS).joinToString("\\n") {
                "Previous: ${it.source.take(MAX_CONTEXT_CHARS)}\\nCzech: ${it.czech.take(MAX_CONTEXT_CHARS)}"
            } + "\\n"
        } else {
            ""
        }

        // Mirrors the compact translation pattern from the official EuroLLM
        // model card: ChatML system turn, one translation instruction, source
        // label, target label, and an open assistant turn.
        return buildString {
            append("<|im_start|>system\\n<|im_end|>\\n")
            append("<|im_start|>user\\n")
            append("Translate the following ").append(languageName)
            append(" source text to Czech. Use natural spoken Czech and preserve tone, slang and humor. Return only the translation.\\n")
            if (context.isNotEmpty()) {
                append("Dialogue context (for reference only):\\n")
                append(context)
            }
            append(languageName).append(": ").append(source.trim().take(MAX_SOURCE_CHARS)).append("\\n")
            append("Czech: <|im_end|>\\n")
            append("<|im_start|>assistant\\n")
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
        private const val MAX_CONTEXT_CHARS = 140
        private const val MAX_SOURCE_CHARS = 500
    }
}
