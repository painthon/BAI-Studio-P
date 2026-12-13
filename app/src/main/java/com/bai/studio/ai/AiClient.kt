package com.bai.studio.ai

import android.util.Log
import com.bai.studio.data.ModelInfo
import com.bai.studio.data.SettingsStore
import com.bai.studio.domain.model.*
import com.bai.studio.security.InputValidator
import com.bai.studio.security.RateLimiter
import com.bai.studio.security.SecurePreferencesManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified OpenAI-compatible AI client supporting:
 * 1. Local loopback inference servers (OlliteRT, Ollama, llama.cpp), and
 * 2. Remote HTTPS OpenAI-compatible APIs (OpenAI, DeepSeek, OpenRouter, Groq, self-hosted).
 *
 * Includes tool calling, SSE streaming with genuine usage reporting, rate limiting,
 * and exponential backoff retry.
 */
@Singleton
class AiClient @Inject constructor(
    private val securePrefs: SecurePreferencesManager,
    private val settingsStore: SettingsStore,
    private val client: OkHttpClient
) {

    private val json = BaiJson.default

    // Rate limiter: 30 requests per minute
    private val rateLimiter = RateLimiter(maxRequests = 30, windowMs = 60_000)
    private val toolUnsupportedModels = ConcurrentHashMap<String, Long>()

    // Retry configuration
    private object RetryConfig {
        const val MAX_RETRIES = 2
        const val INITIAL_DELAY_MS = 700L
        const val MAX_DELAY_MS = 10000L
        const val BACKOFF_MULTIPLIER = 2.0
    }

    // Use centralized prompt system for consistency and maintainability
    private val baseSystemPrompt = BaiPrompts.SYSTEM_PROMPT

    /**
     * Send a chat completion request with tool calling.
     * Includes rate limiting, retry logic with exponential backoff, and response validation.
     */
    suspend fun chat(
        messages: List<ChatMessage>,
        sessionId: String,
        modelOverride: String? = null,
        systemPromptOverride: String? = null,
        temperature: Double? = null,
        maxTokens: Int? = null
    ): ChatCompletionResult = streamChat(
        messages = messages,
        sessionId = sessionId,
        modelOverride = modelOverride,
        systemPromptOverride = systemPromptOverride,
        temperature = temperature,
        maxTokens = maxTokens,
        onPartialContent = null
    )

    /**
     * Send a chat completion request using SSE streaming (`stream = true`) when supported by the
     * endpoint, emitting partial assistant content chunks incrementally via [onPartialContent].
     * Automatically handles standard non-streaming JSON responses or falls back to retryable REST.
     */
    suspend fun streamChat(
        messages: List<ChatMessage>,
        sessionId: String,
        modelOverride: String? = null,
        systemPromptOverride: String? = null,
        temperature: Double? = null,
        maxTokens: Int? = null,
        onPartialContent: ((String) -> Unit)? = null
    ): ChatCompletionResult = withContext(Dispatchers.IO) {
        // Check rate limit
        if (!rateLimiter.tryAcquire()) {
            val waitTime = rateLimiter.timeUntilReset() / 1000
            return@withContext ChatCompletionResult.Error(
                "Rate limit exceeded. Please wait ${waitTime}s before trying again."
            )
        }

        val endpoint = resolveEndpoint(customModel = modelOverride)
        if (!endpoint.isLocal && endpoint.apiKey.isBlank()) {
            return@withContext ChatCompletionResult.Error(
                "API key is required for ${endpoint.providerName}. Configure it in Settings."
            )
        }
        val (apiUrl, apiKey, model, providerName) = endpoint

        val compactMessages = trimConversationForRequest(messages)

        // Image preprocessing is handled by BaiAgent.processAIResponse() before
        // calling chat(). If images somehow survive (e.g. direct chat() call), handle
        // them here as a safety net.
        val hasImages = compactMessages.any { !it.imageAttachments.isNullOrEmpty() }
        val processedMessages = if (hasImages) {
            Log.w(TAG, "chat(): images still present at chat() entry — running safety-net preprocessing")
            preprocessImagesAsText(compactMessages, apiKey)
        } else {
            compactMessages
        }

        val basePrompt = BaiPrompts.systemPrompt(settingsStore.externalNrf24Enabled.first())
        val systemPrompt = if (!systemPromptOverride.isNullOrBlank()) {
            "$basePrompt\n\n${systemPromptOverride.trim()}"
        } else {
            basePrompt
        }

        val requestMessages = buildList {
            add(LlmMessage.text(role = "system", content = systemPrompt))
            addAll(sanitizeAndBuildRequestMessages(processedMessages))
        }

        val candidateModels = listOf(model)
        var lastError: ChatCompletionResult.Error? = null
        val attemptedModels = mutableListOf<String>()
        val unsupportedModels = mutableListOf<String>()
        val useStreaming = onPartialContent != null

        for (candidateModel in candidateModels) {
            attemptedModels.add(candidateModel)

            val result = if (useStreaming) {
                executeStreamingWithFallback(
                    apiUrl = apiUrl,
                    apiKey = apiKey,
                    model = candidateModel,
                    messages = requestMessages,
                    temperature = temperature,
                    maxTokens = maxTokens,
                    onPartialContent = onPartialContent!!
                )
            } else {
                executeWithRetry(
                    buildToolCallingRequest(
                        apiUrl = apiUrl,
                        apiKey = apiKey,
                        model = candidateModel,
                        messages = requestMessages,
                        temperature = temperature,
                        maxTokens = maxTokens
                    )
                )
            }

            when (result) {
                is ChatCompletionResult.Success -> {
                    toolUnsupportedModels.remove(candidateModel)
                    // Genuine API-reported usage only (never synthesize length/4 estimates)
                    val pTokens = result.promptTokens ?: 0
                    val cTokens = result.completionTokens ?: 0
                    securePrefs.recordUsage(
                        provider = "$providerName ($candidateModel)",
                        promptTokens = pTokens,
                        completionTokens = cTokens
                    )
                    return@withContext result
                }

                is ChatCompletionResult.Error -> {
                    lastError = result

                    if (isToolResultPairingError(result.message)) {
                        return@withContext ChatCompletionResult.Error(
                            "Tool-call history is out of sync for this conversation. Start a new chat session and retry."
                        )
                    }

                    if (isToolUseUnsupportedError(result.message)) {
                        markToolModelUnsupported(candidateModel)
                        unsupportedModels.add(candidateModel)
                        continue
                    }

                    if (isModelAvailabilityError(result.message)) {
                        continue
                    }

                    return@withContext result
                }
            }
        }

        val uniqueUnsupported = unsupportedModels.distinct()
        if (uniqueUnsupported.isNotEmpty()) {
            val attemptedPreview = attemptedModels.distinct().take(MAX_ERROR_MODEL_LIST).joinToString(", ")
            return@withContext ChatCompletionResult.Error(
                "No tool-use endpoints were available for the configured model set. " +
                        "Tried: $attemptedPreview. Select a tool-capable model in Settings."
            )
        }

        lastError ?: ChatCompletionResult.Error("Unable to find a working model for tool execution.")
    }

    /**
     * Pre-process messages that contain images by sending each image to a fast
     * vision model (Gemini Flash) for description, then replacing the image
     * attachments with the text description. This allows the primary model
     * (which may not support images) to understand what the user photographed.
     */
    internal suspend fun preprocessImagesAsText(
        messages: List<ChatMessage>,
        apiKey: String
    ): List<ChatMessage> = coroutineScope {
        val imageCount = messages.sumOf { it.imageAttachments?.size ?: 0 }
        Log.d(TAG, "preprocessImagesAsText: processing $imageCount image(s) across ${messages.size} message(s)")

        messages.map { msg ->
            if (msg.imageAttachments.isNullOrEmpty()) return@map msg

            // Process all images in parallel for faster response
            val results = msg.imageAttachments.map { attachment ->
                async { describeImage(apiKey, attachment) }
            }.awaitAll()
            val descriptions = results.filterNotNull()
            val failedCount = results.size - descriptions.size

            Log.d(TAG, "preprocessImagesAsText: ${descriptions.size}/${results.size} image(s) described successfully")

            if (descriptions.isEmpty()) {
                // All image descriptions failed — let the model know images were attached
                Log.e(TAG, "preprocessImagesAsText: ALL ${results.size} image description(s) failed")
                val failNote = "[${msg.imageAttachments.size} image(s) were attached but could not be analyzed. " +
                    "Ask the user to try again or describe what they see.]"
                val fallbackContent = if (msg.content.isNotBlank()) {
                    "$failNote\n\n${msg.content}"
                } else {
                    failNote
                }
                return@map msg.copy(content = fallbackContent, imageAttachments = null)
            }

            val imageContext = buildString {
                descriptions.forEach { desc -> appendLine("[Attached image: $desc]") }
                if (failedCount > 0) {
                    appendLine("[$failedCount additional image(s) could not be analyzed]")
                }
            }.trim()
            val updatedContent = if (msg.content.isNotBlank()) {
                "$imageContext\n\n${msg.content}"
            } else {
                imageContext
            }

            msg.copy(content = updatedContent, imageAttachments = null)
        }
    }

    /**
     * Public entry point for agent-initiated photo analysis (request_photo action).
     * Sends the image to the active configured endpoint/model.
     */
    suspend fun describeImageForAgent(
        attachment: ImageAttachment,
        prompt: String
    ): String? = withContext(Dispatchers.IO) {
        val endpoint = resolveEndpoint()
        if (!endpoint.isLocal && endpoint.apiKey.isBlank()) {
            Log.w(TAG, "describeImageForAgent: missing API key for remote endpoint")
            return@withContext null
        }

        val visionMessages = listOf(
            LlmMessage.text(
                role = "system",
                content = VISION_SYSTEM_PROMPT
            ),
            LlmMessage.multimodal(
                role = "user",
                text = prompt,
                images = listOf(
                    ImageContent(
                        base64Data = attachment.base64Data,
                        mimeType = attachment.mimeType,
                        detail = "high"
                    )
                )
            )
        )

        try {
            val request = LlmRequest(
                model = endpoint.model,
                messages = visionMessages,
                tools = null,
                toolChoice = null,
                maxTokens = 500
            )
            val httpRequest = buildHttpRequest(
                apiUrl = endpoint.apiUrl,
                apiKey = endpoint.apiKey,
                bodyJson = json.encodeToString(request),
                stream = false
            )
            when (val result = executeWithRetry(httpRequest)) {
                is ChatCompletionResult.Success -> result.content.takeIf { it.isNotBlank() }
                is ChatCompletionResult.Error -> {
                    Log.w(TAG, "describeImageForAgent failed: ${result.message}")
                    null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "describeImageForAgent exception: ${e.message}")
            null
        }
    }

    /**
     * Send a single image to the active configured model for description.
     */
    private suspend fun describeImage(
        apiKey: String,
        attachment: ImageAttachment
    ): String? = withContext(Dispatchers.IO) {
        val endpoint = resolveEndpoint()
        val effectiveKey = apiKey.ifBlank { endpoint.apiKey }
        if (!endpoint.isLocal && effectiveKey.isBlank()) {
            return@withContext null
        }

        val visionMessages = listOf(
            LlmMessage.text(
                role = "system",
                content = VISION_SYSTEM_PROMPT
            ),
            LlmMessage.multimodal(
                role = "user",
                text = "Describe this image in detail. What device, brand, model, or item is shown?",
                images = listOf(
                    ImageContent(
                        base64Data = attachment.base64Data,
                        mimeType = attachment.mimeType,
                        detail = "high"
                    )
                )
            )
        )

        try {
            val request = LlmRequest(
                model = endpoint.model,
                messages = visionMessages,
                tools = null,
                toolChoice = null,
                maxTokens = 300
            )
            val httpRequest = buildHttpRequest(
                apiUrl = endpoint.apiUrl,
                apiKey = effectiveKey,
                bodyJson = json.encodeToString(request),
                stream = false
            )
            when (val result = executeWithRetry(httpRequest)) {
                is ChatCompletionResult.Success -> result.content.takeIf { it.isNotBlank() }
                is ChatCompletionResult.Error -> {
                    Log.w(TAG, "describeImage failed: ${result.message}")
                    null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "describeImage exception: ${e.message}")
            null
        }
    }

    /**
     * Simple text-only chat without tool calling.
     * Used by ForgeEngine and AIProviderRepository for direct text generation.
     */
    suspend fun chatSimple(
        prompt: String,
        systemPrompt: String = "You are an expert AI tactical hardware and companion assistant."
    ): String? = withContext(Dispatchers.IO) {
        if (!rateLimiter.tryAcquire()) return@withContext null
        val endpoint = resolveEndpoint()
        if (!endpoint.isLocal && endpoint.apiKey.isBlank()) return@withContext null

        val request = LlmRequest(
            model = endpoint.model,
            messages = listOf(
                LlmMessage.text(role = "system", content = systemPrompt),
                LlmMessage.text(role = "user", content = prompt)
            ),
            tools = null,
            toolChoice = null,
            maxTokens = FORGE_RESPONSE_MAX_TOKENS
        )
        val httpRequest = buildHttpRequest(
            apiUrl = endpoint.apiUrl,
            apiKey = endpoint.apiKey,
            bodyJson = json.encodeToString(request),
            stream = false
        )
        when (val result = executeWithRetry(httpRequest)) {
            is ChatCompletionResult.Success -> {
                securePrefs.recordUsage(
                    provider = "${endpoint.providerName} (${endpoint.model})",
                    promptTokens = result.promptTokens ?: 0,
                    completionTokens = result.completionTokens ?: 0
                )
                result.content.takeIf { it.isNotBlank() }
            }
            is ChatCompletionResult.Error -> {
                // Optional loopback fallback for native Ollama /api/generate when /v1/chat/completions is unavailable
                if (endpoint.isLocal && result.message.contains("404")) {
                    tryNativeOllamaGenerate(endpoint, systemPrompt, prompt)
                } else {
                    null
                }
            }
        }
    }

    private fun tryNativeOllamaGenerate(
        endpoint: EndpointConfig,
        systemPrompt: String,
        prompt: String
    ): String? {
        return try {
            val baseRoot = endpoint.apiUrl
                .substringBefore("/v1/chat/completions")
                .substringBefore("/chat/completions")
                .trimEnd('/')
            val payload = JsonObject(mapOf(
                "model" to JsonPrimitive(endpoint.model),
                "system" to JsonPrimitive(systemPrompt),
                "prompt" to JsonPrimitive(prompt),
                "stream" to JsonPrimitive(false)
            ))
            val req = Request.Builder()
                .url("$baseRoot/api/generate")
                .addHeader("Content-Type", "application/json")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                val obj = json.parseToJsonElement(body).jsonObject
                obj["response"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Discover available models from `GET {baseUrl}/models` (with `/api/tags` fallback for loopback Ollama)
     * and update endpoint reachability telemetry.
     */
    suspend fun discoverModels(
        baseUrlOverride: String? = null,
        apiKeyOverride: String? = null
    ): Result<List<ModelInfo>> = withContext(Dispatchers.IO) {
        val provider = securePrefs.getAiProvider()
        val isLocal = provider == AIProviderType.LOCAL
        val baseUrl = baseUrlOverride?.takeIf { it.isNotBlank() }
            ?.let { SecurePreferencesManager.normalizeBaseUrl(it, isLocal) }
            ?: securePrefs.getActiveBaseUrl()
        val apiKey = apiKeyOverride?.trim()
            ?: if (isLocal) "" else securePrefs.getOpenAiApiKey().trim()

        val modelsUrl = if (baseUrl.endsWith("/models")) baseUrl else "$baseUrl/models"
        try {
            val reqBuilder = Request.Builder()
                .url(modelsUrl)
                .get()
            if (apiKey.isNotBlank()) {
                reqBuilder.addHeader("Authorization", "Bearer $apiKey")
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val parsed = parseOpenAiModelsList(body)
                    securePrefs.updateEndpointHealth(isReachable = true, modelCount = parsed.size)
                    return@withContext Result.success(parsed)
                }
                if (isLocal && resp.code == 404) {
                    val ollamaModels = tryOllamaTagsDiscovery(baseUrl)
                    if (ollamaModels != null) {
                        securePrefs.updateEndpointHealth(isReachable = true, modelCount = ollamaModels.size)
                        return@withContext Result.success(ollamaModels)
                    }
                }
                securePrefs.updateEndpointHealth(isReachable = false, modelCount = 0)
                Result.failure(IOException("Endpoint returned HTTP ${resp.code}"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isLocal) {
                val ollamaModels = tryOllamaTagsDiscovery(baseUrl)
                if (ollamaModels != null) {
                    securePrefs.updateEndpointHealth(isReachable = true, modelCount = ollamaModels.size)
                    return@withContext Result.success(ollamaModels)
                }
            }
            securePrefs.updateEndpointHealth(isReachable = false, modelCount = 0)
            Result.failure(e)
        }
    }

    private fun parseOpenAiModelsList(body: String): List<ModelInfo> {
        if (body.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val data = root["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { el ->
            val obj = el.jsonObject
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (id.isEmpty()) return@mapNotNull null
            val owner = obj["owned_by"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            ModelInfo(
                id = id,
                displayName = id.substringAfter("/"),
                description = if (owner.isNotEmpty()) owner else "OpenAI-compatible model"
            )
        }.distinctBy { it.id }
    }

    private fun tryOllamaTagsDiscovery(baseUrl: String): List<ModelInfo>? {
        return try {
            val root = baseUrl.removeSuffix("/v1").trimEnd('/')
            val req = Request.Builder().url("$root/api/tags").get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                val models = json.parseToJsonElement(body).jsonObject["models"]?.jsonArray ?: return emptyList()
                models.mapNotNull { el ->
                    val name = el.jsonObject["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (name.isEmpty()) null else ModelInfo(id = name, displayName = name, description = "Local Ollama model")
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun buildHttpRequest(
        apiUrl: String,
        apiKey: String,
        bodyJson: String,
        stream: Boolean
    ): Request {
        val builder = Request.Builder()
            .url(apiUrl)
            .addHeader("Content-Type", "application/json")
        if (apiKey.isNotBlank()) {
            builder.addHeader("Authorization", "Bearer $apiKey")
        }
        if (stream) {
            builder.addHeader("Accept", "text/event-stream")
        }
        return builder.post(bodyJson.toRequestBody("application/json".toMediaType())).build()
    }

    private fun buildToolCallingRequest(
        apiUrl: String,
        apiKey: String,
        model: String,
        messages: List<LlmMessage>,
        stream: Boolean = false,
        temperature: Double? = null,
        maxTokens: Int? = null
    ): Request {
        val request = LlmRequest(
            model = model,
            messages = messages,
            tools = listOf(EXECUTE_COMMAND_TOOL),
            toolChoice = "auto",
            maxTokens = maxTokens ?: TOOL_CALL_RESPONSE_MAX_TOKENS,
            temperature = temperature,
            stream = if (stream) true else null,
            streamOptions = if (stream) LlmStreamOptions(includeUsage = true) else null
        )

        return buildHttpRequest(
            apiUrl = apiUrl,
            apiKey = apiKey,
            bodyJson = json.encodeToString(request),
            stream = stream
        )
    }

    private suspend fun executeStreamingWithFallback(
        apiUrl: String,
        apiKey: String,
        model: String,
        messages: List<LlmMessage>,
        temperature: Double? = null,
        maxTokens: Int? = null,
        onPartialContent: (String) -> Unit
    ): ChatCompletionResult {
        val streamRequest = buildToolCallingRequest(
            apiUrl = apiUrl,
            apiKey = apiKey,
            model = model,
            messages = messages,
            stream = true,
            temperature = temperature,
            maxTokens = maxTokens
        )
        return try {
            client.newCall(streamRequest).execute().use { response ->
                val contentType = response.header("Content-Type").orEmpty()
                if (!response.isSuccessful) {
                    val bodyPreview = response.body?.string()?.take(300)
                    if (response.code == 400 || response.code == 404 || response.code == 422 || response.code in 500..599) {
                        Log.w(TAG, "Streaming HTTP ${response.code}; falling back to standard request")
                        return executeWithRetry(
                            buildToolCallingRequest(
                                apiUrl = apiUrl,
                                apiKey = apiKey,
                                model = model,
                                messages = messages,
                                stream = false,
                                temperature = temperature,
                                maxTokens = maxTokens
                            )
                        )
                    }
                    return ChatCompletionResult.Error("API error: ${response.code} - ${bodyPreview ?: "Unknown error"}")
                }

                if (!contentType.contains("text/event-stream", ignoreCase = true)) {
                    val body = response.body?.string()
                        ?: return ChatCompletionResult.Error("Empty response from API")
                    return parseResponse(body)
                }

                val source = response.body?.source()
                    ?: return ChatCompletionResult.Error("Empty SSE stream")

                val contentBuilder = StringBuilder()
                val reasoningBuilder = StringBuilder()
                val toolAccumulators = linkedMapOf<Int, MutableTriple<String, StringBuilder, StringBuilder>>()
                var resolvedModel = model
                var promptTokens: Int? = null
                var completionTokens: Int? = null
                var totalTokens: Int? = null
                var lastEmitMs = 0L

                while (!source.exhausted()) {
                    val rawLine = source.readUtf8Line() ?: break
                    val line = rawLine.trim()
                    if (line.isEmpty() || line.startsWith(":")) continue
                    if (!line.startsWith("data:")) continue

                    val payload = line.removePrefix("data:").trim()
                    if (payload == "[DONE]") break

                    val root = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: continue
                    val errorObj = root["error"]?.jsonObject
                    if (errorObj != null) {
                        val msg = errorObj["message"]?.jsonPrimitive?.contentOrNull ?: "Streaming API error"
                        return ChatCompletionResult.Error("API error: $msg")
                    }

                    root["model"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                        resolvedModel = it
                    }
                    root["usage"]?.jsonObject?.let { usageObj ->
                        usageObj["prompt_tokens"]?.jsonPrimitive?.intOrNull?.let { promptTokens = it }
                        usageObj["completion_tokens"]?.jsonPrimitive?.intOrNull?.let { completionTokens = it }
                        usageObj["total_tokens"]?.jsonPrimitive?.intOrNull?.let { totalTokens = it }
                    }

                    val firstChoice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    val messageContainer = firstChoice?.get("delta")?.jsonObject
                        ?: firstChoice?.get("message")?.jsonObject

                    val chunkText = messageContainer?.get("content")?.let { el ->
                        when (el) {
                            is JsonPrimitive -> el.contentOrNull
                            is JsonArray -> el.mapNotNull { part ->
                                part.jsonObject["text"]?.jsonPrimitive?.contentOrNull
                            }.joinToString("")
                            else -> null
                        }
                    } ?: firstChoice?.get("text")?.jsonPrimitive?.contentOrNull
                      ?: root["response"]?.jsonPrimitive?.contentOrNull

                    if (!chunkText.isNullOrEmpty()) {
                        contentBuilder.append(chunkText)
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 75L || chunkText.contains('\n')) {
                            lastEmitMs = now
                            onPartialContent(contentBuilder.toString())
                        }
                    }

                    val chunkReasoning = messageContainer?.get("reasoning_content")?.jsonPrimitive?.contentOrNull
                    if (!chunkReasoning.isNullOrEmpty()) {
                        reasoningBuilder.append(chunkReasoning)
                    }

                    val deltaToolCalls = messageContainer?.get("tool_calls")?.jsonArray
                    deltaToolCalls?.forEach { tcEl ->
                        val tcObj = tcEl.jsonObject
                        val idx = tcObj["index"]?.jsonPrimitive?.intOrNull ?: 0
                        val entry = toolAccumulators.getOrPut(idx) {
                            MutableTriple("", StringBuilder(), StringBuilder())
                        }
                        tcObj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                            entry.first = it
                        }
                        val fnObj = tcObj["function"]?.jsonObject
                        fnObj?.get("name")?.jsonPrimitive?.contentOrNull?.let { entry.second.append(it) }
                        fnObj?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { entry.third.append(it) }
                    }
                }

                if (contentBuilder.isNotEmpty()) {
                    onPartialContent(contentBuilder.toString())
                }

                val assembledTools = toolAccumulators.entries
                    .sortedBy { it.key }
                    .mapNotNull { (_, acc) ->
                        val name = acc.second.toString().trim()
                        if (name.isBlank()) null
                        else ToolCall(
                            id = acc.first.ifBlank { "call_${System.nanoTime()}" },
                            name = name,
                            arguments = acc.third.toString()
                        )
                    }
                    .take(MAX_TOOL_CALLS_PER_RESPONSE)

                if (contentBuilder.isEmpty() && assembledTools.isEmpty()) {
                    Log.w(TAG, "SSE stream completed empty; falling back to non-streaming call")
                    return executeWithRetry(buildToolCallingRequest(apiUrl, apiKey, model, messages, stream = false))
                }

                ChatCompletionResult.Success(
                    content = contentBuilder.toString(),
                    toolCalls = assembledTools.takeIf { it.isNotEmpty() },
                    model = resolvedModel,
                    tokensUsed = totalTokens,
                    promptTokens = promptTokens,
                    completionTokens = completionTokens,
                    reasoningContent = reasoningBuilder.toString().takeIf { it.isNotEmpty() }
                )
            }
        } catch (e: IOException) {
            if (isDnsResolutionFailure(e)) {
                return ChatCompletionResult.Error(DNS_RESOLUTION_ERROR_MESSAGE)
            }
            Log.w(TAG, "Streaming failed (${e.message}); falling back to retryable REST call")
            executeWithRetry(buildToolCallingRequest(apiUrl, apiKey, model, messages, stream = false))
        } catch (e: Exception) {
            Log.w(TAG, "Streaming exception (${e.message}); falling back to retryable REST call")
            executeWithRetry(buildToolCallingRequest(apiUrl, apiKey, model, messages, stream = false))
        }
    }

    private data class MutableTriple<A, B, C>(
        var first: A,
        val second: B,
        val third: C
    )

    /**
     * Execute HTTP request with exponential backoff retry for transient failures
     * and automatic request self-healing on HTTP 400/422 model-requirement errors.
     */
    private suspend fun executeWithRetry(request: Request): ChatCompletionResult {
        var lastException: Exception? = null
        var delayMs = RetryConfig.INITIAL_DELAY_MS
        var currentRequest = request
        var attempt = 0
        var healAttempts = 0

        while (attempt < RetryConfig.MAX_RETRIES) {
            try {
                client.newCall(currentRequest).execute().use { response ->
                    val responseBody = response.body?.string()

                    // Check for rate limit from server
                    if (response.code == 429) {
                        val retryAfterSec = response.header("Retry-After")?.toLongOrNull()
                        if (retryAfterSec != null && retryAfterSec > 30L) {
                            return ChatCompletionResult.Error(
                                "API rate limited (429). Retry after ${retryAfterSec}s."
                            )
                        }
                        val waitSec = (retryAfterSec ?: 2L).coerceIn(1L, 30L)
                        delay(waitSec * 1000)
                        attempt++
                        continue
                    }

                    // Check for server errors (5xx) - these are retryable
                    if (response.code in 500..599) {
                        lastException = IOException("Server error: ${response.code}")
                        delay(delayMs)
                        delayMs = (delayMs * RetryConfig.BACKOFF_MULTIPLIER).toLong()
                            .coerceAtMost(RetryConfig.MAX_DELAY_MS)
                        attempt++
                        continue
                    }

                    // Self-heal 400/422 model-requirement errors (e.g. missing reasoning_content, unsupported params)
                    if ((response.code == 400 || response.code == 422) && healAttempts < 2 && !responseBody.isNullOrBlank()) {
                        val currentBodyJson = currentRequest.body?.let { body ->
                            okio.Buffer().also { body.writeTo(it) }.readUtf8()
                        }
                        val healedJson = currentBodyJson?.let {
                            healRequestJsonForApiError(it, response.code, responseBody)
                        }
                        if (healedJson != null) {
                            healAttempts++
                            Log.w(TAG, "Auto-healed HTTP ${response.code} request (attempt $healAttempts)")
                            currentRequest = currentRequest.newBuilder()
                                .post(healedJson.toRequestBody("application/json".toMediaType()))
                                .build()
                            continue
                        }
                    }

                    // Client errors (4xx except 429 / healed 400/422) are not retryable
                    if (!response.isSuccessful) {
                        val preview = responseBody?.take(300)?.ifBlank { null } ?: "Unknown error"
                        return ChatCompletionResult.Error(
                            "API error: ${response.code} - $preview"
                        )
                    }

                    if (responseBody == null) {
                        return ChatCompletionResult.Error("Empty response from API")
                    }

                    return parseResponse(responseBody)
                }

            } catch (e: SocketTimeoutException) {
                lastException = e
                delay(delayMs)
                delayMs = (delayMs * RetryConfig.BACKOFF_MULTIPLIER).toLong()
                    .coerceAtMost(RetryConfig.MAX_DELAY_MS)
                attempt++
            } catch (e: IOException) {
                if (isDnsResolutionFailure(e)) {
                    return ChatCompletionResult.Error(DNS_RESOLUTION_ERROR_MESSAGE)
                }
                lastException = e
                delay(delayMs)
                delayMs = (delayMs * RetryConfig.BACKOFF_MULTIPLIER).toLong()
                    .coerceAtMost(RetryConfig.MAX_DELAY_MS)
                attempt++
            } catch (e: Exception) {
                // Non-retryable exception
                return ChatCompletionResult.Error("Request failed: ${e.message}")
            }
        }

        return ChatCompletionResult.Error(
            "Request failed after ${RetryConfig.MAX_RETRIES} attempts: ${lastException?.message}"
        )
    }

    /**
     * Parse and validate the API response.
     */
    private fun parseResponse(responseBody: String): ChatCompletionResult {
        return try {
            val root = try {
                json.parseToJsonElement(responseBody).jsonObject
            } catch (_: Exception) {
                return ChatCompletionResult.Error("Invalid JSON in response")
            }

            // Check for API error envelope before parsing as a successful response.
            // Error responses look like: {"error": {"message": "...", "code": 400}}
            val errorObj = root["error"]?.jsonObject
            if (errorObj != null) {
                val errorMsg = errorObj["message"]?.jsonPrimitive?.contentOrNull ?: "Unknown API error"
                val errorCode = errorObj["code"]?.jsonPrimitive?.intOrNull
                Log.e(TAG, "AI API error (code=$errorCode): $errorMsg")
                return ChatCompletionResult.Error("API error${errorCode?.let { " $it" } ?: ""}: $errorMsg")
            }

            val apiResponse = json.decodeFromString<LlmResponse>(responseBody)

            // Warn on missing ID but don't reject — some providers omit it for
            // simple completions (e.g. vision-only calls).
            if (apiResponse.id.isBlank()) {
                Log.w(TAG, "Response missing ID (length=${responseBody.length})")
            }

            val choice = apiResponse.choices.firstOrNull()
            val message = choice?.message ?: choice?.delta
            val directContent = root["response"]?.jsonPrimitive?.contentOrNull
                ?: root["message"]?.jsonPrimitive?.contentOrNull
                ?: root["text"]?.jsonPrimitive?.contentOrNull

            if (choice == null && directContent.isNullOrBlank()) {
                return ChatCompletionResult.Error("No choices in response")
            }

            // Extract content — LlmResponseMessage.textContent handles
            // both plain string and array-of-parts formats transparently.
            val content = message?.textContent ?: choice?.text ?: directContent ?: ""

            // Validate tool calls if present
            val rawToolCalls = message?.toolCalls
            val toolCalls = rawToolCalls?.mapNotNull { tc ->
                // Validate tool call structure — reject blanks but log them
                if (tc.id.isBlank() || tc.function.name.isBlank()) {
                    Log.w(TAG, "Dropping malformed tool call: hasId=${tc.id.isNotBlank()} hasName=${tc.function.name.isNotBlank()} argsLen=${tc.function.arguments.length}")
                    null
                } else {
                    ToolCall(
                        id = tc.id,
                        name = tc.function.name,
                        arguments = tc.function.arguments
                    )
                }
            }?.take(MAX_TOOL_CALLS_PER_RESPONSE)

            // Warn if model sent tool calls but all were malformed
            if (!rawToolCalls.isNullOrEmpty() && toolCalls.isNullOrEmpty()) {
                Log.e(TAG, "Model sent ${rawToolCalls.size} tool call(s) but ALL were malformed and dropped. " +
                    "This likely means the response was not parsed correctly.")
            }

            ChatCompletionResult.Success(
                content = content,
                toolCalls = toolCalls?.takeIf { it.isNotEmpty() },
                model = apiResponse.model,
                tokensUsed = apiResponse.usage?.totalTokens,
                promptTokens = apiResponse.usage?.promptTokens,
                completionTokens = apiResponse.usage?.completionTokens,
                reasoningContent = message?.reasoningContent
            )
        } catch (e: Exception) {
            ChatCompletionResult.Error("Failed to parse response: ${e.message}")
        }
    }

    private fun sanitizeAndBuildRequestMessages(messages: List<ChatMessage>): List<LlmMessage> {
        val requestMessages = mutableListOf<LlmMessage>()
        val openToolCallIds = linkedSetOf<String>()
        val unresolvedAssistantToolCallIndexes = mutableListOf<Int>()

        fun dropUnresolvedToolCalls() {
            if (openToolCallIds.isEmpty()) return
            unresolvedAssistantToolCallIndexes
                .distinct()
                .sortedDescending()
                .forEach { index ->
                    if (index in requestMessages.indices) {
                        requestMessages.removeAt(index)
                    }
                }
            unresolvedAssistantToolCallIndexes.clear()
            openToolCallIds.clear()
        }

        messages.forEach { msg ->
            when (msg.role) {
                MessageRole.USER -> {
                    if (openToolCallIds.isNotEmpty()) {
                        // Provider APIs reject unresolved tool-call chains; drop stale assistant tool calls.
                        dropUnresolvedToolCalls()
                    }
                    if (!msg.imageAttachments.isNullOrEmpty()) {
                        val images = msg.imageAttachments.map { attachment ->
                            ImageContent(
                                base64Data = attachment.base64Data,
                                mimeType = attachment.mimeType
                            )
                        }
                        requestMessages.add(
                            LlmMessage.multimodal(
                                role = "user",
                                text = msg.content,
                                images = images
                            )
                        )
                    } else {
                        requestMessages.add(LlmMessage.text(role = "user", content = msg.content))
                    }
                }

                MessageRole.ASSISTANT -> {
                    val sanitizedToolCalls = msg.toolCalls
                        ?.filter { it.id.isNotBlank() && it.name.isNotBlank() }
                        ?.take(MAX_TOOL_CALLS_PER_RESPONSE)

                    if (!sanitizedToolCalls.isNullOrEmpty()) {
                        if (openToolCallIds.isNotEmpty()) {
                            dropUnresolvedToolCalls()
                        }
                        requestMessages.add(
                            LlmMessage(
                                role = "assistant",
                                content = if (msg.content.isEmpty()) null else JsonPrimitive(msg.content),
                                toolCalls = sanitizedToolCalls.map { tc ->
                                    LlmToolCall(
                                        id = tc.id,
                                        type = "function",
                                        function = LlmFunction(
                                            name = tc.name,
                                            arguments = tc.arguments
                                        )
                                    )
                                },
                                reasoningContent = msg.reasoningContent
                            )
                        )
                        unresolvedAssistantToolCallIndexes.add(requestMessages.lastIndex)
                        openToolCallIds.clear()
                        openToolCallIds.addAll(sanitizedToolCalls.map { it.id })
                    } else if (msg.content.isNotEmpty()) {
                        if (openToolCallIds.isNotEmpty()) {
                            dropUnresolvedToolCalls()
                        }
                        requestMessages.add(LlmMessage.text(role = "assistant", content = msg.content))
                    }
                }

                MessageRole.TOOL -> {
                    val validResults = msg.toolResults
                        .orEmpty()
                        .filter { it.toolCallId.isNotBlank() && openToolCallIds.contains(it.toolCallId) }
                        .take(MAX_TOOL_CALLS_PER_RESPONSE)

                    validResults.forEach { result ->
                        requestMessages.add(
                            LlmMessage(
                                role = "tool",
                                content = JsonPrimitive(result.content),
                                toolCallId = result.toolCallId
                            )
                        )
                        openToolCallIds.remove(result.toolCallId)
                    }
                    if (openToolCallIds.isEmpty()) {
                        unresolvedAssistantToolCallIndexes.clear()
                    }
                }

                MessageRole.SYSTEM -> Unit
            }
        }

        if (openToolCallIds.isNotEmpty()) {
            dropUnresolvedToolCalls()
        }

        return requestMessages
    }

    /**
     * Parse tool call arguments into ExecuteCommand
     */
    fun parseCommand(arguments: String): ExecuteCommand? {
        return parseCommandDetailed(arguments).command
    }

    data class ParsedCommand(
        val command: ExecuteCommand? = null,
        val error: String? = null
    )

    /**
     * Parse tool call arguments and include a diagnostic error on failure.
     */
    fun parseCommandDetailed(arguments: String): ParsedCommand {
        val trimmedArguments = arguments.trim()
        if (trimmedArguments.isEmpty()) {
            return ParsedCommand(
                error = "Tool arguments were empty. Expected format: $EXPECTED_TOOL_ARGUMENTS_FORMAT"
            )
        }

        // Fast-path: strict decoding when the model follows schema perfectly.
        runCatching {
            return ParsedCommand(command = json.decodeFromString<ExecuteCommand>(trimmedArguments))
        }

        // Attempt to repair common JSON malformations from LLMs before fallback parsing.
        val repairedArguments = repairMalformedJson(trimmedArguments)

        // Fallback: tolerate missing non-critical fields and args shape variations.
        return runCatching {
            val rawElement = json.parseToJsonElement(repairedArguments)

            // Unwrap single-element JSON arrays — some models wrap args in [{...}].
            val rootElement = when {
                rawElement is JsonArray && rawElement.size == 1 -> rawElement[0]
                else -> rawElement
            }

            val root = rootElement as? JsonObject ?: return ParsedCommand(
                error = "Tool arguments must be a JSON object, got ${describeJsonType(rootElement)}. " +
                        "Expected format: $EXPECTED_TOOL_ARGUMENTS_FORMAT"
            )
            val actionValue = root["action"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (actionValue.isEmpty()) {
                return ParsedCommand(
                    error = "Missing required field \"action\". " +
                            "Expected format: $EXPECTED_TOOL_ARGUMENTS_FORMAT"
                )
            }
            val action = parseCommandAction(actionValue) ?: return ParsedCommand(
                error = "Unsupported action \"$actionValue\". " +
                        "Supported actions: ${SUPPORTED_ACTIONS.joinToString(", ")}"
            )

            val argsElement = root["args"] ?: root["parameters"]
            val argsObject = when (argsElement) {
                null -> JsonObject(emptyMap())
                is JsonObject -> argsElement
                is JsonArray -> {
                    // Some models wrap args in a single-element array: "args": [{...}]
                    if (argsElement.size == 1 && argsElement[0] is JsonObject) {
                        argsElement[0] as JsonObject
                    } else if (argsElement.isEmpty()) {
                        JsonObject(emptyMap())
                    } else {
                        return ParsedCommand(
                            error = "Field \"args\" must be a JSON object, got array with ${argsElement.size} elements."
                        )
                    }
                }
                is JsonPrimitive -> {
                    val inner = argsElement.contentOrNull.orEmpty()
                    if (inner.isBlank()) {
                        JsonObject(emptyMap())
                    } else {
                        val nested = runCatching { json.parseToJsonElement(inner) }.getOrElse {
                            return ParsedCommand(
                                error = "Field \"args\" must be a JSON object. " +
                                        "Could not parse args string: ${sanitizeErrorMessage(it.message)}"
                            )
                        }
                        nested as? JsonObject ?: return ParsedCommand(
                            error = "Field \"args\" must be a JSON object, got ${describeJsonType(nested)}."
                        )
                    }
                }
            }

            fun stringArg(primary: String, vararg aliases: String): String? {
                val keys = listOf(primary) + aliases
                return keys.firstNotNullOfOrNull { key ->
                    (argsObject[key] as? JsonPrimitive)?.contentOrNull
                        ?: (root[key] as? JsonPrimitive)?.contentOrNull
                }
            }

            fun booleanArg(primary: String, vararg aliases: String): Boolean? {
                val keys = listOf(primary) + aliases
                return keys.firstNotNullOfOrNull { key ->
                    val value = (argsObject[key] as? JsonPrimitive)
                        ?: (root[key] as? JsonPrimitive)
                        ?: return@firstNotNullOfOrNull null
                    value.booleanOrNull ?: when (value.contentOrNull?.lowercase()) {
                        "true", "1", "yes" -> true
                        "false", "0", "no" -> false
                        else -> null
                    }
                }
            }

            fun intArg(primary: String, vararg aliases: String): Int? {
                val keys = listOf(primary) + aliases
                return keys.firstNotNullOfOrNull { key ->
                    ((argsObject[key] as? JsonPrimitive) ?: (root[key] as? JsonPrimitive))
                        ?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
                }
            }

            fun longArg(primary: String, vararg aliases: String): Long? {
                val keys = listOf(primary) + aliases
                return keys.firstNotNullOfOrNull { key ->
                    ((argsObject[key] as? JsonPrimitive) ?: (root[key] as? JsonPrimitive))
                        ?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }
                }
            }

            val args = CommandArgs(
                command = stringArg("command", "cmd", "query", "app_id", "appId", "app", "package", "name"),
                path = stringArg("path", "file_path", "filepath"),
                destinationPath = stringArg("destination_path", "destinationPath", "dest", "destination"),
                content = stringArg("content", "text", "data"),
                newName = stringArg("new_name", "newName"),
                recursive = booleanArg("recursive", "is_recursive") ?: false,
                artifactType = stringArg("artifact_type", "artifactType"),
                artifactData = stringArg("artifact_data", "artifactData", "data_base64"),
                prompt = stringArg("prompt", "description", "forge_prompt"),
                resourceType = stringArg("resource_type", "resourceType", "type"),
                runbookId = stringArg("runbook_id", "runbookId", "runbook"),
                payloadType = stringArg("payload_type", "payloadType"),
                filter = stringArg("filter", "vault_filter"),
                // Hardware control fields
                appName = stringArg("app_name", "appName", "app_name_launch"),
                appArgs = stringArg("app_args", "appArgs", "app_arguments"),
                frequency = longArg("frequency", "freq"),
                protocol = stringArg("protocol"),
                address = stringArg("address"),
                signalName = stringArg("signal_name", "signalName", "signal"),
                enabled = booleanArg("enabled", "on"),
                red = intArg("red", "r"),
                green = intArg("green", "g"),
                blue = intArg("blue", "b"),
                ledIndex = intArg("led_index", "ledIndex", "index"),
                ssid = stringArg("ssid"),
                bssid = stringArg("bssid", "mac"),
                channel = intArg("channel", "ch"),
                // Repo browsing / download / GitHub search fields
                repoId = stringArg("repo_id", "repoId", "repo"),
                subPath = stringArg("sub_path", "subPath"),
                downloadUrl = stringArg("download_url", "downloadUrl", "url"),
                searchScope = stringArg("search_scope", "searchScope", "scope"),
                photoPrompt = stringArg("photo_prompt", "photoPrompt")
            )

            val missingArgs = missingRequiredArgs(action, args)
            if (missingArgs.isNotEmpty()) {
                return ParsedCommand(
                    error = "Action \"${action.name.lowercase()}\" is missing required argument(s): " +
                            "${missingArgs.joinToString(", ")}. Example: ${requiredArgsExample(action)}"
                )
            }

            ParsedCommand(
                command = ExecuteCommand(
                    action = action,
                    args = args,
                    justification = root["justification"]?.jsonPrimitive?.contentOrNull
                        ?: "Tool call requested by AI",
                    expectedEffect = root["expected_effect"]?.jsonPrimitive?.contentOrNull
                        ?: "Execute requested operation safely."
                )
            )
        }.getOrElse {
            ParsedCommand(
                error = "Could not parse tool arguments JSON: ${sanitizeErrorMessage(it.message)}. " +
                        "Expected format: $EXPECTED_TOOL_ARGUMENTS_FORMAT"
            )
        }
    }

    private fun parseCommandAction(value: String): CommandAction? {
        val normalized = value
            .trim()
            // Convert camelCase to snake_case before lowercasing:
            // "forgePayload" → "forge_Payload" → "forge_payload"
            .replace(Regex("([a-z])([A-Z])"), "$1_$2")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')

        return when (normalized) {
            "list_directory" -> CommandAction.LIST_DIRECTORY
            "read_file" -> CommandAction.READ_FILE
            "write_file" -> CommandAction.WRITE_FILE
            "create_directory" -> CommandAction.CREATE_DIRECTORY
            "delete" -> CommandAction.DELETE
            "move" -> CommandAction.MOVE
            "rename" -> CommandAction.RENAME
            "copy" -> CommandAction.COPY
            "get_device_info" -> CommandAction.GET_DEVICE_INFO
            "get_storage_info" -> CommandAction.GET_STORAGE_INFO
            "search_faphub", "faphub_search", "find_faphub" -> CommandAction.SEARCH_FAPHUB
            "install_faphub_app", "install_faphub", "faphub_install" -> CommandAction.INSTALL_FAPHUB_APP
            "push_artifact" -> CommandAction.PUSH_ARTIFACT
            "execute_cli", "execute_command", "run_command", "cli_command", "command", "send_command" ->
                CommandAction.EXECUTE_CLI
            "forge_payload", "forge", "craft_payload", "create_payload" -> CommandAction.FORGE_PAYLOAD
            "search_resources", "browse_resources", "find_resources" -> CommandAction.SEARCH_RESOURCES
            "browse_repo", "browse_repository", "list_repo", "repo_browse", "repo_contents" -> CommandAction.BROWSE_REPO
            "download_resource", "download_file", "fetch_resource", "get_resource" -> CommandAction.DOWNLOAD_RESOURCE
            "github_search", "search_github", "gh_search", "find_on_github" -> CommandAction.GITHUB_SEARCH
            "list_vault", "vault", "scan_vault", "inventory" -> CommandAction.LIST_VAULT
            "run_runbook", "runbook", "diagnostic" -> CommandAction.RUN_RUNBOOK
            "launch_app", "open_app", "start_app", "loader_open" -> CommandAction.LAUNCH_APP
            "subghz_transmit", "subghz_tx", "sub_ghz_transmit", "transmit_subghz" -> CommandAction.SUBGHZ_TRANSMIT
            "ir_transmit", "infrared_transmit", "transmit_ir" -> CommandAction.IR_TRANSMIT
            "nfc_emulate", "emulate_nfc" -> CommandAction.NFC_EMULATE
            "rfid_emulate", "emulate_rfid", "lfrfid_emulate" -> CommandAction.RFID_EMULATE
            "ibutton_emulate", "emulate_ibutton" -> CommandAction.IBUTTON_EMULATE
            "badusb_execute", "run_badusb", "execute_badusb", "badusb_run" -> CommandAction.BADUSB_EXECUTE
            "ble_spam", "blespam", "ble_advertisement_spam" -> CommandAction.BLE_SPAM
            "led_control", "set_led", "led" -> CommandAction.LED_CONTROL
            "vibro_control", "vibro", "vibration" -> CommandAction.VIBRO_CONTROL
            "request_photo", "take_photo", "capture_photo", "photo", "snap_photo" -> CommandAction.REQUEST_PHOTO
            "wifi_scan", "scan_wifi", "scanap" -> CommandAction.WIFI_SCAN
            "ble_scan", "scan_ble", "blescan" -> CommandAction.BLE_SCAN
            "subghz_scan", "scan_subghz", "subghz_rx", "freq_analyzer" -> CommandAction.SUBGHZ_SCAN
            "nrf24_scan", "scan_nrf24", "nrf24_spectrum" -> CommandAction.NRF24_SCAN
            "nfc_scan", "scan_nfc", "nfc_read" -> CommandAction.NFC_SCAN
            "rfid_scan", "scan_rfid", "rfid_read", "lfrfid_read" -> CommandAction.RFID_SCAN
            "ir_scan", "scan_ir", "ir_rx", "infrared_rx" -> CommandAction.IR_SCAN
            "wifi_deauth", "deauth_wifi", "deauth" -> CommandAction.WIFI_DEAUTH
            "wifi_beacon", "beacon_spam", "wifi_beacon_spam" -> CommandAction.WIFI_BEACON
            "wifi_portal", "evil_portal", "start_portal", "stop_portal" -> CommandAction.WIFI_PORTAL
            "nrf24_sniff", "sniff_nrf24" -> CommandAction.NRF24_SNIFF
            "nrf24_mousejack", "nrf24_attack", "mousejack" -> CommandAction.NRF24_MOUSEJACK
            "subghz_bruteforce", "subghz_brute", "debruijn_tx", "subghz_debruijn" -> CommandAction.SUBGHZ_BRUTEFORCE
            else -> null
        }
    }

    private fun describeJsonType(element: JsonElement): String {
        return when {
            element is JsonObject -> "object"
            element is JsonArray -> "array"
            element == JsonNull -> "null"
            element is JsonPrimitive && element.isString -> "string"
            element is JsonPrimitive -> "primitive"
            else -> "unknown"
        }
    }

    /**
     * Attempt to repair common JSON malformations produced by LLMs.
     * Handles: trailing commas, unclosed strings/braces/brackets, and
     * markdown code fences wrapping JSON.
     *
     * All transformations are string-context-aware to avoid corrupting
     * values inside JSON strings (e.g. a path containing ",}").
     */
    private fun repairMalformedJson(input: String): String {
        // Guard against excessively large inputs
        if (input.length > MAX_REPAIRABLE_JSON_LENGTH) return input

        var s = input.trim()

        // Strip markdown code fences: ```json ... ``` or ``` ... ```
        if (s.startsWith("```")) {
            val firstNewline = s.indexOf('\n')
            s = if (firstNewline > 0) s.substring(firstNewline + 1) else s.removePrefix("```")
            if (s.endsWith("```")) {
                s = s.dropLast(3).trimEnd()
            }
        }

        // Single-pass walk: track string context, trailing commas, and bracket depth.
        var inString = false
        var escaped = false
        val stack = mutableListOf<Char>()
        val sb = StringBuilder(s.length + 16)
        // Buffer to hold a comma + optional whitespace so we can drop it
        // if the next non-whitespace char is } or ].
        var pendingComma: StringBuilder? = null

        for (ch in s) {
            if (inString) {
                pendingComma?.let { sb.append(it); pendingComma = null }
                sb.append(ch)
                if (escaped) {
                    escaped = false
                } else when (ch) {
                    '\\' -> escaped = true
                    '"' -> inString = false
                }
            } else {
                when (ch) {
                    ',' -> {
                        // Buffer the comma — flush it only if not followed by } or ]
                        if (pendingComma == null) pendingComma = StringBuilder()
                        pendingComma!!.append(ch)
                    }
                    '}', ']' -> {
                        // Drop any buffered trailing comma before a closer
                        pendingComma = null
                        sb.append(ch)
                        if (ch == '}' && stack.lastOrNull() == '{') stack.removeAt(stack.lastIndex)
                        else if (ch == ']' && stack.lastOrNull() == '[') stack.removeAt(stack.lastIndex)
                    }
                    else -> {
                        if (ch.isWhitespace() && pendingComma != null) {
                            // Accumulate whitespace into the pending comma buffer
                            // so ",  }" correctly drops the comma + whitespace.
                            pendingComma!!.append(ch)
                        } else {
                            // Non-whitespace after comma — flush buffer, it's not trailing
                            pendingComma?.let { sb.append(it); pendingComma = null }
                            sb.append(ch)
                            when (ch) {
                                '"' -> inString = true
                                '{' -> stack.add('{')
                                '[' -> stack.add('[')
                            }
                        }
                    }
                }
            }
        }

        // Flush any trailing buffered comma (will be stripped if we close brackets)
        pendingComma?.let { sb.append(it) }

        // If JSON already parses cleanly after comma repair, return early.
        val commaRepaired = sb.toString()
        runCatching { json.parseToJsonElement(commaRepaired) }.onSuccess { return commaRepaired }

        // Close an unterminated string
        if (inString) sb.append('"')

        // Remove a dangling comma/whitespace at the end before closing brackets
        while (sb.isNotEmpty() && (sb.last() == ',' || sb.last().isWhitespace())) {
            sb.deleteCharAt(sb.length - 1)
        }

        // Close unclosed braces/brackets in reverse order.
        // Limit to a reasonable depth to avoid synthesizing deeply nested structures
        // from adversarial input.
        val unclosedCount = stack.size.coerceAtMost(MAX_REPAIR_BRACKET_DEPTH)
        for (i in (stack.size - unclosedCount) until stack.size) {
            val idx = stack.size - 1 - (i - (stack.size - unclosedCount))
            when (stack[idx]) {
                '{' -> sb.append('}')
                '[' -> sb.append(']')
            }
        }

        return sb.toString()
    }

    private fun sanitizeErrorMessage(message: String?): String {
        return message
            ?.replace('\n', ' ')
            ?.replace('\r', ' ')
            ?.trim()
            ?.take(180)
            ?.takeIf { it.isNotEmpty() }
            ?: "invalid format"
    }

    private fun missingRequiredArgs(action: CommandAction, args: CommandArgs): List<String> {
        return when (action) {
            CommandAction.LIST_DIRECTORY -> emptyList()
            CommandAction.READ_FILE -> listOfNotNull(if (args.path.isNullOrBlank()) "path" else null)
            CommandAction.WRITE_FILE -> listOfNotNull(
                if (args.path.isNullOrBlank()) "path" else null,
                if (args.content.isNullOrBlank()) "content" else null
            )
            CommandAction.CREATE_DIRECTORY -> listOfNotNull(if (args.path.isNullOrBlank()) "path" else null)
            CommandAction.DELETE -> listOfNotNull(if (args.path.isNullOrBlank()) "path" else null)
            CommandAction.MOVE -> listOfNotNull(
                if (args.path.isNullOrBlank()) "path" else null,
                if (args.destinationPath.isNullOrBlank()) "destination_path" else null
            )
            CommandAction.RENAME -> listOfNotNull(
                if (args.path.isNullOrBlank()) "path" else null,
                if (args.newName.isNullOrBlank()) "new_name" else null
            )
            CommandAction.COPY -> listOfNotNull(
                if (args.path.isNullOrBlank()) "path" else null,
                if (args.destinationPath.isNullOrBlank()) "destination_path" else null
            )
            CommandAction.GET_DEVICE_INFO -> emptyList()
            CommandAction.GET_STORAGE_INFO -> emptyList()
            CommandAction.SEARCH_FAPHUB -> listOfNotNull(if (args.command.isNullOrBlank()) "query" else null)
            CommandAction.INSTALL_FAPHUB_APP -> listOfNotNull(if (args.command.isNullOrBlank()) "app_id" else null)
            CommandAction.PUSH_ARTIFACT -> listOfNotNull(
                if (args.path.isNullOrBlank()) "path" else null,
                if (args.artifactData.isNullOrBlank()) "artifact_data" else null
            )
            CommandAction.EXECUTE_CLI -> {
                if (args.command.isNullOrBlank() && args.content.isNullOrBlank()) {
                    listOf("command")
                } else {
                    emptyList()
                }
            }
            CommandAction.FORGE_PAYLOAD -> {
                if (args.prompt.isNullOrBlank() && args.command.isNullOrBlank()) {
                    listOf("prompt")
                } else {
                    emptyList()
                }
            }
            CommandAction.SEARCH_RESOURCES -> emptyList()  // query and resource_type are optional
            CommandAction.BROWSE_REPO -> {
                if (args.repoId.isNullOrBlank() && args.command.isNullOrBlank()) {
                    listOf("repo_id")
                } else {
                    emptyList()
                }
            }
            CommandAction.DOWNLOAD_RESOURCE -> listOfNotNull(
                if (args.downloadUrl.isNullOrBlank()) "download_url" else null,
                if (args.path.isNullOrBlank()) "path" else null
            )
            CommandAction.GITHUB_SEARCH -> {
                if (args.command.isNullOrBlank()) {
                    listOf("command")
                } else {
                    emptyList()
                }
            }
            CommandAction.LIST_VAULT -> emptyList()  // filter is optional
            CommandAction.RUN_RUNBOOK -> {
                if (args.runbookId.isNullOrBlank() && args.command.isNullOrBlank()) {
                    listOf("runbook_id")
                } else {
                    emptyList()
                }
            }
            CommandAction.LAUNCH_APP -> {
                if (args.appName.isNullOrBlank() && args.command.isNullOrBlank()) {
                    listOf("app_name")
                } else {
                    emptyList()
                }
            }
            CommandAction.SUBGHZ_TRANSMIT -> listOfNotNull(if (args.path.isNullOrBlank()) "path" else null)
            CommandAction.IR_TRANSMIT -> listOfNotNull(if (args.path.isNullOrBlank()) "path" else null)
            CommandAction.NFC_EMULATE -> listOfNotNull(if (args.path.isNullOrBlank()) "path" else null)
            CommandAction.RFID_EMULATE -> listOfNotNull(if (args.path.isNullOrBlank()) "path" else null)
            CommandAction.IBUTTON_EMULATE -> listOfNotNull(if (args.path.isNullOrBlank()) "path" else null)
            CommandAction.BADUSB_EXECUTE -> listOfNotNull(if (args.path.isNullOrBlank()) "path" else null)
            CommandAction.BLE_SPAM -> emptyList()  // no required args
            CommandAction.LED_CONTROL -> emptyList()  // defaults to 0,0,0
            CommandAction.VIBRO_CONTROL -> emptyList()  // defaults to on
            CommandAction.REQUEST_PHOTO -> emptyList()  // prompt is optional (has default)
            CommandAction.WIFI_SCAN -> emptyList()
            CommandAction.WIFI_DEAUTH -> listOfNotNull(if (args.bssid.isNullOrBlank()) "bssid" else null)
            CommandAction.WIFI_BEACON -> emptyList()
            CommandAction.WIFI_PORTAL -> emptyList()
            CommandAction.NRF24_SNIFF -> emptyList()
            CommandAction.NRF24_MOUSEJACK -> listOfNotNull(if (args.address.isNullOrBlank()) "address" else null)
            CommandAction.SUBGHZ_BRUTEFORCE -> emptyList()
            CommandAction.BLE_SCAN,
            CommandAction.SUBGHZ_SCAN,
            CommandAction.NRF24_SCAN,
            CommandAction.NFC_SCAN,
            CommandAction.RFID_SCAN,
            CommandAction.IR_SCAN -> emptyList()
        }
    }

    private fun requiredArgsExample(action: CommandAction): String {
        return when (action) {
            CommandAction.LIST_DIRECTORY -> """{"action":"list_directory","args":{"path":"/sdcard"}}"""
            CommandAction.READ_FILE -> """{"action":"read_file","args":{"path":"/sdcard/file.txt"}}"""
            CommandAction.WRITE_FILE ->
                """{"action":"write_file","args":{"path":"/sdcard/file.txt","content":"..."}}"""
            CommandAction.CREATE_DIRECTORY ->
                """{"action":"create_directory","args":{"path":"/sdcard/new_dir"}}"""
            CommandAction.DELETE ->
                """{"action":"delete","args":{"path":"/sdcard/file.txt","recursive":false}}"""
            CommandAction.MOVE ->
                """{"action":"move","args":{"path":"/sdcard/src.txt","destination_path":"/sdcard/dst.txt"}}"""
            CommandAction.RENAME ->
                """{"action":"rename","args":{"path":"/sdcard/src.txt","new_name":"dst.txt"}}"""
            CommandAction.COPY ->
                """{"action":"copy","args":{"path":"/sdcard/src.txt","destination_path":"/sdcard/dst.txt"}}"""
            CommandAction.GET_DEVICE_INFO -> """{"action":"get_device_info","args":{}}"""
            CommandAction.GET_STORAGE_INFO -> """{"action":"get_storage_info","args":{}}"""
            CommandAction.SEARCH_FAPHUB ->
                """{"action":"search_faphub","args":{"query":"bruce wifi"}}"""
            CommandAction.INSTALL_FAPHUB_APP ->
                """{"action":"install_faphub_app","args":{"app_id":"bruce_script","download_url":"https://raw.githubusercontent.com/.../script.js"}}"""
            CommandAction.PUSH_ARTIFACT ->
                """{"action":"push_artifact","args":{"path":"/sdcard/file.bin","artifact_data":"<base64>"}}"""
            CommandAction.EXECUTE_CLI ->
                """{"action":"execute_cli","args":{"command":"storage list /sdcard"}}"""
            CommandAction.FORGE_PAYLOAD ->
                """{"action":"forge_payload","args":{"prompt":"Create a BadUSB script that opens notepad","payload_type":"BAD_USB"}}"""
            CommandAction.SEARCH_RESOURCES ->
                """{"action":"search_resources","args":{"command":"infrared remotes","resource_type":"IR_REMOTE"}}"""
            CommandAction.LIST_VAULT ->
                """{"action":"list_vault","args":{"filter":"SUB_GHZ"}}"""
            CommandAction.RUN_RUNBOOK ->
                """{"action":"run_runbook","args":{"runbook_id":"link_health"}}"""
            CommandAction.LAUNCH_APP ->
                """{"action":"launch_app","args":{"app_name":"Sub-GHz"}}"""
            CommandAction.SUBGHZ_TRANSMIT ->
                """{"action":"subghz_transmit","args":{"path":"/sdcard/subghz/signal.sub"}}"""
            CommandAction.IR_TRANSMIT ->
                """{"action":"ir_transmit","args":{"path":"/sdcard/ir/remote.ir","signal_name":"Power"}}"""
            CommandAction.NFC_EMULATE ->
                """{"action":"nfc_emulate","args":{"path":"/sdcard/nfc/card.nfc"}}"""
            CommandAction.RFID_EMULATE ->
                """{"action":"rfid_emulate","args":{"path":"/sdcard/rfid/tag.rfid"}}"""
            CommandAction.IBUTTON_EMULATE ->
                """{"action":"ibutton_emulate","args":{"path":"/sdcard/ibutton/key.ibtn"}}"""
            CommandAction.BADUSB_EXECUTE ->
                """{"action":"badusb_execute","args":{"path":"/sdcard/badusb/script.txt"}}"""
            CommandAction.BLE_SPAM ->
                """{"action":"ble_spam","args":{}}"""
            CommandAction.LED_CONTROL ->
                """{"action":"led_control","args":{"red":255,"green":0,"blue":0}}"""
            CommandAction.VIBRO_CONTROL ->
                """{"action":"vibro_control","args":{"enabled":true}}"""
            CommandAction.WIFI_SCAN ->
                """{"action":"wifi_scan","args":{}}"""
            CommandAction.BLE_SCAN ->
                """{"action":"ble_scan","args":{}}"""
            CommandAction.SUBGHZ_SCAN ->
                """{"action":"subghz_scan","args":{"frequency":433920000}}"""
            CommandAction.NRF24_SCAN ->
                """{"action":"nrf24_scan","args":{}}"""
            CommandAction.NFC_SCAN ->
                """{"action":"nfc_scan","args":{}}"""
            CommandAction.RFID_SCAN ->
                """{"action":"rfid_scan","args":{}}"""
            CommandAction.IR_SCAN ->
                """{"action":"ir_scan","args":{}}"""
            CommandAction.WIFI_DEAUTH ->
                """{"action":"wifi_deauth","args":{"bssid":"AA:BB:CC:DD:EE:FF","channel":6}}"""
            CommandAction.WIFI_BEACON ->
                """{"action":"wifi_beacon","args":{"ssid":"Free_WiFi"}}"""
            CommandAction.WIFI_PORTAL ->
                """{"action":"wifi_portal","args":{"command":"google_login"}}"""
            CommandAction.NRF24_SNIFF ->
                """{"action":"nrf24_sniff","args":{"channel":40}}"""
            CommandAction.NRF24_MOUSEJACK ->
                """{"action":"nrf24_mousejack","args":{"address":"12:34:56:78:90"}}"""
            CommandAction.SUBGHZ_BRUTEFORCE ->
                """{"action":"subghz_bruteforce","args":{"protocol":"CAME_12BIT","frequency":433920000}}"""
            CommandAction.BROWSE_REPO ->
                """{"action":"browse_repo","args":{"repo_id":"irdb","sub_path":"TVs/Samsung"}}"""
            CommandAction.DOWNLOAD_RESOURCE ->
                """{"action":"download_resource","args":{"download_url":"https://raw.githubusercontent.com/...","path":"/sdcard/ir/remote.ir"}}"""
            CommandAction.GITHUB_SEARCH ->
                """{"action":"github_search","args":{"command":"Samsung TV remote extension:ir","search_scope":"code"}}"""
            CommandAction.REQUEST_PHOTO ->
                """{"action":"request_photo","args":{"prompt":"Describe what you see"}}"""
        }
    }

    /**
     * Format command result for tool response
     */
    fun formatResult(result: CommandResult): String {
        return json.encodeToString(result)
    }

    /**
     * Simple message sending without tool calling.
     * Used for AI features like payload generation, analysis, etc.
     */
    suspend fun sendMessage(
        message: String,
        conversationHistory: List<ChatMessage> = emptyList(),
        customSystemPrompt: String? = null
    ): Result<String> {
        val messages = buildList {
            addAll(conversationHistory)
            add(
                ChatMessage(
                    role = MessageRole.USER,
                    content = message
                )
            )
        }
        return sendMessagesWithoutTools(messages, customSystemPrompt)
    }

    /**
     * Message sending without tools, keeping multimodal/user history support.
     */
    suspend fun sendMessagesWithoutTools(
        messages: List<ChatMessage>,
        customSystemPrompt: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        // Check rate limit
        if (!rateLimiter.tryAcquire()) {
            return@withContext Result.failure(Exception("Rate limit exceeded"))
        }

        val endpoint = resolveEndpoint()
        if (!endpoint.isLocal && endpoint.apiKey.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("API key is required for ${endpoint.providerName}. Configure it in Settings.")
            )
        }
        val (apiUrl, apiKey, model, providerName) = endpoint

        val compactMessages = trimConversationForRequest(messages)
        val requestMessages = buildList {
            add(LlmMessage.text(
                role = "system",
                content = customSystemPrompt ?: BaiPrompts.systemPrompt(settingsStore.externalNrf24Enabled.first())
            ))
            addAll(sanitizeAndBuildRequestMessages(compactMessages))
        }

        val request = LlmRequest(
            model = model,
            messages = requestMessages,
            tools = null,
            toolChoice = null,
            maxTokens = DEFAULT_RESPONSE_MAX_TOKENS
        )

        val httpRequest = buildHttpRequest(
            apiUrl = apiUrl,
            apiKey = apiKey,
            bodyJson = json.encodeToString(request),
            stream = false
        )

        when (val result = executeWithRetry(httpRequest)) {
            is ChatCompletionResult.Success -> {
                securePrefs.recordUsage(
                    provider = "$providerName ($model)",
                    promptTokens = result.promptTokens ?: 0,
                    completionTokens = result.completionTokens ?: 0
                )
                Result.success(result.content)
            }
            is ChatCompletionResult.Error -> Result.failure(Exception(result.message))
        }
    }

    private fun isDnsResolutionFailure(error: Throwable): Boolean {
        if (error is UnknownHostException) return true
        val message = error.message.orEmpty()
        return message.contains("Unable to resolve host", ignoreCase = true) ||
                message.contains("No address associated with hostname", ignoreCase = true)
    }

    data class EndpointConfig(
        val apiUrl: String,
        val apiKey: String,
        val model: String,
        val providerName: String,
        val isLocal: Boolean
    )

    internal suspend fun resolveEndpoint(customModel: String? = null): EndpointConfig {
        val provider = securePrefs.getAiProvider()
        return when (provider) {
            AIProviderType.LOCAL -> {
                val baseUrl = securePrefs.getLocalEndpoint()
                val chatUrl = "$baseUrl/chat/completions"
                val explicitModel = customModel?.takeIf { it.isNotBlank() }
                    ?: securePrefs.getLocalModel().takeIf { it.isNotBlank() }
                val resolvedModel = explicitModel ?: discoverModels(baseUrlOverride = baseUrl, apiKeyOverride = "")
                    .getOrNull()?.firstOrNull()?.id
                    ?: "local-model"
                EndpointConfig(
                    apiUrl = chatUrl,
                    apiKey = "",
                    model = resolvedModel,
                    providerName = provider.displayName,
                    isLocal = true
                )
            }
            AIProviderType.OPENAI_COMPATIBLE -> {
                val baseUrl = securePrefs.getOpenAiBaseUrl()
                val chatUrl = "$baseUrl/chat/completions"
                val key = securePrefs.getOpenAiApiKey().trim()
                val model = customModel?.takeIf { it.isNotBlank() } ?: securePrefs.getOpenAiModel()
                EndpointConfig(
                    apiUrl = chatUrl,
                    apiKey = key,
                    model = model,
                    providerName = provider.displayName,
                    isLocal = false
                )
            }
        }
    }

    private fun isToolUseUnsupportedError(message: String): Boolean {
        val normalized = message.lowercase()
        return normalized.contains("no endpoints found that support tool use") ||
                normalized.contains("tool use is not supported") ||
                normalized.contains("does not support tool use") ||
                normalized.contains("function calling is not supported") ||
                normalized.contains("tool calling is not supported") ||
                normalized.contains("endpoint does not support tools")
    }

    private fun isToolResultPairingError(message: String): Boolean {
        val normalized = message.lowercase()
        return normalized.contains("tool use block must have a corresponding tool use block in previous message") ||
                normalized.contains("tool_result blocks") ||
                normalized.contains("tool_use blocks") ||
                normalized.contains("tool use ids were found without tool_result blocks")
    }

    private fun isModelAvailabilityError(message: String): Boolean {
        val normalized = message.lowercase()
        return normalized.contains("model not found") ||
                normalized.contains("provider not found") ||
                normalized.contains("not available for your account") ||
                normalized.contains("you are not allowed to use this model") ||
                normalized.contains("access denied")
    }

    private fun markToolModelUnsupported(model: String) {
        toolUnsupportedModels[model] = System.currentTimeMillis()
    }

    private fun trimConversationForRequest(messages: List<ChatMessage>): List<ChatMessage> {
        if (messages.size <= MAX_CONTEXT_MESSAGES) return messages
        return messages.takeLast(MAX_CONTEXT_MESSAGES)
    }

    companion object {
        private const val TAG = "AiClient"
        private const val DNS_RESOLUTION_ERROR_MESSAGE =
            "Cannot resolve AI endpoint (DNS/network issue). Verify your connection or local model server, then retry."
        private const val EXPECTED_TOOL_ARGUMENTS_FORMAT =
            """{"action":"<action>","args":{...},"justification":"...","expected_effect":"..."}"""
        private const val MAX_TOOL_MODEL_CANDIDATES = 10
        private const val MAX_ERROR_MODEL_LIST = 6
        private const val MAX_TOOL_CALLS_PER_RESPONSE = 1
        private const val TOOL_UNSUPPORTED_CACHE_MS = 5 * 60 * 1000L
        private const val MAX_CONTEXT_MESSAGES = 24
        private const val TOOL_CALL_RESPONSE_MAX_TOKENS = 1024
        private const val FORGE_RESPONSE_MAX_TOKENS = 6144
        private const val DEFAULT_RESPONSE_MAX_TOKENS = 720
        /** Max input size for JSON repair to prevent resource exhaustion. */
        private const val MAX_REPAIRABLE_JSON_LENGTH = 100_000
        /** Max unclosed brackets the repair function will close. */
        private const val MAX_REPAIR_BRACKET_DEPTH = 10

        private val SUPPORTED_ACTIONS = listOf(
            "list_directory",
            "read_file",
            "write_file",
            "create_directory",
            "delete",
            "move",
            "rename",
            "copy",
            "get_device_info",
            "get_storage_info",
            "search_faphub",
            "install_faphub_app",
            "push_artifact",
            "execute_cli",
            "forge_payload",
            "search_resources",
            "browse_repo",
            "download_resource",
            "github_search",
            "list_vault",
            "run_runbook",
            "launch_app",
            "subghz_transmit",
            "ir_transmit",
            "nfc_emulate",
            "rfid_emulate",
            "ibutton_emulate",
            "badusb_execute",
            "ble_spam",
            "led_control",
            "vibro_control"
        )

        // Shared vision system prompt used by both image preprocessing and agent-initiated photo capture.
        private const val VISION_SYSTEM_PROMPT =
            "You are a visual analysis assistant for a CC1101 companion app. " +
            "Describe what you see in the image in detail. Focus on: brand names, model numbers, " +
            "device types (TV, AC, car, remote control, gate, etc.), any visible text or labels, " +
            "and any details that would help identify the correct IR/RF/NFC protocol or signal. " +
            "Be specific and concise."

        private val EXECUTE_COMMAND_TOOL = LlmTool(
            type = "function",
            function = LlmToolFunction(
                name = "execute_command",
                description = "Execute a CC1101 action. The 'action' enum lists all supported operations. Use 'args' for action-specific parameters.",
                parameters = JsonObject(mapOf(
                    "type" to JsonPrimitive("object"),
                    "properties" to JsonObject(mapOf(
                        "action" to JsonObject(mapOf(
                            "type" to JsonPrimitive("string"),
                            "enum" to JsonArray(listOf(
                                JsonPrimitive("list_directory"),
                                JsonPrimitive("read_file"),
                                JsonPrimitive("write_file"),
                                JsonPrimitive("create_directory"),
                                JsonPrimitive("delete"),
                                JsonPrimitive("move"),
                                JsonPrimitive("rename"),
                                JsonPrimitive("copy"),
                                JsonPrimitive("get_device_info"),
                                JsonPrimitive("get_storage_info"),
                                JsonPrimitive("search_faphub"),
                                JsonPrimitive("install_faphub_app"),
                                JsonPrimitive("push_artifact"),
                                JsonPrimitive("execute_cli"),
                                JsonPrimitive("forge_payload"),
                                JsonPrimitive("search_resources"),
                                JsonPrimitive("list_vault"),
                                JsonPrimitive("run_runbook"),
                                JsonPrimitive("launch_app"),
                                JsonPrimitive("subghz_transmit"),
                                JsonPrimitive("ir_transmit"),
                                JsonPrimitive("nfc_emulate"),
                                JsonPrimitive("rfid_emulate"),
                                JsonPrimitive("ibutton_emulate"),
                                JsonPrimitive("badusb_execute"),
                                JsonPrimitive("ble_spam"),
                                JsonPrimitive("led_control"),
                                JsonPrimitive("vibro_control"),
                                JsonPrimitive("browse_repo"),
                                JsonPrimitive("download_resource"),
                                JsonPrimitive("github_search"),
                                JsonPrimitive("wifi_scan"),
                                JsonPrimitive("ble_scan"),
                                JsonPrimitive("subghz_scan"),
                                JsonPrimitive("nrf24_scan"),
                                JsonPrimitive("nfc_scan"),
                                JsonPrimitive("rfid_scan"),
                                JsonPrimitive("ir_scan"),
                                JsonPrimitive("wifi_deauth"),
                                JsonPrimitive("wifi_beacon"),
                                JsonPrimitive("wifi_portal"),
                                JsonPrimitive("nrf24_sniff"),
                                JsonPrimitive("nrf24_mousejack"),
                                JsonPrimitive("subghz_bruteforce")
                            )),
                            "description" to JsonPrimitive("The action to perform on the CC1101")
                        )),
                        "args" to JsonObject(mapOf(
                            "type" to JsonPrimitive("object"),
                            "properties" to JsonObject(mapOf(
                                "command" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive(
                                        "Primary text argument. For execute_cli: raw CLI command; for search_faphub/search_resources: query; for install_faphub_app: app id; for run_runbook: runbook id; for browse_repo: repo id (if repo_id not set)."
                                    )
                                )),
                                "query" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Alias for search query")
                                )),
                                "app_id" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Alias for install_faphub_app app id/name")
                                )),
                                "path" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("File or directory path on CC1101")
                                )),
                                "destination_path" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Destination path for move/copy")
                                )),
                                "ssid" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Wi-Fi SSID for wifi_beacon")
                                )),
                                "bssid" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Target AP BSSID MAC (AA:BB:CC:DD:EE:FF) for wifi_deauth")
                                )),
                                "channel" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("integer"),
                                    "description" to JsonPrimitive("Radio channel for wifi_deauth (1-196) or nrf24_sniff (0-125)")
                                )),
                                "led_index" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("integer"),
                                    "description" to JsonPrimitive("Optional WS2812 LED pixel index (0-7) for led_control")
                                )),
                                "content" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Content to write to file. For install_faphub_app this may be a direct raw .js/.json/.fap download URL.")
                                )),
                                "download_url" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Direct download URL. For install_faphub_app: optional .js/.json/.fap URL override. For download_resource: required source URL (from browse_repo results).")
                                )),
                                "new_name" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("New name for rename operation")
                                )),
                                "recursive" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("boolean"),
                                    "description" to JsonPrimitive("Whether to delete recursively")
                                )),
                                "artifact_type" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Type of artifact: fap, config, data")
                                )),
                                "artifact_data" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Base64-encoded artifact data")
                                )),
                                "prompt" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Natural language prompt for forge_payload. Describe what you want to create.")
                                )),
                                "payload_type" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Payload type for forge_payload: SUB_GHZ, INFRARED, NFC, RFID, BAD_USB, IBUTTON")
                                )),
                                "resource_type" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Resource type filter for search_resources: IR_REMOTE, SUB_GHZ, BAD_USB, NFC_FILES, EVIL_PORTAL, MUSIC, ANIMATIONS, GPIO_TOOLS")
                                )),
                                "runbook_id" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Runbook identifier for run_runbook: link_health, input_smoke_test, recover_scan")
                                )),
                                "filter" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Type filter for list_vault: SUB_GHZ, INFRARED, NFC, RFID, BAD_USB, IBUTTON")
                                )),
                                "app_name" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("App name for launch_app (e.g. 'Sub-GHz', 'Infrared', 'NFC', 'Snake')")
                                )),
                                "app_args" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Arguments for launch_app or ble_spam (e.g. 'stop')")
                                )),
                                "frequency" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("integer"),
                                    "description" to JsonPrimitive("Frequency in Hz for subghz_transmit (e.g. 433920000)")
                                )),
                                "protocol" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Protocol name for subghz_transmit or rfid_emulate (e.g. 'RAW', 'Princeton', 'EM4100')")
                                )),
                                "address" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Address/UID for NFC/RFID emulation")
                                )),
                                "signal_name" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Signal name within an IR file for ir_transmit (e.g. 'Power', 'Vol_up')")
                                )),
                                "enabled" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("boolean"),
                                    "description" to JsonPrimitive("Enable/disable for vibro_control")
                                )),
                                "red" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("integer"),
                                    "description" to JsonPrimitive("Red LED value 0-255 for led_control")
                                )),
                                "green" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("integer"),
                                    "description" to JsonPrimitive("Green LED value 0-255 for led_control")
                                )),
                                "blue" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("integer"),
                                    "description" to JsonPrimitive("Blue LED value 0-255 for led_control")
                                )),
                                "repo_id" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Repository ID for browse_repo (e.g. 'irdb', 'subghz_bruteforce'). Use search_resources first to find IDs.")
                                )),
                                "sub_path" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Sub-path within repo for browse_repo (e.g. 'TVs/Samsung', 'ACs/LG')")
                                )),
                                "search_scope" to JsonObject(mapOf(
                                    "type" to JsonPrimitive("string"),
                                    "description" to JsonPrimitive("Scope for github_search: 'repositories' (find repos) or 'code' (find files). Default: 'code'. Use 'code' with file extensions like 'extension:ir' or 'extension:sub'.")
                                ))
                            ))
                        )),
                        "justification" to JsonObject(mapOf(
                            "type" to JsonPrimitive("string"),
                            "description" to JsonPrimitive("Optional. Only include for MEDIUM/HIGH risk actions.")
                        )),
                        "expected_effect" to JsonObject(mapOf(
                            "type" to JsonPrimitive("string"),
                            "description" to JsonPrimitive("Optional. Only include for MEDIUM/HIGH risk actions.")
                        ))
                    )),
                    "required" to JsonArray(listOf(
                        JsonPrimitive("action"),
                        JsonPrimitive("args")
                    ))
                ))
            )
        )

        private val UNKNOWN_PARAM_REGEX = Regex(
            """(?:unknown|unrecognized|unsupported|unexpected|extra)\s+(?:parameter|argument|field|key|inputs?)[:\s]+['"`]?([a-zA-Z0-9_]+)['"`]?""",
            RegexOption.IGNORE_CASE
        )

        /**
         * Inspects an HTTP 400/422 API error response and patches the outgoing OpenAI-compatible
         * JSON payload so the request satisfies what the model/provider reports it needs without
         * requiring an app update. Returns null if no safe automatic fix applies.
         */
        internal fun healRequestJsonForApiError(
            bodyJson: String,
            statusCode: Int,
            errorBody: String
        ): String? {
            if (statusCode != 400 && statusCode != 422) return null
            if (errorBody.isBlank()) return null

            val rootObj = runCatching { Json.parseToJsonElement(bodyJson).jsonObject }.getOrNull()
                ?: return null
            val mutableRoot = rootObj.toMutableMap()
            val errLower = errorBody.lowercase()
            var changed = false

            // 1. DeepSeek / thinking-mode: `reasoning_content` must be passed back on assistant tool-call turns
            if (errLower.contains("reasoning_content")) {
                val msgs = mutableRoot["messages"] as? JsonArray
                if (msgs != null) {
                    val patchedMsgs = msgs.map { el ->
                        val obj = el as? JsonObject ?: return@map el
                        val role = obj["role"]?.jsonPrimitive?.contentOrNull
                        val hasReasoning = obj.containsKey("reasoning_content") && obj["reasoning_content"] !is JsonNull
                        if (role == "assistant" && !hasReasoning) {
                            changed = true
                            JsonObject(obj.toMutableMap().apply {
                                put("reasoning_content", JsonPrimitive(""))
                            })
                        } else {
                            el
                        }
                    }
                    if (changed) {
                        mutableRoot["messages"] = JsonArray(patchedMsgs)
                    }
                }
            }

            // 2. Reasoning models (o1/o3/gpt-5) requiring `max_completion_tokens` instead of `max_tokens`
            if (errLower.contains("max_completion_tokens") && errLower.contains("max_tokens") && mutableRoot.containsKey("max_tokens")) {
                val maxTok = mutableRoot.remove("max_tokens")
                if (maxTok != null && !mutableRoot.containsKey("max_completion_tokens")) {
                    mutableRoot["max_completion_tokens"] = maxTok
                }
                changed = true
            }

            // 3. Models that reject `temperature` (only default supported)
            if (errLower.contains("temperature") &&
                (errLower.contains("unsupported") || errLower.contains("not supported") || errLower.contains("only the default")) &&
                mutableRoot.containsKey("temperature")
            ) {
                mutableRoot.remove("temperature")
                changed = true
            }

            // 4. Endpoints that reject `stream_options`
            if (errLower.contains("stream_options") && mutableRoot.containsKey("stream_options")) {
                mutableRoot.remove("stream_options")
                changed = true
            }

            // 5. Models that reject `tools` / `tool_choice`
            if ((errLower.contains("tools") || errLower.contains("tool_choice")) &&
                (errLower.contains("unsupported") || errLower.contains("not supported") || errLower.contains("does not support"))
            ) {
                if (mutableRoot.remove("tools") != null) changed = true
                if (mutableRoot.remove("tool_choice") != null) changed = true
            }

            // 6. Token limit exceeded: drop explicit `max_tokens` / `max_completion_tokens` so server uses safe limit
            if ((errLower.contains("max_tokens") || errLower.contains("max_completion_tokens")) &&
                (errLower.contains("must be <=") || errLower.contains("too large") || errLower.contains("maximum context length") || errLower.contains("exceeds"))
            ) {
                if (mutableRoot.remove("max_tokens") != null) changed = true
                if (mutableRoot.remove("max_completion_tokens") != null) changed = true
            }

            // 7. Generic unknown/extra parameter reported by provider
            if (!changed) {
                val match = UNKNOWN_PARAM_REGEX.find(errorBody)
                val param = match?.groupValues?.getOrNull(1)
                if (!param.isNullOrBlank() && param != "model" && param != "messages" && mutableRoot.containsKey(param)) {
                    mutableRoot.remove(param)
                    changed = true
                }
            }

            if (!changed) return null
            val encoded = JsonObject(mutableRoot).toString()
            return encoded.takeIf { it != bodyJson }
        }

    }
}

sealed class ChatCompletionResult {
    data class Success(
        val content: String,
        val toolCalls: List<ToolCall>?,
        val model: String,
        val tokensUsed: Int?,
        val promptTokens: Int? = null,
        val completionTokens: Int? = null,
        val reasoningContent: String? = null
    ) : ChatCompletionResult()

    data class Error(val message: String) : ChatCompletionResult()
}

// Chat Completion API models

@Serializable
data class LlmStreamOptions(
    @SerialName("include_usage")
    val includeUsage: Boolean = true
)

@Serializable
data class LlmRequest(
    val model: String,
    val messages: List<LlmMessage>,
    val tools: List<LlmTool>? = null,
    @SerialName("tool_choice")
    val toolChoice: String? = null,
    @SerialName("max_tokens")
    val maxTokens: Int? = null,
    val temperature: Double? = null,
    val stream: Boolean? = null,
    @SerialName("stream_options")
    val streamOptions: LlmStreamOptions? = null
)

@Serializable
data class LlmMessage(
    val role: String,
    val content: JsonElement? = null,
    @SerialName("tool_calls")
    val toolCalls: List<LlmToolCall>? = null,
    @SerialName("tool_call_id")
    val toolCallId: String? = null,
    @SerialName("reasoning_content")
    val reasoningContent: String? = null
) {
    companion object {
        /**
         * Create a message with simple text content
         */
        fun text(role: String, content: String): LlmMessage {
            return LlmMessage(role = role, content = JsonPrimitive(content))
        }

        /**
         * Create a multimodal message with text and images
         */
        fun multimodal(
            role: String,
            text: String,
            images: List<ImageContent>
        ): LlmMessage {
            val contentParts = buildList {
                // Add text part first
                if (text.isNotEmpty()) {
                    add(JsonObject(mapOf(
                        "type" to JsonPrimitive("text"),
                        "text" to JsonPrimitive(text)
                    )))
                }
                // Add image parts
                images.forEach { image ->
                    add(JsonObject(mapOf(
                        "type" to JsonPrimitive("image_url"),
                        "image_url" to JsonObject(mapOf(
                            "url" to JsonPrimitive("data:${image.mimeType};base64,${image.base64Data}"),
                            "detail" to JsonPrimitive(image.detail)
                        ))
                    )))
                }
            }
            return LlmMessage(role = role, content = JsonArray(contentParts))
        }
    }
}

/**
 * Image content for multimodal messages
 */
data class ImageContent(
    val base64Data: String,
    val mimeType: String = "image/jpeg",
    val detail: String = "auto" // "low", "high", or "auto"
)

@Serializable
data class LlmTool(
    val type: String,
    val function: LlmToolFunction
)

@Serializable
data class LlmToolFunction(
    val name: String,
    val description: String,
    val parameters: JsonObject
)

@Serializable
data class LlmToolCall(
    val id: String = "",
    val type: String = "function",
    val function: LlmFunction = LlmFunction()
)

/**
 * Custom serializer for [LlmFunction.arguments].
 * Some models return `arguments` as a JSON string (correct per OpenAI spec),
 * while others return it as a raw JSON object. This serializer accepts both
 * forms and always produces a String for downstream parsing.
 */
private object ArgumentsAsStringSerializer : kotlinx.serialization.KSerializer<String> {
    override val descriptor = kotlinx.serialization.descriptors.PrimitiveSerialDescriptor(
        "ArgumentsAsString",
        kotlinx.serialization.descriptors.PrimitiveKind.STRING
    )

    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): String {
        val input = decoder as kotlinx.serialization.json.JsonDecoder
        val element = input.decodeJsonElement()
        return when (element) {
            is JsonPrimitive -> element.contentOrNull ?: ""
            else -> element.toString()
        }
    }

    override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: String) {
        encoder.encodeString(value)
    }
}

@Serializable
data class LlmFunction(
    val name: String = "",
    @Serializable(with = ArgumentsAsStringSerializer::class)
    val arguments: String = ""
)

@Serializable
data class LlmResponse(
    val id: String = "",
    val model: String = "",
    val choices: List<LlmChoice> = emptyList(),
    val usage: LlmUsage? = null
)

@Serializable
data class LlmChoice(
    val index: Int? = null,
    val message: LlmResponseMessage? = null,
    val delta: LlmResponseMessage? = null,
    val text: String? = null,
    @SerialName("finish_reason")
    val finishReason: String? = null
)

@Serializable
data class LlmResponseMessage(
    val role: String = "assistant",
    val content: JsonElement? = null,
    @SerialName("tool_calls")
    val toolCalls: List<LlmToolCall>? = null,
    @SerialName("reasoning_content")
    val reasoningContent: String? = null
) {
    /**
     * Extract the text content regardless of whether it arrived as a plain
     * string or as an array of content parts (e.g. Gemini OpenAI-compatible endpoint).
     */
    val textContent: String?
        get() = when {
            content == null -> null
            content is JsonPrimitive -> content.jsonPrimitive.contentOrNull
            content is JsonArray -> {
                content.jsonArray.mapNotNull { part ->
                    part.jsonObject.takeIf {
                        it["type"]?.jsonPrimitive?.contentOrNull == "text"
                    }?.get("text")?.jsonPrimitive?.contentOrNull
                }.joinToString("\n").ifBlank { null }
            }
            else -> null
        }
}

@Serializable
data class LlmUsage(
    @SerialName("prompt_tokens")
    val promptTokens: Int = 0,
    @SerialName("completion_tokens")
    val completionTokens: Int = 0,
    @SerialName("total_tokens")
    val totalTokens: Int = 0
)
