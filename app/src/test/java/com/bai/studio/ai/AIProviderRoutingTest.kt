package com.bai.studio.ai

import com.bai.studio.domain.model.BaiHttp
import com.bai.studio.security.SecurePreferencesManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AIProviderRoutingTest {

    @Test
    fun providerTypesContainOnlyLocalAndOpenAiCompatible() {
        val types = AIProviderType.entries
        assertEquals(2, types.size)
        assertTrue(AIProviderType.LOCAL.isLocal)
        assertFalse(AIProviderType.OPENAI_COMPATIBLE.isLocal)
    }

    @Test
    fun normalizeBaseUrlUpgradesNonLoopbackRemoteHttpToHttps() {
        val normalized = SecurePreferencesManager.normalizeBaseUrl("http://api.example.com/v1/chat/completions", isLocal = false)
        assertEquals("https://api.example.com/v1", normalized)
    }

    @Test
    fun normalizeBaseUrlPreservesLoopbackHttpForLocalModels() {
        val normalized = SecurePreferencesManager.normalizeBaseUrl("127.0.0.1:8000/v1/", isLocal = true)
        assertEquals("http://127.0.0.1:8000/v1", normalized)
    }

    @Test
    fun validateRemoteUrlRejectsCleartextHttpAndLoopback() {
        val httpError = runCatching { BaiHttp.validateRemoteUrl("http://example.com/payload.sub") }.exceptionOrNull()
        assertTrue(httpError is IllegalArgumentException)

        val localhostError = runCatching { BaiHttp.validateRemoteUrl("https://localhost/secret") }.exceptionOrNull()
        assertTrue(localhostError is SecurityException)
    }

    @Test
    fun remotePresetsIncludeGeminiOpenAiCompatibleApi() {
        val gemini = OpenAiApiPreset.REMOTE_PRESETS.firstOrNull { it.id == "gemini" }
        assertTrue(gemini != null)
        assertFalse(gemini!!.isLocal)
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai",
            SecurePreferencesManager.normalizeBaseUrl(gemini.baseUrl, isLocal = false)
        )
        assertEquals("gemini-2.5-flash", gemini.defaultModel)
    }

    @Test
    fun billingUsageDefaultsToGenuineZeroes() {
        val usage = ApiBillingUsage()
        assertEquals(0L, usage.totalTokens)
        assertEquals(0, usage.totalRequests)
        assertFalse(usage.isEndpointReachable)
    }
}
