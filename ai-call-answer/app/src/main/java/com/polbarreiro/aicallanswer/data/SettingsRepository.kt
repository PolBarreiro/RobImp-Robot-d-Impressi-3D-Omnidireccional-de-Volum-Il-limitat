package com.polbarreiro.aicallanswer.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** User-visible configuration, persisted across reboots. */
data class AppSettings(
    val mode: AnswerMode = AnswerMode.OFF,
    val greeting: String = DEFAULT_GREETING,
    val persona: String = DEFAULT_PERSONA,
    val maxTurns: Int = 6,
    /** Seconds of silence from the caller before the assistant wraps the call up. */
    val silenceTimeoutSeconds: Int = 8,
    val modelUri: String = "",
    val modelId: String = "",
    /** Optional bearer token for hosts that gate the model download. */
    val modelAccessToken: String = "",
    /** Google Programmable Search credentials for the spam lookup, when supplied. */
    val searchApiKey: String = "",
    val searchEngineId: String = "",
) {
    companion object {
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

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    suspend fun setMode(mode: AnswerMode) = edit { it[KEY_MODE] = mode.name }

    suspend fun setGreeting(text: String) = edit { it[KEY_GREETING] = text }

    suspend fun setPersona(text: String) = edit { it[KEY_PERSONA] = text }

    suspend fun setMaxTurns(turns: Int) = edit { it[KEY_MAX_TURNS] = turns.coerceIn(1, 20) }

    suspend fun setSilenceTimeout(seconds: Int) =
        edit { it[KEY_SILENCE] = seconds.coerceIn(3, 30) }

    suspend fun setModelUri(uri: String) = edit { it[KEY_MODEL_URI] = uri }

    suspend fun setModelId(id: String) = edit { it[KEY_MODEL_ID] = id }

    suspend fun setModelAccessToken(token: String) = edit { it[KEY_MODEL_TOKEN] = token }

    suspend fun setSearchApiKey(key: String) = edit { it[KEY_SEARCH_KEY] = key }

    suspend fun setSearchEngineId(id: String) = edit { it[KEY_SEARCH_CX] = id }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }

    private fun Preferences.toSettings() = AppSettings(
        mode = AnswerMode.fromName(this[KEY_MODE]),
        greeting = this[KEY_GREETING] ?: AppSettings.DEFAULT_GREETING,
        persona = this[KEY_PERSONA] ?: AppSettings.DEFAULT_PERSONA,
        maxTurns = this[KEY_MAX_TURNS] ?: 6,
        silenceTimeoutSeconds = this[KEY_SILENCE] ?: 8,
        modelUri = this[KEY_MODEL_URI] ?: "",
        modelId = this[KEY_MODEL_ID] ?: "",
        modelAccessToken = this[KEY_MODEL_TOKEN] ?: "",
        searchApiKey = this[KEY_SEARCH_KEY] ?: "",
        searchEngineId = this[KEY_SEARCH_CX] ?: "",
    )

    private companion object {
        val KEY_MODE = stringPreferencesKey("mode")
        val KEY_GREETING = stringPreferencesKey("greeting")
        val KEY_PERSONA = stringPreferencesKey("persona")
        val KEY_MAX_TURNS = intPreferencesKey("max_turns")
        val KEY_SILENCE = intPreferencesKey("silence_timeout")
        val KEY_MODEL_URI = stringPreferencesKey("model_uri")
        val KEY_MODEL_ID = stringPreferencesKey("model_id")
        val KEY_MODEL_TOKEN = stringPreferencesKey("model_token")
        val KEY_SEARCH_KEY = stringPreferencesKey("search_api_key")
        val KEY_SEARCH_CX = stringPreferencesKey("search_engine_id")
    }
}
