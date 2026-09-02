package com.polbarreiro.aicallanswer.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.polbarreiro.aicallanswer.spam.SpamListCatalog
import com.polbarreiro.aicallanswer.spam.SpamListSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** User-visible configuration, persisted across reboots. */
data class AppSettings(
    val mode: AnswerMode = AnswerMode.OFF,
    /** How loud the assistant starts each call. Overridable per call from the notification. */
    val defaultSpeakerLevel: SpeakerLevel = SpeakerLevel.NORMAL,
    /** The quiet setting, as a percentage of the phone's own call-volume range. */
    val lowVolumePercent: Int = DEFAULT_LOW_VOLUME_PERCENT,
    val greeting: String = DEFAULT_GREETING,
    val persona: String = DEFAULT_PERSONA,
    val maxTurns: Int = 6,
    /** Seconds of silence from the caller before the assistant wraps the call up. */
    val silenceTimeoutSeconds: Int = 8,
    val modelUri: String = "",
    val modelId: String = "",
    /** Optional bearer token for hosts that gate the model download. */
    val modelAccessToken: String = "",
    /** Spam lists the user has switched on, built-in ones plus anything added. */
    val spamSources: List<SpamListSource> = SpamListCatalog.builtIn,
    /** Free api.data.gov key, for the one built-in source that asks for one. */
    val spamApiKey: String = "",
) {
    companion object {
        /**
         * Low enough to stop the call filling the room, high enough that the
         * caller still hears the assistant and the microphone still hears the
         * caller. Tunable, because handsets differ and only the user can hear
         * the result.
         */
        const val DEFAULT_LOW_VOLUME_PERCENT = 30

        const val DEFAULT_GREETING =
            "Hello, you have reached an automated assistant. " +
                "The person you are calling cannot take the call right now. " +
                "May I ask who is calling and what it is about?"

        const val DEFAULT_PERSONA =
            "You are a polite phone assistant answering on behalf of your owner, who cannot " +
                "take the call. Your job is to find out who is calling and why. Keep every " +
                "reply under 25 words and end with a question until you know both the caller's " +
                "name and the reason for the call. Never promise anything on the owner's " +
                "behalf, never share personal details, and never agree to payments. Once you " +
                "know who is calling and why, say the owner will be told and close politely."
    }
}

class SettingsRepository(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setMode(mode: AnswerMode) = edit { it[KEY_MODE] = mode.name }

    suspend fun setDefaultSpeakerLevel(level: SpeakerLevel) =
        edit { it[KEY_SPEAKER_LEVEL] = level.name }

    suspend fun setLowVolumePercent(percent: Int) =
        edit { it[KEY_LOW_VOLUME] = percent.coerceIn(10, 80) }

    suspend fun setGreeting(text: String) = edit { it[KEY_GREETING] = text }

    suspend fun setPersona(text: String) = edit { it[KEY_PERSONA] = text }

    suspend fun setMaxTurns(turns: Int) = edit { it[KEY_MAX_TURNS] = turns.coerceIn(1, 20) }

    suspend fun setSilenceTimeout(seconds: Int) =
        edit { it[KEY_SILENCE] = seconds.coerceIn(3, 30) }

    suspend fun setModelUri(uri: String) = edit { it[KEY_MODEL_URI] = uri }

    suspend fun setModelId(id: String) = edit { it[KEY_MODEL_ID] = id }

    suspend fun setModelAccessToken(token: String) = edit { it[KEY_MODEL_TOKEN] = token }

    suspend fun setSpamApiKey(key: String) = edit { it[KEY_SPAM_API_KEY] = key }

    suspend fun setSpamSources(sources: List<SpamListSource>) = edit {
        it[KEY_SPAM_SOURCES] = json.encodeToString(sources)
    }

    suspend fun setSourceEnabled(sourceId: String, enabled: Boolean) {
        val updated = current().spamSources.map {
            if (it.id == sourceId) it.copy(enabled = enabled) else it
        }
        setSpamSources(updated)
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }

    private fun Preferences.toSettings() = AppSettings(
        mode = AnswerMode.fromName(this[KEY_MODE]),
        defaultSpeakerLevel = SpeakerLevel.fromName(this[KEY_SPEAKER_LEVEL]),
        lowVolumePercent = this[KEY_LOW_VOLUME] ?: AppSettings.DEFAULT_LOW_VOLUME_PERCENT,
        greeting = this[KEY_GREETING] ?: AppSettings.DEFAULT_GREETING,
        persona = this[KEY_PERSONA] ?: AppSettings.DEFAULT_PERSONA,
        maxTurns = this[KEY_MAX_TURNS] ?: 6,
        silenceTimeoutSeconds = this[KEY_SILENCE] ?: 8,
        modelUri = this[KEY_MODEL_URI] ?: "",
        modelId = this[KEY_MODEL_ID] ?: "",
        modelAccessToken = this[KEY_MODEL_TOKEN] ?: "",
        spamSources = readSources(this[KEY_SPAM_SOURCES]),
        spamApiKey = this[KEY_SPAM_API_KEY] ?: "",
    )

    /**
     * Stored sources are merged with the catalogue rather than replacing it, so a
     * built-in list added in a later version reaches users who already have
     * preferences saved.
     */
    private fun readSources(stored: String?): List<SpamListSource> {
        if (stored.isNullOrBlank()) return SpamListCatalog.builtIn

        val saved = runCatching { json.decodeFromString<List<SpamListSource>>(stored) }
            .getOrElse {
                Log.w(TAG, "Dropping unreadable spam source settings", it)
                return SpamListCatalog.builtIn
            }

        val savedById = saved.associateBy { it.id }
        val builtIn = SpamListCatalog.builtIn.map { catalogued ->
            savedById[catalogued.id]
                ?.let { catalogued.copy(enabled = it.enabled) }
                ?: catalogued
        }
        val custom = saved.filterNot { it.builtIn }
        return builtIn + custom
    }

    private companion object {
        const val TAG = "SettingsRepository"

        val KEY_MODE = stringPreferencesKey("mode")
        val KEY_SPEAKER_LEVEL = stringPreferencesKey("speaker_level")
        val KEY_LOW_VOLUME = intPreferencesKey("low_volume_percent")
        val KEY_GREETING = stringPreferencesKey("greeting")
        val KEY_PERSONA = stringPreferencesKey("persona")
        val KEY_MAX_TURNS = intPreferencesKey("max_turns")
        val KEY_SILENCE = intPreferencesKey("silence_timeout")
        val KEY_MODEL_URI = stringPreferencesKey("model_uri")
        val KEY_MODEL_ID = stringPreferencesKey("model_id")
        val KEY_MODEL_TOKEN = stringPreferencesKey("model_token")
        val KEY_SPAM_SOURCES = stringPreferencesKey("spam_sources")
        val KEY_SPAM_API_KEY = stringPreferencesKey("spam_api_key")
    }
}
