package com.bai.studio.ble

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bruce BLE Transport Implementation for LilyGO T-Embed CC1101 Plus.
 * Manages GATT lifecycle, MTU autotuning, custom Bruce UUIDs, and structured CLI streaming.
 */
@Singleton
class BruceBleTransport @Inject constructor(
    @ApplicationContext private val context: Context
) : DeviceTransport {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val writeMutex = Mutex()
    private val cliMutex = Mutex()
    private val incomingChunks = Channel<ByteArray>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (chunk in incomingChunks) {
                _receivedData.emit(chunk)
                handleIncomingChunk(chunk)
            }
        }
    }

    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothGatt: BluetoothGatt? = null
    private var serialChar: BluetoothGattCharacteristic? = null
    private var negotiatedMtu = BruceBleConstants.FALLBACK_CHUNK_SIZE

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _receivedData = MutableSharedFlow<ByteArray>(extraBufferCapacity = 128)
    override val receivedData: SharedFlow<ByteArray> = _receivedData.asSharedFlow()

    private val pendingCliResponse = ByteArrayOutputStream()
    private var pendingCliDeferred: CompletableDeferred<String>? = null
    private var pendingWriteAck: CompletableDeferred<Boolean>? = null

    init {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = manager?.adapter
    }

    @SuppressLint("MissingPermission")
    override suspend fun connect(target: String): Result<Unit> = withContext(Dispatchers.IO) {
        val adapter = bluetoothAdapter ?: return@withContext Result.failure(IllegalStateException("Bluetooth adapter unavailable"))
        if (!adapter.isEnabled) {
            return@withContext Result.failure(IllegalStateException("Bluetooth is disabled"))
        }

        val device = try {
            adapter.getRemoteDevice(target)
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        // Close any stale GATT instance before opening a new connection
        cleanupGatt()
        _connectionState.value = ConnectionState.Connecting(device.name ?: target)

        val connectedDeferred = CompletableDeferred<Result<Unit>>()

        bluetoothGatt = device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        Log.d(TAG, "GATT connected to ${gatt.device.address}. Requesting MTU ${BruceBleConstants.TARGET_ATT_MTU}...")
                        gatt.requestMtu(BruceBleConstants.TARGET_ATT_MTU)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        Log.w(TAG, "GATT disconnected (status: $status)")
                        _connectionState.value = ConnectionState.Disconnected
                        cleanupGatt()
                        if (!connectedDeferred.isCompleted) {
                            connectedDeferred.complete(Result.failure(IllegalStateException("GATT disconnected before setup")))
                        }
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                negotiatedMtu = if (status == BluetoothGatt.GATT_SUCCESS) {
                    Log.d(TAG, "MTU negotiated: $mtu")
                    (mtu - 3).coerceAtLeast(BruceBleConstants.FALLBACK_CHUNK_SIZE)
                } else {
                    BruceBleConstants.FALLBACK_CHUNK_SIZE
                }
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    if (!connectedDeferred.isCompleted) {
                        connectedDeferred.complete(Result.failure(IllegalStateException("Service discovery failed: $status")))
                    }
                    return
                }

                // Locate Bruce Primary Service or Nordic UART fallback
                val service = gatt.getService(BruceBleConstants.BRUCE_SERVICE_UUID)
                    ?: gatt.getService(BruceBleConstants.NORDIC_UART_SERVICE_UUID)

                if (service == null) {
                    Log.e(TAG, "Neither Bruce nor Nordic UART service found on device")
                    if (!connectedDeferred.isCompleted) {
                        connectedDeferred.complete(Result.failure(IllegalStateException("Target BLE services not found")))
                    }
                    return
                }

                val characteristic = service.getCharacteristic(BruceBleConstants.BRUCE_SERIAL_CHAR_UUID)
                    ?: service.getCharacteristic(BruceBleConstants.NORDIC_UART_RX_CHAR_UUID)

                if (characteristic == null) {
                    if (!connectedDeferred.isCompleted) {
                        connectedDeferred.complete(Result.failure(IllegalStateException("Serial characteristic not found")))
                    }
                    return
                }

                serialChar = characteristic

                // Enable notifications on the characteristic
                val notifyChar = service.getCharacteristic(BruceBleConstants.BRUCE_SERIAL_CHAR_UUID)
                    ?: service.getCharacteristic(BruceBleConstants.NORDIC_UART_TX_CHAR_UUID)
                    ?: characteristic

                gatt.setCharacteristicNotification(notifyChar, true)
                val cccd = notifyChar.getDescriptor(BruceBleConstants.CCCD_UUID)
                if (cccd != null) {
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    val writeStarted = gatt.writeDescriptor(cccd)
                    if (!writeStarted) {
                        _connectionState.value = ConnectionState.Connected(gatt.device.name ?: target)
                        if (!connectedDeferred.isCompleted) {
                            connectedDeferred.complete(Result.success(Unit))
                        }
                    }
                } else {
                    _connectionState.value = ConnectionState.Connected(gatt.device.name ?: target)
                    if (!connectedDeferred.isCompleted) {
                        connectedDeferred.complete(Result.success(Unit))
                    }
                }
            }

            override fun onDescriptorWrite(
                gatt: BluetoothGatt,
                descriptor: BluetoothGattDescriptor,
                status: Int
            ) {
                if (descriptor.uuid == BruceBleConstants.CCCD_UUID) {
                    _connectionState.value = ConnectionState.Connected(gatt.device.name ?: target)
                    Log.d(TAG, "Bruce BLE Transport CCCD enabled (status=$status) and operational")
                    if (!connectedDeferred.isCompleted) {
                        connectedDeferred.complete(Result.success(Unit))
                    }
                }
            }

            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                val data = characteristic.value?.copyOf() ?: return
                incomingChunks.trySend(data)
            }

            override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                pendingWriteAck?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
        })

        val connectResult = withTimeoutOrNull(10_000L) {
            connectedDeferred.await()
        }
        if (connectResult == null) {
            cleanupGatt()
            _connectionState.value = ConnectionState.Disconnected
            return@withContext Result.failure(TimeoutException("Connection timed out"))
        }
        connectResult
    }

    override suspend fun disconnect() {
        cleanupGatt()
        _connectionState.value = ConnectionState.Disconnected
    }

    @SuppressLint("MissingPermission")
    private fun cleanupGatt() {
        try {
            bluetoothGatt?.disconnect()
            bluetoothGatt?.close()
        } catch (_: Exception) {}
        bluetoothGatt = null
        serialChar = null
        pendingWriteAck?.complete(false)
        pendingWriteAck = null
        synchronized(pendingCliResponse) {
            pendingCliDeferred?.completeExceptionally(IllegalStateException("BLE GATT disconnected"))
            pendingCliDeferred = null
            pendingCliResponse.reset()
        }
    }

    override suspend fun sendRaw(bytes: ByteArray): Result<Unit> = writeMutex.withLock {
        val gatt = bluetoothGatt ?: return Result.failure(IllegalStateException("GATT not connected"))
        val ch = serialChar ?: return Result.failure(IllegalStateException("Characteristic not resolved"))

        val chunkSize = negotiatedMtu
        var offset = 0

        while (offset < bytes.size) {
            val length = (bytes.size - offset).coerceAtMost(chunkSize)
            val chunk = bytes.copyOfRange(offset, offset + length)

            ch.value = chunk
            val ack = CompletableDeferred<Boolean>()
            pendingWriteAck = ack

            val started = try {
                gatt.writeCharacteristic(ch)
            } catch (e: SecurityException) {
                return Result.failure(IllegalStateException("Bluetooth permission missing: ${e.message}", e))
            }
            if (!started) {
                return Result.failure(IllegalStateException("Failed to initiate characteristic write"))
            }

            val success = withTimeoutOrNull(2000L) { ack.await() } ?: false
            if (!success) {
                return Result.failure(IllegalStateException("Write ack timeout or failure"))
            }

            offset += length
        }

        return Result.success(Unit)
    }

    override suspend fun executeCliCommand(command: String, timeoutMs: Long): Result<String> = cliMutex.withLock {
        val deferred = CompletableDeferred<String>()
        synchronized(pendingCliResponse) {
            pendingCliResponse.reset()
            pendingCliDeferred = deferred
        }

        val formattedCmd = if (!command.endsWith("\n")) "$command\n" else command
        val sendResult = sendRaw(formattedCmd.toByteArray(Charsets.UTF_8))
        if (sendResult.isFailure) {
            synchronized(pendingCliResponse) { pendingCliDeferred = null }
            return Result.failure(sendResult.exceptionOrNull() ?: Exception("Send failed"))
        }

        val result = try {
            withTimeoutOrNull(timeoutMs) {
                deferred.await()
            }
        } catch (e: Exception) {
            synchronized(pendingCliResponse) {
                pendingCliDeferred = null
            }
            return Result.failure(e)
        }

        synchronized(pendingCliResponse) {
            pendingCliDeferred = null
        }

        return if (result != null) {
            Result.success(result)
        } else {
            // Return whatever was collected before timeout
            val partial = synchronized(pendingCliResponse) { pendingCliResponse.toString(Charsets.UTF_8.name()) }
            if (partial.isNotBlank()) {
                Result.success(partial)
            } else {
                Result.failure(TimeoutException("CLI command '$command' timed out after ${timeoutMs}ms"))
            }
        }
    }

    private fun handleIncomingChunk(bytes: ByteArray) {
        synchronized(pendingCliResponse) {
            if (pendingCliResponse.size() + bytes.size > MAX_CLI_BUFFER_BYTES) {
                pendingCliDeferred?.completeExceptionally(
                    IllegalStateException("CLI response exceeded buffer limit ($MAX_CLI_BUFFER_BYTES bytes)")
                )
                pendingCliDeferred = null
                pendingCliResponse.reset()
                return
            }
            pendingCliResponse.write(bytes)
            val text = pendingCliResponse.toString(Charsets.UTF_8.name())

            // Complete only on explicit BAI-Studio delimiters or an interactive CLI prompt;
            // multi-line directory/file outputs contain intermediate \r\n newlines.
            val normalizedEnd = text.trimEnd(' ')
            if (text.contains(BruceBleConstants.DELIMITER_OK) ||
                text.contains(BruceBleConstants.DELIMITER_ERR) ||
                text.contains(BruceBleConstants.DELIMITER_STUDIO_OK) ||
                text.contains(BruceBleConstants.DELIMITER_STUDIO_ERR) ||
                text.endsWith(BruceBleConstants.PROMPT_SUFFIX) ||
                normalizedEnd.endsWith("\n>") ||
                normalizedEnd.endsWith("bruce>")
            ) {
                pendingCliDeferred?.complete(text.trim())
            }
        }
    }

    companion object {
        private const val TAG = "BruceBleTransport"
        private const val MAX_CLI_BUFFER_BYTES = 256 * 1024
    }
}

class TimeoutException(message: String) : Exception(message)
