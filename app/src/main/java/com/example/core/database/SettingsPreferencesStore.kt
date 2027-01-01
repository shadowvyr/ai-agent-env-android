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
        // Safe default for a 4B Q4 model on phones (e.g. POCO X7 Pro):
        // 4 threads keep decode fast without saturating every core, which
        // previously heated the device until Android throttled the whole
        // system ("turtle phone"). Users can raise it in Settings.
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
    // Partial offload by default (~half of a 4B model's layers): GPU speeds
    // up generation without heating the device the way a full offload did.
    // 999 still means "all layers" for users who explicitly want it.
    val gpuOffloadLayers: Int = 18,
    val temperature: Float = 0.4f,
    val maxAgentSteps: Int = DEFAULT_MAX_AGENT_STEPS,
    val autoInjectMemory: Boolean = true,
    val darkThemeEnabled: Boolean = true,
    val internetEnabled: Boolean = true,
    val lastActiveModelId: String? = null
) {
    companion object {
        const val MIN_AGENT_STEPS = 1
        const val MAX_AGENT_STEPS = 20
        const val DEFAULT_MAX_AGENT_STEPS = 20
    }
}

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
        val INTERNET_ENABLED = booleanPreferencesKey("internet_enabled")
        val LAST_ACTIVE_MODEL_ID = stringPreferencesKey("last_active_model_id")
        // One-time migration marker: set after applying the safe POCO X7 Pro
        // defaults (4 threads, partial GPU offload) to existing installs.
        val SAFE_DEFAULTS_V2_APPLIED = booleanPreferencesKey("safe_defaults_v2_applied")
        val AGENT_STEPS_V3_APPLIED = booleanPreferencesKey("agent_steps_v3_applied")
    }

    private val maxSupportedCores: Int
        get() = Runtime.getRuntime().availableProcessors().coerceIn(4, 16)

    /**
     * One-time migration for installs that still carry the old aggressive
     * defaults (all cores = 8 threads, GPU offload = all layers) and old
     * 3-step cap. Preserves any user adjustments made afterwards.
     */
    suspend fun applySafeDefaultsOnceIfNeeded() {
        context.agentSettingsDataStore.edit { prefs ->
            if (prefs[Keys.SAFE_DEFAULTS_V2_APPLIED] != true) {
                val currentThreads = prefs[Keys.THREAD_COUNT]
                if (currentThreads == null || currentThreads > 4) {
                    prefs[Keys.THREAD_COUNT] = recommendedCpuThreads()
                }
                val currentGpuLayers = prefs[Keys.GPU_OFFLOAD_LAYERS]
                if (currentGpuLayers == null || currentGpuLayers > 18) {
                    prefs[Keys.GPU_OFFLOAD_LAYERS] = 18
                }
                prefs[Keys.SAFE_DEFAULTS_V2_APPLIED] = true
            }
            if (prefs[Keys.AGENT_STEPS_V3_APPLIED] != true) {
                val currentMaxSteps = prefs[Keys.MAX_AGENT_STEPS]
                if (currentMaxSteps == null || currentMaxSteps == 3) {
                    prefs[Keys.MAX_AGENT_STEPS] = EngineSettings.DEFAULT_MAX_AGENT_STEPS
                }
                prefs[Keys.AGENT_STEPS_V3_APPLIED] = true
            }
        }
    }

    val settings: Flow<EngineSettings> = context.agentSettingsDataStore.data.map { prefs ->
        EngineSettings(
            contextTokens = (prefs[Keys.CONTEXT_TOKENS] ?: 2048).coerceIn(512, 8192),
            threadCount = (prefs[Keys.THREAD_COUNT] ?: recommendedCpuThreads()).coerceIn(1, maxSupportedCores),
            flashAttentionEnabled = prefs[Keys.FLASH_ATTENTION_ENABLED] ?: true,
            kvCacheQuantizedQ8 = prefs[Keys.KV_CACHE_Q8_ENABLED] ?: true,
            gpuAccelerationEnabled = prefs[Keys.GPU_ACCELERATION_ENABLED] ?: true,
            gpuOffloadLayers = (prefs[Keys.GPU_OFFLOAD_LAYERS] ?: 18).coerceIn(0, 999),
            temperature = prefs[Keys.TEMPERATURE] ?: 0.4f,
            maxAgentSteps = (prefs[Keys.MAX_AGENT_STEPS] ?: EngineSettings.DEFAULT_MAX_AGENT_STEPS)
                .coerceIn(EngineSettings.MIN_AGENT_STEPS, EngineSettings.MAX_AGENT_STEPS),
            autoInjectMemory = prefs[Keys.AUTO_INJECT_MEMORY] ?: true,
            darkThemeEnabled = prefs[Keys.DARK_THEME_ENABLED] ?: true,
            internetEnabled = prefs[Keys.INTERNET_ENABLED] ?: true,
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
        context.agentSettingsDataStore.edit {
            it[Keys.MAX_AGENT_STEPS] = value.coerceIn(EngineSettings.MIN_AGENT_STEPS, EngineSettings.MAX_AGENT_STEPS)
        }
    }

    suspend fun updateAutoInjectMemory(enabled: Boolean) {
        context.agentSettingsDataStore.edit { it[Keys.AUTO_INJECT_MEMORY] = enabled }
    }

    suspend fun updateDarkTheme(enabled: Boolean) {
        context.agentSettingsDataStore.edit { it[Keys.DARK_THEME_ENABLED] = enabled }
    }

    suspend fun updateInternetEnabled(enabled: Boolean) {
        context.agentSettingsDataStore.edit { it[Keys.INTERNET_ENABLED] = enabled }
    }

    suspend fun updateLastActiveModelId(modelId: String?) {
        context.agentSettingsDataStore.edit {
            if (modelId == null) it.remove(Keys.LAST_ACTIVE_MODEL_ID)
            else it[Keys.LAST_ACTIVE_MODEL_ID] = modelId
        }
    }
}
