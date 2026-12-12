package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ai.AIProviderType
import com.bai.studio.ai.AiClient
import com.bai.studio.ble.BruceProtocol
import com.bai.studio.ble.DeviceFileSystem
import com.bai.studio.data.db.DeviceType
import com.bai.studio.data.db.TrackedDevice
import com.bai.studio.data.repository.DeviceRepository
import com.bai.studio.domain.model.*
import com.bai.studio.domain.protocol.SecurityLevel as ProtocolSecurityLevel
import com.bai.studio.domain.protocol.SubGhzParser
import com.bai.studio.security.SecurePreferencesManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject

object OracleHandoff {
    private val _pendingTarget = MutableStateFlow<Pair<TrackedDevice, AnalysisType>?>(null)
    val pendingTarget: StateFlow<Pair<TrackedDevice, AnalysisType>?> = _pendingTarget.asStateFlow()

    fun request(device: TrackedDevice, type: AnalysisType = AnalysisType.FULL_ANALYSIS) {
        _pendingTarget.value = device to type
    }

    fun consume(): Pair<TrackedDevice, AnalysisType>? {
        val target = _pendingTarget.value
        _pendingTarget.value = null
        return target
    }
}

@HiltViewModel
class SpectralOracleViewModel @Inject constructor(
    private val fileSystem: DeviceFileSystem,
    private val aiClient: AiClient,
    private val securePrefs: SecurePreferencesManager,
    private val bruceProtocol: BruceProtocol,
    private val deviceRepository: DeviceRepository
) : ViewModel() {

    private val rawContentByPath = mutableMapOf<String, String>()

    // Available signals for analysis
    private val _availableSignals = MutableStateFlow<List<SignalCapture>>(emptyList())
    val availableSignals: StateFlow<List<SignalCapture>> = _availableSignals.asStateFlow()

    // Selected signal
    private val _selectedSignal = MutableStateFlow<SignalCapture?>(null)
    val selectedSignal: StateFlow<SignalCapture?> = _selectedSignal.asStateFlow()

    // Tracked devices from Device Tracker
    val trackedDevices: StateFlow<List<TrackedDevice>> = deviceRepository.getAllDevices()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    private val _selectedTrackedDevice = MutableStateFlow<TrackedDevice?>(null)
    val selectedTrackedDevice: StateFlow<TrackedDevice?> = _selectedTrackedDevice.asStateFlow()

    // Analysis type
    private val _analysisType = MutableStateFlow(AnalysisType.FULL_ANALYSIS)
    val analysisType: StateFlow<AnalysisType> = _analysisType.asStateFlow()

    // Analysis state
    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    private val _analysisProgress = MutableStateFlow("")
    val analysisProgress: StateFlow<String> = _analysisProgress.asStateFlow()

    // Results
    private val _analysisResult = MutableStateFlow<OracleAnalysisResult?>(null)
    val analysisResult: StateFlow<OracleAnalysisResult?> = _analysisResult.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _executionStatus = MutableStateFlow<String?>(null)
    val executionStatus: StateFlow<String?> = _executionStatus.asStateFlow()

    // History
    private val _analysisHistory = MutableStateFlow<List<AnalysisHistoryItem>>(emptyList())
    val analysisHistory: StateFlow<List<AnalysisHistoryItem>> = _analysisHistory.asStateFlow()

    init {
        loadAvailableSignals()
    }

    fun loadAvailableSignals() {
        viewModelScope.launch {
            val signalsByPath = linkedMapOf<String, SignalCapture>()
            val entryTypePairs = linkedMapOf<String, Pair<FileEntry, SignalType>>()

            for (type in SignalType.entries) {
                for (dir in type.scanDirectories) {
                    try {
                        val listResult = fileSystem.listDirectory(dir)
                        if (listResult.isSuccess) {
                            listResult.getOrThrow()
                                .filter { !it.isDirectory && it.name.endsWith(type.extension, ignoreCase = true) }
                                .forEach { file ->
                                    entryTypePairs.putIfAbsent(file.path, file to type)
                                }
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Continue scanning remaining directories
                    }
                }
            }

            val batchResults = fileSystem.readFilesBatch(entryTypePairs.values.map { it.first })
            for ((path, pair) in entryTypePairs) {
                val (file, type) = pair
                val content = batchResults[path]?.getOrNull() ?: continue
                rawContentByPath[path] = content
                val baseName = file.name.removeSuffix(type.extension)
                val capture = when (type) {
                    SignalType.SUBGHZ -> SignalParser.parseSubGhz(content, path, baseName)
                    SignalType.INFRARED -> SignalParser.parseInfrared(content, path, baseName).firstOrNull()
                    SignalType.NFC -> SignalParser.parseNfc(content, path, baseName)
                    SignalType.RFID -> SignalParser.parseRfid(content, path, baseName)
                    SignalType.IBUTTON -> SignalParser.parseIButton(content, path, baseName)
                }
                if (capture != null) {
                    signalsByPath[path] = capture
                }
            }

            _availableSignals.value = signalsByPath.values.sortedByDescending { it.timestamp }
        }
    }

    fun selectSignal(signal: SignalCapture?) {
        _selectedSignal.value = signal
        if (signal != null) {
            _selectedTrackedDevice.value = null
        }
        _analysisResult.value = null
    }

    fun selectTrackedDevice(device: TrackedDevice?) {
        _selectedTrackedDevice.value = device
        if (device != null) {
            _selectedSignal.value = null
        }
        _analysisResult.value = null
    }

    fun setAnalysisType(type: AnalysisType) {
        _analysisType.value = type
    }

    fun analyzeTrackedDevice(device: TrackedDevice, type: AnalysisType = AnalysisType.FULL_ANALYSIS) {
        selectTrackedDevice(device)
        setAnalysisType(type)
        analyzeSignal()
    }

    fun analyzeSignal() {
        val signal = _selectedSignal.value
        val tracked = _selectedTrackedDevice.value
        if (signal == null && tracked == null) return

        viewModelScope.launch {
            _isAnalyzing.value = true
            _error.value = null
            _analysisResult.value = null

            try {
                _analysisProgress.value = "Preparing target telemetry..."

                val capturedData = if (signal != null) {
                    signalToCapturedData(signal)
                } else {
                    trackedDeviceToCapturedData(tracked!!)
                }
                val targetName = signal?.name ?: (tracked!!.alias ?: tracked.name ?: tracked.identifier)

                _analysisProgress.value = "Building analysis request..."

                val request = SignalIntelRequest(
                    signalData = capturedData,
                    analysisType = _analysisType.value,
                    context = AnalysisContext(securityLevel = SecurityLevel.DEEP)
                )

                val provider = securePrefs.getAiProvider()
                val canCallAi = provider == AIProviderType.LOCAL || securePrefs.hasOpenAiApiKey()
                val result = if (!canCallAi) {
                    _analysisProgress.value = "Running local protocol intelligence (no API key)..."
                    withContext(Dispatchers.Default) {
                        if (signal != null) {
                            performOfflineAnalysis(signal, "API key not configured")
                        } else {
                            performOfflineTrackedDeviceAnalysis(tracked!!, "API key not configured")
                        }
                    }
                } else {
                    _analysisProgress.value = "Consulting the Oracle..."
                    try {
                        performAIAnalysis(request)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _analysisProgress.value = "AI unavailable, running offline protocol parser..."
                        withContext(Dispatchers.Default) {
                            if (signal != null) {
                                performOfflineAnalysis(signal, e.message ?: "AI endpoint unavailable")
                            } else {
                                performOfflineTrackedDeviceAnalysis(tracked!!, e.message ?: "AI endpoint unavailable")
                            }
                        }
                    }
                }

                _analysisResult.value = result

                // Add to history
                _analysisHistory.value = listOf(
                    AnalysisHistoryItem(
                        signalName = targetName,
                        analysisType = _analysisType.value,
                        timestamp = System.currentTimeMillis(),
                        riskLevel = result.threatLevel,
                        summary = result.summary
                    )
                ) + _analysisHistory.value.take(19)

                _analysisProgress.value = "Analysis complete"

            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _error.value = "Analysis failed: ${e.message}"
            } finally {
                _isAnalyzing.value = false
            }
        }
    }

    fun executeSelectedSignal() {
        val signal = _selectedSignal.value ?: return
        viewModelScope.launch {
            _executionStatus.value = null
            val result = bruceProtocol.executeSignalCapture(signal)
            if (result.isSuccess) {
                _executionStatus.value = "Executed ${signal.name} on Bruce hardware"
            } else {
                _error.value = result.exceptionOrNull()?.message ?: "Execution failed"
            }
        }
    }

    fun deauthTrackedWifi(device: TrackedDevice) {
        if (device.type != DeviceType.WIFI) return
        val channel = extractMetadataInt(device.metadata, "channel")
        viewModelScope.launch {
            _executionStatus.value = null
            _error.value = null
            val result = bruceProtocol.deauthWiFi(device.identifier, channel)
            if (result.isSuccess) {
                _executionStatus.value = "Deauth targeting ${device.name ?: device.identifier} (CH ${channel ?: "auto"}) dispatched"
            } else {
                _error.value = result.exceptionOrNull()?.message ?: "Wi-Fi deauth failed"
            }
        }
    }

    fun beaconCloneTrackedWifi(device: TrackedDevice) {
        if (device.type != DeviceType.WIFI) return
        val ssid = (device.name ?: device.alias)?.takeIf { it.isNotBlank() && it != "<hidden>" } ?: device.identifier
        viewModelScope.launch {
            _executionStatus.value = null
            _error.value = null
            val result = bruceProtocol.beaconSpam(ssid = ssid, stop = false)
            if (result.isSuccess) {
                _executionStatus.value = "Beacon clone started for SSID \"$ssid\""
            } else {
                _error.value = result.exceptionOrNull()?.message ?: "Beacon clone failed"
            }
        }
    }

    fun stopWifiAttacks() {
        viewModelScope.launch {
            _executionStatus.value = null
            _error.value = null
            val result = bruceProtocol.stopWifiAttacks()
            if (result.isSuccess) {
                _executionStatus.value = "Wi-Fi radio attacks stopped"
            } else {
                _error.value = result.exceptionOrNull()?.message ?: "Failed to stop Wi-Fi attacks"
            }
        }
    }

    fun runBleSpamForTracked(device: TrackedDevice) {
        viewModelScope.launch {
            _executionStatus.value = null
            _error.value = null
            val result = bruceProtocol.executeCommand(BruceProtocol.buildBleSpamCommand())
            if (result.isSuccess) {
                _executionStatus.value = "BLE spam sweep dispatched near ${device.name ?: device.identifier}"
            } else {
                _error.value = result.exceptionOrNull()?.message ?: "BLE spam failed"
            }
        }
    }

    fun rescanWifiForOracle() {
        viewModelScope.launch {
            _executionStatus.value = "Scanning Wi-Fi via Bruce ESP32-S3..."
            _error.value = null
            val result = bruceProtocol.scanWiFi()
            if (result.isSuccess) {
                val count = result.getOrNull()?.size ?: 0
                _executionStatus.value = "Tracker updated with $count Wi-Fi AP(s)"
            } else {
                _executionStatus.value = null
                _error.value = result.exceptionOrNull()?.message ?: "Wi-Fi scan failed"
            }
        }
    }

    fun clearExecutionStatus() {
        _executionStatus.value = null
    }

    private fun signalToCapturedData(signal: SignalCapture): CapturedSignalData {
        return when (signal) {
            is SignalCapture.SubGhz -> CapturedSignalData(
                frequency = signal.frequency,
                rawTimings = signal.rawData ?: emptyList(),
                modulationType = signal.preset.takeIf { it.isNotEmpty() },
                captureTimestamp = signal.timestamp,
                metadata = mapOf(
                    "type" to "subghz",
                    "name" to signal.name,
                    "protocol" to signal.protocol,
                    "bitLength" to (signal.bitLength?.toString() ?: "unknown"),
                    "keyData" to (signal.keyData ?: "none")
                )
            )
            is SignalCapture.Infrared -> CapturedSignalData(
                frequency = 38_000L,
                rawTimings = signal.rawData ?: emptyList(),
                modulationType = signal.protocol,
                captureTimestamp = signal.timestamp,
                metadata = mapOf(
                    "type" to "infrared",
                    "name" to signal.name,
                    "protocol" to signal.protocol,
                    "address" to signal.address,
                    "command" to signal.command
                )
            )
            is SignalCapture.Nfc -> CapturedSignalData(
                frequency = 13_560_000L,
                rawTimings = emptyList(),
                modulationType = signal.deviceType,
                captureTimestamp = signal.timestamp,
                metadata = mapOf(
                    "type" to "nfc",
                    "name" to signal.name,
                    "protocol" to signal.deviceType,
                    "uid" to signal.uid,
                    "atqa" to (signal.atqa ?: "none"),
                    "sak" to (signal.sak ?: "none")
                )
            )
            is SignalCapture.Rfid -> CapturedSignalData(
                frequency = 125_000L,
                rawTimings = emptyList(),
                modulationType = signal.protocol,
                captureTimestamp = signal.timestamp,
                metadata = mapOf(
                    "type" to "rfid",
                    "name" to signal.name,
                    "protocol" to signal.protocol,
                    "keyData" to signal.keyData
                )
            )
            is SignalCapture.IButton -> CapturedSignalData(
                frequency = 0L,
                rawTimings = emptyList(),
                modulationType = signal.protocol,
                captureTimestamp = signal.timestamp,
                metadata = mapOf(
                    "type" to "ibutton",
                    "name" to signal.name,
                    "protocol" to signal.protocol,
                    "keyData" to signal.keyData
                )
            )
        }
    }

    private fun trackedDeviceToCapturedData(device: TrackedDevice): CapturedSignalData {
        val channel = extractMetadataInt(device.metadata, "channel")
        val encryption = extractMetadataString(device.metadata, "encryption")
        val frequency = when (device.type) {
            DeviceType.WIFI -> channel?.let {
                com.bai.studio.ble.BruceProtocol.wifiChannelToFrequencyHz(it)
            } ?: 2_412_000_000L
            DeviceType.BLE -> 2_402_000_000L
            DeviceType.NFC -> 13_560_000L
            DeviceType.RFID -> 125_000L
            DeviceType.SUBGHZ -> 433_920_000L
            DeviceType.INFRARED -> 38_000L
            else -> 0L
        }
        val meta = buildMap {
            put("source", "device_tracker")
            put("type", device.type.name.lowercase())
            put("identifier", device.identifier)
            put("name", device.alias ?: device.name ?: "<unnamed>")
            put("sightings", device.sightingCount.toString())
            device.manufacturer?.let { put("manufacturer", it) }
            device.subType?.let { put("subType", it) }
            channel?.let { put("channel", it.toString()) }
            encryption?.let { put("encryption", it) }
        }
        return CapturedSignalData(
            frequency = frequency,
            rawTimings = emptyList(),
            modulationType = encryption ?: device.subType ?: device.type.name,
            captureTimestamp = device.lastSeen,
            metadata = meta
        )
    }

    private fun performOfflineTrackedDeviceAnalysis(
        device: TrackedDevice,
        fallbackReason: String
    ): OracleAnalysisResult {
        val displayName = device.alias ?: device.name ?: device.identifier
        return when (device.type) {
            DeviceType.WIFI -> {
                val channel = extractMetadataInt(device.metadata, "channel")
                val freq = channel?.let { com.bai.studio.ble.BruceProtocol.wifiChannelToFrequencyHz(it) } ?: 2_412_000_000L
                val encryption = (extractMetadataString(device.metadata, "encryption") ?: "WPA2").uppercase()
                val isOpenOrWeak = encryption.contains("OPEN") || encryption.contains("WEP")
                val isLegacyWpa = encryption == "WPA" || encryption.contains("WPA_PSK")
                val threatLevel = when {
                    isOpenOrWeak -> OracleRiskLevel.CRITICAL
                    isLegacyWpa -> OracleRiskLevel.HIGH
                    else -> OracleRiskLevel.MODERATE
                }
                val vulns = buildList<VulnItem> {
                    if (isOpenOrWeak) {
                        add(
                            VulnItem(
                                "Unencrypted or Weak ($encryption)",
                                "Traffic on ${device.identifier} can be sniffed or cracked with minimal effort.",
                                VulnerabilitySeverity.CRITICAL
                            )
                        )
                    } else {
                        add(
                            VulnItem(
                                "802.11 Management Frame Exposure",
                                "Deauthentication / PMKID capture possible on $encryption APs without 802.11w MFP enforced.",
                                VulnerabilitySeverity.MEDIUM
                            )
                        )
                    }
                }
                val exploits = listOf(
                    ExploitItem(
                        "Targeted Deauth",
                        "Disrupt client associations on ${device.identifier} (CH ${channel ?: "auto"}) using Bruce ESP32-S3.",
                        "Easy"
                    ),
                    ExploitItem(
                        "SSID Beacon Clone",
                        "Broadcast cloned SSID \"$displayName\" to test client auto-reconnect behavior.",
                        "Easy"
                    )
                )
                OracleAnalysisResult(
                    signalName = displayName,
                    frequency = freq,
                    analysisType = _analysisType.value,
                    summary = "Wi-Fi AP \"$displayName\" (${device.identifier}) on CH ${channel ?: "?"} using $encryption (${device.sightingCount} sighting(s)).",
                    protocolInfo = ProtocolInfo(
                        name = "IEEE 802.11",
                        family = "Wi-Fi",
                        encoding = encryption,
                        isEncrypted = !isOpenOrWeak,
                        isRollingCode = false,
                        confidence = 0.95f
                    ),
                    vulnerabilities = vulns,
                    exploits = exploits,
                    threatLevel = threatLevel,
                    threatAnalysis = "BSSID ${device.identifier} on channel ${channel ?: "unknown"} ($encryption). Ready for Bruce Wi-Fi actions.",
                    recommendations = listOf(
                        "Use the Oracle action bar above to run Targeted Deauth or Beacon Clone on Bruce hardware.",
                        "Verify 802.11w Management Frame Protection and WPA3-SAE if auditing defensive posture."
                    ),
                    rawResponse = "Offline tracker intelligence ($fallbackReason): Wi-Fi $displayName [${device.identifier}] CH=$channel ENC=$encryption",
                    timestamp = System.currentTimeMillis()
                )
            }
            DeviceType.BLE -> {
                OracleAnalysisResult(
                    signalName = displayName,
                    frequency = 2_402_000_000L,
                    analysisType = _analysisType.value,
                    summary = "BLE target \"$displayName\" (${device.identifier}) logged ${device.sightingCount} time(s)${device.manufacturer?.let { " • $it" } ?: ""}.",
                    protocolInfo = ProtocolInfo(
                        name = "Bluetooth Low Energy",
                        family = "2.4GHz BLE",
                        encoding = device.category.name,
                        isEncrypted = false,
                        isRollingCode = false,
                        confidence = 0.85f
                    ),
                    vulnerabilities = listOf(
                        VulnItem(
                            "Passive Advertisement Leakage",
                            "BLE advertisements reveal device presence, vendor OUI, and proximity over time.",
                            VulnerabilitySeverity.LOW
                        )
                    ),
                    exploits = listOf(
                        ExploitItem(
                            "BLE Advertisement Flood",
                            "Run Bruce BLE spam sweep to test nearby receiver resilience.",
                            "Easy"
                        )
                    ),
                    threatLevel = if (device.sightingCount >= 3) OracleRiskLevel.ELEVATED else OracleRiskLevel.MODERATE,
                    threatAnalysis = "BLE MAC ${device.identifier} observed ${device.sightingCount} time(s).",
                    recommendations = listOf(
                        "Use BLE Spam Sweep above or inspect GATT services in Device Recon."
                    ),
                    rawResponse = "Offline tracker intelligence ($fallbackReason): BLE $displayName [${device.identifier}]",
                    timestamp = System.currentTimeMillis()
                )
            }
            else -> {
                OracleAnalysisResult(
                    signalName = displayName,
                    frequency = 0L,
                    analysisType = _analysisType.value,
                    summary = "${device.type.name} target \"$displayName\" (${device.identifier}) logged ${device.sightingCount} sighting(s).",
                    protocolInfo = ProtocolInfo(
                        name = device.type.name,
                        family = device.type.name,
                        encoding = device.subType ?: "Unknown",
                        isEncrypted = false,
                        isRollingCode = false,
                        confidence = 0.7f
                    ),
                    vulnerabilities = emptyList(),
                    exploits = emptyList(),
                    threatLevel = OracleRiskLevel.MODERATE,
                    threatAnalysis = "Tracker sighting for ${device.identifier}.",
                    recommendations = listOf(
                        "Capture raw signal in Signal Arsenal for deeper timing/protocol decoding."
                    ),
                    rawResponse = "Offline tracker intelligence ($fallbackReason): ${device.type.name} $displayName [${device.identifier}]",
                    timestamp = System.currentTimeMillis()
                )
            }
        }
    }

    private fun extractMetadataInt(metadata: String?, key: String): Int? {
        if (metadata.isNullOrBlank()) return null
        return runCatching {
            val obj = com.bai.studio.domain.model.BaiJson.default.parseToJsonElement(metadata).jsonObject
            obj[key]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        }.getOrNull()
    }

    private fun extractMetadataString(metadata: String?, key: String): String? {
        if (metadata.isNullOrBlank()) return null
        return runCatching {
            val obj = com.bai.studio.domain.model.BaiJson.default.parseToJsonElement(metadata).jsonObject
            obj[key]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
    }

    private suspend fun performAIAnalysis(
        request: SignalIntelRequest
    ): OracleAnalysisResult = withContext(Dispatchers.IO) {
        val prompt = OraclePrompts.buildAnalysisPrompt(request)
        val systemPrompt = "You are Spectral Oracle, an elite RF signals intelligence AI. " +
            "Provide detailed, technical analysis of captured wireless signals. " +
            "Always structure your response cleanly with sections for: PROTOCOL IDENTIFICATION, " +
            "VULNERABILITIES, EXPLOITS, THREAT ASSESSMENT, and RECOMMENDATIONS."

        val responseText = aiClient.chatSimple(prompt = prompt, systemPrompt = systemPrompt)
            ?: throw Exception("AI endpoint unavailable or returned empty response")

        parseAIResponse(responseText, request)
    }

    private fun extractAiContent(responseBody: String): String {
        return responseBody.trim()
    }

    private fun performOfflineAnalysis(
        signal: SignalCapture,
        fallbackReason: String
    ): OracleAnalysisResult {
        return when (signal) {
            is SignalCapture.SubGhz -> offlineSubGhzAnalysis(signal, fallbackReason)
            is SignalCapture.Infrared -> OracleAnalysisResult(
                signalName = signal.name,
                frequency = 38_000L,
                analysisType = _analysisType.value,
                summary = "[Offline Local Analysis — $fallbackReason] Infrared ${signal.protocol} command (${signal.command}) at address ${signal.address}.",
                protocolInfo = ProtocolInfo(
                    name = signal.protocol,
                    family = "Consumer Infrared (38 kHz ASK)",
                    encoding = "Pulse Distance / Manchester",
                    isEncrypted = false,
                    isRollingCode = false,
                    confidence = 0.92f
                ),
                vulnerabilities = listOf(
                    VulnItem("Unauthenticated Replay", "Consumer IR carries no cryptographic authentication or rolling code.", VulnerabilitySeverity.HIGH)
                ),
                exploits = listOf(
                    ExploitItem("Direct IR Replay", "Replay captured command from T-Embed IR blaster line-of-sight.", "Trivial")
                ),
                threatLevel = OracleRiskLevel.ELEVATED,
                threatAnalysis = "Static IR command ${signal.command} on address ${signal.address} can be trivially replayed or integrated into custom macros.",
                recommendations = listOf(
                    "Restrict physical line-of-sight to critical IR receivers.",
                    "Avoid relying on consumer IR for security-sensitive actuation."
                ),
                rawResponse = "Offline analysis ($fallbackReason): IR ${signal.protocol} Addr=${signal.address} Cmd=${signal.command}",
                timestamp = System.currentTimeMillis()
            )
            is SignalCapture.Nfc -> {
                val isClassic = signal.deviceType.contains("Classic", ignoreCase = true) ||
                    signal.deviceType.contains("Mifare", ignoreCase = true)
                OracleAnalysisResult(
                    signalName = signal.name,
                    frequency = 13_560_000L,
                    analysisType = _analysisType.value,
                    summary = "[Offline Local Analysis — $fallbackReason] NFC ${signal.deviceType} tag (UID ${signal.uid}).",
                    protocolInfo = ProtocolInfo(
                        name = signal.deviceType,
                        family = "ISO/IEC 14443 (13.56 MHz HF)",
                        encoding = "ASK / Miller",
                        isEncrypted = isClassic,
                        isRollingCode = false,
                        confidence = 0.9f
                    ),
                    vulnerabilities = listOf(
                        VulnItem(
                            name = if (isClassic) "Crypto-1 Key Recovery / Static UID" else "Static UID Enumeration",
                            description = if (isClassic) {
                                "MIFARE Classic sectors use broken Crypto-1 stream cipher vulnerable to nested/darkside attacks; UID-only readers accept bare UID clones."
                            } else {
                                "UID and unauthenticated NDEF payload can be cloned when readers do not verify dynamic signatures."
                            },
                            severity = if (isClassic) VulnerabilitySeverity.HIGH else VulnerabilitySeverity.MEDIUM
                        )
                    ),
                    exploits = listOf(
                        ExploitItem("UID / Sector Emulation", "Emulate capture via PN532 / NFC module against reader.", "Easy")
                    ),
                    threatLevel = if (isClassic) OracleRiskLevel.HIGH else OracleRiskLevel.MODERATE,
                    threatAnalysis = "Tag UID ${signal.uid} (ATQA=${signal.atqa ?: "N/A"}, SAK=${signal.sak ?: "N/A"}).",
                    recommendations = listOf(
                        "Migrate access control from UID-only or MIFARE Classic to DESFire EV2/EV3 with AES mutual auth.",
                        "Verify cryptographic challenge-response on backend readers."
                    ),
                    rawResponse = "Offline analysis ($fallbackReason): NFC ${signal.deviceType} UID=${signal.uid}",
                    timestamp = System.currentTimeMillis()
                )
            }
            is SignalCapture.Rfid -> OracleAnalysisResult(
                signalName = signal.name,
                frequency = 125_000L,
                analysisType = _analysisType.value,
                summary = "[Offline Local Analysis — $fallbackReason] LF RFID ${signal.protocol} credential (${signal.keyData}).",
                protocolInfo = ProtocolInfo(
                    name = signal.protocol,
                    family = "125 kHz LF Proximity",
                    encoding = "Manchester / FSK",
                    isEncrypted = false,
                    isRollingCode = false,
                    confidence = 0.95f
                ),
                vulnerabilities = listOf(
                    VulnItem("Cleartext Static ID Broadcast", "125 kHz proximity badges broadcast fixed ID without challenge-response.", VulnerabilitySeverity.CRITICAL)
                ),
                exploits = listOf(
                    ExploitItem("Direct Clone / T5577 Write", "Emulate ID directly or clone onto blank T5577 card.", "Trivial")
                ),
                threatLevel = OracleRiskLevel.CRITICAL,
                threatAnalysis = "${signal.protocol} broadcasts static credential ${signal.keyData} continuously when energized.",
                recommendations = listOf(
                    "Replace 125 kHz EM4100/HID Prox readers with mutual-authenticated 13.56 MHz DESFire credentials."
                ),
                rawResponse = "Offline analysis ($fallbackReason): RFID ${signal.protocol} Key=${signal.keyData}",
                timestamp = System.currentTimeMillis()
            )
            is SignalCapture.IButton -> OracleAnalysisResult(
                signalName = signal.name,
                frequency = 0L,
                analysisType = _analysisType.value,
                summary = "[Offline Local Analysis — $fallbackReason] 1-Wire iButton (${signal.protocol}) ROM ${signal.keyData}.",
                protocolInfo = ProtocolInfo(
                    name = signal.protocol,
                    family = "1-Wire Maxim iButton",
                    encoding = "1-Wire PWM",
                    isEncrypted = false,
                    isRollingCode = false,
                    confidence = 0.95f
                ),
                vulnerabilities = listOf(
                    VulnItem("Static 64-bit ROM Cloneable", "DS1990A-compatible tokens expose read-only 64-bit ROM serial without authentication.", VulnerabilitySeverity.HIGH)
                ),
                exploits = listOf(
                    ExploitItem("RW1990 / Direct Emulation", "Replay static ROM serial directly on 1-Wire contact probe.", "Easy")
                ),
                threatLevel = OracleRiskLevel.HIGH,
                threatAnalysis = "Static 1-Wire key ${signal.keyData} can be emulated or copied onto programmable RW1990 fobs.",
                recommendations = listOf(
                    "Upgrade contact locks to challenge-response SHA/HMAC tokens or authenticated RFID."
                ),
                rawResponse = "Offline analysis ($fallbackReason): iButton ${signal.protocol} Key=${signal.keyData}",
                timestamp = System.currentTimeMillis()
            )
        }
    }

    private fun offlineSubGhzAnalysis(
        signal: SignalCapture.SubGhz,
        fallbackReason: String
    ): OracleAnalysisResult {
        val rawText = rawContentByPath[signal.path] ?: buildString {
            appendLine("Filetype: Flipper SubGhz Key File")
            appendLine("Frequency: ${signal.frequency}")
            appendLine("Preset: ${signal.preset}")
            appendLine("Protocol: ${signal.protocol}")
            signal.keyData?.let { appendLine("Key: $it") }
            signal.bitLength?.let { appendLine("Bit: $it") }
            signal.rawData?.takeIf { it.isNotEmpty() }?.let { raw ->
                appendLine("RAW_Data: ${raw.joinToString(" ")}")
            }
        }

        val parsed = SubGhzParser.parse(rawText)
        val analysis = parsed?.let { SubGhzParser.analyze(it) }
        val fileInfo = SubGhzParser.parseSubFile(rawText)
        val debruijnMatch = SubGhzPayloadGenerator.findProtocol(signal.protocol)

        if (parsed != null && analysis != null) {
            val riskLevel = when (analysis.securityLevel) {
                ProtocolSecurityLevel.NONE -> OracleRiskLevel.CRITICAL
                ProtocolSecurityLevel.LOW -> OracleRiskLevel.HIGH
                ProtocolSecurityLevel.MEDIUM -> OracleRiskLevel.ELEVATED
                ProtocolSecurityLevel.HIGH -> OracleRiskLevel.LOW
                ProtocolSecurityLevel.VERY_HIGH -> OracleRiskLevel.MINIMAL
            }
            val vulnSeverity = when (analysis.securityLevel) {
                ProtocolSecurityLevel.NONE -> VulnerabilitySeverity.CRITICAL
                ProtocolSecurityLevel.LOW -> VulnerabilitySeverity.HIGH
                ProtocolSecurityLevel.MEDIUM -> VulnerabilitySeverity.MEDIUM
                ProtocolSecurityLevel.HIGH -> VulnerabilitySeverity.LOW
                ProtocolSecurityLevel.VERY_HIGH -> VulnerabilitySeverity.INFO
            }
            val exploits = buildList {
                if (analysis.canReplay) {
                    add(ExploitItem("Direct RF Replay", "Fixed or predictable code can be replayed on ${SignalArsenalViewModel.formatFrequency(signal.frequency)}.", "Easy"))
                }
                if (analysis.canBruteforce) {
                    add(
                        ExploitItem(
                            "De Bruijn Keyspace Sweep",
                            "Keyspace sweep feasible (${analysis.estimatedBruteforceTime ?: "fast OOK sweep"}).",
                            "Easy"
                        )
                    )
                }
                if (isEmpty()) {
                    add(ExploitItem("Capture & Timing Inspection", "Inspect hopping counter and manufacturer key derivation.", "Hard"))
                }
            }

            val demodNote = if (parsed.data["source"] == "RAW_DEMOD") {
                " Demodulated from RAW timings (Key=${parsed.data["key"]}, ${parsed.data["bit_length"]}-bit, TE=${parsed.data["te_us"]}us, ${parsed.data["pwm_ratio"]}, ${parsed.data["repeats"]}x consensus)."
            } else {
                ""
            }

            return OracleAnalysisResult(
                signalName = signal.name,
                frequency = signal.frequency,
                analysisType = _analysisType.value,
                summary = "[Offline SubGhzParser — $fallbackReason] ${analysis.protocol}: ${analysis.description}$demodNote",
                protocolInfo = ProtocolInfo(
                    name = analysis.protocol,
                    family = analysis.deviceType,
                    encoding = parsed.modulation,
                    isEncrypted = parsed.isRollingCode,
                    isRollingCode = parsed.isRollingCode,
                    confidence = if (parsed.data["source"] == "RAW_DEMOD") 0.88f else 0.94f
                ),
                vulnerabilities = analysis.vulnerabilities.map {
                    VulnItem(name = analysis.protocol, description = it, severity = vulnSeverity)
                },
                exploits = exploits,
                threatLevel = riskLevel,
                threatAnalysis = buildString {
                    append(analysis.description)
                    analysis.manufacturer?.let { append(" Manufacturer/Ecosystem: $it.") }
                    analysis.estimatedBruteforceTime?.let { append(" Estimated brute-force time: $it.") }
                },
                recommendations = analysis.recommendations,
                rawResponse = rawText,
                timestamp = System.currentTimeMillis()
            )
        }

        val isRaw = signal.protocol.equals("RAW", ignoreCase = true)
        val timingCount = signal.rawData?.size
            ?: fileInfo.rawData?.trim()?.split(Regex("\\s+"))?.count { it.isNotEmpty() }
            ?: 0
        val effectivePreset = fileInfo.preset ?: signal.preset
        val modLabel = when {
            effectivePreset.contains("GFSK", ignoreCase = true) -> "GFSK"
            effectivePreset.contains("FSK", ignoreCase = true) -> "2-FSK"
            else -> "ASK / OOK"
        }
        return OracleAnalysisResult(
            signalName = signal.name,
            frequency = signal.frequency,
            analysisType = _analysisType.value,
            summary = "[Offline SubGhzParser — $fallbackReason] ${signal.protocol} @ ${SignalArsenalViewModel.formatFrequency(signal.frequency)} ($modLabel, $timingCount RAW samples).",
            protocolInfo = ProtocolInfo(
                name = debruijnMatch?.displayName ?: signal.protocol,
                family = if (isRaw) "RAW Sub-GHz Capture" else "Sub-GHz Keyed Frame",
                encoding = modLabel,
                isEncrypted = signal.protocol.contains("KeeLoq", ignoreCase = true),
                isRollingCode = signal.protocol.contains("KeeLoq", ignoreCase = true),
                confidence = if (debruijnMatch != null) 0.85f else 0.72f
            ),
            vulnerabilities = buildList {
                if (isRaw) {
                    add(VulnItem("Replayable RAW Recording", "Unencrypted static transmitters captured as RAW timings can be directly replayed via CC1101.", VulnerabilitySeverity.HIGH))
                }
                if (debruijnMatch != null) {
                    add(VulnItem("Short Fixed-Code Keyspace", "${debruijnMatch.displayName} uses ${debruijnMatch.bitWidth}-bit (${debruijnMatch.totalCombinations} combinations), sweepable with FKM De Bruijn.", VulnerabilitySeverity.CRITICAL))
                }
            },
            exploits = buildList {
                add(ExploitItem("CC1101 Transmit / Replay", "Transmit capture file directly over ${SignalArsenalViewModel.formatFrequency(signal.frequency)}.", "Easy"))
                debruijnMatch?.let {
                    add(ExploitItem("De Bruijn Brute Sweep", "Synthesize ${it.totalCombinations}-code sweep in Signal Arsenal or Wireless Ops.", "Easy"))
                }
            },
            threatLevel = if (debruijnMatch != null) OracleRiskLevel.HIGH else OracleRiskLevel.MODERATE,
            threatAnalysis = "Offline heuristic inspection of ${signal.protocol} ($effectivePreset, $timingCount raw pulse timings, ${signal.bitLength ?: 0} bits).",
            recommendations = listOf(
                "Verify whether the target receiver accepts repeated fixed frames.",
                "Upgrade static OOK receivers to authenticated hopping-code or AES receivers."
            ),
            rawResponse = rawText,
            timestamp = System.currentTimeMillis()
        )
    }

    private fun parseAIResponse(responseBody: String, request: SignalIntelRequest): OracleAnalysisResult {
        val aiResponse = extractAiContent(responseBody)

        // Parse structured sections from AI response
        val sections = parseResponseSections(aiResponse)

        return OracleAnalysisResult(
            signalName = request.signalData.metadata["protocol"] ?: "Unknown Signal",
            frequency = request.signalData.frequency,
            analysisType = request.analysisType,
            summary = extractSummary(aiResponse),

            protocolInfo = ProtocolInfo(
                name = extractProtocolName(sections["PROTOCOL IDENTIFICATION"] ?: aiResponse),
                family = extractValue(aiResponse, "family", "protocol family"),
                encoding = extractValue(aiResponse, "encoding", "modulation"),
                isEncrypted = aiResponse.lowercase().contains("encrypt") &&
                              !aiResponse.lowercase().contains("no encrypt") &&
                              !aiResponse.lowercase().contains("not encrypt"),
                isRollingCode = aiResponse.lowercase().contains("rolling code") &&
                                !aiResponse.lowercase().contains("no rolling") &&
                                !aiResponse.lowercase().contains("not rolling"),
                confidence = extractConfidence(aiResponse)
            ),

            vulnerabilities = parseVulnerabilities(sections["VULNERABILITIES"] ?: aiResponse),
            exploits = parseExploits(sections["EXPLOITS"] ?: sections["EXPLOIT"] ?: aiResponse),

            threatLevel = determineThreatLevel(aiResponse),
            threatAnalysis = sections["THREAT ASSESSMENT"] ?: extractSection(aiResponse, "threat", "risk"),

            recommendations = parseRecommendations(sections["RECOMMENDATIONS"] ?: aiResponse),

            rawResponse = aiResponse,
            timestamp = System.currentTimeMillis()
        )
    }

    private fun parseResponseSections(response: String): Map<String, String> {
        val sections = mutableMapOf<String, String>()
        val sectionHeaders = listOf(
            "PROTOCOL IDENTIFICATION", "PROTOCOL ID", "PROTOCOL ANALYSIS",
            "VULNERABILITIES", "VULNERABILITY", "SECURITY ISSUES",
            "EXPLOITS", "EXPLOIT", "ATTACK VECTORS",
            "THREAT ASSESSMENT", "THREAT ANALYSIS", "RISK ASSESSMENT",
            "RECOMMENDATIONS", "MITIGATIONS", "COUNTERMEASURES"
        )

        var currentSection = ""
        var currentContent = StringBuilder()

        response.lines().forEach { line ->
            val headerMatch = sectionHeaders.find {
                line.uppercase().contains(it) && (line.startsWith("#") || line.startsWith("*"))
            }

            if (headerMatch != null) {
                if (currentSection.isNotEmpty()) {
                    sections[currentSection] = currentContent.toString().trim()
                }
                currentSection = headerMatch
                currentContent = StringBuilder()
            } else if (currentSection.isNotEmpty()) {
                currentContent.appendLine(line)
            }
        }

        if (currentSection.isNotEmpty()) {
            sections[currentSection] = currentContent.toString().trim()
        }

        return sections
    }

    private fun extractSummary(response: String): String {
        // Get first paragraph or first 200 chars
        val firstPara = response.split("\n\n").firstOrNull()?.take(300) ?: response.take(300)
        return if (firstPara.length >= 300) "$firstPara..." else firstPara
    }

    private fun extractProtocolName(section: String): String {
        val patterns = listOf(
            """protocol[:\s]+(\w+)""".toRegex(RegexOption.IGNORE_CASE),
            """identified as[:\s]+(\w+)""".toRegex(RegexOption.IGNORE_CASE),
            """appears to be[:\s]+(\w+)""".toRegex(RegexOption.IGNORE_CASE),
            """(Princeton|KeeLoq|CAME|Nice|Chamberlain|Linear|GE|Somfy|Faac)""".toRegex(RegexOption.IGNORE_CASE)
        )

        patterns.forEach { pattern ->
            pattern.find(section)?.groupValues?.get(1)?.let { return it }
        }
        return "Unknown"
    }

    private fun extractValue(text: String, vararg keywords: String): String {
        keywords.forEach { keyword ->
            val pattern = """$keyword[:\s]+([^\n,]+)""".toRegex(RegexOption.IGNORE_CASE)
            pattern.find(text)?.groupValues?.get(1)?.trim()?.let { return it }
        }
        return "Unknown"
    }

    private fun extractConfidence(response: String): Float {
        val pattern = """(\d+)%?\s*confidence""".toRegex(RegexOption.IGNORE_CASE)
        pattern.find(response)?.groupValues?.get(1)?.toFloatOrNull()?.let {
            return (it / 100f).coerceIn(0f, 1f)
        }

        return when {
            response.lowercase().contains("high confidence") -> 0.85f
            response.lowercase().contains("moderate confidence") -> 0.65f
            response.lowercase().contains("low confidence") -> 0.35f
            else -> 0.5f
        }
    }

    private fun parseVulnerabilities(section: String): List<VulnItem> {
        val vulns = mutableListOf<VulnItem>()

        // Look for severity indicators
        val severityPatterns = mapOf(
            VulnerabilitySeverity.CRITICAL to listOf("critical", "severe", "dangerous"),
            VulnerabilitySeverity.HIGH to listOf("high", "significant", "major"),
            VulnerabilitySeverity.MEDIUM to listOf("medium", "moderate", "notable"),
            VulnerabilitySeverity.LOW to listOf("low", "minor", "minimal"),
            VulnerabilitySeverity.INFO to listOf("info", "informational", "note")
        )

        // Parse bullet points or numbered items
        val itemPattern = """[-*•]\s*(.+?)(?=\n[-*•]|\n\n|$)""".toRegex(RegexOption.DOT_MATCHES_ALL)

        itemPattern.findAll(section).forEach { match ->
            val item = match.groupValues[1].trim()
            if (item.length > 10) {
                var severity = VulnerabilitySeverity.MEDIUM
                val lowerItem = item.lowercase()

                for ((sev, keywords) in severityPatterns) {
                    if (keywords.any { lowerItem.contains(it) }) {
                        severity = sev
                        break
                    }
                }

                vulns.add(VulnItem(
                    name = item.take(60).let { if (it.length >= 60) "$it..." else it },
                    description = item,
                    severity = severity
                ))
            }
        }

        // If no bullet points found, look for severity labels in text
        if (vulns.isEmpty()) {
            severityPatterns.forEach { (severity, keywords) ->
                keywords.forEach { keyword ->
                    val pattern = """$keyword[:\s]+([^.\n]+)""".toRegex(RegexOption.IGNORE_CASE)
                    pattern.findAll(section).forEach { match ->
                        val desc = match.groupValues[1].trim()
                        if (desc.length > 5) {
                            vulns.add(VulnItem(
                                name = desc.take(50),
                                description = desc,
                                severity = severity
                            ))
                        }
                    }
                }
            }
        }

        return vulns.distinctBy { it.name }.take(10)
    }

    private fun parseExploits(section: String): List<ExploitItem> {
        val exploits = mutableListOf<ExploitItem>()

        // Look for exploit descriptions
        val exploitPatterns = listOf(
            """replay attack""".toRegex(RegexOption.IGNORE_CASE),
            """brute force""".toRegex(RegexOption.IGNORE_CASE),
            """jamming""".toRegex(RegexOption.IGNORE_CASE),
            """code grab""".toRegex(RegexOption.IGNORE_CASE),
            """timing attack""".toRegex(RegexOption.IGNORE_CASE),
            """rolljam""".toRegex(RegexOption.IGNORE_CASE)
        )

        exploitPatterns.forEach { pattern ->
            if (pattern.containsMatchIn(section)) {
                val name = pattern.pattern.replace("""\\""", "").replace("(?i)", "")
                    .split(" ").joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

                // Extract surrounding context
                val contextPattern = """.{0,100}${pattern.pattern}.{0,200}""".toRegex(RegexOption.IGNORE_CASE)
                val context = contextPattern.find(section)?.value ?: ""

                exploits.add(ExploitItem(
                    name = name,
                    description = context.trim(),
                    difficulty = if (context.lowercase().contains("trivial") || context.lowercase().contains("easy"))
                        "Easy" else if (context.lowercase().contains("complex") || context.lowercase().contains("difficult"))
                        "Hard" else "Moderate"
                ))
            }
        }

        return exploits.distinctBy { it.name }.take(5)
    }

    private fun determineThreatLevel(response: String): OracleRiskLevel {
        val lower = response.lowercase()
        return when {
            lower.contains("critical") && (lower.contains("vuln") || lower.contains("risk")) -> OracleRiskLevel.CRITICAL
            lower.contains("high risk") || lower.contains("highly vulnerable") -> OracleRiskLevel.HIGH
            lower.contains("elevated") || lower.contains("significant risk") -> OracleRiskLevel.ELEVATED
            lower.contains("moderate") && lower.contains("risk") -> OracleRiskLevel.MODERATE
            lower.contains("low risk") || lower.contains("minimal") -> OracleRiskLevel.LOW
            lower.contains("secure") || lower.contains("protected") -> OracleRiskLevel.MINIMAL
            else -> OracleRiskLevel.MODERATE
        }
    }

    private fun extractSection(text: String, vararg keywords: String): String {
        keywords.forEach { keyword ->
            val pattern = """$keyword[:\s]*([^#*]+?)(?=\n#|\n\*\*|$)""".toRegex(RegexOption.IGNORE_CASE)
            pattern.find(text)?.groupValues?.get(1)?.trim()?.let {
                if (it.length > 20) return it
            }
        }
        return "Analysis not available"
    }

    private fun parseRecommendations(section: String): List<String> {
        val recs = mutableListOf<String>()

        // Parse bullet points
        val itemPattern = """[-*•\d.]\s*(.+)""".toRegex()
        section.lines().forEach { line ->
            itemPattern.find(line)?.groupValues?.get(1)?.trim()?.let {
                if (it.length > 10 && !it.startsWith("#")) {
                    recs.add(it)
                }
            }
        }

        return recs.take(8)
    }

    fun clearError() {
        _error.value = null
    }

    fun clearResult() {
        _analysisResult.value = null
    }
}

// Result data classes
data class OracleAnalysisResult(
    val signalName: String,
    val frequency: Long,
    val analysisType: AnalysisType,
    val summary: String,
    val protocolInfo: ProtocolInfo,
    val vulnerabilities: List<VulnItem>,
    val exploits: List<ExploitItem>,
    val threatLevel: OracleRiskLevel,
    val threatAnalysis: String,
    val recommendations: List<String>,
    val rawResponse: String,
    val timestamp: Long
)

data class ProtocolInfo(
    val name: String,
    val family: String,
    val encoding: String,
    val isEncrypted: Boolean,
    val isRollingCode: Boolean,
    val confidence: Float
)

data class VulnItem(
    val name: String,
    val description: String,
    val severity: VulnerabilitySeverity
)

data class ExploitItem(
    val name: String,
    val description: String,
    val difficulty: String
)

data class AnalysisHistoryItem(
    val signalName: String,
    val analysisType: AnalysisType,
    val timestamp: Long,
    val riskLevel: OracleRiskLevel,
    val summary: String
)
