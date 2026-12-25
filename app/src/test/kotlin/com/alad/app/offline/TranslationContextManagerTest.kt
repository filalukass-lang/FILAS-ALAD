package com.alad.app.offline

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationContextManagerTest {
    @Test
    fun keepsOnlyTheFourMostRecentDialogueTurns() {
        val manager = TranslationContextManager(enabled = true)
        for (index in 1..5) {
            manager.remember("source-$index", "český překlad $index")
        }

        val prompt = manager.buildEuroLlmPrompt("new line", "en")

        assertFalse(prompt.contains("source-1"))
        assertTrue(prompt.contains("source-2"))
        assertTrue(prompt.contains("source-3"))
        assertTrue(prompt.contains("source-4"))
        assertTrue(prompt.contains("source-5"))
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
