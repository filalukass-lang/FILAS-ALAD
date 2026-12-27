package com.alad.app.offline

/**
 * Holds back the newest word until a later streaming snapshot confirms it.
 * Online recognizers can revise their trailing tokens while decoding; only the
 * common prefix of consecutive hypotheses is considered stable enough to translate.
 */
internal class StreamingHypothesisTracker {
    private var previousWords: List<String> = emptyList()
    private var stableWords: List<String> = emptyList()

    @Synchronized
    fun update(hypothesis: String): String {
        val currentWords = hypothesis.trim()
            .split(WORD_SEPARATOR)
            .filter { it.isNotBlank() }

        if (currentWords.isEmpty()) return stableWords.joinToString(" ")
        if (previousWords.isEmpty()) {
            previousWords = currentWords
            return stableWords.joinToString(" ")
        }

        val commonCount = minOf(previousWords.size, currentWords.size).let { limit ->
            var index = 0
            while (index < limit &&
                previousWords[index].equals(currentWords[index], ignoreCase = true)
            ) {
                index++
            }
            index
        }

        if (commonCount > stableWords.size) {
            val candidate = currentWords.take(commonCount)
            val preservesStablePrefix = stableWords.isEmpty() ||
                candidate.take(stableWords.size).map { it.lowercase() } ==
                stableWords.map { it.lowercase() }
            if (preservesStablePrefix) stableWords = candidate
        }

        previousWords = currentWords
        return stableWords.joinToString(" ")
    }

    @Synchronized
    fun reset() {
        previousWords = emptyList()
        stableWords = emptyList()
    }

    private companion object {
        val WORD_SEPARATOR = Regex("\\s+")
    }
}
