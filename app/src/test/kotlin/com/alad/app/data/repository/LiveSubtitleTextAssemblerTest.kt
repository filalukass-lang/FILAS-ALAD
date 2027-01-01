package com.alad.app.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSubtitleTextAssemblerTest {
    @Test
    fun cumulativeSnapshotsReplaceTheShorterSnapshot() {
        assertEquals(
            "Hello, how are you?",
            LiveSubtitleTextAssembler.merge("Hello, how", "Hello, how are you?")
        )
    }

    @Test
    fun overlappingDeltasDoNotRepeatTheBoundaryWords() {
        assertEquals(
            "I'm going to the show.",
            LiveSubtitleTextAssembler.merge("I'm going", "going to the show.")
        )
    }

    @Test
    fun duplicateShorterSnapshotsAreIgnored() {
        assertEquals(
            "That's exactly right.",
            LiveSubtitleTextAssembler.merge("That's exactly right.", "exactly right.")
        )
    }

    @Test
    fun punctuationStaysAttachedToThePreviousWord() {
        assertEquals("Really?", LiveSubtitleTextAssembler.merge("Really", "?"))
    }

    @Test
    fun pagesPreferCompleteSentenceBoundaries() {
        val pages = LiveSubtitleTextAssembler.splitPages(
            "The first answer is a little longer than expected. And here's the next thought.",
            maxChars = 56
        )
        assertEquals("The first answer is a little longer than expected.", pages.first())
        assertEquals("And here's the next thought.", pages.last())
    }

    @Test
    fun pagesDoNotSplitWords() {
        val pages = LiveSubtitleTextAssembler.splitPages(
            "This is a longer line of dialogue that should wrap around natural word boundaries without cutting a word in half.",
            maxChars = 56
        )
        assertTrue(pages.size > 1)
        assertTrue(pages.all { it.isNotBlank() })
        assertTrue(pages.none { it.startsWith(" ") || it.endsWith(" ") })
    }
}
