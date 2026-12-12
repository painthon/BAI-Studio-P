package com.bai.studio.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bai.studio.data.PromptCategory
import com.bai.studio.data.PromptCodeBlockExtractor
import com.bai.studio.data.PromptGenerationConfig
import com.bai.studio.data.PromptHistoryEntry
import com.bai.studio.data.PromptRunRecord
import com.bai.studio.data.PromptSlashCommandParser
import com.bai.studio.data.PromptVariableSpec
import com.bai.studio.data.SavedPromptTemplate

fun shareMarkdownIntent(context: Context, title: String, markdown: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, markdown)
    }
    context.startActivity(Intent.createChooser(intent, title))
}

@Composable
fun PromptSlashHintStrip(
    hints: List<PromptSlashCommandParser.SlashHint>,
    onPick: (String) -> Unit
) {
    if (hints.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        hints.forEach { hint ->
            AssistChip(
                onClick = { onPick(hint.syntax) },
                label = {
                    Text(
                        text = "${hint.command} · ${hint.description}",
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            )
        }
    }
}

@Composable
fun PromptVariableStrip(
    variables: List<PromptVariableSpec>,
    values: Map<String, String>,
    onValueChange: (String, String) -> Unit
) {
    if (variables.isEmpty()) return
    val unresolvedCount = variables.count { spec ->
        values[spec.name].isNullOrBlank() && spec.defaultValue.isNullOrBlank()
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "TEMPLATE VARIABLES (${variables.size})",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                if (unresolvedCount > 0) {
                    Text(
                        text = "$unresolvedCount unfilled",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            variables.forEach { spec ->
                val currentVal = values[spec.name].orEmpty()
                val placeholderText = spec.defaultValue?.let { "Default: $it" } ?: "Enter {{${spec.name}}}"
                OutlinedTextField(
                    value = currentVal,
                    onValueChange = { onValueChange(spec.name, it) },
                    label = { Text("{{${spec.name}}}", fontSize = 11.sp) },
                    placeholder = { Text(placeholderText, fontSize = 11.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun PromptParametersBar(
    config: PromptGenerationConfig,
    defaultTemp: Double = 0.7,
    defaultMaxTokens: Int = 2048,
    onConfigChange: (PromptGenerationConfig) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AssistChip(
                onClick = { expanded = !expanded },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Prompt Parameters",
                        modifier = Modifier.size(16.dp)
                    )
                },
                label = {
                    Text(
                        text = config.summaryLabel(defaultTemp, defaultMaxTokens),
                        fontSize = 11.sp
                    )
                }
            )
            if (config.temperature != null || config.maxTokens != null || config.jsonOutputMode) {
                TextButton(onClick = { onConfigChange(PromptGenerationConfig()) }) {
                    Text("Reset", fontSize = 11.sp)
                }
            }
        }

        AnimatedVisibility(visible = expanded) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("Temperature", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "Default" to null,
                            "Precise 0.2" to 0.2,
                            "Balanced 0.7" to 0.7,
                            "Creative 1.1" to 1.1
                        ).forEach { (label, temp) ->
                            FilterChip(
                                selected = config.temperature == temp,
                                onClick = { onConfigChange(config.copy(temperature = temp)) },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }

                    Text("Max Output Tokens", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf<Pair<String, Int?>>(
                            "Default" to null,
                            "256" to 256,
                            "1024" to 1024,
                            "2048" to 2048,
                            "4096" to 4096,
                            "8192" to 8192
                        ).forEach { (label, tok) ->
                            FilterChip(
                                selected = config.maxTokens == tok,
                                onClick = { onConfigChange(config.copy(maxTokens = tok)) },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Strict JSON Output Mode", fontSize = 12.sp)
                        Switch(
                            checked = config.jsonOutputMode,
                            onCheckedChange = { onConfigChange(config.copy(jsonOutputMode = it)) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PromptFullScreenEditorDialog(
    title: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var draft by remember(initialValue) { mutableStateOf(initialValue) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        val estTok = (draft.length + 3) / 4
                        Text("${draft.length} chars · ~$estTok est. tok", fontSize = 11.sp)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    placeholder = { Text("Write or refine your prompt (supports {{variable:default}})...") }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onConfirm(draft) }) { Text("Apply") }
                }
            }
        }
    }
}

@Composable
fun PromptOutputActionBar(
    outputText: String,
    canChain: Boolean,
    runCount: Int,
    onCopyAll: () -> Unit,
    onCopyCode: (() -> Unit)?,
    onChainToInput: (() -> Unit)?,
    onSaveAsTemplate: () -> Unit,
    onShareMarkdown: () -> Unit,
    onOpenCompare: (() -> Unit)?
) {
    if (outputText.isBlank() && runCount < 2) return
    val hasCode = remember(outputText) {
        PromptCodeBlockExtractor.extractFirstCodeBlock(outputText) != null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (outputText.isNotBlank()) {
            AssistChip(
                onClick = onCopyAll,
                leadingIcon = { Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(14.dp)) },
                label = { Text("Copy", fontSize = 11.sp) }
            )
            if (hasCode && onCopyCode != null) {
                AssistChip(
                    onClick = onCopyCode,
                    leadingIcon = { Icon(Icons.Default.Code, null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Copy Code", fontSize = 11.sp) }
                )
            }
            if (canChain && onChainToInput != null) {
                AssistChip(
                    onClick = onChainToInput,
                    leadingIcon = { Icon(Icons.Default.Reply, null, modifier = Modifier.size(14.dp)) },
                    label = { Text("Use as Input", fontSize = 11.sp) }
                )
            }
            AssistChip(
                onClick = onShareMarkdown,
                leadingIcon = { Icon(Icons.Default.Share, null, modifier = Modifier.size(14.dp)) },
                label = { Text("Share MD", fontSize = 11.sp) }
            )
        }
        AssistChip(
            onClick = onSaveAsTemplate,
            leadingIcon = { Icon(Icons.Default.BookmarkAdd, null, modifier = Modifier.size(14.dp)) },
            label = { Text("Save Template", fontSize = 11.sp) }
        )
        if (runCount >= 2 && onOpenCompare != null) {
            AssistChip(
                onClick = onOpenCompare,
                leadingIcon = { Icon(Icons.Default.CompareArrows, null, modifier = Modifier.size(14.dp)) },
                label = { Text("Compare ($runCount)", fontSize = 11.sp) }
            )
        }
    }
}

@Composable
fun PromptLibraryDialog(
    templates: List<SavedPromptTemplate>,
    history: Map<PromptCategory, List<PromptHistoryEntry>>,
    onApplyTemplate: (SavedPromptTemplate) -> Unit,
    onTogglePinTemplate: (String) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onSaveCurrentTemplate: (title: String, tags: List<String>) -> Unit,
    onExportTemplatesJson: () -> String,
    onImportTemplatesJson: (String) -> Int,
    onPickHistory: (PromptCategory, String) -> Unit,
    onDeleteHistory: (PromptCategory, String) -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var activeTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var newTitle by remember { mutableStateOf("") }
    var newTags by remember { mutableStateOf("") }
    var importText by remember { mutableStateOf("") }
    var showImportExport by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    val allTags = remember(templates) {
        templates.flatMap { it.tags }.distinct().sorted()
    }
    val filteredTemplates = remember(templates, searchQuery, selectedTag) {
        templates.filter { t ->
            val tagOk = selectedTag == null || t.tags.any { it.equals(selectedTag, ignoreCase = true) }
            val queryOk = searchQuery.isBlank() ||
                t.title.contains(searchQuery, ignoreCase = true) ||
                t.userPrompt.contains(searchQuery, ignoreCase = true) ||
                t.systemPrompt.contains(searchQuery, ignoreCase = true)
            tagOk && queryOk
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Prompt Library & History", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TabRow(selectedTabIndex = activeTab) {
                    Tab(
                        selected = activeTab == 0,
                        onClick = { activeTab = 0 },
                        text = { Text("Templates (${templates.size})", fontSize = 12.sp) }
                    )
                    Tab(
                        selected = activeTab == 1,
                        onClick = { activeTab = 1 },
                        text = { Text("History", fontSize = 12.sp) }
                    )
                }

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (activeTab == 0) {
                    if (allTags.isNotEmpty()) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedTag == null,
                                onClick = { selectedTag = null },
                                label = { Text("All", fontSize = 11.sp) }
                            )
                            allTags.forEach { tag ->
                                FilterChip(
                                    selected = selectedTag == tag,
                                    onClick = { selectedTag = if (selectedTag == tag) null else tag },
                                    label = { Text("#$tag", fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newTitle,
                            onValueChange = { newTitle = it },
                            label = { Text("Save current as...") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (newTitle.isNotBlank()) {
                                    val tags = newTags.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                                    onSaveCurrentTemplate(newTitle.trim(), tags)
                                    statusMsg = "Saved '${newTitle.trim()}'"
                                    newTitle = ""
                                    newTags = ""
                                }
                            }
                        ) {
                            Text("Save", fontSize = 12.sp)
                        }
                    }

                    OutlinedTextField(
                        value = newTags,
                        onValueChange = { newTags = it },
                        label = { Text("Tags (comma-separated, optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(onClick = {
                            val exported = onExportTemplatesJson()
                            clipboard.setText(AnnotatedString(exported))
                            statusMsg = "Copied templates JSON to clipboard"
                        }) {
                            Text("Export JSON", fontSize = 11.sp)
                        }
                        TextButton(onClick = { showImportExport = !showImportExport }) {
                            Text(if (showImportExport) "Hide Import" else "Import JSON", fontSize = 11.sp)
                        }
                    }

                    AnimatedVisibility(visible = showImportExport) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = importText,
                                onValueChange = { importText = it },
                                label = { Text("Paste templates JSON") },
                                maxLines = 2,
                                modifier = Modifier.weight(1f)
                            )
                            Button(onClick = {
                                val count = onImportTemplatesJson(importText)
                                statusMsg = "Imported $count template(s)"
                                importText = ""
                                showImportExport = false
                            }) {
                                Text("Import", fontSize = 11.sp)
                            }
                        }
                    }

                    statusMsg?.let {
                        Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                    }

                    LazyColumn(
                        modifier = Modifier.heightIn(max = 200.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filteredTemplates, key = { it.id }) { tpl ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onApplyTemplate(tpl)
                                        onDismiss()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (tpl.isPinned) "★ ${tpl.title}" else tpl.title,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (tpl.userPrompt.isNotBlank()) {
                                            Text(
                                                text = tpl.userPrompt,
                                                fontSize = 11.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (tpl.tags.isNotEmpty()) {
                                            Text(
                                                text = tpl.tags.joinToString(" ") { "#$it" },
                                                fontSize = 10.sp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                    IconButton(onClick = { onTogglePinTemplate(tpl.id) }) {
                                        Icon(
                                            Icons.Default.PushPin,
                                            contentDescription = "Pin",
                                            tint = if (tpl.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(onClick = { onDeleteTemplate(tpl.id) }) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Delete Template",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val entries = remember(history, searchQuery) {
                        val userEntries = history[PromptCategory.USER_PROMPT].orEmpty()
                            .map { PromptCategory.USER_PROMPT to it }
                        val sysEntries = history[PromptCategory.SYSTEM_PROMPT].orEmpty()
                            .map { PromptCategory.SYSTEM_PROMPT to it }
                        (userEntries + sysEntries)
                            .sortedByDescending { it.second.lastUsedAt }
                            .filter { searchQuery.isBlank() || it.second.text.contains(searchQuery, ignoreCase = true) }
                    }
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(entries, key = { "${it.first.name}:${it.second.text}" }) { (cat, entry) ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onPickHistory(cat, entry.text)
                                        onDismiss()
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${if (cat == PromptCategory.SYSTEM_PROMPT) "SYS" else "USR"} · used ${entry.useCount}x",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = entry.text,
                                            fontSize = 12.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(onClick = { onDeleteHistory(cat, entry.text) }) {
                                        Icon(Icons.Default.Close, contentDescription = "Delete History", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun PromptAbCompareDialog(
    runs: List<PromptRunRecord>,
    onDismiss: () -> Unit
) {
    if (runs.size < 2) return
    var indexA by remember(runs) { mutableIntStateOf(0) }
    var indexB by remember(runs) { mutableIntStateOf(1) }
    val runA = runs.getOrElse(indexA) { runs.first() }
    val runB = runs.getOrElse(indexB) { runs.last() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("A/B Run Comparison", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RunSelectorButton(
                        label = "Run A",
                        runs = runs,
                        selectedIdx = indexA,
                        onSelect = { indexA = it },
                        modifier = Modifier.weight(1f)
                    )
                    RunSelectorButton(
                        label = "Run B",
                        runs = runs,
                        selectedIdx = indexB,
                        onSelect = { indexB = it },
                        modifier = Modifier.weight(1f)
                    )
                }

                val latencyDelta = runA.latencyMs - runB.latencyMs
                val deltaPrefix = if (latencyDelta >= 0) "+" else ""
                Text(
                    text = "Latency Delta (A - B): ${deltaPrefix}${latencyDelta} ms · Output Est. Tok: ~${runA.estimatedOutputTokens} vs ~${runB.estimatedOutputTokens}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary
                )

                CompareRunCard(title = "Run A", record = runA)
                CompareRunCard(title = "Run B", record = runB)
            }
        }
    }
}

@Composable
private fun RunSelectorButton(
    label: String,
    runs: List<PromptRunRecord>,
    selectedIdx: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val current = runs.getOrNull(selectedIdx)
    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "$label: ${current?.modelId ?: "--"}",
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            runs.forEachIndexed { idx, r ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "#${idx + 1} · ${r.modelId} (${r.latencyMs}ms)",
                            fontSize = 12.sp
                        )
                    },
                    onClick = {
                        onSelect(idx)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
private fun CompareRunCard(title: String, record: PromptRunRecord) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "$title · ${record.providerName} · ${record.modelId}",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "${record.latencyMs} ms · ~${record.estimatedInputTokens} in / ~${record.estimatedOutputTokens} out est. tok · ${record.config.summaryLabel()}",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = record.output.ifBlank { "(empty output)" },
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}
