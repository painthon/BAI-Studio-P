package com.bai.studio.ble

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.ParcelUuid
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.ProbeTable
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.bai.studio.MainActivity
import com.bai.studio.R
import com.bai.studio.BaiStudioApplication
import com.bai.studio.data.db.DeviceType
import com.bai.studio.data.repository.DeviceRepository
import com.bai.studio.widget.SignalWidget
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * Foreground service managing BLE connection to Flipper Zero.
 * Handles scanning, connection, and GATT operations.
 */
@AndroidEntryPoint
class BaiBleService : Service() {

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothGatt: BluetoothGatt? = null
    private var bleScanner: BluetoothLeScanner? = null
    private var usbManager: UsbManager? = null
    private var usbSerialDriver: UsbSerialDriver? = null
    private var usbSerialPort: UsbSerialPort? = null
    private var usbDeviceConnection: UsbDeviceConnection? = null
    private var connectedUsbDevice: UsbDevice? = null
    private var usbReadJob: Job? = null
    private var bleKeepaliveJob: Job? = null
    private var usbReceiverRegistered = false
    private var broadScanStarted = false

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<BaiDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<BaiDevice>> = _discoveredDevices.asStateFlow()

    private val _connectedDevice = MutableStateFlow<BaiDevice?>(null)
    val connectedDevice: StateFlow<BaiDevice?> = _connectedDevice.asStateFlow()
    private val _cliCapabilityStatus = MutableStateFlow(
        CliCapabilityStatus(
            level = CliCapabilityLevel.READY,
            supportsCli = true,
            supportsRpc = false,
            details = "Bruce Firmware ESP32-S3 CLI active."
        )
    )
    val cliCapabilityStatus: StateFlow<CliCapabilityStatus> = _cliCapabilityStatus.asStateFlow()

    private val pendingOperations = ConcurrentHashMap<String, CompletableDeferred<ByteArray>>()
    private val rawOperationMutex = Mutex()
    @Volatile
    private var pendingOperationId: String? = null
    private val cliBuffer = ByteArrayOutputStream()
    @Volatile
    private var pendingCliDeferred: CompletableDeferred<String>? = null
    @Volatile
    private var activeCliCommand: String? = null
    private var cliIdleJob: Job? = null
    private val cliMutex = Mutex()
    private val characteristicBuffer = ConcurrentHashMap<UUID, ByteArray>()
    private val discoveredDeviceNames = ConcurrentHashMap<String, String>()
    private val discoveredBluetoothDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val confirmedFlipperAddresses = ConcurrentHashMap.newKeySet<String>()
    private val writeMutex = Mutex()
    @Volatile
    private var pendingWriteAck: CompletableDeferred<Boolean>? = null
    @Volatile
    private var notificationsReady: Boolean = false
    @Volatile
    private var pendingConnectedDevice: BaiDevice? = null
    @Volatile
    private var negotiatedMtu: Int = DEFAULT_ATT_MTU
    @Volatile
    private var currentUsbBaudRate: Int? = null
    @Volatile
    private var lastWriteFailureReason: String? = null
    private var serialCharacteristic: BluetoothGattCharacteristic? = null
    private var serialRxCharacteristic: BluetoothGattCharacteristic? = null
    private var serialServiceUuid: UUID? = null
    private var serialOverflowCharacteristic: BluetoothGattCharacteristic? = null
    private var serialResetCharacteristic: BluetoothGattCharacteristic? = null
    @Volatile
    private var remainingSerialBufferBytes: Int? = null
    private var pendingConnectionName: String? = null
    private var lastRequestedDeviceAddress: String? = null
    private var lastRequestedDeviceName: String? = null
    private var lastRequestedBluetoothDevice: BluetoothDevice? = null
    @Volatile
    private var reconnectAttemptCount: Int = 0
    @Volatile
    private var gattLinkConnected: Boolean = false
    @Volatile
    private var activeTransport: CommandTransport = CommandTransport.NONE
    @Volatile
    private var pendingUsbPermissionRequest: CompletableDeferred<Boolean>? = null
    @Volatile
    private var lastBleActivityAtMs: Long = 0L
    @Volatile
    private var lastBlePriorityRequestAtMs: Long = 0L

    private val usbBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    pendingUsbPermissionRequest?.let { deferred ->
                        if (!deferred.isCompleted) {
                            deferred.complete(granted)
                        }
                    }
                    pendingUsbPermissionRequest = null
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val attachedDevice = intent.extractUsbDeviceExtra() ?: return
                    if (!isLikelyFlipperUsbDevice(attachedDevice)) return
                    serviceScope.launch {
                        if (!isCommandTransportConnected()) {
                            connectUsbInternal(preferredDevice = attachedDevice)
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val detachedDevice = intent.extractUsbDeviceExtra() ?: return
                    if (detachedDevice.deviceId == connectedUsbDevice?.deviceId) {
                        disconnectUsbTransport(
                            setState = true,
                            errorMessage = "USB disconnected"
                        )
                    }
                }
            }
        }
    }

    @Inject
    lateinit var bruceTransportMultiplexer: BruceTransportMultiplexer

    @Inject
    lateinit var bruceProtocol: BruceProtocol

    @Inject
    lateinit var deviceRepository: DeviceRepository

    private val bleSightingLastPersistedMs = ConcurrentHashMap<String, Long>()

    inner class LocalBinder : Binder() {
        fun getService(): BaiBleService = this@BaiBleService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onCreate() {
        super.onCreate()
        initializeBluetooth()
        initializeUsb()
        loadPersistedConfirmedFlippers()
        registerUsbReceivers()
        bruceTransportMultiplexer.attachBleService(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_FOREGROUND -> startForegroundService()
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            SignalWidget.ACTION_EXECUTE_SIGNAL -> {
                startForegroundService()
                val signalId = intent.getStringExtra(SignalWidget.EXTRA_SIGNAL_ID)
                val signalType = intent.getStringExtra(SignalWidget.EXTRA_SIGNAL_TYPE)
                handleWidgetSignalExecution(signalId, signalType)
            }
            else -> {
                // START_STICKY restarts with a null intent after the system kills the
                // service. We must call startForeground() promptly or Android 12+ will
                // throw ForegroundServiceDidNotStartInTimeException and crash the app.
                startForegroundService()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        bruceTransportMultiplexer.detachBleService()
        super.onDestroy()
        unregisterUsbReceivers()
        disconnect()
        serviceScope.cancel()
    }

    private fun initializeBluetooth() {
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = bluetoothManager.adapter
        bleScanner = bluetoothAdapter?.bluetoothLeScanner
    }

    private fun initializeUsb() {
        usbManager = getSystemService(Context.USB_SERVICE) as? UsbManager
    }

    private fun registerUsbReceivers() {
        if (usbReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(
            this,
            usbBroadcastReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        usbReceiverRegistered = true
    }

    private fun unregisterUsbReceivers() {
        if (!usbReceiverRegistered) return
        runCatching { unregisterReceiver(usbBroadcastReceiver) }
        usbReceiverRegistered = false
    }

    private fun startForegroundService() {
        val notification = createNotification()
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun createNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, BaiStudioApplication.CHANNEL_BLE)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getConnectionText())
            .setSmallIcon(R.drawable.ic_bai_notification)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun getConnectionText(): String {
        return when (val state = _connectionState.value) {
            is ConnectionState.Connected -> getString(R.string.ble_connected, state.deviceName)
            is ConnectionState.Connecting -> getString(R.string.ble_connecting, state.deviceName)
            is ConnectionState.Disconnected -> getString(R.string.ble_disconnected)
            is ConnectionState.Scanning -> getString(R.string.ble_scanning)
            is ConnectionState.Error -> getString(R.string.ble_error, state.message)
        }
    }

    private fun updateNotification() {
        val notification = createNotification()
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    // Scanning - Now finds ALL potential Flippers, even renamed ones

    @SuppressLint("MissingPermission")
    fun startScan() {
        if (!hasBluetoothPermissions()) {
            _connectionState.value = ConnectionState.Error("Bluetooth permissions not granted")
            return
        }

        if (bluetoothAdapter?.isEnabled != true) {
            _connectionState.value = ConnectionState.Error("Bluetooth is disabled")
            return
        }

        _connectionState.value = ConnectionState.Scanning
        _discoveredDevices.value = emptyList()
        seedBondedFlippersIntoDiscoveredList()
        broadScanStarted = false

        // Filter by known Flipper service UUIDs so renamed devices are still discovered.
        val deviceFilters = FLIPPER_SCAN_SERVICE_UUIDS.map { serviceUuid ->
            ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(serviceUuid))
                .build()
        }

        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()

        try {
            bleScanner?.startScan(deviceFilters, scanSettings, scanCallback)
        } catch (e: IllegalStateException) {
            _connectionState.value = ConnectionState.Error("Failed to start BLE scan: ${e.message}")
            return
        }

        // Fallback broad scan only if filtered scan found nothing after a short window.
        serviceScope.launch {
            delay(BROAD_SCAN_FALLBACK_DELAY_MS)
            if (_connectionState.value is ConnectionState.Scanning &&
                _discoveredDevices.value.isEmpty() &&
                !broadScanStarted
            ) {
                startBroadScan()
            }
        }

        // Auto-stop scan after timeout
        serviceScope.launch {
            delay(SCAN_TIMEOUT_MS)
            stopScan()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBroadScan() {
        if (!hasBluetoothPermissions()) return
        if (broadScanStarted) return

        // Broad scan without filters - catches renamed Flippers
        val broadSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()

        try {
            bleScanner?.startScan(null, broadSettings, broadScanCallback)
            broadScanStarted = true
        } catch (_: IllegalStateException) {
            // Keep silent; filtered scan remains primary path.
        }
    }

    @SuppressLint("MissingPermission")
    fun startReconScan() {
        if (!hasBluetoothPermissions()) {
            _connectionState.value = ConnectionState.Error("Bluetooth permissions not granted")
            return
        }
        if (bluetoothAdapter?.isEnabled != true) {
            _connectionState.value = ConnectionState.Error("Bluetooth is disabled")
            return
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()

        try {
            bleScanner?.startScan(null, settings, reconScanCallback)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Failed to start BLE recon scan: ${e.message}")
            return
        }

        serviceScope.launch {
            delay(SCAN_TIMEOUT_MS)
            if (hasBluetoothPermissions()) {
                runCatching { bleScanner?.stopScan(reconScanCallback) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (hasBluetoothPermissions()) {
            bleScanner?.stopScan(scanCallback)
            bleScanner?.stopScan(broadScanCallback)
            runCatching { bleScanner?.stopScan(reconScanCallback) }
        }
        broadScanStarted = false
        if (_connectionState.value is ConnectionState.Scanning) {
            _connectionState.value = ConnectionState.Disconnected
        }
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            addDiscoveredDevice(result, isConfirmedDevice = true)
        }

        @SuppressLint("MissingPermission")
        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { result ->
                addDiscoveredDevice(result, isConfirmedDevice = true)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            // Fallback to broad scan when hardware rejects filtered mode.
            if (!broadScanStarted) {
                startBroadScan()
            }
            if (!broadScanStarted) {
                _connectionState.value = ConnectionState.Error("Scan failed: $errorCode")
            }
        }
    }

    // Broad scan callback - validates devices by checking for Flipper characteristics
    private val broadScanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            processBroadScanResult(result)
        }

        @SuppressLint("MissingPermission")
        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { processBroadScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            // Silent fail for broad scan - filtered scan is primary
        }
    }

    // Unfiltered recon callback - records all nearby BLE peripherals, trackers, and beacons
    private val reconScanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            processReconScanResult(result)
        }

        @SuppressLint("MissingPermission")
        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            results.forEach { processReconScanResult(it) }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE recon scan failed: $errorCode")
        }
    }

    @SuppressLint("MissingPermission")
    private fun processBroadScanResult(result: ScanResult) {
        val isHardware = isFlipperOrBruceCandidate(result)
        if (isHardware.first) {
            addDiscoveredDevice(
                result = result,
                isConfirmedDevice = isHardware.second
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun processReconScanResult(result: ScanResult) {
        val (isCandidate, isConfirmed) = isFlipperOrBruceCandidate(result)
        if (isCandidate) {
            addDiscoveredDevice(result = result, isConfirmedDevice = isConfirmed)
            return
        }
        val name = resolveScanDeviceName(result)
        recordBleSighting(
            address = result.device.address,
            name = name.takeUnless { isPlaceholderName(it) },
            rssi = result.rssi,
            metadata = extractScanMetadataJson(result, isConfirmedDevice = false, reconMode = true)
        )
    }

    @SuppressLint("MissingPermission")
    private fun isFlipperOrBruceCandidate(result: ScanResult): Pair<Boolean, Boolean> {
        val hasKnownService = hasKnownFlipperService(result)
        val normalizedAddress = normalizeBleAddress(result.device.address)
        val wasConfirmedEarlier = normalizedAddress?.let { confirmedFlipperAddresses.contains(it) } == true
        val hasKnownAddressPrefix = hasKnownFlipperAddressPrefix(result.device.address)
        val hasLikelyFlipperName = isLikelyFlipperName(resolveScanDeviceName(result))
        val hasLikelyManufacturerData = hasLikelyFlipperManufacturerData(result)
        val isCandidate = hasKnownService ||
            wasConfirmedEarlier ||
            hasKnownAddressPrefix ||
            hasLikelyFlipperName ||
            hasLikelyManufacturerData
        val isConfirmed = hasKnownService ||
            wasConfirmedEarlier ||
            hasKnownAddressPrefix ||
            hasLikelyManufacturerData
        return isCandidate to isConfirmed
    }

    @SuppressLint("MissingPermission")
    private fun addDiscoveredDevice(result: ScanResult, isConfirmedDevice: Boolean) {
        val device = result.device
        val normalizedAddress = normalizeBleAddress(device.address)
        discoveredBluetoothDevices[device.address] = device
        val name = resolveScanDeviceName(result)
        if (!isPlaceholderName(name)) {
            discoveredDeviceNames[device.address] = name
        }
        if (isConfirmedDevice && normalizedAddress != null) {
            if (confirmedFlipperAddresses.add(normalizedAddress)) {
                persistConfirmedFlipperAddress(normalizedAddress)
            }
        }

        val discoveredDevice = BaiDevice(
            address = device.address,
            name = name,
            rssi = result.rssi,
            isConfirmedDevice = isConfirmedDevice
        )

        val currentDevices = _discoveredDevices.value.toMutableList()
        val existingIndex = currentDevices.indexOfFirst { it.address == device.address }
        val resolvedNameForPersist: String
        val resolvedConfirmedForPersist: Boolean
        if (existingIndex >= 0) {
            // Update existing device, prefer confirmed status
            val existing = currentDevices[existingIndex]
            val resolvedName = if (isPlaceholderName(name) && !isPlaceholderName(existing.name)) {
                existing.name
            } else {
                name
            }
            resolvedNameForPersist = resolvedName
            resolvedConfirmedForPersist = existing.isConfirmedDevice || isConfirmedDevice
            currentDevices[existingIndex] = discoveredDevice.copy(
                name = resolvedName,
                isConfirmedDevice = resolvedConfirmedForPersist
            )
        } else {
            resolvedNameForPersist = name
            resolvedConfirmedForPersist = isConfirmedDevice
            currentDevices.add(discoveredDevice)
        }
        // Sort: confirmed Flippers first, then by signal strength
        _discoveredDevices.value = currentDevices.sortedWith(
            compareByDescending<BaiDevice> { it.isConfirmedDevice }
                .thenByDescending { it.rssi }
        ).take(MAX_DISCOVERED_DEVICES)

        recordBleSighting(
            address = device.address,
            name = resolvedNameForPersist.takeUnless { isPlaceholderName(it) },
            rssi = result.rssi,
            metadata = extractScanMetadataJson(
                result = result,
                isConfirmedDevice = resolvedConfirmedForPersist,
                reconMode = false
            )
        )
    }

    private fun recordBleSighting(
        address: String,
        name: String?,
        rssi: Int,
        metadata: String
    ) {
        val nowMs = System.currentTimeMillis()
        val lastPersisted = bleSightingLastPersistedMs[address] ?: 0L
        if (nowMs - lastPersisted < BLE_SIGHTING_PERSIST_INTERVAL_MS) return
        bleSightingLastPersistedMs[address] = nowMs
        serviceScope.launch {
            runCatching {
                deviceRepository.recordDevice(
                    identifier = address,
                    name = name,
                    type = DeviceType.BLE,
                    rssi = rssi,
                    metadata = metadata
                )
            }
        }
    }

    private fun extractScanMetadataJson(
        result: ScanResult,
        isConfirmedDevice: Boolean,
        reconMode: Boolean
    ): String {
        val record = result.scanRecord
        val companyIds = mutableListOf<Int>()
        val mfgEntries = mutableListOf<String>()
        val mfgData = record?.manufacturerSpecificData
        if (mfgData != null) {
            for (i in 0 until mfgData.size()) {
                val companyId = mfgData.keyAt(i)
                val payload = mfgData.valueAt(i)
                companyIds.add(companyId)
                if (payload != null && payload.isNotEmpty()) {
                    val hex = payload.take(16).joinToString("") { byte -> "%02X".format(byte) }
                    mfgEntries.add("\"$companyId\":\"$hex\"")
                }
            }
        }
        val serviceUuids = record?.serviceUuids.orEmpty().map { parcelUuid ->
            val raw = parcelUuid.uuid.toString().uppercase()
            if (raw.startsWith("0000") && raw.endsWith("-0000-1000-8000-00805F9B34FB")) {
                "\"${raw.substring(4, 8)}\""
            } else {
                "\"$raw\""
            }
        }
        return buildString {
            append("{\"confirmed_hardware\":$isConfirmedDevice")
            append(",\"recon_mode\":$reconMode")
            if (companyIds.isNotEmpty()) {
                append(",\"company_ids\":[${companyIds.joinToString(",")}]")
            }
            if (mfgEntries.isNotEmpty()) {
                append(",\"mfg_data\":{${mfgEntries.joinToString(",")}}")
            }
            if (serviceUuids.isNotEmpty()) {
                append(",\"service_uuids\":[${serviceUuids.joinToString(",")}]")
            }
            append('}')
        }
    }

    // Connection

    @SuppressLint("MissingPermission")
    fun connect(device: BaiDevice) {
        if (!hasBluetoothPermissions()) {
            _connectionState.value = ConnectionState.Error("Bluetooth permissions not granted")
            return
        }

        stopScan()
        disconnect()
        val resolvedDevice = discoveredBluetoothDevices[device.address]
            ?: runCatching { bluetoothAdapter?.getRemoteDevice(device.address) }.getOrNull()
        val targetAddress = resolvedDevice?.address ?: device.address
        lastRequestedDeviceAddress = targetAddress
        lastRequestedDeviceName = device.name
        lastRequestedBluetoothDevice = resolvedDevice
        reconnectAttemptCount = 0
        pendingConnectionName = device.name.takeIf { it.isNotBlank() && !isPlaceholderName(it) }

        _connectionState.value = ConnectionState.Connecting(device.name)

        Log.d(
            TAG,
            "connect requested name=${device.name} target=$targetAddress resolved=${resolvedDevice != null}"
        )
        bluetoothGatt = resolvedDevice?.let { connectGattCompat(it, autoConnect = false) }
        if (bluetoothGatt == null) {
            pendingConnectionName = null
            _connectionState.value = ConnectionState.Error("Failed to initiate BLE connection to ${device.name}")
            updateNotification()
        }
    }

    fun connectUsbIfAvailable() {
        serviceScope.launch {
            stopScan()
            disconnect()
            connectUsbInternal()
        }
    }

    private suspend fun connectUsbInternal(preferredDevice: UsbDevice? = null): Boolean {
        val manager = usbManager ?: run {
            _connectionState.value = ConnectionState.Error("USB host manager unavailable")
            updateNotification()
            return false
        }
        _connectionState.value = ConnectionState.Connecting("USB")
        updateNotification()

        val attachedDevices = manager.deviceList.values.toList()
        if (attachedDevices.isEmpty()) {
            _connectionState.value = ConnectionState.Error(
                "No USB device detected. Use OTG, ensure T-Embed CC1101 is powered, and reconnect cable."
            )
            updateNotification()
            return false
        }

        val driver = resolveUsbSerialDriver(manager, preferredDevice)
        if (driver == null) {
            _connectionState.value = ConnectionState.Error(
                "No compatible T-Embed CC1101 USB serial endpoint found. " +
                        "Attached: ${describeUsbDeviceList(attachedDevices)}"
            )
            updateNotification()
            return false
        }
        val device = driver.device

        if (!ensureUsbPermission(manager, device)) {
            _connectionState.value = ConnectionState.Error("USB permission denied for ${resolveUsbDeviceName(device)}")
            updateNotification()
            return false
        }

        val connection = manager.openDevice(device)
        if (connection == null) {
            _connectionState.value = ConnectionState.Error("Failed to open USB device")
            updateNotification()
            return false
        }

        val port = driver.ports.firstOrNull()
        if (port == null) {
            runCatching { connection.close() }
            _connectionState.value = ConnectionState.Error("USB serial port unavailable on device")
            updateNotification()
            return false
        }

        return try {
            port.open(connection)
            currentUsbBaudRate = configureUsbPort(port)
            runCatching { port.setDTR(true) }
            runCatching { port.setRTS(true) }
            primeUsbRpcSession(port)

            usbSerialDriver = driver
            usbSerialPort = port
            usbDeviceConnection = connection
            connectedUsbDevice = device
            activeTransport = CommandTransport.USB
            startUsbReadLoop()

            val deviceName = resolveUsbDeviceName(device)
            _connectedDevice.value = BaiDevice(
                address = "usb:${device.deviceId}",
                name = "$deviceName (USB)",
                rssi = 0,
                isConfirmedDevice = true
            )
            _connectionState.value = ConnectionState.Connected("$deviceName (USB)")
            bruceTransportMultiplexer.updateActiveTransport()
            updateNotification()
            true
        } catch (t: Throwable) {
            runCatching { port.close() }
            runCatching { connection.close() }
            usbSerialDriver = null
            usbSerialPort = null
            usbDeviceConnection = null
            connectedUsbDevice = null
            currentUsbBaudRate = null
            activeTransport = CommandTransport.NONE
            _connectionState.value = ConnectionState.Error(
                "USB connect failed: ${t.message ?: t::class.java.simpleName}"
            )
            bruceTransportMultiplexer.updateActiveTransport()
            updateNotification()
            false
        }
    }

    private suspend fun primeUsbRpcSession(port: UsbSerialPort) {
        drainUsbInput(port, USB_RPC_PRIME_DRAIN_WINDOW_MS)
        USB_RPC_PRIME_COMMANDS.forEach { command ->
            runCatching {
                port.write(command.toByteArray(Charsets.UTF_8), USB_WRITE_TIMEOUT_MS.toInt())
            }
            delay(USB_RPC_PRIME_COMMAND_DELAY_MS)
        }
    }

    private fun drainUsbInput(port: UsbSerialPort, durationMs: Long) {
        val deadlineMs = System.currentTimeMillis() + durationMs
        val drainBuffer = ByteArray(USB_READ_BUFFER_SIZE_BYTES)
        while (System.currentTimeMillis() < deadlineMs) {
            val read = runCatching {
                port.read(drainBuffer, USB_READ_TIMEOUT_MS.toInt())
            }.getOrDefault(0)
            if (read <= 0) {
                break
            }
        }
    }

    private fun resolveUsbSerialDriver(
        manager: UsbManager,
        preferredDevice: UsbDevice? = null
    ): UsbSerialDriver? {
        val defaultDrivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager)
        val customDrivers = buildCustomUsbProber().findAllDrivers(manager)
        val drivers = (defaultDrivers + customDrivers)
            .associateBy { it.device.deviceId }
            .values
            .toList()
        Log.d(
            TAG,
            "USB probe drivers=${drivers.size} attached=${describeUsbDeviceList(manager.deviceList.values.toList())}"
        )
        if (drivers.isEmpty()) return null

        if (preferredDevice != null) {
            drivers.firstOrNull { it.device.deviceId == preferredDevice.deviceId }?.let { candidate ->
                Log.d(TAG, "USB selected preferred deviceId=${candidate.device.deviceId}")
                return candidate
            }
        }

        drivers.firstOrNull { isLikelyFlipperUsbDevice(it.device) }?.let { candidate ->
            Log.d(TAG, "USB selected likely Bruce/T-Embed deviceId=${candidate.device.deviceId}")
            return candidate
        }
        return if (drivers.size == 1) {
            Log.d(TAG, "USB selected single available serial deviceId=${drivers.first().device.deviceId}")
            drivers.first()
        } else {
            null
        }
    }

    private suspend fun ensureUsbPermission(manager: UsbManager, device: UsbDevice): Boolean {
        if (manager.hasPermission(device)) return true
        val pendingIntent = PendingIntent.getBroadcast(
            this,
            0,
            Intent(ACTION_USB_PERMISSION).setPackage(packageName),
            usbPermissionPendingIntentFlags()
        )
        val deferred = CompletableDeferred<Boolean>()
        pendingUsbPermissionRequest?.cancel()
        pendingUsbPermissionRequest = deferred
        manager.requestPermission(device, pendingIntent)
        return withTimeoutOrNull(USB_PERMISSION_TIMEOUT_MS) {
            deferred.await()
        } ?: false
    }

    private fun usbPermissionPendingIntentFlags(): Int {
        val updateFlag = PendingIntent.FLAG_UPDATE_CURRENT
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            updateFlag or PendingIntent.FLAG_MUTABLE
        } else {
            updateFlag
        }
    }

    private fun buildCustomUsbProber(): UsbSerialProber {
        val table = ProbeTable()
        KNOWN_FLIPPER_USB_VENDOR_IDS.forEach { vendorId ->
            KNOWN_FLIPPER_USB_PRODUCT_IDS.forEach { productId ->
                table.addProduct(vendorId, productId, CdcAcmSerialDriver::class.java)
            }
        }
        return UsbSerialProber(table)
    }

    private fun configureUsbPort(port: UsbSerialPort): Int? {
        USB_BAUD_RATE_CANDIDATES.forEach { baud ->
            val configured = runCatching {
                port.setParameters(
                    baud,
                    USB_DATA_BITS,
                    UsbSerialPort.STOPBITS_1,
                    UsbSerialPort.PARITY_NONE
                )
            }.isSuccess
            if (configured) {
                return baud
            }
        }
        Log.w(TAG, "USB serial port rejected all baud candidates; continuing with device defaults")
        return null
    }

    private fun resolveWriteLockTimeoutMs(
        payloadSize: Int,
        preferNoResponse: Boolean
    ): Long {
        val isControlPacket = preferNoResponse && payloadSize <= CONTROL_PACKET_MAX_BYTES
        return if (isControlPacket) {
            WRITE_MUTEX_CONTROL_WAIT_TIMEOUT_MS
        } else {
            WRITE_MUTEX_STANDARD_WAIT_TIMEOUT_MS
        }
    }

    private fun resolveBleAckTimeoutMs(
        payloadSize: Int,
        preferNoResponse: Boolean
    ): Long {
        val isControlPacket = preferNoResponse && payloadSize <= CONTROL_PACKET_MAX_BYTES
        return if (isControlPacket) WRITE_ACK_TIMEOUT_CONTROL_MS else WRITE_ACK_TIMEOUT_MS
    }

    private fun resolveBleWriteAttempts(
        payloadSize: Int,
        preferNoResponse: Boolean
    ): Int {
        val isControlPacket = preferNoResponse && payloadSize <= CONTROL_PACKET_MAX_BYTES
        return if (isControlPacket) MAX_WRITE_START_ATTEMPTS_CONTROL else MAX_WRITE_START_ATTEMPTS
    }

    private fun resolveBleWriteRetryDelayMs(
        payloadSize: Int,
        preferNoResponse: Boolean
    ): Long {
        val isControlPacket = preferNoResponse && payloadSize <= CONTROL_PACKET_MAX_BYTES
        return if (isControlPacket) WRITE_START_RETRY_DELAY_CONTROL_MS else WRITE_START_RETRY_DELAY_MS
    }

    private fun resolveBleNoResponseDelayMs(
        payloadSize: Int,
        preferNoResponse: Boolean
    ): Long {
        val isControlPacket = preferNoResponse && payloadSize <= CONTROL_PACKET_MAX_BYTES
        return if (isControlPacket) WRITE_NO_RESPONSE_CHUNK_DELAY_CONTROL_MS else WRITE_NO_RESPONSE_CHUNK_DELAY_MS
    }

    private fun startUsbReadLoop() {
        usbReadJob?.cancel()
        usbReadJob = serviceScope.launch {
            val readBuffer = ByteArray(USB_READ_BUFFER_SIZE_BYTES)
            while (isActive && activeTransport == CommandTransport.USB) {
                val port = usbSerialPort ?: break
                try {
                    val bytesRead = port.read(readBuffer, USB_READ_TIMEOUT_MS.toInt())
                    if (bytesRead > 0) {
                        val payload = readBuffer.copyOf(bytesRead)
                        handleIncomingCliData(payload)
                        completePendingOperation(payload)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    Log.w(TAG, "USB read failed: ${t.message}")
                    disconnectUsbTransport(
                        setState = true,
                        errorMessage = "USB transport error: ${t.message ?: "read failed"}"
                    )
                    break
                }
            }
        }
    }

    private fun markBleActivity() {
        lastBleActivityAtMs = System.currentTimeMillis()
    }

    private fun startBleKeepalive() {
        stopBleKeepalive()
        bleKeepaliveJob = serviceScope.launch {
            while (isActive) {
                delay(BLE_KEEPALIVE_INTERVAL_MS)
                if (activeTransport != CommandTransport.BLE) continue
                if (_connectionState.value !is ConnectionState.Connected) continue
                if (!notificationsReady || !gattLinkConnected) continue

                val idleForMs = System.currentTimeMillis() - lastBleActivityAtMs
                if (idleForMs < BLE_KEEPALIVE_IDLE_THRESHOLD_MS) continue
                sendBleKeepaliveProbe()
            }
        }
    }

    private fun stopBleKeepalive() {
        bleKeepaliveJob?.cancel()
        bleKeepaliveJob = null
    }

    @SuppressLint("MissingPermission")
    private fun sendBleKeepaliveProbe() {
        if (!hasBluetoothPermissions()) return
        val gatt = bluetoothGatt ?: return
        if (!isCurrentGatt(gatt)) return

        val sent = when {
            serialOverflowCharacteristic != null -> {
                gatt.readCharacteristic(serialOverflowCharacteristic)
            }
            else -> {
                gatt.readRemoteRssi()
            }
        }
        if (sent) {
            markBleActivity()
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestHighPriorityConnectionIfNeeded() {
        if (!hasBluetoothPermissions()) return
        if (activeTransport != CommandTransport.BLE) return
        val gatt = bluetoothGatt ?: return
        if (!isCurrentGatt(gatt)) return

        val now = System.currentTimeMillis()
        if (now - lastBlePriorityRequestAtMs < BLE_PRIORITY_REFRESH_INTERVAL_MS) return
        val requested = runCatching {
            gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        }.getOrDefault(false)
        if (requested) {
            lastBlePriorityRequestAtMs = now
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        failPendingWriteAck()
        stopBleKeepalive()
        disconnectBleTransport()
        disconnectUsbTransport(setState = false)
        _connectedDevice.value = null
        activeTransport = CommandTransport.NONE
        if (_connectionState.value !is ConnectionState.Error) {
            _connectionState.value = ConnectionState.Disconnected
        }
        bruceTransportMultiplexer.updateActiveTransport()
        updateNotification()
    }

    @SuppressLint("MissingPermission")
    private fun disconnectBleTransport() {
        bluetoothGatt?.let { gatt ->
            if (hasBluetoothPermissions()) {
                runCatching { gatt.disconnect() }
                runCatching { gatt.close() }
            }
        }
        bluetoothGatt = null
        serialCharacteristic = null
        serialRxCharacteristic = null
        serialServiceUuid = null
        serialOverflowCharacteristic = null
        serialResetCharacteristic = null
        remainingSerialBufferBytes = null
        pendingConnectionName = null
        lastRequestedDeviceAddress = null
        lastRequestedDeviceName = null
        lastRequestedBluetoothDevice = null
        reconnectAttemptCount = 0
        gattLinkConnected = false
        pendingConnectedDevice = null
        notificationsReady = false
        negotiatedMtu = DEFAULT_ATT_MTU
        lastBleActivityAtMs = 0L
        lastBlePriorityRequestAtMs = 0L
        if (activeTransport == CommandTransport.BLE) {
            activeTransport = CommandTransport.NONE
        }
        synchronized(cliBuffer) {
            cliIdleJob?.cancel()
            cliIdleJob = null
            pendingCliDeferred?.completeExceptionally(IllegalStateException("BLE transport disconnected"))
            pendingCliDeferred = null
        }
    }

    private fun disconnectUsbTransport(
        setState: Boolean,
        errorMessage: String? = null
    ) {
        usbReadJob?.cancel()
        usbReadJob = null
        runCatching { usbSerialPort?.close() }
        runCatching { usbDeviceConnection?.close() }
        usbSerialDriver = null
        usbSerialPort = null
        usbDeviceConnection = null
        connectedUsbDevice = null
        currentUsbBaudRate = null
        pendingUsbPermissionRequest?.cancel()
        pendingUsbPermissionRequest = null
        if (activeTransport == CommandTransport.USB) {
            activeTransport = CommandTransport.NONE
        }
        synchronized(cliBuffer) {
            cliIdleJob?.cancel()
            cliIdleJob = null
            pendingCliDeferred?.completeExceptionally(IllegalStateException("USB transport disconnected"))
            pendingCliDeferred = null
        }
        if (setState) {
            _connectedDevice.value = null
            _connectionState.value = if (!errorMessage.isNullOrBlank()) {
                ConnectionState.Error(errorMessage)
            } else {
                ConnectionState.Disconnected
            }
            bruceTransportMultiplexer.updateActiveTransport()
            updateNotification()
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (!isCurrentGatt(gatt)) {
                Log.d(
                    TAG,
                    "Ignoring stale onConnectionStateChange addr=${gatt.device.address} " +
                            "status=${describeGattStatus(status)} state=$newState"
                )
                if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    runCatching { gatt.close() }
                }
                return
            }
            Log.d(
                TAG,
                "onConnectionStateChange addr=${gatt.device.address} " +
                        "status=${describeGattStatus(status)} state=$newState"
            )
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    reconnectAttemptCount = 0
                    gattLinkConnected = true
                    markBleActivity()
                    lastRequestedBluetoothDevice = gatt.device
                    lastRequestedDeviceAddress = gatt.device.address
                    if (hasBluetoothPermissions()) {
                        runCatching {
                            gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                        }
                        lastBlePriorityRequestAtMs = System.currentTimeMillis()
                        gatt.requestMtu(REQUESTED_ATT_MTU)
                        gatt.discoverServices()
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    failPendingWriteAck()
                    gattLinkConnected = false
                    notificationsReady = false
                    pendingConnectedDevice = null
                    negotiatedMtu = DEFAULT_ATT_MTU
                    serialServiceUuid = null
                    serialOverflowCharacteristic = null
                    serialResetCharacteristic = null
                    stopBleKeepalive()
                    remainingSerialBufferBytes = null
                    if (bluetoothGatt === gatt) {
                        bluetoothGatt = null
                    }
                    runCatching { gatt.close() }
                    _connectedDevice.value = null
                    if (activeTransport == CommandTransport.BLE) {
                        activeTransport = CommandTransport.NONE
                    }
                    val autoReconnectScheduled = scheduleAutoReconnectIfEligible(status)
                    _connectionState.value = if (autoReconnectScheduled) {
                        val deviceName = lastRequestedDeviceName
                            ?: pendingConnectionName
                            ?: DEFAULT_FLIPPER_NAME
                        ConnectionState.Connecting("$deviceName (reconnect ${reconnectAttemptCount}/${MAX_TIMEOUT_RECONNECT_ATTEMPTS})")
                    } else if (status != BluetoothGatt.GATT_SUCCESS) {
                        val statusText = describeGattStatus(status)
                        val reasonHint = when (status) {
                            GATT_STATUS_CONN_TERMINATE_PEER_USER ->
                                "Flipper closed the session. Keep the Flipper Bluetooth app open and close other apps connected to it."
                            GATT_STATUS_GENERIC_ERROR ->
                                "Android BLE stack error. Toggle Bluetooth off/on and reconnect."
                            else ->
                                "Keep Flipper close, disable competing Flipper apps, and retry connect."
                        }
                        ConnectionState.Error("BLE disconnected ($statusText). $reasonHint")
                    } else {
                        ConnectionState.Disconnected
                    }
                    bruceTransportMultiplexer.updateActiveTransport()
                    updateNotification()
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (!isCurrentGatt(gatt)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "Service discovery failed status=${describeGattStatus(status)}")
                _connectionState.value = ConnectionState.Error("Service discovery failed")
                return
            }

            val serialService = resolveSerialService(gatt)
            if (serialService == null) {
                val discoveredServices = gatt.services
                    ?.joinToString(limit = 8) { it.uuid.toString() }
                    .orEmpty()
                _connectionState.value = ConnectionState.Error(
                    "Flipper serial service not found. Exit Bluetooth Remote/Control mode on Flipper and retry. " +
                            "Services: $discoveredServices"
                )
                return
            }

            val resolvedWrite = resolveWriteCharacteristic(serialService)
            val resolvedNotify = resolveNotifyCharacteristic(serialService, resolvedWrite)
            serialCharacteristic = resolvedWrite
            serialRxCharacteristic = resolvedNotify
            serialServiceUuid = serialService.uuid
            serialOverflowCharacteristic = serialService.getCharacteristic(FLIPPER_SERIAL_OVERFLOW_UUID)
            serialResetCharacteristic = serialService.getCharacteristic(FLIPPER_SERIAL_RESET_UUID)
            remainingSerialBufferBytes = null
            if (serialCharacteristic == null || serialRxCharacteristic == null) {
                _connectionState.value = ConnectionState.Error("Flipper serial characteristics not usable")
                return
            }

            val deviceName = resolveConnectedDeviceName(gatt.device.address, gatt.device.name)
            val device = BaiDevice(
                address = gatt.device.address,
                name = deviceName,
                rssi = 0
            )
            pendingConnectedDevice = device
            notificationsReady = false

            // Enable notifications on RX characteristic and wait for descriptor write completion.
            if (hasBluetoothPermissions()) {
                val rx = serialRxCharacteristic ?: run {
                    _connectionState.value = ConnectionState.Error("Flipper RX characteristic unavailable")
                    return
                }
                gatt.setCharacteristicNotification(rx, true)
                val descriptor = rx.getDescriptor(CLIENT_CHARACTERISTIC_CONFIG)
                if (descriptor != null) {
                    descriptor.value = if (supportsNotification(rx)) {
                        BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    } else if (supportsIndication(rx)) {
                        BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                    } else {
                        BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                    }
                    val started = gatt.writeDescriptor(descriptor)
                    if (!started) {
                        pendingConnectedDevice = null
                        _connectionState.value = ConnectionState.Error("Failed to enable Flipper notifications")
                    }
                    return
                }
            }

            // Descriptor not available; continue with best-effort connection readiness.
            notificationsReady = true
            finalizeConnectedState(device)
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (!isCurrentGatt(gatt)) return
            if (descriptor.uuid != CLIENT_CHARACTERISTIC_CONFIG) return
            if (descriptor.characteristic?.uuid != serialRxCharacteristic?.uuid) return

            if (status != BluetoothGatt.GATT_SUCCESS) {
                pendingConnectedDevice = null
                notificationsReady = false
                _connectionState.value = ConnectionState.Error("Failed to enable Flipper notifications")
                updateNotification()
                return
            }

            notificationsReady = true
            val device = pendingConnectedDevice
            if (device != null) {
                finalizeConnectedState(device)
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (!isCurrentGatt(gatt)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                negotiatedMtu = mtu.coerceIn(DEFAULT_ATT_MTU, REQUESTED_ATT_MTU)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (!isCurrentGatt(gatt)) return
            markBleActivity()
            if (characteristic.uuid == serialOverflowCharacteristic?.uuid) {
                updateOverflowCapacityFromBytes(value)
                return
            }
            if (shouldHandleIncomingCharacteristic(characteristic)) {
                handleIncomingCliData(value)
                completePendingOperation(value)
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (!isCurrentGatt(gatt)) return
            if (characteristic.uuid == serialOverflowCharacteristic?.uuid) {
                characteristic.value?.let { updateOverflowCapacityFromBytes(it) }
                return
            }
            if (shouldHandleIncomingCharacteristic(characteristic)) {
                characteristic.value?.let { data ->
                    handleIncomingCliData(data)
                    completePendingOperation(data)
                }
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int
        ) {
            if (!isCurrentGatt(gatt)) return
            if (status == BluetoothGatt.GATT_SUCCESS &&
                characteristic.uuid == serialOverflowCharacteristic?.uuid
            ) {
                markBleActivity()
                updateOverflowCapacityFromBytes(value)
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (!isCurrentGatt(gatt)) return
            if (status == BluetoothGatt.GATT_SUCCESS &&
                characteristic.uuid == serialOverflowCharacteristic?.uuid
            ) {
                characteristic.value?.let { updateOverflowCapacityFromBytes(it) }
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (!isCurrentGatt(gatt)) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                markBleActivity()
            }
            pendingWriteAck?.let { ack ->
                if (!ack.isCompleted) {
                    ack.complete(status == BluetoothGatt.GATT_SUCCESS)
                }
            }
        }
    }

    // Data transmission

    @SuppressLint("MissingPermission")
    suspend fun sendData(
        data: ByteArray,
        preferNoResponse: Boolean = false,
        ignoreOverflowBudget: Boolean = false
    ): Boolean {
        lastWriteFailureReason = null
        if (!awaitCommandTransportReady()) {
            lastWriteFailureReason = "Command transport not ready"
            return false
        }

        return if (isUsbCommandTransportConnected()) {
            sendDataOverUsb(data, preferNoResponse)
        } else {
            sendDataOverBle(data, preferNoResponse, ignoreOverflowBudget)
        }
    }

    private suspend fun sendDataOverUsb(
        data: ByteArray,
        preferNoResponse: Boolean
    ): Boolean {
        val port = usbSerialPort ?: run {
            lastWriteFailureReason = "USB serial port unavailable"
            return false
        }
        val lockTimeoutMs = resolveWriteLockTimeoutMs(data.size, preferNoResponse)
        val writeResult = withWriteMutexOrFail(
            lockTimeoutMs = lockTimeoutMs,
            timeoutReason = "USB write queue busy (timeout waiting for writer lock)"
        ) {
            withContext(Dispatchers.IO) {
                try {
                    val chunks = data.toList().chunked(USB_WRITE_CHUNK_SIZE_BYTES)
                    chunks.forEachIndexed { index, chunk ->
                        port.write(chunk.toByteArray(), USB_WRITE_TIMEOUT_MS.toInt())
                        if (index < chunks.lastIndex) {
                            delay(USB_WRITE_INTER_CHUNK_DELAY_MS)
                        }
                    }
                    lastWriteFailureReason = null
                    true
                } catch (t: Throwable) {
                    lastWriteFailureReason = "USB write failed: ${t.message ?: t::class.java.simpleName}"
                    false
                }
            }
        } ?: return false
        return writeResult
    }

    @SuppressLint("MissingPermission")
    private suspend fun sendDataOverBle(
        data: ByteArray,
        preferNoResponse: Boolean,
        ignoreOverflowBudget: Boolean
    ): Boolean {
        if (!hasBluetoothPermissions()) {
            lastWriteFailureReason = "Bluetooth permission missing"
            return false
        }

        val characteristic = serialCharacteristic ?: run {
            lastWriteFailureReason = "Serial TX characteristic unavailable"
            return false
        }
        if (!notificationsReady) {
            // Descriptor callbacks can be delayed on some stacks; allow a short settle window.
            repeat(NOTIFICATION_READY_WAIT_ATTEMPTS) {
                if (notificationsReady) return@repeat
                delay(NOTIFICATION_READY_POLL_MS)
            }
            if (!notificationsReady) {
                lastWriteFailureReason = "Notifications not ready"
                return false
            }
        }
        requestHighPriorityConnectionIfNeeded()

        val lockTimeoutMs = resolveWriteLockTimeoutMs(data.size, preferNoResponse)
        val writeAttempts = resolveBleWriteAttempts(data.size, preferNoResponse)
        val writeRetryDelayMs = resolveBleWriteRetryDelayMs(data.size, preferNoResponse)
        val writeAckTimeoutMs = resolveBleAckTimeoutMs(data.size, preferNoResponse)
        val writeNoResponseDelayMs = resolveBleNoResponseDelayMs(data.size, preferNoResponse)

        val writeResult = withWriteMutexOrFail(
            lockTimeoutMs = lockTimeoutMs,
            timeoutReason = "BLE write queue busy (timeout waiting for writer lock)"
        ) {
            withContext(Dispatchers.IO) {
                val payloadChunkSize = (negotiatedMtu - ATT_WRITE_OVERHEAD_BYTES)
                    .coerceIn(MIN_BLE_CHUNK_BYTES, MAX_SERIAL_CHAR_VALUE_BYTES)
                val chunks = data.toList().chunked(payloadChunkSize)
                val writeTypeCandidates = resolveWriteTypeCandidates(
                    characteristic = characteristic,
                    preferNoResponse = preferNoResponse
                )

                for (chunk in chunks) {
                    val chunkData = chunk.toByteArray()
                    if (!ignoreOverflowBudget && !waitForOverflowBudget(chunkData.size)) {
                        pendingWriteAck = null
                        lastWriteFailureReason = "Serial overflow budget timeout"
                        return@withContext false
                    }

                    var chunkWritten = false
                    writeTypeLoop@ for ((attemptIndex, writeType) in writeTypeCandidates.withIndex()) {
                        for (retryIndex in 1..writeAttempts) {
                            val gatt = bluetoothGatt
                            if (gatt == null || !gattLinkConnected || _connectionState.value !is ConnectionState.Connected) {
                                pendingWriteAck = null
                                lastWriteFailureReason = "BLE link not connected while writing"
                                return@withContext false
                            }
                            if (!isCurrentGatt(gatt)) {
                                pendingWriteAck = null
                                lastWriteFailureReason = "BLE link changed during write"
                                return@withContext false
                            }

                            val requiresAck = writeType == BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                            val ack = if (requiresAck) CompletableDeferred<Boolean>() else null
                            pendingWriteAck = ack

                            characteristic.value = chunkData
                            characteristic.writeType = writeType

                            val started = gatt.writeCharacteristic(characteristic)
                            if (!started) {
                                pendingWriteAck = null
                                lastWriteFailureReason = "Gatt rejected write " +
                                        "(type=$writeType, attempt=${attemptIndex + 1}, retry=$retryIndex)"
                                if (retryIndex < writeAttempts) {
                                    delay(writeRetryDelayMs * retryIndex)
                                }
                                continue
                            }

                            if (requiresAck && ack != null) {
                                val confirmed = withTimeoutOrNull(writeAckTimeoutMs) {
                                    ack.await()
                                } ?: false
                                pendingWriteAck = null
                                if (!confirmed) {
                                    lastWriteFailureReason = "Write ack timeout " +
                                            "(type=$writeType, attempt=${attemptIndex + 1}, retry=$retryIndex)"
                                    if (retryIndex < writeAttempts) {
                                        delay(writeRetryDelayMs)
                                        continue
                                    }
                                    break
                                }
                                markBleActivity()
                            } else {
                                pendingWriteAck = null
                                markBleActivity()
                                // WRITE_NO_RESPONSE does not guarantee onCharacteristicWrite callbacks.
                                delay(writeNoResponseDelayMs)
                            }

                            chunkWritten = true
                            break@writeTypeLoop
                        }
                    }

                    if (!chunkWritten) {
                        remainingSerialBufferBytes = null
                        if (lastWriteFailureReason == null) {
                            lastWriteFailureReason = "Unknown write failure"
                        }
                        return@withContext false
                    }
                }
                lastWriteFailureReason = null
                true
            }
        } ?: run {
            pendingWriteAck = null
            return false
        }
        return writeResult
    }

    private suspend fun <T> withWriteMutexOrFail(
        lockTimeoutMs: Long,
        timeoutReason: String,
        block: suspend () -> T
    ): T? {
        val lockAcquired = withTimeoutOrNull(lockTimeoutMs) {
            writeMutex.lock()
            true
        } ?: false
        if (!lockAcquired) {
            lastWriteFailureReason = timeoutReason
            return null
        }

        return try {
            block()
        } finally {
            writeMutex.unlock()
        }
    }

    private fun failPendingWriteAck() {
        pendingWriteAck?.let { ack ->
            if (!ack.isCompleted) {
                ack.complete(false)
            }
        }
        pendingWriteAck = null
    }

    private fun updateOverflowCapacityFromBytes(bytes: ByteArray) {
        if (bytes.size < OVERFLOW_VALUE_SIZE_BYTES) return
        val remaining = java.nio.ByteBuffer.wrap(bytes.copyOfRange(0, OVERFLOW_VALUE_SIZE_BYTES)).int
        remainingSerialBufferBytes = remaining.coerceAtLeast(0)
    }

    private suspend fun waitForOverflowBudget(requiredBytes: Int): Boolean {
        val overflowCharacteristic = serialOverflowCharacteristic ?: return true
        val deadline = System.currentTimeMillis() + OVERFLOW_WAIT_TIMEOUT_MS

        while (true) {
            val available = remainingSerialBufferBytes
            if (available == null) {
                // No telemetry yet: best effort write path.
                return true
            }
            if (available >= requiredBytes) {
                remainingSerialBufferBytes = (available - requiredBytes).coerceAtLeast(0)
                return true
            }
            if (System.currentTimeMillis() >= deadline) {
                return false
            }
            // Try to refresh once while waiting in case notifications are stale.
            refreshOverflowCapacity(overflowCharacteristic)
            delay(OVERFLOW_WAIT_POLL_MS)
        }
    }

    private fun completePendingOperation(data: ByteArray) {
        val operationId = pendingOperationId ?: return
        val deferred = pendingOperations[operationId] ?: return
        if (!deferred.isCompleted) {
            deferred.complete(data.copyOf())
        }
        pendingOperations.remove(operationId)
        if (pendingOperationId == operationId) {
            pendingOperationId = null
        }
    }

    private fun isCurrentGatt(gatt: BluetoothGatt): Boolean {
        return bluetoothGatt === gatt
    }

    @SuppressLint("MissingPermission")
    private fun scheduleAutoReconnectIfEligible(status: Int): Boolean {
        val reconnectableStatus = status == GATT_STATUS_CONN_TIMEOUT ||
                status == GATT_STATUS_CONN_TERMINATE_PEER_USER ||
                status == GATT_STATUS_GENERIC_ERROR
        if (!reconnectableStatus) return false
        if (reconnectAttemptCount >= MAX_TIMEOUT_RECONNECT_ATTEMPTS) return false
        if (!hasBluetoothPermissions()) return false
        if (bluetoothAdapter?.isEnabled != true) return false

        val address = lastRequestedDeviceAddress ?: return false
        val bluetoothDevice = lastRequestedBluetoothDevice
            ?: discoveredBluetoothDevices[address]
            ?: runCatching { bluetoothAdapter?.getRemoteDevice(address) }.getOrNull()
            ?: return false

        reconnectAttemptCount += 1
        val retryDelayMs =
            TIMEOUT_RECONNECT_DELAY_MS + ((reconnectAttemptCount - 1) * TIMEOUT_RECONNECT_BACKOFF_STEP_MS)
        serviceScope.launch {
            Log.w(
                TAG,
                "Scheduling reconnect attempt=$reconnectAttemptCount delayMs=$retryDelayMs " +
                        "status=${describeGattStatus(status)}"
            )
            delay(retryDelayMs)
            if (_connectionState.value !is ConnectionState.Connecting) {
                return@launch
            }
            bluetoothGatt?.let { existing ->
                runCatching { existing.disconnect() }
                runCatching { existing.close() }
                bluetoothGatt = null
            }
            val useAutoConnect = reconnectAttemptCount > 1
            Log.w(
                TAG,
                "Starting reconnect attempt=$reconnectAttemptCount autoConnect=$useAutoConnect " +
                        "address=${bluetoothDevice.address}"
            )
            bluetoothGatt = connectGattCompat(
                device = bluetoothDevice,
                autoConnect = useAutoConnect
            )
            if (bluetoothGatt == null) {
                _connectionState.value = ConnectionState.Error(
                    "Auto-reconnect could not start (${describeGattStatus(status)}). Retry manually."
                )
                updateNotification()
            }
        }
        return true
    }

    private fun describeGattStatus(status: Int): String {
        return when (status) {
            BluetoothGatt.GATT_SUCCESS -> "success"
            GATT_STATUS_CONN_TIMEOUT -> "conn_timeout (status=8)"
            GATT_STATUS_CONN_TERMINATE_PEER_USER -> "peer_terminated (status=19)"
            GATT_STATUS_CONN_TERMINATE_LOCAL_HOST -> "local_terminated (status=22)"
            GATT_STATUS_FAILURE -> "failure (status=257)"
            GATT_STATUS_GENERIC_ERROR -> "generic_error (status=133)"
            else -> "status=$status"
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectGattCompat(device: BluetoothDevice, autoConnect: Boolean): BluetoothGatt? {
        if (!hasBluetoothPermissions()) return null
        return device.connectGatt(
            this,
            autoConnect,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE
        )
    }

    private fun resolveSerialService(gatt: BluetoothGatt): BluetoothGattService? {
        // Bruce Custom BLE Service (primary on T-Embed)
        gatt.getService(BruceBleConstants.BRUCE_SERVICE_UUID)?.let { return it }
        // Nordic UART Service (fallback on T-Embed / ESP32)
        gatt.getService(BruceBleConstants.NORDIC_UART_SERVICE_UUID)?.let { return it }
        gatt.getService(FLIPPER_SERIAL_SERVICE_UUID)?.let { return it }

        val allServices = gatt.services.orEmpty()
        val candidateServices = allServices.filter { service ->
            service.uuid == FLIPPER_SERVICE_UUID ||
                    service.uuid == FLIPPER_SERVICE_UUID_BLACK ||
                    service.uuid == FLIPPER_SERVICE_UUID_TRANSPARENT ||
                    isFlipperFamilyService(service.uuid) ||
                    service.characteristics.orEmpty().any { characteristic ->
                        characteristic.uuid == FLIPPER_SERIAL_TX_UUID ||
                                characteristic.uuid == FLIPPER_SERIAL_RX_UUID
                    }
        }

        candidateServices.firstOrNull { service ->
            val characteristics = service.characteristics.orEmpty()
            val hasKnownTxRx = characteristics.any { it.uuid == FLIPPER_SERIAL_TX_UUID } &&
                    characteristics.any { it.uuid == FLIPPER_SERIAL_RX_UUID }
            val hasWrite = characteristics.any(::supportsWrite)
            val hasNotify = characteristics.any(::supportsNotifyOrIndicate)
            hasKnownTxRx && hasWrite && hasNotify
        }?.let { return it }

        candidateServices.firstOrNull { service ->
            val characteristics = service.characteristics.orEmpty()
            val hasWrite = characteristics.any(::supportsWrite)
            val hasNotify = characteristics.any(::supportsNotifyOrIndicate)
            hasWrite && hasNotify
        }?.let { return it }

        return null
    }

    private fun resolveWriteCharacteristic(service: BluetoothGattService): BluetoothGattCharacteristic? {
        // Bruce Custom Serial Char
        service.getCharacteristic(BruceBleConstants.BRUCE_SERIAL_CHAR_UUID)?.let {
            if (supportsWrite(it)) return it
        }
        // Nordic UART RX
        service.getCharacteristic(BruceBleConstants.NORDIC_UART_RX_CHAR_UUID)?.let {
            if (supportsWrite(it)) return it
        }

        val characteristics = service.characteristics.orEmpty()
        val preferredByUuid = listOf(FLIPPER_SERIAL_TX_UUID, FLIPPER_SERIAL_RX_UUID)
            .mapNotNull { uuid -> characteristics.firstOrNull { it.uuid == uuid } }
            .firstOrNull { supportsWrite(it) }
        if (preferredByUuid != null) return preferredByUuid

        return characteristics.firstOrNull { supportsWrite(it) }
    }

    private fun resolveNotifyCharacteristic(
        service: BluetoothGattService,
        writeCharacteristic: BluetoothGattCharacteristic?
    ): BluetoothGattCharacteristic? {
        // Bruce Custom Serial Char (handles both Notify and Write)
        service.getCharacteristic(BruceBleConstants.BRUCE_SERIAL_CHAR_UUID)?.let {
            if (supportsNotifyOrIndicate(it)) return it
        }
        // Nordic UART TX
        service.getCharacteristic(BruceBleConstants.NORDIC_UART_TX_CHAR_UUID)?.let {
            if (supportsNotifyOrIndicate(it)) return it
        }

        val characteristics = service.characteristics.orEmpty()
        val preferredByUuid = listOf(FLIPPER_SERIAL_RX_UUID, FLIPPER_SERIAL_TX_UUID)
            .mapNotNull { uuid -> characteristics.firstOrNull { it.uuid == uuid } }
            .firstOrNull { supportsNotifyOrIndicate(it) }
        if (preferredByUuid != null) return preferredByUuid

        return characteristics.firstOrNull { it !== writeCharacteristic && supportsNotifyOrIndicate(it) }
            ?: characteristics.firstOrNull { supportsNotifyOrIndicate(it) }
    }

    private fun supportsWrite(characteristic: BluetoothGattCharacteristic): Boolean {
        val props = characteristic.properties
        return props and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 ||
                props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
    }

    private fun resolveWriteTypeCandidates(
        characteristic: BluetoothGattCharacteristic,
        preferNoResponse: Boolean = false
    ): List<Int> {
        val props = characteristic.properties
        val supportsWrite = props and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        val supportsNoResponse = props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        return when {
            supportsWrite && supportsNoResponse && preferNoResponse -> listOf(
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            )
            supportsWrite && supportsNoResponse -> listOf(
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            )
            supportsWrite -> listOf(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
            supportsNoResponse -> listOf(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
            else -> listOf(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
        }
    }

    fun consumeLastWriteFailureReason(): String? {
        val reason = lastWriteFailureReason
        lastWriteFailureReason = null
        return reason
    }

    private fun supportsNotifyOrIndicate(characteristic: BluetoothGattCharacteristic): Boolean {
        val props = characteristic.properties
        return props and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 ||
                props and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
    }

    private fun supportsNotification(characteristic: BluetoothGattCharacteristic): Boolean {
        return characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0
    }

    private fun supportsIndication(characteristic: BluetoothGattCharacteristic): Boolean {
        val props = characteristic.properties
        return props and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0
    }

    private fun shouldHandleIncomingCharacteristic(characteristic: BluetoothGattCharacteristic): Boolean {
        if (characteristic.uuid == serialRxCharacteristic?.uuid) return true
        val serviceMatch = characteristic.service?.uuid == serialServiceUuid
                || characteristic.service?.uuid == FLIPPER_SERIAL_SERVICE_UUID
        return serviceMatch && supportsNotifyOrIndicate(characteristic)
    }

    private fun finalizeConnectedState(device: BaiDevice) {
        pendingConnectionName = null
        pendingConnectedDevice = null
        activeTransport = CommandTransport.BLE
        markBleActivity()
        normalizeBleAddress(device.address)?.let { normalized ->
            if (confirmedFlipperAddresses.add(normalized)) {
                persistConfirmedFlipperAddress(normalized)
            }
        }
        _connectedDevice.value = device
        _connectionState.value = ConnectionState.Connected(device.name)
        bruceTransportMultiplexer.updateActiveTransport()
        updateNotification()
        startBleKeepalive()

        // Enable overflow control but do NOT auto-probe the automation channel on connect.
        // The CLI/RPC probe is expensive and should only run when the user explicitly
        // requests diagnostics or when a command actually needs the automation channel.
        serviceScope.launch {
            enableOverflowControl()
        }
    }

    @SuppressLint("MissingPermission")
    private fun enableOverflowControl() {
        val gatt = bluetoothGatt ?: return
        val overflowCharacteristic = serialOverflowCharacteristic ?: return
        if (!hasBluetoothPermissions()) return

        gatt.setCharacteristicNotification(overflowCharacteristic, true)
        val descriptor = overflowCharacteristic.getDescriptor(CLIENT_CHARACTERISTIC_CONFIG)
        if (descriptor != null && supportsNotifyOrIndicate(overflowCharacteristic)) {
            descriptor.value = if (supportsNotification(overflowCharacteristic)) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            }
            gatt.writeDescriptor(descriptor)
        }
        refreshOverflowCapacity(overflowCharacteristic)
    }

    @SuppressLint("MissingPermission")
    private fun refreshOverflowCapacity(overflowCharacteristic: BluetoothGattCharacteristic) {
        if (!hasBluetoothPermissions()) return
        bluetoothGatt?.readCharacteristic(overflowCharacteristic)
    }

    private val asyncSerialLineBuffer = StringBuilder()
    private val recentAsyncSerialLines = ArrayDeque<String>()
    @Volatile
    private var latestAsyncWifiScanJson: String? = null

    fun clearAsyncWifiScanJson() {
        synchronized(asyncSerialLineBuffer) {
            asyncSerialLineBuffer.setLength(0)
            recentAsyncSerialLines.clear()
            latestAsyncWifiScanJson = null
        }
    }

    fun consumeAsyncWifiScanJson(): String? {
        synchronized(asyncSerialLineBuffer) {
            val result = latestAsyncWifiScanJson
            latestAsyncWifiScanJson = null
            return result
        }
    }

    fun getRecentAsyncSerialTail(): String {
        synchronized(asyncSerialLineBuffer) {
            return recentAsyncSerialLines.joinToString(" | ").takeLast(180)
        }
    }

    private fun captureAsyncWifiScanFrames(data: ByteArray) {
        val chunk = String(data, Charsets.UTF_8)
        synchronized(asyncSerialLineBuffer) {
            asyncSerialLineBuffer.append(chunk)
            // Keep rolling buffer bounded if no newline arrives
            if (asyncSerialLineBuffer.length > 32_768) {
                asyncSerialLineBuffer.delete(0, asyncSerialLineBuffer.length - 16_384)
            }
            while (true) {
                val nl = asyncSerialLineBuffer.indexOf("\n")
                if (nl < 0) break
                val line = asyncSerialLineBuffer.substring(0, nl).trimEnd('\r')
                asyncSerialLineBuffer.delete(0, nl + 1)
                val trimmedLine = line.trim()
                if (trimmedLine.isNotEmpty() && !trimmedLine.startsWith("COMMAND:") && trimmedLine != "#") {
                    recentAsyncSerialLines.addLast(trimmedLine.take(120))
                    if (recentAsyncSerialLines.size > 12) {
                        recentAsyncSerialLines.removeFirst()
                    }
                }
                val markerIdx = line.indexOf("BAI_WIFI_JSON:")
                if (markerIdx >= 0) {
                    val payload = line.substring(markerIdx + "BAI_WIFI_JSON:".length).trim()
                    if (payload.startsWith("[") && payload.endsWith("]")) {
                        latestAsyncWifiScanJson = payload
                    }
                }
            }
        }
    }

    private fun handleIncomingCliData(data: ByteArray) {
        captureAsyncWifiScanFrames(data)
        synchronized(cliBuffer) {
            val deferred = pendingCliDeferred ?: return
            cliBuffer.write(data)
            val text = cliBuffer.toString(Charsets.UTF_8.name())
            val normalized = text.trimEnd(' ')
            val strippedEcho = normalized
                .replace("\r", "")
                .replace("\n", "")
                .trim()
                .removePrefix("bruce>")
                .removePrefix(">:")
                .removePrefix(">")
                .removePrefix("#")
                .trim()

            val activeCmd = activeCliCommand.orEmpty()
            val isOnlyEcho = strippedEcho.isEmpty() || (
                activeCmd.isNotBlank() && strippedEcho == activeCmd
            )

            // Do not complete if buffer only contains initial prompt or echo of the command
            if (!isOnlyEcho) {
                val isSerialBufferPrompt = (
                    activeCmd.startsWith("storage write -filepath", ignoreCase = true) ||
                        activeCmd.startsWith("js run_from_buffer", ignoreCase = true)
                    ) && text.contains("Reading input data from serial buffer", ignoreCase = true)
                if (isSerialBufferPrompt ||
                    text.contains(BruceBleConstants.DELIMITER_OK) ||
                    text.contains(BruceBleConstants.DELIMITER_ERR) ||
                    text.contains(BruceBleConstants.DELIMITER_STUDIO_OK) ||
                    text.contains(BruceBleConstants.DELIMITER_STUDIO_ERR) ||
                    text.endsWith(BruceBleConstants.PROMPT_SUFFIX) ||
                    normalized.endsWith("\n>") ||
                    normalized.endsWith("bruce>") ||
                    normalized.endsWith(">: ") ||
                    normalized.endsWith("\n#") ||
                    normalized.endsWith("\r#") ||
                    normalized == "#"
                ) {
                    cliIdleJob?.cancel()
                    cliIdleJob = null
                    if (!deferred.isCompleted) {
                        deferred.complete(text.trim())
                    }
                    return
                }
            }

            // If it's just the echo or empty, do not schedule an idle timeout completion yet;
            // wait for actual output or prompt to arrive.
            if (isOnlyEcho || normalized.isBlank()) {
                return
            }

            cliIdleJob?.cancel()
            val isScanOrLongOp = activeCmd.contains("scan", ignoreCase = true) ||
                activeCmd.contains("wifi", ignoreCase = true) ||
                activeCmd.contains("sniff", ignoreCase = true)
            val looksLikeStatusOnly = isScanOrLongOp &&
                !text.contains(":") && !text.contains("{") && !text.contains("[")
            val idleDelayMs = when {
                looksLikeStatusOnly -> 5000L
                isScanOrLongOp -> 2000L
                else -> 1200L
            }

            cliIdleJob = serviceScope.launch {
                delay(idleDelayMs)
                synchronized(cliBuffer) {
                    val def = pendingCliDeferred
                    if (def != null && !def.isCompleted) {
                        def.complete(cliBuffer.toString(Charsets.UTF_8.name()).trim())
                    }
                }
            }
        }
    }

    /**
     * Send a CLI command string to the Flipper.
     * Uses the protocol layer for CLI transport and compatibility mapping.
     * Supports Flipper CLI commands like: subghz, ir, nfc, ble_spam, etc.
     */
    suspend fun sendCommand(command: String): Boolean {
        return sendCommandWithOutput(command).isSuccess
    }

    /**
     * Send a CLI command and return raw output when available.
     * Use this when callers need actionable error text instead of a boolean.
     */
    suspend fun sendCommandWithOutput(command: String, timeoutMs: Long = 8000L): Result<String> {
        return cliMutex.withLock {
            val deferred = CompletableDeferred<String>()
            synchronized(cliBuffer) {
                cliBuffer.reset()
                activeCliCommand = command.trim()
                pendingCliDeferred = deferred
            }

            val formattedCmd = if (!command.endsWith("\r\n")) "${command.trimEnd()}\r\n" else command
            val success = sendData(formattedCmd.toByteArray(Charsets.UTF_8))
            if (!success) {
                synchronized(cliBuffer) {
                    activeCliCommand = null
                    pendingCliDeferred = null
                    cliIdleJob?.cancel()
                    cliIdleJob = null
                }
                return@withLock Result.failure(IllegalStateException(lastWriteFailureReason ?: "Command write failed"))
            }

            try {
                val output = withTimeoutOrNull(timeoutMs) {
                    deferred.await()
                }
                synchronized(cliBuffer) {
                    activeCliCommand = null
                    pendingCliDeferred = null
                    cliIdleJob?.cancel()
                    cliIdleJob = null
                    if (output != null && output.isNotBlank()) {
                        Result.success(output)
                    } else {
                        val collected = cliBuffer.toString(Charsets.UTF_8.name()).trim()
                        if (collected.isNotEmpty()) {
                            Result.success(collected)
                        } else {
                            Result.success("OK")
                        }
                    }
                }
            } catch (e: Exception) {
                synchronized(cliBuffer) {
                    activeCliCommand = null
                    pendingCliDeferred = null
                    cliIdleJob?.cancel()
                    cliIdleJob = null
                }
                Result.failure(e)
            }
        }
    }

    /**
     * Execute CLI command directly for Bruce / T-Embed.
     */
    suspend fun executeCliCommand(command: String, timeoutMs: Long = 8000L): Result<String> {
        return sendCommandWithOutput(command, timeoutMs)
    }

    /**
     * Write file content over Bruce storage CLI, chunking large/multi-line payloads cleanly
     * so newlines never inject premature CLI commands over serial BLE/USB.
     */
    suspend fun writeStorageFile(path: String, content: ByteArray): Result<Unit> {
        val validPath = runCatching { BruceProtocol.validateStoragePath(path) }
            .getOrElse { return Result.failure(it) }
        val cliPath = if (validPath.startsWith("/sdcard/")) validPath.removePrefix("/sdcard") else validPath
        val hasBinaryControl = content.any { byte ->
            val unsigned = byte.toInt() and 0xFF
            unsigned < 0x20 && unsigned != 0x09 && unsigned != 0x0A && unsigned != 0x0D
        }
        if (hasBinaryControl) {
            return Result.failure(
                UnsupportedOperationException(
                    "Binary file upload requires Bruce Wi-Fi HTTP/WebSocket transport."
                )
            )
        }

        // Bruce v1.16.1+ serial storage write protocol:
        // `storage write -filepath <path> -size <bytes>` -> "Reading input data..." -> raw bytes -> "File written: ..."
        val sizedWriteResult = writeStorageFileWithSizeProtocol(cliPath, content)
        if (sizedWriteResult.isFailure) {
            return Result.failure(sizedWriteResult.exceptionOrNull()!!)
        }
        if (sizedWriteResult.getOrDefault(false)) {
            return Result.success(Unit)
        }

        val escapedText = String(content, Charsets.UTF_8)
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\t", "\\t")
            .replace("\n", "\\n")

        if (escapedText.isEmpty()) {
            return sendCommandWithOutput("storage write \"$cliPath\" ").map { Unit }
        }

        val chunks = escapedText.chunked(SERIAL_WRITE_CHUNK_CHARS)
        chunks.forEachIndexed { index, chunk ->
            val op = if (index == 0) "storage write" else "storage append"
            val result = sendCommandWithOutput("$op \"$cliPath\" $chunk")
            if (result.isFailure) {
                return Result.failure(
                    result.exceptionOrNull()
                        ?: IllegalStateException("Chunked $op failed at chunk ${index + 1}/${chunks.size}")
                )
            }
            val body = result.getOrDefault("").trim()
            val lower = body.lowercase()
            if (lower.contains("failed") ||
                lower.contains("error") ||
                lower.contains("unknown command") ||
                lower.contains("command not found") ||
                lower.contains("invalid")
            ) {
                return Result.failure(
                    IllegalStateException("Storage write rejected ($op): ${body.take(100)}")
                )
            }
        }
        return Result.success(Unit)
    }

    /**
     * Attempts Bruce v1.16.1+ `storage write -filepath <path> -size <N>` raw streaming upload.
     * Bruce's `_readFileFromSerial()` reads LF-delimited lines until a line equals `EOF`.
     * Returns Result.success(true) when written, Result.success(false) if firmware uses legacy syntax.
     */
    private suspend fun writeStorageFileWithSizeProtocol(cliPath: String, content: ByteArray): Result<Boolean> {
        val normalizedText = String(content, Charsets.UTF_8)
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .let { if (it.isEmpty() || it.endsWith("\n")) it else "$it\n" }
        val normalizedBytes = normalizedText.toByteArray(Charsets.UTF_8)
        val headerCmd = "storage write -filepath $cliPath -size ${normalizedBytes.size + 16}"
        return sendSerialBufferCommand(headerCmd, normalizedText, "storage write payload", 8000L).map { reply ->
            val lower = reply.lowercase()
            if (lower.contains("error") || lower.contains("failed")) {
                throw IllegalStateException("Storage write failed: ${reply.take(100)}")
            }
            true
        }.recoverCatching { err ->
            if (err is UnsupportedOperationException) false else throw err
        }
    }

    /**
     * Execute a Bruce JavaScript snippet directly in RAM via `js run_from_buffer <size>`.
     * Avoids needing to write a temporary `.js` file to SD/LittleFS before launching.
     */
    suspend fun runJsFromBuffer(script: String): Result<String> {
        val normalizedText = script
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .let { if (it.isEmpty() || it.endsWith("\n")) it else "$it\n" }
        val normalizedBytes = normalizedText.toByteArray(Charsets.UTF_8)
        val headerCmd = "js run_from_buffer ${normalizedBytes.size + 16}"
        return sendSerialBufferCommand(headerCmd, normalizedText, "js run_from_buffer payload", 8000L)
    }

    /**
     * Shared handler for Bruce `_readFileFromSerial()` commands (`storage write -filepath ... -size ...`
     * and `js run_from_buffer <size>`). Sends the header, waits for the "Reading input data..." prompt,
     * streams LF-normalized lines terminated by `EOF\n`, and awaits the final CLI response.
     * Throws UnsupportedOperationException when the firmware rejects the command as unsupported.
     */
    private suspend fun sendSerialBufferCommand(
        headerCmd: String,
        normalizedText: String,
        payloadLabel: String,
        completionTimeoutMs: Long
    ): Result<String> {
        return cliMutex.withLock {
            val headerDeferred = CompletableDeferred<String>()
            synchronized(cliBuffer) {
                cliBuffer.reset()
                activeCliCommand = headerCmd
                pendingCliDeferred = headerDeferred
            }

            val headerSent = sendData("$headerCmd\n".toByteArray(Charsets.UTF_8))
            if (!headerSent) {
                synchronized(cliBuffer) {
                    activeCliCommand = null
                    pendingCliDeferred = null
                    cliIdleJob?.cancel()
                    cliIdleJob = null
                }
                return@withLock Result.failure(IllegalStateException(lastWriteFailureReason ?: "Command write failed"))
            }

            val headerReply = try {
                withTimeoutOrNull(2500L) { headerDeferred.await() }
                    ?: synchronized(cliBuffer) { cliBuffer.toString(Charsets.UTF_8.name()).trim() }
            } finally {
                synchronized(cliBuffer) {
                    activeCliCommand = null
                    pendingCliDeferred = null
                    cliIdleJob?.cancel()
                    cliIdleJob = null
                }
            }

            val lowerHeader = headerReply.lowercase()
            if (!lowerHeader.contains("reading input data")) {
                if (lowerHeader.contains("unknown argument") ||
                    lowerHeader.contains("command not found") ||
                    lowerHeader.contains("unknown command") ||
                    lowerHeader.contains("could not open file") ||
                    lowerHeader.contains("invalid")
                ) {
                    return@withLock Result.failure(
                        UnsupportedOperationException("Unsupported serial buffer command: ${headerReply.take(100)}")
                    )
                }
                return@withLock Result.failure(
                    IllegalStateException("Unexpected serial buffer response: ${headerReply.take(100)}")
                )
            }

            val writeDeferred = CompletableDeferred<String>()
            synchronized(cliBuffer) {
                cliBuffer.reset()
                activeCliCommand = payloadLabel
                pendingCliDeferred = writeDeferred
            }

            // Bruce's _readFileFromSerial() breaks immediately on an exact "EOF" line (LF-only, no CR).
            val payload = "${normalizedText}EOF\n".toByteArray(Charsets.UTF_8)
            var offset = 0
            while (offset < payload.size) {
                val end = minOf(offset + 200, payload.size)
                val chunk = payload.copyOfRange(offset, end)
                if (!sendData(chunk)) {
                    synchronized(cliBuffer) {
                        activeCliCommand = null
                        pendingCliDeferred = null
                        cliIdleJob?.cancel()
                        cliIdleJob = null
                    }
                    return@withLock Result.failure(IllegalStateException(lastWriteFailureReason ?: "Payload write failed"))
                }
                offset = end
                if (offset < payload.size) delay(15L)
            }

            val writeReply = try {
                withTimeoutOrNull(completionTimeoutMs) { writeDeferred.await() }
                    ?: synchronized(cliBuffer) { cliBuffer.toString(Charsets.UTF_8.name()).trim() }
            } finally {
                synchronized(cliBuffer) {
                    activeCliCommand = null
                    pendingCliDeferred = null
                    cliIdleJob?.cancel()
                    cliIdleJob = null
                }
            }

            Result.success(writeReply)
        }
    }

    /**
     * Read file content over Bruce storage CLI.
     */
    suspend fun readStorageFile(path: String): Result<ByteArray> {
        val validPath = runCatching { BruceProtocol.validateStoragePath(path) }
            .getOrElse { return Result.failure(it) }
        val cliPath = if (validPath.startsWith("/sdcard/")) validPath.removePrefix("/sdcard") else validPath
        val primary = sendCommandWithOutput("storage read $cliPath")
        val primaryBody = primary.getOrNull()?.trim().orEmpty()
        val strippedPrimary = primaryBody.lines()
            .filterNot { it.trim().startsWith("COMMAND:", ignoreCase = true) || it.trim() == "#" }
            .joinToString("\n")
            .trim()
        if (primary.isSuccess && strippedPrimary.isNotBlank() &&
            !strippedPrimary.contains("does not exist", ignoreCase = true)
        ) {
            return Result.success(strippedPrimary.toByteArray(Charsets.UTF_8))
        }
        if (cliPath != validPath) {
            val fallback = sendCommandWithOutput("storage read $validPath")
            if (fallback.isSuccess) {
                val strippedFallback = fallback.getOrDefault("").lines()
                    .filterNot { it.trim().startsWith("COMMAND:", ignoreCase = true) || it.trim() == "#" }
                    .joinToString("\n")
                    .trim()
                return Result.success(strippedFallback.toByteArray(Charsets.UTF_8))
            }
        }
        return primary.map { strippedPrimary.toByteArray(Charsets.UTF_8) }
    }

    private fun handleWidgetSignalExecution(signalId: String?, signalType: String?) {
        val rawId = signalId?.trim().orEmpty()
        if (rawId.isEmpty()) return
        val type = signalType?.trim()?.lowercase().orEmpty()
        serviceScope.launch {
            val result = executeWidgetSignal(rawId, type)
            result.onFailure { error ->
                Log.w(TAG, "Widget signal execution failed for $rawId ($type): ${error.message}")
            }
        }
    }

    private suspend fun executeWidgetSignal(signalId: String, type: String): Result<String> {
        if (signalId.startsWith("/")) {
            return when (type) {
                "subghz", "sub-ghz", "sub" -> bruceProtocol.transmitSubGhz(signalId)
                "infrared", "ir" -> bruceProtocol.transmitInfrared(signalId)
                "nfc" -> bruceProtocol.emulateNfc(signalId)
                "rfid", "lfrfid" -> bruceProtocol.emulateRfid(signalId)
                "ibutton" -> bruceProtocol.emulateIButton(signalId)
                "badusb" -> bruceProtocol.executeBadUsb(signalId)
                else -> when {
                    signalId.endsWith(".sub", ignoreCase = true) -> bruceProtocol.transmitSubGhz(signalId)
                    signalId.endsWith(".ir", ignoreCase = true) -> bruceProtocol.transmitInfrared(signalId)
                    signalId.endsWith(".nfc", ignoreCase = true) -> bruceProtocol.emulateNfc(signalId)
                    signalId.endsWith(".rfid", ignoreCase = true) -> bruceProtocol.emulateRfid(signalId)
                    signalId.endsWith(".ibtn", ignoreCase = true) -> bruceProtocol.emulateIButton(signalId)
                    signalId.endsWith(".txt", ignoreCase = true) -> bruceProtocol.executeBadUsb(signalId)
                    else -> Result.failure(IllegalArgumentException("Unsupported widget signal type: $type"))
                }
            }
        }

        return when (signalId) {
            "subghz_garage", "subghz_gate", "subghz_car" ->
                bruceProtocol.transmitSubGhz("/sdcard/subghz/${signalId.removePrefix("subghz_")}.sub")
            "ir_tv_power" -> bruceProtocol.transmitInfrared("/sdcard/infrared/tv.ir", "Power")
            "ir_tv_mute" -> bruceProtocol.transmitInfrared("/sdcard/infrared/tv.ir", "Mute")
            "ir_ac_toggle" -> bruceProtocol.transmitInfrared("/sdcard/infrared/ac.ir", "Power")
            "nfc_badge" -> bruceProtocol.emulateNfc("/sdcard/nfc/badge.nfc")
            "rfid_fob" -> bruceProtocol.emulateRfid("/sdcard/rfid/fob.rfid")
            "ble_airpods" -> bruceProtocol.executeCommand(BruceProtocol.buildBleSpamCommand("apple_airpods"))
            "wifi_scan" -> bruceProtocol.scanWiFi().map { "Scanned ${it.size} Wi-Fi networks" }
            else -> bruceProtocol.executeCommand(BruceProtocol.buildBleSpamCommand(signalId))
        }
    }

    /**
     * Send a raw CLI command without protocol framing.
     * Use this for direct serial console interaction.
     */
    suspend fun sendRawCliCommand(command: String): Boolean {
        val formatted = if (!command.endsWith("\r\n")) "${command.trimEnd()}\r\n" else command
        return sendData(formatted.toByteArray(Charsets.UTF_8))
    }

    suspend fun probeCliCapability(force: Boolean = false): CliCapabilityStatus {
        return _cliCapabilityStatus.value
    }

    fun isCommandTransportConnected(): Boolean {
        return isUsbCommandTransportConnected() || isBleCommandTransportConnected()
    }

    private fun isBleCommandTransportConnected(): Boolean {
        return activeTransport == CommandTransport.BLE &&
                gattLinkConnected &&
                bluetoothGatt != null &&
                serialCharacteristic != null &&
                serialRxCharacteristic != null &&
                notificationsReady &&
                _connectionState.value is ConnectionState.Connected
    }

    internal fun isUsbCommandTransportConnected(): Boolean {
        return activeTransport == CommandTransport.USB &&
                usbSerialPort != null &&
                usbDeviceConnection != null &&
                usbReadJob?.isActive == true &&
                _connectionState.value is ConnectionState.Connected
    }

    suspend fun awaitCommandTransportReady(
        timeoutMs: Long = COMMAND_TRANSPORT_READY_TIMEOUT_MS
    ): Boolean {
        if (isCommandTransportConnected()) return true
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isCommandTransportConnected()) return true
            delay(COMMAND_TRANSPORT_READY_POLL_MS)
        }
        return isCommandTransportConnected()
    }

    suspend fun runConnectionDiagnostics(): ConnectionDiagnosticsReport {
        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val checks = mutableListOf<ConnectionCheckResult>()

            suspend fun runCheck(
                name: String,
                block: suspend () -> Pair<ConnectionCheckLevel, String>
            ) {
                val checkStartedAt = System.currentTimeMillis()
                val result = try {
                    val (level, detail) = block()
                    ConnectionCheckResult(
                        name = name,
                        level = level,
                        detail = detail,
                        elapsedMs = System.currentTimeMillis() - checkStartedAt
                    )
                } catch (t: Throwable) {
                    ConnectionCheckResult(
                        name = name,
                        level = ConnectionCheckLevel.FAIL,
                        detail = t.message?.take(180) ?: "Unexpected exception",
                        elapsedMs = System.currentTimeMillis() - checkStartedAt
                    )
                }
                checks += result
            }

            runCheck("Command Transport") {
                val connected = connectionState.value is ConnectionState.Connected
                val transportConnected = isCommandTransportConnected()
                val activeMode = activeTransport
                val writeUuid = serialCharacteristic?.uuid
                val notifyUuid = serialRxCharacteristic?.uuid
                when {
                    transportConnected && activeMode == CommandTransport.USB -> {
                        val usbDevice = connectedUsbDevice
                        val usbName = usbDevice?.let { resolveUsbDeviceName(it) } ?: "USB"
                        val baud = currentUsbBaudRate?.toString() ?: "default"
                        ConnectionCheckLevel.PASS to "Connected over USB: $usbName (baud=$baud)"
                    }
                    transportConnected -> ConnectionCheckLevel.PASS to
                            "Connected. mtu=$negotiatedMtu tx=$writeUuid rx=$notifyUuid"
                    writeUuid == null || notifyUuid == null ->
                        ConnectionCheckLevel.FAIL to "BLE serial characteristics are unavailable."
                    gattLinkConnected ->
                        ConnectionCheckLevel.WARN to "BLE GATT link is up, but command transport is not ready yet."
                    !notificationsReady ->
                        ConnectionCheckLevel.WARN to "Connected over BLE, but notifications are not fully ready yet."
                    !connected ->
                        ConnectionCheckLevel.FAIL to "Service is not in connected state."
                    else ->
                        ConnectionCheckLevel.WARN to "Transport not ready despite connected state."
                }
            }

            runCheck("USB Host") {
                val manager = usbManager
                if (manager == null) {
                    return@runCheck ConnectionCheckLevel.FAIL to "USB host manager unavailable."
                }
                val attached = manager.deviceList.values.toList()
                if (attached.isEmpty()) {
                    return@runCheck ConnectionCheckLevel.WARN to "No USB devices attached."
                }
                val summary = describeUsbDeviceList(attached)
                if (activeTransport == CommandTransport.USB && isUsbCommandTransportConnected()) {
                    ConnectionCheckLevel.PASS to "Active USB transport. Attached: $summary"
                } else {
                    ConnectionCheckLevel.WARN to "USB devices detected but not active transport. Attached: $summary"
                }
            }

            runCheck("CLI Capability Probe") {
                if (isCommandTransportConnected() || bruceTransportMultiplexer.hasAnyTransport()) {
                    ConnectionCheckLevel.PASS to "LilyGO T-Embed Bruce CLI responsive over ${bruceTransportMultiplexer.activeTransport.value}."
                } else {
                    ConnectionCheckLevel.FAIL to "No active transport connection."
                }
            }

            runCheck("Bruce Transport Multiplexer") {
                val active = bruceTransportMultiplexer.activeTransport.value
                val wifiConnected = bruceTransportMultiplexer.wifiConnectionState.value is WifiConnectionState.Connected
                val bleConnected = isCommandTransportConnected()
                val detail = "Mode=$active | BLE=$bleConnected | Wi-Fi=$wifiConnected"
                if (active != ActiveTransport.NONE) {
                    ConnectionCheckLevel.PASS to detail
                } else {
                    ConnectionCheckLevel.FAIL to detail
                }
            }

            runCheck("CLI Echo (version)") {
                val versionResult = sendCommandWithOutput("version")
                if (versionResult.isSuccess) {
                    ConnectionCheckLevel.PASS to "Command dispatched over transport"
                } else {
                    ConnectionCheckLevel.FAIL to (versionResult.exceptionOrNull()?.message ?: "CLI dispatch failed")
                }
            }

            runCheck("Storage Probe") {
                val storageResult = sendCommandWithOutput("storage info")
                if (storageResult.isSuccess) {
                    ConnectionCheckLevel.PASS to "Storage command active (/sdcard/)"
                } else {
                    ConnectionCheckLevel.WARN to (storageResult.exceptionOrNull()?.message ?: "Storage probe failed")
                }
            }

            runCheck("Filesystem Listing") {
                val listResult = sendCommandWithOutput("storage list /sdcard")
                if (listResult.isSuccess) {
                    ConnectionCheckLevel.PASS to "Root filesystem listing responsive (/sdcard)"
                } else {
                    ConnectionCheckLevel.WARN to (listResult.exceptionOrNull()?.message ?: "Filesystem listing failed")
                }
            }

            ConnectionDiagnosticsReport(
                startedAtMs = startedAt,
                completedAtMs = System.currentTimeMillis(),
                checks = checks.toList()
            )
        }
    }

    private fun shouldUseCliDiagnosticFallback(message: String): Boolean {
        val normalized = message.lowercase(Locale.US)
        return normalized.contains("non-protocol response") ||
                normalized.contains("invalid protocol frame") ||
                normalized.contains("no rpc response") ||
                normalized.contains("rpc transport is unavailable") ||
                normalized.contains("rpc transport unavailable") ||
                normalized.contains("rpc ping did not respond") ||
                normalized.contains("timed out")
    }

    private fun summarizeCliLine(rawOutput: String?): String {
        return rawOutput.orEmpty()
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { line ->
                line.isNotBlank() &&
                        !line.startsWith(">") &&
                        !line.startsWith("storage>")
            }
            ?.take(160)
            .orEmpty()
    }

    private fun estimateCliListingEntries(rawOutput: String): Int {
        return rawOutput.lineSequence()
            .map { it.trim() }
            .filter { line ->
                line.isNotBlank() &&
                        !line.startsWith(">") &&
                        !line.startsWith("storage>") &&
                        !line.startsWith("usage", ignoreCase = true) &&
                        !line.startsWith("error", ignoreCase = true)
            }
            .count()
    }

    @SuppressLint("MissingPermission")
    suspend fun restartSerialRpc(): Boolean {
        val resetCharacteristic = serialResetCharacteristic ?: return false
        val gatt = bluetoothGatt ?: return false
        if (!hasBluetoothPermissions()) return false

        return writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val ack = CompletableDeferred<Boolean>()
                pendingWriteAck = ack
                resetCharacteristic.value = byteArrayOf(0)
                resetCharacteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                val started = gatt.writeCharacteristic(resetCharacteristic)
                if (!started) {
                    pendingWriteAck = null
                    return@withContext false
                }
                val confirmed = withTimeoutOrNull(WRITE_ACK_TIMEOUT_MS) { ack.await() } ?: false
                pendingWriteAck = null
                confirmed
            }
        }
    }

    /**
     * Send raw data and wait for response
     */
    suspend fun sendRawData(data: ByteArray): Result<ByteArray> {
        return rawOperationMutex.withLock {
            if (pendingOperationId != null) {
                return@withLock Result.failure(Exception("Raw operation already in progress"))
            }

            val responseDeferred = CompletableDeferred<ByteArray>()
            val operationId = java.util.UUID.randomUUID().toString()
            pendingOperations[operationId] = responseDeferred
            pendingOperationId = operationId

            try {
                if (!sendData(data)) {
                    return@withLock Result.failure(Exception("Failed to send data"))
                }

                val response = withTimeoutOrNull(5000L) {
                    responseDeferred.await()
                }

                if (response != null) {
                    Result.success(response)
                } else {
                    Result.failure(Exception("Response timeout"))
                }
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                pendingOperations.remove(operationId)
                if (pendingOperationId == operationId) {
                    pendingOperationId = null
                }
            }
        }
    }

    private fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED &&
                    ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADMIN) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun resolveScanDeviceName(result: ScanResult): String {
        return result.scanRecord?.deviceName?.takeIf { it.isNotBlank() }
            ?: getDeviceNameSafely(result.device)
            ?: "$BLE_DEVICE_PREFIX ${result.device.address.takeLast(5)}"
    }

    private fun getDeviceNameSafely(device: BluetoothDevice): String? {
        if (!hasBluetoothPermissions()) return null
        return try {
            device.name?.takeIf { it.isNotBlank() }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun resolveConnectedDeviceName(address: String, deviceName: String?): String {
        return deviceName?.takeIf { it.isNotBlank() }
            ?: discoveredDeviceNames[address]
            ?: pendingConnectionName
            ?: DEFAULT_FLIPPER_NAME
    }

    @SuppressLint("MissingPermission")
    private fun seedBondedFlippersIntoDiscoveredList() {
        if (!hasBluetoothPermissions()) return
        val adapter = bluetoothAdapter ?: return
        val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
        if (bonded.isEmpty()) return

        val seeded = _discoveredDevices.value.toMutableList()
        bonded.forEach { bondedDevice ->
            val address = bondedDevice.address ?: return@forEach
            val normalizedAddress = normalizeBleAddress(address)
            val name = getDeviceNameSafely(bondedDevice).orEmpty()
            val addressMatch = hasKnownFlipperAddressPrefix(address)
            val nameMatch = isLikelyFlipperName(name)
            val wasConfirmedEarlier = normalizedAddress?.let { confirmedFlipperAddresses.contains(it) } == true
            if (!addressMatch && !nameMatch && !wasConfirmedEarlier) return@forEach

            discoveredBluetoothDevices[address] = bondedDevice
            if (name.isNotBlank() && !isPlaceholderName(name)) {
                discoveredDeviceNames[address] = name
            }
            if (addressMatch || wasConfirmedEarlier) {
                normalizedAddress?.let { confirmedFlipperAddresses.add(it) }
            }

            val existingIndex = seeded.indexOfFirst { it.address == address }
            val seededDevice = BaiDevice(
                address = address,
                name = if (name.isNotBlank()) name else DEFAULT_FLIPPER_NAME,
                rssi = Int.MIN_VALUE,
                isConfirmedDevice = addressMatch || wasConfirmedEarlier
            )
            if (existingIndex >= 0) {
                val existing = seeded[existingIndex]
                val resolvedName = if (isPlaceholderName(existing.name) && name.isNotBlank()) {
                    name
                } else {
                    existing.name
                }
                seeded[existingIndex] = existing.copy(
                    name = resolvedName,
                    isConfirmedDevice = existing.isConfirmedDevice || addressMatch || wasConfirmedEarlier
                )
            } else {
                seeded += seededDevice
            }
        }

        _discoveredDevices.value = seeded.sortedWith(
            compareByDescending<BaiDevice> { it.isConfirmedDevice }
                .thenByDescending { it.rssi }
        ).take(MAX_DISCOVERED_DEVICES)
    }

    private fun hasKnownFlipperService(result: ScanResult): Boolean {
        val record = result.scanRecord ?: return false
        val advertisedUuids = buildList {
            addAll(record.serviceUuids.orEmpty().map { it.uuid })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                addAll(record.serviceSolicitationUuids.orEmpty().map { it.uuid })
            }
            addAll(record.serviceData.keys.map { it.uuid })
        }
        if (advertisedUuids.isEmpty()) return false
        return advertisedUuids.any { uuid ->
            uuid == FLIPPER_SERVICE_UUID ||
                    uuid == FLIPPER_SERIAL_SERVICE_UUID ||
                    isFlipperFamilyService(uuid)
        }
    }

    private fun hasLikelyFlipperManufacturerData(result: ScanResult): Boolean {
        val record = result.scanRecord ?: return false
        val manufacturerData = record.manufacturerSpecificData ?: return false
        for (index in 0 until manufacturerData.size()) {
            val manufacturerId = manufacturerData.keyAt(index)
            if (manufacturerId in KNOWN_FLIPPER_BLE_MANUFACTURER_IDS) {
                return true
            }
            val payload = manufacturerData.valueAt(index) ?: continue
            val asciiPayload = payload.toString(Charsets.UTF_8)
                .lowercase(Locale.US)
                .take(80)
            if (asciiPayload.contains("flipper")) {
                return true
            }
        }
        return false
    }

    private fun isFlipperFamilyService(uuid: UUID): Boolean {
        if (uuid == BruceBleConstants.BRUCE_SERVICE_UUID || uuid == BruceBleConstants.NORDIC_UART_SERVICE_UUID) {
            return true
        }
        val normalized = uuid.toString().lowercase(Locale.US)
        return normalized.startsWith(FLIPPER_SERVICE_PREFIX) &&
                normalized.endsWith(BLUETOOTH_BASE_UUID_SUFFIX)
    }

    private fun hasKnownFlipperAddressPrefix(address: String?): Boolean {
        val normalized = normalizeBleAddress(address) ?: return false
        return normalized.startsWith(FLIPPER_MAC_PREFIX)
    }

    private fun isLikelyFlipperName(name: String?): Boolean {
        val normalized = name?.trim()?.lowercase(Locale.US).orEmpty()
        if (normalized.isBlank()) return false
        if (BruceBleConstants.BRUCE_NAME_PREFIXES.any { normalized.contains(it.lowercase(Locale.US)) }) {
            return true
        }
        return normalized.startsWith(FLIPPER_NAME_PREFIX.lowercase(Locale.US)) ||
                normalized.contains(" flipper") ||
                normalized.contains("f0") ||
                normalized.contains("f-zero")
    }

    private fun isPlaceholderName(name: String): Boolean {
        return name.isBlank() ||
                name == UNKNOWN_DEVICE_NAME ||
                name.startsWith(BLE_DEVICE_PREFIX)
    }

    private fun isLikelyFlipperUsbDevice(device: UsbDevice): Boolean {
        val metadata = listOf(
            device.productName.orEmpty(),
            device.manufacturerName.orEmpty(),
            device.deviceName.orEmpty()
        ).joinToString(separator = " ").lowercase(Locale.US)
        if (metadata.contains(FLIPPER_NAME_PREFIX.lowercase(Locale.US))) {
            return true
        }

        val vendorMatch = device.vendorId in KNOWN_FLIPPER_USB_VENDOR_IDS
        val productMatch = device.productId in KNOWN_FLIPPER_USB_PRODUCT_IDS
        return vendorMatch && productMatch
    }

    private fun resolveUsbDeviceName(device: UsbDevice): String {
        val productName = device.productName?.takeIf { it.isNotBlank() }
        val manufacturerName = device.manufacturerName?.takeIf { it.isNotBlank() }
        val compositeName = listOfNotNull(manufacturerName, productName)
            .joinToString(" ")
            .trim()
            .takeIf { it.isNotBlank() }
        if (compositeName != null) return compositeName
        return "Flipper USB #${device.deviceId}"
    }

    private fun describeUsbDeviceList(devices: List<UsbDevice>): String {
        if (devices.isEmpty()) return "none"
        return devices.joinToString(limit = 4) { device ->
            buildString {
                append(resolveUsbDeviceName(device))
                append(" [vid=0x")
                append(device.vendorId.toString(16))
                append(", pid=0x")
                append(device.productId.toString(16))
                append(']')
            }
        }
    }

    private fun normalizeBleAddress(address: String?): String? {
        return address?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotBlank() }
    }

    private fun loadPersistedConfirmedFlippers() {
        val prefs = getSharedPreferences(PREFS_BLE, Context.MODE_PRIVATE)
        val savedAddresses = prefs.getStringSet(KEY_CONFIRMED_FLIPPER_ADDRESSES, emptySet()).orEmpty()
        confirmedFlipperAddresses.addAll(
            savedAddresses.mapNotNull { normalizeBleAddress(it) }
        )
    }

    private fun persistConfirmedFlipperAddress(address: String) {
        val normalized = normalizeBleAddress(address) ?: return
        val prefs = getSharedPreferences(PREFS_BLE, Context.MODE_PRIVATE)
        val existing = prefs.getStringSet(KEY_CONFIRMED_FLIPPER_ADDRESSES, emptySet()).orEmpty()
        if (normalized in existing) return
        val updated = existing.toMutableSet().apply { add(normalized) }
        prefs.edit().putStringSet(KEY_CONFIRMED_FLIPPER_ADDRESSES, updated).apply()
    }

    private fun Intent.extractUsbDeviceExtra(): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }

    companion object {
        private const val TAG = "BaiBleService"
        const val ACTION_START_FOREGROUND = "com.bai.studio.START_FOREGROUND"
        const val ACTION_STOP = "com.bai.studio.STOP"
        const val ACTION_USB_PERMISSION = "com.bai.studio.USB_PERMISSION"
        const val NOTIFICATION_ID = 1

        const val SCAN_TIMEOUT_MS = 30_000L
        private const val BROAD_SCAN_FALLBACK_DELAY_MS = 4_000L
        private const val MAX_DISCOVERED_DEVICES = 60
        private const val BLE_SIGHTING_PERSIST_INTERVAL_MS = 15_000L
        private const val SERIAL_WRITE_CHUNK_CHARS = 180

        // Flipper Zero BLE UUIDs
        val FLIPPER_SERVICE_UUID: UUID = UUID.fromString("00003082-0000-1000-8000-00805f9b34fb")
        val FLIPPER_SERVICE_UUID_BLACK: UUID = UUID.fromString("00003081-0000-1000-8000-00805f9b34fb")
        val FLIPPER_SERVICE_UUID_TRANSPARENT: UUID = UUID.fromString("00003083-0000-1000-8000-00805f9b34fb")
        val FLIPPER_SERIAL_SERVICE_UUID: UUID = UUID.fromString("8fe5b3d5-2e7f-4a98-2a48-7acc60fe0000")
        val FLIPPER_SERIAL_TX_UUID: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e62fe0000")
        val FLIPPER_SERIAL_RX_UUID: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e61fe0000")
        val FLIPPER_SERIAL_OVERFLOW_UUID: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e63fe0000")
        val FLIPPER_SERIAL_RESET_UUID: UUID = UUID.fromString("19ed82ae-ed21-4c9d-4145-228e64fe0000")
        private val FLIPPER_SCAN_SERVICE_UUIDS = listOf(
            BruceBleConstants.BRUCE_SERVICE_UUID,
            BruceBleConstants.NORDIC_UART_SERVICE_UUID,
            FLIPPER_SERVICE_UUID,
            FLIPPER_SERVICE_UUID_BLACK,
            FLIPPER_SERVICE_UUID_TRANSPARENT,
            FLIPPER_SERIAL_SERVICE_UUID
        )

        val CLIENT_CHARACTERISTIC_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val UNKNOWN_DEVICE_NAME = "Unknown Device"
        private const val BLE_DEVICE_PREFIX = "BLE Device"
        private const val DEFAULT_FLIPPER_NAME = "Flipper"
        private const val FLIPPER_NAME_PREFIX = "Flipper"
        private const val FLIPPER_MAC_PREFIX = "80:E1:26:"
        private const val FLIPPER_SERVICE_PREFIX = "0000308"
        private const val BLUETOOTH_BASE_UUID_SUFFIX = "-0000-1000-8000-00805f9b34fb"
        private const val PREFS_BLE = "bai_ble_prefs"
        private const val KEY_CONFIRMED_FLIPPER_ADDRESSES = "confirmed_device_addresses"
        private const val CONTROL_PACKET_MAX_BYTES = 96
        private const val WRITE_ACK_TIMEOUT_MS = 3_000L
        private const val WRITE_ACK_TIMEOUT_CONTROL_MS = 800L
        private const val WRITE_NO_RESPONSE_CHUNK_DELAY_MS = 8L
        private const val WRITE_NO_RESPONSE_CHUNK_DELAY_CONTROL_MS = 3L
        private const val MAX_WRITE_START_ATTEMPTS = 5
        private const val MAX_WRITE_START_ATTEMPTS_CONTROL = 3
        private const val WRITE_START_RETRY_DELAY_MS = 80L
        private const val WRITE_START_RETRY_DELAY_CONTROL_MS = 30L
        private const val WRITE_MUTEX_STANDARD_WAIT_TIMEOUT_MS = 10_000L
        private const val WRITE_MUTEX_CONTROL_WAIT_TIMEOUT_MS = 500L
        private const val NOTIFICATION_READY_WAIT_ATTEMPTS = 20
        private const val NOTIFICATION_READY_POLL_MS = 50L
        private const val COMMAND_TRANSPORT_READY_TIMEOUT_MS = 5_000L
        private const val COMMAND_TRANSPORT_READY_POLL_MS = 50L
        private const val BLE_KEEPALIVE_INTERVAL_MS = 3_000L
        private const val BLE_KEEPALIVE_IDLE_THRESHOLD_MS = 3_500L
        private const val BLE_PRIORITY_REFRESH_INTERVAL_MS = 45_000L
        private const val OVERFLOW_WAIT_TIMEOUT_MS = 3_000L
        private const val OVERFLOW_WAIT_POLL_MS = 20L
        private const val OVERFLOW_VALUE_SIZE_BYTES = 4
        private const val DEFAULT_ATT_MTU = 23
        private const val REQUESTED_ATT_MTU = 517
        private const val ATT_WRITE_OVERHEAD_BYTES = 3
        private const val MIN_BLE_CHUNK_BYTES = 20
        // Flipper serial profile max characteristic value length (firmware serial_service.h).
        private const val MAX_SERIAL_CHAR_VALUE_BYTES = 243
        private const val TIMEOUT_RECONNECT_DELAY_MS = 1_000L
        private const val TIMEOUT_RECONNECT_BACKOFF_STEP_MS = 500L
        private const val MAX_TIMEOUT_RECONNECT_ATTEMPTS = 3
        private const val GATT_STATUS_CONN_TIMEOUT = 8
        private const val GATT_STATUS_CONN_TERMINATE_PEER_USER = 19
        private const val GATT_STATUS_CONN_TERMINATE_LOCAL_HOST = 22
        private const val GATT_STATUS_GENERIC_ERROR = 133
        private const val GATT_STATUS_FAILURE = 257
        private const val USB_PERMISSION_TIMEOUT_MS = 4_000L
        private const val USB_READ_TIMEOUT_MS = 120L
        private const val USB_WRITE_TIMEOUT_MS = 1_500L
        private const val USB_READ_BUFFER_SIZE_BYTES = 4096
        private const val USB_WRITE_CHUNK_SIZE_BYTES = 256
        private const val USB_WRITE_INTER_CHUNK_DELAY_MS = 2L
        private const val USB_DATA_BITS = 8
        private const val USB_RPC_PRIME_DRAIN_WINDOW_MS = 220L
        private const val USB_RPC_BAUD_RETRY_DRAIN_WINDOW_MS = 160L
        private const val USB_RPC_PRIME_COMMAND_DELAY_MS = 80L
        private val USB_RPC_PRIME_COMMANDS = listOf(
            "start_rpc_session\r",
            "start_rpc_session\r\n",
            "\n"
        )
        private val USB_BAUD_RATE_CANDIDATES = listOf(230_400, 115_200, 460_800, 921_600)
        private val KNOWN_FLIPPER_BLE_MANUFACTURER_IDS = setOf(0x0483)
        private val KNOWN_FLIPPER_USB_VENDOR_IDS = setOf(0x0483)
        private val KNOWN_FLIPPER_USB_PRODUCT_IDS = setOf(0x5740, 0x5741)

        fun startService(context: Context) {
            val intent = Intent(context, BaiBleService::class.java).apply {
                action = ACTION_START_FOREGROUND
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, BaiBleService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun startSignalExecution(context: Context, signalId: String, signalType: String) {
            val intent = Intent(context, BaiBleService::class.java).apply {
                action = SignalWidget.ACTION_EXECUTE_SIGNAL
                putExtra(SignalWidget.EXTRA_SIGNAL_ID, signalId)
                putExtra(SignalWidget.EXTRA_SIGNAL_TYPE, signalType)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}

private enum class CommandTransport {
    NONE,
    BLE,
    USB
}

/**
 * Represents a discovered or connected Flipper device
 */
data class BaiDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val isConfirmedDevice: Boolean = true,
    val firmwareVersion: String? = null,
    val hardwareModel: String? = null
) {
    val isConfirmedFlipper: Boolean get() = isConfirmedDevice
}

/**
 * Connection state for the BLE service
 */
sealed class ConnectionState {
    object Disconnected : ConnectionState()
    object Scanning : ConnectionState()
    data class Connecting(val deviceName: String) : ConnectionState()
    data class Connected(val deviceName: String) : ConnectionState()
    data class Error(val message: String) : ConnectionState()
}
