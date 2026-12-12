package com.bai.studio.ble

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bruce Wi-Fi Transport Implementation for LilyGO T-Embed CC1101 Plus.
 * Wraps BruceWifiClient into the DeviceTransport interface.
 */
@Singleton
class BruceWifiTransport @Inject constructor(
    private val wifiClient: BruceWifiClient
) : DeviceTransport {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override val connectionState: StateFlow<ConnectionState> = wifiClient.connectionState.map { state ->
        when (state) {
            is WifiConnectionState.Connected -> ConnectionState.Connected("T-Embed Wi-Fi (${state.ip})")
            is WifiConnectionState.Connecting -> ConnectionState.Connecting("T-Embed Wi-Fi (${state.ip})")
            is WifiConnectionState.Disconnected -> ConnectionState.Disconnected
            is WifiConnectionState.Error -> ConnectionState.Error(state.message)
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), ConnectionState.Disconnected)

    override val receivedData: SharedFlow<ByteArray> = wifiClient.webSocketMessages
        .map { it.toByteArray(Charsets.UTF_8) }
        .shareIn(scope, SharingStarted.WhileSubscribed(5_000), replay = 0)

    override suspend fun connect(target: String): Result<Unit> {
        val parts = target.split(":")
        val ip = parts[0]
        val port = parts.getOrNull(1)?.toIntOrNull() ?: 80
        wifiClient.connect(ip, port)
        return Result.success(Unit)
    }

    override suspend fun disconnect() {
        wifiClient.disconnect()
    }

    override suspend fun sendRaw(bytes: ByteArray): Result<Unit> {
        val text = String(bytes, Charsets.UTF_8)
        return wifiClient.executeCommand(text).map { Unit }
    }

    override suspend fun executeCliCommand(command: String, timeoutMs: Long): Result<String> {
        return wifiClient.executeCommand(command, timeoutMs)
    }
}
