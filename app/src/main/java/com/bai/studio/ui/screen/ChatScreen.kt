package com.bai.studio.ui.screen

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.bai.studio.R
import com.bai.studio.ai.OpenAiApiPreset
import com.bai.studio.data.PromptCategory
import com.bai.studio.data.PromptCodeBlockExtractor
import com.bai.studio.data.PromptHistoryEntry
import com.bai.studio.data.PromptVariableEngine
import com.bai.studio.data.database.ChatSessionSummary
import com.bai.studio.domain.model.*
import com.bai.studio.ui.components.PromptAbCompareDialog
import com.bai.studio.ui.components.PromptAutoCompleteTextField
import com.bai.studio.ui.components.PromptFullScreenEditorDialog
import com.bai.studio.ui.components.PromptLibraryDialog
import com.bai.studio.ui.components.PromptOutputActionBar
import com.bai.studio.ui.components.PromptParametersBar
import com.bai.studio.ui.components.PromptVariableStrip
import com.bai.studio.ui.components.shareMarkdownIntent
import com.bai.studio.ui.components.ApprovalDialog
import com.bai.studio.ui.components.ResizableTextAnswerBox
import com.bai.studio.ui.components.TextAnswerResizeAndFullscreenIcons
import com.bai.studio.ui.components.rememberResizableTextState
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.bai.studio.ui.theme.*
import com.bai.studio.ui.viewmodel.ChatViewModel
import com.bai.studio.voice.SpeechState
import com.bai.studio.voice.TtsState
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel = hiltViewModel(),
    onNavigateToAudit: () -> Unit
) {
    val conversationState by viewModel.conversationState.collectAsState()
    val inputText by viewModel.inputText.collectAsState()
    val pendingImages by viewModel.pendingImages.collectAsState()
    val isProcessingImage by viewModel.isProcessingImage.collectAsState()
    val imageError by viewModel.imageError.collectAsState()
    val sessionHistory by viewModel.sessionHistory.collectAsState()
    val currentModel by viewModel.currentModel.collectAsState()
    val sessionModelOverride by viewModel.sessionModelOverride.collectAsState()
    val currentApiBaseUrl by viewModel.currentApiBaseUrl.collectAsState()
    val promptHistory by viewModel.promptHistory.collectAsState()
    val savedTemplates by viewModel.savedTemplates.collectAsState()
    val systemPromptOverride by viewModel.systemPromptOverride.collectAsState()
    val generationConfig by viewModel.generationConfig.collectAsState()
    val variableValues by viewModel.variableValues.collectAsState()
    val runHistory by viewModel.runHistory.collectAsState()
    val canUndo by viewModel.canUndo.collectAsState()
    val canRedo by viewModel.canRedo.collectAsState()
    val slashStatusMessage by viewModel.slashStatusMessage.collectAsState()
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var showHistoryDrawer by remember { mutableStateOf(false) }
    var showAttachMenu by remember { mutableStateOf(false) }
    var showModelConfigDialog by remember { mutableStateOf(false) }
    var showPromptStudio by remember { mutableStateOf(false) }
    var showPromptLibraryDialog by remember { mutableStateOf(false) }
    var showCompareDialog by remember { mutableStateOf(false) }
    var expandTarget by remember { mutableStateOf<String?>(null) }

    val extractedVars = remember(systemPromptOverride, inputText) {
        PromptVariableEngine.extractVariables(systemPromptOverride, inputText)
    }
    val latestAssistantOutput = remember(conversationState.messages) {
        conversationState.messages.lastOrNull { it.role == MessageRole.ASSISTANT }?.content.orEmpty()
    }

    LaunchedEffect(slashStatusMessage) {
        slashStatusMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearSlashStatusMessage()
        }
    }

    // Show snackbar when image processing fails
    LaunchedEffect(imageError) {
        imageError?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearImageError()
        }
    }

    // Photo picker launcher
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        uri?.let { viewModel.addImage(it) }
    }

    // Multi-photo picker launcher
    val multiPhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 4)
    ) { uris: List<Uri> ->
        uris.forEach { viewModel.addImage(it) }
    }

    // Camera capture: create a temp file URI for the camera to write to.
    // Use rememberSaveable so the URI survives activity recreation (Android
    // may kill the activity while the camera app is in the foreground).
    val context = LocalContext.current
    var cameraImageUriString by rememberSaveable { mutableStateOf<String?>(null) }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = cameraImageUriString?.let { Uri.parse(it) }
        if (success && uri != null) {
            viewModel.addImage(uri)
        } else if (uri != null) {
            // Some camera apps return false even when the photo was saved.
            // Check if the file actually exists before giving up.
            val exists = try {
                context.contentResolver.openInputStream(uri)?.use { it.available() > 0 } == true
            } catch (_: Exception) { false }
            if (exists) viewModel.addImage(uri)
        }
    }

    val videoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CaptureVideo()
    ) { success ->
        val uri = cameraImageUriString?.let { Uri.parse(it) }
        if (success && uri != null) {
            viewModel.addImage(uri)
        }
    }

    // Camera permission launcher
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val uri = createCameraCaptureUri(context)
            cameraImageUriString = uri.toString()
            cameraLauncher.launch(uri)
        }
    }

    val videoPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val uri = createCameraCaptureUri(context, video = true)
            cameraImageUriString = uri.toString()
            videoLauncher.launch(uri)
        }
    }

    // TTS state
    val ttsState by viewModel.ttsState.collectAsState()

    // Voice input state
    val voiceState by viewModel.voiceState.collectAsState()
    val voicePartialResult by viewModel.voicePartialResult.collectAsState()
    val voiceError by viewModel.voiceError.collectAsState()
    var hasMicPermission by remember { mutableStateOf(false) }
    // Microphone permission launcher
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasMicPermission = isGranted
        if (isGranted) {
            viewModel.startVoiceInput()
        }
    }

    // Auto-scroll to bottom when new messages arrive
    LaunchedEffect(conversationState.messages.size) {
        if (conversationState.messages.isNotEmpty()) {
            listState.animateScrollToItem(conversationState.messages.size - 1)
        }
    }

    // Show approval dialog if pending
    conversationState.pendingApproval?.let { approval ->
        ApprovalDialog(
            approval = approval,
            onApprove = { viewModel.approveAction() },
            onReject = { viewModel.rejectAction() }
        )
    }

    // Delete confirmation dialog
    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            icon = {
                Icon(
                    Icons.Default.DeleteSweep,
                    contentDescription = null,
                    tint = RiskHigh
                )
            },
            title = { Text("Clear Chat") },
            text = { Text("Delete this conversation? This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        viewModel.clearConversation()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = RiskHigh)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Chat history bottom sheet
    if (showHistoryDrawer) {
        ChatHistorySheet(
            sessions = sessionHistory,
            currentSessionId = conversationState.sessionId,
            onSelectSession = { sessionId ->
                showHistoryDrawer = false
                viewModel.loadSession(sessionId)
            },
            onDeleteSession = { sessionId ->
                viewModel.deleteSession(sessionId)
            },
            onDeleteSessions = { sessionIds ->
                viewModel.deleteSessions(sessionIds)
            },
            onNewThread = {
                showHistoryDrawer = false
                viewModel.startNewSession()
            },
            onDismiss = { showHistoryDrawer = false }
        )
    }

    // AI Endpoint & Model Dialog
    if (showModelConfigDialog) {
        var tempUrl by remember(currentApiBaseUrl) { mutableStateOf(currentApiBaseUrl) }
        var tempModel by remember(currentModel, sessionModelOverride) {
            mutableStateOf(sessionModelOverride ?: currentModel)
        }
        var useSettingsDefault by remember(sessionModelOverride) {
            mutableStateOf(sessionModelOverride == null)
        }

        AlertDialog(
            onDismissRequest = { showModelConfigDialog = false },
            title = {
                Text("AI Endpoint & Model", fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = tempUrl,
                        onValueChange = { tempUrl = it },
                        label = { Text("API Base URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        (OpenAiApiPreset.LOCAL_PRESETS + OpenAiApiPreset.REMOTE_PRESETS).forEach { preset ->
                            SuggestionChip(
                                onClick = {
                                    tempUrl = preset.baseUrl
                                    if (preset.defaultModel.isNotBlank()) {
                                        tempModel = preset.defaultModel
                                        useSettingsDefault = false
                                    }
                                },
                                label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = tempModel,
                        onValueChange = {
                            tempModel = it
                            useSettingsDefault = false
                        },
                        label = { Text("Model ID (blank = auto for local)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!useSettingsDefault) {
                        TextButton(
                            onClick = {
                                useSettingsDefault = true
                                tempModel = currentModel
                            },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text("Reset to Settings Default ($currentModel)")
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        viewModel.setApiBaseUrl(tempUrl)
                        viewModel.setModel(tempModel)
                        viewModel.setSessionModelOverride(null)
                        showModelConfigDialog = false
                    }) {
                        Text("Save Default")
                    }
                    TextButton(onClick = {
                        viewModel.setApiBaseUrl(tempUrl)
                        viewModel.setSessionModelOverride(if (useSettingsDefault) null else tempModel)
                        showModelConfigDialog = false
                    }) {
                        Text("This Chat", color = BaiPrimary, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showModelConfigDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (expandTarget != null) {
        val isSys = expandTarget == "system"
        PromptFullScreenEditorDialog(
            title = if (isSys) "Edit Session System Directive" else "Edit Message / Prompt",
            initialValue = if (isSys) systemPromptOverride else inputText,
            onDismiss = { expandTarget = null },
            onConfirm = { updated ->
                if (isSys) {
                    viewModel.updateSystemPromptOverride(updated, recordUndo = true)
                } else {
                    viewModel.updateInput(updated, recordUndo = true)
                }
                expandTarget = null
            }
        )
    }

    if (showPromptLibraryDialog) {
        PromptLibraryDialog(
            templates = savedTemplates,
            history = promptHistory,
            onApplyTemplate = viewModel::applyTemplate,
            onTogglePinTemplate = viewModel::togglePinTemplate,
            onDeleteTemplate = viewModel::deleteTemplate,
            onSaveCurrentTemplate = viewModel::saveCurrentAsTemplate,
            onExportTemplatesJson = viewModel::exportTemplatesJson,
            onImportTemplatesJson = viewModel::importTemplatesJson,
            onPickHistory = { cat, text ->
                if (cat == PromptCategory.SYSTEM_PROMPT) {
                    viewModel.updateSystemPromptOverride(text, recordUndo = true)
                } else {
                    viewModel.updateInput(text, recordUndo = true)
                }
            },
            onDeleteHistory = viewModel::removePromptHistory,
            onDismiss = { showPromptLibraryDialog = false }
        )
    }

    if (showCompareDialog) {
        PromptAbCompareDialog(
            runs = runHistory,
            onDismiss = { showCompareDialog = false }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = {
                        if (conversationState.messages.isNotEmpty()) {
                            showDeleteConfirmation = true
                        }
                    }) {
                        Icon(
                            Icons.Default.DeleteSweep,
                            contentDescription = "Clear Chat",
                            tint = if (conversationState.messages.isNotEmpty())
                                MaterialTheme.colorScheme.onSurfaceVariant
                            else
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                        )
                    }
                },
                title = {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showModelConfigDialog = true }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val activeModel = (sessionModelOverride ?: currentModel).substringAfter("/")
                            Text(
                                text = if (sessionModelOverride != null) "* $activeModel" else activeModel,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Icon(
                                Icons.Default.ArrowDropDown,
                                contentDescription = "Switch Model / URL",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = currentApiBaseUrl.replace("https://", "").replace("http://", "").trimEnd('/'),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showPromptStudio = !showPromptStudio }) {
                        Icon(
                            Icons.Default.AutoFixHigh,
                            contentDescription = "Prompt Engineering Studio",
                            tint = if (showPromptStudio) BaiPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { showPromptLibraryDialog = true }) {
                        Icon(
                            Icons.Default.ManageHistory,
                            contentDescription = "Prompt Library",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { showHistoryDrawer = true }) {
                        Icon(
                            Icons.Default.History,
                            contentDescription = "Chat History",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = onNavigateToAudit) {
                        Icon(
                            Icons.Default.Receipt,
                            contentDescription = "Audit Log",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { viewModel.startNewSession() }) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "New Chat",
                            tint = BaiPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            Column {
                AnimatedVisibility(visible = showPromptStudio) {
                    val techniqueChips = remember {
                        listOf(
                            "CoT" to "\n\nThink step-by-step and verify constraints before answering.",
                            "JSON" to "\n\nRespond strictly in valid JSON.",
                            "Sub-GHz" to "Forge a Sub-GHz OOK/ASK signal for:",
                            "BadUSB" to "Write a safe, commented BadUSB DuckyScript for:",
                            "Bruce CLI" to "Run Bruce CLI diagnostics and summarize:",
                            "Red-Team" to "Evaluate attack surface and edge cases for:"
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        tonalElevation = 4.dp
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "PROMPT STUDIO",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = BaiPrimary
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    val estTokens = (inputText.length + systemPromptOverride.length + 3) / 4
                                    Text(
                                        text = "~$estTokens est. tok · ${inputText.length}/${systemPromptOverride.length}",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    IconButton(
                                        onClick = viewModel::undoPrompt,
                                        enabled = canUndo,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.Undo,
                                            contentDescription = "Undo",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = viewModel::redoPrompt,
                                        enabled = canRedo,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.Redo,
                                            contentDescription = "Redo",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            PromptParametersBar(
                                config = generationConfig,
                                onConfigChange = viewModel::updateGenerationConfig
                            )

                            PromptAutoCompleteTextField(
                                value = systemPromptOverride,
                                onValueChange = { viewModel.updateSystemPromptOverride(it) },
                                historyEntries = promptHistory[PromptCategory.SYSTEM_PROMPT].orEmpty(),
                                onRemoveHistoryEntry = {
                                    viewModel.removePromptHistory(PromptCategory.SYSTEM_PROMPT, it)
                                },
                                onAppendSuggestion = { snippet ->
                                    val cur = systemPromptOverride
                                    viewModel.updateSystemPromptOverride(
                                        if (cur.isBlank()) snippet else "$cur\n$snippet",
                                        recordUndo = true
                                    )
                                },
                                onExpandClick = { expandTarget = "system" },
                                extraBuiltIns = listOf(
                                    "You are a hardware RF & Bruce firmware specialist. Be concise and exact.",
                                    "Output strictly valid JSON without markdown fences."
                                ),
                                label = { Text("Session System Directive (role=system)", fontSize = 11.sp) },
                                minLines = 1,
                                maxLines = 3,
                                showSuggestionsBelow = true
                            )

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                techniqueChips.forEach { (label, snippet) ->
                                    AssistChip(
                                        onClick = {
                                            val updated = if (inputText.isBlank()) snippet.trimStart() else "$inputText$snippet"
                                            viewModel.updateInput(updated, recordUndo = true)
                                        },
                                        label = { Text(label, fontSize = 11.sp) }
                                    )
                                }
                            }

                            PromptVariableStrip(
                                variables = extractedVars,
                                values = variableValues,
                                onValueChange = viewModel::updateVariableValue
                            )

                            PromptOutputActionBar(
                                outputText = latestAssistantOutput,
                                canChain = latestAssistantOutput.isNotBlank() && !conversationState.isLoading,
                                runCount = runHistory.size,
                                onCopyAll = {
                                    clipboard.setText(AnnotatedString(latestAssistantOutput))
                                    Toast.makeText(context, "Copied latest response", Toast.LENGTH_SHORT).show()
                                },
                                onCopyCode = {
                                    PromptCodeBlockExtractor.extractFirstCodeBlock(latestAssistantOutput)?.let {
                                        clipboard.setText(AnnotatedString(it))
                                        Toast.makeText(context, "Copied code block", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onChainToInput = viewModel::chainLatestOutputToInput,
                                onSaveAsTemplate = { showPromptLibraryDialog = true },
                                onShareMarkdown = {
                                    val latest = runHistory.firstOrNull()
                                    val md = if (latest != null) {
                                        PromptCodeBlockExtractor.formatMarkdownExport(latest)
                                    } else {
                                        latestAssistantOutput
                                    }
                                    shareMarkdownIntent(context, "BAI-Studio Prompt Run", md)
                                },
                                onOpenCompare = { showCompareDialog = true }
                            )
                        }
                    }
                }
                if (!showPromptStudio && extractedVars.isNotEmpty()) {
                    Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                        PromptVariableStrip(
                            variables = extractedVars,
                            values = variableValues,
                            onValueChange = viewModel::updateVariableValue
                        )
                    }
                }
                ChatInputBar(
                    value = inputText,
                    onValueChange = { viewModel.updateInput(it) },
                    onAppendSuggestion = viewModel::appendInput,
                    onExpandEditor = { expandTarget = "user" },
                    onSend = { viewModel.sendMessage() },
                    promptHistoryEntries = promptHistory[PromptCategory.USER_PROMPT].orEmpty(),
                    onRemovePromptHistory = { viewModel.removePromptHistory(PromptCategory.USER_PROMPT, it) },
                    onAttachImage = { showAttachMenu = true },
                    showAttachMenu = showAttachMenu,
                    onDismissAttachMenu = { showAttachMenu = false },
                    onPickFromGallery = {
                        showAttachMenu = false
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onTakePhoto = {
                        showAttachMenu = false
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                    onRecordVideo = {
                        showAttachMenu = false
                        videoPermissionLauncher.launch(Manifest.permission.CAMERA)
                    },
                    onVoiceInput = {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onStopVoice = { viewModel.stopVoiceInput() },
                    pendingImages = pendingImages,
                    onRemoveImage = { viewModel.removeImage(it) },
                    isLoading = conversationState.isLoading,
                    isProcessingImage = isProcessingImage,
                    voiceState = voiceState,
                    voicePartialResult = voicePartialResult,
                    enabled = !conversationState.isLoading && conversationState.pendingApproval == null
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (conversationState.messages.isEmpty()) {
                EmptyChat(onSuggestionClick = { suggestion ->
                    viewModel.updateInput(suggestion)
                    viewModel.sendMessage()
                })
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val lastIndex = conversationState.messages.lastIndex
                    itemsIndexed(
                        items = conversationState.messages,
                        key = { _, message -> message.id }
                    ) { index, message ->
                        val isLastMessage = index == lastIndex
                        ChatMessageItem(
                            message = message,
                            ttsState = ttsState,
                            onSpeak = { viewModel.speakText(it) },
                            onStopSpeaking = { viewModel.stopSpeaking() },
                            showRetry = isLastMessage && !conversationState.isLoading &&
                                    conversationState.error != null,
                            onRetry = { viewModel.retryLastMessage() }
                        )
                    }

                    if (conversationState.isLoading) {
                        item {
                            LoadingIndicator(progress = conversationState.progress)
                        }
                    }
                }
            }

            // Show error via SnackbarHost with retry action
            LaunchedEffect(conversationState.error) {
                val error = conversationState.error ?: return@LaunchedEffect
                val result = snackbarHostState.showSnackbar(
                    message = error,
                    actionLabel = "Retry",
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) {
                    viewModel.retryLastMessage()
                }
            }
        }
    }
}

@Composable
private fun EmptyChat(onSuggestionClick: (String) -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Executive emblem badge — official BAI-Studio emblem
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(CircleShape)
                    .background(BaiPrimary.copy(alpha = 0.08f))
                    .border(BorderStroke(1.dp, BaiPrimary.copy(alpha = 0.25f)), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_bai_logo_foreground),
                    contentDescription = "BAI-Studio Emblem",
                    modifier = Modifier.size(60.dp)
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                "BAI-STUDIO",
                style = MaterialTheme.typography.labelLarge,
                letterSpacing = 3.sp,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Hardware Operations & Intelligence Platform",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )
            Spacer(modifier = Modifier.height(20.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SuggestionChip("List files on the SD card", onClick = onSuggestionClick)
                SuggestionChip("Forge a Sub-GHz signal", onClick = onSuggestionClick)
                SuggestionChip("Create a universal remote for my TV", onClick = onSuggestionClick)
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                "Voice and image input supported",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
        }
    }
}

@Composable
private fun SuggestionChip(text: String, onClick: (String) -> Unit) {
    Surface(
        onClick = { onClick(text) },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ChatMessageItem(
    message: ChatMessage,
    ttsState: TtsState = TtsState.Idle,
    onSpeak: ((String) -> Unit)? = null,
    onStopSpeaking: (() -> Unit)? = null,
    showRetry: Boolean = false,
    onRetry: (() -> Unit)? = null
) {
    val isUser = message.role == MessageRole.USER
    val isAssistant = message.role == MessageRole.ASSISTANT
    val isTool = message.role == MessageRole.TOOL
    val context = LocalContext.current
    val textState = rememberResizableTextState(message.id)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        if (!isUser) {
            if (isAssistant) {
                // BAI-Studio executive avatar badge
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(
                            brush = Brush.linearGradient(
                                colors = listOf(BaiPrimaryLight, BaiPrimaryDark)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "B",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.SansSerif,
                        color = Color.White
                    )
                }
            } else {
                // Tool avatar
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Terminal,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
        }

        Column(
            modifier = if (textState.isWidthExpanded) Modifier.fillMaxWidth() else Modifier.widthIn(max = 300.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(
                    topStart = if (isUser) 16.dp else 4.dp,
                    topEnd = if (isUser) 4.dp else 16.dp,
                    bottomStart = 16.dp,
                    bottomEnd = 16.dp
                ),
                color = when {
                    isUser -> BaiPrimary
                    isTool -> MaterialTheme.colorScheme.secondaryContainer
                    else -> MaterialTheme.colorScheme.surfaceVariant
                }
            ) {
                Column(
                    modifier = Modifier.padding(12.dp)
                ) {
                    // Show image attachments if present
                    if (!message.imageAttachments.isNullOrEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            message.imageAttachments.forEach { attachment ->
                                val attachData: Any = attachment.localUri
                                    ?: android.util.Base64.decode(attachment.base64Data, android.util.Base64.NO_WRAP)
                                AsyncImage(
                                    model = ImageRequest.Builder(context)
                                        .data(attachData)
                                        .crossfade(true)
                                        .build(),
                                    contentDescription = "Attached image",
                                    modifier = Modifier
                                        .size(80.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                    contentScale = ContentScale.Crop
                                )
                            }
                        }
                        if (message.content.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                    }

                    if (message.content.isNotEmpty()) {
                        ResizableTextAnswerBox(
                            text = message.content,
                            title = if (isUser) "Prompt" else "AI Answer",
                            state = textState,
                            textColor = if (isUser) Color.White else MaterialTheme.colorScheme.onSurface,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            handleTint = if (isUser) Color.White.copy(alpha = 0.4f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                            onSpeak = if (isAssistant && onSpeak != null) onSpeak else null
                        )
                    }

                    // Show tool calls
                    message.toolCalls?.forEach { toolCall ->
                        Spacer(modifier = Modifier.height(8.dp))
                        ToolCallDisplay(toolCall)
                    }

                    // Show tool results with execution details
                    message.toolResults?.forEach { toolResult ->
                        if (message.content.isNotEmpty() || !message.toolCalls.isNullOrEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        ToolResultDisplay(toolResult)
                    }
                }
            }

            // Status indicator
            if (message.status == MessageStatus.AWAITING_APPROVAL) {
                Text(
                    "Awaiting approval...",
                    style = MaterialTheme.typography.bodySmall,
                    color = RiskMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            // Action buttons row (copy + TTS) for messages with text content
            if ((isUser || isAssistant) && message.content.isNotBlank()) {
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as ClipboardManager
                val showTts = isAssistant && message.toolCalls.isNullOrEmpty() && onSpeak != null
                val isSpeaking = ttsState is TtsState.Speaking
                val isLoading = ttsState is TtsState.Loading
                Row(
                    modifier = Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                ) {
                    // Copy button
                    IconButton(
                        onClick = {
                            clipboard.setPrimaryClip(ClipData.newPlainText("message", message.content))
                            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy",
                            modifier = Modifier.size(14.dp),
                            tint = if (isUser) BaiPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                    // Resize & Fullscreen buttons
                    Spacer(modifier = Modifier.width(2.dp))
                    TextAnswerResizeAndFullscreenIcons(
                        state = textState,
                        tint = if (isUser) BaiPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                    // TTS button for assistant messages
                    if (showTts) {
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                if (isSpeaking) {
                                    onStopSpeaking?.invoke()
                                } else {
                                    onSpeak!!(message.content)
                                }
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = BaiPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = if (isSpeaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = if (isSpeaking) "Stop" else "Speak",
                                    modifier = Modifier.size(16.dp),
                                    tint = BaiPrimary
                                )
                            }
                        }
                    }
                }
            }

            // Retry button for failed responses
            if (showRetry && onRetry != null) {
                Surface(
                    onClick = onRetry,
                    modifier = Modifier.padding(top = 6.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = RiskHigh.copy(alpha = 0.12f),
                    border = BorderStroke(0.5.dp, RiskHigh.copy(alpha = 0.3f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = RiskHigh
                        )
                        Text(
                            "Retry",
                            style = MaterialTheme.typography.labelMedium,
                            color = RiskHigh
                        )
                    }
                }
            }
        }

        if (isUser) {
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.secondary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Person,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun ToolCallDisplay(toolCall: ToolCall) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f)
    ) {
        Column(
            modifier = Modifier.padding(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Terminal,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = BaiGold
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    "execute_command",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = BaiGold
                )
            }
        }
    }
}

@Composable
private fun LoadingIndicator(progress: AgentProgress?) {
    val label = progress?.detail ?: when (progress?.stage) {
        AgentProgressStage.MODEL_REQUEST -> "Contacting model..."
        AgentProgressStage.TOOL_PLANNED -> "Preparing tool execution..."
        AgentProgressStage.TOOL_EXECUTING -> "Sending command to CC1101..."
        AgentProgressStage.TOOL_COMPLETED -> "Command finished. Summarizing..."
        AgentProgressStage.WAITING_APPROVAL -> "Waiting for your approval..."
        null -> "Thinking..."
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(
                    brush = Brush.linearGradient(
                        colors = listOf(BaiPrimaryLight, BaiPrimaryDark)
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "B",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.SansSerif,
                color = Color.White
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        CircularProgressIndicator(
            modifier = Modifier.size(24.dp),
            color = BaiGold,
            strokeWidth = 2.dp
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private val toolResultJson = com.bai.studio.domain.model.BaiJson.default

@Composable
private fun ToolResultDisplay(toolResult: ToolResult) {
    val parsed = remember(toolResult.content, toolResult.success) {
        parseToolResult(toolResult)
    }

    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (parsed.success) {
            BaiGold.copy(alpha = 0.12f)
        } else {
            RiskHigh.copy(alpha = 0.14f)
        }
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (parsed.success) Icons.Default.CheckCircle else Icons.Default.Error,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = if (parsed.success) BaiGold else RiskHigh
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = parsed.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (parsed.success) BaiGold else RiskHigh
                )
            }

            if (parsed.detail.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = parsed.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3
                )
            }
        }
    }
}

private data class ParsedToolResult(
    val success: Boolean,
    val title: String,
    val detail: String
)

private fun parseToolResult(toolResult: ToolResult): ParsedToolResult {
    return runCatching {
        val root = toolResultJson.parseToJsonElement(toolResult.content).jsonObject
        val success = root["success"]?.jsonPrimitive?.booleanOrNull ?: toolResult.success
        val action = root["action"]?.jsonPrimitive?.contentOrNull
            ?.replace('_', ' ')
            ?.lowercase()
            ?.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            ?: if (success) "Command Executed" else "Command Failed"
        val error = root["error"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val data = root["data"]?.jsonObject
        val message = data?.get("message")?.jsonPrimitive?.contentOrNull
        val content = data?.get("content")?.jsonPrimitive?.contentOrNull
        val detail = when {
            error.isNotBlank() -> error
            !message.isNullOrBlank() -> message
            !content.isNullOrBlank() -> content.lineSequence().firstOrNull().orEmpty()
            else -> toolResult.content.take(120)
        }
        ParsedToolResult(
            success = success,
            title = action,
            detail = detail
        )
    }.getOrElse {
        ParsedToolResult(
            success = toolResult.success,
            title = if (toolResult.success) "Command Executed" else "Command Failed",
            detail = toolResult.content.take(120)
        )
    }
}

@Composable
private fun ChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onAppendSuggestion: (String) -> Unit,
    onExpandEditor: () -> Unit,
    onSend: () -> Unit,
    promptHistoryEntries: List<PromptHistoryEntry>,
    onRemovePromptHistory: (String) -> Unit,
    onAttachImage: () -> Unit,
    showAttachMenu: Boolean,
    onDismissAttachMenu: () -> Unit,
    onPickFromGallery: () -> Unit,
    onTakePhoto: () -> Unit,
    onRecordVideo: () -> Unit,
    onVoiceInput: () -> Unit,
    onStopVoice: () -> Unit,
    pendingImages: List<ImageAttachment>,
    onRemoveImage: (String) -> Unit,
    isLoading: Boolean,
    isProcessingImage: Boolean,
    voiceState: SpeechState,
    voicePartialResult: String,
    enabled: Boolean
) {
    val context = LocalContext.current
    val hasContent = value.isNotBlank() || pendingImages.isNotEmpty()
    val isListening = voiceState is SpeechState.Listening
    val isProcessingVoice = voiceState is SpeechState.Processing

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 8.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth()
        ) {
            // Voice listening indicator
            AnimatedVisibility(
                visible = isListening || isProcessingVoice,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                VoiceInputIndicator(
                    isListening = isListening,
                    partialResult = voicePartialResult,
                    onStop = onStopVoice
                )
            }

            // Image preview row
            AnimatedVisibility(
                visible = pendingImages.isNotEmpty(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    pendingImages.forEach { image ->
                        ImagePreviewChip(
                            image = image,
                            onRemove = { onRemoveImage(image.id) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Attachment button with menu
                Box {
                    IconButton(
                        onClick = onAttachImage,
                        enabled = enabled && !isProcessingImage && !isListening,
                        modifier = Modifier.size(40.dp)
                    ) {
                        if (isProcessingImage) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = BaiPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                Icons.Default.AddAPhoto,
                                contentDescription = "Attach image or take photo",
                                tint = BaiPrimary
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = showAttachMenu,
                        onDismissRequest = onDismissAttachMenu
                    ) {
                        DropdownMenuItem(
                            text = { Text("Choose from Gallery") },
                            onClick = onPickFromGallery,
                            leadingIcon = { Icon(Icons.Default.Image, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text("Take Photo") },
                            onClick = onTakePhoto,
                            leadingIcon = { Icon(Icons.Default.CameraAlt, contentDescription = null) }
                        )
                        DropdownMenuItem(
                            text = { Text("Record Video") },
                            onClick = onRecordVideo,
                            leadingIcon = { Icon(Icons.Default.Videocam, contentDescription = null) }
                        )
                    }
                }

                // Mic button: voice input
                IconButton(
                    onClick = {
                        if (isListening) {
                            onStopVoice()
                        } else {
                            onVoiceInput()
                        }
                    },
                    enabled = enabled && !isProcessingImage,
                    modifier = Modifier.size(40.dp)
                ) {
                    if (isProcessingVoice) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = BaiPrimary,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (isListening) "Stop listening" else "Voice input",
                            tint = BaiPrimary
                        )
                    }
                }

                PromptAutoCompleteTextField(
                    value = if (isListening && voicePartialResult.isNotBlank()) {
                        "$value $voicePartialResult".trim()
                    } else value,
                    onValueChange = onValueChange,
                    historyEntries = promptHistoryEntries,
                    onRemoveHistoryEntry = onRemovePromptHistory,
                    onAppendSuggestion = onAppendSuggestion,
                    onExpandClick = onExpandEditor,
                    showSlashHints = true,
                    extraBuiltIns = listOf(
                        "List files on the SD card",
                        "Forge a Sub-GHz signal at 433.92 MHz",
                        "Create a universal IR remote payload",
                        "Run Bruce CLI diagnostics and summarize"
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp),
                    placeholder = {
                        Text(
                            text = when {
                                isListening -> "Listening..."
                                pendingImages.isNotEmpty() -> "Add a message..."
                                else -> "Command or /slash command..."
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    enabled = enabled && !isListening,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (hasContent) onSend() }),
                    shape = RoundedCornerShape(24.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BaiPrimary,
                        cursorColor = BaiPrimary
                    ),
                    maxLines = 5,
                    showSuggestionsBelow = false
                )

                Spacer(modifier = Modifier.width(4.dp))

                FilledIconButton(
                    onClick = onSend,
                    enabled = enabled && hasContent && !isListening,
                    modifier = Modifier.size(40.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = BaiPrimary
                    )
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceInputIndicator(
    isListening: Boolean,
    partialResult: String,
    onStop: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = BaiPrimary.copy(alpha = 0.1f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Animated mic icon
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(BaiPrimary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Mic,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (isListening) "Listening..." else "Processing...",
                    style = MaterialTheme.typography.labelMedium,
                    color = BaiPrimary
                )
                if (partialResult.isNotBlank()) {
                    Text(
                        partialResult,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                        maxLines = 2
                    )
                }
            }

            IconButton(onClick = onStop) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Cancel",
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
        }
    }
}

@Composable
private fun ImagePreviewChip(
    image: ImageAttachment,
    onRemove: () -> Unit
) {
    val context = LocalContext.current

    Box(
        modifier = Modifier.size(64.dp)
    ) {
        // Use localUri if available (current session), otherwise decode base64 (restored session)
        val imageData: Any = image.localUri
            ?: android.util.Base64.decode(image.base64Data, android.util.Base64.NO_WRAP)
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(imageData)
                .crossfade(true)
                .build(),
            contentDescription = "Attached image",
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop
        )

        // Remove button
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 4.dp, y = (-4).dp)
                .size(20.dp)
                .clickable { onRemove() },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.error
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = "Remove image",
                modifier = Modifier
                    .padding(2.dp)
                    .size(16.dp),
                tint = Color.White
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ChatHistorySheet(
    sessions: List<ChatSessionSummary>,
    currentSessionId: String,
    onSelectSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onDeleteSessions: (Collection<String>) -> Unit,
    onNewThread: () -> Unit,
    onDismiss: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()) }
    var sessionToDelete by remember { mutableStateOf<String?>(null) }
    var isSelectionMode by remember { mutableStateOf(false) }
    var selectedSessionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingBulkDeleteAll by remember { mutableStateOf<Boolean?>(null) }

    // Confirm delete for a history item
    sessionToDelete?.let { id ->
        AlertDialog(
            onDismissRequest = { sessionToDelete = null },
            title = { Text("Delete Chat") },
            text = { Text("Delete this conversation from history?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteSession(id)
                        sessionToDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = RiskHigh)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { sessionToDelete = null }) { Text("Cancel") }
            }
        )
    }

    pendingBulkDeleteAll?.let { deleteAll ->
        val count = if (deleteAll) sessions.size else selectedSessionIds.size
        AlertDialog(
            onDismissRequest = { pendingBulkDeleteAll = null },
            title = { Text(if (deleteAll) "Clear Chat History" else "Delete Selected Chats") },
            text = {
                Text(
                    if (deleteAll) {
                        "Delete all $count saved conversation${if (count == 1) "" else "s"}?"
                    } else {
                        "Delete $count selected conversation${if (count == 1) "" else "s"}?"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val targets = if (deleteAll) sessions.map { it.sessionId } else selectedSessionIds.toList()
                        onDeleteSessions(targets)
                        selectedSessionIds = emptySet()
                        isSelectionMode = false
                        pendingBulkDeleteAll = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = RiskHigh)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingBulkDeleteAll = null }) { Text("Cancel") }
            }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (isSelectionMode) "${selectedSessionIds.size} selected" else "Chat History",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (sessions.isNotEmpty()) {
                        if (isSelectionMode) {
                            TextButton(onClick = { selectedSessionIds = sessions.map { it.sessionId }.toSet() }) {
                                Text("All (${sessions.size})")
                            }
                            TextButton(
                                onClick = { pendingBulkDeleteAll = false },
                                enabled = selectedSessionIds.isNotEmpty(),
                                colors = ButtonDefaults.textButtonColors(contentColor = RiskHigh)
                            ) {
                                Text("Delete (${selectedSessionIds.size})")
                            }
                            TextButton(onClick = {
                                isSelectionMode = false
                                selectedSessionIds = emptySet()
                            }) {
                                Text("Cancel")
                            }
                        } else {
                            TextButton(onClick = { isSelectionMode = true }) {
                                Text("Select")
                            }
                            IconButton(onClick = { pendingBulkDeleteAll = true }) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = "Clear all chats", tint = RiskHigh)
                            }
                            Button(
                                onClick = onNewThread,
                                colors = ButtonDefaults.buttonColors(containerColor = BaiAccent)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("New Chat")
                            }
                        }
                    } else {
                        Button(
                            onClick = onNewThread,
                            colors = ButtonDefaults.buttonColors(containerColor = BaiAccent)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("New Chat")
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (sessions.isEmpty()) {
                Text(
                    "No saved conversations yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 400.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(sessions, key = { it.sessionId }) { session ->
                        val isCurrent = session.sessionId == currentSessionId
                        val isSelected = session.sessionId in selectedSessionIds
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = {
                                        if (isSelectionMode) {
                                            selectedSessionIds = if (isSelected) selectedSessionIds - session.sessionId else selectedSessionIds + session.sessionId
                                        } else {
                                            onSelectSession(session.sessionId)
                                        }
                                    },
                                    onLongClick = {
                                        isSelectionMode = true
                                        selectedSessionIds = if (isSelected) selectedSessionIds - session.sessionId else selectedSessionIds + session.sessionId
                                    }
                                ),
                            shape = RoundedCornerShape(12.dp),
                            color = when {
                                isSelected -> BaiPrimary.copy(alpha = 0.16f)
                                isCurrent -> BaiAccent.copy(alpha = 0.15f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            },
                            border = when {
                                isSelected -> BorderStroke(2.dp, BaiPrimary)
                                isCurrent -> BorderStroke(1.dp, BaiAccent)
                                else -> null
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isSelectionMode) {
                                    Checkbox(
                                        checked = isSelected,
                                        onCheckedChange = {
                                            selectedSessionIds = if (isSelected) selectedSessionIds - session.sessionId else selectedSessionIds + session.sessionId
                                        },
                                        colors = CheckboxDefaults.colors(checkedColor = BaiPrimary)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                Icon(
                                    Icons.AutoMirrored.Filled.Chat,
                                    contentDescription = null,
                                    tint = if (isCurrent) BaiAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = dateFormat.format(Date(session.lastTimestamp)),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal
                                    )
                                    Text(
                                        text = "${session.messageCount} messages",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (isCurrent) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = BaiAccent
                                    ) {
                                        Text(
                                            "Active",
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White
                                        )
                                    }
                                }
                                if (!isCurrent) {
                                    IconButton(
                                        onClick = { sessionToDelete = session.sessionId },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Delete",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

/**
 * Create a temporary file URI via FileProvider for camera capture.
 */
private fun createCameraCaptureUri(context: android.content.Context, video: Boolean = false): Uri {
    val cacheDir = java.io.File(context.cacheDir, "camera").also { it.mkdirs() }
    // Clean up old capture files (> 1 hour) to prevent cache bloat
    val cutoff = System.currentTimeMillis() - 3_600_000L
    cacheDir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }

    val ext = if (video) "mp4" else "jpg"
    val file = java.io.File(cacheDir, "capture_${System.currentTimeMillis()}.$ext")
    return androidx.core.content.FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file
    )
}
