package com.alad.app.offline

/** Normalizes provider output before it is sent to the floating subtitle overlay. */
internal object OfflineTranslationTextCleaner {
    private val providerLabel = Regex("(?i)^(czech|čeština|český překlad)\\s*:\\s*")
    private val whitespace = Regex("\\s+")

    fun cleanOutput(raw: String): String =
        whitespace.replace(
            providerLabel.replace(raw.trim(), "").trim().trim('"', '“', '”', '„', ' '),
            " "
        ).trim()
}
