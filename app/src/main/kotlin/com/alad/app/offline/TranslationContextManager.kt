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
            else -> "unknown"
        }
        val context = if (enabled && history.isNotEmpty()) {
            history.joinToString("\n") { "Original: ${it.source}\nCzech: ${it.czech}" }
        } else {
            "(No previous dialogue context.)"
        }
        // Follow EuroLLM-1.7B-Instruct's documented ChatML translation pattern:
        // an empty system turn, one explicit translation instruction in the user turn,
        // then the source/target labels and an open assistant turn.
        // Keep localization constraints in the task instruction, not a separate
        // natural-language system persona, to stay close to the model's training format.
        return """
            <|im_start|>system
            <|im_end|>
            <|im_start|>user
            Translate the following $languageName source text to Czech.
            Produce a natural, conversational Czech subtitle, not a literal word-for-word translation.
            Preserve the meaning, speaker's tone, emotion, humor, sarcasm, idioms, slang and profanity.
            Do not sanitize strong language, invent details, explain the translation or add quotation marks.
            Keep names and established game terminology consistent. Return only the Czech translation.

            Previous dialogue context (use only to understand references; do not translate again):
            $context

            $languageName: $source
            Czech: <|im_end|>
            <|im_start|>assistant
        """.trimIndent()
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
        private const val MAX_TURNS = 4
    }
}
