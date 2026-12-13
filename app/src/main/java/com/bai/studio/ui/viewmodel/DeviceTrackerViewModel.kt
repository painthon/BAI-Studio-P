package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ble.AndroidWifiScanner
import com.bai.studio.ble.BleServiceManager
import com.bai.studio.ble.BruceProtocol
import com.bai.studio.data.SettingsStore
import com.bai.studio.data.db.*
import com.bai.studio.data.repository.DeviceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DeviceTrackerViewModel @Inject constructor(
    private val repository: DeviceRepository,
    private val bruceProtocol: BruceProtocol,
    private val bleServiceManager: BleServiceManager,
    private val androidWifiScanner: AndroidWifiScanner,
    settingsStore: SettingsStore
) : ViewModel() {

    val externalNrf24Enabled: StateFlow<Boolean> = settingsStore.externalNrf24Enabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // Filter state
    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedType = MutableStateFlow<DeviceType?>(null)
    val selectedType: StateFlow<DeviceType?> = _selectedType.asStateFlow()

    private val _selectedCategory = MutableStateFlow<DeviceCategory?>(null)
    val selectedCategory: StateFlow<DeviceCategory?> = _selectedCategory.asStateFlow()

    private val _showHidden = MutableStateFlow(false)
    val showHidden: StateFlow<Boolean> = _showHidden.asStateFlow()

    private val _sortBy = MutableStateFlow(DeviceSortOption.LAST_SEEN)
    val sortBy: StateFlow<DeviceSortOption> = _sortBy.asStateFlow()

    // Live scan state
    private val _isScanningWifi = MutableStateFlow(false)
    val isScanningWifi: StateFlow<Boolean> = _isScanningWifi.asStateFlow()

    private val _isScanningBle = MutableStateFlow(false)
    val isScanningBle: StateFlow<Boolean> = _isScanningBle.asStateFlow()

    private val _activeRadioScan = MutableStateFlow<String?>(null)
    val activeRadioScan: StateFlow<String?> = _activeRadioScan.asStateFlow()

    private val _scanStatusMessage = MutableStateFlow<String?>(null)
    val scanStatusMessage: StateFlow<String?> = _scanStatusMessage.asStateFlow()

    private var wifiScanJob: Job? = null
    private var bleScanJob: Job? = null
    private var radioScanJob: Job? = null

    // Device detail state
    private val _selectedDevice = MutableStateFlow<TrackedDevice?>(null)
    val selectedDevice: StateFlow<TrackedDevice?> = _selectedDevice.asStateFlow()

    private val _selectedDeviceIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedDeviceIds: StateFlow<Set<String>> = _selectedDeviceIds.asStateFlow()

    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode: StateFlow<Boolean> = _isSelectionMode.asStateFlow()

    // Statistics
    val deviceCount: StateFlow<Int> = repository.getDeviceCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val recentCount: StateFlow<Int> = flow {
        while (true) {
            emit(System.currentTimeMillis() - (24L * 60L * 60L * 1000L))
            delay(60_000L)
        }
    }.flatMapLatest { cutoff ->
        repository.getRecentDeviceCount(cutoff)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val baseDevices: Flow<List<TrackedDevice>> = combine(
        _searchQuery,
        _showHidden
    ) { query, showHidden ->
        query to showHidden
    }.flatMapLatest { (query, showHidden) ->
        if (query.isNotEmpty()) {
            repository.searchDevices(query)
        } else if (showHidden) {
            repository.getAllDevices()
        } else {
            repository.getVisibleDevices()
        }
    }

    // Filtered devices list
    val devices: StateFlow<List<TrackedDevice>> = combine(
        _selectedType,
        _selectedCategory,
        _sortBy,
        baseDevices
    ) { type, category, sort, devices ->
        var filtered = devices

        // Filter by type
        if (type != null) {
            filtered = filtered.filter { it.type == type }
        }

        // Filter by category
        if (category != null) {
            filtered = filtered.filter { it.category == category }
        }

        // Sort
        when (sort) {
            DeviceSortOption.LAST_SEEN -> filtered.sortedByDescending { it.lastSeen }
            DeviceSortOption.FIRST_SEEN -> filtered.sortedByDescending { it.firstSeen }
            DeviceSortOption.NAME -> filtered.sortedBy { it.alias ?: it.name ?: it.identifier }
            DeviceSortOption.SIGHTING_COUNT -> filtered.sortedByDescending { it.sightingCount }
            DeviceSortOption.THREAT_LEVEL -> filtered.sortedByDescending { it.threat.ordinal }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Type counts for filter
    val typeCounts: StateFlow<Map<DeviceType, Int>> = repository.getAllDevices()
        .map { devices ->
            DeviceType.entries.associateWith { type ->
                devices.count { it.type == type }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // Sightings for selected device
    val selectedDeviceSightings: StateFlow<List<DeviceSighting>> =
        _selectedDevice.flatMapLatest { device ->
            if (device != null) {
                repository.getRecentSightings(device.id, 100)
            } else {
                flowOf(emptyList())
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Notes for selected device
    val selectedDeviceNotes: StateFlow<List<DeviceNote>> =
        _selectedDevice.flatMapLatest { device ->
            if (device != null) {
                repository.getNotesForDevice(device.id)
            } else {
                flowOf(emptyList())
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Actions
    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectType(type: DeviceType?) {
        _selectedType.value = type
    }

    fun selectCategory(category: DeviceCategory?) {
        _selectedCategory.value = category
    }

    fun toggleShowHidden() {
        _showHidden.value = !_showHidden.value
    }

    fun setSortOption(option: DeviceSortOption) {
        _sortBy.value = option
    }

    fun selectDevice(device: TrackedDevice?) {
        _selectedDevice.value = device
    }

    fun setDeviceAlias(id: String, alias: String) {
        viewModelScope.launch {
            repository.setDeviceAlias(id, alias.ifBlank { null })
        }
    }

    fun toggleFavorite(device: TrackedDevice) {
        viewModelScope.launch {
            repository.setDeviceFavorite(device.id, !device.isFavorite)
        }
    }

    fun toggleHidden(device: TrackedDevice) {
        viewModelScope.launch {
            repository.setDeviceHidden(device.id, !device.isHidden)
        }
    }

    fun setThreatLevel(device: TrackedDevice, threat: ThreatLevel) {
        viewModelScope.launch {
            repository.setThreatLevel(device.id, threat)
        }
    }

    fun deleteDevice(device: TrackedDevice) {
        viewModelScope.launch {
            repository.deleteDevice(device)
            _selectedDeviceIds.value = _selectedDeviceIds.value - device.id
            _selectedDevice.value = null
        }
    }

    fun setSelectionMode(enabled: Boolean) {
        _isSelectionMode.value = enabled
        if (!enabled) {
            _selectedDeviceIds.value = emptySet()
        }
    }

    fun toggleDeviceSelection(deviceId: String) {
        _isSelectionMode.value = true
        val current = _selectedDeviceIds.value
        _selectedDeviceIds.value = if (deviceId in current) current - deviceId else current + deviceId
    }

    fun selectAllVisibleDevices() {
        _isSelectionMode.value = true
        _selectedDeviceIds.value = devices.value.map { it.id }.toSet()
    }

    fun clearDeviceSelection() {
        _selectedDeviceIds.value = emptySet()
        _isSelectionMode.value = false
    }

    fun deleteSelectedDevices() {
        val ids = _selectedDeviceIds.value.toList()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            repository.deleteDevicesByIds(ids)
            if (_selectedDevice.value?.id in ids) _selectedDevice.value = null
            _selectedDeviceIds.value = emptySet()
            _isSelectionMode.value = false
            _scanStatusMessage.value = "Deleted ${ids.size} tracked device${if (ids.size == 1) "" else "s"}"
        }
    }

    fun deleteAllVisibleOrAllDevices() {
        val visible = devices.value
        viewModelScope.launch {
            if (_selectedType.value == null && _selectedCategory.value == null && _searchQuery.value.isBlank()) {
                repository.deleteAllDevices()
                _scanStatusMessage.value = "Cleared all tracked devices"
            } else {
                val ids = visible.map { it.id }
                repository.deleteDevicesByIds(ids)
                _scanStatusMessage.value = "Deleted ${ids.size} filtered device${if (ids.size == 1) "" else "s"}"
            }
            _selectedDevice.value = null
            _selectedDeviceIds.value = emptySet()
            _isSelectionMode.value = false
        }
    }

    fun addNote(deviceId: String, content: String) {
        viewModelScope.launch {
            repository.addNote(deviceId, content)
        }
    }

    fun deleteNote(note: DeviceNote) {
        viewModelScope.launch {
            repository.deleteNote(note)
        }
    }

    fun cleanupOldSightings(days: Int = 30) {
        viewModelScope.launch {
            repository.cleanupOldSightings(days)
        }
    }

    fun scanWifiNow() {
        if (_isScanningWifi.value) {
            stopWifiScan()
            return
        }
        wifiScanJob?.cancel()
        wifiScanJob = viewModelScope.launch {
            _isScanningWifi.value = true
            _scanStatusMessage.value = "Scanning 2.4 / 5 GHz Wi-Fi via Phone radio..."
            try {
                androidWifiScanner.scanWifiNetworks().fold(
                    onSuccess = { networks ->
                        _scanStatusMessage.value = "Logged ${networks.size} Wi-Fi access points (Phone)"
                    },
                    onFailure = { error ->
                        _scanStatusMessage.value = "Phone Wi-Fi scan failed: ${error.message ?: "unavailable"}"
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                _isScanningWifi.value = false
            }
        }
    }

    fun scanHardwareWifiNow() = runRadioScan("T-Embed Wi-Fi", "Scanning 2.4 GHz Wi-Fi via LilyGO T-Embed ESP32-S3...") {
        val networks = bruceProtocol.scanWiFi().getOrThrow()
        "T-Embed Wi-Fi scan complete: ${networks.size} AP${if (networks.size == 1) "" else "s"}"
    }

    fun stopWifiScan() {
        wifiScanJob?.cancel()
        wifiScanJob = null
        _isScanningWifi.value = false
        _scanStatusMessage.value = "Wi-Fi scan stopped"
        viewModelScope.launch { runCatching { bruceProtocol.stopWifiAttacks() } }
    }

    fun scanBleNow() {
        if (_isScanningBle.value) {
            stopBleScan()
            return
        }
        bleScanJob?.cancel()
        bleScanJob = viewModelScope.launch {
            _isScanningBle.value = true
            _scanStatusMessage.value = "BLE recon sweep active — fingerprinting beacons & trackers..."
            try {
                bleServiceManager.startReconScanning()
                delay(10_000L)
                bleServiceManager.stopScanning()
                val bleCount = devices.value.count { it.type == DeviceType.BLE }
                _scanStatusMessage.value = "BLE sweep complete ($bleCount tracked BLE targets)"
            } catch (e: CancellationException) {
                bleServiceManager.stopScanning()
                throw e
            } finally {
                _isScanningBle.value = false
            }
        }
    }

    fun stopBleScan() {
        bleScanJob?.cancel()
        bleScanJob = null
        bleServiceManager.stopScanning()
        _isScanningBle.value = false
        _scanStatusMessage.value = "BLE scan stopped"
    }

    fun scanHardwareBleNow() = runRadioScan("T-Embed BLE", "Scanning BLE via T-Embed ESP32-S3...") {
        val output = bruceProtocol.scanBle().getOrThrow()
        "T-Embed BLE scan complete: ${output.lines().firstOrNull()?.take(80) ?: "done"}"
    }

    fun scanSubGhzNow(frequencyHz: Long? = null) = runRadioScan("Sub-GHz", "Scanning Sub-GHz via CC1101 + SMA antenna...") {
        val output = bruceProtocol.scanSubGhz(frequencyHz).getOrThrow()
        "Sub-GHz scan complete: ${output.lines().firstOrNull()?.take(80) ?: "signal check finished"}"
    }

    fun scanNrf24Now() = runRadioScan("nRF24", "Scanning 2.4 GHz spectrum via nRF24L01+...") {
        val output = bruceProtocol.scanNrf24().getOrThrow()
        "nRF24 2.4 GHz scan complete: ${output.lines().firstOrNull()?.take(80) ?: "done"}"
    }

    fun scanNfcNow() = runRadioScan("NFC", "Scanning 13.56 MHz NFC via PN532...") {
        val output = bruceProtocol.scanNfc().getOrThrow()
        "NFC scan complete: ${output.lines().firstOrNull()?.take(80) ?: "done"}"
    }

    fun scanRfidNow() = runRadioScan("RFID", "Scanning 125 kHz LF RFID...") {
        val output = bruceProtocol.scanRfid().getOrThrow()
        "RFID scan complete: ${output.lines().firstOrNull()?.take(80) ?: "done"}"
    }

    fun scanAllRadiosNow() {
        if (_activeRadioScan.value == "ALL") {
            stopRadioScan()
            return
        }
        if (_activeRadioScan.value != null || _isScanningWifi.value || _isScanningBle.value) return
        radioScanJob?.cancel()
        radioScanJob = viewModelScope.launch {
            _activeRadioScan.value = "ALL"
            val summary = mutableListOf<String>()
            try {
                _scanStatusMessage.value = "Sweep 1/5: Android BLE Recon..."
                runCatching {
                    bleServiceManager.startReconScanning()
                    delay(5_000L)
                    bleServiceManager.stopScanning()
                }.fold(
                    onSuccess = { summary.add("BLE: OK") },
                    onFailure = { err -> summary.add("BLE: ${err.message ?: "err"}") }
                )

                val hardwareSteps: List<Pair<String, suspend () -> Result<Any>>> = listOf(
                    "Wi-Fi" to { bruceProtocol.scanWiFi() },
                    "Sub-GHz" to { bruceProtocol.scanSubGhz() },
                    "nRF24" to { bruceProtocol.scanNrf24() },
                    "NFC" to { bruceProtocol.scanNfc() }
                )
                hardwareSteps.forEachIndexed { idx, (name, action) ->
                    _scanStatusMessage.value = "Sweep ${idx + 2}/5: Scanning $name..."
                    val res = action()
                    summary.add(if (res.isSuccess) "$name: OK" else "$name: ${res.exceptionOrNull()?.message ?: "offline"}")
                }

                _scanStatusMessage.value = "Full sweep: ${summary.joinToString(" | ")}"
            } catch (e: CancellationException) {
                bleServiceManager.stopScanning()
                throw e
            } finally {
                _activeRadioScan.value = null
            }
        }
    }

    fun stopRadioScan() {
        val active = _activeRadioScan.value
        radioScanJob?.cancel()
        radioScanJob = null
        _activeRadioScan.value = null
        if (active != null) {
            _scanStatusMessage.value = "$active scan stopped"
            viewModelScope.launch {
                when (active) {
                    "T-Embed Wi-Fi" -> runCatching { bruceProtocol.stopWifiAttacks() }
                    "T-Embed BLE" -> runCatching { bruceProtocol.stopBleScan() }
                    "Sub-GHz" -> runCatching { bruceProtocol.stopSubGhz() }
                    "ALL" -> {
                        bleServiceManager.stopScanning()
                        runCatching { bruceProtocol.stopWifiAttacks() }
                        runCatching { bruceProtocol.stopSubGhz() }
                        runCatching { bruceProtocol.stopBleScan() }
                    }
                    else -> runCatching { bruceProtocol.executeCommand("stopscan", timeoutMs = 3_000L) }
                }
            }
        }
    }

    fun stopAllScans() {
        val wasWifi = _isScanningWifi.value
        val wasBle = _isScanningBle.value
        val activeRadio = _activeRadioScan.value
        wifiScanJob?.cancel()
        wifiScanJob = null
        bleScanJob?.cancel()
        bleScanJob = null
        radioScanJob?.cancel()
        radioScanJob = null
        _isScanningWifi.value = false
        _isScanningBle.value = false
        _activeRadioScan.value = null
        if (wasBle || activeRadio == "ALL") {
            bleServiceManager.stopScanning()
        }
        if (wasWifi || activeRadio != null) {
            viewModelScope.launch {
                if (wasWifi || activeRadio == "ALL") runCatching { bruceProtocol.stopWifiAttacks() }
                if (activeRadio == "T-Embed BLE" || activeRadio == "ALL") runCatching { bruceProtocol.stopBleScan() }
                if (activeRadio == "Sub-GHz" || activeRadio == "ALL") runCatching { bruceProtocol.stopSubGhz() }
                if (activeRadio != null && activeRadio !in setOf("T-Embed BLE", "Sub-GHz", "ALL")) {
                    runCatching { bruceProtocol.executeCommand("stopscan", timeoutMs = 3_000L) }
                }
            }
        }
        _scanStatusMessage.value = "Scan stopped"
    }

    private fun runRadioScan(tag: String, startMessage: String, block: suspend () -> String) {
        if (_activeRadioScan.value == tag) {
            stopRadioScan()
            return
        }
        if (_activeRadioScan.value != null) return
        radioScanJob?.cancel()
        radioScanJob = viewModelScope.launch {
            _activeRadioScan.value = tag
            _scanStatusMessage.value = startMessage
            try {
                _scanStatusMessage.value = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _scanStatusMessage.value = "$tag scan failed: ${e.message ?: "device not connected"}"
            } finally {
                _activeRadioScan.value = null
            }
        }
    }
}

enum class DeviceSortOption(val displayName: String) {
    LAST_SEEN("Last Seen"),
    FIRST_SEEN("First Seen"),
    NAME("Name"),
    SIGHTING_COUNT("Most Seen"),
    THREAT_LEVEL("Threat Level")
}
