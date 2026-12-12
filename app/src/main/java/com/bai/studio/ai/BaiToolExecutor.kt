package com.bai.studio.ai

import android.content.Intent
import android.net.Uri
import com.bai.studio.ble.BleServiceManager
import com.bai.studio.ble.BruceProtocol
import com.bai.studio.ble.DeviceFileSystem
import com.bai.studio.domain.model.PayloadType
import com.bai.studio.security.SecurityUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/**
 * BaiToolExecutor - Function Calling for Payload Execution
 *
 * Provides the execution layer for AI-generated payloads:
 * - Save files to LilyGO T-Embed CC1101 Plus
 * - Execute device CLI commands
 * - Trigger web searches
 * - Initiate hardware functions (IR, BLE, Sub-GHz)
 */
@Singleton
class BaiToolExecutor @Inject constructor(
    private val deviceFileSystem: DeviceFileSystem,
    private val bleServiceManager: BleServiceManager,
    private val bruceProtocol: BruceProtocol
) {

    // ============================================================
    // FILE OPERATIONS
    // ============================================================

    /**
     * Save a payload file to LilyGO T-Embed CC1101 Plus
     */
    suspend fun savePayload(
        path: String,
        content: String,
        createDirectories: Boolean = true
    ): ToolResult = withContext(Dispatchers.IO) {
        try {
            val safePath = SecurityUtils.validateDevicePath(path)
            // Extract directory path and create if needed
            if (createDirectories) {
                val dirPath = safePath.substringBeforeLast("/")
                if (dirPath.isNotEmpty() && dirPath != safePath) {
                    deviceFileSystem.createDirectory(dirPath)
                }
            }

            // Write the file
            val result = deviceFileSystem.writeFile(safePath, content)
            if (result.isSuccess) {
                ToolResult.Success(
                    message = "Saved to $safePath",
                    data = mapOf(
                        "path" to safePath,
                        "size" to content.toByteArray().size
                    )
                )
            } else {
                ToolResult.Error("Failed to save: ${result.exceptionOrNull()?.message}")
            }
        } catch (e: Exception) {
            ToolResult.Error("Save error: ${e.message}")
        }
    }

    /**
     * Save BadUSB script to appropriate location
     */
    suspend fun saveBadUsbScript(
        filename: String,
        script: String
    ): ToolResult {
        val sanitizedName = SecurityUtils.sanitizeIdentifier(filename, maxLength = 50, fallback = "payload")
        val path = "/sdcard/badusb/$sanitizedName.txt"
        return savePayload(path, script)
    }

    /**
     * Save Evil Portal to Bruce /sdcard/portals/<name>.html location
     */
    suspend fun saveEvilPortal(
        portalName: String,
        html: String
    ): ToolResult = withContext(Dispatchers.IO) {
        val sanitizedName = SecurityUtils.sanitizeIdentifier(portalName, maxLength = 50, fallback = "portal")
        val dir = "/sdcard/portals"
        val htmlPath = "$dir/$sanitizedName.html"

        try {
            deviceFileSystem.createDirectory(dir)

            val result = deviceFileSystem.writeFile(htmlPath, html)
            if (result.isSuccess) {
                ToolResult.Success(
                    message = "Portal deployed to $htmlPath",
                    data = mapOf(
                        "directory" to dir,
                        "path" to htmlPath,
                        "indexPath" to htmlPath,
                        "size" to html.toByteArray().size
                    )
                )
            } else {
                ToolResult.Error("Failed to save portal: ${result.exceptionOrNull()?.message}")
            }
        } catch (e: Exception) {
            ToolResult.Error("Portal save error: ${e.message}")
        }
    }

    // ============================================================
    // FLIPPER COMMAND EXECUTION
    // ============================================================

    /**
     * Execute a CLI command over whichever Bruce transport (Wi-Fi or BLE) is active
     */
    suspend fun executeDeviceCommand(command: String): ToolResult = withContext(Dispatchers.IO) {
        try {
            val validCommand = SecurityUtils.validateCliCommand(command)
            val result = deviceFileSystem.executeCli(validCommand)

            if (result.isSuccess) {
                val outputPreview = result.getOrNull()
                    ?.lineSequence()
                    ?.firstOrNull { it.isNotBlank() }
                    ?.take(160)
                    .orEmpty()
                ToolResult.Success(
                    message = if (outputPreview.isBlank()) {
                        "Command dispatched: $validCommand"
                    } else {
                        "Command output: $outputPreview"
                    },
                    data = mapOf(
                        "command" to validCommand,
                        "output" to (result.getOrNull().orEmpty())
                    )
                )
            } else {
                ToolResult.Error(
                    result.exceptionOrNull()?.message
                        ?: "Command failed: $validCommand (connect CC1101 Plus via Wi-Fi or BLE and retry)"
                )
            }
        } catch (e: Exception) {
            ToolResult.Error("Command error: ${e.message}")
        }
    }

    private suspend inline fun executeBuiltCommand(builder: () -> String): ToolResult {
        val cmd = runCatching { builder() }
            .getOrElse { return ToolResult.Error(it.message ?: "Invalid command arguments") }
        return executeDeviceCommand(cmd)
    }

    /**
     * Run a BadUSB script on the Flipper / Bruce device
     */
    suspend fun runBadUsb(scriptPath: String): ToolResult =
        executeBuiltCommand { BruceProtocol.buildBadUsbCommand(scriptPath) }

    /**
     * Trigger IR transmission
     */
    suspend fun transmitIr(irFilePath: String, signalName: String? = null): ToolResult =
        executeBuiltCommand { BruceProtocol.buildIrTxCommand(irFilePath, signalName) }

    /**
     * Trigger Sub-GHz transmission
     */
    suspend fun transmitSubGhz(subFilePath: String): ToolResult =
        executeBuiltCommand { BruceProtocol.buildSubGhzTxCommand(subFilePath) }

    /**
     * Start BLE beacon spam
     */
    suspend fun startBleSpam(type: BleSpamType): ToolResult {
        val arg = when (type) {
            BleSpamType.APPLE_AIRPODS -> "apple_airpods"
            BleSpamType.APPLE_AIRTAG -> "apple_airtag"
            BleSpamType.SAMSUNG_BUDS -> "samsung_buds"
            BleSpamType.GOOGLE_FAST_PAIR -> "google_fastpair"
            BleSpamType.DEVICE_FLOOD -> "flood"
            BleSpamType.STOP -> "stop"
        }
        return executeBuiltCommand { BruceProtocol.buildBleSpamCommand(arg) }
    }

    /**
     * Get Flipper device info
     */
    suspend fun getDeviceInfo(): ToolResult = withContext(Dispatchers.IO) {
        try {
            val info = deviceFileSystem.getDeviceInfo()
            if (info.isSuccess) {
                val deviceInfo = info.getOrNull()
                ToolResult.Success(
                    message = "Device: ${deviceInfo?.name ?: "Unknown"}",
                    data = mapOf(
                        "name" to (deviceInfo?.name ?: ""),
                        "firmware" to (deviceInfo?.firmwareVersion ?: ""),
                        "hardware" to (deviceInfo?.hardwareVersion ?: ""),
                        "battery" to (deviceInfo?.batteryLevel ?: 0)
                    )
                )
            } else {
                ToolResult.Error("Failed to get device info")
            }
        } catch (e: Exception) {
            ToolResult.Error("Device info error: ${e.message}")
        }
    }

    /**
     * List directory contents
     */
    suspend fun listDirectory(path: String): ToolResult = withContext(Dispatchers.IO) {
        try {
            val result = deviceFileSystem.listDirectory(path)
            if (result.isSuccess) {
                val entries = result.getOrNull() ?: emptyList()
                ToolResult.Success(
                    message = "Listed ${entries.size} items in $path",
                    data = mapOf(
                        "path" to path,
                        "entries" to entries
                    )
                )
            } else {
                ToolResult.Error("Failed to list: ${result.exceptionOrNull()?.message}")
            }
        } catch (e: Exception) {
            ToolResult.Error("List error: ${e.message}")
        }
    }

    // ============================================================
    // BRUCE & T-EMBED NATIVE WIRELESS ACTIONS
    // ============================================================

    /**
     * Native ESP32-S3 Wi-Fi Scan
     */
    suspend fun scanWiFi(): ToolResult = withContext(Dispatchers.IO) {
        val result = bruceProtocol.scanWiFi()
        if (result.isSuccess) {
            val networks = result.getOrNull().orEmpty()
            ToolResult.Success(
                message = "Wi-Fi scan completed. Discovered ${networks.size} access point(s).",
                data = mapOf(
                    "count" to networks.size,
                    "networks" to networks.map { ap ->
                        mapOf(
                            "ssid" to ap.ssid,
                            "bssid" to ap.bssid,
                            "channel" to ap.channel,
                            "rssi" to ap.rssi,
                            "encryption" to ap.encryption
                        )
                    }
                )
            )
        } else {
            ToolResult.Error(result.exceptionOrNull()?.message ?: "Wi-Fi scan failed")
        }
    }

    /**
     * Native Wi-Fi Deauthentication
     */
    suspend fun deauthWiFi(bssid: String, channel: Int? = null): ToolResult =
        executeBuiltCommand { BruceProtocol.buildWifiDeauthCommand(bssid, channel) }

    /**
     * Native Wi-Fi Beacon Spam
     */
    suspend fun beaconSpam(ssid: String? = null, stop: Boolean = false): ToolResult =
        executeBuiltCommand { BruceProtocol.buildWifiBeaconCommand(ssid, stop) }

    /**
     * Native Evil Portal AP
     */
    suspend fun startEvilPortal(portalName: String): ToolResult =
        executeBuiltCommand { BruceProtocol.buildWifiPortalCommand(portalName = portalName) }

    /**
     * nRF24 2.4GHz RF Sniffer
     */
    suspend fun sniffNrf24(channel: Int? = null): ToolResult =
        executeBuiltCommand { BruceProtocol.buildNrf24SniffCommand(channel) }

    /**
     * nRF24 MouseJacking Attack
     */
    suspend fun attackNrf24(address: String): ToolResult =
        executeBuiltCommand { BruceProtocol.buildNrf24AttackCommand(address) }

    /**
     * Emulate NFC credential via PN532
     */
    suspend fun emulateNfc(nfcPath: String): ToolResult =
        executeBuiltCommand { BruceProtocol.buildNfcEmulateCommand(nfcPath) }

    /**
     * Set WS2812 8-LED Ring
     */
    suspend fun setLedRing(red: Int, green: Int, blue: Int, index: Int? = null): ToolResult =
        executeBuiltCommand { BruceProtocol.buildLedCommand(red, green, blue, index) }

    // ============================================================
    // WEB SEARCH (Returns intent for UI to handle)
    // ============================================================

    /**
     * Generate web search intent
     */
    fun createWebSearchIntent(query: String): Intent {
        val encodedQuery = Uri.encode(query)
        return Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encodedQuery"))
    }

    /**
     * Generate search suggestions based on payload type
     */
    fun getSearchSuggestions(payloadType: PayloadType, context: String): List<SearchSuggestion> {
        return when (payloadType) {
            PayloadType.BAD_USB -> listOf(
                SearchSuggestion(
                    label = "DuckyScript commands reference",
                    query = "duckyscript commands reference bruce cc1101 plus"
                ),
                SearchSuggestion(
                    label = "PowerShell one-liners",
                    query = "powershell one liner commands pentest"
                ),
                SearchSuggestion(
                    label = "BadUSB payloads GitHub",
                    query = "badusb payloads github cc1101 plus bruce"
                ),
                SearchSuggestion(
                    label = "UAC bypass techniques",
                    query = "windows uac bypass techniques 2024"
                )
            )
            PayloadType.SUB_GHZ -> listOf(
                SearchSuggestion(
                    label = "Sub-GHz protocols",
                    query = "cc1101 plus sub-ghz protocols bruce firmware"
                ),
                SearchSuggestion(
                    label = "Sub-GHz frequency database",
                    query = "sub-ghz frequency database by country"
                ),
                SearchSuggestion(
                    label = "Sub-GHz file format",
                    query = "cc1101 plus .sub file format specification"
                ),
                SearchSuggestion(
                    label = "Sub-GHz captures GitHub",
                    query = "cc1101 plus sub-ghz captures github"
                )
            )
            PayloadType.INFRARED -> listOf(
                SearchSuggestion(
                    label = "IR remote database",
                    query = "cc1101 plus infrared remote database IRDB"
                ),
                SearchSuggestion(
                    label = "IR protocol reference",
                    query = "infrared NEC RC5 RC6 protocol reference"
                ),
                SearchSuggestion(
                    label = "Universal remotes",
                    query = "cc1101 plus universal remote $context"
                ),
                SearchSuggestion(
                    label = "IR file format",
                    query = "cc1101 plus .ir file format specification"
                )
            )
            PayloadType.NFC -> listOf(
                SearchSuggestion(
                    label = "NFC tag types",
                    query = "cc1101 plus pn532 NFC tag types NTAG MIFARE"
                ),
                SearchSuggestion(
                    label = "Amiibo files",
                    query = "cc1101 plus amiibo NFC files github"
                ),
                SearchSuggestion(
                    label = "NFC file format",
                    query = "cc1101 plus .nfc file format specification"
                ),
                SearchSuggestion(
                    label = "NFC tools and apps",
                    query = "cc1101 plus bruce NFC tools"
                )
            )
            PayloadType.RFID -> listOf(
                SearchSuggestion(
                    label = "RFID protocols",
                    query = "cc1101 plus RFID protocols EM4100 HID"
                ),
                SearchSuggestion(
                    label = "RFID file format",
                    query = "cc1101 plus .rfid file format"
                ),
                SearchSuggestion(
                    label = "RFID cloning guide",
                    query = "cc1101 plus RFID read clone guide"
                ),
                SearchSuggestion(
                    label = "125kHz RFID cards",
                    query = "125khz RFID card types and protocols"
                )
            )
            PayloadType.IBUTTON -> listOf(
                SearchSuggestion(
                    label = "iButton protocols",
                    query = "cc1101 plus iButton DS1990 Cyfral Metakom"
                ),
                SearchSuggestion(
                    label = "iButton file format",
                    query = "cc1101 plus .ibtn file format"
                ),
                SearchSuggestion(
                    label = "iButton guide",
                    query = "cc1101 plus iButton read emulate guide"
                ),
                SearchSuggestion(
                    label = "1-Wire protocol",
                    query = "Dallas 1-Wire protocol iButton reference"
                )
            )
            PayloadType.UNKNOWN -> listOf(
                SearchSuggestion(
                    label = "CC1101 Plus / Bruce file formats",
                    query = "bruce firmware cc1101 supported file formats"
                ),
                SearchSuggestion(
                    label = "CC1101 Plus / Bruce payloads",
                    query = "bruce firmware payloads github $context"
                ),
                SearchSuggestion(
                    label = "CC1101 Plus guides",
                    query = "t-embed cc1101 plus bruce firmware guide"
                ),
                SearchSuggestion(
                    label = "CC1101 Plus community",
                    query = "bruce firmware cc1101 plus community resources"
                )
            )
        }
    }

    // ============================================================
    // BATCH OPERATIONS
    // ============================================================

    /**
     * Execute multiple tools in sequence
     */
    suspend fun executeBatch(actions: List<ToolAction>): List<ToolResult> {
        return actions.map { action ->
            when (action) {
                is ToolAction.SaveFile -> savePayload(action.path, action.content)
                is ToolAction.ExecuteCommand -> executeDeviceCommand(action.command)
                is ToolAction.SaveBadUsb -> saveBadUsbScript(action.filename, action.script)
                is ToolAction.SavePortal -> saveEvilPortal(action.portalName, action.html)
                is ToolAction.RunBadUsb -> runBadUsb(action.scriptPath)
                is ToolAction.TransmitIr -> transmitIr(action.irPath, action.signalName)
                is ToolAction.TransmitSubGhz -> transmitSubGhz(action.subPath)
                is ToolAction.StartBleSpam -> startBleSpam(action.type)
            }
        }
    }
}

// ============================================================
// DATA CLASSES
// ============================================================

sealed class ToolResult {
    data class Success(
        val message: String,
        val data: Map<String, Any> = emptyMap()
    ) : ToolResult()

    data class Error(val message: String) : ToolResult()

    val isSuccess: Boolean get() = this is Success
}

sealed class ToolAction {
    data class SaveFile(val path: String, val content: String) : ToolAction()
    data class ExecuteCommand(val command: String) : ToolAction()
    data class SaveBadUsb(val filename: String, val script: String) : ToolAction()
    data class SavePortal(val portalName: String, val html: String) : ToolAction()
    data class RunBadUsb(val scriptPath: String) : ToolAction()
    data class TransmitIr(val irPath: String, val signalName: String? = null) : ToolAction()
    data class TransmitSubGhz(val subPath: String) : ToolAction()
    data class StartBleSpam(val type: BleSpamType) : ToolAction()
}

enum class BleSpamType {
    APPLE_AIRPODS,
    APPLE_AIRTAG,
    SAMSUNG_BUDS,
    GOOGLE_FAST_PAIR,
    DEVICE_FLOOD,
    STOP
}

// PayloadType is imported from com.bai.studio.domain.model

data class SearchSuggestion(
    val label: String,
    val query: String
)

@Serializable
data class ToolCallRequest(
    val tool: String,
    val parameters: Map<String, String>
)

@Serializable
data class ToolCallResponse(
    val success: Boolean,
    val result: String? = null,
    val error: String? = null,
    val data: Map<String, String> = emptyMap()
)
