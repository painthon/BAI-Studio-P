package com.bai.studio.ai

import com.bai.studio.ble.BruceTransportMultiplexer
import com.bai.studio.ble.WifiConnectionState
import com.bai.studio.data.PromptGenerationConfig
import com.bai.studio.data.SettingsStore
import com.bai.studio.data.database.ChatDao
import com.bai.studio.data.database.ChatSessionSummary
import com.bai.studio.data.database.ChatMessageEntity
import com.bai.studio.domain.executor.CommandExecutor
import com.bai.studio.domain.model.*
import com.bai.studio.domain.model.ToolResult as ChatToolResult
import com.bai.studio.domain.service.AuditService
import com.bai.studio.security.SecurePreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Main AI agent orchestrator.
 * Manages conversation flow, tool execution, and state.
 */
@Singleton
class BaiAgent @Inject constructor(
    private val aiClient: AiClient,
    private val commandExecutor: CommandExecutor,
    private val auditService: AuditService,
    private val chatDao: ChatDao,
    private val settingsStore: SettingsStore,
    private val securePrefs: SecurePreferencesManager,
    private val transportMultiplexer: BruceTransportMultiplexer
) {

    private val _conversationState = MutableStateFlow(ConversationState())
    val conversationState: StateFlow<ConversationState> = _conversationState.asStateFlow()

    private val persistenceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val persistenceMutex = Mutex()
    private val agentMutex = Mutex()
    private val persistenceJson = BaiJson.default

    private var currentSessionId: String = UUID.randomUUID().toString()
    private val sessionModelOverrides = mutableMapOf<String, String>()
    private val _currentSessionModelOverride = MutableStateFlow<String?>(null)
    val currentSessionModelOverride: StateFlow<String?> = _currentSessionModelOverride.asStateFlow()

    private val sessionSystemPromptOverrides = mutableMapOf<String, String>()
    private val _currentSessionSystemPromptOverride = MutableStateFlow<String?>(null)
    val currentSessionSystemPromptOverride: StateFlow<String?> = _currentSessionSystemPromptOverride.asStateFlow()

    private val sessionGenerationConfigs = mutableMapOf<String, PromptGenerationConfig>()
    private val _currentSessionGenerationConfig = MutableStateFlow(PromptGenerationConfig())
    val currentSessionGenerationConfig: StateFlow<PromptGenerationConfig> = _currentSessionGenerationConfig.asStateFlow()

    fun setSessionModelOverride(modelId: String?) {
        val cleaned = modelId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleaned == null) {
            sessionModelOverrides.remove(currentSessionId)
        } else {
            sessionModelOverrides[currentSessionId] = cleaned
        }
        _currentSessionModelOverride.value = cleaned
    }

    fun setSessionSystemPromptOverride(prompt: String?) {
        val cleaned = prompt?.takeIf { it.isNotBlank() }
        if (cleaned == null) {
            sessionSystemPromptOverrides.remove(currentSessionId)
        } else {
            sessionSystemPromptOverrides[currentSessionId] = cleaned
        }
        _currentSessionSystemPromptOverride.value = cleaned
    }

    fun setSessionGenerationConfig(config: PromptGenerationConfig) {
        sessionGenerationConfigs[currentSessionId] = config
        _currentSessionGenerationConfig.value = config
    }

    private fun syncSessionOverridesForCurrentId() {
        _currentSessionModelOverride.value = sessionModelOverrides[currentSessionId]
        _currentSessionSystemPromptOverride.value = sessionSystemPromptOverrides[currentSessionId]
        _currentSessionGenerationConfig.value = sessionGenerationConfigs[currentSessionId] ?: PromptGenerationConfig()
    }

    init {
        persistenceScope.launch {
            restorePersistedConversation()
            observeConversationPersistence()
        }
    }

    /**
     * Start a new conversation session
     */
    fun startNewSession(deviceName: String? = null) {
        currentSessionId = UUID.randomUUID().toString()
        syncSessionOverridesForCurrentId()
        _conversationState.value = ConversationState(sessionId = currentSessionId)
        auditService.startSession(deviceName)
    }

    /**
     * Send a user message and process the response
     * @param userMessage The text content of the message
     * @param imageAttachments Optional list of image attachments for multimodal input
     */
    suspend fun sendMessage(
        userMessage: String,
        imageAttachments: List<ImageAttachment>? = null
    ): ConversationState = agentMutex.withLock {
        val messages = _conversationState.value.messages.toMutableList()

        // Add user message with optional images
        val userChatMessage = ChatMessage(
            role = MessageRole.USER,
            content = userMessage,
            imageAttachments = imageAttachments
        )
        messages.add(userChatMessage)

        _conversationState.value = _conversationState.value.copy(
            messages = messages,
            isLoading = true,
            progress = AgentProgress(
                stage = AgentProgressStage.MODEL_REQUEST,
                detail = "Planning next action..."
            ),
            error = null
        )

        // Process with AI — catch unexpected exceptions so the UI never gets
        // stuck in a permanent loading state (e.g. image preprocessing crash).
        return try {
            processAIResponse(messages)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _conversationState.value = _conversationState.value.copy(
                messages = messages,
                isLoading = false,
                progress = null,
                error = "Something went wrong: ${e.message?.take(120) ?: "unknown error"}"
            )
            _conversationState.value
        }
    }

    /**
     * Retry the last AI request by re-submitting the current conversation
     * back to the model. Only strips the final failed assistant turn —
     * earlier successful tool exchanges are preserved to avoid re-triggering
     * side-effecting commands on the Flipper.
     */
    suspend fun retryLastMessage(): ConversationState = agentMutex.withLock {
        val current = _conversationState.value
        if (current.isLoading) return@withLock current

        // Find the safe rollback point: keep everything up to and including the
        // last TOOL message with successful results (a completed exchange), or
        // the last USER message — whichever comes later.
        val messages = current.messages.toMutableList()
        var cutIndex = messages.size
        for (i in messages.indices.reversed()) {
            val msg = messages[i]
            when {
                // Stop at a user message — this is the prompt we'll retry from
                msg.role == MessageRole.USER -> { cutIndex = i + 1; break }
                // Stop at a completed tool result — the exchange before this succeeded
                msg.role == MessageRole.TOOL && msg.toolResults?.any { it.success } == true -> {
                    cutIndex = i + 1; break
                }
            }
        }

        // Nothing to retry if we'd keep everything or the list is empty
        if (cutIndex >= messages.size || cutIndex == 0) {
            if (current.error != null) {
                // Re-submit current messages as-is (e.g. API error, no assistant msg added)
            } else {
                return@withLock current
            }
        } else {
            // Remove messages from the failed turn onwards
            while (messages.size > cutIndex) {
                messages.removeAt(messages.size - 1)
            }
        }

        if (messages.isEmpty()) return@withLock current

        _conversationState.value = current.copy(
            messages = messages,
            isLoading = true,
            progress = AgentProgress(
                stage = AgentProgressStage.MODEL_REQUEST,
                detail = "Retrying..."
            ),
            error = null
        )

        return try {
            processAIResponse(messages)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _conversationState.value = _conversationState.value.copy(
                messages = messages,
                isLoading = false,
                progress = null,
                error = "Retry failed: ${e.message?.take(120) ?: "unknown error"}"
            )
            _conversationState.value
        }
    }

    /**
     * Continue after tool approval/rejection
     */
    suspend fun continueAfterApproval(approvalId: String, approved: Boolean): ConversationState = agentMutex.withLock {
        val stateBeforeDecision = _conversationState.value
        val effectiveApprovalId = stateBeforeDecision.pendingApproval?.id ?: approvalId

        // Hide approval UI immediately to avoid duplicate taps while command execution is in progress.
        if (stateBeforeDecision.pendingApproval?.id == effectiveApprovalId) {
            _conversationState.value = stateBeforeDecision.copy(
                isLoading = true,
                pendingApproval = null,
                progress = AgentProgress(
                    stage = AgentProgressStage.TOOL_EXECUTING,
                    detail = if (approved) "Applying approved action..." else "Rejecting action..."
                ),
                error = null
            )
        }

        val result = if (approved) {
            commandExecutor.approve(effectiveApprovalId, currentSessionId)
        } else {
            commandExecutor.reject(effectiveApprovalId, currentSessionId)
        }

        val messages = _conversationState.value.messages.toMutableList()

        // Find the pending message and update it
        val pendingIndex = messages.indexOfLast {
            it.metadata?.pendingApprovalId == effectiveApprovalId
        }

        if (pendingIndex >= 0) {
            val pendingMessage = messages[pendingIndex]
            val pendingMeta = pendingMessage.metadata
            val toolCallId = pendingMeta?.pendingApprovalToolCallId
                ?: pendingMessage.toolCalls?.firstOrNull()?.id
            if (toolCallId == null) {
                _conversationState.value = _conversationState.value.copy(
                    messages = messages,
                    isLoading = false,
                    progress = null,
                    error = "Approval flow could not resume: missing tool call context."
                )
                return _conversationState.value
            }

            val remainingCalls = pendingMeta?.pendingRemainingToolCalls.orEmpty()
            messages[pendingIndex] = pendingMessage.copy(
                metadata = pendingMeta?.copy(
                    pendingApprovalId = null,
                    pendingApprovalToolCallId = null,
                    pendingRemainingToolCalls = null
                )
            )

            val nextMessage = messages.getOrNull(pendingIndex + 1)
            val accumulatedResults = if (nextMessage?.role == MessageRole.TOOL) {
                nextMessage.toolResults.orEmpty()
                    .filterNot { it.toolCallId == toolCallId }
                    .toMutableList()
            } else {
                mutableListOf()
            }
            accumulatedResults.add(
                ChatToolResult(
                    toolCallId = toolCallId,
                    content = aiClient.formatResult(result),
                    success = result.success
                )
            )

            val batchCompleted = executeToolCallBatch(
                assistantIndex = pendingIndex,
                toolCallsToRun = remainingCalls,
                initialResults = accumulatedResults,
                currentMessages = messages
            )
            if (!batchCompleted) {
                return _conversationState.value
            }

            _conversationState.value = _conversationState.value.copy(
                messages = messages.toList(),
                isLoading = true,
                pendingApproval = null,
                progress = AgentProgress(
                    stage = AgentProgressStage.MODEL_REQUEST,
                    detail = "Summarizing result..."
                )
            )

            // Continue conversation
            return processAIResponse(messages)
        }

        _conversationState.value = _conversationState.value.copy(
            isLoading = false,
            progress = null,
            error = result.error ?: _conversationState.value.error
        )
        return _conversationState.value
    }

    private suspend fun processAIResponse(messages: MutableList<ChatMessage>): ConversationState {
        var currentMessages = messages
        var iterations = 0
        val maxIterations = runCatching {
            settingsStore.aiMaxIterations.first()
        }.getOrDefault(SettingsStore.DEFAULT_AI_MAX_ITERATIONS)

        // Pre-process image attachments: create a separate copy of messages for the
        // API where images are replaced with text descriptions. The original messages
        // (with images intact) are kept for UI display and persistence.
        var apiMessages: MutableList<ChatMessage> = currentMessages.toMutableList()
        val hasImages = currentMessages.any { !it.imageAttachments.isNullOrEmpty() }
        if (hasImages) {
            val apiKey = if (securePrefs.getAiProvider().isLocal) "" else securePrefs.getOpenAiApiKey().trim()
            try {
                apiMessages = aiClient.preprocessImagesAsText(currentMessages, apiKey).toMutableList()
            } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // Vision preprocessing failed — create API-only fallback messages
                    // but keep originals (with images) for display.
                    apiMessages = currentMessages.map { msg ->
                        if (msg.imageAttachments.isNullOrEmpty()) msg
                        else {
                            val fallback = "[${msg.imageAttachments.size} image(s) attached but vision analysis failed. " +
                                "Describe what you see to the user or ask them for details.]"
                            msg.copy(
                                content = if (msg.content.isNotBlank()) "$fallback\n\n${msg.content}" else fallback,
                                imageAttachments = null
                            )
                        }
                    }.toMutableList()
            }
        }

        while (iterations < maxIterations) {
            iterations++

            _conversationState.value = _conversationState.value.copy(
                messages = currentMessages,
                isLoading = true,
                pendingApproval = null,
                progress = AgentProgress(
                    stage = AgentProgressStage.MODEL_REQUEST,
                    detail = "Contacting model (${iterations}/$maxIterations)..."
                ),
                error = null
            )

            // Log AI request
            auditService.log(
                AuditEntry(
                    actionType = AuditActionType.AI_REQUEST,
                    sessionId = currentSessionId,
                    metadata = mapOf("message_count" to currentMessages.size.toString())
                )
            )

            // Stream partial response text progressively into the UI while awaiting completion
            val genConfig = _currentSessionGenerationConfig.value
            val effectiveSysOverride = genConfig.effectiveSystemPrompt(
                _currentSessionSystemPromptOverride.value.orEmpty()
            ).takeIf { it.isNotBlank() }

            val streamingMessageId = UUID.randomUUID().toString()
            val result = aiClient.streamChat(
                messages = apiMessages,
                sessionId = currentSessionId,
                modelOverride = _currentSessionModelOverride.value,
                systemPromptOverride = effectiveSysOverride,
                temperature = genConfig.temperature,
                maxTokens = genConfig.maxTokens
            ) { partialText ->
                if (partialText.isNotBlank()) {
                    val previewMessage = ChatMessage(
                        id = streamingMessageId,
                        role = MessageRole.ASSISTANT,
                        content = partialText
                    )
                    _conversationState.value = _conversationState.value.copy(
                        messages = currentMessages + previewMessage,
                        isLoading = true
                    )
                }
            }

            when (result) {
                is ChatCompletionResult.Error -> {
                    _conversationState.value = _conversationState.value.copy(
                        messages = currentMessages,
                        isLoading = false,
                        progress = null,
                        error = result.message
                    )
                    return _conversationState.value
                }

                is ChatCompletionResult.Success -> {
                    // Log AI response
                    auditService.log(
                        AuditEntry(
                            actionType = AuditActionType.AI_RESPONSE,
                            sessionId = currentSessionId,
                            metadata = mapOf(
                                "model" to result.model,
                                "has_tool_calls" to (result.toolCalls != null).toString()
                            )
                        )
                    )

                    if (result.toolCalls.isNullOrEmpty()) {
                        // No tool calls - final response
                        val assistantMessage = ChatMessage(
                            role = MessageRole.ASSISTANT,
                            content = result.content,
                            metadata = MessageMetadata(
                                modelUsed = result.model,
                                tokensUsed = result.tokensUsed
                            )
                        )
                        currentMessages.add(assistantMessage)
                        apiMessages.add(assistantMessage)

                        _conversationState.value = _conversationState.value.copy(
                            messages = currentMessages,
                            isLoading = false,
                            progress = null
                        )
                        return _conversationState.value
                    }

                    // Process tool calls
                    val assistantMessage = ChatMessage(
                        role = MessageRole.ASSISTANT,
                        content = result.content,
                        toolCalls = result.toolCalls,
                        reasoningContent = result.reasoningContent,
                        metadata = MessageMetadata(
                            modelUsed = result.model,
                            tokensUsed = result.tokensUsed
                        )
                    )
                    currentMessages.add(assistantMessage)
                    apiMessages.add(assistantMessage)

                    _conversationState.value = _conversationState.value.copy(
                        messages = currentMessages,
                        isLoading = true,
                        progress = AgentProgress(
                            stage = AgentProgressStage.TOOL_PLANNED,
                            detail = "Running ${result.toolCalls.size} tool call(s)..."
                        ),
                        error = null
                    )

                    // Execute each tool call
                    val batchCompleted = executeToolCallBatch(
                        assistantIndex = currentMessages.lastIndex,
                        toolCallsToRun = result.toolCalls,
                        initialResults = emptyList(),
                        currentMessages = currentMessages,
                        apiMessages = apiMessages
                    )
                    if (!batchCompleted) {
                        return _conversationState.value
                    }

                    _conversationState.value = _conversationState.value.copy(
                        messages = currentMessages.toList(),
                        isLoading = true,
                        progress = AgentProgress(
                            stage = AgentProgressStage.MODEL_REQUEST,
                            detail = "Summarizing tool result..."
                        ),
                        error = null
                    )

                    // Continue the loop to get next AI response
                }
            }
        }

        // Max iterations reached
        _conversationState.value = _conversationState.value.copy(
            messages = currentMessages,
            isLoading = false,
            progress = null,
            error = "Maximum iterations reached ($maxIterations). " +
                    "Increase \"AI Max Iterations\" in Settings if needed."
        )
        return _conversationState.value
    }

    /**
     * Execute a sequence of tool calls belonging to [assistantIndex], preserving partial results
     * and remaining calls whenever an intermediate call pauses for user approval.
     *
     * @return true if the full batch finished, false if execution paused for user approval.
     */
    private suspend fun executeToolCallBatch(
        assistantIndex: Int,
        toolCallsToRun: List<ToolCall>,
        initialResults: List<ChatToolResult>,
        currentMessages: MutableList<ChatMessage>,
        apiMessages: MutableList<ChatMessage>? = null
    ): Boolean {
        val toolResults = initialResults.toMutableList()
        val parallelPrefixCount = countLeadingConcurrentReadOnlyCalls(toolCallsToRun)
        if (parallelPrefixCount >= 2) {
            val parallelBatch = toolCallsToRun.take(parallelPrefixCount)
            _conversationState.value = _conversationState.value.copy(
                progress = AgentProgress(
                    stage = AgentProgressStage.TOOL_EXECUTING,
                    detail = "Running ${parallelBatch.size} read-only tools in parallel..."
                )
            )
            val semaphore = Semaphore(4)
            val batchResults = coroutineScope {
                parallelBatch.map { call ->
                    async {
                        semaphore.withPermit {
                            val command = aiClient.parseCommandDetailed(call.arguments).command!!
                            val res = commandExecutor.execute(command, currentSessionId)
                            ChatToolResult(
                                toolCallId = call.id,
                                content = aiClient.formatResult(res),
                                success = res.success
                            )
                        }
                    }
                }.awaitAll()
            }
            toolResults.addAll(batchResults)
        }

        for (rawIdx in parallelPrefixCount until toolCallsToRun.size) {
            val index = rawIdx
            val toolCall = toolCallsToRun[index]
            if (toolCall.name != "execute_command") {
                auditService.log(
                    AuditEntry(
                        actionType = AuditActionType.COMMAND_FAILED,
                        sessionId = currentSessionId,
                        metadata = mapOf(
                            "reason" to "unknown_tool_name",
                            "tool_name" to toolCall.name
                        )
                    )
                )
                toolResults.add(
                    ChatToolResult(
                        toolCallId = toolCall.id,
                        content = """{"success": false, "error": "Unknown tool: ${toolCall.name}"}""",
                        success = false
                    )
                )
                _conversationState.value = _conversationState.value.copy(
                    progress = AgentProgress(
                        stage = AgentProgressStage.TOOL_COMPLETED,
                        detail = "Tool failed: unknown tool ${toolCall.name}"
                    )
                )
                continue
            }

            val parsedCommand = aiClient.parseCommandDetailed(toolCall.arguments)
            val command = parsedCommand.command
            if (command == null) {
                val parseError = parsedCommand.error
                    ?: "Invalid command format. Expected action + args JSON."
                val argumentsPreview = toolCall.arguments
                    .replace('\n', ' ')
                    .replace('\r', ' ')
                    .take(220)
                val errorPayload =
                    """{"success": false, "error": ${Json.encodeToString(parseError)}, "arguments_preview": ${Json.encodeToString(argumentsPreview)}}"""
                auditService.log(
                    AuditEntry(
                        actionType = AuditActionType.COMMAND_FAILED,
                        sessionId = currentSessionId,
                        metadata = mapOf(
                            "reason" to "tool_argument_parse_failed",
                            "tool_name" to toolCall.name,
                            "tool_args_preview" to toolCall.arguments.take(400),
                            "parse_error" to parseError
                        )
                    )
                )
                toolResults.add(
                    ChatToolResult(
                        toolCallId = toolCall.id,
                        content = errorPayload,
                        success = false
                    )
                )
                _conversationState.value = _conversationState.value.copy(
                    progress = AgentProgress(
                        stage = AgentProgressStage.TOOL_COMPLETED,
                        detail = "Tool failed: ${parseError.take(120)}"
                    )
                )
                continue
            }

            _conversationState.value = _conversationState.value.copy(
                progress = AgentProgress(
                    stage = AgentProgressStage.TOOL_EXECUTING,
                    detail = "Executing ${command.action.displayName()}..."
                )
            )

            val commandResult = commandExecutor.execute(command, currentSessionId)

            if (commandResult.requiresConfirmation && commandResult.pendingApprovalId != null) {
                val pendingApproval = commandExecutor.getPendingApproval(commandResult.pendingApprovalId)
                if (pendingApproval == null) {
                    toolResults.add(
                        ChatToolResult(
                            toolCallId = toolCall.id,
                            content = """{"success": false, "error": "Approval request expired before it reached UI. Please retry the command."}""",
                            success = false
                        )
                    )
                    _conversationState.value = _conversationState.value.copy(
                        progress = AgentProgress(
                            stage = AgentProgressStage.TOOL_COMPLETED,
                            detail = "Approval request expired before confirmation."
                        )
                    )
                    continue
                }

                val targetAssistant = currentMessages[assistantIndex]
                val remainingCalls = toolCallsToRun.drop(index + 1)
                val updatedAssistantMessage = targetAssistant.copy(
                    metadata = (targetAssistant.metadata ?: MessageMetadata()).copy(
                        pendingApprovalId = commandResult.pendingApprovalId,
                        pendingApprovalToolCallId = toolCall.id,
                        pendingRemainingToolCalls = remainingCalls
                    )
                )
                currentMessages[assistantIndex] = updatedAssistantMessage
                if (apiMessages != null) {
                    val apiIdx = apiMessages.indexOfFirst { it.id == targetAssistant.id }
                    if (apiIdx >= 0) {
                        apiMessages[apiIdx] = updatedAssistantMessage
                    }
                }

                // Persist any completed earlier calls from this batch right after the assistant turn.
                if (toolResults.isNotEmpty()) {
                    val partialToolMessage = ChatMessage(
                        role = MessageRole.TOOL,
                        content = "",
                        toolResults = toolResults.toList()
                    )
                    val nextIdx = assistantIndex + 1
                    if (currentMessages.getOrNull(nextIdx)?.role == MessageRole.TOOL) {
                        currentMessages[nextIdx] = partialToolMessage
                    } else {
                        currentMessages.add(nextIdx, partialToolMessage)
                    }
                }

                _conversationState.value = _conversationState.value.copy(
                    messages = currentMessages.toList(),
                    isLoading = false,
                    pendingApproval = pendingApproval,
                    progress = AgentProgress(
                        stage = AgentProgressStage.WAITING_APPROVAL,
                        detail = "Approval required to continue."
                    )
                )
                return false
            }

            toolResults.add(
                ChatToolResult(
                    toolCallId = toolCall.id,
                    content = aiClient.formatResult(commandResult),
                    success = commandResult.success
                )
            )
            _conversationState.value = _conversationState.value.copy(
                progress = AgentProgress(
                    stage = AgentProgressStage.TOOL_COMPLETED,
                    detail = if (commandResult.success) {
                        "Executed ${command.action.displayName()}."
                    } else {
                        "Failed ${command.action.displayName()}: ${commandResult.error.orEmpty().take(80)}"
                    }
                )
            )
        }

        val toolMessage = ChatMessage(
            role = MessageRole.TOOL,
            content = "",
            toolResults = toolResults.toList()
        )
        val nextIdx = assistantIndex + 1
        if (currentMessages.getOrNull(nextIdx)?.role == MessageRole.TOOL) {
            currentMessages[nextIdx] = toolMessage
        } else {
            currentMessages.add(nextIdx, toolMessage)
        }
        apiMessages?.add(toolMessage)
        return true
    }

    private fun countLeadingConcurrentReadOnlyCalls(toolCalls: List<ToolCall>): Int {
        if (toolCalls.size < 2) return 0
        val wifiConnected = transportMultiplexer.wifiConnectionState.value is WifiConnectionState.Connected
        var count = 0
        for (call in toolCalls) {
            if (call.name != "execute_command") break
            val parsed = aiClient.parseCommandDetailed(call.arguments).command ?: break
            val isNetworkRead = parsed.action in CONCURRENT_NETWORK_READ_ACTIONS
            val isDeviceRead = parsed.action in CONCURRENT_DEVICE_READ_ACTIONS && wifiConnected
            if (isNetworkRead || isDeviceRead) {
                count++
            } else {
                break
            }
        }
        return if (count >= 2) count else 0
    }

    private suspend fun restorePersistedConversation() {
        val savedSessionId = settingsStore.lastChatSessionId.first()
            ?.takeIf { it.isNotBlank() }
            ?: return
        val persistedMessages = runCatching {
            chatDao.getMessagesForSessionSync(savedSessionId)
        }.getOrElse {
            return
        }
        if (persistedMessages.isEmpty()) return

        val restoredMessages = persistedMessages.mapNotNull { entity ->
            entity.toDomainMessageOrNull()
        }
        if (restoredMessages.isEmpty()) return

        currentSessionId = savedSessionId
        syncSessionOverridesForCurrentId()
        _conversationState.value = ConversationState(
            messages = restoredMessages,
            sessionId = savedSessionId
        )
    }

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private suspend fun observeConversationPersistence() {
        conversationState
            .map { state ->
                PersistedConversationSnapshot(
                    sessionId = state.sessionId,
                    messages = state.messages.takeLast(MAX_PERSISTED_MESSAGES)
                )
            }
            .distinctUntilChanged()
            .debounce(CONVERSATION_PERSIST_DEBOUNCE_MS)
            .collect { snapshot ->
                persistConversationSnapshot(snapshot)
            }
    }

    private suspend fun persistConversationSnapshot(snapshot: PersistedConversationSnapshot) {
        persistenceMutex.withLock {
            settingsStore.setLastChatSessionId(snapshot.sessionId)
            chatDao.deleteSession(snapshot.sessionId)
            snapshot.messages.forEach { message ->
                chatDao.insert(message.toEntity(snapshot.sessionId))
            }
        }
    }

    private fun ChatMessage.toEntity(sessionId: String): ChatMessageEntity {
        return ChatMessageEntity(
            id = id,
            role = role.name,
            content = content,
            timestamp = timestamp,
            toolCallsJson = toolCalls?.takeIf { it.isNotEmpty() }?.let { persistenceJson.encodeToString(it) },
            toolResultsJson = toolResults?.takeIf { it.isNotEmpty() }?.let { persistenceJson.encodeToString(it) },
            status = status.name,
            metadataJson = metadata?.let { persistenceJson.encodeToString(it) },
            sessionId = sessionId,
            // Cap each image's base64 data to avoid exceeding Android's 2MB CursorWindow.
            // Full-resolution images are kept in memory for the current session.
            imageAttachmentsJson = imageAttachments?.takeIf { it.isNotEmpty() }?.let { attachments ->
                val capped = attachments.map { img ->
                    if (img.base64Data.length > MAX_PERSISTED_IMAGE_BASE64_LENGTH) {
                        img.copy(base64Data = img.base64Data.take(MAX_PERSISTED_IMAGE_BASE64_LENGTH))
                    } else img
                }
                persistenceJson.encodeToString(capped)
            }
        )
    }

    private fun ChatMessageEntity.toDomainMessageOrNull(): ChatMessage? {
        val parsedRole = runCatching { MessageRole.valueOf(role) }.getOrNull() ?: return null
        val parsedStatus = runCatching { MessageStatus.valueOf(status) }.getOrDefault(MessageStatus.COMPLETE)
        val parsedToolCalls = toolCallsJson?.let { payload ->
            runCatching { persistenceJson.decodeFromString<List<ToolCall>>(payload) }.getOrNull()
        }
        val parsedToolResults = toolResultsJson?.let { payload ->
            runCatching { persistenceJson.decodeFromString<List<ChatToolResult>>(payload) }.getOrNull()
        }
        val parsedMetadata = metadataJson?.let { payload ->
            runCatching { persistenceJson.decodeFromString<MessageMetadata>(payload) }.getOrNull()
        }
        val parsedImageAttachments = imageAttachmentsJson?.let { payload ->
            runCatching { persistenceJson.decodeFromString<List<ImageAttachment>>(payload) }.getOrNull()
        }
        return ChatMessage(
            id = id,
            role = parsedRole,
            content = content,
            timestamp = timestamp,
            toolCalls = parsedToolCalls,
            toolResults = parsedToolResults,
            status = parsedStatus,
            metadata = parsedMetadata,
            imageAttachments = parsedImageAttachments
        )
    }

    /**
     * Clear conversation history
     */
    fun clearConversation() {
        persistenceScope.launch {
            chatDao.deleteSession(currentSessionId)
        }
        auditService.endSession()
        startNewSession()
    }

    /**
     * Get all saved chat sessions for the history drawer.
     */
    fun getSessions(): Flow<List<ChatSessionSummary>> = chatDao.getAllSessions()

    /**
     * Load a previous session by ID.
     */
    suspend fun loadSession(sessionId: String) {
        val messages = chatDao.getMessagesForSessionSync(sessionId)
        if (messages.isEmpty()) return
        val restored = messages.mapNotNull { it.toDomainMessageOrNull() }
        if (restored.isEmpty()) return
        currentSessionId = sessionId
        syncSessionOverridesForCurrentId()
        settingsStore.setLastChatSessionId(sessionId)
        _conversationState.value = ConversationState(
            messages = restored,
            sessionId = sessionId
        )
    }

    /**
     * Delete a saved session from history.
     */
    suspend fun deleteSession(sessionId: String) {
        chatDao.deleteSession(sessionId)
        // If we deleted the current session, start fresh
        if (sessionId == currentSessionId) {
            startNewSession()
        }
    }

    /**
     * Get the current pending approval if any
     */
    fun getCurrentApproval(): PendingApproval? {
        return _conversationState.value.pendingApproval
    }

    private fun CommandAction.displayName(): String {
        return name.lowercase().replace('_', ' ')
    }

    private data class PersistedConversationSnapshot(
        val sessionId: String,
        val messages: List<ChatMessage>
    )

    companion object {
        private const val MAX_PERSISTED_MESSAGES = 220
        private const val CONVERSATION_PERSIST_DEBOUNCE_MS = 250L
        /** ~300KB per image keeps total row size well under Android's 2MB CursorWindow limit. */
        private const val MAX_PERSISTED_IMAGE_BASE64_LENGTH = 300_000
        private val CONCURRENT_NETWORK_READ_ACTIONS = setOf(
            CommandAction.SEARCH_FAPHUB,
            CommandAction.SEARCH_RESOURCES,
            CommandAction.BROWSE_REPO,
            CommandAction.GITHUB_SEARCH
        )
        private val CONCURRENT_DEVICE_READ_ACTIONS = setOf(
            CommandAction.LIST_DIRECTORY,
            CommandAction.READ_FILE,
            CommandAction.GET_DEVICE_INFO,
            CommandAction.GET_STORAGE_INFO,
            CommandAction.LIST_VAULT
        )
    }
}
