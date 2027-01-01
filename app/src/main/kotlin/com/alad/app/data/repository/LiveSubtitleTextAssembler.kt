package com.alad.app.data.repository

/**
 * Pure text assembly helpers for streamed subtitle deltas.
 * Handles cumulative snapshots and deltas with an overlapping boundary.
 */
internal object LiveSubtitleTextAssembler {
    private const val MAX_OVERLAP_CHARS = 96

    fun merge(current: String, incoming: String): String {
        val left = current.trimEnd()
        val right = incoming.trim()
        if (left.isEmpty()) return right
        if (right.isEmpty()) return left

        // Cumulative output snapshots replace the earlier shorter snapshot.
        if (right.startsWith(left, ignoreCase = true)) return right

        // Duplicate or shorter repeated snapshots must not be appended again.
        if (left.startsWith(right, ignoreCase = true) || left.endsWith(right, ignoreCase = true)) {
            return left
        }

        val maxOverlap = minOf(left.length, right.length, MAX_OVERLAP_CHARS)
        for (overlap in maxOverlap downTo 1) {
            if (left.regionMatches(left.length - overlap, right, 0, overlap, ignoreCase = true)) {
                return left + right.drop(overlap)
            }
        }

        val needsSpace = left.last().isLetterOrDigit() && right.first().isLetterOrDigit()
        return left + (if (needsSpace) " " else "") + right
    }

    fun splitPages(text: String, maxChars: Int = 56): List<String> {
        require(maxChars >= 24) { "maxChars must be at least 24" }
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return emptyList()

        val pages = mutableListOf<String>()
        var start = 0
        while (start < normalized.length) {
            val hardEnd = (start + maxChars).coerceAtMost(normalized.length)
            if (hardEnd == normalized.length) {
                pages += normalized.substring(start, hardEnd).trim()
                break
            }

            val sentenceEnd = findLastBreak(
                normalized, start, hardEnd, 24, setOf('.', '?', '!', '…')
            )
            val clauseEnd = if (sentenceEnd == null) {
                findLastBreak(normalized, start, hardEnd, 34, setOf(',', ';', ':', '—', '–'))
            } else {
                null
            }
            val chosenEnd = sentenceEnd ?: clauseEnd
                ?: normalized.lastIndexOf(' ', hardEnd).takeIf { it >= start + 28 }
                ?: normalized.indexOf(' ', hardEnd).takeIf { it > start }
                ?: hardEnd

            val page = normalized.substring(start, chosenEnd).trim()
            if (page.isNotEmpty()) pages += page
            start = chosenEnd
            while (start < normalized.length && normalized[start].isWhitespace()) start++
        }
        return pages
    }

    private fun findLastBreak(
        text: String,
        start: Int,
        hardEnd: Int,
        minChars: Int,
        punctuation: Set<Char>
    ): Int? {
        var candidate: Int? = null
        val from = (start + minChars).coerceAtMost(hardEnd)
        for (index in from until hardEnd) {
            if (text[index] in punctuation && index + 1 < text.length && text[index + 1].isWhitespace()) {
                candidate = index + 1
            }
        }
        return candidate
    }
}
