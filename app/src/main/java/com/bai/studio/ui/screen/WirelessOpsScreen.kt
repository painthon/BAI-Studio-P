@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.bai.studio.ui.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.ble.ActiveTransport
import com.bai.studio.ble.WiFiNetwork
import com.bai.studio.domain.model.SubGhzPayloadGenerator
import com.bai.studio.ui.theme.*
import com.bai.studio.ui.viewmodel.WirelessOpsViewModel

@Composable
fun WirelessOpsScreen(
    viewModel: WirelessOpsViewModel = hiltViewModel()
) {
    val activeTransport by viewModel.activeTransport.collectAsState()
    val selectedTab by viewModel.selectedTab.collectAsState()
    val wifiNetworks by viewModel.wifiNetworks.collectAsState()
    val portalFiles by viewModel.portalFiles.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val statusBanner by viewModel.statusBanner.collectAsState()
    val errorBanner by viewModel.errorBanner.collectAsState()
    val consoleLogs by viewModel.consoleLogs.collectAsState()
    val externalNrf24Enabled by viewModel.externalNrf24Enabled.collectAsState()

    val visibleTabs = remember(externalNrf24Enabled) {
        WirelessOpsViewModel.OpsSubTab.entries.filter {
            it != WirelessOpsViewModel.OpsSubTab.NRF24 || externalNrf24Enabled
        }
    }
    val effectiveTab = if (selectedTab == WirelessOpsViewModel.OpsSubTab.NRF24 && !externalNrf24Enabled) {
        WirelessOpsViewModel.OpsSubTab.WIFI
    } else {
        selectedTab
    }
    LaunchedEffect(externalNrf24Enabled, selectedTab) {
        if (selectedTab == WirelessOpsViewModel.OpsSubTab.NRF24 && !externalNrf24Enabled) {
            viewModel.selectTab(WirelessOpsViewModel.OpsSubTab.WIFI)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Header + Transport Pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    "Wireless Ops",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    "T-Embed CC1101 • Live Hardware Control",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val (badgeLabel, badgeColor) = when (activeTransport) {
                ActiveTransport.HYBRID -> "HYBRID" to BaiAccent
                ActiveTransport.USB -> "USB-C" to BaiAccent
                ActiveTransport.WIFI -> "WI-FI" to BaiAccent
                ActiveTransport.BLE -> "BLE" to BaiPrimary
                ActiveTransport.NONE -> "OFFLINE" to RiskHigh
            }
            Surface(
                color = badgeColor.copy(alpha = 0.18f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.6f))
            ) {
                Text(
                    badgeLabel,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = badgeColor
                )
            }
        }

        if (isBusy) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = BaiPrimary
            )
        }

        ScrollableTabRow(
            selectedTabIndex = visibleTabs.indexOf(effectiveTab).coerceAtLeast(0),
            edgePadding = 12.dp,
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
            contentColor = BaiPrimary
        ) {
            visibleTabs.forEach { tab ->
                Tab(
                    selected = effectiveTab == tab,
                    onClick = { viewModel.selectTab(tab) },
                    text = { Text(tab.label, fontWeight = FontWeight.SemiBold) }
                )
            }
        }

        statusBanner?.let { msg ->
            OpsBanner(text = msg, isError = false, onDismiss = { viewModel.clearBanners() })
        }
        errorBanner?.let { err ->
            OpsBanner(text = err, isError = true, onDismiss = { viewModel.clearBanners() })
        }

        Box(modifier = Modifier.weight(1f)) {
            when (effectiveTab) {
                WirelessOpsViewModel.OpsSubTab.WIFI -> WifiPortalSection(
                    networks = wifiNetworks,
                    portalFiles = portalFiles,
                    isBusy = isBusy,
                    onScanWifi = { viewModel.scanWifi() },
                    onScanHardwareBle = { viewModel.scanHardwareBle() },
                    onDeauthNetwork = { viewModel.deauthWifi(it) },
                    onDeauthBssid = { bssid, ch -> viewModel.deauthBssid(bssid, ch) },
                    onBeaconSpam = { ssid -> viewModel.startBeaconSpam(ssid) },
                    onStopBeacon = { viewModel.stopBeaconSpam() },
                    onStopWifi = { viewModel.stopWifiAttacks() },
                    onRefreshPortals = { viewModel.loadPortals() },
                    onLaunchPortal = { viewModel.launchEvilPortal(it) },
                    onStopPortal = { viewModel.stopEvilPortal() },
                    onDeployPortal = { name, heading, prompt, launch ->
                        viewModel.deployCustomPortal(
                            portalName = name,
                            heading = heading,
                            prompt = prompt,
                            launchAfterSave = launch
                        )
                    },
                    onStartBleSpam = { preset -> viewModel.startBleSpam(preset) },
                    onStopBleSpam = { viewModel.stopBleSpam() }
                )
                WirelessOpsViewModel.OpsSubTab.SUBGHZ -> SubGhzSynthSection(
                    isBusy = isBusy,
                    onScanSubGhz = { freq -> viewModel.scanSubGhz(freq) },
                    onStopSubGhz = { viewModel.stopSubGhz() },
                    onScanIr = { viewModel.scanInfrared() },
                    onScanNfc = { viewModel.scanNfc() },
                    onScanRfid = { viewModel.scanRfid() },
                    onReadIButton = { viewModel.readIButton() },
                    onDeBruijn = { proto, freq, tx -> viewModel.generateAndTransmitDeBruijn(proto, freq, tx) },
                    onPrinceton = { hex, freq, te, tx -> viewModel.generateAndTransmitPrinceton(hex, freq, te, tx) },
                    onIrSweep = { target, tx -> viewModel.generateAndTransmitIrSweep(target, tx) }
                )
                WirelessOpsViewModel.OpsSubTab.NRF24 -> Nrf24Section(
                    isBusy = isBusy,
                    onScanSpectrum = { viewModel.scanNrf24() },
                    onSniff = { ch -> viewModel.sniffNrf24(ch) },
                    onAttack = { addr -> viewModel.attackNrf24(addr) },
                    onStop = { viewModel.stopNrf24() }
                )
                WirelessOpsViewModel.OpsSubTab.HARDWARE -> LedConsoleSection(
                    logs = consoleLogs,
                    isBusy = isBusy,
                    onSetLed = { r, g, b, idx -> viewModel.setLedColor(r, g, b, idx) },
                    onRunCommand = { viewModel.executeRawCommand(it) },
                    onClearConsole = { viewModel.clearConsole() }
                )
            }
        }
    }
}

@Composable
private fun OpsBanner(
    text: String,
    isError: Boolean,
    onDismiss: () -> Unit
) {
    val bg = if (isError) RiskHigh.copy(alpha = 0.2f) else BaiAccent.copy(alpha = 0.16f)
    val fg = if (isError) RiskHigh else BaiAccent
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        color = bg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, fg.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (isError) Icons.Default.Error else Icons.Default.CheckCircle,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text, color = Color.White, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = fg, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun WifiPortalSection(
    networks: List<WiFiNetwork>,
    portalFiles: List<String>,
    isBusy: Boolean,
    onScanWifi: () -> Unit,
    onScanHardwareBle: () -> Unit,
    onDeauthNetwork: (WiFiNetwork) -> Unit,
    onDeauthBssid: (String, Int?) -> Unit,
    onBeaconSpam: (String?) -> Unit,
    onStopBeacon: () -> Unit,
    onStopWifi: () -> Unit,
    onRefreshPortals: () -> Unit,
    onLaunchPortal: (String) -> Unit,
    onStopPortal: () -> Unit,
    onDeployPortal: (String, String, String, Boolean) -> Unit,
    onStartBleSpam: (String) -> Unit,
    onStopBleSpam: () -> Unit
) {
    var beaconSsid by remember { mutableStateOf("") }
    var manualBssid by remember { mutableStateOf("") }
    var manualChannel by remember { mutableStateOf("") }
    var portalFile by remember { mutableStateOf("wifi_update") }
    var portalHeading by remember { mutableStateOf("Router Firmware Update") }
    var portalPrompt by remember { mutableStateOf("Confirm WPA2 passphrase to complete router configuration.") }
    var pendingDeauthNetwork by remember { mutableStateOf<WiFiNetwork?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Wi-Fi Attack & Scan Controls", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = onScanWifi,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                        ) {
                            Icon(Icons.Default.WifiFind, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Scan APs (${networks.size})")
                        }
                        FilledTonalButton(
                            onClick = onScanHardwareBle,
                            enabled = !isBusy
                        ) {
                            Icon(Icons.Default.BluetoothSearching, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("BLE")
                        }
                        OutlinedButton(onClick = onStopWifi, enabled = !isBusy) {
                            Icon(Icons.Default.Stop, null, tint = RiskHigh, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Stop", color = RiskHigh)
                        }
                    }

                    OutlinedTextField(
                        value = beaconSsid,
                        onValueChange = { beaconSsid = it },
                        label = { Text("Beacon Spam SSID (optional / random if blank)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { onBeaconSpam(beaconSsid.takeIf { it.isNotBlank() }) },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Start Beacon")
                        }
                        OutlinedButton(onClick = onStopBeacon, enabled = !isBusy, modifier = Modifier.weight(1f)) {
                            Text("Stop Beacon")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = manualBssid,
                            onValueChange = { manualBssid = it },
                            label = { Text("BSSID (AA:BB:CC:DD:EE:FF)") },
                            singleLine = true,
                            modifier = Modifier.weight(2f)
                        )
                        OutlinedTextField(
                            value = manualChannel,
                            onValueChange = { ch -> manualChannel = ch.filter { it.isDigit() } },
                            label = { Text("CH") },
                            singleLine = true,
                            modifier = Modifier.weight(0.8f)
                        )
                    }
                    Button(
                        onClick = { onDeauthBssid(manualBssid, manualChannel.toIntOrNull()) },
                        enabled = !isBusy && manualBssid.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = RiskHigh)
                    ) {
                        Text("Deauth Target BSSID")
                    }
                }
            }
        }

        // BLE Advertising Spam quick bar
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("BLE Advertising Spam", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf("ios" to "iOS", "android" to "Android", "windows" to "Windows").forEach { (arg, label) ->
                            FilledTonalButton(
                                onClick = { onStartBleSpam(arg) },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                        OutlinedButton(onClick = onStopBleSpam, enabled = !isBusy) {
                            Text("Stop", color = RiskHigh)
                        }
                    }
                }
            }
        }

        // Evil Portal Card
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Evil Portals (/sdcard/portals)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row {
                            IconButton(onClick = onRefreshPortals) { Icon(Icons.Default.Refresh, "Refresh Portals") }
                            TextButton(onClick = onStopPortal, enabled = !isBusy) { Text("Stop", color = RiskHigh) }
                        }
                    }

                    if (portalFiles.isNotEmpty()) {
                        portalFiles.forEach { fileName ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(fileName, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                FilledTonalButton(onClick = { onLaunchPortal(fileName) }, enabled = !isBusy) {
                                    Text("Launch")
                                }
                            }
                        }
                        HorizontalDivider()
                    } else {
                        Text(
                            "No HTML portals listed yet on /sdcard/portals. Create & deploy one below:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    OutlinedTextField(
                        value = portalFile,
                        onValueChange = { portalFile = it },
                        label = { Text("Portal Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = portalHeading,
                        onValueChange = { portalHeading = it },
                        label = { Text("Portal Heading") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = portalPrompt,
                        onValueChange = { portalPrompt = it },
                        label = { Text("Captive Prompt Text") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { onDeployPortal(portalFile, portalHeading, portalPrompt, false) },
                            enabled = !isBusy && portalFile.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Save HTML")
                        }
                        Button(
                            onClick = { onDeployPortal(portalFile, portalHeading, portalPrompt, true) },
                            enabled = !isBusy && portalFile.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                        ) {
                            Text("Save & Launch")
                        }
                    }
                }
            }
        }

        if (networks.isNotEmpty()) {
            item {
                Text(
                    "DISCOVERED ACCESS POINTS (${networks.size})",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(networks, key = { it.bssid }) { net ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                net.ssid.ifBlank { "<Hidden SSID>" },
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${net.bssid} • CH ${net.channel} • ${net.rssi} dBm • ${net.encryption}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FilledTonalButton(
                            onClick = { pendingDeauthNetwork = net },
                            enabled = !isBusy,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = RiskHigh.copy(alpha = 0.2f),
                                contentColor = RiskHigh
                            )
                        ) {
                            Text("Deauth")
                        }
                    }
                }
            }
        }
    }

    pendingDeauthNetwork?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeauthNetwork = null },
            title = { Text("Confirm Deauth") },
            text = {
                Text("Send IEEE 802.11 deauthentication frames to ${target.ssid.ifBlank { target.bssid }} (${target.bssid} on channel ${target.channel})?")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeauthNetwork = null
                        onDeauthNetwork(target)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RiskHigh)
                ) {
                    Text("Transmit Deauth")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeauthNetwork = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SubGhzSynthSection(
    isBusy: Boolean,
    onScanSubGhz: (Long?) -> Unit,
    onStopSubGhz: () -> Unit,
    onScanIr: () -> Unit,
    onScanNfc: () -> Unit,
    onScanRfid: () -> Unit,
    onReadIButton: () -> Unit,
    onDeBruijn: (SubGhzPayloadGenerator.DeBruijnProtocol, Long, Boolean) -> Unit,
    onPrinceton: (String, Long, Int, Boolean) -> Unit,
    onIrSweep: (com.bai.studio.domain.model.IrPayloadGenerator.SweepTarget, Boolean) -> Unit
) {
    var selectedProtocol by remember { mutableStateOf(SubGhzPayloadGenerator.DeBruijnProtocol.CAME_12BIT) }
    var selectedIrTarget by remember { mutableStateOf(com.bai.studio.domain.model.IrPayloadGenerator.SweepTarget.TV_POWER) }
    var freqMhzText by remember { mutableStateOf("433.92") }
    var frequencyHz by remember { mutableStateOf(433_920_000L) }
    var princetonHex by remember { mutableStateOf("A5F012") }
    var princetonTe by remember { mutableStateOf("350") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Hardware Scanners (CC1101 / IR / PN532 / RFID)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "Auto / Analyzer" to null,
                        "315 MHz" to 315_000_000L,
                        "433.92 MHz" to 433_920_000L,
                        "868.35 MHz" to 868_350_000L,
                        "915 MHz" to 915_000_000L
                    ).forEach { (label, hz) ->
                        FilterChip(
                            selected = hz == frequencyHz,
                            onClick = {
                                if (hz != null) {
                                    frequencyHz = hz
                                    freqMhzText = String.format(java.util.Locale.US, "%.2f", hz / 1_000_000.0)
                                }
                                onScanSubGhz(hz)
                            },
                            label = { Text(label) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { onScanSubGhz(frequencyHz) },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                    ) {
                        Text("Scan Sub-GHz")
                    }
                    OutlinedButton(onClick = onStopSubGhz, enabled = !isBusy) {
                        Text("Stop RX", color = RiskHigh)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(onClick = onScanIr, enabled = !isBusy, modifier = Modifier.weight(1f)) {
                        Text("IR RX")
                    }
                    FilledTonalButton(onClick = onScanNfc, enabled = !isBusy, modifier = Modifier.weight(1f)) {
                        Text("NFC")
                    }
                    FilledTonalButton(onClick = onScanRfid, enabled = !isBusy, modifier = Modifier.weight(1f)) {
                        Text("RFID")
                    }
                    FilledTonalButton(onClick = onReadIButton, enabled = !isBusy, modifier = Modifier.weight(1f)) {
                        Text("iBtn")
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("De Bruijn Fixed-Code RF Sweep", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "Generates an FKM B(2, n) binary bit-stream in a single `.sub` RAW transmission (${selectedProtocol.totalCombinations} key codes, ${selectedProtocol.totalStreamBits} bits).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SubGhzPayloadGenerator.DeBruijnProtocol.entries.forEach { proto ->
                    val selected = proto == selectedProtocol
                    Card(
                        onClick = {
                            selectedProtocol = proto
                            frequencyHz = proto.defaultFrequencyHz
                            freqMhzText = String.format(java.util.Locale.US, "%.2f", proto.defaultFrequencyHz / 1_000_000.0)
                        },
                        colors = CardDefaults.cardColors(
                            containerColor = if (selected) BaiPrimary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface
                        ),
                        border = if (selected) BorderStroke(1.dp, BaiPrimary) else null
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(proto.displayName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${proto.bitWidth}-bit (${proto.totalCombinations} codes) • TE ${proto.teUs}us",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                "${proto.defaultFrequencyHz / 1_000_000} MHz",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) BaiPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = freqMhzText,
                    onValueChange = { raw ->
                        freqMhzText = raw
                        raw.toDoubleOrNull()?.let { mhz ->
                            val hz = (mhz * 1_000_000.0).toLong()
                            if (hz in 300_000_000L..928_000_000L) frequencyHz = hz
                        }
                    },
                    label = { Text("Carrier Frequency (MHz)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onDeBruijn(selectedProtocol, frequencyHz, false) },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save .sub")
                    }
                    Button(
                        onClick = { onDeBruijn(selectedProtocol, frequencyHz, true) },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                    ) {
                        Text("Synthesize & TX")
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("24-bit Princeton Key Forge", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = princetonHex,
                        onValueChange = { princetonHex = it.uppercase().take(8) },
                        label = { Text("24-bit Hex Key") },
                        singleLine = true,
                        modifier = Modifier.weight(1.5f)
                    )
                    OutlinedTextField(
                        value = princetonTe,
                        onValueChange = { v -> princetonTe = v.filter { it.isDigit() } },
                        label = { Text("TE (us)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onPrinceton(princetonHex, frequencyHz, princetonTe.toIntOrNull() ?: 350, false) },
                        enabled = !isBusy && princetonHex.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save Key")
                    }
                    Button(
                        onClick = { onPrinceton(princetonHex, frequencyHz, princetonTe.toIntOrNull() ?: 350, true) },
                        enabled = !isBusy && princetonHex.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = BaiAccent)
                    ) {
                        Text("Forge & TX", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Universal IR Power Sweep (38 kHz)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    selectedIrTarget.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    com.bai.studio.domain.model.IrPayloadGenerator.SweepTarget.entries.forEach { target ->
                        FilterChip(
                            selected = selectedIrTarget == target,
                            onClick = { selectedIrTarget = target },
                            label = { Text(target.displayName) }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { onIrSweep(selectedIrTarget, false) },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save .ir")
                    }
                    Button(
                        onClick = { onIrSweep(selectedIrTarget, true) },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                    ) {
                        Text("Sweep & TX")
                    }
                }
            }
        }
    }
}

@Composable
private fun Nrf24Section(
    isBusy: Boolean,
    onScanSpectrum: () -> Unit,
    onSniff: (Int?) -> Unit,
    onAttack: (String) -> Unit,
    onStop: () -> Unit
) {
    var channelText by remember { mutableStateOf("") }
    var targetAddress by remember { mutableStateOf("AA:BB:CC:DD:EE") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("2.4 GHz nRF24 Scanner & Sniffer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = channelText,
                    onValueChange = { ch -> channelText = ch.filter { it.isDigit() } },
                    label = { Text("RF Channel 0..125 (blank = sweep)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = onScanSpectrum,
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("2.4G Scan")
                    }
                    Button(
                        onClick = { onSniff(channelText.toIntOrNull()) },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                    ) {
                        Text("nRF24 Sniff")
                    }
                    OutlinedButton(onClick = onStop, enabled = !isBusy) {
                        Text("Stop", color = RiskHigh)
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("MouseJack Keystroke Injector", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = targetAddress,
                    onValueChange = { targetAddress = it },
                    label = { Text("Target Address (e.g. AA:BB:CC:DD:EE)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onAttack(targetAddress) },
                    enabled = !isBusy && targetAddress.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = RiskHigh)
                ) {
                    Text("Launch MouseJack Injection")
                }
            }
        }
    }
}

@Composable
private fun LedConsoleSection(
    logs: List<WirelessOpsViewModel.ConsoleEntry>,
    isBusy: Boolean,
    onSetLed: (Int, Int, Int, Int?) -> Unit,
    onRunCommand: (String) -> Unit,
    onClearConsole: () -> Unit
) {
    var selectedLedIndex by remember { mutableStateOf<Int?>(null) }
    var red by remember { mutableFloatStateOf(255f) }
    var green by remember { mutableFloatStateOf(107f) }
    var blue by remember { mutableFloatStateOf(0f) }
    var cliInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("T-Embed 8x WS2812 Ring Control", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { red = 0f; green = 0f; blue = 0f; onSetLed(0, 0, 0, selectedLedIndex) }) { Text("Off") }
                    TextButton(onClick = { red = 0f; green = 255f; blue = 209f; onSetLed(0, 255, 209, selectedLedIndex) }) { Text("Cyan") }
                    TextButton(onClick = { red = 255f; green = 107f; blue = 0f; onSetLed(255, 107, 0, selectedLedIndex) }) { Text("BAI-Studio") }
                    TextButton(onClick = { red = 255f; green = 24f; blue = 24f; onSetLed(255, 24, 24, selectedLedIndex) }) { Text("Alert") }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = selectedLedIndex == null,
                        onClick = { selectedLedIndex = null },
                        label = { Text("All") }
                    )
                    (0..7).forEach { idx ->
                        FilterChip(
                            selected = selectedLedIndex == idx,
                            onClick = { selectedLedIndex = idx },
                            label = { Text("#$idx") }
                        )
                    }
                }

                Text("R:${red.toInt()} G:${green.toInt()} B:${blue.toInt()}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                Slider(value = red, onValueChange = { red = it }, valueRange = 0f..255f)
                Slider(value = green, onValueChange = { green = it }, valueRange = 0f..255f)
                Slider(value = blue, onValueChange = { blue = it }, valueRange = 0f..255f)

                Button(
                    onClick = { onSetLed(red.toInt(), green.toInt(), blue.toInt(), selectedLedIndex) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Apply Ring Color")
                }
            }
        }

        Card(
            modifier = Modifier.weight(1f),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0A0E14))
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Live CLI / WebSocket Feed", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onClearConsole) { Text("Clear") }
                }

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(logs, key = { it.id }) { entry ->
                        Text(
                            text = "[${entry.timestamp}] [${entry.source}] ${entry.message}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = if (entry.isError) RiskHigh else BaiAccent
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = cliInput,
                        onValueChange = { cliInput = it },
                        label = { Text("Bruce CLI command") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            onRunCommand(cliInput)
                            cliInput = ""
                        },
                        enabled = !isBusy && cliInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary)
                    ) {
                        Text("Run")
                    }
                }
            }
        }
    }
}
