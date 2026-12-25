package com.alad.app.offline

import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineTranslationTextCleanerTest {
    @Test
    fun removesProviderLabelsAndNormalizesWhitespace() {
        assertEquals(
            "Ahoj světe!",
            OfflineTranslationTextCleaner.cleanOutput("Czech:   \"Ahoj   světe!\"")
        )
    }

    @Test
    fun trimsSurroundingQuotesAndSpaces() {
        assertEquals(
            "To je v pohodě.",
            OfflineTranslationTextCleaner.cleanOutput("  „To je v pohodě.“  ")
        )
    }

    @Test
    fun preservesCzechDiacriticsAndPunctuation() {
        assertEquals(
            "Přestaň, nebo tě najdu!",
            OfflineTranslationTextCleaner.cleanOutput("Přestaň,   nebo tě najdu!")
        )
    }
}
