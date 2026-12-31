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

fun recommendedCpuThreads(availableCores: Int = Runtime.getRuntime().availableProcessors()): Int {
    val cores = availableCores.coerceAtLeast(1)
    return when {
        // Use all big cores on modern phones: leaving 2 cores idle starves
        // llama.cpp decode (the main cause of multi-minute first-token latency
        // on 8-core devices). Cap at 8 to avoid thermal throttling overshoot.
        cores >= 8 -> 8
        cores >= 6 -> 6
        cores >= 4 -> 4
        else -> cores
    }
}

data class EngineSettings(
    // 2048 default: halves KV-cache allocation and prompt prefill time vs 4096,
    // which is the single biggest first-token latency win on phones.
    // Users can still raise it to 4096/8192 in SecurityPolicyScreen.
    val contextTokens: Int = 2048,
    val threadCount: Int = recommendedCpuThreads(),
    val flashAttentionEnabled: Boolean = true,
    val kvCacheQuantizedQ8: Boolean = true,
    val gpuAccelerationEnabled: Boolean = true,
    val gpuOffloadLayers: Int = 99,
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
        val FLASH_ATTENTION_ENABLED = booleanPreferencesKey("flash_attention_enabled")
        val KV_CACHE_Q8_ENABLED = booleanPreferencesKey("kv_cache_q8_enabled")
        val GPU_ACCELERATION_ENABLED = booleanPreferencesKey("gpu_acceleration_enabled")
        val GPU_OFFLOAD_LAYERS = intPreferencesKey("gpu_offload_layers")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_AGENT_STEPS = intPreferencesKey("max_agent_steps")
        val AUTO_INJECT_MEMORY = booleanPreferencesKey("auto_inject_memory")
        val DARK_THEME_ENABLED = booleanPreferencesKey("dark_theme_enabled")
        val LAST_ACTIVE_MODEL_ID = stringPreferencesKey("last_active_model_id")
    }

    private val maxSupportedCores: Int
        get() = Runtime.getRuntime().availableProcessors().coerceIn(4, 16)

    val settings: Flow<EngineSettings> = context.agentSettingsDataStore.data.map { prefs ->
        EngineSettings(
            contextTokens = (prefs[Keys.CONTEXT_TOKENS] ?: 2048).coerceIn(512, 8192),
            threadCount = (prefs[Keys.THREAD_COUNT] ?: recommendedCpuThreads()).coerceIn(1, maxSupportedCores),
            flashAttentionEnabled = prefs[Keys.FLASH_ATTENTION_ENABLED] ?: true,
            kvCacheQuantizedQ8 = prefs[Keys.KV_CACHE_Q8_ENABLED] ?: true,
            gpuAccelerationEnabled = prefs[Keys.GPU_ACCELERATION_ENABLED] ?: true,
            gpuOffloadLayers = (prefs[Keys.GPU_OFFLOAD_LAYERS] ?: 99).coerceIn(0, 999),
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
        context.agentSettingsDataStore.edit { it[Keys.THREAD_COUNT] = value.coerceIn(1, maxSupportedCores) }
    }

    suspend fun updateFlashAttentionEnabled(enabled: Boolean) {
        context.agentSettingsDataStore.edit { it[Keys.FLASH_ATTENTION_ENABLED] = enabled }
    }

    suspend fun updateKvCacheQuantizedQ8(enabled: Boolean) {
        context.agentSettingsDataStore.edit { it[Keys.KV_CACHE_Q8_ENABLED] = enabled }
    }

    suspend fun updateGpuAccelerationEnabled(enabled: Boolean) {
        context.agentSettingsDataStore.edit { it[Keys.GPU_ACCELERATION_ENABLED] = enabled }
    }

    suspend fun updateGpuOffloadLayers(layers: Int) {
        context.agentSettingsDataStore.edit { it[Keys.GPU_OFFLOAD_LAYERS] = layers.coerceIn(0, 999) }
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
