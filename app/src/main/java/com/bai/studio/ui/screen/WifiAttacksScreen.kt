package com.bai.studio.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.ui.theme.BaiAccent
import com.bai.studio.ui.theme.BaiBackdropBrush
import com.bai.studio.ui.theme.BaiPrimary
import com.bai.studio.ui.theme.RiskHigh
import com.bai.studio.ui.viewmodel.BruceAttacksViewModel

@Composable
fun WifiAttacksScreen(
    viewModel: BruceAttacksViewModel = hiltViewModel()
) {
    val activeTransport by viewModel.activeTransport.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val statusBanner by viewModel.statusBanner.collectAsState()
    val errorBanner by viewModel.errorBanner.collectAsState()
    val networks by viewModel.wifiNetworks.collectAsState()
    val portals by viewModel.portalFiles.collectAsState()
    val logs by viewModel.consoleLogs.collectAsState()

    val listState = rememberLazyListState()

    // Karma configuration
    var karmaHopMs by rememberSaveable { mutableStateOf("2000") }
    var karmaDeauthMs by rememberSaveable { mutableStateOf("30000") }
    var karmaThreshold by rememberSaveable { mutableStateOf("3") }
    var karmaDelayMs by rememberSaveable { mutableStateOf("2000") }
    var karmaPortal by rememberSaveable { mutableStateOf("") }

    // Target attack configuration
    var targetSsid by rememberSaveable { mutableStateOf("") }
    var targetBssid by rememberSaveable { mutableStateOf("") }
    var targetChannel by rememberSaveable { mutableStateOf("6") }

    // Enhanced deauth
    var deauthMode by rememberSaveable { mutableStateOf("all") }
    var deauthClientMac by rememberSaveable { mutableStateOf("") }

    // Beacon SPAM
    var beaconMode by rememberSaveable { mutableStateOf("funny") }
    var beaconCustom by rememberSaveable { mutableStateOf("") }

    // Evil Portal
    var portalName by rememberSaveable { mutableStateOf("portal") }
    var portalGateway by rememberSaveable { mutableStateOf("192.168.4.1") }
    var portalPasswordMode by rememberSaveable { mutableStateOf(false) }

    // NetCut
    var netcutTargetIp by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BaiBackdropBrush)
    ) {
        BruceAttackHeader(
            title = "Wi-Fi Attacks (Bruce Beta)",
            subtitle = "Karma, Deauth, Beacon SPAM, Evil Portal, Handshake & LAN",
            activeTransport = activeTransport,
            isBusy = isBusy,
            statusBanner = statusBanner,
            errorBanner = errorBanner,
            onDismissBanner = { viewModel.clearBanners() }
        )

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Emergency Stop All
            item {
                Button(
                    onClick = { viewModel.stopAllWifi() },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Stop All Wi-Fi Attacks", fontWeight = FontWeight.Bold)
                }
            }

            // 1. Karma Attack
            item {
                BruceSectionCard(
                    title = "Karma Attack",
                    subtitle = "Probe-response AP & auto Evil Portal (karma_attack.cpp)"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = karmaHopMs,
                            onValueChange = { karmaHopMs = it.filter(Char::isDigit) },
                            label = { Text("Hop (ms)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = karmaDeauthMs,
                            onValueChange = { karmaDeauthMs = it.filter(Char::isDigit) },
                            label = { Text("Deauth (ms)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = karmaThreshold,
                            onValueChange = { karmaThreshold = it.filter(Char::isDigit) },
                            label = { Text("Threshold") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = karmaDelayMs,
                            onValueChange = { karmaDelayMs = it.filter(Char::isDigit) },
                            label = { Text("Portal Delay (ms)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = karmaPortal,
                        onValueChange = { karmaPortal = it },
                        label = { Text("Portal Template (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.startKarmaAttack(
                                    hopMs = karmaHopMs.toIntOrNull() ?: 2000,
                                    deauthMs = karmaDeauthMs.toIntOrNull() ?: 30000,
                                    threshold = karmaThreshold.toIntOrNull() ?: 3,
                                    autoPortalDelayMs = karmaDelayMs.toIntOrNull() ?: 2000,
                                    portalName = karmaPortal.ifBlank { null }
                                )
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary),
                            modifier = Modifier.weight(1f)
                        ) { Text("Start Karma") }
                        OutlinedButton(
                            onClick = { viewModel.stopKarmaAttack() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Stop Karma") }
                    }
                }
            }

            // 2. Target Attacks + AP Scan
            item {
                BruceSectionCard(
                    title = "Target Attacks",
                    subtitle = "Scan APs or enter target SSID / BSSID / Channel"
                ) {
                    OutlinedButton(
                        onClick = { viewModel.scanWifi() },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.WifiFind, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Scan Nearby APs (${networks.size})")
                    }
                    if (networks.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(networks.take(15)) { ap ->
                                FilterChip(
                                    selected = targetBssid.equals(ap.bssid, ignoreCase = true),
                                    onClick = {
                                        targetSsid = ap.ssid
                                        targetBssid = ap.bssid
                                        targetChannel = ap.channel.toString()
                                    },
                                    label = { Text("${ap.ssid.ifBlank { "<Hidden>" }} (ch${ap.channel})") }
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = targetSsid,
                            onValueChange = { targetSsid = it },
                            label = { Text("Target SSID") },
                            singleLine = true,
                            modifier = Modifier.weight(1.3f)
                        )
                        OutlinedTextField(
                            value = targetChannel,
                            onValueChange = { targetChannel = it.filter(Char::isDigit) },
                            label = { Text("Ch") },
                            singleLine = true,
                            modifier = Modifier.weight(0.5f)
                        )
                    }
                    OutlinedTextField(
                        value = targetBssid,
                        onValueChange = { targetBssid = it },
                        label = { Text("Target BSSID (AA:BB:CC:DD:EE:FF)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val ch = targetChannel.toIntOrNull()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.startDeauth(targetBssid, ch) },
                            enabled = !isBusy && targetBssid.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                            modifier = Modifier.weight(1f)
                        ) { Text("Deauth") }
                        Button(
                            onClick = { viewModel.captureHandshake(targetBssid, ch) },
                            enabled = !isBusy && targetBssid.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("Handshake") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.clonePortal(targetSsid, ch, withDeauth = false, withVerify = false) },
                            enabled = !isBusy && targetSsid.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("Clone") }
                        OutlinedButton(
                            onClick = { viewModel.clonePortal(targetSsid, ch, withDeauth = true, withVerify = false) },
                            enabled = !isBusy && targetSsid.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("Deauth+Clone") }
                        OutlinedButton(
                            onClick = { viewModel.clonePortal(targetSsid, ch, withDeauth = true, withVerify = true) },
                            enabled = !isBusy && targetSsid.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("+Verify") }
                    }
                }
            }

            // 3. Deauth Flood & Enhanced Deauth
            item {
                BruceSectionCard(
                    title = "Deauth Flood & Enhanced Deauth",
                    subtitle = "All-AP flood, single station, all clients, or target list"
                ) {
                    Button(
                        onClick = { viewModel.startDeauthFlood() },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Start Deauth Flood (All APs)") }

                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val modes = listOf("all" to "All Clients", "single" to "Single Station", "list" to "Target List")
                        items(modes) { (id, label) ->
                            FilterChip(
                                selected = deauthMode == id,
                                onClick = { deauthMode = id },
                                label = { Text(label) }
                            )
                        }
                    }
                    if (deauthMode == "single") {
                        OutlinedTextField(
                            value = deauthClientMac,
                            onValueChange = { deauthClientMac = it },
                            label = { Text("Station MAC (AA:BB:CC:DD:EE:FF)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.startEnhancedDeauth(
                                mode = deauthMode,
                                targetMac = deauthClientMac.ifBlank { null },
                                channel = targetChannel.toIntOrNull()
                            )
                        },
                        enabled = !isBusy && (deauthMode != "single" || deauthClientMac.isNotBlank()),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Launch Enhanced Deauth") }
                }
            }

            // 4. Beacon SPAM
            item {
                BruceSectionCard(
                    title = "Beacon SPAM",
                    subtitle = "Funny, Rick Roll, Random, Single SSID, or Custom file"
                ) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val modes = listOf(
                            "funny" to "Funny",
                            "rickroll" to "Rick Roll",
                            "random" to "Random",
                            "single" to "Single SSID",
                            "file" to "Custom File"
                        )
                        items(modes) { (id, label) ->
                            FilterChip(
                                selected = beaconMode == id,
                                onClick = { beaconMode = id },
                                label = { Text(label) }
                            )
                        }
                    }
                    if (beaconMode == "single" || beaconMode == "file") {
                        OutlinedTextField(
                            value = beaconCustom,
                            onValueChange = { beaconCustom = it },
                            label = { Text(if (beaconMode == "single") "Base SSID" else "SSID List Path") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.startBeaconSpam(beaconMode, beaconCustom.ifBlank { null }) },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary),
                            modifier = Modifier.weight(1f)
                        ) { Text("Start Beacon SPAM") }
                        OutlinedButton(
                            onClick = { viewModel.stopBeaconSpam() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Stop") }
                    }
                }
            }

            // 5. Evil Portal
            item {
                BruceSectionCard(
                    title = "Evil Portal",
                    subtitle = "Host captive portal from /sdcard/portals"
                ) {
                    OutlinedButton(
                        onClick = { viewModel.loadPortals() },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Refresh /sdcard/portals (${portals.size})") }
                    if (portals.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(portals) { p ->
                                FilterChip(
                                    selected = portalName == p,
                                    onClick = { portalName = p },
                                    label = { Text(p) }
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = portalName,
                            onValueChange = { portalName = it },
                            label = { Text("Portal Name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = portalGateway,
                            onValueChange = { portalGateway = it },
                            label = { Text("Gateway IP") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = portalPasswordMode,
                            onCheckedChange = { portalPasswordMode = it }
                        )
                        Text("Password Mode (verify WPA2 key)", color = Color.White)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.startEvilPortal(portalName, portalGateway.ifBlank { null }, portalPasswordMode) },
                            enabled = !isBusy && portalName.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = BaiAccent),
                            modifier = Modifier.weight(1f)
                        ) { Text("Start Portal") }
                        OutlinedButton(
                            onClick = { viewModel.stopEvilPortal() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Stop Portal") }
                    }
                }
            }

            // 6. Recon & LAN Tools
            item {
                BruceSectionCard(
                    title = "Recon, Sniffer & LAN Tools",
                    subtitle = "Native CLI (sniffer, arp) & Bruce Beta Wi-Fi utilities"
                ) {
                    OutlinedTextField(
                        value = netcutTargetIp,
                        onValueChange = { netcutTargetIp = it },
                        label = { Text("NetCut Target IP (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.startWifiSniffer() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Sniffer") }
                        Button(
                            onClick = { viewModel.scanArpHosts() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("ARP Scan") }
                        Button(
                            onClick = { viewModel.startNetCut(netcutTargetIp.ifBlank { null }) },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("NetCut") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.startChannelAnalyzer() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Ch Analyzer") }
                        OutlinedButton(
                            onClick = { viewModel.startJamDetect() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Jam Detect") }
                        OutlinedButton(
                            onClick = { viewModel.startWifite() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("WiFite") }
                    }
                }
            }

            item {
                BruceLiveLogCard(logs = logs, onClear = { viewModel.clearLogs() })
            }
        }
    }
}
