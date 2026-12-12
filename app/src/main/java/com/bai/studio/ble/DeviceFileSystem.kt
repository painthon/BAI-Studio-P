package com.bai.studio.ble

import com.bai.studio.domain.model.DeviceInfo
import com.bai.studio.domain.model.FileEntry
import com.bai.studio.domain.model.DeviceRemoteButton
import com.bai.studio.domain.model.StorageInfo
import com.bai.studio.security.SecurityUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Abstract Device File System Interface.
 * Standardizes storage access, file manipulation, and CLI execution across hardware targets.
 */
interface DeviceFileSystem {
    val autotuneStatus: StateFlow<CommandPipelineAutotuneStatus>

    /**
     * Firmware capability profile observed on the active transport.
     * Defaults to Bruce ESP32-S3 CLI/HTTP compatibility unless overridden.
     */
    val firmwareCompatibility: StateFlow<FirmwareCompatibilityProfile>
        get() = DEFAULT_BRUCE_PROFILE

    suspend fun listDirectory(path: String): Result<List<FileEntry>>
    suspend fun readFile(path: String): Result<String>
    suspend fun readFileBytes(path: String): Result<ByteArray>

    /**
     * Read multiple files cleanly using transport-aware concurrency and cache lookup when available.
     */
    suspend fun readFilesBatch(entries: List<FileEntry>): Map<String, Result<String>> {
        if (entries.isEmpty()) return emptyMap()
        val results = linkedMapOf<String, Result<String>>()
        for (entry in entries) {
            results[entry.path] = readFile(entry.path)
        }
        return results
    }
    suspend fun writeFile(path: String, content: String): Result<Long>
    suspend fun writeFileBytes(path: String, content: ByteArray): Result<Long>
    suspend fun createDirectory(path: String): Result<Unit>
    suspend fun delete(path: String, recursive: Boolean = false): Result<Unit>
    suspend fun move(sourcePath: String, destPath: String): Result<Unit>
    suspend fun rename(path: String, newName: String): Result<Unit>
    suspend fun copy(sourcePath: String, destPath: String): Result<Unit>
    suspend fun getDeviceInfo(): Result<DeviceInfo>
    suspend fun getStorageInfo(): Result<StorageInfo>
    suspend fun executeCli(command: String): Result<String>

    /**
     * Send a navigation button event to the connected device GUI.
     */
    suspend fun sendRemoteButton(
        button: DeviceRemoteButton,
        longPress: Boolean = false
    ): Result<String> {
        val pressMode = if (longPress) " long" else ""
        return executeCli("input send ${button.name.lowercase()}$pressMode")
    }

    companion object {
        private val DEFAULT_BRUCE_PROFILE: StateFlow<FirmwareCompatibilityProfile> =
            MutableStateFlow(
                FirmwareCompatibilityProfile(
                    family = FirmwareFamily.UNKNOWN,
                    label = "Bruce Firmware (ESP32-S3)",
                    transportMode = FirmwareTransportMode.CLI_ONLY,
                    supportsCli = true,
                    supportsRpc = false,
                    supportsRpcAppBridge = false,
                    confidence = 1.0f,
                    notes = "Direct Bruce serial/Wi-Fi CLI and HTTP REST transport."
                )
            ).asStateFlow()
    }
}

/**
 * Unified CLI directory listing parser shared by Flipper and Bruce filesystems.
 * Handles `[D]`/`[F]`/`<DIR>` prefixes, trailing `/`, optional trailing byte sizes
 * (e.g. `128b` or `4096`), and preserves filenames containing spaces.
 */
object CliDirectoryParser {
    private val TRAILING_SIZE_REGEX = Regex("\\s+(\\d+)\\s*[bB]?$")
    private val CLI_ERROR_PREFIXES = listOf(
        "err:",
        "error:",
        "storage error",
        "failed to ",
        "cannot ",
        "unable to ",
        "directory does not exist",
        "no such file",
        "file not found",
        "not found",
        "not a directory",
        "already exists",
        "no sd card",
        "sd card not mounted",
        "sd not mounted",
        "unknown command",
        "invalid command",
        "permission denied",
        "access denied"
    )

    /**
     * Detect whether a raw CLI response represents an error message rather than valid data.
     */
    fun detectCliError(output: String): String? {
        val nonEmptyLines = output.lineSequence()
            .map { it.trim() }
            .filter {
                it.isNotEmpty() &&
                    !it.startsWith(">") &&
                    !it.startsWith("storage>") &&
                    it != "#" &&
                    !it.startsWith("# ") &&
                    !it.startsWith("COMMAND:", ignoreCase = true)
            }
            .toList()
        if (nonEmptyLines.isEmpty() || nonEmptyLines.size > 3) return null
        val first = nonEmptyLines.first()
        if (first.startsWith("[D]") || first.startsWith("[F]") || first.contains("<DIR>")) {
            return null
        }
        val lower = first.lowercase()
        return if (CLI_ERROR_PREFIXES.any { lower.startsWith(it) || lower == it.trimEnd(':') }) {
            nonEmptyLines.joinToString(" ")
        } else {
            null
        }
    }

    fun parse(output: String, parentPath: String): List<FileEntry> {
        val normalizedParent = SecurityUtils.normalizeDevicePath(parentPath).ifEmpty { "/" }
        val entries = mutableListOf<FileEntry>()

        for (rawLine in output.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith(">") ||
                trimmed.startsWith("storage>") ||
                trimmed == "#" ||
                trimmed.startsWith("# ") ||
                trimmed.startsWith("COMMAND:", ignoreCase = true)
            ) continue
            if (trimmed.equals("Empty", ignoreCase = true) || trimmed.equals("(empty)", ignoreCase = true)) continue

            val isDirectory = trimmed.startsWith("[D]") ||
                trimmed.endsWith("/") ||
                trimmed.contains("<DIR>")

            val isKnownEntryPrefix = trimmed.startsWith("[D]") || trimmed.startsWith("[F]")
            if (!isKnownEntryPrefix && trimmed.startsWith("[")) continue

            var body = trimmed
                .removePrefix("[D]")
                .removePrefix("[F]")
                .replace("<DIR>", "")
                .trim()
                .removeSuffix("/")
                .trim()

            var size = 0L
            if (!isDirectory) {
                val sizeMatch = TRAILING_SIZE_REGEX.find(body)
                if (sizeMatch != null) {
                    size = sizeMatch.groupValues[1].toLongOrNull() ?: 0L
                    body = body.substring(0, sizeMatch.range.first).trim()
                }
            }

            if (body.isBlank() || body == "." || body == "..") continue

            val fullPath = if (normalizedParent == "/") "/$body" else "$normalizedParent/$body"
            entries.add(
                FileEntry(
                    name = body,
                    path = fullPath.replace(Regex("/+"), "/"),
                    isDirectory = isDirectory,
                    size = size
                )
            )
        }

        return entries
    }
}
