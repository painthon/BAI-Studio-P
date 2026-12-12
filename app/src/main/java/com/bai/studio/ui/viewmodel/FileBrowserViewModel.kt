package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ble.DeviceFileSystem
import com.bai.studio.domain.model.FileEntry
import com.bai.studio.domain.model.StorageInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class FileSortField(val label: String) {
    NAME("Name"),
    SIZE("Size"),
    TYPE("Type")
}

enum class ClipboardOp {
    COPY,
    CUT
}

data class FileClipboard(
    val entries: List<FileEntry>,
    val operation: ClipboardOp
)

data class FileBrowserState(
    val currentPath: String = "/",
    val entries: List<FileEntry> = emptyList(),
    val searchQuery: String = "",
    val sortField: FileSortField = FileSortField.NAME,
    val sortAscending: Boolean = true,
    val storageInfo: StorageInfo? = null,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val error: String? = null,
    val statusMessage: String? = null,
    val pathHistory: List<String> = listOf("/"),
    val selectedFile: FileEntry? = null,
    val fileContent: String? = null,
    val fileBytes: ByteArray? = null,
    val isBinaryFile: Boolean = false,
    val hexPreview: String? = null,
    val isEditing: Boolean = false,
    val selectedPaths: Set<String> = emptySet(),
    val clipboard: FileClipboard? = null
) {
    val isMultiSelectMode: Boolean get() = selectedPaths.isNotEmpty()
}

@HiltViewModel
class FileBrowserViewModel @Inject constructor(
    private val fileSystem: DeviceFileSystem
) : ViewModel() {

    internal var computeDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Default

    private val _state = MutableStateFlow(FileBrowserState())
    val state: StateFlow<FileBrowserState> = _state.asStateFlow()

    init {
        loadDirectory("/")
        refreshStorageInfo()
    }

    fun loadDirectory(path: String) {
        val normalized = normalizeDirPath(path)
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isLoading = true,
                    error = null,
                    selectedFile = null,
                    fileContent = null,
                    fileBytes = null,
                    isBinaryFile = false,
                    hexPreview = null,
                    isEditing = false,
                    selectedPaths = emptySet()
                )
            }

            fileSystem.listDirectory(normalized)
                .onSuccess { entries ->
                    _state.update { state ->
                        val sortedEntries = sortEntries(entries, state.sortField, state.sortAscending)
                        val newHistory = if (normalized != state.currentPath) {
                            state.pathHistory + normalized
                        } else {
                            state.pathHistory
                        }
                        state.copy(
                            currentPath = normalized,
                            entries = sortedEntries,
                            isLoading = false,
                            pathHistory = newHistory
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(isLoading = false, error = error.message ?: "Failed to list $normalized") }
                }
        }
    }

    fun refreshStorageInfo() {
        viewModelScope.launch {
            fileSystem.getStorageInfo().onSuccess { info ->
                _state.update { it.copy(storageInfo = info) }
            }
        }
    }

    fun navigateUp(): Boolean {
        val currentPath = _state.value.currentPath
        if (currentPath == "/" || currentPath == "/int") {
            return false
        }
        val parentPath = currentPath.substringBeforeLast("/").ifEmpty { "/" }
        loadDirectory(parentPath)
        return true
    }

    fun navigateBack(): Boolean {
        val history = _state.value.pathHistory
        if (history.size <= 1) return false

        val newHistory = history.dropLast(1)
        val previousPath = newHistory.lastOrNull() ?: "/"

        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null, selectedPaths = emptySet()) }

            fileSystem.listDirectory(previousPath)
                .onSuccess { entries ->
                    _state.update { state ->
                        state.copy(
                            currentPath = previousPath,
                            entries = sortEntries(entries, state.sortField, state.sortAscending),
                            isLoading = false,
                            pathHistory = newHistory
                        )
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(isLoading = false, error = error.message) }
                }
        }
        return true
    }

    fun updateSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    fun setSort(field: FileSortField) {
        _state.update { state ->
            val ascending = if (state.sortField == field) !state.sortAscending else true
            state.copy(
                sortField = field,
                sortAscending = ascending,
                entries = sortEntries(state.entries, field, ascending)
            )
        }
    }

    fun onEntryClick(entry: FileEntry) {
        if (_state.value.isMultiSelectMode) {
            toggleEntrySelection(entry)
            return
        }
        if (entry.isDirectory) {
            loadDirectory(entry.path)
        } else {
            selectFile(entry)
        }
    }

    fun toggleEntrySelection(entry: FileEntry) {
        _state.update { state ->
            val updated = state.selectedPaths.toMutableSet()
            if (!updated.add(entry.path)) {
                updated.remove(entry.path)
            }
            state.copy(selectedPaths = updated)
        }
    }

    fun selectAllEntries(paths: List<String>) {
        _state.update { it.copy(selectedPaths = paths.toSet()) }
    }

    fun clearMultiSelection() {
        _state.update { it.copy(selectedPaths = emptySet()) }
    }

    private fun selectFile(entry: FileEntry) {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    selectedFile = entry,
                    fileContent = null,
                    fileBytes = null,
                    isBinaryFile = false,
                    hexPreview = null,
                    isEditing = false,
                    isLoading = true,
                    error = null
                )
            }

            fileSystem.readFileBytes(entry.path)
                .onSuccess { bytes ->
                    val (binary, text, hex) = kotlinx.coroutines.withContext(computeDispatcher) {
                        val isBin = isLikelyBinary(entry.name, bytes)
                        val decodedText = if (!isBin) String(bytes, Charsets.UTF_8) else null
                        val dump = formatHexDump(bytes)
                        Triple(isBin, decodedText, dump)
                    }
                    _state.update {
                        it.copy(
                            fileBytes = bytes,
                            fileContent = text,
                            isBinaryFile = binary,
                            hexPreview = hex,
                            isLoading = false
                        )
                    }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            error = error.message ?: "Failed to read ${entry.name}",
                            isLoading = false
                        )
                    }
                }
        }
    }

    fun setEditing(editing: Boolean) {
        if (_state.value.isBinaryFile && editing) {
            _state.update { it.copy(error = "Binary files cannot be edited as text. Export to edit externally.") }
            return
        }
        _state.update { it.copy(isEditing = editing) }
    }

    fun saveSelectedFile(newContent: String) {
        val file = _state.value.selectedFile ?: return
        viewModelScope.launch {
            _state.update { it.copy(isSaving = true, error = null, statusMessage = null) }
            fileSystem.writeFile(file.path, newContent)
                .onSuccess { bytesWritten ->
                    val bytes = newContent.toByteArray(Charsets.UTF_8)
                    val updatedEntry = file.copy(size = bytesWritten)
                    _state.update {
                        it.copy(
                            isSaving = false,
                            isEditing = false,
                            selectedFile = updatedEntry,
                            fileContent = newContent,
                            fileBytes = bytes,
                            isBinaryFile = false,
                            hexPreview = formatHexDump(bytes),
                            statusMessage = "Saved ${file.name} ($bytesWritten B)"
                        )
                    }
                    refreshDirectoryOnly()
                    refreshStorageInfo()
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isSaving = false,
                            error = error.message ?: "Failed to save ${file.name}"
                        )
                    }
                }
        }
    }

    fun saveSelectedFileAs(targetPathOrName: String, content: String) {
        val trimmed = targetPathOrName.trim()
        if (trimmed.isEmpty()) {
            _state.update { it.copy(error = "Target filename or path required") }
            return
        }
        val resolvedPath = if (trimmed.contains('/')) {
            trimmed
        } else {
            val clean = sanitizeLeafName(trimmed) ?: run {
                _state.update { it.copy(error = "Invalid filename") }
                return
            }
            joinChildPath(_state.value.currentPath, clean)
        }

        viewModelScope.launch {
            _state.update { it.copy(isSaving = true, error = null, statusMessage = null) }
            fileSystem.writeFile(resolvedPath, content)
                .onSuccess { bytesWritten ->
                    val name = resolvedPath.substringAfterLast('/')
                    val bytes = content.toByteArray(Charsets.UTF_8)
                    val newEntry = FileEntry(name = name, path = resolvedPath, isDirectory = false, size = bytesWritten)
                    _state.update {
                        it.copy(
                            isSaving = false,
                            isEditing = false,
                            selectedFile = newEntry,
                            fileContent = content,
                            fileBytes = bytes,
                            isBinaryFile = false,
                            hexPreview = formatHexDump(bytes),
                            statusMessage = "Saved copy as $name ($bytesWritten B)"
                        )
                    }
                    refreshDirectoryOnly()
                    refreshStorageInfo()
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isSaving = false,
                            error = error.message ?: "Failed to save $resolvedPath"
                        )
                    }
                }
        }
    }

    fun createFolder(folderName: String) {
        val clean = sanitizeLeafName(folderName) ?: run {
            _state.update { it.copy(error = "Invalid folder name") }
            return
        }
        val targetPath = joinChildPath(_state.value.currentPath, clean)
        runMutation("Created folder $clean") {
            fileSystem.createDirectory(targetPath)
        }
    }

    fun createFile(fileName: String, initialContent: String) {
        val clean = sanitizeLeafName(fileName) ?: run {
            _state.update { it.copy(error = "Invalid file name") }
            return
        }
        val targetPath = joinChildPath(_state.value.currentPath, clean)
        runMutation("Created $clean") {
            fileSystem.writeFile(targetPath, initialContent)
        }
    }

    fun importFile(fileName: String, bytes: ByteArray) {
        val clean = sanitizeLeafName(fileName) ?: run {
            _state.update { it.copy(error = "Invalid import filename") }
            return
        }
        val targetPath = joinChildPath(_state.value.currentPath, clean)
        runMutation("Uploaded $clean (${bytes.size} B)") {
            fileSystem.writeFileBytes(targetPath, bytes)
        }
    }

    fun exportFile(entry: FileEntry, onBytesReady: (Result<ByteArray>) -> Unit) {
        val cachedBytes = _state.value.takeIf { it.selectedFile?.path == entry.path }?.fileBytes
        if (cachedBytes != null) {
            onBytesReady(Result.success(cachedBytes))
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val result = fileSystem.readFileBytes(entry.path)
            _state.update {
                it.copy(
                    isLoading = false,
                    error = result.exceptionOrNull()?.message
                )
            }
            onBytesReady(result)
        }
    }

    fun renameEntry(entry: FileEntry, newName: String) {
        val clean = sanitizeLeafName(newName) ?: run {
            _state.update { it.copy(error = "Invalid target name") }
            return
        }
        runMutation("Renamed ${entry.name} -> $clean") {
            fileSystem.rename(entry.path, clean)
        }
    }

    fun moveEntry(entry: FileEntry, destinationPath: String) {
        val cleanDest = destinationPath.trim()
        if (cleanDest.isBlank()) {
            _state.update { it.copy(error = "Destination path required") }
            return
        }
        val resolvedDest = if (cleanDest.endsWith("/")) {
            "${cleanDest.trimEnd('/')}/${entry.name}"
        } else {
            cleanDest
        }
        runMutation("Moved ${entry.name} -> $resolvedDest") {
            fileSystem.move(entry.path, resolvedDest)
        }
    }

    fun copyEntry(entry: FileEntry, destinationPath: String) {
        val cleanDest = destinationPath.trim()
        if (cleanDest.isBlank()) {
            _state.update { it.copy(error = "Destination path required") }
            return
        }
        val resolvedDest = if (cleanDest.endsWith("/")) {
            "${cleanDest.trimEnd('/')}/${entry.name}"
        } else {
            cleanDest
        }
        runMutation("Copied ${entry.name} -> $resolvedDest") {
            copyEntryInternal(entry, resolvedDest)
        }
    }

    fun deleteEntry(entry: FileEntry) {
        runMutation("Deleted ${entry.name}", clearSelectionIfMatching = entry.path) {
            fileSystem.delete(entry.path, recursive = entry.isDirectory)
        }
    }

    fun stageCopy(entries: List<FileEntry>) {
        if (entries.isEmpty()) return
        _state.update {
            it.copy(
                clipboard = FileClipboard(entries, ClipboardOp.COPY),
                selectedPaths = emptySet(),
                statusMessage = "Copied ${entries.size} item(s) to clipboard"
            )
        }
    }

    fun stageCut(entries: List<FileEntry>) {
        if (entries.isEmpty()) return
        _state.update {
            it.copy(
                clipboard = FileClipboard(entries, ClipboardOp.CUT),
                selectedPaths = emptySet(),
                statusMessage = "Cut ${entries.size} item(s) — navigate to destination and Paste"
            )
        }
    }

    fun clearClipboard() {
        _state.update { it.copy(clipboard = null) }
    }

    fun pasteClipboardHere() {
        val clip = _state.value.clipboard ?: return
        val destDir = _state.value.currentPath
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null, statusMessage = null) }
            var successCount = 0
            var lastError: String? = null

            for (entry in clip.entries) {
                val targetPath = joinChildPath(destDir, entry.name)
                if (targetPath == entry.path && clip.operation == ClipboardOp.CUT) {
                    successCount++
                    continue
                }
                val finalDest = if (targetPath == entry.path && clip.operation == ClipboardOp.COPY) {
                    joinChildPath(destDir, "copy_${entry.name}")
                } else {
                    targetPath
                }

                val result = when (clip.operation) {
                    ClipboardOp.COPY -> copyEntryInternal(entry, finalDest)
                    ClipboardOp.CUT -> fileSystem.move(entry.path, finalDest)
                }
                if (result.isSuccess) {
                    successCount++
                } else {
                    lastError = result.exceptionOrNull()?.message ?: "Failed on ${entry.name}"
                }
            }

            _state.update {
                it.copy(
                    isLoading = false,
                    clipboard = if (clip.operation == ClipboardOp.CUT && lastError == null) null else it.clipboard,
                    statusMessage = if (successCount > 0) {
                        val verb = if (clip.operation == ClipboardOp.CUT) "Moved" else "Copied"
                        "$verb $successCount/${clip.entries.size} item(s) to $destDir"
                    } else null,
                    error = lastError
                )
            }
            refreshDirectoryOnly()
            refreshStorageInfo()
        }
    }

    fun deleteSelectedEntries() {
        val state = _state.value
        val targets = state.entries.filter { it.path in state.selectedPaths }
        if (targets.isEmpty()) return

        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null, statusMessage = null) }
            var deletedCount = 0
            var lastError: String? = null
            for (entry in targets) {
                val res = fileSystem.delete(entry.path, recursive = entry.isDirectory)
                if (res.isSuccess) {
                    deletedCount++
                } else {
                    lastError = res.exceptionOrNull()?.message ?: "Failed to delete ${entry.name}"
                }
            }
            _state.update {
                it.copy(
                    isLoading = false,
                    selectedPaths = emptySet(),
                    statusMessage = if (deletedCount > 0) "Deleted $deletedCount/${targets.size} item(s)" else null,
                    error = lastError
                )
            }
            refreshDirectoryOnly()
            refreshStorageInfo()
        }
    }

    fun clearSelection() {
        _state.update {
            it.copy(
                selectedFile = null,
                fileContent = null,
                fileBytes = null,
                isBinaryFile = false,
                hexPreview = null,
                isEditing = false
            )
        }
    }

    fun clearMessages() {
        _state.update { it.copy(error = null, statusMessage = null) }
    }

    fun refresh() {
        loadDirectory(_state.value.currentPath)
        refreshStorageInfo()
    }

    fun navigateToPath(path: String) {
        loadDirectory(path)
    }

    private suspend fun copyEntryInternal(entry: FileEntry, destPath: String): Result<Unit> {
        if (!entry.isDirectory) {
            return fileSystem.copy(entry.path, destPath)
        }
        val mkdirRes = fileSystem.createDirectory(destPath)
        if (mkdirRes.isFailure) return mkdirRes
        val children = fileSystem.listDirectory(entry.path).getOrElse { return Result.failure(it) }
        for (child in children) {
            val childDest = joinChildPath(destPath, child.name)
            val res = copyEntryInternal(child, childDest)
            if (res.isFailure) return res
        }
        return Result.success(Unit)
    }

    private fun runMutation(
        successMessage: String,
        clearSelectionIfMatching: String? = null,
        block: suspend () -> Result<Any>
    ) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null, statusMessage = null) }
            block()
                .onSuccess {
                    _state.update { state ->
                        val shouldClear = clearSelectionIfMatching != null &&
                            state.selectedFile?.path == clearSelectionIfMatching
                        state.copy(
                            isLoading = false,
                            statusMessage = successMessage,
                            selectedFile = if (shouldClear) null else state.selectedFile,
                            fileContent = if (shouldClear) null else state.fileContent,
                            fileBytes = if (shouldClear) null else state.fileBytes,
                            isBinaryFile = if (shouldClear) false else state.isBinaryFile,
                            hexPreview = if (shouldClear) null else state.hexPreview,
                            isEditing = if (shouldClear) false else state.isEditing
                        )
                    }
                    refreshDirectoryOnly()
                    refreshStorageInfo()
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            error = error.message ?: "Operation failed"
                        )
                    }
                }
        }
    }

    private suspend fun refreshDirectoryOnly() {
        val current = _state.value.currentPath
        fileSystem.listDirectory(current).onSuccess { entries ->
            _state.update { state ->
                state.copy(entries = sortEntries(entries, state.sortField, state.sortAscending))
            }
        }
    }

    private fun sortEntries(
        entries: List<FileEntry>,
        field: FileSortField,
        ascending: Boolean
    ): List<FileEntry> {
        val itemComparator: Comparator<FileEntry> = when (field) {
            FileSortField.NAME -> compareBy { it.name.lowercase() }
            FileSortField.SIZE -> compareBy<FileEntry> { it.size }.thenBy { it.name.lowercase() }
            FileSortField.TYPE -> compareBy<FileEntry> { it.name.substringAfterLast('.', "").lowercase() }
                .thenBy { it.name.lowercase() }
        }
        val directedComparator = if (ascending) itemComparator else itemComparator.reversed()
        return entries.sortedWith(
            compareByDescending<FileEntry> { it.isDirectory }.then(directedComparator)
        )
    }

    private fun normalizeDirPath(path: String): String {
        val collapsed = path.trim().replace("\\", "/").replace(Regex("/+"), "/")
        val trimmed = if (collapsed == "/") "/" else collapsed.trimEnd('/')
        return when {
            trimmed.isEmpty() || trimmed == "/" || trimmed == "/sdcard" || trimmed == "/ext" -> "/"
            trimmed.startsWith("/sdcard/") -> "/" + trimmed.removePrefix("/sdcard/").trimStart('/')
            trimmed.startsWith("/ext/") -> "/" + trimmed.removePrefix("/ext/").trimStart('/')
            else -> trimmed
        }
    }

    private fun sanitizeLeafName(name: String): String? {
        val clean = name.trim()
        if (clean.isEmpty() || clean.contains('/') || clean.contains('\\') || clean.contains("..") || clean == ".") {
            return null
        }
        return clean
    }

    private fun joinChildPath(parentDir: String, childName: String): String {
        val base = parentDir.trimEnd('/')
        return "$base/$childName"
    }

    companion object {
        private const val HEX_PREVIEW_LIMIT_BYTES = 16 * 1024
        private val BINARY_EXTENSIONS = setOf(
            "fap", "bin", "wav", "mp3", "ogg", "bmp", "png", "jpg", "jpeg",
            "gif", "pcap", "cap", "db", "sqlite", "zip", "gz", "tar", "elf", "raw"
        )

        fun isLikelyBinary(fileName: String, bytes: ByteArray): Boolean {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext in BINARY_EXTENSIONS) return true
            if (bytes.isEmpty()) return false
            val sampleSize = bytes.size.coerceAtMost(2048)
            var controlCount = 0
            for (i in 0 until sampleSize) {
                val b = bytes[i].toInt() and 0xFF
                if (b == 0) return true
                if (b < 0x20 && b != 0x09 && b != 0x0A && b != 0x0D) {
                    controlCount++
                }
            }
            return controlCount * 10 > sampleSize
        }

        fun formatHexDump(bytes: ByteArray): String {
            if (bytes.isEmpty()) return "(empty)"
            val limit = bytes.size.coerceAtMost(HEX_PREVIEW_LIMIT_BYTES)
            val sb = StringBuilder()
            var offset = 0
            while (offset < limit) {
                sb.append(String.format("%08X  ", offset))
                val lineEnd = (offset + 16).coerceAtMost(limit)
                for (i in offset until offset + 16) {
                    if (i < lineEnd) {
                        sb.append(String.format("%02X ", bytes[i].toInt() and 0xFF))
                    } else {
                        sb.append("   ")
                    }
                    if (i == offset + 7) sb.append(' ')
                }
                sb.append(" |")
                for (i in offset until lineEnd) {
                    val c = bytes[i].toInt() and 0xFF
                    sb.append(if (c in 0x20..0x7E) c.toChar() else '.')
                }
                sb.append('|')
                offset += 16
                if (offset < limit) sb.append('\n')
            }
            if (bytes.size > limit) {
                sb.append("\n... (showing first $limit of ${bytes.size} bytes)")
            }
            return sb.toString()
        }
    }
}
