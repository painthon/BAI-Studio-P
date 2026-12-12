package com.bai.studio.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.bai.studio.ai.AIProviderType
import com.bai.studio.ai.ApiBillingUsage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SecurePreferencesManager: AES-256-GCM EncryptedSharedPreferences store for
 * AI backend configuration (Local Model or OpenAI-Compatible API), API keys,
 * genuine API token usage metrics, and widget authentication secrets.
 */
@Singleton
class SecurePreferencesManager @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val masterKey: MasterKey by lazy {
        try {
            MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .setRequestStrongBoxBacked(true)
                .build()
        } catch (_: Exception) {
            MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
        }
    }

    private val prefs: SharedPreferences by lazy {
        createEncryptedPrefs(allowRecovery = true)
    }

    private fun createEncryptedPrefs(allowRecovery: Boolean): SharedPreferences {
        return try {
            EncryptedSharedPreferences.create(
                context,
                PREFS_FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            if (allowRecovery) {
                context.deleteSharedPreferences(PREFS_FILE_NAME)
                createEncryptedPrefs(allowRecovery = false)
            } else {
                throw IllegalStateException("EncryptedSharedPreferences unavailable; refusing plaintext fallback", e)
            }
        }
    }

    init {
        migrateAndCleanupLegacyKeys()
    }

    private fun migrateAndCleanupLegacyKeys() {
        val editor = prefs.edit()
        var dirty = false

        // Migrate legacy DeepSeek API key/model if OpenAI-compatible key is not yet set
        val legacyDsKey = prefs.getString(LEGACY_KEY_DEEPSEEK_API_KEY, null)?.trim().orEmpty()
        if (legacyDsKey.isNotEmpty() && prefs.getString(KEY_OPENAI_API_KEY, null).isNullOrBlank()) {
            editor.putString(KEY_OPENAI_API_KEY, legacyDsKey)
            if (prefs.getString(KEY_OPENAI_BASE_URL, null).isNullOrBlank()) {
                editor.putString(KEY_OPENAI_BASE_URL, "https://api.deepseek.com/v1")
            }
            val legacyDsModel = prefs.getString(LEGACY_KEY_DEEPSEEK_MODEL, null)?.trim().orEmpty()
            if (legacyDsModel.isNotEmpty() && prefs.getString(KEY_OPENAI_MODEL, null).isNullOrBlank()) {
                editor.putString(KEY_OPENAI_MODEL, legacyDsModel)
            }
            dirty = true
        }

        // Migrate legacy provider enum values to LOCAL or OPENAI_COMPATIBLE
        val rawProvider = prefs.getString(KEY_AI_PROVIDER, null)
        when (rawProvider) {
            "DEEPSEEK" -> {
                editor.putString(KEY_AI_PROVIDER, AIProviderType.OPENAI_COMPATIBLE.name)
                dirty = true
            }
            null, "LOCAL", "OPENAI_COMPATIBLE" -> Unit
            else -> {
                editor.putString(KEY_AI_PROVIDER, AIProviderType.LOCAL.name)
                dirty = true
            }
        }

        // Migrate legacy ollama endpoint into local endpoint
        val legacyOllama = prefs.getString(LEGACY_KEY_OLLAMA_ENDPOINT, null)?.trim().orEmpty()
        if (legacyOllama.isNotEmpty() && prefs.getString(KEY_LOCAL_ENDPOINT, null).isNullOrBlank()) {
            editor.putString(KEY_LOCAL_ENDPOINT, normalizeBaseUrl(legacyOllama, isLocal = true))
            dirty = true
        }

        // Purge obsolete legacy preference keys
        for (legacyKey in LEGACY_KEYS_TO_REMOVE) {
            if (prefs.contains(legacyKey)) {
                editor.remove(legacyKey)
                dirty = true
            }
        }

        // Ephemeral reachability state must always start false on cold launch
        editor.putBoolean(KEY_ENDPOINT_REACHABLE, false)
        dirty = true

        if (dirty) {
            editor.apply()
        }
    }

    private val _aiProviderFlow = MutableStateFlow(getAiProvider())
    val aiProviderFlow: StateFlow<AIProviderType> = _aiProviderFlow.asStateFlow()

    private val _localEndpointFlow = MutableStateFlow(getLocalEndpoint())
    val localEndpointFlow: StateFlow<String> = _localEndpointFlow.asStateFlow()

    private val _localModelFlow = MutableStateFlow(getLocalModel())
    val localModelFlow: StateFlow<String> = _localModelFlow.asStateFlow()

    private val _openAiBaseUrlFlow = MutableStateFlow(getOpenAiBaseUrl())
    val openAiBaseUrlFlow: StateFlow<String> = _openAiBaseUrlFlow.asStateFlow()

    private val _openAiModelFlow = MutableStateFlow(getOpenAiModel())
    val openAiModelFlow: StateFlow<String> = _openAiModelFlow.asStateFlow()

    private val _hasOpenAiApiKeyFlow = MutableStateFlow(hasOpenAiApiKey())
    val hasOpenAiApiKeyFlow: StateFlow<Boolean> = _hasOpenAiApiKeyFlow.asStateFlow()

    private val _billingUsageFlow = MutableStateFlow(getBillingUsage())
    val billingUsageFlow: StateFlow<ApiBillingUsage> = _billingUsageFlow.asStateFlow()

    // --- Active AI Backend Mode ---
    fun getAiProvider(): AIProviderType {
        val raw = prefs.getString(KEY_AI_PROVIDER, AIProviderType.LOCAL.name) ?: AIProviderType.LOCAL.name
        return try {
            AIProviderType.valueOf(raw)
        } catch (_: Exception) {
            AIProviderType.LOCAL
        }
    }

    fun setAiProvider(provider: AIProviderType) {
        prefs.edit()
            .putString(KEY_AI_PROVIDER, provider.name)
            .putBoolean(KEY_ENDPOINT_REACHABLE, false)
            .apply()
        _aiProviderFlow.value = provider
        _billingUsageFlow.value = _billingUsageFlow.value.copy(isEndpointReachable = false)
    }

    // --- Local Model Endpoint & Model ---
    fun getLocalEndpoint(): String {
        val raw = prefs.getString(KEY_LOCAL_ENDPOINT, DEFAULT_LOCAL_ENDPOINT) ?: DEFAULT_LOCAL_ENDPOINT
        return normalizeBaseUrl(raw, isLocal = true)
    }

    fun setLocalEndpoint(url: String) {
        val normalized = normalizeBaseUrl(url, isLocal = true)
        prefs.edit()
            .putString(KEY_LOCAL_ENDPOINT, normalized)
            .putBoolean(KEY_ENDPOINT_REACHABLE, false)
            .apply()
        _localEndpointFlow.value = normalized
        _billingUsageFlow.value = _billingUsageFlow.value.copy(isEndpointReachable = false)
    }

    fun getLocalModel(): String {
        return prefs.getString(KEY_LOCAL_MODEL, "")?.trim().orEmpty()
    }

    fun setLocalModel(model: String) {
        val trimmed = model.trim()
        prefs.edit().putString(KEY_LOCAL_MODEL, trimmed).apply()
        _localModelFlow.value = trimmed
    }

    // --- OpenAI-Compatible API Endpoint, Model & Encrypted Key ---
    fun getOpenAiBaseUrl(): String {
        val raw = prefs.getString(KEY_OPENAI_BASE_URL, DEFAULT_OPENAI_BASE_URL) ?: DEFAULT_OPENAI_BASE_URL
        return normalizeBaseUrl(raw, isLocal = false)
    }

    fun setOpenAiBaseUrl(url: String) {
        val normalized = normalizeBaseUrl(url, isLocal = false)
        prefs.edit()
            .putString(KEY_OPENAI_BASE_URL, normalized)
            .putBoolean(KEY_ENDPOINT_REACHABLE, false)
            .apply()
        _openAiBaseUrlFlow.value = normalized
        _billingUsageFlow.value = _billingUsageFlow.value.copy(isEndpointReachable = false)
    }

    fun getOpenAiModel(): String {
        return prefs.getString(KEY_OPENAI_MODEL, DEFAULT_OPENAI_MODEL)?.trim()
            ?.takeIf { it.isNotEmpty() } ?: DEFAULT_OPENAI_MODEL
    }

    fun setOpenAiModel(model: String) {
        val trimmed = model.trim().ifEmpty { DEFAULT_OPENAI_MODEL }
        prefs.edit().putString(KEY_OPENAI_MODEL, trimmed).apply()
        _openAiModelFlow.value = trimmed
    }

    fun hasOpenAiApiKey(): Boolean = getOpenAiApiKey().isNotBlank()

    fun getOpenAiApiKey(): String {
        return prefs.getString(KEY_OPENAI_API_KEY, "") ?: ""
    }

    fun setOpenAiApiKey(key: String) {
        val trimmed = key.trim()
        prefs.edit().putString(KEY_OPENAI_API_KEY, trimmed).apply()
        _hasOpenAiApiKeyFlow.value = trimmed.isNotBlank()
        if (trimmed.isBlank() && getAiProvider() == AIProviderType.OPENAI_COMPATIBLE) {
            prefs.edit().putBoolean(KEY_ENDPOINT_REACHABLE, false).apply()
            _billingUsageFlow.value = _billingUsageFlow.value.copy(isEndpointReachable = false)
        }
    }

    fun getActiveBaseUrl(): String = when (getAiProvider()) {
        AIProviderType.LOCAL -> getLocalEndpoint()
        AIProviderType.OPENAI_COMPATIBLE -> getOpenAiBaseUrl()
    }

    fun getActiveModel(): String = when (getAiProvider()) {
        AIProviderType.LOCAL -> getLocalModel()
        AIProviderType.OPENAI_COMPATIBLE -> getOpenAiModel()
    }

    fun setActiveModel(model: String) {
        when (getAiProvider()) {
            AIProviderType.LOCAL -> setLocalModel(model)
            AIProviderType.OPENAI_COMPATIBLE -> setOpenAiModel(model)
        }
    }

    fun clearApiKeys() {
        prefs.edit()
            .remove(KEY_OPENAI_API_KEY)
            .putBoolean(KEY_ENDPOINT_REACHABLE, false)
            .apply()
        _hasOpenAiApiKeyFlow.value = false
        _billingUsageFlow.value = _billingUsageFlow.value.copy(isEndpointReachable = false)
    }

    // --- Widget Auth Secret (stored encrypted, never plaintext SharedPreferences) ---
    fun getOrCreateWidgetSecret(): String {
        val existing = prefs.getString(KEY_WIDGET_SECRET, null)
        if (!existing.isNullOrBlank()) return existing
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val generated = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString(KEY_WIDGET_SECRET, generated).apply()
        return generated
    }

    fun getWidgetSecret(): String? = prefs.getString(KEY_WIDGET_SECRET, null)

    // --- Genuine API Token Usage Telemetry ---
    fun getBillingUsage(): ApiBillingUsage {
        val pTokens = prefs.getLong(KEY_TOTAL_PROMPT_TOKENS, 0L)
        val cTokens = prefs.getLong(KEY_TOTAL_COMPLETION_TOKENS, 0L)
        return ApiBillingUsage(
            totalPromptTokens = pTokens,
            totalCompletionTokens = cTokens,
            totalTokens = pTokens + cTokens,
            totalRequests = prefs.getInt(KEY_TOTAL_REQUESTS, 0),
            lastRequestTokens = prefs.getInt(KEY_LAST_REQUEST_TOKENS, 0),
            lastProvider = prefs.getString(KEY_LAST_PROVIDER, "") ?: "",
            isEndpointReachable = prefs.getBoolean(KEY_ENDPOINT_REACHABLE, false),
            availableModelCount = prefs.getInt(KEY_AVAILABLE_MODEL_COUNT, 0),
            lastSyncedTimestamp = prefs.getLong(KEY_LAST_SYNCED, 0L)
        )
    }

    fun recordUsage(provider: String, promptTokens: Int, completionTokens: Int) {
        val current = getBillingUsage()
        val pAdd = promptTokens.coerceAtLeast(0)
        val cAdd = completionTokens.coerceAtLeast(0)
        val newPrompt = current.totalPromptTokens + pAdd
        val newCompletion = current.totalCompletionTokens + cAdd
        val newReqs = current.totalRequests + 1
        val lastReqTokens = pAdd + cAdd

        prefs.edit()
            .putLong(KEY_TOTAL_PROMPT_TOKENS, newPrompt)
            .putLong(KEY_TOTAL_COMPLETION_TOKENS, newCompletion)
            .putInt(KEY_TOTAL_REQUESTS, newReqs)
            .putInt(KEY_LAST_REQUEST_TOKENS, lastReqTokens)
            .putString(KEY_LAST_PROVIDER, provider)
            .apply()

        _billingUsageFlow.value = current.copy(
            totalPromptTokens = newPrompt,
            totalCompletionTokens = newCompletion,
            totalTokens = newPrompt + newCompletion,
            totalRequests = newReqs,
            lastRequestTokens = lastReqTokens,
            lastProvider = provider
        )
    }

    fun updateEndpointHealth(isReachable: Boolean, modelCount: Int) {
        val now = System.currentTimeMillis()
        prefs.edit()
            .putBoolean(KEY_ENDPOINT_REACHABLE, isReachable)
            .putInt(KEY_AVAILABLE_MODEL_COUNT, modelCount.coerceAtLeast(0))
            .putLong(KEY_LAST_SYNCED, now)
            .apply()
        _billingUsageFlow.value = getBillingUsage().copy(
            isEndpointReachable = isReachable,
            availableModelCount = modelCount.coerceAtLeast(0),
            lastSyncedTimestamp = now
        )
    }

    fun resetUsageMetrics() {
        prefs.edit()
            .putLong(KEY_TOTAL_PROMPT_TOKENS, 0L)
            .putLong(KEY_TOTAL_COMPLETION_TOKENS, 0L)
            .putInt(KEY_TOTAL_REQUESTS, 0)
            .putInt(KEY_LAST_REQUEST_TOKENS, 0)
            .putString(KEY_LAST_PROVIDER, "")
            .apply()
        _billingUsageFlow.value = getBillingUsage().copy(
            totalPromptTokens = 0L,
            totalCompletionTokens = 0L,
            totalTokens = 0L,
            totalRequests = 0,
            lastRequestTokens = 0,
            lastProvider = ""
        )
    }

    companion object {
        private const val PREFS_FILE_NAME = "bai_secure_prefs"
        private const val KEY_AI_PROVIDER = "key_ai_provider"
        private const val KEY_LOCAL_ENDPOINT = "key_local_endpoint"
        private const val KEY_LOCAL_MODEL = "key_local_model"
        private const val KEY_OPENAI_BASE_URL = "key_openai_base_url"
        private const val KEY_OPENAI_MODEL = "key_openai_model"
        private const val KEY_OPENAI_API_KEY = "key_openai_api_key"
        private const val KEY_WIDGET_SECRET = "key_widget_secret"
        private const val KEY_ENDPOINT_REACHABLE = "key_endpoint_reachable"
        private const val KEY_AVAILABLE_MODEL_COUNT = "key_available_model_count"
        private const val KEY_LAST_SYNCED = "key_last_synced"
        private const val KEY_TOTAL_PROMPT_TOKENS = "key_total_prompt_tokens"
        private const val KEY_TOTAL_COMPLETION_TOKENS = "key_total_completion_tokens"
        private const val KEY_TOTAL_REQUESTS = "key_total_requests"
        private const val KEY_LAST_REQUEST_TOKENS = "key_last_request_tokens"
        private const val KEY_LAST_PROVIDER = "key_last_provider"

        // Legacy keys cleaned up on init
        private const val LEGACY_KEY_OLLAMA_ENDPOINT = "key_ollama_endpoint"
        private const val LEGACY_KEY_DEEPSEEK_API_KEY = "key_deepseek_api_key"
        private const val LEGACY_KEY_DEEPSEEK_MODEL = "key_deepseek_model"
        private val LEGACY_KEYS_TO_REMOVE = listOf(
            "key_gemini_api_key",
            "key_gemini_model",
            "key_gemini_api_reachable",
            "key_bridge_url",
            "key_dangerously_skip_permissions",
            "key_ollama_endpoint",
            "key_deepseek_api_key",
            "key_deepseek_model",
            "key_deepseek_prompt_tokens",
            "key_deepseek_completion_tokens",
            "key_deepseek_requests",
            "key_deepseek_api_reachable",
            "key_deepseek_model_count",
            "key_deepseek_balance_available",
            "key_deepseek_balance_currency",
            "key_deepseek_total_balance",
            "key_deepseek_granted_balance",
            "key_deepseek_topped_up_balance"
        )

        const val DEFAULT_LOCAL_ENDPOINT = "http://127.0.0.1:8000/v1"
        const val DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"

        fun isLoopbackUrl(url: String): Boolean {
            val lower = url.trim().lowercase()
            val host = lower.removePrefix("http://").removePrefix("https://")
                .substringBefore("/").substringBefore(":")
            return host == "127.0.0.1" || host == "localhost" || host == "[::1]" || host == "::1"
        }

        fun normalizeBaseUrl(raw: String, isLocal: Boolean): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) {
                return if (isLocal) DEFAULT_LOCAL_ENDPOINT else DEFAULT_OPENAI_BASE_URL
            }
            val withScheme = when {
                trimmed.startsWith("http://", ignoreCase = true) -> {
                    // Enforce HTTPS for non-loopback remote endpoints
                    if (!isLocal && !isLoopbackUrl(trimmed)) {
                        "https://" + trimmed.substringAfter("://")
                    } else {
                        trimmed
                    }
                }
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                isLocal || isLoopbackUrl(trimmed) -> "http://$trimmed"
                else -> "https://$trimmed"
            }
            return withScheme
                .removeSuffix("/chat/completions")
                .removeSuffix("/models")
                .trimEnd('/')
        }
    }
}
