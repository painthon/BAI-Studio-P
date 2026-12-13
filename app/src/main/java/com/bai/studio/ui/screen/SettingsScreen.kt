package com.bai.studio.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bai.studio.ai.AIProviderType
import com.bai.studio.ai.OpenAiApiPreset
import com.bai.studio.data.ModelInfo
import com.bai.studio.data.SettingsStore
import com.bai.studio.domain.model.Permission
import com.bai.studio.ui.designsystem.BaiCardVariant
import com.bai.studio.ui.designsystem.BaiSurfaceCard
import com.bai.studio.ui.theme.BaiReadingScale
import com.bai.studio.ui.theme.BaiThemePreset
import com.bai.studio.ui.theme.BaiUiMode
import com.bai.studio.ui.viewmodel.SettingsState
import com.bai.studio.ui.viewmodel.SettingsViewModel
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val availableModels by viewModel.availableModels.collectAsStateWithLifecycle()
    val isRefreshingModels by viewModel.isRefreshingModels.collectAsStateWithLifecycle()

    var showPathDialog by rememberSaveable { mutableStateOf(false) }
    var showClearKeyDialog by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
    ) {
        TopAppBar(
            title = { Text("Settings", fontWeight = FontWeight.Bold) },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "ai_backend") {
                AiBackendSettingsSection(
                    state = state,
                    availableModels = availableModels,
                    isRefreshingModels = isRefreshingModels,
                    onSelectProvider = viewModel::setAiProvider,
                    onApplyPreset = viewModel::applyPreset,
                    onLocalEndpointChange = viewModel::setLocalEndpoint,
                    onLocalModelChange = viewModel::setLocalModel,
                    onOpenAiBaseUrlChange = viewModel::setOpenAiBaseUrl,
                    onOpenAiModelChange = viewModel::setOpenAiModel,
                    onOpenAiApiKeyChange = viewModel::setOpenAiApiKey,
                    onRequestClearKey = { showClearKeyDialog = true },
                    onTestEndpoint = viewModel::testAndDiscoverModels,
                    onResetUsage = viewModel::resetUsageMetrics
                )
            }

            item(key = "agent_controls") {
                AgentControlsSection(
                    state = state,
                    onAiMaxIterationsChange = viewModel::setAiMaxIterations,
                    onAutoApproveMediumChange = viewModel::setAutoApproveMedium,
                    onAutoApproveHighChange = viewModel::setAutoApproveHigh
                )
            }

            item(key = "hardware_permissions") {
                HardwareAndPermissionsSection(
                    state = state,
                    onAutoConnectChange = viewModel::setAutoConnect,
                    onExternalNrf24Change = viewModel::setExternalNrf24Enabled,
                    onEditProjectPath = { showPathDialog = true },
                    onGrantProjectScope = viewModel::grantProjectPermission,
                    onRevokePermission = viewModel::revokePermission,
                    onRevokeAll = viewModel::revokeAllPermissions
                )
            }

            item(key = "security_appearance") {
                SecurityAndAppearanceSection(
                    state = state,
                    onBiometricLockChange = viewModel::setBiometricLockEnabled,
                    onAllowScreenshotsChange = viewModel::setAllowScreenshots,
                    onDarkModeChange = viewModel::setDarkMode,
                    onThemePresetChange = viewModel::setThemePreset,
                    onUiModeChange = viewModel::setUiMode,
                    onReadingScaleChange = viewModel::setReadingScale,
                    onHapticFeedbackChange = viewModel::setHapticFeedback,
                    onTtsEnabledChange = viewModel::setTtsEnabled,
                    onTtsAutoSpeakChange = viewModel::setTtsAutoSpeak,
                    onAuditRetentionChange = viewModel::setAuditRetentionDays
                )
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showPathDialog) {
        var tempPath by remember(state.defaultProjectPath) { mutableStateOf(state.defaultProjectPath) }
        AlertDialog(
            onDismissRequest = { showPathDialog = false },
            title = { Text("Default Device Path") },
            text = {
                OutlinedTextField(
                    value = tempPath,
                    onValueChange = { tempPath = it },
                    label = { Text("SD Card Path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setDefaultProjectPath(tempPath)
                    showPathDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showPathDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showClearKeyDialog) {
        AlertDialog(
            onDismissRequest = { showClearKeyDialog = false },
            title = { Text("Clear Stored API Key?") },
            text = { Text("This immediately wipes the encrypted API key from device storage.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearApiKeys()
                        showClearKeyDialog = false
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text("Wipe Key") }
            },
            dismissButton = {
                TextButton(onClick = { showClearKeyDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiBackendSettingsSection(
    state: SettingsState,
    availableModels: List<ModelInfo>,
    isRefreshingModels: Boolean,
    onSelectProvider: (AIProviderType) -> Unit,
    onApplyPreset: (OpenAiApiPreset) -> Unit,
    onLocalEndpointChange: (String) -> Unit,
    onLocalModelChange: (String) -> Unit,
    onOpenAiBaseUrlChange: (String) -> Unit,
    onOpenAiModelChange: (String) -> Unit,
    onOpenAiApiKeyChange: (String) -> Unit,
    onRequestClearKey: () -> Unit,
    onTestEndpoint: () -> Unit,
    onResetUsage: () -> Unit
) {
    var apiKeyVisible by rememberSaveable { mutableStateOf(false) }
    var modelDropdownExpanded by remember { mutableStateOf(false) }

    SettingsSectionHeader(title = "AI Engine", icon = Icons.Default.AutoAwesome)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Backend Mode",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AIProviderType.entries.forEach { provider ->
                    FilterChip(
                        selected = state.selectedProvider == provider,
                        onClick = { onSelectProvider(provider) },
                        label = { Text(provider.displayName) },
                        leadingIcon = if (state.selectedProvider == provider) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Quick Presets
            val presets = if (state.selectedProvider == AIProviderType.LOCAL) {
                OpenAiApiPreset.LOCAL_PRESETS
            } else {
                OpenAiApiPreset.REMOTE_PRESETS
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { preset ->
                    SuggestionChip(
                        onClick = { onApplyPreset(preset) },
                        label = { Text(preset.label, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }

            if (state.selectedProvider == AIProviderType.LOCAL) {
                OutlinedTextField(
                    value = state.localEndpoint,
                    onValueChange = onLocalEndpointChange,
                    label = { Text("Local Server Base URL") },
                    placeholder = { Text("http://127.0.0.1:8000/v1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                ModelPickerField(
                    label = "Local Model ID (blank = auto-detect)",
                    value = state.localModel,
                    onValueChange = onLocalModelChange,
                    availableModels = availableModels,
                    expanded = modelDropdownExpanded,
                    onExpandedChange = { modelDropdownExpanded = it }
                )
            } else {
                OutlinedTextField(
                    value = state.openAiBaseUrl,
                    onValueChange = onOpenAiBaseUrlChange,
                    label = { Text("OpenAI-Compatible Base URL (HTTPS)") },
                    placeholder = { Text("https://api.openai.com/v1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = state.openAiApiKey,
                    onValueChange = onOpenAiApiKeyChange,
                    label = { Text("API Key (AES-256 Encrypted)") },
                    singleLine = true,
                    visualTransformation = if (apiKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        Row {
                            IconButton(onClick = { apiKeyVisible = !apiKeyVisible }) {
                                Icon(
                                    imageVector = if (apiKeyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (apiKeyVisible) "Hide API Key" else "Show API Key"
                                )
                            }
                            if (state.openAiApiKey.isNotEmpty()) {
                                IconButton(onClick = onRequestClearKey) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Clear API Key",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                ModelPickerField(
                    label = "Model ID",
                    value = state.openAiModel,
                    onValueChange = onOpenAiModelChange,
                    availableModels = availableModels,
                    expanded = modelDropdownExpanded,
                    onExpandedChange = { modelDropdownExpanded = it }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onTestEndpoint,
                    enabled = !isRefreshingModels,
                    modifier = Modifier.weight(1f)
                ) {
                    if (isRefreshingModels) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("Test & Discover Models")
                }
            }

            state.endpointStatusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state.billingUsage.isEndpointReachable) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            HorizontalDivider()

            // Genuine API-reported token telemetry
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "API-Reported Token Usage",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (state.billingUsage.totalRequests > 0) {
                            "${state.billingUsage.totalTokens} tokens (${state.billingUsage.totalRequests} reqs)"
                        } else {
                            "No requests recorded yet"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onResetUsage) {
                    Text("Reset")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPickerField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    availableModels: List<ModelInfo>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit
) {
    ExposedDropdownMenuBox(
        expanded = expanded && availableModels.isNotEmpty(),
        onExpandedChange = { if (availableModels.isNotEmpty()) onExpandedChange(it) }
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            singleLine = true,
            trailingIcon = {
                if (availableModels.isNotEmpty()) {
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor()
        )
        ExposedDropdownMenu(
            expanded = expanded && availableModels.isNotEmpty(),
            onDismissRequest = { onExpandedChange(false) }
        ) {
            availableModels.forEach { model ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(model.displayName, style = MaterialTheme.typography.bodyMedium)
                            if (model.description.isNotBlank()) {
                                Text(
                                    model.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    onClick = {
                        onValueChange(model.id)
                        onExpandedChange(false)
                    }
                )
            }
        }
    }
}

@Composable
private fun AgentControlsSection(
    state: SettingsState,
    onAiMaxIterationsChange: (Int) -> Unit,
    onAutoApproveMediumChange: (Boolean) -> Unit,
    onAutoApproveHighChange: (Boolean) -> Unit
) {
    SettingsSectionHeader(title = "Agent & Approval Safety", icon = Icons.Default.Security)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Max Agent Tool Iterations", style = MaterialTheme.typography.bodyMedium)
                Text("${state.aiMaxIterations}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            Slider(
                value = state.aiMaxIterations.toFloat(),
                onValueChange = { onAiMaxIterationsChange(it.roundToInt()) },
                valueRange = SettingsStore.MIN_AI_MAX_ITERATIONS.toFloat()..SettingsStore.MAX_AI_MAX_ITERATIONS.toFloat(),
                steps = (SettingsStore.MAX_AI_MAX_ITERATIONS - SettingsStore.MIN_AI_MAX_ITERATIONS - 1).coerceAtLeast(0)
            )
            HorizontalDivider()
            SettingsToggleRow(
                title = "Auto-Approve Medium Risk",
                subtitle = "Skip approval dialog for medium-risk device actions",
                checked = state.autoApproveMedium,
                onCheckedChange = onAutoApproveMediumChange
            )
            SettingsToggleRow(
                title = "Auto-Approve High Risk",
                subtitle = "Not recommended: allows destructive/TX actions without prompt",
                checked = state.autoApproveHigh,
                onCheckedChange = onAutoApproveHighChange
            )
        }
    }
}

@Composable
private fun HardwareAndPermissionsSection(
    state: SettingsState,
    onAutoConnectChange: (Boolean) -> Unit,
    onExternalNrf24Change: (Boolean) -> Unit,
    onEditProjectPath: () -> Unit,
    onGrantProjectScope: () -> Unit,
    onRevokePermission: (String) -> Unit,
    onRevokeAll: () -> Unit
) {
    SettingsSectionHeader(title = "Hardware & Scoped Permissions", icon = Icons.Default.Devices)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsToggleRow(
                title = "Auto-Connect Last Device",
                subtitle = "Reconnect automatically over BLE when available",
                checked = state.autoConnect,
                onCheckedChange = onAutoConnectChange
            )
            HorizontalDivider()
            SettingsToggleRow(
                title = "External nRF24 Module",
                subtitle = "Show 2.4 GHz nRF24L01+ tools (MouseJack, Sniff, Jammer) for external or Plus hardware",
                checked = state.externalNrf24Enabled,
                onCheckedChange = onExternalNrf24Change
            )
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onEditProjectPath)
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Default Project Path", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        state.defaultProjectPath,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(Icons.Default.Edit, contentDescription = "Edit Default Path")
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = onGrantProjectScope, modifier = Modifier.weight(1f)) {
                    Text("Grant Project Scope")
                }
                if (state.activePermissions.isNotEmpty()) {
                    OutlinedButton(onClick = onRevokeAll) {
                        Text("Revoke All")
                    }
                }
            }

            state.activePermissions.forEach { perm ->
                PermissionRow(permission = perm, onRevoke = { onRevokePermission(perm.id) })
            }
        }
    }
}

@Composable
private fun PermissionRow(permission: Permission, onRevoke: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(permission.pathPattern, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(
                permission.allowedActions.joinToString(", ") { it.name },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        IconButton(onClick = onRevoke) {
            Icon(Icons.Default.Close, contentDescription = "Revoke Permission")
        }
    }
}

@Composable
private fun SecurityAndAppearanceSection(
    state: SettingsState,
    onBiometricLockChange: (Boolean) -> Unit,
    onAllowScreenshotsChange: (Boolean) -> Unit,
    onDarkModeChange: (Boolean) -> Unit,
    onThemePresetChange: (String) -> Unit,
    onUiModeChange: (String) -> Unit,
    onReadingScaleChange: (String) -> Unit,
    onHapticFeedbackChange: (Boolean) -> Unit,
    onTtsEnabledChange: (Boolean) -> Unit,
    onTtsAutoSpeakChange: (Boolean) -> Unit,
    onAuditRetentionChange: (Int) -> Unit
) {
    SettingsSectionHeader(title = "Security, Voice & Appearance", icon = Icons.Default.Tune)

    BaiSurfaceCard(
        variant = BaiCardVariant.GLASS,
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Theme Preset", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BaiThemePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = state.themePreset.equals(preset.id, ignoreCase = true),
                        onClick = { onThemePresetChange(preset.id) },
                        label = { Text(preset.displayName) }
                    )
                }
            }

            Text("Interface Mode", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BaiUiMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.uiMode.equals(mode.id, ignoreCase = true),
                        onClick = { onUiModeChange(mode.id) },
                        label = { Text(mode.displayName) }
                    )
                }
            }

            Text("Reading Scale", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BaiReadingScale.entries.forEach { scale ->
                    FilterChip(
                        selected = state.readingScale.equals(scale.id, ignoreCase = true),
                        onClick = { onReadingScaleChange(scale.id) },
                        label = { Text(scale.displayName) }
                    )
                }
            }
            HorizontalDivider()
            SettingsToggleRow(
                title = "Biometric & Device Lock",
                subtitle = "Require authentication and enable screen privacy (FLAG_SECURE)",
                checked = state.biometricLockEnabled,
                onCheckedChange = onBiometricLockChange
            )
            HorizontalDivider()
            SettingsToggleRow(
                title = "Allow Screenshots",
                subtitle = "Disable FLAG_SECURE while unlocked so screenshots can be captured (blocked by default)",
                checked = state.allowScreenshots,
                onCheckedChange = onAllowScreenshotsChange
            )
            HorizontalDivider()
            SettingsToggleRow(
                title = "Dark Mode",
                subtitle = "Switch between dark tactical theme and light theme",
                checked = state.darkMode,
                onCheckedChange = onDarkModeChange
            )
            SettingsToggleRow(
                title = "Haptic Feedback",
                subtitle = "Tactile confirmation on approvals and hardware actions",
                checked = state.hapticFeedback,
                onCheckedChange = onHapticFeedbackChange
            )
            HorizontalDivider()
            SettingsToggleRow(
                title = "Voice Read-Aloud (On-Device TTS)",
                subtitle = "Uses Android TextToSpeech with zero API quota",
                checked = state.ttsEnabled,
                onCheckedChange = onTtsEnabledChange
            )
            if (state.ttsEnabled) {
                SettingsToggleRow(
                    title = "Auto-Speak AI Replies",
                    subtitle = "Automatically read completed assistant responses",
                    checked = state.ttsAutoSpeak,
                    onCheckedChange = onTtsAutoSpeakChange
                )
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Audit Log Retention", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(7, 30, 90).forEach { days ->
                        FilterChip(
                            selected = state.auditRetentionDays == days,
                            onClick = { onAuditRetentionChange(days) },
                            label = { Text("${days}d") }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionHeader(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(bottom = 4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
