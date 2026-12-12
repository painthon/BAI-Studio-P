package com.bai.studio.ble

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Universal Hardware Transport Interface.
 * Decouples BAI-Studio from vendor-specific protocols, supporting both BLE and Wi-Fi.
 */
interface DeviceTransport {
    val connectionState: StateFlow<ConnectionState>
    val receivedData: SharedFlow<ByteArray>

    val isConnected: Boolean
        get() = connectionState.value is ConnectionState.Connected

    suspend fun connect(target: String): Result<Unit>
    suspend fun disconnect()
    suspend fun sendRaw(bytes: ByteArray): Result<Unit>
    suspend fun executeCliCommand(command: String, timeoutMs: Long = 8000L): Result<String>
}
