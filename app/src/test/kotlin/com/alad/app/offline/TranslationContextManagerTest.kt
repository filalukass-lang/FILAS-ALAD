package com.alad.app.offline

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationContextManagerTest {
    @Test
    fun usesEuroLlmDocumentedChatMlTranslationPrompt() {
        val manager = TranslationContextManager(enabled = false)

        val prompt = manager.buildEuroLlmPrompt("I've got a surprise for you.", "en")

        assertTrue(prompt.contains("<|im_start|>system\n<|im_end|>"))
        assertTrue(prompt.contains("<|im_start|>user"))
        assertTrue(prompt.contains("Translate the following English source text to Czech."))
        assertTrue(prompt.contains("English: I've got a surprise for you."))
        assertTrue(prompt.contains("Czech: <|im_end|>"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n"))
    }

    @Test
    fun doesNotInjectDialogueHistoryIntoTheDocumentedTranslationPrompt() {
        val manager = TranslationContextManager(enabled = true)
        for (index in 1..5) {
            manager.remember("source-$index", "český překlad $index")
        }

        val prompt = manager.buildEuroLlmPrompt("new line", "en")

        assertFalse(prompt.contains("source-1"))
        assertFalse(prompt.contains("source-2"))
        assertFalse(prompt.contains("source-3"))
        assertFalse(prompt.contains("source-4"))
        assertFalse(prompt.contains("source-5"))
        assertTrue(prompt.contains("new line"))
    }

    @Test
    fun doesNotIncludeHistoryWhenContextIsDisabled() {
        val manager = TranslationContextManager(enabled = false)
        manager.remember("previous source", "předchozí překlad")

        val prompt = manager.buildEuroLlmPrompt("current line", "ru")

        assertFalse(prompt.contains("previous source"))
        assertFalse(prompt.contains("předchozí překlad"))
        assertTrue(prompt.contains("Russian"))
        assertTrue(prompt.contains("current line"))
    }

    @Test
    fun cleansProviderLabelsAndNormalizesWhitespace() {
        val manager = TranslationContextManager(enabled = true)

        val actual = manager.cleanOutput("Czech:   \"Ahoj   světe!\"")

        assertTrue(actual == "Ahoj světe!")
    }
}
