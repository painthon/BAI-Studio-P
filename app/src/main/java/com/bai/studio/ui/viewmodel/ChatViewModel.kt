package com.bai.studio.ui.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ai.AIProviderType
import com.bai.studio.ai.BaiAgent
import com.bai.studio.data.PromptCategory
import com.bai.studio.data.PromptDraftHistory
import com.bai.studio.data.PromptGenerationConfig
import com.bai.studio.data.PromptHistoryEntry
import com.bai.studio.data.PromptHistoryManager
import com.bai.studio.data.PromptRunRecord
import com.bai.studio.data.PromptSlashCommand
import com.bai.studio.data.PromptSlashCommandParser
import com.bai.studio.data.PromptVariableEngine
import com.bai.studio.data.SavedPromptTemplate
import com.bai.studio.data.database.ChatSessionSummary
import com.bai.studio.domain.model.*
import com.bai.studio.data.SettingsStore
import com.bai.studio.voice.BaiTtsService
import com.bai.studio.voice.SpeechRecognitionHelper
import com.bai.studio.voice.SpeechState
import com.bai.studio.voice.TtsState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import com.bai.studio.security.SecurePreferencesManager
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val baiAgent: BaiAgent,
    private val ttsService: BaiTtsService,
    private val settingsStore: SettingsStore,
    private val securePrefs: SecurePreferencesManager,
    private val promptHistoryManager: PromptHistoryManager,
    @ApplicationContext private val context: Context
) : ViewModel() {

    val conversationState: StateFlow<ConversationState> = baiAgent.conversationState

    val activeProvider: StateFlow<AIProviderType> = securePrefs.aiProviderFlow

    val currentModel: StateFlow<String> = combine(
        securePrefs.aiProviderFlow,
        securePrefs.localModelFlow,
        securePrefs.openAiModelFlow
    ) { provider, localModel, openAiModel ->
        when (provider) {
            AIProviderType.LOCAL -> localModel.ifBlank { "Auto (Local)" }
            AIProviderType.OPENAI_COMPATIBLE -> openAiModel
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), securePrefs.getActiveModel().ifBlank { "Auto (Local)" })

    val sessionModelOverride: StateFlow<String?> = baiAgent.currentSessionModelOverride

    fun setSessionModelOverride(modelId: String?) {
        baiAgent.setSessionModelOverride(modelId)
    }

    val currentApiBaseUrl: StateFlow<String> = combine(
        securePrefs.aiProviderFlow,
        securePrefs.localEndpointFlow,
        securePrefs.openAiBaseUrlFlow
    ) { provider, localUrl, openAiUrl ->
        when (provider) {
            AIProviderType.LOCAL -> localUrl
            AIProviderType.OPENAI_COMPATIBLE -> openAiUrl
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), securePrefs.getActiveBaseUrl())

    fun setModel(model: String) {
        viewModelScope.launch(Dispatchers.IO) {
            securePrefs.setActiveModel(model.trim())
        }
    }

    fun setApiBaseUrl(url: String) {
        viewModelScope.launch(Dispatchers.IO) {
            when (securePrefs.getAiProvider()) {
                AIProviderType.LOCAL -> securePrefs.setLocalEndpoint(url)
                AIProviderType.OPENAI_COMPATIBLE -> securePrefs.setOpenAiBaseUrl(url)
            }
        }
    }

    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText.asStateFlow()

    val systemPromptOverride: StateFlow<String> = baiAgent.currentSessionSystemPromptOverride
        .map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "")

    val generationConfig: StateFlow<PromptGenerationConfig> = baiAgent.currentSessionGenerationConfig

    val promptHistory: StateFlow<Map<PromptCategory, List<PromptHistoryEntry>>> = promptHistoryManager.history
    val savedTemplates: StateFlow<List<SavedPromptTemplate>> = promptHistoryManager.templates

    private val _variableValues = MutableStateFlow<Map<String, String>>(emptyMap())
    val variableValues: StateFlow<Map<String, String>> = _variableValues.asStateFlow()

    private val _runHistory = MutableStateFlow<List<PromptRunRecord>>(emptyList())
    val runHistory: StateFlow<List<PromptRunRecord>> = _runHistory.asStateFlow()

    private val _slashStatusMessage = MutableStateFlow<String?>(null)
    val slashStatusMessage: StateFlow<String?> = _slashStatusMessage.asStateFlow()

    private val draftHistory = PromptDraftHistory()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    init {
        promptHistoryManager.seedDefaultTemplatesIfEmpty(
            listOf(
                SavedPromptTemplate(
                    id = "bai-subghz",
                    title = "Sub-GHz Signal Analysis",
                    systemPrompt = "You are a hardware RF & Bruce firmware specialist. Provide exact protocol parameters and safe modulation steps.",
                    userPrompt = "Analyze or forge a Sub-GHz {{protocol:OOK/ASK}} signal at {{freq:433.92 MHz}} for {{target}}.",
                    tags = listOf("subghz", "rf"),
                    isPinned = true,
                    temperature = 0.2,
                    maxTokens = 2048
                ),
                SavedPromptTemplate(
                    id = "bai-ble",
                    title = "RF / BLE Recon Plan",
                    systemPrompt = "Design authorized BLE / Wi-Fi enumeration workflows using Bruce CLI commands.",
                    userPrompt = "Build a passive recon checklist for {{target}} on {{band:2.4 GHz}}.",
                    tags = listOf("ble", "recon"),
                    temperature = 0.2,
                    maxTokens = 2048
                ),
                SavedPromptTemplate(
                    id = "bai-payload",
                    title = "Payload Audit",
                    systemPrompt = "Review scripts and payloads strictly for safety, syntax validity, and expected behavior.",
                    userPrompt = "Audit this {{type:BadUSB}} payload:\n\n{{payload}}",
                    tags = listOf("payload", "audit"),
                    temperature = 0.2,
                    maxTokens = 2048
                )
            )
        )
    }

    private fun pushUndoSnapshot() {
        draftHistory.push(
            PromptDraftHistory.DraftSnapshot(
                baiAgent.currentSessionSystemPromptOverride.value.orEmpty(),
                _inputText.value
            )
        )
        _canUndo.value = draftHistory.canUndo
        _canRedo.value = draftHistory.canRedo
    }

    fun updateSystemPromptOverride(text: String, recordUndo: Boolean = false) {
        if (recordUndo) pushUndoSnapshot()
        baiAgent.setSessionSystemPromptOverride(text)
    }

    fun updateInput(text: String, recordUndo: Boolean = false) {
        if (recordUndo) pushUndoSnapshot()
        _inputText.value = text
    }

    fun appendInput(snippet: String) {
        pushUndoSnapshot()
        val cur = _inputText.value
        _inputText.value = if (cur.isBlank()) snippet.trimStart() else "$cur\n$snippet"
    }

    fun undoPrompt() {
        val current = PromptDraftHistory.DraftSnapshot(
            baiAgent.currentSessionSystemPromptOverride.value.orEmpty(),
            _inputText.value
        )
        val prev = draftHistory.undo(current) ?: return
        baiAgent.setSessionSystemPromptOverride(prev.systemPrompt)
        _inputText.value = prev.userPrompt
        _canUndo.value = draftHistory.canUndo
        _canRedo.value = draftHistory.canRedo
    }

    fun redoPrompt() {
        val current = PromptDraftHistory.DraftSnapshot(
            baiAgent.currentSessionSystemPromptOverride.value.orEmpty(),
            _inputText.value
        )
        val next = draftHistory.redo(current) ?: return
        baiAgent.setSessionSystemPromptOverride(next.systemPrompt)
        _inputText.value = next.userPrompt
        _canUndo.value = draftHistory.canUndo
        _canRedo.value = draftHistory.canRedo
    }

    fun updateGenerationConfig(config: PromptGenerationConfig) {
        baiAgent.setSessionGenerationConfig(config)
    }

    fun updateVariableValue(name: String, value: String) {
        _variableValues.update { it + (name to value) }
    }

    fun applyTemplate(template: SavedPromptTemplate) {
        pushUndoSnapshot()
        if (template.systemPrompt.isNotBlank()) {
            baiAgent.setSessionSystemPromptOverride(template.systemPrompt)
        }
        _inputText.value = template.userPrompt
        baiAgent.setSessionGenerationConfig(
            PromptGenerationConfig(
                temperature = template.temperature,
                maxTokens = template.maxTokens,
                jsonOutputMode = template.jsonOutputMode
            )
        )
    }

    fun saveCurrentAsTemplate(title: String, tags: List<String> = emptyList()) {
        promptHistoryManager.saveTemplate(
            title = title,
            systemPrompt = baiAgent.currentSessionSystemPromptOverride.value.orEmpty(),
            userPrompt = _inputText.value,
            tags = tags,
            config = baiAgent.currentSessionGenerationConfig.value
        )
    }

    fun togglePinTemplate(id: String) = promptHistoryManager.togglePinTemplate(id)
    fun deleteTemplate(id: String) = promptHistoryManager.deleteTemplate(id)
    fun exportTemplatesJson(): String = promptHistoryManager.exportTemplatesJson()
    fun importTemplatesJson(raw: String): Int = promptHistoryManager.importTemplatesJson(raw)

    fun chainLatestOutputToInput() {
        val latest = conversationState.value.messages
            .lastOrNull { it.role == MessageRole.ASSISTANT }
            ?.content?.trim().orEmpty()
        if (latest.isEmpty()) return
        pushUndoSnapshot()
        _inputText.value = latest
    }

    fun clearSlashStatusMessage() {
        _slashStatusMessage.value = null
    }

    fun removePromptHistory(category: PromptCategory, text: String) {
        promptHistoryManager.removeEntry(category, text)
    }

    private val _pendingImages = MutableStateFlow<List<ImageAttachment>>(emptyList())
    val pendingImages: StateFlow<List<ImageAttachment>> = _pendingImages.asStateFlow()

    private val _isProcessingImage = MutableStateFlow(false)
    val isProcessingImage: StateFlow<Boolean> = _isProcessingImage.asStateFlow()

    private val _imageError = MutableStateFlow<String?>(null)
    val imageError: StateFlow<String?> = _imageError.asStateFlow()

    fun clearImageError() { _imageError.value = null }

    // Voice input
    private val speechRecognitionHelper = SpeechRecognitionHelper(context)
    val voiceState: StateFlow<SpeechState> = speechRecognitionHelper.state
    val voicePartialResult: StateFlow<String> = speechRecognitionHelper.partialResult

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()
    private val approvalDecisionInFlight = AtomicBoolean(false)

    // TTS state
    val ttsState: StateFlow<TtsState> = ttsService.state

    // Hands-free "/voice" conversation: listen -> send -> speak reply -> listen again
    private val _voiceConversation = MutableStateFlow(false)
    val voiceConversation: StateFlow<Boolean> = _voiceConversation.asStateFlow()
    private var voiceLoopJob: kotlinx.coroutines.Job? = null

    fun startVoiceConversation() {
        if (_voiceConversation.value) return
        _voiceConversation.value = true
        _slashStatusMessage.value = "Voice conversation ON — speak now. Say nothing for a moment or send /voice stop to end."
        startVoiceInput()
    }

    fun stopVoiceConversation() {
        _voiceConversation.value = false
        voiceLoopJob?.cancel()
        speechRecognitionHelper.cancel()
        ttsService.stop()
        _slashStatusMessage.value = "Voice conversation ended."
    }

    private fun relistenAfterDelay(delayMs: Long = 600) {
        voiceLoopJob?.cancel()
        voiceLoopJob = viewModelScope.launch {
            kotlinx.coroutines.delay(delayMs)
            if (_voiceConversation.value) startVoiceInput()
        }
    }

    init {
        // Listen for voice recognition results
        viewModelScope.launch {
            speechRecognitionHelper.state.collect { state ->
                when (state) {
                    is SpeechState.Result -> {
                        val currentText = _inputText.value
                        val newText = if (currentText.isBlank()) {
                            state.text
                        } else {
                            "$currentText ${state.text}"
                        }
                        _inputText.value = newText
                        _voiceError.value = null
                        if (_voiceConversation.value) {
                            val spoken = state.text.trim().lowercase()
                            if (spoken in setOf("stop", "hang up", "end voice", "stop voice")) {
                                _inputText.value = currentText
                                stopVoiceConversation()
                            } else {
                                sendMessage()
                            }
                        }
                    }
                    is SpeechState.Error -> {
                        _voiceError.value = state.message
                        if (_voiceConversation.value) {
                            val m = state.message
                            if (m.contains("permission", true) || m.contains("not available", true)) {
                                _voiceConversation.value = false
                            } else {
                                relistenAfterDelay(1200)
                            }
                        }
                    }
                    else -> {
                        _voiceError.value = null
                    }
                }
            }
        }

        // Auto-speak: watch for new completed assistant messages
        viewModelScope.launch {
            var lastMessageCount = 0
            conversationState.collect { state ->
                val messages = state.messages
                if (messages.size > lastMessageCount && !state.isLoading) {
                    val lastMsg = messages.lastOrNull()
                    if (lastMsg != null &&
                        lastMsg.role == MessageRole.ASSISTANT &&
                        lastMsg.status == MessageStatus.COMPLETE &&
                        lastMsg.content.isNotBlank() &&
                        lastMsg.toolCalls.isNullOrEmpty()
                    ) {
                        val autoSpeak = settingsStore.ttsAutoSpeak.first()
                        val ttsEnabled = settingsStore.ttsEnabled.first()
                        if (_voiceConversation.value) {
                            voiceLoopJob?.cancel()
                            voiceLoopJob = viewModelScope.launch {
                                ttsService.speak(lastMsg.content)
                                kotlinx.coroutines.withTimeoutOrNull(5_000) {
                                    ttsService.state.first { it is TtsState.Speaking || it is TtsState.Error }
                                }
                                ttsService.state.first { it !is TtsState.Speaking && it !is TtsState.Loading }
                                if (_voiceConversation.value) startVoiceInput()
                            }
                        } else if (autoSpeak && ttsEnabled) {
                            speakText(lastMsg.content)
                        }
                    }
                }
                lastMessageCount = messages.size
            }
        }
    }

    companion object {
        private const val TAG = "ChatViewModel"
        private const val MAX_IMAGE_SIZE = 1024 // Max dimension for resizing
        private const val JPEG_QUALITY = 85
        private const val MAX_IMAGE_FILE_SIZE = 10 * 1024 * 1024 // 10MB max file size
        private const val MAX_PENDING_IMAGES = 4
    }

    /**
     * Check if voice input is available on this device
     */
    fun isVoiceInputAvailable(): Boolean = speechRecognitionHelper.isAvailable()

    /**
     * Start voice input
     */
    fun startVoiceInput() {
        _voiceError.value = null
        speechRecognitionHelper.startListening()
    }

    /**
     * Stop voice input
     */
    fun stopVoiceInput() {
        speechRecognitionHelper.stopListening()
    }

    /**
     * Cancel voice input without using the result
     */
    fun cancelVoiceInput() {
        speechRecognitionHelper.cancel()
    }

    /**
     * Clear voice error
     */
    fun clearVoiceError() {
        _voiceError.value = null
    }

    /**
     * Speak text using on-device BAI-Studio TTS
     */
    fun speakText(text: String) {
        viewModelScope.launch {
            ttsService.speak(text)
        }
    }

    /**
     * Stop current TTS playback
     */
    fun stopSpeaking() {
        ttsService.stop()
    }

    override fun onCleared() {
        super.onCleared()
        speechRecognitionHelper.destroy()
        ttsService.stop()
    }

    fun updateInput(text: String) {
        _inputText.value = text
    }

    /**
     * Add an image from URI (gallery or camera)
     * Enforces maximum pending image limit to prevent memory issues.
     */
    fun addImage(uri: Uri) {
        // Enforce max pending images
        if (_pendingImages.value.size >= MAX_PENDING_IMAGES) {
            Log.w(TAG, "Max pending images reached, ignoring addImage")
            return
        }

        viewModelScope.launch {
            _isProcessingImage.value = true
            try {
                val attachment = processImageUri(uri)
                if (attachment != null) {
                    // Double-check limit in case of race condition
                    if (_pendingImages.value.size < MAX_PENDING_IMAGES) {
                        _pendingImages.value = _pendingImages.value + attachment
                    }
                } else {
                    Log.e(TAG, "processImageUri returned null for $uri")
                    _imageError.value = "Failed to process image"
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "addImage failed for $uri", e)
                _imageError.value = "Image error: ${e.message?.take(60) ?: "unknown"}"
            } finally {
                _isProcessingImage.value = false
            }
        }
    }

    /**
     * Remove a pending image
     */
    fun removeImage(imageId: String) {
        _pendingImages.value = _pendingImages.value.filter { it.id != imageId }
    }

    /**
     * Clear all pending images
     */
    fun clearPendingImages() {
        _pendingImages.value = emptyList()
    }

    /**
     * Process an image URI to create an ImageAttachment.
     * Includes proper memory management with bitmap recycling.
     */
    private suspend fun processImageUri(uri: Uri): ImageAttachment? = withContext(Dispatchers.IO) {
        var originalBitmap: Bitmap? = null
        var scaledBitmap: Bitmap? = null

        try {
            // Check if this is a video — extract a frame instead of decoding as image
            val detectedType = context.contentResolver.getType(uri)
            if (detectedType != null && detectedType.startsWith("video/")) {
                return@withContext extractVideoFrame(uri)
            }

            // Check file size first to prevent OOM
            val fileSize = context.contentResolver.openInputStream(uri)?.use { it.available() } ?: 0
            if (fileSize > MAX_IMAGE_FILE_SIZE) {
                return@withContext null // File too large
            }

            // Decode with inJustDecodeBounds to get dimensions first
            val options = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }

            // Calculate sample size to avoid loading huge images into memory
            val (width, height) = options.outWidth to options.outHeight
            var sampleSize = 1
            while (width / sampleSize > MAX_IMAGE_SIZE * 2 || height / sampleSize > MAX_IMAGE_SIZE * 2) {
                sampleSize *= 2
            }

            // Decode with calculated sample size
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }

            originalBitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            } ?: return@withContext null

            // Resize if still needed
            scaledBitmap = scaleBitmap(originalBitmap, MAX_IMAGE_SIZE)

            // Detect mime type
            val mimeType = context.contentResolver.getType(uri) ?: "image/jpeg"
            val format = when {
                mimeType.contains("png") -> Bitmap.CompressFormat.PNG
                else -> Bitmap.CompressFormat.JPEG
            }

            // Compress to base64 with bounded output stream
            val outputStream = ByteArrayOutputStream(64 * 1024) // Start with 64KB buffer
            scaledBitmap.compress(format, JPEG_QUALITY, outputStream)
            val base64Data = Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)
            outputStream.reset() // Free memory immediately

            val result = ImageAttachment(
                base64Data = base64Data,
                mimeType = if (format == Bitmap.CompressFormat.PNG) "image/png" else "image/jpeg",
                localUri = uri,
                width = scaledBitmap.width,
                height = scaledBitmap.height
            )

            result
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM processing image: $uri", e)
            System.gc()
            null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to process image: $uri", e)
            null
        } finally {
            // Always recycle bitmaps to free native memory
            if (scaledBitmap != null && scaledBitmap != originalBitmap) {
                scaledBitmap.recycle()
            }
            originalBitmap?.recycle()
        }
    }

    private fun scaleBitmap(bitmap: Bitmap, maxSize: Int): Bitmap {
        val width = bitmap.width
        val height = bitmap.height

        if (width <= maxSize && height <= maxSize) {
            return bitmap
        }

        val ratio = width.toFloat() / height.toFloat()
        val newWidth: Int
        val newHeight: Int

        if (width > height) {
            newWidth = maxSize
            newHeight = (maxSize / ratio).toInt()
        } else {
            newHeight = maxSize
            newWidth = (maxSize * ratio).toInt()
        }

        return Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
    }

    /**
     * Extract a representative frame from a video URI.
     * Grabs a frame at 1 second (or the first available frame) and
     * converts it to an ImageAttachment so the AI can "see" what
     * the user recorded.
     */
    private suspend fun extractVideoFrame(uri: Uri): ImageAttachment? = withContext(Dispatchers.IO) {
        var retriever: MediaMetadataRetriever? = null
        var frameBitmap: Bitmap? = null
        var scaledBitmap: Bitmap? = null
        try {
            retriever = MediaMetadataRetriever().apply {
                setDataSource(context, uri)
            }
            // Grab frame at 1 second; falls back to nearest keyframe
            frameBitmap = retriever.getFrameAtTime(
                1_000_000L, // 1 second in microseconds
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            ) ?: retriever.getFrameAtTime() // fallback: any frame
            ?: return@withContext null

            scaledBitmap = scaleBitmap(frameBitmap, MAX_IMAGE_SIZE)

            val outputStream = java.io.ByteArrayOutputStream(64 * 1024)
            scaledBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, outputStream)
            val base64Data = Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)
            outputStream.reset()

            ImageAttachment(
                base64Data = base64Data,
                mimeType = "image/jpeg",
                localUri = uri,
                width = scaledBitmap.width,
                height = scaledBitmap.height
            )
        } catch (_: Exception) {
            null
        } finally {
            if (scaledBitmap != null && scaledBitmap != frameBitmap) {
                scaledBitmap.recycle()
            }
            frameBitmap?.recycle()
            try { retriever?.release() } catch (_: Exception) {}
        }
    }

    private fun applySlashCommand(cmd: PromptSlashCommand): String {
        return when (cmd) {
            is PromptSlashCommand.SetTemp -> {
                val cur = baiAgent.currentSessionGenerationConfig.value
                baiAgent.setSessionGenerationConfig(cur.copy(temperature = cmd.temperature))
                _inputText.value = ""
                "Temperature set to ${cmd.temperature}"
            }
            is PromptSlashCommand.SetMaxTokens -> {
                val cur = baiAgent.currentSessionGenerationConfig.value
                baiAgent.setSessionGenerationConfig(cur.copy(maxTokens = cmd.maxTokens))
                _inputText.value = ""
                "Max tokens set to ${cmd.maxTokens}"
            }
            is PromptSlashCommand.ToggleJson -> {
                val cur = baiAgent.currentSessionGenerationConfig.value
                val next = cmd.enabled ?: !cur.jsonOutputMode
                baiAgent.setSessionGenerationConfig(cur.copy(jsonOutputMode = next))
                _inputText.value = ""
                "JSON mode: ${if (next) "ON" else "OFF"}"
            }
            is PromptSlashCommand.SetSystem -> {
                updateSystemPromptOverride(cmd.prompt, recordUndo = true)
                _inputText.value = ""
                "Session system prompt updated"
            }
            is PromptSlashCommand.SetModel -> {
                val query = cmd.query.trim()
                if (query.isNotEmpty()) {
                    setSessionModelOverride(query)
                    _inputText.value = ""
                    "Conversation model: $query"
                } else {
                    setSessionModelOverride(null)
                    _inputText.value = ""
                    "Conversation model reset to settings default"
                }
            }
            is PromptSlashCommand.SaveTemplate -> {
                saveCurrentAsTemplate(cmd.title)
                _inputText.value = ""
                "Saved template '${cmd.title}'"
            }
            is PromptSlashCommand.LoadTemplate -> {
                val tpl = savedTemplates.value.firstOrNull { it.title.contains(cmd.query, ignoreCase = true) }
                if (tpl != null) {
                    applyTemplate(tpl)
                    "Loaded template '${tpl.title}'"
                } else {
                    "No template matching '${cmd.query}'"
                }
            }
            PromptSlashCommand.Clear -> {
                updateInput("", recordUndo = true)
                "Cleared input"
            }
            PromptSlashCommand.Undo -> {
                undoPrompt()
                "Reverted last change"
            }
        }
    }

    fun sendMessage() {
        val message = _inputText.value.trim()
        val sys = baiAgent.currentSessionSystemPromptOverride.value.orEmpty().trim()
        val images = _pendingImages.value

        // Allow sending if there's text OR images
        if (message.isEmpty() && images.isEmpty()) return

        val voiceCmd = message.lowercase()
        if (voiceCmd == "/voice" || voiceCmd == "/voice start") {
            _inputText.value = ""
            startVoiceConversation()
            return
        }
        if (voiceCmd == "/voice stop" || voiceCmd == "/voice off") {
            _inputText.value = ""
            stopVoiceConversation()
            return
        }

        if (images.isEmpty()) {
            val slashCmd = PromptSlashCommandParser.parse(message)
            if (slashCmd != null) {
                _slashStatusMessage.value = applySlashCommand(slashCmd)
                return
            }
        }

        val vars = _variableValues.value
        val resolvedMessage = PromptVariableEngine.interpolate(message, vars)
        val resolvedSys = PromptVariableEngine.interpolate(sys, vars)
        if (resolvedSys != sys) {
            baiAgent.setSessionSystemPromptOverride(resolvedSys)
        }

        if (message.isNotEmpty()) {
            promptHistoryManager.recordEntry(PromptCategory.USER_PROMPT, message)
        }
        if (sys.isNotEmpty()) {
            promptHistoryManager.recordEntry(PromptCategory.SYSTEM_PROMPT, sys)
        }

        _inputText.value = ""
        _pendingImages.value = emptyList()

        val activeModel = sessionModelOverride.value ?: currentModel.value
        val config = baiAgent.currentSessionGenerationConfig.value
        val providerLabel = securePrefs.getAiProvider().displayName
        val startMs = System.currentTimeMillis()

        viewModelScope.launch {
            try {
                val resultState = baiAgent.sendMessage(
                    userMessage = resolvedMessage,
                    imageAttachments = images.ifEmpty { null }
                )
                val elapsed = System.currentTimeMillis() - startMs
                val assistantReply = resultState.messages
                    .lastOrNull { it.role == MessageRole.ASSISTANT }
                    ?.content.orEmpty()
                if (assistantReply.isNotBlank()) {
                    _runHistory.update {
                        (listOf(
                            PromptRunRecord(
                                providerName = providerLabel,
                                modelId = activeModel,
                                systemPrompt = resolvedSys,
                                userPrompt = resolvedMessage,
                                output = assistantReply,
                                latencyMs = elapsed,
                                config = config
                            )
                        ) + it).take(20)
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // BaiAgent.sendMessage() has its own try-catch that resets
                // isLoading. This outer catch handles truly unexpected errors
                // (e.g. serialization bugs) so the user sees feedback.
                Log.e(TAG, "sendMessage failed", e)
                _imageError.value = "Failed to send: ${e.message?.take(80) ?: "unknown error"}"
            }
        }
    }

    private val retryInFlight = AtomicBoolean(false)

    fun retryLastMessage() {
        if (!retryInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                baiAgent.retryLastMessage()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "retryLastMessage failed", e)
                _imageError.value = "Retry failed: ${e.message?.take(80) ?: "unknown error"}"
            } finally {
                retryInFlight.set(false)
            }
        }
    }

    fun approveAction(approvalId: String? = null) {
        handleApprovalDecision(approvalId, approved = true)
    }

    fun rejectAction(approvalId: String? = null) {
        handleApprovalDecision(approvalId, approved = false)
    }

    private fun handleApprovalDecision(approvalId: String?, approved: Boolean) {
        val targetApprovalId = approvalId ?: conversationState.value.pendingApproval?.id ?: return
        if (!approvalDecisionInFlight.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                baiAgent.continueAfterApproval(targetApprovalId, approved = approved)
            } finally {
                approvalDecisionInFlight.set(false)
            }
        }
    }

    fun clearConversation() {
        _pendingImages.value = emptyList()
        baiAgent.clearConversation()
    }

    fun startNewSession(deviceName: String? = null) {
        _pendingImages.value = emptyList()
        baiAgent.startNewSession(deviceName)
    }

    val sessionHistory: StateFlow<List<ChatSessionSummary>> =
        baiAgent.getSessions()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun loadSession(sessionId: String) {
        viewModelScope.launch {
            baiAgent.loadSession(sessionId)
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            baiAgent.deleteSession(sessionId)
        }
    }

    fun deleteSessions(sessionIds: Collection<String>) {
        if (sessionIds.isEmpty()) return
        viewModelScope.launch {
            val currentId = conversationState.value.sessionId
            sessionIds.forEach { id ->
                baiAgent.deleteSession(id)
            }
            if (currentId in sessionIds) {
                baiAgent.startNewSession()
            }
        }
    }
}
