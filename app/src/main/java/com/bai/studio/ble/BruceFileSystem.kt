package com.bai.studio.ble

import com.bai.studio.data.repository.CaptureCache
import com.bai.studio.domain.model.DeviceInfo
import com.bai.studio.domain.model.FileEntry
import com.bai.studio.domain.model.StorageInfo
import com.bai.studio.security.SecurityUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bruce File System Implementation for LilyGO T-Embed CC1101 Plus.
 * Interacts directly with Bruce Firmware via the BruceTransportMultiplexer.
 * Operates on the /sdcard/ root filesystem.
 */
@Singleton
class BruceFileSystem @Inject constructor(
    private val transportMultiplexer: BruceTransportMultiplexer,
    private val securityUtils: SecurityUtils,
    private val captureCache: CaptureCache
) : DeviceFileSystem {

    private val _autotuneStatus = MutableStateFlow(
        CommandPipelineAutotuneStatus()
    )
    override val autotuneStatus: StateFlow<CommandPipelineAutotuneStatus> = _autotuneStatus.asStateFlow()

    override suspend fun listDirectory(path: String): Result<List<FileEntry>> {
        return try {
            val validPath = toBruceSdPath(securityUtils.validatePath(path))
            val quotedPath = SecurityUtils.quoteCliPath(validPath)
            val result = transportMultiplexer.executeCommand("storage list $quotedPath")
            if (result.isFailure) return Result.failure(result.exceptionOrNull() ?: Exception("List failed"))

            val output = result.getOrNull().orEmpty()
            CliDirectoryParser.detectCliError(output)?.let { cliError ->
                return Result.failure(IOException(cliError))
            }
            val entries = CliDirectoryParser.parse(output, validPath)
            Result.success(entries)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun readFile(path: String): Result<String> {
        return try {
            val validPath = toBruceSdPath(securityUtils.validatePath(path))
            val bytesResult = transportMultiplexer.readFile(validPath)
            if (bytesResult.isSuccess) {
                Result.success(String(bytesResult.getOrThrow(), Charsets.UTF_8))
            } else {
                // Fallback to CLI command
                val quotedPath = SecurityUtils.quoteCliPath(validPath)
                transportMultiplexer.executeCommand("storage read $quotedPath").fold(
                    onSuccess = { output ->
                        CliDirectoryParser.detectCliError(output)?.let { cliError ->
                            Result.failure(IOException(cliError))
                        } ?: Result.success(output)
                    },
                    onFailure = { Result.failure(it) }
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun readFilesBatch(entries: List<FileEntry>): Map<String, Result<String>> {
        val active = transportMultiplexer.activeTransport.value
        val maxConcurrency = if (active == ActiveTransport.WIFI || active == ActiveTransport.HYBRID) 4 else 1
        return captureCache.readBatch(entries, maxConcurrency = maxConcurrency) { entry ->
            readFile(entry.path)
        }
    }

    override suspend fun readFileBytes(path: String): Result<ByteArray> {
        return try {
            val validPath = toBruceSdPath(securityUtils.validatePath(path))
            val directResult = transportMultiplexer.readFile(validPath)
            if (directResult.isSuccess) {
                directResult
            } else {
                val quotedPath = SecurityUtils.quoteCliPath(validPath)
                transportMultiplexer.executeCommand("storage read $quotedPath").fold(
                    onSuccess = { output ->
                        CliDirectoryParser.detectCliError(output)?.let { cliError ->
                            Result.failure(IOException(cliError))
                        } ?: Result.success(output.toByteArray(Charsets.UTF_8))
                    },
                    onFailure = { Result.failure(it) }
                )
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun writeFile(path: String, content: String): Result<Long> {
        return try {
            securityUtils.validateContentSize(content)
            val bytes = content.toByteArray(Charsets.UTF_8)
            writeFileBytes(path, bytes)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun writeFileBytes(path: String, content: ByteArray): Result<Long> {
        return try {
            val validPath = toBruceSdPath(securityUtils.validatePath(path))
            securityUtils.validateContentSize(content)
            val result = transportMultiplexer.writeFile(validPath, content)
            if (result.isSuccess) {
                captureCache.invalidate(validPath)
                Result.success(content.size.toLong())
            } else {
                Result.failure(result.exceptionOrNull() ?: Exception("Write failed"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun createDirectory(path: String): Result<Unit> {
        return try {
            val validPath = toBruceSdPath(securityUtils.validatePath(path))
            val quotedPath = SecurityUtils.quoteCliPath(validPath)
            executeMutationCommand("storage mkdir $quotedPath")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun delete(path: String, recursive: Boolean): Result<Unit> {
        return try {
            val validPath = toBruceSdPath(securityUtils.validatePath(path))
            val quotedPath = SecurityUtils.quoteCliPath(validPath)
            val cmd = if (recursive) "storage remove_recursive $quotedPath" else "storage remove $quotedPath"
            executeMutationCommand(cmd).onSuccess {
                captureCache.invalidate(validPath)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun move(sourcePath: String, destPath: String): Result<Unit> {
        return try {
            val validSrc = toBruceSdPath(securityUtils.validatePath(sourcePath))
            val validDst = toBruceSdPath(securityUtils.validatePath(destPath))
            val quotedSrc = SecurityUtils.quoteCliPath(validSrc)
            val quotedDst = SecurityUtils.quoteCliPath(validDst)
            executeMutationCommand("storage move $quotedSrc $quotedDst").onSuccess {
                captureCache.invalidate(validSrc)
                captureCache.invalidate(validDst)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun rename(path: String, newName: String): Result<Unit> {
        if (newName.isBlank() || newName.contains('/') || newName.contains('\\') || newName.contains("..")) {
            return Result.failure(SecurityException("Invalid target filename: '$newName'"))
        }
        val parent = path.substringBeforeLast('/')
        val dest = "$parent/$newName"
        return move(path, dest)
    }

    override suspend fun copy(sourcePath: String, destPath: String): Result<Unit> {
        return try {
            val validSrc = toBruceSdPath(securityUtils.validatePath(sourcePath))
            val validDst = toBruceSdPath(securityUtils.validatePath(destPath))
            val quotedSrc = SecurityUtils.quoteCliPath(validSrc)
            val quotedDst = SecurityUtils.quoteCliPath(validDst)
            val cliResult = transportMultiplexer.executeCommand("storage copy $quotedSrc $quotedDst")
            val cliOutput = cliResult.getOrNull().orEmpty()
            val cliError = CliDirectoryParser.detectCliError(cliOutput)
            val cliBody = cliOutput.lowercase()
            val unsupported = cliBody.contains("unknown command") ||
                cliBody.contains("not supported") ||
                cliBody.contains("invalid command")
            if (cliResult.isSuccess && cliError == null && !unsupported) {
                captureCache.invalidate(validDst)
                Result.success(Unit)
            } else if (cliResult.isSuccess && cliError != null && !unsupported) {
                Result.failure(IOException(cliError))
            } else {
                // Fallback: read source bytes and write to destination
                val bytes = readFileBytes(validSrc).getOrElse {
                    return Result.failure(cliResult.exceptionOrNull() ?: it)
                }
                writeFileBytes(validDst, bytes).map { Unit }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getDeviceInfo(): Result<DeviceInfo> {
        return try {
            val infoResult = transportMultiplexer.executeCommand("info")
            val infoOutput = infoResult.getOrDefault("")
            val infoBattery = if (infoResult.isSuccess) parseBatteryPercent(infoOutput) else null
            // Avoid an unnecessary BLE/HTTP round-trip when `info` already reports battery telemetry.
            val batteryResult = if (infoResult.isSuccess && infoBattery != null) {
                Result.success("")
            } else {
                transportMultiplexer.executeCommand("battery")
            }
            if (infoResult.isFailure && batteryResult.isFailure) {
                return Result.failure(
                    infoResult.exceptionOrNull()
                        ?: batteryResult.exceptionOrNull()
                        ?: IllegalStateException("Bruce device is not connected")
                )
            }

            val batteryOutput = batteryResult.getOrDefault("")
            val combined = "$infoOutput\n$batteryOutput"

            val batteryLevel = infoBattery
                ?: parseBatteryPercent(batteryOutput)
                ?: 0
            val deviceName = parseKeyValue(infoOutput, "device", "name", "hostname")
                ?: BruceBleConstants.DEFAULT_DEVICE_NAME
            val firmwareVersion = parseKeyValue(infoOutput, "firmware", "version", "fw", "build")
                ?: "Bruce Firmware (ESP32-S3)"
            val hardwareVersion = parseKeyValue(infoOutput, "hardware", "board", "model", "chip")
                ?: BruceBleConstants.HARDWARE_MODEL_NAME
            val antennaType = parseKeyValue(infoOutput, "antenna", "radio")
                ?: "External High-Gain SMA"
            val wifiIp = Regex("\\b(\\d{1,3}(?:\\.\\d{1,3}){3})\\b")
                .find(combined)
                ?.groupValues
                ?.get(1)
                ?.takeIf { it != "0.0.0.0" }
                ?: transportMultiplexer.wifiTargetIp.value.takeIf {
                    transportMultiplexer.wifiConnectionState.value is WifiConnectionState.Connected
                }
            val wifiRssi = Regex("(?i)rssi\\D*(-?\\d{1,3})")
                .find(combined)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
                ?.coerceIn(-127, 0)

            val info = DeviceInfo(
                name = deviceName,
                firmwareVersion = firmwareVersion,
                hardwareVersion = hardwareVersion,
                batteryLevel = batteryLevel,
                isCharging = parseChargingState(combined),
                ipAddress = wifiIp,
                wifiRssi = wifiRssi,
                antennaType = antennaType
            )
            Result.success(info)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getStorageInfo(): Result<StorageInfo> {
        return try {
            val result = transportMultiplexer.executeCommand("storage info /")
            if (result.isFailure) {
                return Result.failure(
                    result.exceptionOrNull()
                        ?: IllegalStateException("Storage query failed")
                )
            }

            val output = result.getOrDefault("")
            val hasSdCard = !output.contains("no sd", ignoreCase = true) &&
                !output.contains("not mounted", ignoreCase = true) &&
                !output.contains("unavailable", ignoreCase = true)

            val externalTotal = extractLabeledSizeBytes(output, "total", "size", "capacity", "sd total")
            val externalFreeRaw = extractLabeledSizeBytes(output, "free", "avail", "available", "sd free")
            val externalUsed = extractLabeledSizeBytes(output, "used")
            val externalFree = externalFreeRaw ?: if (externalTotal != null && externalUsed != null) {
                (externalTotal - externalUsed).coerceAtLeast(0L)
            } else {
                null
            }
            val internalTotal = extractLabeledSizeBytes(output, "internal total", "littlefs total", "spiffs total", "flash total") ?: 0L
            val internalFree = extractLabeledSizeBytes(output, "internal free", "littlefs free", "spiffs free", "flash free") ?: 0L

            Result.success(
                StorageInfo(
                    internalTotal = internalTotal,
                    internalFree = internalFree.coerceAtMost(internalTotal.takeIf { it > 0L } ?: Long.MAX_VALUE),
                    hasSdCard = hasSdCard,
                    externalTotal = externalTotal,
                    externalFree = if (externalTotal != null && externalFree != null) {
                        externalFree.coerceAtMost(externalTotal)
                    } else {
                        externalFree
                    }
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun executeMutationCommand(command: String): Result<Unit> {
        val result = transportMultiplexer.executeCommand(command)
        if (result.isFailure) {
            return Result.failure(result.exceptionOrNull() ?: IOException("Command failed: $command"))
        }
        val output = result.getOrNull().orEmpty()
        CliDirectoryParser.detectCliError(output)?.let { cliError ->
            return Result.failure(IOException(cliError))
        }
        return Result.success(Unit)
    }

    override suspend fun executeCli(command: String): Result<String> {
        return try {
            val validCommand = SecurityUtils.validateCliCommand(command)
            transportMultiplexer.executeCommand(validCommand)
        } catch (e: SecurityException) {
            Result.failure(e)
        }
    }

    companion object {
        private const val TAG = "BruceFileSystem"

        /**
         * Map virtual `/sdcard/...` or `/ext/...` paths to Bruce Firmware's actual SD root `/...`,
         * while preserving internal flash paths (`/int/...`, `/littlefs/...`, `/spiffs/...`).
         */
        fun toBruceSdPath(validatedPath: String): String {
            return when {
                validatedPath == "/sdcard" || validatedPath == "/ext" -> "/"
                validatedPath.startsWith("/sdcard/") -> "/" + validatedPath.removePrefix("/sdcard/").trimStart('/')
                validatedPath.startsWith("/ext/") -> "/" + validatedPath.removePrefix("/ext/").trimStart('/')
                else -> validatedPath
            }
        }

        internal fun parseBatteryPercent(output: String): Int? {
            if (output.isBlank()) return null
            val explicit = Regex("(?i)(?:bat(?:tery)?|level|soc)[^0-9\\r\\n]{0,16}(\\d{1,3})\\s*%?")
                .find(output)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
            if (explicit != null) return explicit.coerceIn(0, 100)
            return Regex("^\\s*(\\d{1,3})\\s*%?\\s*$", RegexOption.MULTILINE)
                .find(output)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
                ?.coerceIn(0, 100)
        }

        internal fun parseChargingState(output: String): Boolean {
            if (output.isBlank()) return false
            val flag = Regex("(?i)charging\\s*=\\s*([01])").find(output)?.groupValues?.get(1)
            if (flag != null) return flag == "1"
            return output.contains("charging", ignoreCase = true) &&
                !output.contains("not charging", ignoreCase = true) &&
                !output.contains("discharging", ignoreCase = true)
        }

        private fun parseKeyValue(output: String, vararg keys: String): String? {
            val pattern = keys.joinToString("|") { Regex.escape(it) }
            val regex = Regex("(?im)^\\s*(?:$pattern)\\s*[:=]\\s*(.+?)\\s*$")
            return regex.find(output)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
        }

        private fun extractLabeledSizeBytes(output: String, vararg labels: String): Long? {
            val labelPattern = labels.joinToString("|") { Regex.escape(it) }
            val regex = Regex("(?i)(?:$labelPattern)\\D{0,16}(\\d+(?:\\.\\d+)?)\\s*(gb|gib|mb|mib|kb|kib|b)?")
            val match = regex.find(output) ?: return null
            val numeric = match.groupValues[1].toDoubleOrNull() ?: return null
            val unit = match.groupValues[2].lowercase()
            val multiplier = when (unit) {
                "gb", "gib" -> 1024.0 * 1024.0 * 1024.0
                "mb", "mib" -> 1024.0 * 1024.0
                "kb", "kib" -> 1024.0
                else -> 1.0
            }
            return (numeric * multiplier).toLong().coerceAtLeast(0L)
        }
    }
}
