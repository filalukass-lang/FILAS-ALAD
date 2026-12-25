package com.alad.app.data.repository

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single source of truth for the real-time dubbing session state.
 * Decouples the Android Service lifecycle from UI components (MainScreen, OverlayWidget).
 */
object DubbingSessionRepository {

    private val repositoryScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var translatedSubtitleClearJob: Job? = null
    private var sourceSubtitleClearJob: Job? = null
    private var isNewTurn = true
    private var isNewSourceTurn = true
    // Offline engines publish cumulative snapshots while decoding. Keep their turn
    // lifecycle separate from the online append/delta path so partials never duplicate.
    private var offlineSubtitleTurnActive = false

    private const val SUBTITLE_CLEAR_BASE_MS = 2_500L
    private const val SUBTITLE_CLEAR_PER_CHARACTER_MS = 20L
    private const val SUBTITLE_CLEAR_MIN_MS = 2_800L
    private const val SUBTITLE_CLEAR_MAX_MS = 5_800L

    // Floating subtitles behave like real captions: at most two readable lines
    // are shown at once, then the next page advances automatically.
    private const val FLOATING_PAGE_MAX_CHARS = 56
    private const val FLOATING_PAGE_BASE_MS = 1_250L
    private const val FLOATING_PAGE_PER_CHAR_MS = 22L
    private const val FLOATING_PAGE_MIN_MS = 1_900L
    private const val FLOATING_PAGE_MAX_MS = 3_100L
    private const val FLOATING_TURN_MAX_CHARS = 1_800

    private val _isDubbingRunning = MutableStateFlow(false)
    val isDubbingRunning: StateFlow<Boolean> = _isDubbingRunning.asStateFlow()

    private val _audioAmplitude = MutableStateFlow(0f)
    val audioAmplitude: StateFlow<Float> = _audioAmplitude.asStateFlow()

    private val _connectionStatus = MutableStateFlow("Disconnected")
    val connectionStatus: StateFlow<String> = _connectionStatus.asStateFlow()

    // Full live transcript for the main app screen.
    private val _liveSubtitleText = MutableStateFlow("")
    val liveSubtitleText: StateFlow<String> = _liveSubtitleText.asStateFlow()

    // Paged two-line caption text used only by the floating subtitle overlay.
    private val _floatingSubtitleText = MutableStateFlow("")
    val floatingSubtitleText: StateFlow<String> = _floatingSubtitleText.asStateFlow()

    private val _floatingSubtitlePageNumber = MutableStateFlow(0)
    val floatingSubtitlePageNumber: StateFlow<Int> = _floatingSubtitlePageNumber.asStateFlow()

    private val _floatingSubtitlePageCount = MutableStateFlow(0)
    val floatingSubtitlePageCount: StateFlow<Int> = _floatingSubtitlePageCount.asStateFlow()

    private var floatingSubtitleTurnText = ""
    private var floatingSubtitlePages: List<String> = emptyList()
    private var floatingSubtitlePageIndex = 0
    private var floatingSubtitlePageJob: Job? = null

    // Live source audio transcript text (for dual subtitle display)
    private val _liveSourceSubtitleText = MutableStateFlow("")
    val liveSourceSubtitleText: StateFlow<String> = _liveSourceSubtitleText.asStateFlow()

    private val _isSubtitleOverlayVisible = MutableStateFlow(true)
    val isSubtitleOverlayVisible: StateFlow<Boolean> = _isSubtitleOverlayVisible.asStateFlow()

    // Real-time audio mixer session controls
    private val _dubbingVolume = MutableStateFlow(1.0f)
    val dubbingVolume: StateFlow<Float> = _dubbingVolume.asStateFlow()

    private val _isDubbingMuted = MutableStateFlow(false)
    val isDubbingMuted: StateFlow<Boolean> = _isDubbingMuted.asStateFlow()

    private val _originalVolumeRatio = MutableStateFlow(0.30f)
    val originalVolumeRatio: StateFlow<Float> = _originalVolumeRatio.asStateFlow()

    private val _isOriginalMuted = MutableStateFlow(false)
    val isOriginalMuted: StateFlow<Boolean> = _isOriginalMuted.asStateFlow()

    private val _showDualSubtitles = MutableStateFlow(true)
    val showDualSubtitles: StateFlow<Boolean> = _showDualSubtitles.asStateFlow()

    fun setDubbingRunning(running: Boolean) {
        _isDubbingRunning.value = running
        if (!running) {
            _audioAmplitude.value = 0f
            _connectionStatus.value = "Disconnected"
            clearSubtitle()
        }
    }

    fun setAudioAmplitude(amplitude: Float) {
        _audioAmplitude.value = amplitude
    }

    fun setConnectionStatus(status: String) {
        _connectionStatus.value = status
    }

    private fun subtitleDisplayDurationMs(text: String): Long {
        return (SUBTITLE_CLEAR_BASE_MS + text.length * SUBTITLE_CLEAR_PER_CHARACTER_MS)
            .coerceIn(SUBTITLE_CLEAR_MIN_MS, SUBTITLE_CLEAR_MAX_MS)
    }

    private fun scheduleTranslatedSubtitleClear() {
        val text = _liveSubtitleText.value
        if (text.isBlank()) return

        translatedSubtitleClearJob?.cancel()
        translatedSubtitleClearJob = repositoryScope.launch {
            delay(subtitleDisplayDurationMs(text))
            _liveSubtitleText.value = ""
            isNewTurn = true
            translatedSubtitleClearJob = null
        }
    }

    private fun scheduleSourceSubtitleClear() {
        val text = _liveSourceSubtitleText.value
        if (text.isBlank()) return

        sourceSubtitleClearJob?.cancel()
        sourceSubtitleClearJob = repositoryScope.launch {
            delay(subtitleDisplayDurationMs(text))
            _liveSourceSubtitleText.value = ""
            isNewSourceTurn = true
            sourceSubtitleClearJob = null
        }
    }

    private fun mergeSubtitleChunk(current: String, incoming: String): String {
        if (current.isEmpty()) return incoming
        return when {
            incoming.startsWith(current, ignoreCase = true) -> incoming
            current.startsWith(incoming, ignoreCase = true) || current.endsWith(incoming, ignoreCase = true) -> current
            current.endsWith(" ") || incoming.startsWith(" ") ||
                incoming.startsWith(",") || incoming.startsWith(".") ||
                incoming.startsWith("!") || incoming.startsWith("?") ||
                incoming.startsWith(";") || incoming.startsWith(":") -> current + incoming
            else -> "$current $incoming"
        }
    }

    private fun splitFloatingSubtitlePages(text: String): List<String> {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return emptyList()

        val pages = mutableListOf<String>()
        var start = 0
        while (start < normalized.length) {
            var end = (start + FLOATING_PAGE_MAX_CHARS).coerceAtMost(normalized.length)
            if (end < normalized.length) {
                val wordBreak = normalized.lastIndexOf(' ', end)
                if (wordBreak > start + 32) end = wordBreak
            }

            val page = normalized.substring(start, end).trim()
            if (page.isNotEmpty()) pages += page
            start = end
            while (start < normalized.length && normalized[start].isWhitespace()) start++
        }
        return pages
    }

    private fun publishFloatingSubtitlePage() {
        val page = floatingSubtitlePages.getOrNull(floatingSubtitlePageIndex)
        if (page == null) {
            _floatingSubtitleText.value = ""
            _floatingSubtitlePageNumber.value = 0
            _floatingSubtitlePageCount.value = 0
            return
        }

        _floatingSubtitleText.value = page
        _floatingSubtitlePageNumber.value = floatingSubtitlePageIndex + 1
        _floatingSubtitlePageCount.value = floatingSubtitlePages.size
    }

    private fun clearFloatingSubtitlePages() {
        floatingSubtitlePageJob?.cancel()
        floatingSubtitlePageJob = null
        floatingSubtitleTurnText = ""
        floatingSubtitlePages = emptyList()
        floatingSubtitlePageIndex = 0
        _floatingSubtitleText.value = ""
        _floatingSubtitlePageNumber.value = 0
        _floatingSubtitlePageCount.value = 0
    }

    private fun scheduleFloatingSubtitleAdvance() {
        floatingSubtitlePageJob?.cancel()
        val currentPage = floatingSubtitlePages.getOrNull(floatingSubtitlePageIndex) ?: return
        val displayDuration = (FLOATING_PAGE_BASE_MS + currentPage.length * FLOATING_PAGE_PER_CHAR_MS)
            .coerceIn(FLOATING_PAGE_MIN_MS, FLOATING_PAGE_MAX_MS)

        floatingSubtitlePageJob = repositoryScope.launch {
            delay(displayDuration)

            if (floatingSubtitlePageIndex < floatingSubtitlePages.lastIndex) {
                floatingSubtitlePageIndex++
                publishFloatingSubtitlePage()
                scheduleFloatingSubtitleAdvance()
            } else {
                // Clear after the last page even if the provider omits turnComplete.
                // New text arriving before this timeout restarts the page timer.
                clearFloatingSubtitlePages()
            }
        }
    }

    private fun updateFloatingSubtitlePages(
        updatedTurnText: String,
        startsNewTurn: Boolean,
        advancePages: Boolean = true
    ) {
        val previousPage = floatingSubtitlePages.getOrNull(floatingSubtitlePageIndex)
        if (startsNewTurn) {
            floatingSubtitlePageJob?.cancel()
            floatingSubtitlePageJob = null
            floatingSubtitlePageIndex = 0
        }

        floatingSubtitleTurnText = if (updatedTurnText.length > FLOATING_TURN_MAX_CHARS) {
            val overflow = updatedTurnText.length - FLOATING_TURN_MAX_CHARS
            val boundary = updatedTurnText.indexOf(' ', overflow)
            if (boundary >= 0) {
                updatedTurnText.substring(boundary + 1)
            } else {
                updatedTurnText.takeLast(FLOATING_TURN_MAX_CHARS)
            }
        } else {
            updatedTurnText
        }

        floatingSubtitlePages = splitFloatingSubtitlePages(floatingSubtitleTurnText)
        if (floatingSubtitlePages.isEmpty()) {
            clearFloatingSubtitlePages()
            return
        }

        floatingSubtitlePageIndex = floatingSubtitlePageIndex.coerceIn(0, floatingSubtitlePages.lastIndex)
        val currentPage = floatingSubtitlePages.getOrNull(floatingSubtitlePageIndex)
        publishFloatingSubtitlePage()

        // During offline generation keep the current page visible while the model
        // is still producing the cumulative snapshot. Start the page timer only
        // after the recognizer/translator completes the utterance.
        if (!advancePages) {
            floatingSubtitlePageJob?.cancel()
            floatingSubtitlePageJob = null
        } else if (startsNewTurn || currentPage != previousPage || floatingSubtitlePageJob?.isActive != true) {
            scheduleFloatingSubtitleAdvance()
        }
    }

    /**
     * Replaces the current offline subtitle with a cumulative model snapshot.
     * Partial output is held on screen while the engine is still generating; the
     * final callback starts the normal timed page advance/clear behavior.
     */
    fun updateOfflineSubtitleText(cumulativeText: String, isFinal: Boolean) {
        val text = cumulativeText.trim()
        if (text.isEmpty()) return

        val startsNewTurn = !offlineSubtitleTurnActive
        if (startsNewTurn) {
            offlineSubtitleTurnActive = true
            translatedSubtitleClearJob?.cancel()
            translatedSubtitleClearJob = null
            isNewTurn = false
        }

        _liveSubtitleText.value = if (text.length > 180) {
            val spaceIndex = text.indexOf(' ', text.length - 130)
            if (spaceIndex != -1) text.substring(spaceIndex + 1) else text.takeLast(130)
        } else {
            text
        }
        updateFloatingSubtitlePages(text, startsNewTurn, advancePages = false)

        if (isFinal) {
            offlineSubtitleTurnActive = false
            isNewTurn = true
            scheduleTranslatedSubtitleClear()
            scheduleFloatingSubtitleAdvance()
        }
    }

    fun appendSubtitleText(textChunk: String) {
        val trimmed = textChunk.trim()
        if (trimmed.isEmpty()) return

        val startsNewTurn = isNewTurn
        if (startsNewTurn) isNewTurn = false

        val updatedTurnText = mergeSubtitleChunk(
            current = if (startsNewTurn) "" else floatingSubtitleTurnText,
            incoming = trimmed
        )

        // Keep the main screen transcript bounded as before, while the floating
        // caption pager keeps a separately bounded turn buffer for readable pages.
        _liveSubtitleText.value = if (updatedTurnText.length > 180) {
            val spaceIndex = updatedTurnText.indexOf(' ', updatedTurnText.length - 130)
            if (spaceIndex != -1) updatedTurnText.substring(spaceIndex + 1) else updatedTurnText.takeLast(130)
        } else {
            updatedTurnText
        }

        updateFloatingSubtitlePages(updatedTurnText, startsNewTurn)
        scheduleTranslatedSubtitleClear()
    }

    fun appendSourceSubtitleText(textChunk: String) {
        val trimmed = textChunk.trim()
        if (trimmed.isEmpty()) return

        if (isNewSourceTurn) {
            isNewSourceTurn = false
            _liveSourceSubtitleText.value = trimmed
        } else {
            val current = _liveSourceSubtitleText.value
            val updated = if (current.isEmpty()) {
                trimmed
            } else if (trimmed.startsWith(current, ignoreCase = true)) {
                trimmed
            } else if (current.startsWith(trimmed, ignoreCase = true) || current.endsWith(trimmed, ignoreCase = true)) {
                current
            } else {
                if (current.endsWith(" ") || trimmed.startsWith(" ") || trimmed.startsWith(",") || trimmed.startsWith(".")) {
                    current + trimmed
                } else {
                    "$current $trimmed"
                }
            }

            _liveSourceSubtitleText.value = if (updated.length > 180) {
                val spaceIndex = updated.indexOf(' ', updated.length - 130)
                if (spaceIndex != -1) updated.substring(spaceIndex + 1) else updated.takeLast(130)
            } else {
                updated
            }
        }

        // Source and translated captions have independent timers so one stream cannot
        // keep the other stream's text on screen after speech has stopped.
        scheduleSourceSubtitleClear()
    }

    fun onTurnComplete() {
        isNewTurn = true
        isNewSourceTurn = true

        // Append callbacks normally already armed these timers. Only arm a fallback
        // when a turn completes without a corresponding text update.
        if (translatedSubtitleClearJob?.isActive != true) {
            scheduleTranslatedSubtitleClear()
        }
        if (sourceSubtitleClearJob?.isActive != true) {
            scheduleSourceSubtitleClear()
        }
        if (_floatingSubtitleText.value.isNotBlank() && floatingSubtitlePageJob?.isActive != true) {
            scheduleFloatingSubtitleAdvance()
        }
    }

    fun clearSubtitle() {
        translatedSubtitleClearJob?.cancel()
        translatedSubtitleClearJob = null
        sourceSubtitleClearJob?.cancel()
        sourceSubtitleClearJob = null
        clearFloatingSubtitlePages()
        _liveSubtitleText.value = ""
        _liveSourceSubtitleText.value = ""
        isNewTurn = true
        isNewSourceTurn = true
        offlineSubtitleTurnActive = false
    }

    /**
     * Subtitle visibility is presentation-only. Hiding or showing the overlay must
     * never clear transcript state, stop audio capture, or affect translated audio.
     */
    fun toggleSubtitleOverlayVisibility() {
        _isSubtitleOverlayVisible.value = !_isSubtitleOverlayVisible.value
    }

    fun setSubtitleOverlayVisibility(visible: Boolean) {
        _isSubtitleOverlayVisible.value = visible
    }

    fun setDubbingVolume(volume: Float) {
        _dubbingVolume.value = volume.coerceIn(0f, 1f)
    }

    fun toggleDubbingMute() {
        _isDubbingMuted.value = !_isDubbingMuted.value
    }

    fun setDubbingMuted(muted: Boolean) {
        _isDubbingMuted.value = muted
    }

    fun setOriginalVolumeRatio(ratio: Float) {
        _originalVolumeRatio.value = ratio.coerceIn(0f, 1f)
    }

    fun toggleOriginalMute() {
        _isOriginalMuted.value = !_isOriginalMuted.value
    }

    fun setOriginalMuted(muted: Boolean) {
        _isOriginalMuted.value = muted
    }

    fun setShowDualSubtitles(show: Boolean) {
        _showDualSubtitles.value = show
    }

    fun resetSession() {
        _isDubbingRunning.value = false
        _audioAmplitude.value = 0f
        _connectionStatus.value = "Disconnected"
        clearSubtitle()
    }
}
