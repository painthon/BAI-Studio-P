package com.bai.studio.ble

import android.util.Log
import com.bai.studio.data.db.DeviceType
import com.bai.studio.data.repository.DeviceRepository
import com.bai.studio.domain.model.BaiJson
import com.bai.studio.domain.model.DeviceInfo
import com.bai.studio.domain.model.DeviceRemoteButton
import com.bai.studio.domain.model.SignalCapture
import com.bai.studio.domain.model.StorageInfo
import com.bai.studio.security.SecurityUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bruce Firmware Protocol Engine for LilyGO T-Embed CC1101 Plus.
 * Handles serial framing, response delimiter matching, and structured parsing of
 * Sub-GHz, native Wi-Fi, nRF24, PN532 NFC, and BadUSB telemetry.
 */
@Singleton
class BruceProtocol @Inject constructor(
    private val transportMultiplexer: BruceTransportMultiplexer,
    private val deviceRepository: DeviceRepository
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val commandMutex = Mutex()

    private val _wifiNetworks = MutableStateFlow<List<WiFiNetwork>>(emptyList())
    val wifiNetworks: StateFlow<List<WiFiNetwork>> = _wifiNetworks.asStateFlow()

    private val _rfActivity = MutableSharedFlow<String>(extraBufferCapacity = 64)
    val rfActivity: SharedFlow<String> = _rfActivity.asSharedFlow()

    private val _lastExecutionResult = MutableStateFlow<String?>(null)
    val lastExecutionResult: StateFlow<String?> = _lastExecutionResult.asStateFlow()

    private val recentCommandLogs = ArrayDeque<BruceCommandLog>(64)

    fun getRecentCommandLogs(): List<BruceCommandLog> = synchronized(recentCommandLogs) {
        recentCommandLogs.toList()
    }

    private fun recordCommandLog(command: String, ok: Boolean, output: String) {
        synchronized(recentCommandLogs) {
            if (recentCommandLogs.size >= 60) {
                recentCommandLogs.removeFirst()
            }
            recentCommandLogs.addLast(
                BruceCommandLog(
                    timestampMs = System.currentTimeMillis(),
                    command = command,
                    ok = ok,
                    output = output.take(1500)
                )
            )
        }
    }

    /**
     * Send a structured command to Bruce firmware.
     * Waits for completion delimiter or prompt.
     */
    suspend fun executeCommand(command: String, timeoutMs: Long = 8000L): Result<String> = commandMutex.withLock {
        val sanitized = try {
            SecurityUtils.validateCliCommand(command)
        } catch (e: SecurityException) {
            recordCommandLog(command, false, e.message ?: "Security validation failed")
            return@withLock Result.failure(e)
        }
        runCatching { Log.d(TAG, ">> Dispatching Bruce command: $sanitized") }

        val result = transportMultiplexer.executeCommand(sanitized, timeoutMs)
        if (result.isSuccess) {
            val output = cleanResponse(result.getOrDefault(""))
            _lastExecutionResult.value = output
            recordCommandLog(sanitized, true, output)

            // Post-process domain specific events
            if (sanitized.startsWith("wifi scan") || sanitized.startsWith("scanap")) {
                val networks = parseWiFiScan(output)
                if (networks.isNotEmpty()) {
                    recordWifiDiscoveries(networks)
                }
            } else if (sanitized.startsWith("subghz")) {
                scope.launch { _rfActivity.emit(output) }
            }

            return Result.success(output)
        } else {
            recordCommandLog(sanitized, false, result.exceptionOrNull()?.message ?: "Command failed")
            return result
        }
    }

    private suspend inline fun executeBuiltCommand(builder: () -> String): Result<String> {
        val cmd = runCatching { builder() }.getOrElse { return Result.failure(it) }
        return executeCommand(cmd)
    }

    fun updateDiscoveredWifiNetworks(networks: List<WiFiNetwork>) {
        _wifiNetworks.value = networks
    }

    private fun recordWifiDiscoveries(networks: List<WiFiNetwork>) {
        _wifiNetworks.value = networks
        scope.launch {
            networks.forEach { ap ->
                runCatching {
                    deviceRepository.recordDevice(
                        identifier = ap.bssid,
                        name = ap.ssid.takeIf { it.isNotBlank() && it != "<hidden>" },
                        type = DeviceType.WIFI,
                        rssi = ap.rssi,
                        frequency = wifiChannelToFrequencyHz(ap.channel),
                        metadata = """{"channel":${ap.channel},"encryption":"${ap.encryption.replace("\"", "")}"}"""
                    )
                }
            }
        }
    }

    /**
     * Sub-GHz Transmission from .sub file via TI CC1101 + High-Gain SMA Antenna.
     */
    suspend fun transmitSubGhz(path: String): Result<String> =
        executeBuiltCommand { buildSubGhzTxCommand(path) }

    /**
     * Infrared Transmission from .ir file.
     */
    suspend fun transmitInfrared(path: String, signalName: String? = null): Result<String> =
        executeBuiltCommand { buildIrTxCommand(path, signalName) }

    /**
     * NFC Emulation via PN532.
     */
    suspend fun emulateNfc(path: String): Result<String> =
        executeBuiltCommand { buildNfcEmulateCommand(path) }

    /**
     * LF RFID Emulation via firmware CLI.
     */
    suspend fun emulateRfid(path: String): Result<String> =
        executeBuiltCommand { buildRfidEmulateCommand(path) }

    /**
     * iButton Emulation via firmware CLI.
     */
    suspend fun emulateIButton(path: String): Result<String> =
        executeBuiltCommand { buildIButtonEmulateCommand(path) }

    /**
     * Dispatch the appropriate hardware action for any SignalCapture model.
     */
    suspend fun executeSignalCapture(signal: SignalCapture): Result<String> {
        return when (signal) {
            is SignalCapture.SubGhz -> transmitSubGhz(signal.path)
            is SignalCapture.Infrared -> transmitInfrared(signal.path)
            is SignalCapture.Nfc -> emulateNfc(signal.path)
            is SignalCapture.Rfid -> emulateRfid(signal.path)
            is SignalCapture.IButton -> emulateIButton(signal.path)
        }
    }

    /**
     * BadUSB Keystroke Injection via native ESP32-S3 USB OTG.
     */
    suspend fun executeBadUsb(path: String): Result<String> =
        executeBuiltCommand { buildBadUsbCommand(path) }

    /**
     * Native ESP32-S3 Wi-Fi Scan with automatic multi-firmware fallback across:
     * 1. Bruce JS File + Storage Bridge (write /tmp_wifi_scan.js -> "js run_from_file" -> poll "storage read /tmp_wifi_scan.json")
     * 2. Bruce / Flipper CLI ("wifi scan")
     * 3. Marauder AP scan ("scanap" -> wait -> "stopscan" -> "list -a")
     * 4. Generic scan command ("scan")
     */
    suspend fun scanWiFi(): Result<List<WiFiNetwork>> {
        var lastResult: Result<String> = Result.failure(IllegalStateException("No scan executed"))
        var jsReplyHint: String? = null
        var confirmedEmptyScan = false
        var networks: List<WiFiNetwork> = emptyList()

        // 1. Bruce Firmware JS Interpreter + Serial/Storage Bridge
        // Bruce's `wifi` CLI has no `scan` subcommand; `wifi.scan()` runs native ESP32-S3 WiFi.scanNetworks().
        // Keep each line short (<80 chars) so USBSerial RX never overflows, emit `BAI_WIFI_JSON:<json>` over USB UART,
        // and persist `/tmp_wifi_scan.json` to `{fs:'sd'}` -> default path so BLE and Wi-Fi HTTP reads also work.
        val jsScript = listOf(
            "var j=JSON.stringify(wifi.scan());",
            "serial.println('BAI_WIFI_JSON:'+j);",
            "if(!storage.write({fs:'sd',path:'/tmp_wifi_scan.json'},j,'write'))",
            "storage.write('/tmp_wifi_scan.json',j,'write');"
        ).joinToString("\n")
        val scriptBytes = jsScript.toByteArray(Charsets.UTF_8)

        transportMultiplexer.clearAsyncWifiScanJson()
        runCatching { executeCommand("storage remove /tmp_wifi_scan.json", timeoutMs = 3_000L) }

        // 1A. Prefer `js run_from_buffer <size>` over USB/BLE serial (executes directly in RAM, zero .js file write)
        var jsLaunched = false
        var uploadedTempScript = false
        val bufferRes = transportMultiplexer.runJsFromBuffer(jsScript)
        if (bufferRes != null) {
            if (bufferRes.isSuccess) {
                jsLaunched = true
                lastResult = bufferRes
                val body = bufferRes.getOrDefault("").trim()
                if (body.isNotBlank()) {
                    jsReplyHint = body.replace(Regex("""\s+"""), " ").take(80)
                }
            } else {
                val err = bufferRes.exceptionOrNull()
                if (isTransportFailure(err)) {
                    return Result.failure(err!!)
                }
                jsReplyHint = err?.message?.take(80)
            }
        }

        // 1B. Fallback: upload `/tmp_wifi_scan.js` (HTTP on Wi-Fi or `storage write -filepath ... -size ...` on serial) and run via `js`
        if (!jsLaunched) {
            val writeRes = transportMultiplexer.writeFile("/tmp_wifi_scan.js", scriptBytes)
            if (writeRes.isFailure && isTransportFailure(writeRes.exceptionOrNull())) {
                return Result.failure(writeRes.exceptionOrNull()!!)
            }
            if (writeRes.isSuccess) {
                uploadedTempScript = true
                val jsCandidates = listOf(
                    "js /tmp_wifi_scan.js",
                    "js run_from_file /tmp_wifi_scan.js",
                    "js /sdcard/tmp_wifi_scan.js",
                    "js /sd/tmp_wifi_scan.js",
                    "js tmp_wifi_scan.js",
                    "js run_from_file /sdcard/tmp_wifi_scan.js",
                    "js run_from_file tmp_wifi_scan.js"
                )
                var jsRes: Result<String> = Result.failure(IllegalStateException("JS script not executed"))
                var jsBody = ""
                for (cmd in jsCandidates) {
                    val attemptRes = executeCommand(cmd, timeoutMs = 8_000L)
                    if (attemptRes.isFailure && isTransportFailure(attemptRes.exceptionOrNull())) {
                        return Result.failure(attemptRes.exceptionOrNull()!!)
                    }
                    jsRes = attemptRes
                    jsBody = attemptRes.getOrDefault("").trim()
                    if (attemptRes.isSuccess && !isUnsupportedCommandResponse(jsBody) && !isFileMissingResponse(jsBody)) {
                        jsLaunched = true
                        break
                    }
                }
                lastResult = jsRes
                if (jsBody.isNotBlank()) {
                    jsReplyHint = jsBody.replace(Regex("""\s+"""), " ").take(80)
                }
            } else {
                jsReplyHint = writeRes.exceptionOrNull()?.message?.take(80)
            }
        }

        if (jsLaunched) {
            // `run_bjs_script_headless` runs asynchronously (~2-5s for ESP32-S3 WiFi.scanNetworks()).
            // Prefer instant USB UART `BAI_WIFI_JSON:` stream capture, falling back to storage read for BLE/Wi-Fi.
            for (attempt in 1..10) {
                repeat(3) {
                    val asyncJson = transportMultiplexer.consumeAsyncWifiScanJson()
                    if (!asyncJson.isNullOrBlank()) {
                        lastResult = Result.success(asyncJson)
                        val parsed = parseWiFiScan(asyncJson)
                        if (parsed.isNotEmpty()) {
                            networks = parsed
                            return@repeat
                        }
                        if (asyncJson == "[]") {
                            confirmedEmptyScan = true
                            return@repeat
                        }
                    }
                    delay(350L)
                }
                if (networks.isNotEmpty() || confirmedEmptyScan) break

                val readRes = readScanOutputFile()
                if (readRes.isFailure && isTransportFailure(readRes.exceptionOrNull())) {
                    return Result.failure(readRes.exceptionOrNull()!!)
                }
                val readBody = readRes.getOrDefault("").trim()
                if (readRes.isSuccess && readBody.isNotBlank() &&
                    !isUnsupportedCommandResponse(readBody) &&
                    !isFileMissingResponse(readBody)
                ) {
                    lastResult = readRes
                    val parsed = parseWiFiScan(readBody)
                    if (parsed.isNotEmpty()) {
                        networks = parsed
                        break
                    }
                    if (readBody.contains("[]")) {
                        confirmedEmptyScan = true
                        break
                    }
                }
            }
            runCatching { executeCommand("storage remove /tmp_wifi_scan.json", timeoutMs = 3_000L) }
        }
        if (networks.isEmpty() && !confirmedEmptyScan) {
            val asyncTail = (transportMultiplexer.getRecentAsyncSerialTail() as String?).orEmpty()
            if (asyncTail.isNotBlank()) {
                jsReplyHint = listOfNotNull(jsReplyHint, asyncTail).joinToString(" | ").take(160)
            }
        }
        if (uploadedTempScript) {
            runCatching { executeCommand("storage remove /tmp_wifi_scan.js", timeoutMs = 3_000L) }
        }
        if (networks.isNotEmpty()) {
            recordWifiDiscoveries(networks)
            return Result.success(networks)
        }

        // 2. Fallback to "wifi scan"
        if (networks.isEmpty()) {
            val wifiScanRes = executeCommand("wifi scan", timeoutMs = 10_000L)
            lastResult = wifiScanRes
            if (wifiScanRes.isSuccess) {
                val parsed = parseWiFiScan(wifiScanRes.getOrDefault(""))
                if (parsed.isNotEmpty()) {
                    networks = parsed
                }
            } else if (isTransportFailure(wifiScanRes.exceptionOrNull())) {
                return Result.failure(wifiScanRes.exceptionOrNull()!!)
            }
        }

        // 3. Fallback to Marauder "scanap" if no networks found
        if (networks.isEmpty()) {
            val scanapRes = executeCommand("scanap", timeoutMs = 5_000L)
            lastResult = scanapRes
            if (scanapRes.isSuccess) {
                val rawScanap = scanapRes.getOrDefault("")
                val liveParsed = parseWiFiScan(rawScanap)
                if (liveParsed.isNotEmpty()) {
                    networks = liveParsed
                } else if (!isUnsupportedCommandResponse(rawScanap)) {
                    // For Marauder: scan runs continuously; halt scan and dump stored AP list via "list -a"
                    delay(3000L)
                    executeCommand("stopscan", timeoutMs = 3_000L)
                    val listRes = executeCommand("list -a", timeoutMs = 6_000L)
                    lastResult = listRes
                    if (listRes.isSuccess) {
                        val listParsed = parseWiFiScan(listRes.getOrDefault(""))
                        if (listParsed.isNotEmpty()) {
                            networks = listParsed
                        }
                    } else if (isTransportFailure(listRes.exceptionOrNull())) {
                        return Result.failure(listRes.exceptionOrNull()!!)
                    }
                }
            } else if (isTransportFailure(scanapRes.exceptionOrNull())) {
                return Result.failure(scanapRes.exceptionOrNull()!!)
            }
        }

        // 4. Fallback to generic "scan"
        if (networks.isEmpty()) {
            val genericScanRes = executeCommand("scan", timeoutMs = 4_000L)
            lastResult = genericScanRes
            if (genericScanRes.isSuccess) {
                val genericParsed = parseWiFiScan(genericScanRes.getOrDefault(""))
                if (genericParsed.isNotEmpty()) {
                    networks = genericParsed
                }
            } else if (isTransportFailure(genericScanRes.exceptionOrNull())) {
                return Result.failure(genericScanRes.exceptionOrNull()!!)
            }
        }

        val rawBody = lastResult.getOrNull()?.trim().orEmpty()
        val explicitZeroAps = confirmedEmptyScan || (
            lastResult.isSuccess && (
                rawBody.contains("0 network", ignoreCase = true) ||
                    rawBody.contains("no network", ignoreCase = true) ||
                    rawBody.contains("0 ap", ignoreCase = true) ||
                    rawBody.contains("no ap", ignoreCase = true)
                )
            )
        return if (networks.isNotEmpty()) {
            recordWifiDiscoveries(networks)
            Result.success(networks)
        } else if (explicitZeroAps) {
            _wifiNetworks.value = emptyList()
            Result.success(emptyList())
        } else {
            val rawHint = rawBody.replace(Regex("""\s+"""), " ").take(100)
            val errMsg = lastResult.exceptionOrNull()?.message
                ?: when {
                    !jsReplyHint.isNullOrBlank() && rawHint.isNotBlank() ->
                        "Wi-Fi scan returned 0 APs (js: $jsReplyHint | cli: $rawHint)"
                    !jsReplyHint.isNullOrBlank() ->
                        "Wi-Fi scan returned 0 APs (js: $jsReplyHint)"
                    rawHint.isNotBlank() ->
                        "Wi-Fi scan returned 0 APs (reply: $rawHint)"
                    else ->
                        "Wi-Fi scan failed across all available CLI firmware commands"
                }
            Result.failure(IllegalStateException(errMsg))
        }
    }

    private suspend fun readScanOutputFile(): Result<String> {
        for (path in listOf(
            "/tmp_wifi_scan.json",
            "/sdcard/tmp_wifi_scan.json",
            "/sd/tmp_wifi_scan.json",
            "/littlefs/tmp_wifi_scan.json",
            "tmp_wifi_scan.json"
        )) {
            val directRes: Result<ByteArray>? = transportMultiplexer.readFile(path)
            if (directRes != null) {
                if (directRes.isSuccess) {
                    val directBody = String(directRes.getOrThrow(), Charsets.UTF_8).trim()
                    if (directBody.isNotBlank() &&
                        !isUnsupportedCommandResponse(directBody) &&
                        !isFileMissingResponse(directBody) &&
                        directBody != "OK"
                    ) {
                        return Result.success(directBody)
                    }
                } else if (isTransportFailure(directRes.exceptionOrNull())) {
                    return Result.failure(directRes.exceptionOrNull()!!)
                }
            }

            val res = executeCommand("storage read $path", timeoutMs = 5_000L)
            if (res.isFailure && isTransportFailure(res.exceptionOrNull())) {
                return res
            }
            val body = res.getOrDefault("").lines()
                .filterNot { it.trim().startsWith("COMMAND:", ignoreCase = true) || it.trim() == "#" }
                .joinToString("\n")
                .trim()
            if (res.isSuccess && body.isNotBlank() &&
                !isUnsupportedCommandResponse(body) &&
                !isFileMissingResponse(body) &&
                body != "OK"
            ) {
                return Result.success(body)
            }
        }
        return Result.failure(IllegalStateException("Scan output file not found"))
    }

    private fun isFileMissingResponse(output: String): Boolean {
        val lower = output.lowercase()
        return lower.contains("failed to open") ||
            lower.contains("could not open") ||
            lower.contains("not found") ||
            lower.contains("does not exist") ||
            lower.contains("no such file")
    }

    private fun isTransportFailure(error: Throwable?): Boolean {
        val msg = error?.message?.lowercase().orEmpty()
        return msg.contains("no transport connected") ||
            msg.contains("not connected") ||
            msg.contains("transport disconnected") ||
            msg.contains("transport not ready") ||
            msg.contains("notifications not ready") ||
            msg.contains("characteristic unavailable") ||
            msg.contains("usb serial port unavailable") ||
            msg.contains("bluetooth permission missing")
    }

    private fun isUnsupportedCommandResponse(output: String): Boolean {
        val lower = output.lowercase()
        return lower.contains("unknown command") ||
            lower.contains("unknown argument") ||
            lower.contains("command not found") ||
            lower.contains("invalid command") ||
            lower.contains("invalid subcommand") ||
            lower.contains("invalid argument") ||
            lower.contains("invalid status:") ||
            lower.contains("not recognized") ||
            lower.contains("usage:")
    }

    /**
     * Native ESP32-S3 Wi-Fi Deauthentication.
     */
    suspend fun deauthWiFi(bssid: String, channel: Int? = null): Result<String> =
        executeBuiltCommand { buildWifiDeauthCommand(bssid, channel) }

    /**
     * Native ESP32-S3 Wi-Fi Beacon Spam (start or stop).
     */
    suspend fun beaconSpam(ssid: String? = null, stop: Boolean = false): Result<String> =
        executeBuiltCommand { buildWifiBeaconCommand(ssid, stop) }

    /**
     * Host an Evil Portal on native ESP32-S3 Wi-Fi AP.
     */
    suspend fun startEvilPortal(portalName: String): Result<String> =
        executeBuiltCommand { buildWifiPortalCommand(portalName = portalName, stop = false) }

    /**
     * Stop an active Evil Portal on Bruce firmware.
     */
    suspend fun stopEvilPortal(): Result<String> =
        executeBuiltCommand { buildWifiPortalCommand(stop = true) }

    /**
     * Stop active Wi-Fi attacks/scans on Bruce firmware or Marauder.
     */
    suspend fun stopWifiAttacks(): Result<String> {
        executeCommand("stopscan")
        return executeCommand("wifi stop")
    }

    // -----------------------------------------------------------------------
    // Bruce Beta Wi-Fi Attacks & Recon
    // -----------------------------------------------------------------------

    suspend fun startKarmaAttack(
        hopMs: Int = 2000,
        deauthMs: Int = 30000,
        vulnerableThreshold: Int = 3,
        autoPortalDelayMs: Int = 2000,
        portalName: String? = null
    ): Result<String> = executeBuiltCommand {
        buildKarmaAttackCommand(hopMs, deauthMs, vulnerableThreshold, autoPortalDelayMs, portalName)
    }

    suspend fun stopKarmaAttack(): Result<String> = executeCommand("wifi karma stop")

    suspend fun startDeauthFlood(): Result<String> = executeCommand("wifi deauth flood")

    suspend fun startEnhancedDeauth(
        mode: String = "all",
        targetMac: String? = null,
        channel: Int? = null
    ): Result<String> = executeBuiltCommand {
        buildEnhancedDeauthCommand(mode, targetMac, channel)
    }

    suspend fun captureWifiHandshake(bssid: String, channel: Int? = null): Result<String> =
        executeBuiltCommand { buildWifiHandshakeCommand(bssid, channel) }

    suspend fun clonePortalAttack(
        ssid: String,
        channel: Int? = null,
        withDeauth: Boolean = false,
        withVerify: Boolean = false
    ): Result<String> = executeBuiltCommand {
        buildClonePortalCommand(ssid, channel, withDeauth, withVerify)
    }

    suspend fun startBeaconSpamMode(mode: String, customValue: String? = null): Result<String> =
        executeBuiltCommand { buildBeaconModeCommand(mode, customValue) }

    suspend fun startEvilPortalConfigured(
        portalName: String,
        gatewayIp: String? = null,
        passwordMode: Boolean = false
    ): Result<String> = executeBuiltCommand {
        buildConfiguredPortalCommand(portalName, gatewayIp, passwordMode)
    }

    suspend fun startWifiSniffer(): Result<String> = executeCommand("sniffer")

    suspend fun scanArpHosts(): Result<String> = executeCommand("arp")

    suspend fun startNetCut(targetIp: String? = null): Result<String> =
        executeBuiltCommand { buildNetCutCommand(targetIp) }

    suspend fun startChannelAnalyzer(): Result<String> = executeCommand("wifi channel_analyzer")

    suspend fun startJamDetect(): Result<String> = executeCommand("wifi jam_detect")

    suspend fun startWifite(): Result<String> = executeCommand("wifi wifite")

    // -----------------------------------------------------------------------
    // Bruce Beta Bluetooth / BLE Attacks
    // -----------------------------------------------------------------------

    suspend fun startBleSpamConfigured(
        target: String = "all",
        advMs: Int = 100,
        gapMs: Int = 20,
        txPowerDbm: Int = 9,
        macRandom: Boolean = true
    ): Result<String> = executeBuiltCommand {
        buildConfiguredBleSpamCommand(target, advMs, gapMs, txPowerDbm, macRandom)
    }

    suspend fun startBleSuiteAttack(
        category: String,
        mode: String,
        customText: String? = null
    ): Result<String> = executeBuiltCommand {
        buildBleSuiteCommand(category, mode, customText)
    }

    suspend fun startBadBle(scriptPath: String? = null): Result<String> =
        executeBuiltCommand { buildBadBleCommand(scriptPath) }

    suspend fun startIBeacon(
        name: String = "Bruce",
        uuid: String = "e4c159a0-8c82-11e6-bdf4-0800200c9a66",
        major: Int = 0x004C
    ): Result<String> = executeBuiltCommand { buildIBeaconCommand(name, uuid, major) }

    suspend fun startBleKeyboard(): Result<String> = executeCommand("ble keyboard")

    suspend fun startBleMediaCmds(): Result<String> = executeCommand("ble media")

    suspend fun startBlePresenter(): Result<String> = executeCommand("ble presenter")

    suspend fun startBleNinebot(): Result<String> = executeCommand("ble ninebot")

    suspend fun startBleSniffer(): Result<String> = executeCommand("ble sniffer")

    suspend fun stopBleSpam(): Result<String> = executeCommand("ble_spam stop")

    suspend fun stopBleAttacks(): Result<String> {
        executeCommand("ble_spam stop")
        return executeCommand("ble stop")
    }

    // -----------------------------------------------------------------------
    // Bruce Beta RFID / NFC CLI & Extended Tools
    // -----------------------------------------------------------------------

    suspend fun rfidRead(): Result<String> = executeCommand("rfid read", timeoutMs = 12_000L)

    suspend fun rfidWrite(): Result<String> = executeCommand("rfid write", timeoutMs = 12_000L)

    suspend fun rfidClone(): Result<String> = executeCommand("rfid clone", timeoutMs = 12_000L)

    suspend fun rfidEmulate(args: String? = null): Result<String> =
        executeBuiltCommand { buildRfidEmulateArgsCommand(args) }

    suspend fun rfidErase(): Result<String> = executeCommand("rfid erase", timeoutMs = 10_000L)

    suspend fun rfidInfo(): Result<String> = executeCommand("rfid info")

    suspend fun rfidSave(path: String): Result<String> =
        executeBuiltCommand { "rfid save ${SecurityUtils.quoteCliPath(validateSafeArgument(path, "RFID path"))}" }

    suspend fun rfidLoadFile(path: String): Result<String> =
        executeBuiltCommand { "rfid loadfile ${SecurityUtils.quoteCliPath(validateSafeArgument(path, "RFID path"))}" }

    suspend fun rfidNdef(payload: String): Result<String> =
        executeBuiltCommand { "rfid ndef ${validateSafeArgument(payload, "NDEF payload")}" }

    suspend fun rfidReset(): Result<String> = executeCommand("rfid reset")

    suspend fun rfidAutotest(mode: String? = null): Result<String> =
        executeBuiltCommand {
            val clean = mode?.takeIf { it.isNotBlank() }?.let { validateSafeArgument(it, "RFID autotest mode") }
            if (clean != null) "rfid autotest $clean" else "rfid autotest"
        }

    suspend fun rfidReadEmv(): Result<String> = executeCommand("rfid emv", timeoutMs = 12_000L)

    suspend fun rfidRead125kHz(): Result<String> = executeCommand("rfid 125khz", timeoutMs = 12_000L)

    suspend fun rfidScanTags(): Result<String> = executeCommand("rfid scan", timeoutMs = 12_000L)

    suspend fun rfidSrixTool(): Result<String> = executeCommand("rfid srix", timeoutMs = 10_000L)

    suspend fun rfidAmiibolink(): Result<String> = executeCommand("rfid amiibo")

    suspend fun rfidChameleon(): Result<String> = executeCommand("rfid chameleon")

    suspend fun rfidPn532Ble(): Result<String> = executeCommand("rfid pn532ble")

    suspend fun rfidPn532Uart(): Result<String> = executeCommand("rfid pn532uart")

    // -----------------------------------------------------------------------
    // Bruce Beta Remaining Menu Tools (IR, RF, nRF24, FM, Wire, GPS, Others)
    // -----------------------------------------------------------------------

    suspend fun irTvBGone(): Result<String> = executeCommand("ir tvbgone", timeoutMs = 15_000L)
    suspend fun irJammer(freqKhz: Int = 38): Result<String> =
        executeCommand("ir jammer ${freqKhz.coerceIn(20, 60)}")
    suspend fun irRx(): Result<String> = executeCommand("ir rx", timeoutMs = 12_000L)
    suspend fun irTxFile(path: String): Result<String> =
        executeBuiltCommand { "ir tx_from_file ${SecurityUtils.quoteCliPath(validateSafeArgument(path, "IR path"))}" }

    suspend fun rfScan(): Result<String> = executeCommand("rf scan", timeoutMs = 12_000L)
    suspend fun rfProtoPirate(): Result<String> = executeCommand("rf protopirate")
    suspend fun rfRecordRaw(): Result<String> = executeCommand("rf rx", timeoutMs = 12_000L)
    suspend fun rfSpectrum(): Result<String> = executeCommand("rf spectrum")
    suspend fun rfRssiSpectrum(): Result<String> = executeCommand("rf rssi")
    suspend fun rfSquareWave(): Result<String> = executeCommand("rf squarewave")
    suspend fun rfSpectrogram(): Result<String> = executeCommand("rf waterfall")
    suspend fun rfListen(): Result<String> = executeCommand("rf listen")
    suspend fun rfBruteforce(): Result<String> = executeCommand("rf bruteforce")
    suspend fun rfJammer(freqMhz: String = "433.92"): Result<String> =
        executeBuiltCommand { "rf jammer ${validateSafeArgument(freqMhz, "RF freq")}" }
    suspend fun rfSelftest(): Result<String> = executeCommand("rf selftest")

    suspend fun nrfInfo(): Result<String> = executeCommand("nrf24 info")
    suspend fun nrfMouseJack(): Result<String> = executeCommand("nrf24 mousejack")
    suspend fun nrfJammer(): Result<String> = executeCommand("nrf24 jammer")

    suspend fun fmBroadcast(reserved: Boolean = false): Result<String> =
        executeCommand(if (reserved) "fm broadcast rsvd" else "fm broadcast std")
    suspend fun fmStop(): Result<String> = executeCommand("fm stop")
    suspend fun fmSpectrum(): Result<String> = executeCommand("fm spectrum")
    suspend fun fmHijackTa(): Result<String> = executeCommand("fm hijack")

    suspend fun badUsbRunFile(path: String): Result<String> =
        executeBuiltCommand { "badusb run_from_file ${SecurityUtils.quoteCliPath(validateSafeArgument(path, "BadUSB path"))}" }
    suspend fun usbKeyboard(): Result<String> = executeCommand("usb keyboard")
    suspend fun usbClicker(): Result<String> = executeCommand("usb clicker")
    suspend fun usbU2f(): Result<String> = executeCommand("usb u2f")
    suspend fun runIButton(): Result<String> = executeCommand("ibutton")
    suspend fun micSpectrum(): Result<String> = executeCommand("mic spectrum")
    suspend fun micRecord(): Result<String> = executeCommand("mic record")
    suspend fun runMegalodon(): Result<String> = executeCommand("megalodon")
    suspend fun runQrCodes(): Result<String> = executeCommand("qrcode")

    suspend fun wireUart(): Result<String> = executeCommand("uart")
    suspend fun wireI2c(): Result<String> = executeCommand("i2c")
    suspend fun wireSpi(): Result<String> = executeCommand("spi")
    suspend fun wireJtag(): Result<String> = executeCommand("jtag")
    suspend fun wireMultimeter(): Result<String> = executeCommand("multimeter")

    suspend fun gpsWardriving(mode: String = "both"): Result<String> =
        executeBuiltCommand { "wardriving ${SecurityUtils.sanitizeIdentifier(mode, 16, "both").lowercase()}" }
    suspend fun gpsTracker(): Result<String> = executeCommand("gps tracker")
    suspend fun runBruceJsFile(path: String): Result<String> =
        executeBuiltCommand { "js run_from_file ${SecurityUtils.quoteCliPath(validateSafeArgument(path, "BruceJS path"))}" }

    /**
     * nRF24 2.4GHz Spectrum / Channel Scan across channels 0-125.
     */
    suspend fun scanNrf24(): Result<String> =
        executeWithFallback(
            listOf(
                "nrf24 scan" to 10_000L,
                "nrf24 spectrum" to 10_000L,
                "nrf24 sniff" to 10_000L
            )
        )

    /**
     * Sub-GHz Scan / Frequency Analyzer / RX via TI CC1101 + External SMA Antenna (300-928 MHz).
     */
    suspend fun scanSubGhz(frequencyHz: Long? = null): Result<String> {
        val commands = buildList {
            if (frequencyHz != null) {
                add(buildSubGhzRxCommand(frequencyHz) to 12_000L)
            }
            add("subghz freq_analyzer" to 12_000L)
            add("subghz scan" to 12_000L)
            if (frequencyHz == null) {
                add("subghz rx" to 12_000L)
            }
        }
        val result = executeWithFallback(commands)
        result.getOrNull()?.let { output ->
            recordSubGhzDiscovery(output, frequencyHz)
        }
        return result
    }

    /**
     * Stop active Sub-GHz RX / Scan on Bruce firmware.
     */
    suspend fun stopSubGhz(): Result<String> =
        executeCommand("subghz stop")

    /**
     * Hardware BLE Scan via T-Embed ESP32-S3 + External 2.4 GHz Antenna.
     */
    suspend fun scanBle(): Result<String> {
        val result = executeWithFallback(
            listOf(
                "ble scan" to 10_000L,
                "blescan" to 10_000L,
                "scanble" to 10_000L,
                "js print(JSON.stringify(ble.scan()))" to 10_000L
            )
        )
        result.getOrNull()?.let { output ->
            recordHardwareBleDiscoveries(output)
        }
        return result
    }

    /**
     * Stop active BLE scan on Bruce firmware.
     */
    suspend fun stopBleScan(): Result<String> {
        executeCommand("stopscan")
        return executeCommand("ble stop")
    }

    /**
     * 13.56 MHz NFC Scan / Read via onboard PN532.
     */
    suspend fun scanNfc(): Result<String> {
        val result = executeWithFallback(
            listOf(
                "nfc read" to 10_000L,
                "nfc scan" to 10_000L,
                "nfc detect" to 10_000L
            )
        )
        result.getOrNull()?.let { output ->
            recordTagDiscovery(output, DeviceType.NFC, defaultFreqHz = 13_560_000L)
        }
        return result
    }

    /**
     * 125 kHz Low-Frequency RFID Scan / Read.
     */
    suspend fun scanRfid(): Result<String> {
        val result = executeWithFallback(
            listOf(
                "rfid read" to 10_000L,
                "lfrfid read" to 10_000L,
                "rfid scan" to 10_000L
            )
        )
        result.getOrNull()?.let { output ->
            recordTagDiscovery(output, DeviceType.RFID, defaultFreqHz = 125_000L)
        }
        return result
    }

    /**
     * Infrared RX / Scan via onboard IR receiver.
     */
    suspend fun scanInfrared(): Result<String> =
        executeWithFallback(
            listOf(
                "ir rx" to 10_000L,
                "infrared rx" to 10_000L,
                "ir read" to 10_000L
            )
        )

    /**
     * 1-Wire iButton Read.
     */
    suspend fun readIButton(): Result<String> =
        executeCommand("ibutton read", timeoutMs = 10_000L)

    private suspend fun executeWithFallback(commands: List<Pair<String, Long>>): Result<String> {
        var lastResult: Result<String> = Result.failure(IllegalStateException("No scan command executed"))
        for ((cmd, timeoutMs) in commands) {
            val res = executeCommand(cmd, timeoutMs = timeoutMs)
            if (res.isSuccess) {
                lastResult = res
                val body = res.getOrDefault("").trim()
                if (body.isNotEmpty() && !isUnsupportedCommandResponse(body)) {
                    return res
                }
            } else {
                lastResult = res
            }
        }
        return lastResult
    }

    private fun recordSubGhzDiscovery(output: String, requestedFreqHz: Long?) {
        val trimmed = output.trim()
        if (trimmed.isBlank() || isUnsupportedCommandResponse(trimmed)) return
        val freqMatch = Regex("""(\d{3,4}(?:\.\d+)?)\s*mhz""", RegexOption.IGNORE_CASE).find(trimmed)
        val detectedFreqHz = freqMatch?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1_000_000.0).toLong() }
            ?: requestedFreqHz
            ?: 433_920_000L
        val rssiMatch = Regex("""(-?\d{2,3})\s*dBm""", RegexOption.IGNORE_CASE).find(trimmed)
        val rssi = rssiMatch?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(-120, 0) ?: -75
        val freqLabel = String.format(java.util.Locale.US, "%.2f MHz", detectedFreqHz / 1_000_000.0)
        scope.launch {
            runCatching {
                deviceRepository.recordDevice(
                    identifier = "SUBGHZ:$detectedFreqHz",
                    name = "Sub-GHz $freqLabel",
                    type = DeviceType.SUBGHZ,
                    rssi = rssi,
                    frequency = detectedFreqHz,
                    metadata = """{"source":"cc1101","raw":${BaiJson.default.encodeToString(JsonPrimitive(trimmed.take(200)))}}"""
                )
            }
        }
    }

    private fun recordHardwareBleDiscoveries(output: String) {
        val trimmed = output.trim()
        if (trimmed.isBlank() || isUnsupportedCommandResponse(trimmed)) return
        val macMatches = MAC_REGEX_FINDER.findAll(trimmed.uppercase()).map { it.value.replace('-', ':') }.distinct().toList()
        scope.launch {
            macMatches.forEach { mac ->
                runCatching {
                    deviceRepository.recordDevice(
                        identifier = mac,
                        name = null,
                        type = DeviceType.BLE,
                        rssi = -70,
                        metadata = """{"source":"esp32_ble"}"""
                    )
                }
            }
        }
    }

    private fun recordTagDiscovery(output: String, type: DeviceType, defaultFreqHz: Long) {
        val trimmed = output.trim()
        if (trimmed.isBlank() || isUnsupportedCommandResponse(trimmed)) return
        val uidMatch = Regex("""(?:UID|ID|Key)\s*[:=]\s*([0-9A-Fa-f:\-\s]{4,32})""", RegexOption.IGNORE_CASE).find(trimmed)
        val rawId = uidMatch?.groupValues?.get(1)?.trim()?.replace(Regex("""\s+"""), ":")
            ?: return
        scope.launch {
            runCatching {
                deviceRepository.recordDevice(
                    identifier = "${type.name}:$rawId",
                    name = "${type.name} $rawId",
                    type = type,
                    rssi = 0,
                    frequency = defaultFreqHz,
                    metadata = """{"source":"t_embed","uid":"$rawId"}"""
                )
            }
        }
    }

    /**
     * nRF24 2.4GHz RF Sniffer.
     */
    suspend fun sniffNrf24(channel: Int? = null): Result<String> =
        executeBuiltCommand { buildNrf24SniffCommand(channel) }

    /**
     * nRF24 MouseJacking Attack.
     */
    suspend fun attackNrf24(address: String): Result<String> =
        executeBuiltCommand { buildNrf24AttackCommand(address) }

    /**
     * Set WS2812 8-LED ring RGB color and animation.
     */
    suspend fun setLed(red: Int, green: Int, blue: Int, index: Int? = null): Result<String> =
        executeBuiltCommand { buildLedCommand(red, green, blue, index) }

    /**
     * Forward remote navigation button press to Bruce GUI input handler.
     */
    suspend fun sendRemoteInput(button: DeviceRemoteButton, longPress: Boolean = false): Result<String> {
        val pressMode = if (longPress) " long" else ""
        return executeCommand("input send ${button.name.lowercase()}$pressMode")
    }

    /**
     * Parse Wi-Fi scan output text into structured WiFiNetwork objects.
     * Supports standard Bruce/Flipper framing, Marauder key-value lines,
     * bracketed tokens, tabular outputs, CSV, and JSON payloads.
     */
    fun parseWiFiScan(output: String): List<WiFiNetwork> {
        val byBssid = linkedMapOf<String, WiFiNetwork>()
        val cleanOutput = cleanResponse(output).trim()
        if (cleanOutput.isBlank() || cleanOutput == "OK") return emptyList()

        // 1. Check for JSON array or object (even if preceded by CLI echo or terminal framing)
        val startBracket = cleanOutput.indexOf('[')
        val endBracket = cleanOutput.lastIndexOf(']')
        val startBrace = cleanOutput.indexOf('{')
        val endBrace = cleanOutput.lastIndexOf('}')

        val jsonCandidate = when {
            startBracket in 0..<endBracket -> cleanOutput.substring(startBracket, endBracket + 1)
            startBrace in 0..<endBrace -> cleanOutput.substring(startBrace, endBrace + 1)
            else -> null
        }

        if (jsonCandidate != null) {
            try {
                val element = runCatching {
                    BaiJson.default.parseToJsonElement(jsonCandidate)
                }.getOrNull()
                val jsonArray = when (element) {
                    is JsonArray -> element
                    is JsonObject -> {
                        findJsonArray(element, "networks", "aps", "results", "scan", "data")
                    }
                    else -> null
                }
                if (jsonArray != null) {
                    for (item in jsonArray) {
                        val obj = (item as? JsonObject) ?: continue
                        val rawBssid = findJsonString(obj, "bssid", "mac", "address", "addr") ?: ""
                        val bssid = rawBssid.replace('-', ':').uppercase()
                        if (!MAC_REGEX.matches(bssid)) continue

                        val ssid = findJsonString(obj, "ssid", "essid", "name", "ap_name") ?: "<hidden>"
                        val ch = findJsonInt(obj, "channel", "ch") ?: 1
                        val rawRssi = findJsonInt(obj, "rssi", "signal", "dbm") ?: -70
                        val rssi = -Math.abs(rawRssi)
                        val enc = findJsonString(obj, "encryption", "encryptionType", "enc", "auth", "security") ?: "WPA2"
                        byBssid[bssid] = WiFiNetwork(
                            ssid = ssid.ifBlank { "<hidden>" },
                            bssid = bssid,
                            channel = ch.coerceIn(1, 196),
                            rssi = rssi.coerceIn(-120, 0),
                            encryption = enc
                        )
                    }
                    if (byBssid.isNotEmpty()) return byBssid.values.toList()
                }
            } catch (_: Exception) {}
        }

        // 2. Line-by-line parsing
        val lines = cleanOutput.lines()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isBlank() || trimmed.startsWith("---") || trimmed.startsWith("===") || trimmed == "OK") continue
            if (trimmed.equals("SSID", ignoreCase = true) ||
                (trimmed.startsWith("Scanning", ignoreCase = true) && !trimmed.contains(":")) ||
                (trimmed.startsWith("Starting", ignoreCase = true) && !trimmed.contains(":")) ||
                trimmed.equals("Scan complete", ignoreCase = true) ||
                trimmed.equals("Scan stopped", ignoreCase = true) ||
                trimmed.startsWith("ESP32 Marauder", ignoreCase = true)
            ) continue

            // 2A. Check for Marauder bracketed key-value format: [CH: 6] [RSSI: -72] [BSSID: ...] [ESSID: ...] [ENC: ...]
            val bracketPairs = Regex("""\[([a-zA-Z0-9_-]+):\s*([^\]]+)\]""").findAll(trimmed).associate {
                it.groupValues[1].uppercase() to it.groupValues[2].trim()
            }
            val bracketBssid = bracketPairs["BSSID"] ?: bracketPairs["MAC"] ?: bracketPairs["ADDR"]
            if (bracketBssid != null) {
                val bssid = bracketBssid.replace('-', ':').uppercase()
                if (MAC_REGEX.matches(bssid)) {
                    val ssid = bracketPairs["ESSID"] ?: bracketPairs["SSID"] ?: bracketPairs["NAME"] ?: "<hidden>"
                    val ch = bracketPairs["CH"]?.toIntOrNull() ?: bracketPairs["CHANNEL"]?.toIntOrNull() ?: 1
                    val rawRssi = bracketPairs["RSSI"]?.replace("dBm", "")?.trim()?.toIntOrNull() ?: -70
                    val enc = bracketPairs["ENC"] ?: bracketPairs["ENCRYPTION"] ?: bracketPairs["AUTH"] ?: bracketPairs["ENCRYPTIONTYPE"] ?: "WPA2"
                    byBssid[bssid] = WiFiNetwork(
                        ssid = ssid.ifBlank { "<hidden>" },
                        bssid = bssid,
                        channel = ch.coerceIn(1, 196),
                        rssi = (-Math.abs(rawRssi)).coerceIn(-120, 0),
                        encryption = enc
                    )
                    continue
                }
            }

            // 2B. Check for Comma-separated (CSV) format
            if (trimmed.contains(",")) {
                val parts = trimmed.split(",").map { it.trim().removeSurrounding("\"").removeSurrounding("'") }
                val bssidPart = parts.firstOrNull { p -> MAC_REGEX.matches(p.replace('-', ':').uppercase()) }
                if (bssidPart != null) {
                    val bssid = bssidPart.replace('-', ':').uppercase()
                    val otherParts = parts.filter { it != bssidPart }
                    val ssid = otherParts.firstOrNull { it.toIntOrNull() == null && !it.startsWith("-") } ?: "<hidden>"
                    val ch = otherParts.firstOrNull { it.toIntOrNull()?.let { num -> num in 1..196 } == true }?.toIntOrNull() ?: 1
                    val rawRssi = otherParts.firstOrNull { it.toIntOrNull()?.let { num -> num in -120..120 } == true }?.toIntOrNull() ?: -70
                    val enc = otherParts.firstOrNull { it.contains("WPA", ignoreCase = true) || it.contains("WEP", ignoreCase = true) || it.contains("OPEN", ignoreCase = true) } ?: "WPA2"
                    byBssid[bssid] = WiFiNetwork(
                        ssid = ssid.ifBlank { "<hidden>" },
                        bssid = bssid,
                        channel = ch.coerceIn(1, 196),
                        rssi = (-Math.abs(rawRssi)).coerceIn(-120, 0),
                        encryption = enc
                    )
                    continue
                }
            }

            // 2C. Generic line parsing via MAC finder (supporting Marauder list -a, tabular, and standard outputs)
            val macMatch = MAC_REGEX_FINDER.find(trimmed) ?: continue
            val bssid = macMatch.value.replace('-', ':').uppercase()
            val lineWithoutMac = (trimmed.substring(0, macMatch.range.first) + " " + trimmed.substring(macMatch.range.last + 1)).trim()

            // Channel: Labeled channel "Channel: 6" or "[CH: 6]" or standalone number
            val labeledChannel = Regex("""(?i)\b(?:ch(?:annel)?)\b[:\s]*(\d{1,3})""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""\[CH:\s*(\d{1,3})\]""", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.get(1)?.toIntOrNull()

            val validChannels = Regex("""\b([1-9]|1[0-4]|36|40|44|48|52|56|60|64|100|104|108|112|116|120|124|128|132|136|140|144|149|153|157|161|165)\b""")
                .findAll(lineWithoutMac)
                .map { it.groupValues[1].toInt() }
                .toList()

            val channel = labeledChannel ?: run {
                // If line starts with bracketed index "[idx] ...", prefer any channel appearing after the index
                val hasBracketIndex = trimmed.startsWith("[") && Regex("""^\[\d+\]""").containsMatchIn(trimmed)
                if (hasBracketIndex && validChannels.size > 1) {
                    validChannels.last()
                } else {
                    validChannels.firstOrNull() ?: 1
                }
            }

            // RSSI: Look for labeled RSSI "RSSI: -62", parenthesized "(-75 dBm)", or negative numbers "-45 dBm", "-65"
            val rawRssi = Regex("""(?i)\brssi[:\s]*(-?\d{1,3})""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""(?i)\((-?\d{1,3})\s*(?:dBm|dbm)?\)""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""(?i)(?:(?<=\s)|^)(-\d{1,3})\s*(?:dBm|dbm)?""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""(?:(?<=\s)|^)(-\d{1,3})\b""").find(lineWithoutMac)?.groupValues?.get(1)?.toIntOrNull()
                ?: -70
            val rssi = (-Math.abs(rawRssi)).coerceIn(-120, 0)

            // Encryption: Look for label "Enc: WPA2", bracketed "[WPA2]", or known keywords
            val encryption = Regex("""(?i)\benc(?:ryption)?[:\s]*([a-zA-Z0-9/_-]+)""").find(trimmed)?.groupValues?.get(1)
                ?: Regex("""\[([a-zA-Z0-9/_-]+)\]""").findAll(trimmed).map { it.groupValues[1] }.firstOrNull { it.toIntOrNull() == null && !it.startsWith("CH", ignoreCase = true) && !it.startsWith("RSSI", ignoreCase = true) }
                ?: Regex("""(?i)\b(WPA[123]?|WPA2?-PSK|WEP|OPEN|OWE|WPA/WPA2)\b""").find(trimmed)?.groupValues?.get(1)
                ?: "WPA2"

            // SSID: Quoted string "My SSID", labeled "SSID: My SSID", or tabular leftovers
            val quotedSsid = Regex("""["']([^"']+)["']""").find(trimmed)?.groupValues?.get(1)?.trim()
            val labeledSsid = Regex("""(?i)\b(?:e?ssid)[:\s]+(.+?)(?=\s+(?:bssid|mac|ch|channel|rssi|enc|encryption)\b|$)""").find(trimmed)?.groupValues?.get(1)?.trim()

            val ssid = quotedSsid ?: labeledSsid ?: run {
                var clean = lineWithoutMac
                clean = clean.replace(Regex("""^[0-9]+[:\s]+"""), "")
                clean = clean.replace(Regex("""(?:(?<=\s)|^)(-\d{1,3})\s*(?:dBm|dbm)?(?=\s|$)""", RegexOption.IGNORE_CASE), " ")
                clean = clean.replace(Regex("""\b(WPA[123]?|WPA2?-PSK|WEP|OPEN|OWE|WPA/WPA2)\b""", RegexOption.IGNORE_CASE), " ")
                clean = clean.replace(Regex("""\[[^\]]*\]"""), " ")
                clean = clean.replace(Regex("""\b(ch|channel|rssi|enc|encryption|bssid|mac|ssid|essid)\b""", RegexOption.IGNORE_CASE), " ")
                clean = clean.replace(Regex("""\b${channel}\b"""), " ")
                clean.trim().replace(Regex("""\s+"""), " ").takeIf { it.isNotBlank() } ?: "<hidden>"
            }

            val existing = byBssid[bssid]
            if (existing == null || rssi > existing.rssi) {
                byBssid[bssid] = WiFiNetwork(
                    ssid = ssid.ifBlank { "<hidden>" },
                    bssid = bssid,
                    channel = channel.coerceIn(1, 196),
                    rssi = rssi,
                    encryption = encryption
                )
            }
        }

        return byBssid.values.toList()
    }

    private fun cleanResponse(response: String): String {
        return response
            .replace(ANSI_ESCAPE_REGEX, "")
            .replace(BruceBleConstants.DELIMITER_START, "")
            .replace(BruceBleConstants.DELIMITER_OK, "")
            .replace(BruceBleConstants.DELIMITER_ERR, "")
            .replace(BruceBleConstants.DELIMITER_STUDIO_START, "")
            .replace(BruceBleConstants.DELIMITER_STUDIO_OK, "")
            .replace(BruceBleConstants.DELIMITER_STUDIO_ERR, "")
            .replace("> ", "")
            .trim()
    }

    private fun findJsonString(obj: JsonObject, vararg keys: String): String? {
        for (k in keys) {
            val entry = obj.entries.firstOrNull { it.key.equals(k, ignoreCase = true) }
            val content = (entry?.value as? JsonPrimitive)?.contentOrNull
            if (!content.isNullOrBlank()) return content
        }
        return null
    }

    private fun findJsonInt(obj: JsonObject, vararg keys: String): Int? {
        for (k in keys) {
            val entry = obj.entries.firstOrNull { it.key.equals(k, ignoreCase = true) }
            val intVal = (entry?.value as? JsonPrimitive)?.intOrNull
            if (intVal != null) return intVal
            val strVal = (entry?.value as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            if (strVal != null) return strVal
        }
        return null
    }

    private fun findJsonArray(obj: JsonObject, vararg keys: String): JsonArray? {
        for (k in keys) {
            val entry = obj.entries.firstOrNull { it.key.equals(k, ignoreCase = true) }
            val array = entry?.value as? JsonArray
            if (array != null) return array
        }
        return null
    }

    companion object {
        private const val TAG = "BruceProtocol"
        private val MAC_REGEX = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")
        private val MAC_REGEX_FINDER = Regex("(?i)\\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\\b")
        private val NRF24_ADDR_REGEX = Regex("^(?:[0-9A-Fa-f]{2}:){2,4}[0-9A-Fa-f]{2}$|^[0-9A-Fa-f]{6,10}$")
        private val ANSI_ESCAPE_REGEX = Regex("\u001B\\[[0-9;]*[A-Za-z]")

        /**
         * Normalize storage paths to Bruce's /sdcard/ mount and validate against traversal/quotes.
         */
        fun validateStoragePath(path: String): String {
            val trimmed = path.trim()
            val withRoot = when {
                trimmed.startsWith("/ext/") || trimmed == "/ext" ||
                    trimmed.startsWith("/sdcard/") || trimmed == "/sdcard" ||
                    trimmed.startsWith("/int/") || trimmed == "/int" ||
                    trimmed.startsWith("/littlefs/") || trimmed == "/littlefs" ||
                    trimmed.startsWith("/spiffs/") || trimmed == "/spiffs" -> trimmed
                trimmed.startsWith("/") -> "/sdcard$trimmed"
                else -> "/sdcard/$trimmed"
            }
            val validated = SecurityUtils.validateDevicePath(withRoot)
            if (validated.contains('"') || validated.contains('`') || validated.contains("$(")) {
                throw SecurityException("Path contains disallowed shell characters")
            }
            return validated
        }

        fun validateSafeArgument(value: String, fieldName: String): String {
            val trimmed = value.trim()
            if (trimmed.isEmpty() || trimmed.length > 128) {
                throw SecurityException("$fieldName has invalid length")
            }
            if (trimmed.any { it.code < 0x20 || it == '"' || it == '\'' || it == ';' || it == '|' || it == '&' || it == '`' } ||
                trimmed.contains("$(")
            ) {
                throw SecurityException("$fieldName contains disallowed characters")
            }
            return trimmed
        }

        fun validateBssid(bssid: String): String {
            val clean = bssid.trim()
            if (!MAC_REGEX.matches(clean)) {
                throw IllegalArgumentException("Invalid BSSID MAC format: $bssid")
            }
            return clean
        }

        fun validateNrf24Address(address: String): String {
            val clean = address.trim().uppercase()
            if (!NRF24_ADDR_REGEX.matches(clean)) {
                throw IllegalArgumentException("Invalid nRF24 address: $address")
            }
            return clean
        }

        private fun buildPathCommand(prefix: String, path: String): String =
            "$prefix \"${validateStoragePath(path)}\""

        fun buildSubGhzTxCommand(path: String): String =
            buildPathCommand("subghz tx", path)

        fun buildSubGhzRxCommand(frequencyHz: Long? = null): String {
            if (frequencyHz == null) return "subghz rx"
            if (frequencyHz !in 300_000_000L..928_000_000L) {
                throw IllegalArgumentException("Sub-GHz frequency out of CC1101 range (300-928 MHz): $frequencyHz")
            }
            return "subghz rx $frequencyHz"
        }

        fun buildIrTxCommand(path: String, signalName: String? = null): String {
            val base = buildPathCommand("ir tx", path)
            val cleanSignal = signalName?.takeIf { it.isNotBlank() }
                ?.let { validateSafeArgument(it, "Signal name") }
            return if (cleanSignal != null) "$base \"$cleanSignal\"" else base
        }

        fun buildNfcEmulateCommand(path: String): String =
            buildPathCommand("nfc emulate", path)

        fun buildRfidEmulateCommand(path: String): String =
            buildPathCommand("rfid emulate", path)

        fun buildIButtonEmulateCommand(path: String): String =
            buildPathCommand("ibutton emulate", path)

        fun buildBadUsbCommand(path: String): String =
            buildPathCommand("badusb run", path)

        fun buildBleSpamCommand(args: String? = null): String {
            val cleanArgs = args?.takeIf { it.isNotBlank() }
                ?.let { validateSafeArgument(it, "BLE spam args") }
            return if (cleanArgs != null) "ble_spam $cleanArgs" else "ble_spam"
        }

        fun buildWifiDeauthCommand(bssid: String, channel: Int? = null): String {
            val cleanBssid = validateBssid(bssid)
            val chArg = channel?.let { " ${it.coerceIn(1, 196)}" } ?: ""
            return "wifi deauth $cleanBssid$chArg"
        }

        fun buildWifiBeaconCommand(ssid: String? = null, stop: Boolean = false): String {
            if (stop) return "wifi beacon stop"
            val cleanSsid = ssid?.takeIf { it.isNotBlank() }
                ?.let { validateSafeArgument(it, "SSID") }
            return if (cleanSsid != null) "wifi beacon \"$cleanSsid\"" else "wifi beacon"
        }

        fun buildWifiPortalCommand(portalName: String? = null, stop: Boolean = false): String {
            if (stop || portalName?.trim()?.equals("stop", ignoreCase = true) == true) {
                return "wifi portal stop"
            }
            val safePortal = SecurityUtils.sanitizeIdentifier(
                portalName ?: "portal",
                maxLength = 64,
                fallback = "portal"
            )
            return "wifi portal start $safePortal"
        }

        fun buildNrf24SniffCommand(channel: Int? = null): String {
            val chArg = channel?.let { " ${it.coerceIn(0, 125)}" } ?: ""
            return "nrf24 sniff$chArg"
        }

        fun buildNrf24AttackCommand(address: String): String =
            "nrf24 attack ${validateNrf24Address(address)}"

        fun buildLedCommand(red: Int, green: Int, blue: Int, index: Int? = null): String {
            val r = red.coerceIn(0, 255)
            val g = green.coerceIn(0, 255)
            val b = blue.coerceIn(0, 255)
            return if (index != null) {
                "led set ${index.coerceIn(0, 255)} $r $g $b"
            } else {
                "led $r $g $b"
            }
        }

        fun wifiChannelToFrequencyHz(channel: Int): Long? = when {
            channel in 1..13 -> (2407L + channel * 5L) * 1_000_000L
            channel == 14 -> 2484_000_000L
            channel in 32..177 -> (5000L + channel * 5L) * 1_000_000L
            else -> null
        }

        fun buildKarmaAttackCommand(
            hopMs: Int = 2000,
            deauthMs: Int = 30000,
            vulnerableThreshold: Int = 3,
            autoPortalDelayMs: Int = 2000,
            portalName: String? = null
        ): String {
            val hop = hopMs.coerceIn(200, 10_000)
            val deauth = deauthMs.coerceIn(1000, 120_000)
            val thresh = vulnerableThreshold.coerceIn(1, 20)
            val delay = autoPortalDelayMs.coerceIn(500, 30_000)
            val portalArg = portalName?.takeIf { it.isNotBlank() }?.let {
                " portal=${SecurityUtils.sanitizeIdentifier(it, 64, "portal")}"
            }.orEmpty()
            return "wifi karma start hop=$hop deauth=$deauth threshold=$thresh delay=$delay$portalArg"
        }

        fun buildEnhancedDeauthCommand(
            mode: String = "all",
            targetMac: String? = null,
            channel: Int? = null
        ): String {
            val cleanMode = SecurityUtils.sanitizeIdentifier(mode, 24, "all").lowercase()
            val macArg = targetMac?.takeIf { it.isNotBlank() }?.let { " ${validateBssid(it)}" }.orEmpty()
            val chArg = channel?.let { " ${it.coerceIn(1, 196)}" }.orEmpty()
            return "wifi deauth $cleanMode$macArg$chArg"
        }

        fun buildWifiHandshakeCommand(bssid: String, channel: Int? = null): String {
            val cleanBssid = validateBssid(bssid)
            val chArg = channel?.let { " ${it.coerceIn(1, 196)}" }.orEmpty()
            return "wifi handshake $cleanBssid$chArg"
        }

        fun buildClonePortalCommand(
            ssid: String,
            channel: Int? = null,
            withDeauth: Boolean = false,
            withVerify: Boolean = false
        ): String {
            val cleanSsid = validateSafeArgument(ssid, "SSID")
            val chArg = channel?.let { " ch=${it.coerceIn(1, 196)}" }.orEmpty()
            val mode = when {
                withDeauth && withVerify -> "deauth_clone_verify"
                withDeauth -> "deauth_clone"
                else -> "clone"
            }
            return "wifi portal $mode \"$cleanSsid\"$chArg"
        }

        fun buildBeaconModeCommand(mode: String, customValue: String? = null): String {
            val cleanMode = SecurityUtils.sanitizeIdentifier(mode, 24, "funny").lowercase()
            val cleanCustom = customValue?.takeIf { it.isNotBlank() }?.let {
                " \"${validateSafeArgument(it, "beacon value")}\""
            }.orEmpty()
            return "wifi beacon $cleanMode$cleanCustom"
        }

        fun buildConfiguredPortalCommand(
            portalName: String,
            gatewayIp: String? = null,
            passwordMode: Boolean = false
        ): String {
            val safePortal = SecurityUtils.sanitizeIdentifier(portalName, 64, "portal")
            val gwArg = gatewayIp?.takeIf { it.isNotBlank() }?.let {
                " gw=${validateSafeArgument(it, "Gateway IP")}"
            }.orEmpty()
            val pwdArg = if (passwordMode) " pwd=1" else ""
            return "wifi portal start $safePortal$gwArg$pwdArg"
        }

        fun buildNetCutCommand(targetIp: String? = null): String {
            val cleanIp = targetIp?.takeIf { it.isNotBlank() }?.let {
                " ${validateSafeArgument(it, "target IP")}"
            }.orEmpty()
            return "wifi netcut$cleanIp"
        }

        fun buildConfiguredBleSpamCommand(
            target: String = "all",
            advMs: Int = 100,
            gapMs: Int = 20,
            txPowerDbm: Int = 9,
            macRandom: Boolean = true
        ): String {
            val cleanTarget = SecurityUtils.sanitizeIdentifier(target, 24, "all").lowercase()
            val adv = advMs.coerceIn(20, 2000)
            val gap = gapMs.coerceIn(5, 1000)
            val pwr = txPowerDbm.coerceIn(-12, 9)
            val rand = if (macRandom) 1 else 0
            return "ble_spam $cleanTarget adv=$adv gap=$gap tx=$pwr rand=$rand"
        }

        fun buildBleSuiteCommand(
            category: String,
            mode: String,
            customText: String? = null
        ): String {
            val cleanCat = SecurityUtils.sanitizeIdentifier(category, 32, "hid_exploit").lowercase()
            val cleanMode = SecurityUtils.sanitizeIdentifier(mode, 32, "default")
            val extra = customText?.takeIf { it.isNotBlank() }?.let {
                " \"${validateSafeArgument(it, "BLE Suite text")}\""
            }.orEmpty()
            return "ble suite $cleanCat $cleanMode$extra"
        }

        fun buildBadBleCommand(scriptPath: String? = null): String {
            val clean = scriptPath?.takeIf { it.isNotBlank() }?.let {
                " ${SecurityUtils.quoteCliPath(it)}"
            }.orEmpty()
            return "badble$clean"
        }

        fun buildIBeaconCommand(
            name: String = "Bruce",
            uuid: String = "e4c159a0-8c82-11e6-bdf4-0800200c9a66",
            major: Int = 0x004C
        ): String {
            val cleanName = validateSafeArgument(name, "iBeacon name")
            val cleanUuid = validateSafeArgument(uuid, "iBeacon UUID")
            return "ble ibeacon \"$cleanName\" $cleanUuid ${major.coerceIn(0, 65535)}"
        }

        fun buildRfidEmulateArgsCommand(args: String? = null): String {
            val clean = args?.takeIf { it.isNotBlank() }?.let {
                " ${validateSafeArgument(it, "RFID emulate args")}"
            }.orEmpty()
            return "rfid emulate$clean"
        }
    }
}

data class BruceCommandLog(
    val timestampMs: Long,
    val command: String,
    val ok: Boolean,
    val output: String
)
