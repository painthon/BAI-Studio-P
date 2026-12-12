package com.bai.studio.ui.screen

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.domain.model.FileEntry
import com.bai.studio.ui.theme.*
import com.bai.studio.ui.viewmodel.ClipboardOp
import com.bai.studio.ui.viewmodel.FileBrowserViewModel
import com.bai.studio.ui.viewmodel.FileSortField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface FileDialogState {
    data object CreateFolder : FileDialogState
    data object CreateFile : FileDialogState
    data object GoToPath : FileDialogState
    data object BatchDelete : FileDialogState
    data class SaveAs(val content: String, val suggestedName: String) : FileDialogState
    data class Rename(val entry: FileEntry) : FileDialogState
    data class Move(val entry: FileEntry) : FileDialogState
    data class Copy(val entry: FileEntry) : FileDialogState
    data class Delete(val entry: FileEntry) : FileDialogState
    data class Properties(val entry: FileEntry) : FileDialogState
}

private val SD_QUICK_DIRS = listOf(
    "SD Root" to "/",
    "PortalTemplates" to "/PortalTemplates",
    "BrucePCAP" to "/BrucePCAP",
    "BruceEvilCreds" to "/BruceEvilCreds",
    "ProbeData" to "/ProbeData",
    "subghz" to "/subghz",
    "ir" to "/ir",
    "nfc" to "/nfc",
    "rfid" to "/rfid",
    "badusb" to "/badusb",
    "BruceJS" to "/BruceJS",
    "Themes" to "/BruceThemes"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileBrowserScreen(
    viewModel: FileBrowserViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var dialogState by remember { mutableStateOf<FileDialogState?>(null) }
    var showCreateMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var localNotice by remember { mutableStateOf<String?>(null) }

    val visibleEntries = remember(state.entries, state.searchQuery) {
        val q = state.searchQuery.trim()
        if (q.isEmpty()) state.entries
        else state.entries.filter { it.name.contains(q, ignoreCase = true) }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val loaded = withContext(Dispatchers.IO) {
                    runCatching {
                        val name = resolveDisplayName(context.contentResolver, uri) ?: "upload.bin"
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: error("Unable to open selected file")
                        name to bytes
                    }
                }
                loaded.onSuccess { (name, bytes) ->
                    viewModel.importFile(name, bytes)
                }.onFailure { err ->
                    localNotice = err.message ?: "Import failed"
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val bytes = pendingExportBytes
        pendingExportBytes = null
        if (uri != null && bytes != null) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: error("Unable to open destination file")
                    }
                }
                saved.onSuccess {
                    localNotice = "Exported ${bytes.size} bytes to phone storage"
                }.onFailure { err ->
                    localNotice = err.message ?: "Export failed"
                }
            }
        }
    }

    fun triggerExport(entry: FileEntry) {
        viewModel.exportFile(entry) { result ->
            result.onSuccess { bytes ->
                pendingExportBytes = bytes
                exportLauncher.launch(entry.name)
            }.onFailure { err ->
                localNotice = err.message ?: "Failed to read ${entry.name}"
            }
        }
    }

    BackHandler(
        enabled = state.selectedFile != null ||
            state.isMultiSelectMode ||
            (state.currentPath != "/" && state.currentPath != "/int")
    ) {
        when {
            state.selectedFile != null && !state.isEditing -> viewModel.clearSelection()
            state.isMultiSelectMode -> viewModel.clearMultiSelection()
            else -> viewModel.navigateUp()
        }
    }

    Scaffold(
        topBar = {
            if (state.isMultiSelectMode) {
                TopAppBar(
                    title = { Text("${state.selectedPaths.size} selected", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = { viewModel.clearMultiSelection() }) {
                            Icon(Icons.Default.Close, contentDescription = "Cancel selection")
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.selectAllEntries(visibleEntries.map { it.path }) }) {
                            Icon(Icons.Default.SelectAll, contentDescription = "Select All")
                        }
                        IconButton(onClick = {
                            val selected = state.entries.filter { it.path in state.selectedPaths }
                            viewModel.stageCopy(selected)
                        }) {
                            Icon(Icons.Default.FileCopy, contentDescription = "Copy Selected")
                        }
                        IconButton(onClick = {
                            val selected = state.entries.filter { it.path in state.selectedPaths }
                            viewModel.stageCut(selected)
                        }) {
                            Icon(Icons.Default.ContentCut, contentDescription = "Cut Selected")
                        }
                        IconButton(onClick = { dialogState = FileDialogState.BatchDelete }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete Selected", tint = RiskHigh)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                )
            } else {
                TopAppBar(
                    title = {
                        Column {
                            Text("SD Card Manager", fontWeight = FontWeight.Bold)
                            val storageLabel = state.storageInfo?.let { info ->
                                val extTotal = info.externalTotal
                                val extFree = info.externalFree
                                when {
                                    !info.hasSdCard -> "${state.currentPath} • No SD card"
                                    extTotal != null && extTotal > 0L && extFree != null ->
                                        "${state.currentPath} • ${formatFileSize(extFree)} free / ${formatFileSize(extTotal)}"
                                    else -> state.currentPath
                                }
                            } ?: state.currentPath
                            Text(
                                storageLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        if (state.currentPath != "/" && state.currentPath != "/int") {
                            IconButton(onClick = { viewModel.navigateUp() }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Up")
                            }
                        }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(Icons.Default.Sort, contentDescription = "Sort")
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                FileSortField.entries.forEach { field ->
                                    val isCurrent = state.sortField == field
                                    DropdownMenuItem(
                                        text = {
                                            val arrow = if (isCurrent) (if (state.sortAscending) " ↑" else " ↓") else ""
                                            Text("Sort by ${field.label}$arrow")
                                        },
                                        leadingIcon = {
                                            if (isCurrent) {
                                                Icon(Icons.Default.Check, contentDescription = null, tint = BaiPrimary)
                                            }
                                        },
                                        onClick = {
                                            showSortMenu = false
                                            viewModel.setSort(field)
                                        }
                                    )
                                }
                            }
                        }

                        Box {
                            IconButton(onClick = { showCreateMenu = true }) {
                                Icon(Icons.Default.CreateNewFolder, contentDescription = "New or Upload", tint = BaiPrimary)
                            }
                            DropdownMenu(
                                expanded = showCreateMenu,
                                onDismissRequest = { showCreateMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("New Folder") },
                                    leadingIcon = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                                    onClick = {
                                        showCreateMenu = false
                                        dialogState = FileDialogState.CreateFolder
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("New File") },
                                    leadingIcon = { Icon(Icons.Default.NoteAdd, contentDescription = null) },
                                    onClick = {
                                        showCreateMenu = false
                                        dialogState = FileDialogState.CreateFile
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Upload from Phone") },
                                    leadingIcon = { Icon(Icons.Default.UploadFile, contentDescription = null) },
                                    onClick = {
                                        showCreateMenu = false
                                        importLauncher.launch(arrayOf("*/*"))
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Go to Path...") },
                                    leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                                    onClick = {
                                        showCreateMenu = false
                                        dialogState = FileDialogState.GoToPath
                                    }
                                )
                            }
                        }

                        IconButton(onClick = { viewModel.refresh() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (state.isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = BaiPrimary
                )
            }

            // Clickable breadcrumb bar
            PathBreadcrumbBar(
                currentPath = state.currentPath,
                itemCount = visibleEntries.size,
                onNavigate = { viewModel.navigateToPath(it) },
                onGoToPath = { dialogState = FileDialogState.GoToPath }
            )

            // Quick-jump SD directories
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 2.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(SD_QUICK_DIRS) { (label, dirPath) ->
                    FilterChip(
                        selected = state.currentPath.equals(dirPath, ignoreCase = true),
                        onClick = { viewModel.navigateToPath(dirPath) },
                        label = { Text(label) }
                    )
                }
            }

            // Search box
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { viewModel.updateSearchQuery(it) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                placeholder = { Text("Filter files & folders in ${state.currentPath}...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            // Clipboard Paste Banner
            state.clipboard?.let { clip ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = BaiPrimary.copy(alpha = 0.14f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            if (clip.operation == ClipboardOp.CUT) Icons.Default.ContentCut else Icons.Default.FileCopy,
                            contentDescription = null,
                            tint = BaiPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "${clip.entries.size} item(s) ready to ${if (clip.operation == ClipboardOp.CUT) "move" else "copy"}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        TextButton(
                            onClick = { viewModel.pasteClipboardHere() },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                        ) {
                            Text("Paste Here", fontWeight = FontWeight.SemiBold)
                        }
                        IconButton(onClick = { viewModel.clearClipboard() }, modifier = Modifier.size(22.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Clear clipboard", modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Status / Local Notice / Error banners
            val activeNotice = state.statusMessage ?: localNotice
            activeNotice?.let { msg ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = BaiAccent.copy(alpha = 0.16f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(msg, color = BaiAccent, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = {
                                localNotice = null
                                viewModel.clearMessages()
                            },
                            modifier = Modifier.size(20.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = BaiAccent, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            state.error?.let { err ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = RiskHigh.copy(alpha = 0.2f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(err, color = RiskHigh, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        IconButton(onClick = { viewModel.clearMessages() }, modifier = Modifier.size(20.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = RiskHigh, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // Directory contents
            Box(modifier = Modifier.weight(1f)) {
                if (state.isLoading && state.entries.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = BaiPrimary)
                    }
                } else if (visibleEntries.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Default.FolderOff,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                if (state.searchQuery.isNotBlank()) "No matches for \"${state.searchQuery}\"" else "Empty directory",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { dialogState = FileDialogState.CreateFolder }) {
                                    Text("New Folder")
                                }
                                Button(onClick = { dialogState = FileDialogState.CreateFile }) {
                                    Text("New File")
                                }
                                OutlinedButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                                    Text("Upload")
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(visibleEntries, key = { it.path }) { entry ->
                            FileEntryItem(
                                entry = entry,
                                isSelected = state.selectedFile?.path == entry.path,
                                isMultiSelectMode = state.isMultiSelectMode,
                                isChecked = entry.path in state.selectedPaths,
                                onClick = { viewModel.onEntryClick(entry) },
                                onLongClick = { viewModel.toggleEntrySelection(entry) },
                                onCopyToClipboard = { viewModel.stageCopy(listOf(entry)) },
                                onCutToClipboard = { viewModel.stageCut(listOf(entry)) },
                                onRename = { dialogState = FileDialogState.Rename(entry) },
                                onMove = { dialogState = FileDialogState.Move(entry) },
                                onCopy = { dialogState = FileDialogState.Copy(entry) },
                                onExport = { triggerExport(entry) },
                                onProperties = { dialogState = FileDialogState.Properties(entry) },
                                onDelete = { dialogState = FileDialogState.Delete(entry) }
                            )
                        }
                    }
                }
            }
        }
    }

    // View & Edit Modal Sheet
    state.selectedFile?.let { file ->
        FileEditorSheet(
            file = file,
            content = state.fileContent,
            hexPreview = state.hexPreview,
            isBinaryFile = state.isBinaryFile,
            byteCount = state.fileBytes?.size?.toLong() ?: file.size,
            isLoading = state.isLoading,
            isSaving = state.isSaving,
            isEditing = state.isEditing,
            onStartEdit = { viewModel.setEditing(true) },
            onCancelEdit = { viewModel.setEditing(false) },
            onSave = { updated -> viewModel.saveSelectedFile(updated) },
            onSaveAs = { updated ->
                dialogState = FileDialogState.SaveAs(updated, "copy_${file.name}")
            },
            onExport = { triggerExport(file) },
            onRename = { dialogState = FileDialogState.Rename(file) },
            onDelete = { dialogState = FileDialogState.Delete(file) },
            onDismiss = { viewModel.clearSelection() }
        )
    }

    // Management Dialogs
    when (val dlg = dialogState) {
        FileDialogState.CreateFolder -> {
            SingleInputDialog(
                title = "New Folder",
                label = "Folder name",
                initialValue = "",
                confirmLabel = "Create",
                onConfirm = { name ->
                    dialogState = null
                    viewModel.createFolder(name)
                },
                onDismiss = { dialogState = null }
            )
        }
        FileDialogState.CreateFile -> {
            CreateFileDialog(
                currentPath = state.currentPath,
                onConfirm = { name, content ->
                    dialogState = null
                    viewModel.createFile(name, content)
                },
                onDismiss = { dialogState = null }
            )
        }
        FileDialogState.GoToPath -> {
            SingleInputDialog(
                title = "Go to Path",
                label = "SD card directory path",
                initialValue = state.currentPath,
                confirmLabel = "Open",
                onConfirm = { path ->
                    dialogState = null
                    viewModel.navigateToPath(path)
                },
                onDismiss = { dialogState = null }
            )
        }
        FileDialogState.BatchDelete -> {
            AlertDialog(
                onDismissRequest = { dialogState = null },
                title = { Text("Delete ${state.selectedPaths.size} item(s)?") },
                text = { Text("This will permanently delete all selected files and folders (recursively) from the LilyGO SD card.") },
                confirmButton = {
                    Button(
                        onClick = {
                            dialogState = null
                            viewModel.deleteSelectedEntries()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RiskHigh)
                    ) {
                        Text("Delete All")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { dialogState = null }) {
                        Text("Cancel")
                    }
                }
            )
        }
        is FileDialogState.SaveAs -> {
            SingleInputDialog(
                title = "Save Copy As",
                label = "Filename or full /... path",
                initialValue = dlg.suggestedName,
                confirmLabel = "Save",
                onConfirm = { target ->
                    dialogState = null
                    viewModel.saveSelectedFileAs(target, dlg.content)
                },
                onDismiss = { dialogState = null }
            )
        }
        is FileDialogState.Rename -> {
            SingleInputDialog(
                title = "Rename ${if (dlg.entry.isDirectory) "Folder" else "File"}",
                label = "New name",
                initialValue = dlg.entry.name,
                confirmLabel = "Rename",
                onConfirm = { newName ->
                    dialogState = null
                    viewModel.renameEntry(dlg.entry, newName)
                },
                onDismiss = { dialogState = null }
            )
        }
        is FileDialogState.Move -> {
            SingleInputDialog(
                title = "Move ${dlg.entry.name}",
                label = "Destination path (or folder ending with /)",
                initialValue = dlg.entry.path,
                confirmLabel = "Move",
                onConfirm = { dest ->
                    dialogState = null
                    viewModel.moveEntry(dlg.entry, dest)
                },
                onDismiss = { dialogState = null }
            )
        }
        is FileDialogState.Copy -> {
            val defaultCopyPath = "${dlg.entry.path.substringBeforeLast('/')}/copy_${dlg.entry.name}"
            SingleInputDialog(
                title = "Copy ${dlg.entry.name}",
                label = "Destination path (or folder ending with /)",
                initialValue = defaultCopyPath,
                confirmLabel = "Copy",
                onConfirm = { dest ->
                    dialogState = null
                    viewModel.copyEntry(dlg.entry, dest)
                },
                onDismiss = { dialogState = null }
            )
        }
        is FileDialogState.Properties -> {
            val entry = dlg.entry
            AlertDialog(
                onDismissRequest = { dialogState = null },
                title = { Text(entry.name) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Type: ${if (entry.isDirectory) "Directory" else "File"}", style = MaterialTheme.typography.bodyMedium)
                        Text("Path: ${entry.path}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        if (!entry.isDirectory) {
                            Text("Size: ${formatFileSize(entry.size)} (${entry.size} bytes)", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { dialogState = null }) {
                        Text("Close")
                    }
                }
            )
        }
        is FileDialogState.Delete -> {
            AlertDialog(
                onDismissRequest = { dialogState = null },
                title = { Text("Delete ${if (dlg.entry.isDirectory) "Folder" else "File"}?") },
                text = {
                    Text(
                        if (dlg.entry.isDirectory) {
                            "Recursively delete folder \"${dlg.entry.name}\" and all contents at ${dlg.entry.path}?"
                        } else {
                            "Delete \"${dlg.entry.name}\" (${dlg.entry.path}) from the LilyGO SD card?"
                        }
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            dialogState = null
                            viewModel.deleteEntry(dlg.entry)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = RiskHigh)
                    ) {
                        Text("Delete")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { dialogState = null }) {
                        Text("Cancel")
                    }
                }
            )
        }
        null -> Unit
    }
}

@Composable
private fun PathBreadcrumbBar(
    currentPath: String,
    itemCount: Int,
    onNavigate: (String) -> Unit,
    onGoToPath: () -> Unit
) {
    val segments = remember(currentPath) {
        val parts = currentPath.trim('/').split('/').filter { it.isNotEmpty() }
        val built = mutableListOf("SD Root" to "/")
        var acc = ""
        for (part in parts) {
            acc = "$acc/$part"
            built.add(part to acc)
        }
        built
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically
        ) {
            segments.forEachIndexed { index, (label, path) ->
                if (index > 0) {
                    Text(
                        text = " / ",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val isLast = index == segments.lastIndex
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isLast) FontWeight.Bold else FontWeight.Normal,
                    color = if (isLast) BaiPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(enabled = !isLast) { onNavigate(path) }
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                )
            }
        }
        Text(
            text = "$itemCount items",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp)
        )
        IconButton(onClick = onGoToPath, modifier = Modifier.size(28.dp)) {
            Icon(
                Icons.Default.EditLocationAlt,
                contentDescription = "Go to Path",
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileEntryItem(
    entry: FileEntry,
    isSelected: Boolean,
    isMultiSelectMode: Boolean,
    isChecked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopyToClipboard: () -> Unit,
    onCutToClipboard: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onProperties: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val highlighted = isSelected || isChecked

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(12.dp),
        color = if (highlighted) BaiPrimary.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant,
        border = if (highlighted) BorderStroke(1.dp, BaiPrimary) else null
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(getFileIconColor(entry)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = getFileIcon(entry),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (entry.isDirectory) "Directory" else formatFileSize(entry.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isMultiSelectMode) {
                Checkbox(
                    checked = isChecked,
                    onCheckedChange = { onLongClick() }
                )
            } else {
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Actions")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(if (entry.isDirectory) "Open Folder" else "View / Edit") },
                            leadingIcon = { Icon(if (entry.isDirectory) Icons.Default.FolderOpen else Icons.Default.Edit, contentDescription = null) },
                            onClick = { menuExpanded = false; onClick() }
                        )
                        DropdownMenuItem(
                            text = { Text("Copy to Clipboard") },
                            leadingIcon = { Icon(Icons.Default.FileCopy, contentDescription = null) },
                            onClick = { menuExpanded = false; onCopyToClipboard() }
                        )
                        DropdownMenuItem(
                            text = { Text("Cut to Clipboard") },
                            leadingIcon = { Icon(Icons.Default.ContentCut, contentDescription = null) },
                            onClick = { menuExpanded = false; onCutToClipboard() }
                        )
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                            onClick = { menuExpanded = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("Move to Path...") },
                            leadingIcon = { Icon(Icons.Default.DriveFileMove, contentDescription = null) },
                            onClick = { menuExpanded = false; onMove() }
                        )
                        DropdownMenuItem(
                            text = { Text("Copy to Path...") },
                            leadingIcon = { Icon(Icons.Default.CopyAll, contentDescription = null) },
                            onClick = { menuExpanded = false; onCopy() }
                        )
                        if (!entry.isDirectory) {
                            DropdownMenuItem(
                                text = { Text("Export to Phone") },
                                leadingIcon = { Icon(Icons.Default.Download, contentDescription = null) },
                                onClick = { menuExpanded = false; onExport() }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Properties") },
                            leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                            onClick = { menuExpanded = false; onProperties() }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = RiskHigh) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = RiskHigh) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileEditorSheet(
    file: FileEntry,
    content: String?,
    hexPreview: String?,
    isBinaryFile: Boolean,
    byteCount: Long,
    isLoading: Boolean,
    isSaving: Boolean,
    isEditing: Boolean,
    onStartEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onSave: (String) -> Unit,
    onSaveAs: (String) -> Unit,
    onExport: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var draftContent by remember(file.path, content) { mutableStateOf(content.orEmpty()) }
    var showHexMode by remember(file.path, isBinaryFile) { mutableStateOf(isBinaryFile) }
    var showUnsavedDialog by remember { mutableStateOf(false) }

    val hasUnsavedChanges = isEditing && draftContent != content.orEmpty()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun attemptDismiss() {
        if (hasUnsavedChanges) {
            showUnsavedDialog = true
        } else {
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { attemptDismiss() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val metaLabel = if (isBinaryFile) {
                        "${formatFileSize(byteCount)} • Binary • ${file.path}"
                    } else {
                        val lineCount = (if (isEditing) draftContent else content.orEmpty()).lines().size
                        "${formatFileSize(byteCount)} • $lineCount lines • ${file.path}"
                    }
                    Text(
                        text = metaLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row {
                    if (!isEditing) {
                        if (!isBinaryFile && hexPreview != null) {
                            IconButton(onClick = { showHexMode = !showHexMode }) {
                                Icon(
                                    if (showHexMode) Icons.Default.Code else Icons.Default.Hexagon,
                                    contentDescription = if (showHexMode) "Text View" else "Hex View"
                                )
                            }
                        }
                        val copyable = if (showHexMode) hexPreview else content
                        if (copyable != null) {
                            IconButton(onClick = { clipboard.setText(AnnotatedString(copyable)) }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy Text")
                            }
                        }
                        if (!isBinaryFile && content != null) {
                            IconButton(onClick = {
                                showHexMode = false
                                onStartEdit()
                            }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit File", tint = BaiPrimary)
                            }
                        }
                        IconButton(onClick = onExport) {
                            Icon(Icons.Default.Download, contentDescription = "Export to Phone")
                        }
                    }
                    IconButton(onClick = onRename) {
                        Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Rename")
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = RiskHigh)
                    }
                    IconButton(onClick = { attemptDismiss() }) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(10.dp))

            if (isLoading && content == null && hexPreview == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = BaiPrimary)
                }
            } else if (isEditing) {
                OutlinedTextField(
                    value = draftContent,
                    onValueChange = { draftContent = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 240.dp, max = 420.dp),
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                    label = { Text("Editing ${file.name}") }
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            if (hasUnsavedChanges) {
                                showUnsavedDialog = true
                            } else {
                                draftContent = content.orEmpty()
                                onCancelEdit()
                            }
                        },
                        enabled = !isSaving,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel")
                    }
                    OutlinedButton(
                        onClick = { onSaveAs(draftContent) },
                        enabled = !isSaving,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save As")
                    }
                    Button(
                        onClick = { onSave(draftContent) },
                        enabled = !isSaving,
                        modifier = Modifier.weight(1.2f),
                        colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(if (isSaving) "Saving..." else "Save")
                    }
                }
            } else {
                if (isBinaryFile) {
                    Text(
                        text = "Binary file preview (read-only hex dump). Export to phone to edit externally.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
                val displayText = if (showHexMode) {
                    hexPreview.orEmpty()
                } else {
                    content.orEmpty().ifEmpty { "(empty file)" }
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 420.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Box(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp)
                    ) {
                        Text(
                            text = displayText,
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            fontSize = if (showHexMode) 12.sp else 13.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showUnsavedDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { Text("Discard unsaved changes?") },
            text = { Text("You have unsaved edits to ${file.name}.") },
            confirmButton = {
                Button(
                    onClick = {
                        showUnsavedDialog = false
                        draftContent = content.orEmpty()
                        onCancelEdit()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RiskHigh)
                ) {
                    Text("Discard")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUnsavedDialog = false }) {
                    Text("Keep Editing")
                }
            }
        )
    }
}

@Composable
private fun SingleInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(value) },
                enabled = value.isNotBlank()
            ) {
                Text(confirmLabel)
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
private fun CreateFileDialog(
    currentPath: String,
    onConfirm: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var fileName by remember { mutableStateOf("new_file.txt") }
    var content by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create File in $currentPath") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it },
                    label = { Text("Filename (e.g. script.txt, portal.html)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Initial content") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 220.dp),
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(fileName, content) },
                enabled = fileName.isNotBlank()
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun resolveDisplayName(resolver: android.content.ContentResolver, uri: Uri): String? {
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) return cursor.getString(idx)
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')
}

private fun getFileIcon(entry: FileEntry) = when {
    entry.isDirectory -> Icons.Default.Folder
    entry.name.endsWith(".sub", true) -> Icons.Default.Sensors
    entry.name.endsWith(".ir", true) -> Icons.Default.SettingsRemote
    entry.name.endsWith(".nfc", true) -> Icons.Default.Nfc
    entry.name.endsWith(".rfid", true) -> Icons.Default.Contactless
    entry.name.endsWith(".fap", true) -> Icons.Default.Apps
    entry.name.endsWith(".js", true) -> Icons.Default.Code
    entry.name.endsWith(".html", true) || entry.name.endsWith(".htm", true) -> Icons.Default.Language
    entry.name.endsWith(".txt", true) -> Icons.Default.Description
    entry.name.endsWith(".log", true) -> Icons.Default.Article
    else -> Icons.Default.InsertDriveFile
}

private fun getFileIconColor(entry: FileEntry) = when {
    entry.isDirectory -> BaiSecondary
    entry.name.endsWith(".sub", true) -> RiskMedium
    entry.name.endsWith(".ir", true) -> RiskHigh
    entry.name.endsWith(".nfc", true) -> BaiAccent
    entry.name.endsWith(".rfid", true) -> RiskBlocked
    entry.name.endsWith(".fap", true) || entry.name.endsWith(".js", true) -> BaiPrimary
    else -> BaiSecondary
}

private fun formatFileSize(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        bytes < 1024 * 1024 * 1024 -> "${bytes / (1024 * 1024)} MB"
        else -> "${bytes / (1024 * 1024 * 1024)} GB"
    }
}
