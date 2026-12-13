package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ai.AIProviderRepository
import com.bai.studio.ai.AIProviderType
import com.bai.studio.ai.ApiBillingUsage
import com.bai.studio.ai.OpenAiApiPreset
import com.bai.studio.data.ModelInfo
import com.bai.studio.data.SettingsStore
import com.bai.studio.domain.model.Permission
import com.bai.studio.domain.service.PermissionService
import com.bai.studio.security.SecurePreferencesManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsState(
    val selectedProvider: AIProviderType = AIProviderType.LOCAL,
    val localEndpoint: String = SecurePreferencesManager.DEFAULT_LOCAL_ENDPOINT,
    val localModel: String = "",
    val openAiBaseUrl: String = SecurePreferencesManager.DEFAULT_OPENAI_BASE_URL,
    val openAiModel: String = SecurePreferencesManager.DEFAULT_OPENAI_MODEL,
    val openAiApiKey: String = "",
    val billingUsage: ApiBillingUsage = ApiBillingUsage(),
    val isTestingEndpoint: Boolean = false,
    val endpointStatusMessage: String? = null,
    val aiMaxIterations: Int = SettingsStore.DEFAULT_AI_MAX_ITERATIONS,
    val autoConnect: Boolean = true,
    val externalNrf24Enabled: Boolean = false,
    val defaultProjectPath: String = "/sdcard/bai",
    val permissionDuration: Long = Permission.DURATION_15_MINUTES,
    val hapticFeedback: Boolean = true,
    val darkMode: Boolean = true,
    val themePreset: String = "executive_obsidian",
    val uiMode: String = "executive_command",
    val readingScale: String = "comfortable",
    val autoApproveMedium: Boolean = false,
    val autoApproveHigh: Boolean = false,
    val auditRetentionDays: Int = 30,
    val biometricLockEnabled: Boolean = true,
    val allowScreenshots: Boolean = false,
    val activePermissions: List<Permission> = emptyList(),
    // TTS (on-device Android TextToSpeech)
    val ttsEnabled: Boolean = false,
    val ttsVoiceId: String = SettingsStore.DEFAULT_TTS_VOICE,
    val ttsAutoSpeak: Boolean = false
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val securePrefs: SecurePreferencesManager,
    private val aiProviderRepository: AIProviderRepository,
    private val permissionService: PermissionService
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = _state.asStateFlow()

    private val _availableModels = MutableStateFlow<List<ModelInfo>>(emptyList())
    val availableModels: StateFlow<List<ModelInfo>> = _availableModels.asStateFlow()

    private val _isRefreshingModels = MutableStateFlow(false)
    val isRefreshingModels: StateFlow<Boolean> = _isRefreshingModels.asStateFlow()

    init {
        migrateLegacyPlaintextKeys()
        loadSettings()
        observePermissions()
    }

    private fun migrateLegacyPlaintextKeys() {
        viewModelScope.launch(Dispatchers.IO) {
            val legacyKey = settingsStore.migrateAndPurgeLegacyPlaintextAiKeys()
            if (!legacyKey.isNullOrBlank() && !securePrefs.hasOpenAiApiKey()) {
                securePrefs.setOpenAiApiKey(legacyKey)
            }
            // Hydrate initial encrypted prefs off the main thread
            _state.update {
                it.copy(
                    selectedProvider = securePrefs.getAiProvider(),
                    localEndpoint = securePrefs.getLocalEndpoint(),
                    localModel = securePrefs.getLocalModel(),
                    openAiBaseUrl = securePrefs.getOpenAiBaseUrl(),
                    openAiModel = securePrefs.getOpenAiModel(),
                    openAiApiKey = securePrefs.getOpenAiApiKey(),
                    billingUsage = securePrefs.getBillingUsage()
                )
            }
        }
    }

    private fun loadSettings() {
        viewModelScope.launch {
            combine(
                settingsStore.aiMaxIterations,
                settingsStore.autoConnect,
                settingsStore.defaultProjectPath,
                settingsStore.permissionDuration,
                settingsStore.hapticFeedback,
                settingsStore.darkMode,
                settingsStore.auditRetentionDays
            ) { values ->
                SettingsBaseBundle(
                    aiMaxIterations = values[0] as Int,
                    autoConnect = values[1] as Boolean,
                    defaultProjectPath = values[2] as String,
                    permissionDuration = values[3] as Long,
                    hapticFeedback = values[4] as Boolean,
                    darkMode = values[5] as Boolean,
                    auditRetentionDays = values[6] as Int
                )
            }.combine(
                combine(
                    settingsStore.autoApproveMedium,
                    settingsStore.autoApproveHigh,
                    settingsStore.ttsEnabled,
                    settingsStore.ttsVoiceId,
                    settingsStore.ttsAutoSpeak,
                    settingsStore.biometricLockEnabled
                ) { values ->
                    TtsAndSecurityBundle(
                        autoApproveMedium = values[0] as Boolean,
                        autoApproveHigh = values[1] as Boolean,
                        ttsEnabled = values[2] as Boolean,
                        ttsVoiceId = values[3] as String,
                        ttsAutoSpeak = values[4] as Boolean,
                        biometricLockEnabled = values[5] as Boolean
                    )
                }
            ) { base, extra ->
                _state.update { current ->
                    current.copy(
                        aiMaxIterations = base.aiMaxIterations,
                        autoConnect = base.autoConnect,
                        defaultProjectPath = base.defaultProjectPath,
                        permissionDuration = base.permissionDuration,
                        hapticFeedback = base.hapticFeedback,
                        darkMode = base.darkMode,
                        auditRetentionDays = base.auditRetentionDays,
                        autoApproveMedium = extra.autoApproveMedium,
                        autoApproveHigh = extra.autoApproveHigh,
                        ttsEnabled = extra.ttsEnabled,
                        ttsVoiceId = extra.ttsVoiceId,
                        ttsAutoSpeak = extra.ttsAutoSpeak,
                        biometricLockEnabled = extra.biometricLockEnabled
                    )
                }
            }.collect()
        }

        viewModelScope.launch {
            settingsStore.allowScreenshots.collect { allowed ->
                _state.update { it.copy(allowScreenshots = allowed) }
            }
        }

        viewModelScope.launch {
            settingsStore.externalNrf24Enabled.collect { enabled ->
                _state.update { it.copy(externalNrf24Enabled = enabled) }
            }
        }

        viewModelScope.launch {
            combine(
                settingsStore.themePreset,
                settingsStore.uiMode,
                settingsStore.readingScale
            ) { preset, uiMode, scale ->
                Triple(preset, uiMode, scale)
            }.collect { (preset, uiMode, scale) ->
                _state.update { current ->
                    current.copy(
                        themePreset = preset,
                        uiMode = uiMode,
                        readingScale = scale
                    )
                }
            }
        }

        viewModelScope.launch {
            combine(
                securePrefs.aiProviderFlow,
                securePrefs.localEndpointFlow,
                securePrefs.localModelFlow,
                securePrefs.openAiBaseUrlFlow,
                securePrefs.openAiModelFlow,
                securePrefs.hasOpenAiApiKeyFlow
            ) { values ->
                val provider = values[0] as AIProviderType
                val localUrl = values[1] as String
                val localModel = values[2] as String
                val openAiUrl = values[3] as String
                val openAiModel = values[4] as String
                val hasKey = values[5] as Boolean
                _state.update { current ->
                    current.copy(
                        selectedProvider = provider,
                        localEndpoint = localUrl,
                        localModel = localModel,
                        openAiBaseUrl = openAiUrl,
                        openAiModel = openAiModel,
                        openAiApiKey = if (hasKey) securePrefs.getOpenAiApiKey() else ""
                    )
                }
            }.collect()
        }

        viewModelScope.launch {
            securePrefs.billingUsageFlow.collect { usage ->
                _state.update { it.copy(billingUsage = usage) }
            }
        }
    }

    private fun observePermissions() {
        viewModelScope.launch {
            permissionService.activePermissions.collect { permissions ->
                _state.update { it.copy(activePermissions = permissions) }
            }
        }
    }

    fun setAiProvider(provider: AIProviderType) {
        viewModelScope.launch(Dispatchers.IO) {
            securePrefs.setAiProvider(provider)
        }
        _state.update { it.copy(selectedProvider = provider, endpointStatusMessage = null) }
    }

    fun setLocalEndpoint(endpoint: String) {
        viewModelScope.launch(Dispatchers.IO) {
            securePrefs.setLocalEndpoint(endpoint)
        }
        _state.update { it.copy(localEndpoint = endpoint) }
    }

    fun setLocalModel(model: String) {
        viewModelScope.launch(Dispatchers.IO) {
            securePrefs.setLocalModel(model)
        }
        _state.update { it.copy(localModel = model) }
    }

    fun setOpenAiBaseUrl(url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            securePrefs.setOpenAiBaseUrl(url)
        }
        _state.update { it.copy(openAiBaseUrl = url) }
    }

    fun setOpenAiModel(model: String) {
        viewModelScope.launch(Dispatchers.IO) {
            securePrefs.setOpenAiModel(model)
        }
        _state.update { it.copy(openAiModel = model) }
    }

    fun setOpenAiApiKey(key: String) {
        viewModelScope.launch(Dispatchers.IO) {
            securePrefs.setOpenAiApiKey(key)
        }
        _state.update { it.copy(openAiApiKey = key) }
    }

    fun applyPreset(preset: OpenAiApiPreset) {
        if (preset.isLocal) {
            setAiProvider(AIProviderType.LOCAL)
            setLocalEndpoint(preset.baseUrl)
            setLocalModel(preset.defaultModel)
        } else {
            setAiProvider(AIProviderType.OPENAI_COMPATIBLE)
            setOpenAiBaseUrl(preset.baseUrl)
            setOpenAiModel(preset.defaultModel)
        }
        _state.update { it.copy(endpointStatusMessage = "Applied ${preset.label} preset") }
    }

    fun clearApiKeys() {
        viewModelScope.launch(Dispatchers.IO) {
            aiProviderRepository.clearApiKeys()
        }
        _state.update {
            it.copy(
                openAiApiKey = "",
                endpointStatusMessage = "Stored API key wiped"
            )
        }
    }

    fun testAndDiscoverModels() {
        if (_isRefreshingModels.value) return
        viewModelScope.launch {
            _isRefreshingModels.value = true
            _state.update { it.copy(isTestingEndpoint = true, endpointStatusMessage = "Probing endpoint...") }
            aiProviderRepository.discoverModels()
                .onSuccess { models ->
                    _availableModels.value = models
                    _state.update {
                        it.copy(
                            isTestingEndpoint = false,
                            endpointStatusMessage = if (models.isNotEmpty()) {
                                "Connected — ${models.size} model(s) discovered"
                            } else {
                                "Connected — endpoint reachable (enter model ID manually)"
                            }
                        )
                    }
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(
                            isTestingEndpoint = false,
                            endpointStatusMessage = "Unreachable: ${err.localizedMessage ?: "Connection failed"}"
                        )
                    }
                }
            _isRefreshingModels.value = false
        }
    }

    fun resetUsageMetrics() {
        viewModelScope.launch(Dispatchers.IO) {
            securePrefs.resetUsageMetrics()
        }
        _state.update { it.copy(endpointStatusMessage = "Usage counters reset") }
    }

    fun setAiMaxIterations(value: Int) {
        viewModelScope.launch {
            settingsStore.setAiMaxIterations(value)
            _state.update { it.copy(aiMaxIterations = value) }
        }
    }

    fun setAutoConnect(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setAutoConnect(enabled)
            _state.update { it.copy(autoConnect = enabled) }
        }
    }

    fun setExternalNrf24Enabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setExternalNrf24Enabled(enabled)
            _state.update { it.copy(externalNrf24Enabled = enabled) }
        }
    }

    fun setDefaultProjectPath(path: String) {
        viewModelScope.launch {
            settingsStore.setDefaultProjectPath(path)
            _state.update { it.copy(defaultProjectPath = path) }
        }
    }

    fun setPermissionDuration(durationMs: Long) {
        viewModelScope.launch {
            settingsStore.setPermissionDuration(durationMs)
            _state.update { it.copy(permissionDuration = durationMs) }
        }
    }

    fun setAutoApproveMedium(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setAutoApproveMedium(enabled)
            _state.update { it.copy(autoApproveMedium = enabled) }
        }
    }

    fun setAutoApproveHigh(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setAutoApproveHigh(enabled)
            _state.update { it.copy(autoApproveHigh = enabled) }
        }
    }

    fun setHapticFeedback(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setHapticFeedback(enabled)
            _state.update { it.copy(hapticFeedback = enabled) }
        }
    }

    fun setDarkMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setDarkMode(enabled)
            _state.update { it.copy(darkMode = enabled) }
        }
    }

    fun setThemePreset(presetId: String) {
        viewModelScope.launch {
            settingsStore.setThemePreset(presetId)
            val isLight = presetId.equals("daylight_slate", ignoreCase = true)
            settingsStore.setDarkMode(!isLight)
            _state.update { it.copy(themePreset = presetId, darkMode = !isLight) }
        }
    }

    fun setUiMode(modeId: String) {
        viewModelScope.launch {
            settingsStore.setUiMode(modeId)
            _state.update { it.copy(uiMode = modeId) }
        }
    }

    fun setReadingScale(scaleId: String) {
        viewModelScope.launch {
            settingsStore.setReadingScale(scaleId)
            _state.update { it.copy(readingScale = scaleId) }
        }
    }

    fun setAuditRetentionDays(days: Int) {
        viewModelScope.launch {
            settingsStore.setAuditRetentionDays(days)
            _state.update { it.copy(auditRetentionDays = days) }
        }
    }

    fun revokePermission(permissionId: String) {
        permissionService.revokePermission(permissionId)
    }

    fun revokeAllPermissions() {
        permissionService.revokeAll()
    }

    fun grantProjectPermission() {
        val path = _state.value.defaultProjectPath
        permissionService.grantProjectScope(path)
    }

    fun setTtsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setTtsEnabled(enabled)
            _state.update { it.copy(ttsEnabled = enabled) }
        }
    }

    fun setTtsVoiceId(voiceId: String) {
        viewModelScope.launch {
            settingsStore.setTtsVoiceId(voiceId)
            _state.update { it.copy(ttsVoiceId = voiceId) }
        }
    }

    fun setTtsAutoSpeak(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setTtsAutoSpeak(enabled)
            _state.update { it.copy(ttsAutoSpeak = enabled) }
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.setBiometricLockEnabled(enabled)
            _state.update { it.copy(biometricLockEnabled = enabled) }
        }
    }

    fun setAllowScreenshots(allowed: Boolean) {
        viewModelScope.launch {
            settingsStore.setAllowScreenshots(allowed)
            _state.update { it.copy(allowScreenshots = allowed) }
        }
    }
}

private data class SettingsBaseBundle(
    val aiMaxIterations: Int,
    val autoConnect: Boolean,
    val defaultProjectPath: String,
    val permissionDuration: Long,
    val hapticFeedback: Boolean,
    val darkMode: Boolean,
    val auditRetentionDays: Int
)

private data class TtsAndSecurityBundle(
    val autoApproveMedium: Boolean,
    val autoApproveHigh: Boolean,
    val ttsEnabled: Boolean,
    val ttsVoiceId: String,
    val ttsAutoSpeak: Boolean,
    val biometricLockEnabled: Boolean
)
