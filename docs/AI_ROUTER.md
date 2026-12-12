# Unified AI Router — BAI-Studio

> **Navigation**: [Documentation Hub](README.md) • [User Guide & Manual](USER_GUIDE.md) • [Capabilities Reference](CAPABILITIES.md) • [System Architecture](architecture.md) • **AI Router**

## Architecture

BAI-Studio uses a single OpenAI-compatible client ([AiClient.kt](../app/src/main/java/com/bai/studio/ai/AiClient.kt)) fronted by [AIProviderRepository.kt](../app/src/main/java/com/bai/studio/ai/AIProviderRepository.kt), supporting two clean backend modes (`AIProviderType`):

```mermaid
graph LR
    App["BaiAgent / Chat / Forge / Oracle / Coach / ChallengeExtractor"] --> Repo["AIProviderRepository / AiClient"]
    Repo -->|"LOCAL (Loopback HTTP)"| Local["OlliteRT (:8000) / Ollama (:11434) / llama.cpp (:8080)"]
    Repo -->|"OPENAI_COMPATIBLE (HTTPS + Bearer)"| Remote["OpenAI / Gemini / DeepSeek / OpenRouter / Groq / Custom HTTPS"]
```

---

## Backend Modes

### 1. Local Model (`AIProviderType.LOCAL`)
- **Transport**: Loopback HTTP (`http://127.0.0.1:8000/v1` default for `OlliteRT`, `http://127.0.0.1:11434/v1` for `Ollama`, or `http://127.0.0.1:8080/v1` for `llama.cpp`).
- **Model Discovery**: Queries `GET {baseUrl}/models` (with automatic loopback `/api/tags` fallback for native Ollama) and auto-selects the active local model when left blank.
- **Native Ollama Fallback**: For simple completions, falls back to `/api/generate` on loopback HTTP 404.
- **Privacy**: 100% offline-capable; zero API key required.

### 2. OpenAI-Compatible API (`AIProviderType.OPENAI_COMPATIBLE`)
- **Transport**: Strictly HTTPS (`https://...`) for all non-loopback hosts, calling standard `/chat/completions` (SSE `stream = true` with `stream_options.include_usage = true`) and `/models`.
- **Presets**: Built-in one-tap presets in Settings for **OpenAI**, **Gemini**, **DeepSeek**, **OpenRouter**, **Groq**, or any custom OpenAI-compatible server (`vLLM`, `LiteLLM`, self-hosted HTTPS gateway).
- **Encrypted Credentials**: API keys are stored exclusively in AES-256-GCM `EncryptedSharedPreferences` ([SecurePreferencesManager.kt](../app/src/main/java/com/bai/studio/security/SecurePreferencesManager.kt)) with StrongBox key backing where available and fail-closed encrypted recovery.

---

## Genuine Telemetry Policy

- Token usage (`prompt_tokens`, `completion_tokens`, `total_tokens`, request count) is recorded **only** from genuine `usage` objects returned by the configured API server — never estimated from string lengths.
- Endpoint reachability (`isEndpointReachable`) always resets to `false` on cold launch and updates exclusively after live `GET /models` probes.
