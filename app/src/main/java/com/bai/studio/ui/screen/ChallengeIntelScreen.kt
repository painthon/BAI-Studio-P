@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.bai.studio.ui.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.domain.model.ChallengeBrief
import com.bai.studio.ui.components.FullscreenTextAnswerDialog
import com.bai.studio.ui.theme.BaiAccent
import com.bai.studio.ui.theme.BaiPrimary
import com.bai.studio.ui.theme.RiskHigh
import com.bai.studio.ui.viewmodel.ChallengeInputMode
import com.bai.studio.ui.viewmodel.ChallengeIntelViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChallengeIntelScreen(
    viewModel: ChallengeIntelViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val savedChallenges by viewModel.savedChallenges.collectAsState()
    val clipboard = LocalClipboardManager.current
    var copiedNotice by remember { mutableStateOf<String?>(null) }
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }

    fun copyToClipboard(label: String, text: String) {
        clipboard.setText(AnnotatedString(text))
        copiedNotice = "Copied $label to clipboard"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Extractor Card
        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Challenge & Rules Extractor",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = uiState.inputMode == ChallengeInputMode.WEBPAGE_URL,
                            onClick = { viewModel.setInputMode(ChallengeInputMode.WEBPAGE_URL) },
                            label = { Text("Webpage") },
                            leadingIcon = { Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                        FilterChip(
                            selected = uiState.inputMode == ChallengeInputMode.PASTE_TEXT,
                            onClick = { viewModel.setInputMode(ChallengeInputMode.PASTE_TEXT) },
                            label = { Text("Paste Text") },
                            leadingIcon = { Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                    }
                }

                if (uiState.inputMode == ChallengeInputMode.WEBPAGE_URL) {
                    OutlinedTextField(
                        value = uiState.urlInput,
                        onValueChange = { viewModel.updateUrlInput(it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Challenge webpage URL (https://...)") },
                        singleLine = true,
                        trailingIcon = {
                            Row {
                                IconButton(onClick = {
                                    clipboard.getText()?.text?.trim()?.let { viewModel.updateUrlInput(it) }
                                }) {
                                    Icon(Icons.Default.ContentPaste, contentDescription = "Paste URL")
                                }
                                if (uiState.urlInput.isNotEmpty()) {
                                    IconButton(onClick = { viewModel.updateUrlInput("") }) {
                                        Icon(Icons.Default.Clear, contentDescription = "Clear")
                                    }
                                }
                            }
                        }
                    )
                    Button(
                        onClick = { viewModel.fetchAndSaveFromUrl() },
                        enabled = !uiState.isExtracting && uiState.urlInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                    ) {
                        if (uiState.isExtracting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Reading Webpage...")
                        } else {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Read Webpage & Save Challenge")
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = uiState.pastedTitleInput,
                        onValueChange = { viewModel.updatePastedTitleInput(it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Title (optional)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = uiState.pastedTextInput,
                        onValueChange = { viewModel.updatePastedTextInput(it) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 100.dp, max = 180.dp),
                        label = { Text("Paste challenge description, rules & info") }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                clipboard.getText()?.text?.let { viewModel.updatePastedTextInput(it) }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Paste")
                        }
                        Button(
                            onClick = { viewModel.extractAndSaveFromText() },
                            enabled = !uiState.isExtracting && uiState.pastedTextInput.isNotBlank(),
                            modifier = Modifier.weight(1.4f),
                            colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                        ) {
                            if (uiState.isExtracting) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Extracting...")
                            } else {
                                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Extract & Save")
                            }
                        }
                    }
                }
            }
        }

        // Banners
        val notice = copiedNotice ?: uiState.statusMessage
        notice?.let { msg ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = BaiAccent.copy(alpha = 0.16f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(msg, color = BaiAccent, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(
                        onClick = {
                            copiedNotice = null
                            viewModel.clearMessages()
                        },
                        modifier = Modifier.size(20.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = BaiAccent, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        uiState.error?.let { err ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = RiskHigh.copy(alpha = 0.2f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(err, color = RiskHigh, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = { viewModel.clearMessages() }, modifier = Modifier.size(20.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = RiskHigh, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        // Saved Challenges Header + Search
        OutlinedTextField(
            value = uiState.searchQuery,
            onValueChange = { viewModel.updateSearchQuery(it) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search saved challenges & rules (${savedChallenges.size})...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (uiState.searchQuery.isNotEmpty()) {
                    IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                        Icon(Icons.Default.Clear, contentDescription = "Clear")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp)
        )

        if (savedChallenges.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.EmojiEvents,
                        contentDescription = null,
                        modifier = Modifier.size(44.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "No saved challenges yet",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Fetch a webpage or paste text above to extract and save rules.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(savedChallenges, key = { it.id }) { brief ->
                    SavedChallengeCard(
                        brief = brief,
                        onOpen = { viewModel.selectChallenge(brief) },
                        onCopyAll = { copyToClipboard(brief.title, brief.toCopyableText()) },
                        onDelete = { pendingDeleteId = brief.id }
                    )
                }
            }
        }
    }

    uiState.selectedChallenge?.let { brief ->
        ChallengeDetailSheet(
            brief = brief,
            onCopy = { label, text -> copyToClipboard(label, text) },
            onSaveUpdate = { updated -> viewModel.updateChallenge(updated) },
            onDelete = { pendingDeleteId = brief.id },
            onDismiss = { viewModel.clearSelection() }
        )
    }

    pendingDeleteId?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text("Delete saved challenge?") },
            text = { Text("This removes the saved challenge brief and rules from local storage.") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteId = null
                        viewModel.deleteChallenge(id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RiskHigh)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteId = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SavedChallengeCard(
    brief: ChallengeBrief,
    onOpen: () -> Unit,
    onCopyAll: () -> Unit,
    onDelete: () -> Unit
) {
    val dateLabel = remember(brief.updatedAt) {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(brief.updatedAt))
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.EmojiEvents, contentDescription = null, tint = BaiPrimary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = brief.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onCopyAll, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy All", modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = RiskHigh, modifier = Modifier.size(16.dp))
                }
            }
            Text(
                text = "${brief.sourceUrl ?: "Pasted text"} • ${brief.rules.size} rules • $dateLabel",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (brief.summary.isNotBlank()) {
                Text(
                    text = brief.summary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ChallengeDetailSheet(
    brief: ChallengeBrief,
    onCopy: (String, String) -> Unit,
    onSaveUpdate: (ChallengeBrief) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    var isEditing by remember(brief.id) { mutableStateOf(false) }
    var showRawText by remember(brief.id) { mutableStateOf(false) }
    var showFullscreenBrief by remember(brief.id) { mutableStateOf(false) }

    var draftTitle by remember(brief.id, brief.updatedAt) { mutableStateOf(brief.title) }
    var draftSummary by remember(brief.id, brief.updatedAt) { mutableStateOf(brief.summary) }
    var draftRules by remember(brief.id, brief.updatedAt) { mutableStateOf(brief.rules.joinToString("\n")) }
    var draftScoring by remember(brief.id, brief.updatedAt) { mutableStateOf(brief.scoringAndInfo) }
    var draftLinks by remember(brief.id, brief.updatedAt) { mutableStateOf(brief.linksAndHints.joinToString("\n")) }
    var draftNotes by remember(brief.id, brief.updatedAt) { mutableStateOf(brief.notes) }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = brief.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    brief.sourceUrl?.let { url ->
                        Text(
                            text = url,
                            style = MaterialTheme.typography.bodySmall,
                            color = BaiPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { onCopy("URL", url) }
                        )
                    }
                }
                IconButton(onClick = { showFullscreenBrief = true }) {
                    Icon(Icons.Default.OpenInFull, contentDescription = "Fullscreen", tint = BaiPrimary)
                }
                IconButton(onClick = { onCopy("all challenge info", brief.toCopyableText()) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy All", tint = BaiPrimary)
                }
                IconButton(onClick = { isEditing = !isEditing }) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete", tint = RiskHigh)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close")
                }
            }

            HorizontalDivider()

            if (showFullscreenBrief) {
                FullscreenTextAnswerDialog(
                    title = brief.title,
                    text = brief.toCopyableText(),
                    onDismiss = { showFullscreenBrief = false }
                )
            }

            if (isEditing) {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draftSummary,
                    onValueChange = { draftSummary = it },
                    label = { Text("Challenge Info / Summary") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draftRules,
                    onValueChange = { draftRules = it },
                    label = { Text("Rules (one per line)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 100.dp)
                )
                OutlinedTextField(
                    value = draftScoring,
                    onValueChange = { draftScoring = it },
                    label = { Text("Scoring / Prizes / Deadlines") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draftLinks,
                    onValueChange = { draftLinks = it },
                    label = { Text("Links & Hints (one per line)") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = draftNotes,
                    onValueChange = { draftNotes = it },
                    label = { Text("Personal Notes") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { isEditing = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            onSaveUpdate(
                                brief.copy(
                                    title = draftTitle.trim().ifEmpty { brief.title },
                                    summary = draftSummary.trim(),
                                    rules = draftRules.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList(),
                                    scoringAndInfo = draftScoring.trim(),
                                    linksAndHints = draftLinks.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList(),
                                    notes = draftNotes.trim()
                                )
                            )
                            isEditing = false
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                    ) {
                        Text("Save Changes")
                    }
                }
            } else {
                if (brief.summary.isNotBlank()) {
                    SectionBlock(
                        title = "Challenge Info",
                        body = brief.summary,
                        onCopy = { onCopy("challenge info", brief.summary) }
                    )
                }

                if (brief.rules.isNotEmpty()) {
                    val rulesText = brief.rules.mapIndexed { i, r -> "${i + 1}. $r" }.joinToString("\n")
                    SectionBlock(
                        title = "Rules (${brief.rules.size})",
                        body = rulesText,
                        onCopy = { onCopy("rules", rulesText) }
                    )
                }

                if (brief.scoringAndInfo.isNotBlank()) {
                    SectionBlock(
                        title = "Scoring & Details",
                        body = brief.scoringAndInfo,
                        onCopy = { onCopy("scoring & details", brief.scoringAndInfo) }
                    )
                }

                if (brief.linksAndHints.isNotEmpty()) {
                    val linksText = brief.linksAndHints.joinToString("\n")
                    SectionBlock(
                        title = "Links & Hints",
                        body = linksText,
                        onCopy = { onCopy("links & hints", linksText) }
                    )
                }

                if (brief.notes.isNotBlank()) {
                    SectionBlock(
                        title = "Notes",
                        body = brief.notes,
                        onCopy = { onCopy("notes", brief.notes) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { showRawText = !showRawText }) {
                        Text(if (showRawText) "Hide Raw Text" else "Show Raw Extracted Text")
                    }
                    TextButton(onClick = { onCopy("raw text", brief.rawSourceText) }) {
                        Text("Copy Raw")
                    }
                }

                if (showRawText) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = brief.rawSourceText,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionBlock(
    title: String,
    body: String,
    onCopy: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = BaiPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onCopy, modifier = Modifier.size(26.dp)) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy $title", modifier = Modifier.size(15.dp))
                }
            }
            Text(text = body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
