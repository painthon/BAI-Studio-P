package com.bai.studio.ai

import com.bai.studio.data.ModelInfo
import com.bai.studio.security.SecurePreferencesManager
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified AI provider facade routing exclusively to either:
 * 1. A local loopback OpenAI-compatible server (OlliteRT, Ollama, llama.cpp), or
 * 2. A remote HTTPS OpenAI-compatible Chat Completions API.
 */
@Singleton
class AIProviderRepository @Inject constructor(
    private val aiClient: AiClient,
    private val securePrefs: SecurePreferencesManager
) {
    val activeProviderFlow: StateFlow<AIProviderType> = securePrefs.aiProviderFlow
    val billingUsageFlow: StateFlow<ApiBillingUsage> = securePrefs.billingUsageFlow

    fun getActiveProvider(): AIProviderType = securePrefs.getAiProvider()

    suspend fun generateText(
        prompt: String,
        systemPrompt: String = "You are an expert AI tactical hardware and companion assistant."
    ): Result<String> {
        val text = aiClient.chatSimple(prompt = prompt, systemPrompt = systemPrompt)
        return if (!text.isNullOrBlank()) {
            Result.success(text)
        } else {
            Result.failure(IllegalStateException("AI endpoint returned an empty response or is unreachable."))
        }
    }

    suspend fun discoverModels(
        baseUrlOverride: String? = null,
        apiKeyOverride: String? = null
    ): Result<List<ModelInfo>> = aiClient.discoverModels(baseUrlOverride, apiKeyOverride)

    fun clearApiKeys() {
        securePrefs.clearApiKeys()
    }
}
