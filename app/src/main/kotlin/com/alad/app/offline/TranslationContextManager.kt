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
        return """
            <|im_start|>system
            You are VOXO, an expert professional Czech subtitle localizer for games, films and live dialogue.
            Translate meaning, not word order. Write natural spoken Czech as a native Czech speaker would say it.
            Preserve the speaker's personality, register, emotion, humor, sarcasm, irony, idioms, slang and profanity.
            Do not sanitize strong language. Do not invent details, explain the translation, add quotation marks,
            or translate names and established game terminology inconsistently. Keep gender, number and grammatical
            agreement consistent with the dialogue context. If a phrase is ambiguous, use the previous dialogue
            to infer its intended meaning. Return only the Czech translation of the NEW utterance.
            <|im_end|>
            <|im_start|>user
            Source language: $languageName
            Target language: natural conversational Czech

            Previous dialogue for context only (do not translate it again):
            $context

            Translate only this new utterance:
            $languageName: $source
            Czech:
            <|im_end|>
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
