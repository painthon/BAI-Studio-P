package com.bai.studio.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "bai_settings")

/**
 * Non-sensitive UI & hardware preferences backed by Jetpack DataStore.
 * All AI credentials, endpoints, and models live exclusively in SecurePreferencesManager.
 */
@Singleton
class SettingsStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    // Legacy plaintext keys — only referenced for one-time migration/purge
    private val LEGACY_API_KEY = stringPreferencesKey("api_key")
    private val LEGACY_API_BASE_URL = stringPreferencesKey("api_base_url")
    private val LEGACY_SELECTED_MODEL = stringPreferencesKey("selected_model")

    /**
     * One-time migration: returns any legacy plaintext API key if present, then
     * permanently wipes legacy plaintext AI keys/URLs/models from DataStore.
     */
    suspend fun migrateAndPurgeLegacyPlaintextAiKeys(): String? {
        val prefs = context.dataStore.data.first()
        val legacyKey = prefs[LEGACY_API_KEY]?.trim()?.takeIf { it.isNotEmpty() }
        val hasLegacy = prefs.contains(LEGACY_API_KEY) ||
            prefs.contains(LEGACY_API_BASE_URL) ||
            prefs.contains(LEGACY_SELECTED_MODEL)
        if (hasLegacy) {
            context.dataStore.edit { mutable ->
                mutable.remove(LEGACY_API_KEY)
                mutable.remove(LEGACY_API_BASE_URL)
                mutable.remove(LEGACY_SELECTED_MODEL)
            }
        }
        return legacyKey
    }

    // Last Connected Device
    private val LAST_DEVICE_ADDRESS = stringPreferencesKey("last_device_address")
    private val LAST_DEVICE_NAME = stringPreferencesKey("last_device_name")
    private val LAST_CHAT_SESSION_ID = stringPreferencesKey("last_chat_session_id")

    val lastDeviceAddress: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[LAST_DEVICE_ADDRESS]
    }

    val lastDeviceName: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[LAST_DEVICE_NAME]
    }

    suspend fun setLastDevice(address: String, name: String) {
        context.dataStore.edit { preferences ->
            preferences[LAST_DEVICE_ADDRESS] = address
            preferences[LAST_DEVICE_NAME] = name
        }
    }

    val lastChatSessionId: Flow<String?> = context.dataStore.data.map { preferences ->
        preferences[LAST_CHAT_SESSION_ID]
    }

    suspend fun setLastChatSessionId(sessionId: String?) {
        context.dataStore.edit { preferences ->
            if (sessionId.isNullOrBlank()) {
                preferences.remove(LAST_CHAT_SESSION_ID)
            } else {
                preferences[LAST_CHAT_SESSION_ID] = sessionId
            }
        }
    }

    // Auto-connect setting
    private val AUTO_CONNECT = booleanPreferencesKey("auto_connect")

    val autoConnect: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[AUTO_CONNECT] ?: true
    }

    suspend fun setAutoConnect(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[AUTO_CONNECT] = enabled
        }
    }

    // External nRF24L01+ 2.4 GHz module (non-Plus T-Embed CC1101 has no onboard nRF24)
    private val EXTERNAL_NRF24_ENABLED = booleanPreferencesKey("external_nrf24_enabled")

    val externalNrf24Enabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[EXTERNAL_NRF24_ENABLED] ?: false
    }

    suspend fun setExternalNrf24Enabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[EXTERNAL_NRF24_ENABLED] = enabled
        }
    }

    // Default project path on Bruce device
    private val DEFAULT_PROJECT_PATH = stringPreferencesKey("default_project_path")

    val defaultProjectPath: Flow<String> = context.dataStore.data.map { preferences ->
        val stored = preferences[DEFAULT_PROJECT_PATH] ?: "/sdcard/bai"
        if (stored.startsWith("/ext/apps_data/") || stored == "/sdcard/bai-studio") "/sdcard/bai"
        else com.bai.studio.security.SecurityUtils.normalizeDevicePath(stored)
    }

    suspend fun setDefaultProjectPath(path: String) {
        val normalized = com.bai.studio.security.SecurityUtils.normalizeDevicePath(path)
        context.dataStore.edit { preferences ->
            preferences[DEFAULT_PROJECT_PATH] = normalized
        }
    }

    // Permission auto-grant duration (milliseconds)
    private val PERMISSION_DURATION = longPreferencesKey("permission_duration")

    val permissionDuration: Flow<Long> = context.dataStore.data.map { preferences ->
        preferences[PERMISSION_DURATION] ?: 15 * 60 * 1000L
    }

    suspend fun setPermissionDuration(durationMs: Long) {
        context.dataStore.edit { preferences ->
            preferences[PERMISSION_DURATION] = durationMs
        }
    }

    // Auto-approve by risk tier
    private val AUTO_APPROVE_MEDIUM = booleanPreferencesKey("auto_approve_medium")
    private val AUTO_APPROVE_HIGH = booleanPreferencesKey("auto_approve_high")

    val autoApproveMedium: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[AUTO_APPROVE_MEDIUM] ?: false
    }

    suspend fun setAutoApproveMedium(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[AUTO_APPROVE_MEDIUM] = enabled
        }
    }

    val autoApproveHigh: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[AUTO_APPROVE_HIGH] ?: false
    }

    suspend fun setAutoApproveHigh(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[AUTO_APPROVE_HIGH] = enabled
        }
    }

    // Haptic feedback
    private val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")

    val hapticFeedback: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[HAPTIC_FEEDBACK] ?: true
    }

    suspend fun setHapticFeedback(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[HAPTIC_FEEDBACK] = enabled
        }
    }

    // Dark mode
    private val DARK_MODE = booleanPreferencesKey("dark_mode")

    val darkMode: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[DARK_MODE] ?: true
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[DARK_MODE] = enabled
        }
    }

    // Executive UI appearance preferences (aligned with A-eye-HQ)
    private val THEME_PRESET = stringPreferencesKey("theme_preset")
    private val UI_MODE = stringPreferencesKey("ui_mode")
    private val READING_SCALE = stringPreferencesKey("reading_scale")

    val themePreset: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[THEME_PRESET] ?: "executive_obsidian"
    }

    suspend fun setThemePreset(presetId: String) {
        context.dataStore.edit { preferences ->
            preferences[THEME_PRESET] = presetId
        }
    }

    val uiMode: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[UI_MODE] ?: "executive_command"
    }

    suspend fun setUiMode(modeId: String) {
        context.dataStore.edit { preferences ->
            preferences[UI_MODE] = modeId
        }
    }

    val readingScale: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[READING_SCALE] ?: "comfortable"
    }

    suspend fun setReadingScale(scaleId: String) {
        context.dataStore.edit { preferences ->
            preferences[READING_SCALE] = scaleId
        }
    }

    // Biometric lock (strictly restrict app access; no timeout)
    private val BIOMETRIC_LOCK_ENABLED = booleanPreferencesKey("biometric_lock_enabled")

    val biometricLockEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[BIOMETRIC_LOCK_ENABLED] ?: true
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[BIOMETRIC_LOCK_ENABLED] = enabled
        }
    }

    // Audit log retention (days)
    private val AUDIT_RETENTION_DAYS = intPreferencesKey("audit_retention_days")

    val auditRetentionDays: Flow<Int> = context.dataStore.data.map { preferences ->
        preferences[AUDIT_RETENTION_DAYS] ?: 30
    }

    suspend fun setAuditRetentionDays(days: Int) {
        context.dataStore.edit { preferences ->
            preferences[AUDIT_RETENTION_DAYS] = days
        }
    }

    // Screenshot / FLAG_SECURE toggle (blocked by default when false)
    private val ALLOW_SCREENSHOTS = booleanPreferencesKey("allow_screenshots")

    val allowScreenshots: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[ALLOW_SCREENSHOTS] ?: false
    }

    suspend fun setAllowScreenshots(allowed: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[ALLOW_SCREENSHOTS] = allowed
        }
    }

    // AI agent max model/tool loop iterations
    private val AI_MAX_ITERATIONS = intPreferencesKey("ai_max_iterations")

    val aiMaxIterations: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[AI_MAX_ITERATIONS] ?: DEFAULT_AI_MAX_ITERATIONS)
            .coerceIn(MIN_AI_MAX_ITERATIONS, MAX_AI_MAX_ITERATIONS)
    }

    suspend fun setAiMaxIterations(value: Int) {
        context.dataStore.edit { preferences ->
            preferences[AI_MAX_ITERATIONS] = value.coerceIn(MIN_AI_MAX_ITERATIONS, MAX_AI_MAX_ITERATIONS)
        }
    }

    // TTS (on-device Android TextToSpeech — works offline with no API key)
    private val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
    private val TTS_VOICE_ID = stringPreferencesKey("tts_voice_id")
    private val TTS_AUTO_SPEAK = booleanPreferencesKey("tts_auto_speak")

    val ttsEnabled: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[TTS_ENABLED] ?: false
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[TTS_ENABLED] = enabled
        }
    }

    val ttsVoiceId: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[TTS_VOICE_ID] ?: DEFAULT_TTS_VOICE
    }

    suspend fun setTtsVoiceId(voiceId: String) {
        context.dataStore.edit { preferences ->
            preferences[TTS_VOICE_ID] = voiceId
        }
    }

    val ttsAutoSpeak: Flow<Boolean> = context.dataStore.data.map { preferences ->
        preferences[TTS_AUTO_SPEAK] ?: false
    }

    suspend fun setTtsAutoSpeak(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[TTS_AUTO_SPEAK] = enabled
        }
    }

    // Bruce Wi-Fi REST / WebSocket endpoint
    private val BRUCE_WIFI_HOST = stringPreferencesKey("bruce_wifi_host")
    private val BRUCE_WIFI_PORT = intPreferencesKey("bruce_wifi_port")

    val bruceWifiHost: Flow<String> = context.dataStore.data.map { preferences ->
        preferences[BRUCE_WIFI_HOST] ?: DEFAULT_BRUCE_WIFI_HOST
    }

    suspend fun setBruceWifiHost(host: String) {
        context.dataStore.edit { preferences ->
            preferences[BRUCE_WIFI_HOST] = host.trim().ifEmpty { DEFAULT_BRUCE_WIFI_HOST }
        }
    }

    val bruceWifiPort: Flow<Int> = context.dataStore.data.map { preferences ->
        (preferences[BRUCE_WIFI_PORT] ?: DEFAULT_BRUCE_WIFI_PORT).coerceIn(1, 65535)
    }

    suspend fun setBruceWifiPort(port: Int) {
        context.dataStore.edit { preferences ->
            preferences[BRUCE_WIFI_PORT] = port.coerceIn(1, 65535)
        }
    }

    companion object {
        const val DEFAULT_BRUCE_WIFI_HOST = "192.168.4.1"
        const val DEFAULT_BRUCE_WIFI_PORT = 80
        const val DEFAULT_TTS_VOICE = "natural"
        const val DEFAULT_AI_MAX_ITERATIONS = 10
        const val MIN_AI_MAX_ITERATIONS = 4
        const val MAX_AI_MAX_ITERATIONS = 20

        fun getModelDisplayName(
            modelId: String,
            availableModels: List<ModelInfo> = emptyList()
        ): String {
            val trimmed = modelId.trim()
            if (trimmed.isEmpty()) return "Auto (Local)"
            return availableModels.find { it.id.equals(trimmed, ignoreCase = true) }?.displayName
                ?: trimmed.substringAfter("/")
        }
    }
}

/**
 * Model information for display in settings and chat selector.
 */
data class ModelInfo(
    val id: String,
    val displayName: String,
    val description: String = ""
)
