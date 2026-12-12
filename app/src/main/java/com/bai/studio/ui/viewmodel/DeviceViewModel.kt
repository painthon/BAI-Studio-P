package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ble.ActiveTransport
import com.bai.studio.ble.BleServiceManager
import com.bai.studio.ble.BruceTransportMultiplexer
import com.bai.studio.ble.CliCapabilityStatus
import com.bai.studio.ble.CommandPipelineAutotuneStatus
import com.bai.studio.ble.ConnectionCheckLevel
import com.bai.studio.ble.ConnectionCheckResult
import com.bai.studio.ble.ConnectionDiagnosticsReport
import com.bai.studio.ble.ConnectionState
import com.bai.studio.ble.DeviceFileSystem
import com.bai.studio.ble.FirmwareCompatibilityProfile
import com.bai.studio.ble.BaiDevice
import com.bai.studio.ble.WifiConnectionState
import com.bai.studio.data.SettingsStore
import com.bai.studio.domain.model.DeviceInfo
import com.bai.studio.domain.model.DeviceRemoteButton
import com.bai.studio.domain.model.StorageInfo
import com.bai.studio.firmware.BruceBoardVariant
import com.bai.studio.firmware.BruceReleaseInfo
import com.bai.studio.firmware.BruceReleaseService
import com.bai.studio.firmware.Esp32UsbCandidate
import com.bai.studio.firmware.Esp32UsbFlasher
import com.bai.studio.firmware.FlashProgress
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

@HiltViewModel
class DeviceViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val fileSystem: DeviceFileSystem,
    private val bleServiceManager: BleServiceManager,
    private val transportMultiplexer: BruceTransportMultiplexer,
    private val bruceReleaseService: BruceReleaseService,
    private val esp32UsbFlasher: Esp32UsbFlasher
) : ViewModel() {

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    val activeTransport: StateFlow<ActiveTransport> = transportMultiplexer.activeTransport
    val wifiConnectionState: StateFlow<WifiConnectionState> = transportMultiplexer.wifiConnectionState
    val savedWifiHost: StateFlow<String> = settingsStore.bruceWifiHost.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        SettingsStore.DEFAULT_BRUCE_WIFI_HOST
    )
    val savedWifiPort: StateFlow<Int> = settingsStore.bruceWifiPort.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        SettingsStore.DEFAULT_BRUCE_WIFI_PORT
    )

    private val _discoveredDevices = MutableStateFlow<List<BaiDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<BaiDevice>> = _discoveredDevices.asStateFlow()

    private val _connectedDevice = MutableStateFlow<BaiDevice?>(null)
    val connectedDevice: StateFlow<BaiDevice?> = _connectedDevice.asStateFlow()

    private val _deviceInfo = MutableStateFlow<DeviceInfo?>(null)
    val deviceInfo: StateFlow<DeviceInfo?> = _deviceInfo.asStateFlow()

    private val _storageInfo = MutableStateFlow<StorageInfo?>(null)
    val storageInfo: StateFlow<StorageInfo?> = _storageInfo.asStateFlow()
    private val _cliCapabilityStatus = MutableStateFlow(CliCapabilityStatus())
    val cliCapabilityStatus: StateFlow<CliCapabilityStatus> = _cliCapabilityStatus.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()
    private val _connectionDiagnostics = MutableStateFlow(ConnectionDiagnosticsReport.idle())
    val connectionDiagnostics: StateFlow<ConnectionDiagnosticsReport> = _connectionDiagnostics.asStateFlow()
    private val _isRunningDiagnostics = MutableStateFlow(false)
    val isRunningDiagnostics: StateFlow<Boolean> = _isRunningDiagnostics.asStateFlow()
    private val _autotuneStatus = MutableStateFlow(CommandPipelineAutotuneStatus())
    val autotuneStatus: StateFlow<CommandPipelineAutotuneStatus> = _autotuneStatus.asStateFlow()
    val firmwareCompatibility: StateFlow<FirmwareCompatibilityProfile> = fileSystem.firmwareCompatibility
    private val _isSendingRemoteInput = MutableStateFlow(false)
    val isSendingRemoteInput: StateFlow<Boolean> = _isSendingRemoteInput.asStateFlow()
    private val _remoteInputStatus = MutableStateFlow<String?>(null)
    val remoteInputStatus: StateFlow<String?> = _remoteInputStatus.asStateFlow()

    private val _selectedBruceBoard = MutableStateFlow(BruceBoardVariant.T_EMBED_CC1101)
    val selectedBruceBoard: StateFlow<BruceBoardVariant> = _selectedBruceBoard.asStateFlow()
    private val _latestBruceRelease = MutableStateFlow<BruceReleaseInfo?>(null)
    val latestBruceRelease: StateFlow<BruceReleaseInfo?> = _latestBruceRelease.asStateFlow()
    private val _usbFlashCandidates = MutableStateFlow<List<Esp32UsbCandidate>>(emptyList())
    val usbFlashCandidates: StateFlow<List<Esp32UsbCandidate>> = _usbFlashCandidates.asStateFlow()
    private val _bruceFlashState = MutableStateFlow<BruceFlashState>(BruceFlashState.Idle)
    val bruceFlashState: StateFlow<BruceFlashState> = _bruceFlashState.asStateFlow()

    private val refreshMutex = Mutex()
    private val remoteInputMutex = Mutex()
    private val flashMutex = Mutex()

    init {
        bleServiceManager.ensureServiceStarted()
        observeServiceState()
        refreshUsbFlashDevices()
        viewModelScope.launch {
            fileSystem.autotuneStatus.collect { status ->
                _autotuneStatus.value = status
            }
        }
        viewModelScope.launch {
            transportMultiplexer.wifiConnectionState.collect { wifiState ->
                if (wifiState is WifiConnectionState.Connected) {
                    refreshDeviceInfo()
                }
            }
        }
    }

    private fun hasActiveTransport(): Boolean {
        return _connectionState.value is ConnectionState.Connected ||
            wifiConnectionState.value is WifiConnectionState.Connected
    }

    fun connectWifi(host: String, port: Int = SettingsStore.DEFAULT_BRUCE_WIFI_PORT) {
        val cleanHost = host.trim().ifEmpty { SettingsStore.DEFAULT_BRUCE_WIFI_HOST }
        val cleanPort = port.coerceIn(1, 65535)
        viewModelScope.launch {
            settingsStore.setBruceWifiHost(cleanHost)
            settingsStore.setBruceWifiPort(cleanPort)
        }
        transportMultiplexer.connectWifi(cleanHost, cleanPort)
    }

    fun disconnectWifi() {
        transportMultiplexer.disconnectWifi()
        if (_connectionState.value !is ConnectionState.Connected) {
            _deviceInfo.value = null
            _storageInfo.value = null
        }
    }

    private fun observeServiceState() {
        viewModelScope.launch {
            bleServiceManager.connectionState.collect { state ->
                _connectionState.value = state
                if (state is ConnectionState.Connected) {
                    refreshDeviceInfo()
                } else {
                    clearConnectionTransientState()
                }
            }
        }

        viewModelScope.launch {
            bleServiceManager.discoveredDevices.collect { devices ->
                _discoveredDevices.value = devices
            }
        }

        viewModelScope.launch {
            bleServiceManager.connectedDevice.collect { device ->
                _connectedDevice.value = device
                device?.let {
                    viewModelScope.launch {
                        settingsStore.setLastDevice(it.address, it.name)
                    }
                }
            }
        }

        viewModelScope.launch {
            bleServiceManager.cliCapabilityStatus.collect { status ->
                _cliCapabilityStatus.value = status
            }
        }
    }

    private fun clearConnectionTransientState() {
        _isRunningDiagnostics.value = false
        _isSendingRemoteInput.value = false
        _remoteInputStatus.value = null
        _connectionDiagnostics.value = ConnectionDiagnosticsReport.idle()
    }

    fun startScan() {
        bleServiceManager.startScanning()
    }

    fun stopScan() {
        bleServiceManager.stopScanning()
    }

    fun connectToDevice(device: BaiDevice) {
        bleServiceManager.connect(device)
    }

    fun connectUsb() {
        bleServiceManager.connectUsb()
    }

    fun disconnect() {
        bleServiceManager.disconnect()
        _deviceInfo.value = null
        _storageInfo.value = null
        _cliCapabilityStatus.value = CliCapabilityStatus()
        _connectionDiagnostics.value = ConnectionDiagnosticsReport.idle()
        _isRunningDiagnostics.value = false
        _isSendingRemoteInput.value = false
        _remoteInputStatus.value = null
    }

    fun refreshDeviceInfo() {
        if (!hasActiveTransport()) return
        if (_isRefreshing.value) return

        viewModelScope.launch {
            refreshMutex.withLock {
                _isRefreshing.value = true
                try {
                    // Cap the total time spent refreshing so a non-responsive Flipper
                    // does not monopolise the command pipeline for 30+ seconds
                    // (each RPC timeout + CLI fallback chain adds up).
                    withTimeoutOrNull(REFRESH_DEVICE_INFO_TIMEOUT_MS) {
                        fileSystem.getDeviceInfo().onSuccess { info ->
                            _deviceInfo.value = info
                        }
                        fileSystem.getStorageInfo().onSuccess { info ->
                            _storageInfo.value = info
                        }
                    }
                } finally {
                    _isRefreshing.value = false
                }
            }
        }
    }

    companion object {
        /** Total wall-clock budget for the on-connect device info refresh. */
        private const val REFRESH_DEVICE_INFO_TIMEOUT_MS = 6_000L
    }

    fun runConnectionDiagnostics() {
        if (_isRunningDiagnostics.value) return

        viewModelScope.launch {
            _isRunningDiagnostics.value = true
            try {
                val wifiState = wifiConnectionState.value
                val report = if (wifiState is WifiConnectionState.Connected &&
                    _connectionState.value !is ConnectionState.Connected
                ) {
                    val now = System.currentTimeMillis()
                    val probeResult = fileSystem.executeCli("info")
                    val completed = System.currentTimeMillis()
                    ConnectionDiagnosticsReport(
                        startedAtMs = now,
                        completedAtMs = completed,
                        checks = listOf(
                            ConnectionCheckResult(
                                name = "Bruce Wi-Fi WebSocket / REST",
                                level = if (probeResult.isSuccess) ConnectionCheckLevel.PASS else ConnectionCheckLevel.WARN,
                                detail = if (probeResult.isSuccess) {
                                    "Connected to ${wifiState.ip}; CLI responded in ${completed - now}ms."
                                } else {
                                    "Wi-Fi connected (${wifiState.ip}) but probe failed: ${probeResult.exceptionOrNull()?.message}"
                                }
                            )
                        )
                    )
                } else {
                    bleServiceManager.awaitService()?.runConnectionDiagnostics() ?: run {
                        val now = System.currentTimeMillis()
                        ConnectionDiagnosticsReport(
                            startedAtMs = now,
                            completedAtMs = now,
                            checks = listOf(
                                ConnectionCheckResult(
                                    name = "Device Service",
                                    level = ConnectionCheckLevel.FAIL,
                                    detail = "BLE service is unavailable."
                                )
                            )
                        )
                    }
                }
                _connectionDiagnostics.value = report
                _cliCapabilityStatus.value = bleServiceManager.cliCapabilityStatus.value
            } finally {
                _isRunningDiagnostics.value = false
            }
        }
    }

    fun sendRemoteButton(button: DeviceRemoteButton, longPress: Boolean = false) {
        if (!hasActiveTransport()) {
            _remoteInputStatus.value = "Connect a CC1101 Plus first."
            return
        }

        viewModelScope.launch {
            if (!remoteInputMutex.tryLock()) {
                _remoteInputStatus.value = "Previous button input is still in flight..."
                return@launch
            }
            try {
                sendRemoteButtonLocked(button, longPress)
            } finally {
                remoteInputMutex.unlock()
            }
        }
    }

    suspend fun sendRemoteButtonAwait(button: DeviceRemoteButton, longPress: Boolean = false): Result<String> {
        if (!hasActiveTransport()) {
            val error = IllegalStateException("Connect a CC1101 Plus first.")
            _remoteInputStatus.value = error.message
            return Result.failure(error)
        }

        return remoteInputMutex.withLock {
            sendRemoteButtonLocked(button, longPress)
        }
    }

    private suspend fun sendRemoteButtonLocked(
        button: DeviceRemoteButton,
        longPress: Boolean
    ): Result<String> {
        _isSendingRemoteInput.value = true
        val pressLabel = if (longPress) "hold ${button.label}" else button.label
        _remoteInputStatus.value = "Sending $pressLabel..."
        return try {
            fileSystem.sendRemoteButton(button, longPress).also { result ->
                _remoteInputStatus.value = result.fold(
                    onSuccess = { details ->
                        details.ifBlank { "Sent ${button.label}." }
                    },
                    onFailure = {
                        "Remote input failed: ${it.message ?: "Unknown error"}"
                    }
                )
            }
        } finally {
            _isSendingRemoteInput.value = false
        }
    }

    fun selectBruceBoard(board: BruceBoardVariant) {
        if (_selectedBruceBoard.value == board) return
        _selectedBruceBoard.value = board
        _latestBruceRelease.value = null
        refreshLatestBruceRelease()
    }

    fun refreshUsbFlashDevices() {
        _usbFlashCandidates.value = esp32UsbFlasher.listCandidateDevices()
    }

    fun refreshLatestBruceRelease() {
        viewModelScope.launch {
            if (!flashMutex.tryLock()) return@launch
            try {
                _bruceFlashState.value = BruceFlashState.CheckingRelease
                val board = _selectedBruceBoard.value
                val result = bruceReleaseService.fetchLatestBetaRelease(board)
                result.fold(
                    onSuccess = { release ->
                        _latestBruceRelease.value = release
                        _bruceFlashState.value = BruceFlashState.Idle
                    },
                    onFailure = { err ->
                        _bruceFlashState.value = BruceFlashState.Error(
                            err.message ?: "Failed to check latest Bruce beta release."
                        )
                    }
                )
            } finally {
                flashMutex.unlock()
            }
        }
    }

    fun flashLatestBruceOverUsb(preferredDeviceId: Int? = null) {
        viewModelScope.launch {
            if (!flashMutex.tryLock()) return@launch
            try {
                val release = resolveOrFetchReleaseLocked() ?: return@launch
                _bruceFlashState.value = BruceFlashState.Downloading(0L, release.sizeBytes)
                val binFile = bruceReleaseService.downloadFirmware(release) { downloaded, total ->
                    _bruceFlashState.value = BruceFlashState.Downloading(downloaded, total)
                }.getOrElse { err ->
                    _bruceFlashState.value = BruceFlashState.Error(
                        err.message ?: "Firmware download failed."
                    )
                    return@launch
                }

                val firmwareBytes = binFile.readBytes()
                val flashResult = esp32UsbFlasher.flashFirmware(
                    firmwareBytes = firmwareBytes,
                    preferredDeviceId = preferredDeviceId
                ) { progress ->
                    _bruceFlashState.value = BruceFlashState.Flashing(progress)
                }

                flashResult.fold(
                    onSuccess = {
                        refreshUsbFlashDevices()
                        _bruceFlashState.value = BruceFlashState.Success(
                            "Flashed Bruce ${release.tagName} (${release.assetName}) over USB-C!"
                        )
                    },
                    onFailure = { err ->
                        refreshUsbFlashDevices()
                        _bruceFlashState.value = BruceFlashState.Error(
                            err.message ?: "USB flashing failed."
                        )
                    }
                )
            } finally {
                flashMutex.unlock()
            }
        }
    }

    fun stageLatestBruceToSdCard() {
        if (!hasActiveTransport()) {
            _bruceFlashState.value = BruceFlashState.Error(
                "Connect to Bruce over Wi-Fi or BLE first to stage firmware onto /sdcard/update/."
            )
            return
        }
        viewModelScope.launch {
            if (!flashMutex.tryLock()) return@launch
            try {
                val release = resolveOrFetchReleaseLocked() ?: return@launch
                _bruceFlashState.value = BruceFlashState.Downloading(0L, release.sizeBytes)
                val binFile = bruceReleaseService.downloadFirmware(release) { downloaded, total ->
                    _bruceFlashState.value = BruceFlashState.Downloading(downloaded, total)
                }.getOrElse { err ->
                    _bruceFlashState.value = BruceFlashState.Error(
                        err.message ?: "Firmware download failed."
                    )
                    return@launch
                }

                _bruceFlashState.value = BruceFlashState.StagingToSd(
                    "Uploading ${release.assetName} to /sdcard/update/..."
                )
                runCatching { fileSystem.createDirectory("/sdcard/update") }
                val remotePath = "/sdcard/update/${release.assetName}"
                val writeResult = fileSystem.writeFileBytes(remotePath, binFile.readBytes())
                writeResult.fold(
                    onSuccess = {
                        _bruceFlashState.value = BruceFlashState.Success(
                            "Staged Bruce ${release.tagName} to $remotePath (ready for Launcher/SD flash)."
                        )
                    },
                    onFailure = { err ->
                        _bruceFlashState.value = BruceFlashState.Error(
                            err.message ?: "Failed to upload firmware to SD card."
                        )
                    }
                )
            } finally {
                flashMutex.unlock()
            }
        }
    }

    fun clearBruceFlashStatus() {
        if (_bruceFlashState.value is BruceFlashState.Success ||
            _bruceFlashState.value is BruceFlashState.Error
        ) {
            _bruceFlashState.value = BruceFlashState.Idle
        }
    }

    private suspend fun resolveOrFetchReleaseLocked(): BruceReleaseInfo? {
        val current = _latestBruceRelease.value
        val board = _selectedBruceBoard.value
        if (current != null && current.assetName.equals(board.assetName, ignoreCase = true)) {
            return current
        }
        _bruceFlashState.value = BruceFlashState.CheckingRelease
        return bruceReleaseService.fetchLatestBetaRelease(board).getOrElse { err ->
            _bruceFlashState.value = BruceFlashState.Error(
                err.message ?: "Failed to fetch latest beta Bruce release."
            )
            null
        }.also {
            _latestBruceRelease.value = it
        }
    }
}

sealed class BruceFlashState {
    object Idle : BruceFlashState()
    object CheckingRelease : BruceFlashState()
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : BruceFlashState()
    data class Flashing(val progress: FlashProgress) : BruceFlashState()
    data class StagingToSd(val message: String) : BruceFlashState()
    data class Success(val message: String) : BruceFlashState()
    data class Error(val message: String) : BruceFlashState()
}
