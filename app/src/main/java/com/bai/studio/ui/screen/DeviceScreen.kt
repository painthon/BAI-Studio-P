package com.bai.studio.ui.screen

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.R
import com.bai.studio.ble.CliCapabilityLevel
import com.bai.studio.ble.CliCapabilityStatus
import com.bai.studio.ble.CommandPipelineAutotuneStatus
import com.bai.studio.ble.ConnectionCheckLevel
import com.bai.studio.ble.ConnectionDiagnosticsReport
import com.bai.studio.ble.ConnectionState
import com.bai.studio.ble.FirmwareCompatibilityProfile
import com.bai.studio.ble.FirmwareTransportMode
import com.bai.studio.ble.BaiDevice
import com.bai.studio.ble.WifiConnectionState
import com.bai.studio.domain.model.DeviceRemoteButton
import com.bai.studio.firmware.BruceBoardVariant
import com.bai.studio.firmware.BruceReleaseInfo
import com.bai.studio.firmware.Esp32UsbCandidate
import com.bai.studio.firmware.FlashStage
import com.bai.studio.ui.theme.*
import com.bai.studio.ui.viewmodel.BruceFlashState
import com.bai.studio.ui.viewmodel.DeviceViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceScreen(
    viewModel: DeviceViewModel = hiltViewModel(),
    onNavigateToFiles: () -> Unit = {}
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val discoveredDevices by viewModel.discoveredDevices.collectAsState()
    val connectedDevice by viewModel.connectedDevice.collectAsState()
    val deviceInfo by viewModel.deviceInfo.collectAsState()
    val storageInfo by viewModel.storageInfo.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val cliCapabilityStatus by viewModel.cliCapabilityStatus.collectAsState()
    val connectionDiagnostics by viewModel.connectionDiagnostics.collectAsState()
    val isRunningDiagnostics by viewModel.isRunningDiagnostics.collectAsState()
    val autotuneStatus by viewModel.autotuneStatus.collectAsState()
    val firmwareCompatibility by viewModel.firmwareCompatibility.collectAsState()
    val isSendingRemoteInput by viewModel.isSendingRemoteInput.collectAsState()
    val remoteInputStatus by viewModel.remoteInputStatus.collectAsState()
    val activeTransport by viewModel.activeTransport.collectAsState()
    val wifiConnectionState by viewModel.wifiConnectionState.collectAsState()
    val savedWifiHost by viewModel.savedWifiHost.collectAsState()
    val savedWifiPort by viewModel.savedWifiPort.collectAsState()
    val selectedBruceBoard by viewModel.selectedBruceBoard.collectAsState()
    val latestBruceRelease by viewModel.latestBruceRelease.collectAsState()
    val usbFlashCandidates by viewModel.usbFlashCandidates.collectAsState()
    val bruceFlashState by viewModel.bruceFlashState.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.refreshUsbFlashDevices()
        if (latestBruceRelease == null) {
            viewModel.refreshLatestBruceRelease()
        }
    }

    val effectiveConnectionState = when {
        connectionState is ConnectionState.Connected -> connectionState
        wifiConnectionState is WifiConnectionState.Connected ->
            ConnectionState.Connected("Bruce Wi-Fi (${(wifiConnectionState as WifiConnectionState.Connected).ip})")
        else -> connectionState
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Device", fontWeight = FontWeight.Bold)
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = activeTransport.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onNavigateToFiles) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = "SD Card Manager",
                            tint = BaiPrimary
                        )
                    }
                    if (effectiveConnectionState is ConnectionState.Connected) {
                        IconButton(
                            onClick = { viewModel.refreshDeviceInfo() },
                            enabled = !isRefreshing
                        ) {
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = BaiPrimary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Connection Status Card
            item {
                ConnectionStatusCard(
                    connectionState = effectiveConnectionState,
                    connectedDevice = connectedDevice,
                    onDisconnect = {
                        viewModel.disconnect()
                        viewModel.disconnectWifi()
                    }
                )
            }

            // Bruce Wi-Fi WebSocket / REST Direct Link Card
            item {
                BruceWifiConnectionCard(
                    wifiState = wifiConnectionState,
                    savedHost = savedWifiHost,
                    savedPort = savedWifiPort,
                    onConnect = { host, port -> viewModel.connectWifi(host, port) },
                    onDisconnect = { viewModel.disconnectWifi() }
                )
            }

            // Bruce Firmware Flasher (Latest Stable Release via USB-C OTG or SD Staging)
            item {
                BruceFirmwareFlasherCard(
                    selectedBoard = selectedBruceBoard,
                    latestRelease = latestBruceRelease,
                    usbCandidates = usbFlashCandidates,
                    flashState = bruceFlashState,
                    isDeviceConnected = effectiveConnectionState is ConnectionState.Connected,
                    onSelectBoard = { viewModel.selectBruceBoard(it) },
                    onRefresh = {
                        viewModel.refreshUsbFlashDevices()
                        viewModel.refreshLatestBruceRelease()
                    },
                    onFlashUsb = { deviceId -> viewModel.flashLatestBruceOverUsb(deviceId) },
                    onStageToSd = { viewModel.stageLatestBruceToSdCard() },
                    onDismissStatus = { viewModel.clearBruceFlashStatus() }
                )
            }

            item {
                CommandAutomationStatusCard(
                    connectionState = effectiveConnectionState,
                    cliStatus = cliCapabilityStatus,
                    diagnostics = connectionDiagnostics,
                    autotuneStatus = autotuneStatus,
                    firmwareCompatibility = firmwareCompatibility,
                    isRunningDiagnostics = isRunningDiagnostics,
                    onRunDiagnostics = { viewModel.runConnectionDiagnostics() }
                )
            }

            if (effectiveConnectionState is ConnectionState.Connected) {
                item {
                    RemoteControlCard(
                        isSendingRemoteInput = isSendingRemoteInput,
                        statusText = remoteInputStatus,
                        onSendButton = { button, longPress ->
                            viewModel.sendRemoteButton(button, longPress)
                        }
                    )
                }
            }

            // Device Info Card (when connected)
            if (effectiveConnectionState is ConnectionState.Connected && deviceInfo != null) {
                item {
                    DeviceInfoCard(
                        deviceInfo = deviceInfo!!,
                        storageInfo = storageInfo
                    )
                }
            }

            // Advanced Operations (from Ops Center)
            if (effectiveConnectionState is ConnectionState.Connected) {
                item {
                    AdvancedOperationsSection(viewModel = viewModel, connectionState = effectiveConnectionState, isSendingRemoteInput = isSendingRemoteInput, remoteInputStatus = remoteInputStatus)
                }
            }

            // Scan/Connect Section
            if (connectionState !is ConnectionState.Connected) {
                item {
                    ScanSection(
                        isScanning = connectionState is ConnectionState.Scanning,
                        onStartScan = { viewModel.startScan() },
                        onStopScan = { viewModel.stopScan() },
                        onConnectUsb = { viewModel.connectUsb() }
                    )
                }

                // Discovered Devices
                if (discoveredDevices.isNotEmpty()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Discovered Devices",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Showing CC1101 Plus devices only, including custom device names.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    items(discoveredDevices) { device ->
                        DeviceListItem(
                            device = device,
                            isConnecting = connectionState is ConnectionState.Connecting &&
                                    (connectionState as ConnectionState.Connecting).deviceName == device.name,
                            onClick = { viewModel.connectToDevice(device) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionStatusCard(
    connectionState: ConnectionState,
    connectedDevice: BaiDevice?,
    onDisconnect: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = when (connectionState) {
                is ConnectionState.Connected -> BaiAccent.copy(alpha = 0.1f)
                is ConnectionState.Connecting -> RiskMedium.copy(alpha = 0.1f)
                is ConnectionState.Error -> RiskHigh.copy(alpha = 0.1f)
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Status Icon
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(
                        when (connectionState) {
                            is ConnectionState.Connected -> BaiAccent
                            is ConnectionState.Connecting -> RiskMedium
                            is ConnectionState.Error -> RiskHigh
                            else -> MaterialTheme.colorScheme.secondary
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = when (connectionState) {
                        is ConnectionState.Connected -> Icons.Default.BluetoothConnected
                        is ConnectionState.Connecting -> Icons.Default.BluetoothSearching
                        is ConnectionState.Scanning -> Icons.Default.BluetoothSearching
                        is ConnectionState.Error -> Icons.Default.BluetoothDisabled
                        else -> Icons.Default.Bluetooth
                    },
                    contentDescription = null,
                    tint = Color.White
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            // Status Text
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when (connectionState) {
                        is ConnectionState.Connected -> "Connected"
                        is ConnectionState.Connecting -> "Connecting..."
                        is ConnectionState.Scanning -> "Scanning..."
                        is ConnectionState.Error -> "Error"
                        else -> "Disconnected"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when (connectionState) {
                        is ConnectionState.Connected -> connectedDevice?.name ?: connectionState.deviceName
                        is ConnectionState.Connecting -> connectionState.deviceName
                        is ConnectionState.Error -> connectionState.message
                        else -> "No device connected"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Disconnect Button
            if (connectionState is ConnectionState.Connected) {
                IconButton(onClick = onDisconnect) {
                    Icon(
                        Icons.Default.LinkOff,
                        contentDescription = "Disconnect",
                        tint = RiskHigh
                    )
                }
            }
        }
    }
}

@Composable
private fun BruceWifiConnectionCard(
    wifiState: WifiConnectionState,
    savedHost: String,
    savedPort: Int,
    onConnect: (String, Int) -> Unit,
    onDisconnect: () -> Unit
) {
    var hostInput by remember(savedHost) { mutableStateOf(savedHost) }
    var portInput by remember(savedPort) { mutableStateOf(savedPort.toString()) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val isConnected = wifiState is WifiConnectionState.Connected
    val isConnecting = wifiState is WifiConnectionState.Connecting

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isConnected) {
                BaiAccent.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bruce Wi-Fi Direct Link",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when (wifiState) {
                            is WifiConnectionState.Connected -> "Linked via Wi-Fi (${wifiState.ip})"
                            is WifiConnectionState.Connecting -> "Connecting to ${wifiState.ip}..."
                            is WifiConnectionState.Error -> wifiState.message
                            is WifiConnectionState.Disconnected -> "WebSocket + REST fast path (no BLE lag)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = when (wifiState) {
                            is WifiConnectionState.Connected -> BaiAccent
                            is WifiConnectionState.Error -> RiskHigh
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                if (isConnecting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = BaiAccent
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = hostInput,
                    onValueChange = {
                        hostInput = it
                        validationError = null
                    },
                    label = { Text("Bruce Host / IP") },
                    singleLine = true,
                    enabled = !isConnecting,
                    modifier = Modifier.weight(2f)
                )
                OutlinedTextField(
                    value = portInput,
                    onValueChange = { value ->
                        portInput = value.filter { it.isDigit() }
                        validationError = null
                    },
                    label = { Text("Port") },
                    singleLine = true,
                    enabled = !isConnecting,
                    isError = validationError != null,
                    modifier = Modifier.weight(1f)
                )
            }

            if (validationError != null) {
                Text(
                    text = validationError ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = RiskHigh
                )
            }

            // Quick presets for Bruce SoftAP and common LAN WebUI ports
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = {
                        hostInput = "192.168.4.1"
                        portInput = "80"
                        validationError = null
                    },
                    enabled = !isConnecting
                ) {
                    Text("AP 192.168.4.1")
                }
                TextButton(
                    onClick = {
                        portInput = "80"
                        validationError = null
                    },
                    enabled = !isConnecting
                ) {
                    Text(":80")
                }
                TextButton(
                    onClick = {
                        portInput = "8080"
                        validationError = null
                    },
                    enabled = !isConnecting
                ) {
                    Text(":8080")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isConnected) {
                    OutlinedButton(
                        onClick = onDisconnect,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Disconnect Wi-Fi")
                    }
                }
                Button(
                    onClick = {
                        val trimmedHost = hostInput.trim()
                        val parsedPort = portInput.toIntOrNull()
                        when {
                            trimmedHost.isEmpty() -> validationError = "Host cannot be empty"
                            parsedPort == null || parsedPort !in 1..65535 -> validationError = "Port must be 1..65535"
                            else -> onConnect(trimmedHost, parsedPort)
                        }
                    },
                    enabled = !isConnecting,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = BaiAccent)
                ) {
                    Text(if (isConnected) "Reconnect" else "Connect Wi-Fi")
                }
            }
        }
    }
}

@Composable
private fun DeviceInfoCard(
    deviceInfo: com.bai.studio.domain.model.DeviceInfo,
    storageInfo: com.bai.studio.domain.model.StorageInfo?
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                "Device Information",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            // Battery
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (deviceInfo.isCharging) Icons.Default.BatteryChargingFull
                        else Icons.Default.Battery5Bar,
                        contentDescription = null,
                        tint = when {
                            deviceInfo.batteryLevel > 50 -> BaiAccent
                            deviceInfo.batteryLevel > 20 -> RiskMedium
                            else -> RiskHigh
                        }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Battery")
                }
                Text(
                    "${deviceInfo.batteryLevel}%${if (deviceInfo.isCharging) " (Charging)" else ""}",
                    fontWeight = FontWeight.Medium
                )
            }

            Divider()

            // Firmware
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Memory, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Firmware")
                }
                Text(deviceInfo.firmwareVersion, fontWeight = FontWeight.Medium)
            }

            // Hardware Model & Antenna
            Divider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.SettingsInputAntenna, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("RF Antenna")
                }
                Text(deviceInfo.antennaType ?: "External High-Gain SMA", fontWeight = FontWeight.Medium)
            }

            // Wi-Fi Fast Path IP (if connected)
            deviceInfo.ipAddress?.let { ip ->
                Divider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Wifi, contentDescription = null, tint = BaiAccent)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Wi-Fi Fast Path")
                    }
                    Text(ip, fontWeight = FontWeight.Medium)
                }
            }

            // Storage
            storageInfo?.let { storage ->
                Divider()

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Storage, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Internal Storage")
                        }
                        Text(
                            "${formatBytes(storage.internalFree)} / ${formatBytes(storage.internalTotal)}",
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Storage progress bar
                    val usedPercent = if (storage.internalTotal > 0L) {
                        (1f - (storage.internalFree.toFloat() / storage.internalTotal.toFloat()))
                            .coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(
                        progress = usedPercent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = when {
                            usedPercent < 0.7f -> BaiAccent
                            usedPercent < 0.9f -> RiskMedium
                            else -> RiskHigh
                        },
                        trackColor = MaterialTheme.colorScheme.surface
                    )
                }

                if (storage.hasSdCard && storage.externalTotal != null) {
                    Spacer(modifier = Modifier.height(12.dp))

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.SdCard, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("SD Card")
                            }
                            Text(
                                "${formatBytes(storage.externalFree ?: 0)} / ${formatBytes(storage.externalTotal)}",
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        val sdUsedPercent = 1f - ((storage.externalFree ?: 0).toFloat() / storage.externalTotal.toFloat())
                        LinearProgressIndicator(
                            progress = sdUsedPercent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = when {
                                sdUsedPercent < 0.7f -> BaiAccent
                                sdUsedPercent < 0.9f -> RiskMedium
                                else -> RiskHigh
                            },
                            trackColor = MaterialTheme.colorScheme.surface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandAutomationStatusCard(
    connectionState: ConnectionState,
    cliStatus: CliCapabilityStatus,
    diagnostics: ConnectionDiagnosticsReport,
    autotuneStatus: CommandPipelineAutotuneStatus,
    firmwareCompatibility: FirmwareCompatibilityProfile,
    isRunningDiagnostics: Boolean,
    onRunDiagnostics: () -> Unit
) {
    val (title, detail, tint) = when {
        connectionState !is ConnectionState.Connected -> Triple(
            "Automation Channel",
            "Connect a CC1101 Plus to check CLI/automation readiness.",
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        cliStatus.level == CliCapabilityLevel.READY && cliStatus.supportsCli -> Triple(
            "Automation Ready",
            cliStatus.firmwareHint?.let { "CLI/RPC responsive ($it)." }
                ?: "CLI/RPC responsive and ready for autonomous command workflows.",
            BaiAccent
        )
        cliStatus.level == CliCapabilityLevel.READY && cliStatus.supportsRpc -> Triple(
            "RPC Ready (CLI Limited)",
            if (cliStatus.details.isNotBlank()) {
                "RPC automation is responsive. ${cliStatus.details}"
            } else {
                "RPC automation is responsive, but direct CLI commands are unavailable on this connection."
            },
            RiskMedium
        )
        cliStatus.level == CliCapabilityLevel.READY -> Triple(
            "Automation Ready",
            "Transport is responsive.",
            BaiAccent
        )
        cliStatus.level == CliCapabilityLevel.UNAVAILABLE -> Triple(
            "Automation Unavailable",
            cliStatus.details,
            RiskHigh
        )
        else -> Triple(
            "Probing Automation Channel",
            "Checking CLI/RPC transport capabilities...",
            RiskMedium
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = null,
                    tint = tint
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            FilledTonalButton(
                onClick = onRunDiagnostics,
                enabled = !isRunningDiagnostics
            ) {
                if (isRunningDiagnostics) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Running link diagnostics...")
                } else {
                    Icon(Icons.Default.BugReport, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Run Link Diagnostics")
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Divider()
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Compatibility Layer",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = buildString {
                    append("Firmware: ")
                    append(firmwareCompatibility.label)
                    append(" | Mode: ")
                    append(
                        when (firmwareCompatibility.transportMode) {
                            FirmwareTransportMode.CLI_AND_RPC -> "CLI + RPC"
                            FirmwareTransportMode.CLI_ONLY -> "CLI-only"
                            FirmwareTransportMode.RPC_ONLY -> "RPC-only"
                            FirmwareTransportMode.PROBING -> "Probing…"
                            FirmwareTransportMode.UNAVAILABLE -> "Unavailable"
                        }
                    )
                    append(" | Confidence: ")
                    append((firmwareCompatibility.confidence * 100f).toInt())
                    append('%')
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = firmwareCompatibility.notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))
            Divider()
            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "Connection Autotuner",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = buildString {
                    append("Profile: ")
                    append(autotuneStatus.profileLabel)
                    append(" | Success: ")
                    append((autotuneStatus.successRate * 100f).toInt())
                    append("% | Avg latency: ")
                    append(autotuneStatus.averageLatencyMs)
                    append("ms")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Retries cli=${autotuneStatus.cliRetryAttempts} rpc=${autotuneStatus.rpcRetryAttempts} write=${autotuneStatus.fileWriteRetryAttempts} | busy=${autotuneStatus.busySignals} disconnect=${autotuneStatus.disconnectSignals}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (diagnostics.checks.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "${diagnostics.summary} (${diagnostics.durationMs} ms)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                diagnostics.checks.forEach { check ->
                    val (icon, checkTint) = when (check.level) {
                        ConnectionCheckLevel.PASS -> Icons.Default.CheckCircle to BaiAccent
                        ConnectionCheckLevel.WARN -> Icons.Default.Warning to RiskMedium
                        ConnectionCheckLevel.FAIL -> Icons.Default.Error to RiskHigh
                        ConnectionCheckLevel.SKIPPED -> Icons.Default.RemoveCircleOutline to MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = checkTint,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${check.name}: ${check.detail}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteControlCard(
    isSendingRemoteInput: Boolean,
    statusText: String?,
    onSendButton: (DeviceRemoteButton, Boolean) -> Unit
) {
    val controlsEnabled = !isSendingRemoteInput
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Gamepad,
                    contentDescription = null,
                    tint = BaiPrimary
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Remote Buttons",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Direct CC1101 Plus button control over Bruce CLI",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            DPadRow {
                RemoteControlButton(
                    icon = Icons.Default.KeyboardArrowUp,
                    label = "Up",
                    enabled = controlsEnabled,
                    onClick = { onSendButton(DeviceRemoteButton.UP, false) }
                )
            }
            DPadRow {
                RemoteControlButton(
                    icon = Icons.Default.KeyboardArrowLeft,
                    label = "Left",
                    enabled = controlsEnabled,
                    onClick = { onSendButton(DeviceRemoteButton.LEFT, false) }
                )
                Spacer(modifier = Modifier.width(10.dp))
                RemoteControlButton(
                    icon = Icons.Default.Check,
                    label = "OK",
                    enabled = controlsEnabled,
                    onClick = { onSendButton(DeviceRemoteButton.OK, false) }
                )
                Spacer(modifier = Modifier.width(10.dp))
                RemoteControlButton(
                    icon = Icons.Default.KeyboardArrowRight,
                    label = "Right",
                    enabled = controlsEnabled,
                    onClick = { onSendButton(DeviceRemoteButton.RIGHT, false) }
                )
            }
            DPadRow {
                RemoteControlButton(
                    icon = Icons.Default.KeyboardArrowDown,
                    label = "Down",
                    enabled = controlsEnabled,
                    onClick = { onSendButton(DeviceRemoteButton.DOWN, false) }
                )
            }

            DPadRow {
                OutlinedButton(
                    onClick = { onSendButton(DeviceRemoteButton.BACK, false) },
                    enabled = controlsEnabled,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.ArrowBack, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Back")
                }
            }

            if (isSendingRemoteInput) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = BaiPrimary
                )
            }

            statusText?.let { status ->
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DPadRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

@Composable
private fun RemoteControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.widthIn(min = 86.dp)
    ) {
        Icon(icon, contentDescription = label)
        Spacer(modifier = Modifier.width(4.dp))
        Text(label)
    }
}

@Composable
private fun ScanSection(
    isScanning: Boolean,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectUsb: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Button(
            onClick = if (isScanning) onStopScan else onStartScan,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isScanning) RiskHigh else BaiPrimary
            )
        ) {
            if (isScanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = Color.White,
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Stop Scanning")
            } else {
                Icon(Icons.Default.BluetoothSearching, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Scan for CC1101 Plus")
            }
        }

        OutlinedButton(
            onClick = onConnectUsb,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Usb, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Connect via USB")
        }
    }
}

@Composable
private fun DeviceListItem(
    device: BaiDevice,
    isConnecting: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !isConnecting, onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(BaiPrimary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_bai_device),
                    contentDescription = "CC1101 Plus",
                    tint = Color.Unspecified,
                    modifier = Modifier.size(28.dp)
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (device.isConfirmedDevice) "CC1101 Plus signature detected" else "Unverified CC1101 Plus",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (device.isConfirmedDevice) BaiAccent else RiskMedium
                )
                Text(
                    text = device.address,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isConnecting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    color = BaiPrimary,
                    strokeWidth = 2.dp
                )
            } else {
                // Signal strength indicator
                val signalBars = when {
                    device.rssi >= -50 -> 4
                    device.rssi >= -60 -> 3
                    device.rssi >= -70 -> 2
                    else -> 1
                }
                Icon(
                    when (signalBars) {
                        4 -> Icons.Default.SignalCellular4Bar
                        else -> Icons.Default.SignalCellular4Bar
                    },
                    contentDescription = "Signal: $signalBars bars",
                    tint = BaiAccent.copy(alpha = signalBars / 4f)
                )
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        bytes < 1024 * 1024 * 1024 -> "${bytes / (1024 * 1024)} MB"
        else -> "${"%.1f".format(bytes.toFloat() / (1024 * 1024 * 1024))} GB"
    }
}

// ═══════════════════════════════════════════════════════════
// ADVANCED OPERATIONS (merged from Ops Center)
// ═══════════════════════════════════════════════════════════

private data class AdvMacroStep(val button: DeviceRemoteButton, val delayMs: Long, val longPress: Boolean)

@Composable
private fun AdvancedOperationsSection(
    viewModel: DeviceViewModel,
    connectionState: ConnectionState,
    isSendingRemoteInput: Boolean,
    remoteInputStatus: String?
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // Runbook state
    var runbookStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var runbookInFlight by remember { mutableStateOf(false) }

    // Macro state
    val macroSteps = remember { mutableStateListOf<AdvMacroStep>() }
    var macroName by rememberSaveable { mutableStateOf("macro_1") }
    var isRecording by rememberSaveable { mutableStateOf(false) }
    var longPressMode by rememberSaveable { mutableStateOf(false) }
    var lastRecordedAtMs by remember { mutableLongStateOf(0L) }
    var replayStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var replayJob by remember { mutableStateOf<Job?>(null) }
    var isReplaying by remember { mutableStateOf(false) }

    DisposableEffect(Unit) { onDispose { replayJob?.cancel() } }

    fun sendAndRecord(button: DeviceRemoteButton) {
        if (isRecording) {
            val now = System.currentTimeMillis()
            val delta = if (lastRecordedAtMs == 0L) 0L else (now - lastRecordedAtMs).coerceAtMost(5_000L)
            macroSteps.add(AdvMacroStep(button, delta, longPressMode))
            lastRecordedAtMs = now
        }
        scope.launch { viewModel.sendRemoteButtonAwait(button, longPressMode) }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Expandable Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Engineering, null, tint = BaiPrimary)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text("Advanced Operations", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("Runbooks, macros & diagnostics", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, "Toggle")
            }

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {

                    // ── RUNBOOKS ──
                    Text("Runbooks", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = BaiPrimary)

                    val runbooks = listOf(
                        Triple("Link Health Sweep", "Refresh telemetry + full diagnostics") {
                            scope.launch {
                                runbookInFlight = true
                                runbookStatus = "Running health sweep..."
                                viewModel.refreshDeviceInfo(); delay(250); viewModel.runConnectionDiagnostics()
                                runbookStatus = "Health sweep complete."
                                runbookInFlight = false
                            }; Unit
                        },
                        Triple("Input Smoke Test", "Send Back > Up > Down > OK sequence") {
                            if (connectionState !is ConnectionState.Connected) { runbookStatus = "Connect first."; return@Triple }
                            scope.launch {
                                runbookInFlight = true; runbookStatus = "Smoke testing..."
                                listOf(DeviceRemoteButton.BACK, DeviceRemoteButton.UP, DeviceRemoteButton.DOWN, DeviceRemoteButton.OK).forEach {
                                    viewModel.sendRemoteButtonAwait(it, false); delay(220)
                                }
                                runbookStatus = "Smoke test complete."; runbookInFlight = false
                            }; Unit
                        },
                        Triple("Recover & Scan", "Disconnect and restart scanning") {
                            scope.launch {
                                runbookInFlight = true; runbookStatus = "Recovering..."
                                viewModel.disconnect(); delay(350); viewModel.startScan()
                                runbookStatus = "Recovery scan started."; runbookInFlight = false
                            }; Unit
                        }
                    )

                    runbooks.forEach { (title, desc, action) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            FilledTonalButton(onClick = { action() }, enabled = !runbookInFlight) {
                                Text(if (runbookInFlight) "..." else "Run")
                            }
                        }
                    }

                    runbookStatus?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }

                    Divider()

                    // ── MACRO RECORDER ──
                    Text("Macro Recorder", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = BaiPrimary)

                    OutlinedTextField(
                        value = macroName, onValueChange = { macroName = it },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Macro Name") }
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Long Press Mode"); Switch(checked = longPressMode, onCheckedChange = { longPressMode = it })
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            if (isRecording) { isRecording = false; replayStatus = "Recorded ${macroSteps.size} steps." }
                            else { macroSteps.clear(); isRecording = true; lastRecordedAtMs = 0L; replayStatus = "Recording..." }
                        }) { Text(if (isRecording) "Stop" else "Record") }

                        OutlinedButton(onClick = { macroSteps.clear(); replayStatus = "Cleared." }) { Text("Clear") }

                        Button(onClick = {
                            if (isReplaying) { replayJob?.cancel(); isReplaying = false; replayStatus = "Cancelled." }
                            else if (macroSteps.isNotEmpty()) {
                                replayJob = scope.launch {
                                    isReplaying = true; replayStatus = "Replaying..."
                                    macroSteps.forEachIndexed { i, step ->
                                        if (!isActive) return@launch
                                        if (step.delayMs > 0L) delay(step.delayMs)
                                        replayStatus = "Step ${i + 1}/${macroSteps.size}: ${step.button.label}"
                                        viewModel.sendRemoteButtonAwait(step.button, step.longPress)
                                        delay(160)
                                    }
                                    replayStatus = "Done (${macroSteps.size} steps)."; isReplaying = false
                                }
                            }
                        }) { Text(if (isReplaying) "Stop" else "Replay") }
                    }

                    Text("${macroSteps.size} steps recorded", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    replayStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

                    // Mini D-pad for recording
                    if (isRecording) {
                        Divider()
                        Text("Tap buttons to record:", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                OutlinedButton(onClick = { sendAndRecord(DeviceRemoteButton.UP) }, enabled = !isSendingRemoteInput) { Text("UP") }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                OutlinedButton(onClick = { sendAndRecord(DeviceRemoteButton.LEFT) }, enabled = !isSendingRemoteInput) { Text("LEFT") }
                                OutlinedButton(onClick = { sendAndRecord(DeviceRemoteButton.OK) }, enabled = !isSendingRemoteInput) { Text("OK") }
                                OutlinedButton(onClick = { sendAndRecord(DeviceRemoteButton.RIGHT) }, enabled = !isSendingRemoteInput) { Text("RIGHT") }
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                OutlinedButton(onClick = { sendAndRecord(DeviceRemoteButton.BACK) }, enabled = !isSendingRemoteInput) { Text("BACK") }
                                OutlinedButton(onClick = { sendAndRecord(DeviceRemoteButton.DOWN) }, enabled = !isSendingRemoteInput) { Text("DOWN") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BruceFirmwareFlasherCard(
    selectedBoard: BruceBoardVariant,
    latestRelease: BruceReleaseInfo?,
    usbCandidates: List<Esp32UsbCandidate>,
    flashState: BruceFlashState,
    isDeviceConnected: Boolean,
    onSelectBoard: (BruceBoardVariant) -> Unit,
    onRefresh: () -> Unit,
    onFlashUsb: (Int?) -> Unit,
    onStageToSd: () -> Unit,
    onDismissStatus: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    var showConfirmDialog by remember { mutableStateOf(false) }

    val isBusy = flashState is BruceFlashState.CheckingRelease ||
        flashState is BruceFlashState.Downloading ||
        flashState is BruceFlashState.Flashing ||
        flashState is BruceFlashState.StagingToSd

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.SystemUpdateAlt,
                    contentDescription = null,
                    tint = BaiPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bruce Firmware Flasher",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Latest beta release (dev) from BruceDevices/firmware",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onRefresh, enabled = !isBusy) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Check Latest Bruce Release & USB"
                    )
                }
            }

            // Board Variant Selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BruceBoardVariant.entries.forEach { variant ->
                    FilterChip(
                        selected = selectedBoard == variant,
                        onClick = { if (!isBusy) onSelectBoard(variant) },
                        label = {
                            Text(
                                text = variant.displayName,
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        enabled = !isBusy
                    )
                }
            }

            // Release Metadata Box
            if (latestRelease != null) {
                val sizeMb = String.format(java.util.Locale.US, "%.2f MB", latestRelease.sizeBytes / (1024.0 * 1024.0))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AssistChip(
                                onClick = {},
                                label = {
                                    Text(
                                        text = "Beta ${latestRelease.tagName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = BaiAccent
                                    )
                                }
                            )
                            Text(
                                text = latestRelease.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "${latestRelease.assetName} • $sizeMb",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (flashState !is BruceFlashState.CheckingRelease) {
                Text(
                    text = "Tap Refresh to fetch latest beta Bruce release metadata.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // USB-C OTG Device Status
            val primaryUsb = usbCandidates.firstOrNull()
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Usb,
                    contentDescription = null,
                    tint = if (primaryUsb != null) BaiAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = primaryUsb?.displayName
                        ?: "No USB-C OTG ESP32-S3 detected (connect cable & tap Refresh)",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (primaryUsb != null) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }

            // Active Progress / Result Banner
            when (flashState) {
                is BruceFlashState.Idle -> Unit
                is BruceFlashState.CheckingRelease -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = BaiPrimary
                        )
                        Text(
                            text = "Checking latest stable Bruce release...",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                is BruceFlashState.Downloading -> {
                    val progress = if (flashState.totalBytes > 0L) {
                        (flashState.downloadedBytes.toFloat() / flashState.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    val dlMb = String.format(java.util.Locale.US, "%.2f", flashState.downloadedBytes / (1024.0 * 1024.0))
                    val totMb = if (flashState.totalBytes > 0L) {
                        String.format(java.util.Locale.US, "%.2f MB", flashState.totalBytes / (1024.0 * 1024.0))
                    } else "..."
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Downloading firmware: $dlMb / $totMb",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                            color = BaiPrimary
                        )
                    }
                }
                is BruceFlashState.Flashing -> {
                    val prog = flashState.progress
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = prog.message.ifBlank { "Flashing Bruce firmware..." },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        if (prog.stage == FlashStage.WRITING_FLASH && prog.totalBytes > 0) {
                            LinearProgressIndicator(
                                progress = { prog.fraction },
                                modifier = Modifier.fillMaxWidth(),
                                color = BaiAccent
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = BaiPrimary
                            )
                        }
                    }
                }
                is BruceFlashState.StagingToSd -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = flashState.message,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = BaiPrimary
                        )
                    }
                }
                is BruceFlashState.Success -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = BaiAccent.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = BaiAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = flashState.message,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = onDismissStatus, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                is BruceFlashState.Error -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = RiskHigh.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = RiskHigh,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = flashState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = RiskHigh,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = onDismissStatus, modifier = Modifier.size(24.dp)) {
                                Icon(Icons.Default.Close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            // Primary USB-C OTG Flash Action
            Button(
                onClick = { showConfirmDialog = true },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
            ) {
                Icon(Icons.Default.FlashOn, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (latestRelease != null) {
                        "Flash Bruce ${latestRelease.tagName} via USB-C"
                    } else {
                        "Download & Flash Latest Bruce via USB-C"
                    }
                )
            }

            // Secondary Actions: Stage to SD (when connected) + Web Flasher Fallback
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isDeviceConnected) {
                    OutlinedButton(
                        onClick = onStageToSd,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.SdStorage, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stage to SD", style = MaterialTheme.typography.labelMedium)
                    }
                }
                OutlinedButton(
                    onClick = { uriHandler.openUri("https://bruce.computer/flasher") },
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Web Flasher", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }

    if (showConfirmDialog) {
        val targetTag = latestRelease?.tagName ?: "latest beta"
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text("Flash Bruce $targetTag?") },
            text = {
                Text(
                    "This will download ${selectedBoard.assetName} from BruceDevices/firmware " +
                        "and flash it to your ${selectedBoard.displayName} over USB-C OTG at 0x00000.\n\n" +
                        "Tip: If auto-reset does not enter the bootloader, hold the center rotary button (IO0) and tap Reset."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        onFlashUsb(usbCandidates.firstOrNull()?.deviceId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                ) {
                    Text("Flash Now")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
