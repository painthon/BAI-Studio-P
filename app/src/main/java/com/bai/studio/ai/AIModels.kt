package com.bai.studio.ai

/**
 * Supported AI backends:
 * - LOCAL: Loopback on-device inference server (OlliteRT, Ollama, llama.cpp OpenAI-compatible server)
 * - OPENAI_COMPATIBLE: Any remote HTTPS OpenAI-compatible Chat Completions API
 */
enum class AIProviderType(val displayName: String, val isLocal: Boolean) {
    LOCAL("Local Model", isLocal = true),
    OPENAI_COMPATIBLE("OpenAI-Compatible API", isLocal = false)
}

data class OpenAiApiPreset(
    val id: String,
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
    val isLocal: Boolean = false
) {
    companion object {
        val LOCAL_PRESETS = listOf(
            OpenAiApiPreset(
                id = "ollitert",
                label = "OlliteRT (:8000)",
                baseUrl = "http://127.0.0.1:8000/v1",
                defaultModel = "",
                isLocal = true
            ),
            OpenAiApiPreset(
                id = "ollama",
                label = "Ollama (:11434)",
                baseUrl = "http://127.0.0.1:11434/v1",
                defaultModel = "llama3.2",
                isLocal = true
            ),
            OpenAiApiPreset(
                id = "llamacpp",
                label = "llama.cpp (:8080)",
                baseUrl = "http://127.0.0.1:8080/v1",
                defaultModel = "",
                isLocal = true
            )
        )

        val REMOTE_PRESETS = listOf(
            OpenAiApiPreset(
                id = "openai",
                label = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                defaultModel = "gpt-4o-mini"
            ),
            OpenAiApiPreset(
                id = "gemini",
                label = "Gemini",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                defaultModel = "gemini-2.5-flash"
            ),
            OpenAiApiPreset(
                id = "deepseek",
                label = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                defaultModel = "deepseek-chat"
            ),
            OpenAiApiPreset(
                id = "openrouter",
                label = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                defaultModel = "openai/gpt-4o-mini"
            ),
            OpenAiApiPreset(
                id = "groq",
                label = "Groq",
                baseUrl = "https://api.groq.com/openai/v1",
                defaultModel = "llama-3.3-70b-versatile"
            )
        )
    }
}

sealed class AiResult<out T> {
    data class Success<T>(val data: T) : AiResult<T>()
    data class Error(val message: String, val throwable: Throwable? = null) : AiResult<Nothing>()
    data object Loading : AiResult<Nothing>()
}
