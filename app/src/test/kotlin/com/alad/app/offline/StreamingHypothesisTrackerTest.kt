package com.alad.app.offline

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamingHypothesisTrackerTest {
    @Test
    fun releasesOnlyWordsConfirmedByTheNextHypothesis() {
        val tracker = StreamingHypothesisTracker()

        assertEquals("", tracker.update("We need"))
        assertEquals("We need", tracker.update("We need help"))
        assertEquals("We need help", tracker.update("We need help now"))
    }

    @Test
    fun doesNotRetractAlreadyStableWordsWhenTheLastWordChanges() {
        val tracker = StreamingHypothesisTracker()

        tracker.update("I need")
        assertEquals("I need", tracker.update("I need to"))
        assertEquals("I need to", tracker.update("I need to go"))
        assertEquals("I need to", tracker.update("I want to go"))
    }

    @Test
    fun resetStartsANewSubtitleTurn() {
        val tracker = StreamingHypothesisTracker()

        tracker.update("First line")
        tracker.update("First line continues")
        tracker.reset()

        assertEquals("", tracker.update("Second turn"))
        assertEquals("Second turn", tracker.update("Second turn begins"))
    }
}
