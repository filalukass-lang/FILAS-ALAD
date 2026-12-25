package com.alad.app.data.repository

import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Test

class OfflineSubtitleRepositoryTest {
    @After
    fun cleanSession() {
        DubbingSessionRepository.clearSubtitle()
    }

    @Test
    fun cumulativeOfflineSnapshotsReplaceTheVisiblePartial() {
        DubbingSessionRepository.clearSubtitle()

        DubbingSessionRepository.updateOfflineSubtitleText("Ahoj", isFinal = false)
        assertEquals("Ahoj", DubbingSessionRepository.liveSubtitleText.value)
        assertEquals("Ahoj", DubbingSessionRepository.floatingSubtitleText.value)

        DubbingSessionRepository.updateOfflineSubtitleText("Ahoj světe", isFinal = false)
        assertEquals("Ahoj světe", DubbingSessionRepository.liveSubtitleText.value)
        assertEquals("Ahoj světe", DubbingSessionRepository.floatingSubtitleText.value)
    }

    @Test
    fun aNewOfflineTurnReplacesThePreviousPartialInsteadOfAppendingToIt() {
        DubbingSessionRepository.clearSubtitle()

        DubbingSessionRepository.updateOfflineSubtitleText("První věta", isFinal = true)
        DubbingSessionRepository.updateOfflineSubtitleText("Druhá věta", isFinal = false)

        assertEquals("Druhá věta", DubbingSessionRepository.liveSubtitleText.value)
        assertEquals("Druhá věta", DubbingSessionRepository.floatingSubtitleText.value)
    }
}
