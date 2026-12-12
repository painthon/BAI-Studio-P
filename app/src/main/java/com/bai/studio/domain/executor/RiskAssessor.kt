package com.bai.studio.domain.executor

import com.bai.studio.domain.model.*
import com.bai.studio.domain.service.PermissionService
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Assesses the risk level of commands.
 * Android always computes the real risk, ignoring any AI assessment.
 *
 * Risk classes:
 * - LOW: list, read → auto-execute
 * - MEDIUM: write inside project scope → diff + apply
 * - HIGH: delete, move, overwrite, mass ops → confirmation popup
 * - BLOCKED: protected paths → settings unlock required
 */
@Singleton
class RiskAssessor @Inject constructor(
    private val permissionService: PermissionService
) {

    /**
     * Assess the risk of a command.
     * This is the authoritative risk calculation.
     */
    fun assess(command: ExecuteCommand): RiskAssessment {
        val paths = extractPaths(command)

        // Check for blocked paths first
        val blockedPath = paths.find { ProtectedPaths.isProtected(it) }
        if (blockedPath != null && !isUnlockedInSettings(blockedPath)) {
            return RiskAssessment(
                level = RiskLevel.BLOCKED,
                reason = "Protected path",
                affectedPaths = paths,
                requiresDiff = false,
                requiresConfirmation = false,
                blockedReason = getBlockedReason(blockedPath)
            )
        }

        // Assess based on action type
        return when (command.action) {
            // LOW risk: read-only operations
            CommandAction.LIST_DIRECTORY,
            CommandAction.READ_FILE,
            CommandAction.GET_DEVICE_INFO,
            CommandAction.GET_STORAGE_INFO,
            CommandAction.SEARCH_FAPHUB -> {
                RiskAssessment(
                    level = RiskLevel.LOW,
                    reason = "Read-only operation",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = false
                )
            }

            // MEDIUM risk: write operations in scope
            CommandAction.WRITE_FILE -> {
                val path = command.args.path ?: ""
                if (permissionService.hasPermission(path, CommandAction.WRITE_FILE)) {
                    RiskAssessment(
                        level = RiskLevel.MEDIUM,
                        reason = "File modification",
                        affectedPaths = paths,
                        requiresDiff = true,
                        requiresConfirmation = false
                    )
                } else {
                    RiskAssessment(
                        level = RiskLevel.HIGH,
                        reason = "Write outside permitted scope",
                        affectedPaths = paths,
                        requiresDiff = true,
                        requiresConfirmation = true
                    )
                }
            }

            CommandAction.CREATE_DIRECTORY -> {
                val path = command.args.path ?: ""
                if (permissionService.hasPermission(path, CommandAction.CREATE_DIRECTORY)) {
                    RiskAssessment(
                        level = RiskLevel.LOW,
                        reason = "Directory creation in scope",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = false
                    )
                } else {
                    RiskAssessment(
                        level = RiskLevel.MEDIUM,
                        reason = "Directory creation outside scope",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = true
                    )
                }
            }

            // HIGH risk: destructive operations
            CommandAction.DELETE -> {
                val recursive = command.args.recursive
                RiskAssessment(
                    level = RiskLevel.HIGH,
                    reason = if (recursive) "Recursive deletion" else "File deletion",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.MOVE,
            CommandAction.RENAME -> {
                RiskAssessment(
                    level = RiskLevel.HIGH,
                    reason = "Move/rename operation",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.COPY -> {
                val destPath = command.args.destinationPath ?: ""
                if (permissionService.hasPermission(destPath, CommandAction.WRITE_FILE)) {
                    RiskAssessment(
                        level = RiskLevel.MEDIUM,
                        reason = "Copy operation",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = false
                    )
                } else {
                    RiskAssessment(
                        level = RiskLevel.HIGH,
                        reason = "Copy to unscoped destination",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = true
                    )
                }
            }

            CommandAction.PUSH_ARTIFACT -> {
                val path = command.args.path ?: ""
                val artifactType = command.args.artifactType ?: "unknown"

                // Executables and apps are HIGH risk
                if (artifactType in listOf("fap", "app", "executable")) {
                    RiskAssessment(
                        level = RiskLevel.HIGH,
                        reason = "Pushing executable artifact",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = true
                    )
                } else {
                    RiskAssessment(
                        level = RiskLevel.MEDIUM,
                        reason = "Pushing artifact",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = true
                    )
                }
            }

            CommandAction.INSTALL_FAPHUB_APP -> {
                RiskAssessment(
                    level = RiskLevel.HIGH,
                    reason = "Download and install executable app artifact",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            // LOW risk: read-only new actions
            CommandAction.SEARCH_RESOURCES,
            CommandAction.LIST_VAULT,
            CommandAction.BROWSE_REPO,
            CommandAction.GITHUB_SEARCH -> {
                RiskAssessment(
                    level = RiskLevel.LOW,
                    reason = "Read-only catalog/inventory query",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = false
                )
            }

            // MEDIUM risk: downloads file from internet to Flipper
            CommandAction.DOWNLOAD_RESOURCE -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "Download remote file to Flipper storage",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            // MEDIUM risk: AI forge generates content (doesn't write to Flipper yet)
            CommandAction.FORGE_PAYLOAD -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "AI payload generation",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            // MEDIUM risk: runbooks execute read-only diagnostic sequences
            CommandAction.RUN_RUNBOOK -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "Diagnostic runbook execution",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            // ── Hardware control actions ─────────────────────────

            // MEDIUM risk: app launching — block/escalate if command chaining characters detected
            CommandAction.LAUNCH_APP -> {
                val appName = command.args.appName ?: command.args.command ?: ""
                val appArgs = command.args.appArgs ?: ""
                if (containsCommandChaining(appName) || containsCommandChaining(appArgs)) {
                    RiskAssessment(
                        level = RiskLevel.BLOCKED,
                        reason = "App launch arguments contain prohibited shell metacharacters",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = true,
                        blockedReason = "Command chaining or shell metacharacters are not allowed in launch_app"
                    )
                } else {
                    RiskAssessment(
                        level = RiskLevel.MEDIUM,
                        reason = "Launch app on Bruce device",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = true
                    )
                }
            }

            // MEDIUM risk: signal transmission — sends RF/IR but not destructive
            CommandAction.SUBGHZ_TRANSMIT -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "Sub-GHz signal transmission",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.IR_TRANSMIT -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "Infrared signal transmission",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.NFC_EMULATE -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "NFC emulation",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.RFID_EMULATE -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "RFID emulation",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.IBUTTON_EMULATE -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "iButton emulation",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            // HIGH risk: BadUSB executes keystrokes on a connected computer
            CommandAction.BADUSB_EXECUTE -> {
                RiskAssessment(
                    level = RiskLevel.HIGH,
                    reason = "BadUSB script execution (injects keystrokes)",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            // MEDIUM risk: BLE spam is non-destructive broadcast
            CommandAction.BLE_SPAM -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "BLE advertisement spam",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            // LOW risk: legacy photo request
            CommandAction.REQUEST_PHOTO -> {
                RiskAssessment(
                    level = RiskLevel.LOW,
                    reason = "Camera capture request (read-only)",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = false
                )
            }

            // LOW risk: LED, vibro, and passive scanning
            CommandAction.LED_CONTROL,
            CommandAction.VIBRO_CONTROL,
            CommandAction.WIFI_SCAN,
            CommandAction.BLE_SCAN,
            CommandAction.SUBGHZ_SCAN,
            CommandAction.NRF24_SCAN,
            CommandAction.NRF24_SNIFF,
            CommandAction.NFC_SCAN,
            CommandAction.RFID_SCAN,
            CommandAction.IR_SCAN -> {
                RiskAssessment(
                    level = RiskLevel.LOW,
                    reason = "Passive monitoring or harmless hardware feedback",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = false
                )
            }

            // MEDIUM risk: Evil Portal AP
            CommandAction.WIFI_PORTAL -> {
                RiskAssessment(
                    level = RiskLevel.MEDIUM,
                    reason = "Hosting Wi-Fi captive portal",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            // HIGH risk: active RF/Wi-Fi disruption & 2.4G keystroke injection
            CommandAction.WIFI_DEAUTH -> {
                RiskAssessment(
                    level = RiskLevel.HIGH,
                    reason = "Active Wi-Fi frame deauthentication",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.NRF24_MOUSEJACK -> {
                RiskAssessment(
                    level = RiskLevel.HIGH,
                    reason = "2.4GHz wireless keystroke injection (MouseJack)",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.WIFI_BEACON -> {
                RiskAssessment(
                    level = RiskLevel.HIGH,
                    reason = "Wi-Fi beacon spam broadcast",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.SUBGHZ_BRUTEFORCE -> {
                RiskAssessment(
                    level = RiskLevel.HIGH,
                    reason = "Sub-GHz De Bruijn RF keyspace sweep",
                    affectedPaths = paths,
                    requiresDiff = false,
                    requiresConfirmation = true
                )
            }

            CommandAction.EXECUTE_CLI -> {
                val cliCommand = (command.args.command ?: command.args.content).orEmpty()
                when {
                    isLowRiskCli(cliCommand) -> RiskAssessment(
                        level = RiskLevel.LOW,
                        reason = "Read-only CLI command",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = false
                    )
                    isMediumRiskCli(cliCommand) -> RiskAssessment(
                        level = RiskLevel.MEDIUM,
                        reason = "Hardware control CLI command",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = true
                    )
                    else -> RiskAssessment(
                        level = RiskLevel.HIGH,
                        reason = "Potentially destructive CLI command",
                        affectedPaths = paths,
                        requiresDiff = false,
                        requiresConfirmation = true
                    )
                }
            }
        }
    }

    /**
     * Check if an operation is considered a mass operation
     */
    fun isMassOperation(command: ExecuteCommand): Boolean {
        return when (command.action) {
            CommandAction.DELETE -> command.args.recursive
            CommandAction.EXECUTE_CLI -> isMassCliOperation(command.args.command ?: command.args.content.orEmpty())
            else -> false
        }
    }

    /**
     * Extract all paths affected by a command
     */
    private fun extractPaths(command: ExecuteCommand): List<String> {
        val paths = mutableListOf<String>()
        command.args.path?.let { paths.add(it) }
        command.args.destinationPath?.let { paths.add(it) }
        if (command.action == CommandAction.EXECUTE_CLI) {
            val cliCommand = command.args.command ?: command.args.content.orEmpty()
            cliCommand.split(Regex("\\s+"))
                .map { it.trim('"', '\'', ',', ';') }
                .map { token -> if ('=' in token) token.substringAfter('=') else token }
                .filter { it.startsWith("/") || it.contains("..") || ProtectedPaths.SENSITIVE_EXTENSIONS.any { ext -> it.lowercase().endsWith(ext) } }
                .forEach { paths.add(it) }
        }
        return paths
    }

    private fun isUnlockedInSettings(path: String): Boolean {
        // Check if user has explicitly unlocked this protected path (raw or canonicalized)
        return permissionService.isProtectedPathUnlocked(path) ||
            permissionService.isProtectedPathUnlocked(ProtectedPaths.canonicalize(path))
    }

    private fun getBlockedReason(path: String): String {
        return when {
            ProtectedPaths.isSystemPath(path) -> "System path requires settings unlock"
            ProtectedPaths.isFirmwarePath(path) -> "Firmware path requires settings unlock"
            ProtectedPaths.SENSITIVE_EXTENSIONS.any { ProtectedPaths.canonicalize(path).endsWith(it) } ->
                "Sensitive file type requires settings unlock"
            else -> "Protected path requires settings unlock"
        }
    }

    private fun containsCommandChaining(command: String): Boolean {
        return command.contains(';') ||
            command.contains("&&") ||
            command.contains("||") ||
            command.contains('|') ||
            command.contains('\n') ||
            command.contains('\r') ||
            command.contains('`') ||
            command.contains("$(")
    }

    private fun matchesCliPrefix(normalized: String, prefix: String): Boolean {
        return if (prefix.endsWith(" ")) {
            normalized.startsWith(prefix)
        } else {
            normalized == prefix || normalized.startsWith("$prefix ")
        }
    }

    private fun isLowRiskCli(command: String): Boolean {
        val normalized = command.trim().lowercase()
        if (normalized.isBlank() || containsCommandChaining(normalized)) return false
        return SAFE_CLI_PREFIXES.any { matchesCliPrefix(normalized, it) }
    }

    private fun isMediumRiskCli(command: String): Boolean {
        val normalized = command.trim().lowercase()
        if (normalized.isBlank() || containsCommandChaining(normalized)) return false
        return MEDIUM_CLI_PREFIXES.any { matchesCliPrefix(normalized, it) }
    }

    private fun isMassCliOperation(command: String): Boolean {
        val normalized = command.trim().lowercase()
        return normalized.contains("remove_recursive") ||
                normalized.startsWith("storage format") ||
                normalized.contains(" rm ") ||
                normalized.startsWith("rm ")
    }

    companion object {
        private val SAFE_CLI_PREFIXES = listOf(
            // Read-only diagnostics
            "help",
            "version",
            "device_info",
            "device info",
            "info",
            "storage list",
            "storage ls",
            "storage read",
            "storage cat",
            "storage info",
            "storage stat",
            "battery",
            // Passive read-only radio/tag scanning
            "subghz rx",
            "subghz scan",
            "subghz freq_analyzer",
            "nrf24 scan",
            "nrf24 spectrum",
            "nfc read",
            "nfc scan",
            "nfc detect",
            "rfid read",
            "lfrfid read",
            "rfid scan",
            "ir rx",
            "infrared rx",
            "ir read",
            "ibutton read",
            // Harmless hardware feedback
            "led ",
            "vibro "
        )

        /**
         * CLI commands that should be MEDIUM risk (user confirms once)
         * instead of HIGH risk. Non-destructive hardware operations.
         */
        private val MEDIUM_CLI_PREFIXES = listOf(
            "loader open",
            "loader list",
            "loader info",
            "subghz tx",
            "subghz tx_from_file",
            "ir tx",
            "infrared tx",
            "nfc emulate",
            "nfc emu",
            "rfid emulate",
            "rfid emu",
            "lfrfid emulate",
            "lfrfid emu",
            "ibutton emulate",
            "ibutton emu",
            "ble_spam",
            "blespam",
            "ble spam",
            "ble_scan",
            "blescan",
            "ble scan",
            "wifi scan",
            "scanap",
            // Note: badusb / wifi deauth / wifi beacon / nrf24 attack remain HIGH risk via else branch.
        )
    }
}
