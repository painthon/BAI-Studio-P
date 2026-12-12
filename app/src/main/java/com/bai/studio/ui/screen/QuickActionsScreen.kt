@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.bai.studio.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.data.PromptVariableEngine
import com.bai.studio.data.PromptVariableSpec
import com.bai.studio.data.SavedPromptTemplate
import com.bai.studio.ui.theme.BaiPrimary
import com.bai.studio.ui.theme.RiskHigh
import com.bai.studio.ui.viewmodel.QuickActionsViewModel

@Composable
fun QuickActionsScreen(
    viewModel: QuickActionsViewModel = hiltViewModel(),
    onNavigateToChat: () -> Unit
) {
    val templates by viewModel.filteredTemplates.collectAsState()
    val allTemplates by viewModel.allTemplates.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val selectedTag by viewModel.selectedTag.collectAsState()

    val availableTags = remember(allTemplates) {
        allTemplates.flatMap { it.tags }.distinct().sorted()
    }

    var showCreateDialog by remember { mutableStateOf(false) }
    var editingTemplate by remember { mutableStateOf<SavedPromptTemplate?>(null) }
    var pendingVarTemplate by remember { mutableStateOf<Pair<SavedPromptTemplate, List<PromptVariableSpec>>?>(null) }
    var pendingDeleteTemplate by remember { mutableStateOf<SavedPromptTemplate?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Saved Prompt & Command Buttons",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Tap any button to run with your active AI model",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = { showCreateDialog = true },
                colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("New Button")
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { viewModel.updateSearchQuery(it) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search saved prompts & commands...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                        Icon(Icons.Default.Clear, contentDescription = "Clear")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp)
        )

        if (availableTags.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(availableTags) { tag ->
                    FilterChip(
                        selected = selectedTag.equals(tag, ignoreCase = true),
                        onClick = { viewModel.selectTag(tag) },
                        label = { Text(tag) }
                    )
                }
            }
        }

        if (templates.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.Bolt,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "No saved buttons yet",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { showCreateDialog = true }) {
                        Text("Create Your First Button")
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 156.dp),
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(templates, key = { it.id }) { template ->
                    QuickActionButtonCard(
                        template = template,
                        onRun = {
                            val vars = PromptVariableEngine.extractVariables(
                                template.userPrompt,
                                template.systemPrompt
                            )
                            if (vars.isNotEmpty()) {
                                pendingVarTemplate = template to vars
                            } else {
                                viewModel.executeButton(template, onDispatched = onNavigateToChat)
                            }
                        },
                        onEdit = { editingTemplate = template },
                        onTogglePin = { viewModel.togglePin(template.id) },
                        onDelete = { pendingDeleteTemplate = template }
                    )
                }
            }
        }
    }

    if (showCreateDialog || editingTemplate != null) {
        val editing = editingTemplate
        PromptButtonEditorDialog(
            initial = editing,
            onSave = { title, prompt, sys, tags ->
                viewModel.saveButton(
                    title = title,
                    promptText = prompt,
                    systemPrompt = sys,
                    tagsRaw = tags,
                    existingId = editing?.id
                )
                showCreateDialog = false
                editingTemplate = null
            },
            onDismiss = {
                showCreateDialog = false
                editingTemplate = null
            }
        )
    }

    pendingVarTemplate?.let { (template, specs) ->
        PromptVariableFillDialog(
            title = template.title,
            specs = specs,
            onRun = { values ->
                pendingVarTemplate = null
                viewModel.executeButton(template, values, onDispatched = onNavigateToChat)
            },
            onDismiss = { pendingVarTemplate = null }
        )
    }

    pendingDeleteTemplate?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTemplate = null },
            title = { Text("Delete button \"${target.title}\"?") },
            text = { Text("This removes the saved prompt button from your library.") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteTemplate = null
                        viewModel.deleteButton(target.id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RiskHigh)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteTemplate = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickActionButtonCard(
    template: SavedPromptTemplate,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onRun,
                onLongClick = { menuOpen = true }
            ),
        shape = RoundedCornerShape(14.dp),
        color = if (template.isPinned) BaiPrimary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant,
        border = if (template.isPinned) BorderStroke(1.dp, BaiPrimary.copy(alpha = 0.6f)) else null
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (template.isPinned) Icons.Default.PushPin else Icons.Default.Bolt,
                    contentDescription = null,
                    tint = BaiPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = template.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Options", modifier = Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Run Now") },
                            leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                            onClick = { menuOpen = false; onRun() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (template.isPinned) "Unpin" else "Pin to Top") },
                            leadingIcon = { Icon(Icons.Default.PushPin, contentDescription = null) },
                            onClick = { menuOpen = false; onTogglePin() }
                        )
                        DropdownMenuItem(
                            text = { Text("Edit") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = { menuOpen = false; onEdit() }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = RiskHigh) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = RiskHigh) },
                            onClick = { menuOpen = false; onDelete() }
                        )
                    }
                }
            }

            Text(
                text = template.userPrompt,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            if (template.tags.isNotEmpty()) {
                Text(
                    text = template.tags.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = BaiPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PromptButtonEditorDialog(
    initial: SavedPromptTemplate?,
    onSave: (String, String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember(initial) { mutableStateOf(initial?.title.orEmpty()) }
    var prompt by remember(initial) { mutableStateOf(initial?.userPrompt.orEmpty()) }
    var systemPrompt by remember(initial) { mutableStateOf(initial?.systemPrompt.orEmpty()) }
    var tags by remember(initial) { mutableStateOf(initial?.tags?.joinToString(", ").orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "New Action Button" else "Edit Action Button") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Button label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Prompt or command (supports {{var}})") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 90.dp, max = 160.dp)
                )
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("System instruction (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tags,
                    onValueChange = { tags = it },
                    label = { Text("Tags (comma-separated)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(title, prompt, systemPrompt, tags) },
                enabled = title.isNotBlank() && prompt.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun PromptVariableFillDialog(
    title: String,
    specs: List<PromptVariableSpec>,
    onRun: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit
) {
    val values = remember(specs) {
        mutableStateMapOf<String, String>().apply {
            specs.forEach { put(it.name, it.defaultValue.orEmpty()) }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Run \"$title\"") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                specs.forEach { spec ->
                    OutlinedTextField(
                        value = values[spec.name].orEmpty(),
                        onValueChange = { values[spec.name] = it },
                        label = { Text(spec.name) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onRun(values.toMap()) }) {
                Text("Run")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
