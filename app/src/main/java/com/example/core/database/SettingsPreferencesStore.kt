package com.example.core.database

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.agentSettingsDataStore by preferencesDataStore(name = "agent_environment_settings")

data class EngineSettings(
    val contextTokens: Int = 4096,
    val threadCount: Int = 4,
    val temperature: Float = 0.4f,
    val maxAgentSteps: Int = 6,
    val autoInjectMemory: Boolean = true,
    val darkThemeEnabled: Boolean = true,
    val lastActiveModelId: String? = null
)

class SettingsPreferencesStore(private val context: Context) {
    private object Keys {
        val CONTEXT_TOKENS = intPreferencesKey("context_tokens")
        val THREAD_COUNT = intPreferencesKey("thread_count")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_AGENT_STEPS = intPreferencesKey("max_agent_steps")
        val AUTO_INJECT_MEMORY = booleanPreferencesKey("auto_inject_memory")
        val DARK_THEME_ENABLED = booleanPreferencesKey("dark_theme_enabled")
        val LAST_ACTIVE_MODEL_ID = stringPreferencesKey("last_active_model_id")
    }

    val settings: Flow<EngineSettings> = context.agentSettingsDataStore.data.map { prefs ->
        EngineSettings(
            contextTokens = (prefs[Keys.CONTEXT_TOKENS] ?: 4096).coerceIn(512, 8192),
            threadCount = prefs[Keys.THREAD_COUNT] ?: 4,
            temperature = prefs[Keys.TEMPERATURE] ?: 0.4f,
            maxAgentSteps = prefs[Keys.MAX_AGENT_STEPS] ?: 6,
            autoInjectMemory = prefs[Keys.AUTO_INJECT_MEMORY] ?: true,
            darkThemeEnabled = prefs[Keys.DARK_THEME_ENABLED] ?: true,
            lastActiveModelId = prefs[Keys.LAST_ACTIVE_MODEL_ID]
        )
    }

    suspend fun updateContextTokens(value: Int) {
        context.agentSettingsDataStore.edit { it[Keys.CONTEXT_TOKENS] = value.coerceIn(512, 8192) }
    }

    suspend fun updateThreadCount(value: Int) {
        context.agentSettingsDataStore.edit { it[Keys.THREAD_COUNT] = value.coerceIn(1, 8) }
    }

    suspend fun updateTemperature(value: Float) {
        context.agentSettingsDataStore.edit { it[Keys.TEMPERATURE] = value.coerceIn(0.0f, 1.5f) }
    }

    suspend fun updateMaxAgentSteps(value: Int) {
        context.agentSettingsDataStore.edit { it[Keys.MAX_AGENT_STEPS] = value.coerceIn(2, 12) }
    }

    suspend fun updateAutoInjectMemory(enabled: Boolean) {
        context.agentSettingsDataStore.edit { it[Keys.AUTO_INJECT_MEMORY] = enabled }
    }

    suspend fun updateDarkTheme(enabled: Boolean) {
        context.agentSettingsDataStore.edit { it[Keys.DARK_THEME_ENABLED] = enabled }
    }

    suspend fun updateLastActiveModelId(modelId: String?) {
        context.agentSettingsDataStore.edit {
            if (modelId == null) it.remove(Keys.LAST_ACTIVE_MODEL_ID)
            else it[Keys.LAST_ACTIVE_MODEL_ID] = modelId
        }
    }
}
