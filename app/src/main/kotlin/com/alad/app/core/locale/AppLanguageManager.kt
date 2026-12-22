package com.alad.app.core.locale

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * Stores and applies VOXO's in-app language independently from the dubbing target language.
 */
object AppLanguageManager {
    const val ENGLISH = "en"
    const val CZECH = "cs"

    private const val PREFERENCES_NAME = "voxo_app_preferences"
    private const val LANGUAGE_KEY = "app_language"

    fun currentLanguage(context: Context): String {
        val saved = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(LANGUAGE_KEY, ENGLISH)
        return if (saved == CZECH) CZECH else ENGLISH
    }

    fun setLanguage(context: Context, language: String) {
        val supportedLanguage = if (language == CZECH) CZECH else ENGLISH
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(LANGUAGE_KEY, supportedLanguage)
            .apply()
    }

    fun wrap(context: Context): Context {
        val locale = Locale.forLanguageTag(currentLanguage(context))
        Locale.setDefault(locale)
        val configuration = Configuration(context.resources.configuration)
        configuration.setLocale(locale)
        return context.createConfigurationContext(configuration)
    }
}
