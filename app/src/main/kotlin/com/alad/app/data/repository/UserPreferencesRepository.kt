package com.alad.app.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "alad_settings")

class UserPreferencesRepository(private val context: Context) {

    companion object {
        val WS_URL = stringPreferencesKey("ws_url")
        val API_KEY = stringPreferencesKey("api_key")
        val SOURCE_LANG = stringPreferencesKey("source_lang")
        val TARGET_LANG = stringPreferencesKey("target_lang")
        val TARGET_DIALECT = stringPreferencesKey("target_dialect")
        val VOLUME_RATIO = floatPreferencesKey("volume_ratio") // Dubbing volume
        val IS_DUBBING_MUTED = booleanPreferencesKey("is_dubbing_muted")
        val ORIGINAL_VOLUME = floatPreferencesKey("original_volume")
        val IS_ORIGINAL_MUTED = booleanPreferencesKey("is_original_muted")
        val VOICE_PERSONA = stringPreferencesKey("voice_persona")
        val DUBBING_MODE = stringPreferencesKey("dubbing_mode")
        val SHOW_DUAL_SUBTITLES = booleanPreferencesKey("show_dual_subtitles")
        val OFFLINE_SUBTITLES_ENABLED = booleanPreferencesKey("offline_subtitles_enabled")
        val OFFLINE_MT_ENGINE = stringPreferencesKey("offline_mt_engine")
        val OFFLINE_CONTEXT_ENABLED = booleanPreferencesKey("offline_context_enabled")

        const val MODE_HYBRID = "HYBRID"               // Voice dubbing + Live subtitles
        const val MODE_AUDIO_ONLY = "AUDIO_ONLY"       // Voice dubbing only
        const val MODE_SUBTITLE_ONLY = "SUBTITLE_ONLY" // Live subtitles only (silent mode)

        // Use an expressive, supported Gemini synthetic voice by default rather
        // than source-speaker matching, which the user found too restrained.
        const val DEFAULT_VOICE = "Algieba"

        // Six documented Gemini prebuilt voice IDs: three male and three female.
        val AVAILABLE_VOICES = listOf(
            "Algieba",
            "Despina",
            "Fenrir",
            "Laomedeia",
            "Charon",
            "Gacrux"
        )

        private fun normalizeVoicePersona(savedVoice: String?): String = when (savedVoice) {
            // Migrate legacy VOXO-only labels and earlier preset choices to the
            // closest new documented preset. Existing unrelated settings remain intact.
            "Riko" -> "Algieba"
            "Tova" -> "Despina"
            "Mako" -> "Fenrir"
            "Kira" -> "Laomedeia"
            "Knox" -> "Charon"
            "Fola" -> "Gacrux"
            "AUTO" -> DEFAULT_VOICE
            "Aoede" -> "Despina"
            "Kore" -> "Gacrux"
            "Puck" -> "Fenrir"
            "Zephyr" -> "Laomedeia"
            else -> savedVoice?.takeIf { it in AVAILABLE_VOICES } ?: DEFAULT_VOICE
        }
    }

    val wsUrlFlow: Flow<String> = context.dataStore.data.map { it[WS_URL] ?: "ws://192.168.1.100:8000/ws/dub" }.distinctUntilChanged()
    val apiKeyFlow: Flow<String> = context.dataStore.data.map { it[API_KEY] ?: "" }.distinctUntilChanged()
    val sourceLangFlow: Flow<String> = context.dataStore.data.map { it[SOURCE_LANG] ?: "en" }.distinctUntilChanged()
    val targetLangFlow: Flow<String> = context.dataStore.data.map { it[TARGET_LANG] ?: "cs" }.distinctUntilChanged()
    val targetDialectFlow: Flow<String> = context.dataStore.data.map { it[TARGET_DIALECT] ?: "" }.distinctUntilChanged()
    val volumeRatioFlow: Flow<Float> = context.dataStore.data.map { it[VOLUME_RATIO] ?: 1.0f }.distinctUntilChanged()
    val isDubbingMutedFlow: Flow<Boolean> = context.dataStore.data.map { it[IS_DUBBING_MUTED] ?: false }.distinctUntilChanged()
    val originalVolumeFlow: Flow<Float> = context.dataStore.data.map { it[ORIGINAL_VOLUME] ?: 0.30f }.distinctUntilChanged()
    val isOriginalMutedFlow: Flow<Boolean> = context.dataStore.data.map { it[IS_ORIGINAL_MUTED] ?: false }.distinctUntilChanged()
    // Translate legacy display names to provider voice IDs at read time.
    // No unrelated preferences are rewritten or discarded.
    val voicePersonaFlow: Flow<String> = context.dataStore.data
        .map { prefs -> normalizeVoicePersona(prefs[VOICE_PERSONA]) }
        .distinctUntilChanged()
    val dubbingModeFlow: Flow<String> = context.dataStore.data.map { it[DUBBING_MODE] ?: MODE_HYBRID }.distinctUntilChanged()
    val showDualSubtitlesFlow: Flow<Boolean> = context.dataStore.data.map { it[SHOW_DUAL_SUBTITLES] ?: true }.distinctUntilChanged()
    val offlineSubtitlesEnabledFlow: Flow<Boolean> = context.dataStore.data.map { it[OFFLINE_SUBTITLES_ENABLED] ?: false }.distinctUntilChanged()
    val offlineMtEngineFlow: Flow<String> = context.dataStore.data.map { it[OFFLINE_MT_ENGINE] ?: "VOXNEXUS" }.distinctUntilChanged()
    val offlineContextEnabledFlow: Flow<Boolean> = context.dataStore.data.map { it[OFFLINE_CONTEXT_ENABLED] ?: true }.distinctUntilChanged()

    suspend fun updateWsUrl(url: String) { context.dataStore.edit { it[WS_URL] = url } }
    suspend fun updateApiKey(key: String) { context.dataStore.edit { it[API_KEY] = key } }
    suspend fun updateSourceLang(lang: String) { context.dataStore.edit { it[SOURCE_LANG] = lang } }
    suspend fun updateTargetLang(lang: String) { context.dataStore.edit { it[TARGET_LANG] = lang } }
    suspend fun updateTargetDialect(dialect: String) { context.dataStore.edit { it[TARGET_DIALECT] = dialect } }
    suspend fun updateVolumeRatio(ratio: Float) { context.dataStore.edit { it[VOLUME_RATIO] = ratio } }
    suspend fun updateDubbingMuted(muted: Boolean) { context.dataStore.edit { it[IS_DUBBING_MUTED] = muted } }
    suspend fun updateOriginalVolume(volume: Float) { context.dataStore.edit { it[ORIGINAL_VOLUME] = volume } }
    suspend fun updateOriginalMuted(muted: Boolean) { context.dataStore.edit { it[IS_ORIGINAL_MUTED] = muted } }
    suspend fun updateVoicePersona(voice: String) { context.dataStore.edit { it[VOICE_PERSONA] = voice } }
    suspend fun updateDubbingMode(mode: String) { context.dataStore.edit { it[DUBBING_MODE] = mode } }
    suspend fun updateShowDualSubtitles(show: Boolean) { context.dataStore.edit { it[SHOW_DUAL_SUBTITLES] = show } }
    suspend fun updateOfflineSubtitlesEnabled(enabled: Boolean) { context.dataStore.edit { it[OFFLINE_SUBTITLES_ENABLED] = enabled } }
    suspend fun updateOfflineMtEngine(engine: String) {
        require(engine == "VOXNEXUS" || engine == "EUROLLM")
        context.dataStore.edit { it[OFFLINE_MT_ENGINE] = engine }
    }
    suspend fun updateOfflineContextEnabled(enabled: Boolean) {
        context.dataStore.edit { it[OFFLINE_CONTEXT_ENABLED] = enabled }
    }
}
