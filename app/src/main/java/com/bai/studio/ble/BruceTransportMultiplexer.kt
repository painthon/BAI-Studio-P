package com.bai.studio.ble

import android.util.Log
import com.bai.studio.security.SecurityUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

enum class ActiveTransport {
    NONE,
    BLE,
    USB,
    WIFI,
    HYBRID
}

/**
 * Bruce Transport Multiplexer
 * Smart router that seamlessly balances between BLE (control & low power) and
 * Wi-Fi (high throughput for large payload & .sub transfers).
 */
@Singleton
class BruceTransportMultiplexer @Inject constructor(
    private val wifiClient: BruceWifiClient
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var bleService: BaiBleService? = null

    private val _activeTransport = MutableStateFlow(ActiveTransport.NONE)
    val activeTransport: StateFlow<ActiveTransport> = _activeTransport.asStateFlow()

    val wifiConnectionState: StateFlow<WifiConnectionState> = wifiClient.connectionState
    val wifiTargetIp: StateFlow<String?> = wifiClient.targetIp
    val webSocketMessages: SharedFlow<String> = wifiClient.webSocketMessages

    init {
        scope.launch {
            wifiClient.connectionState.collect {
                updateActiveTransport()
            }
        }
    }

    fun attachBleService(service: BaiBleService) {
        this.bleService = service
        updateActiveTransport()
    }

    fun detachBleService() {
        this.bleService = null
        updateActiveTransport()
    }

    fun connectWifi(ip: String, port: Int = 80) {
        wifiClient.connect(ip, port)
        updateActiveTransport()
    }

    fun disconnectWifi() {
        wifiClient.disconnect()
        updateActiveTransport()
    }

    fun isUsbConnected(): Boolean {
        return bleService?.isUsbCommandTransportConnected() == true
    }

    fun isBleConnected(): Boolean {
        return bleService?.connectionState?.value is ConnectionState.Connected && !isUsbConnected()
    }

    fun hasAnyTransport(): Boolean {
        return wifiClient.isConnected || isUsbConnected() || isBleConnected()
    }

    fun updateActiveTransport() {
        val usbConnected = isUsbConnected()
        val bleConnected = isBleConnected()
        val wifiConnected = wifiClient.isConnected

        _activeTransport.value = when {
            (usbConnected || bleConnected) && wifiConnected -> ActiveTransport.HYBRID
            usbConnected -> ActiveTransport.USB
            wifiConnected -> ActiveTransport.WIFI
            bleConnected -> ActiveTransport.BLE
            else -> ActiveTransport.NONE
        }
    }

    /**
     * Execute a command over the fastest available transport:
     * 1. USB-C OTG Serial CDC (lowest wire latency)
     * 2. Wi-Fi (persistent WebSocket / cached HTTP REST)
     * 3. BLE GATT (fallback)
     */
    suspend fun executeCommand(command: String, timeoutMs: Long = 8000L): Result<String> {
        val validCommand = try {
            SecurityUtils.validateCliCommand(command)
        } catch (e: SecurityException) {
            return Result.failure(e)
        }
        val service = bleService
        if (service != null && isUsbConnected()) {
            val usbResult = service.executeCliCommand(validCommand, timeoutMs)
            if (usbResult.isSuccess || !wifiClient.isConnected) {
                return usbResult
            }
            runCatching { Log.w(TAG, "USB command failed (${usbResult.exceptionOrNull()?.message}); falling back to Wi-Fi") }
        }
        if (wifiClient.isConnected) {
            val wifiResult = wifiClient.executeCommand(validCommand, timeoutMs)
            if (wifiResult.isSuccess || service == null || !isBleConnected()) {
                return wifiResult
            }
            runCatching { Log.w(TAG, "Wi-Fi command failed (${wifiResult.exceptionOrNull()?.message}); falling back to BLE") }
        }
        val fallbackService = service ?: return Result.failure(
            IllegalStateException("No transport connected (connect USB-C, Bruce Wi-Fi, or BLE)")
        )
        return fallbackService.executeCliCommand(validCommand, timeoutMs)
    }

    private fun resolveDevicePath(path: String): String {
        val validated = SecurityUtils.validateDevicePath(path)
        return BruceFileSystem.toBruceSdPath(validated)
    }

    /**
     * Upload payload or capture file.
     * Routes all uploads over Wi-Fi REST when Wi-Fi is connected, with BLE fallback.
     */
    suspend fun writeFile(path: String, content: ByteArray): Result<Unit> {
        val sanitizedPath = try {
            resolveDevicePath(path)
        } catch (e: SecurityException) {
            return Result.failure(e)
        }

        if (wifiClient.isConnected) {
            runCatching { Log.d(TAG, "Routing ${content.size} bytes file upload over Wi-Fi: $sanitizedPath") }
            val wifiResult = wifiClient.uploadFile(sanitizedPath, content)
            if (wifiResult.isSuccess || !isBleConnected()) {
                return wifiResult
            }
            runCatching { Log.w(TAG, "Wi-Fi upload failed (${wifiResult.exceptionOrNull()?.message}); falling back to BLE") }
        }

        runCatching { Log.d(TAG, "Routing file upload over BLE: $sanitizedPath") }
        val service = bleService ?: return Result.failure(IllegalStateException("No transport connected (connect BLE or Bruce Wi-Fi)"))
        return service.writeStorageFile(sanitizedPath, content)
    }

    /**
     * Read file contents.
     */
    suspend fun readFile(path: String): Result<ByteArray> {
        val sanitizedPath = try {
            resolveDevicePath(path)
        } catch (e: SecurityException) {
            return Result.failure(e)
        }

        if (wifiClient.isConnected) {
            val wifiResult = wifiClient.readFile(sanitizedPath)
            if (wifiResult.isSuccess || !isBleConnected()) {
                return wifiResult
            }
        }
        val service = bleService ?: return Result.failure(IllegalStateException("No transport connected (connect BLE or Bruce Wi-Fi)"))
        return service.readStorageFile(sanitizedPath)
    }

    suspend fun runJsFromBuffer(script: String): Result<String>? {
        val service = bleService ?: return null
        if (!isBleConnected()) return null
        return service.runJsFromBuffer(script)
    }

    fun clearAsyncWifiScanJson() {
        bleService?.clearAsyncWifiScanJson()
    }

    fun consumeAsyncWifiScanJson(): String? {
        return bleService?.consumeAsyncWifiScanJson()
    }

    fun getRecentAsyncSerialTail(): String {
        return bleService?.getRecentAsyncSerialTail().orEmpty()
    }

    companion object {
        private const val TAG = "BruceMultiplexer"
    }
}
