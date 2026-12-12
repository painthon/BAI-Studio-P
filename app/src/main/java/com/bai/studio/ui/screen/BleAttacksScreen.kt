package com.bai.studio.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Stop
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
fun BleAttacksScreen(
    viewModel: BruceAttacksViewModel = hiltViewModel()
) {
    val activeTransport by viewModel.activeTransport.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val statusBanner by viewModel.statusBanner.collectAsState()
    val errorBanner by viewModel.errorBanner.collectAsState()
    val logs by viewModel.consoleLogs.collectAsState()

    val listState = rememberLazyListState()

    // BLE Spam configuration
    var spamTarget by rememberSaveable { mutableStateOf("all") }
    var advMs by rememberSaveable { mutableStateOf("100") }
    var gapMs by rememberSaveable { mutableStateOf("20") }
    var txPower by rememberSaveable { mutableStateOf("9") }
    var macRandom by rememberSaveable { mutableStateOf(true) }

    // BLE Suite
    var suitePopupMode by rememberSaveable { mutableStateOf("Regular") }
    var suiteCustomText by rememberSaveable { mutableStateOf("") }

    // BadBLE & iBeacon
    var badBleScript by rememberSaveable { mutableStateOf("/sdcard/badusb/payload.txt") }
    var beaconName by rememberSaveable { mutableStateOf("Bruce") }
    var beaconUuid by rememberSaveable { mutableStateOf("e4c159a0-8c82-11e6-bdf4-0800200c9a66") }
    var beaconMajor by rememberSaveable { mutableStateOf("76") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BaiBackdropBrush)
    ) {
        BruceAttackHeader(
            title = "Bluetooth & BLE Attacks",
            subtitle = "BLE Spam, BLE Suite Exploits, BadBLE, iBeacon & Sniffer",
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
            item {
                Button(
                    onClick = { viewModel.stopAllBle() },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Stop All BLE Attacks", fontWeight = FontWeight.Bold)
                }
            }

            // 1. BLE Spam
            item {
                BruceSectionCard(
                    title = "BLE Spam (ble_spam.cpp)",
                    subtitle = "Apple, Windows Swift Pair, Android Fast Pair, Samsung, or All"
                ) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val targets = listOf(
                            "all" to "All / Mixed",
                            "apple" to "Apple",
                            "windows" to "Windows",
                            "android" to "Android Fast Pair",
                            "samsung" to "Samsung"
                        )
                        items(targets) { (id, label) ->
                            FilterChip(
                                selected = spamTarget == id,
                                onClick = { spamTarget = id },
                                label = { Text(label) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = advMs,
                            onValueChange = { advMs = it.filter(Char::isDigit) },
                            label = { Text("Adv ms") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = gapMs,
                            onValueChange = { gapMs = it.filter(Char::isDigit) },
                            label = { Text("Gap ms") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = txPower,
                            onValueChange = { txPower = it },
                            label = { Text("TX dBm") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = macRandom, onCheckedChange = { macRandom = it })
                        Text("Randomize BLE MAC", color = Color.White)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.startBleSpam(
                                    target = spamTarget,
                                    advMs = advMs.toIntOrNull() ?: 100,
                                    gapMs = gapMs.toIntOrNull() ?: 20,
                                    txPowerDbm = txPower.toIntOrNull() ?: 9,
                                    macRandom = macRandom
                                )
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary),
                            modifier = Modifier.weight(1f)
                        ) { Text("Start BLE Spam") }
                        OutlinedButton(
                            onClick = { viewModel.stopBleSpam() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Stop Spam") }
                    }
                }
            }

            // 2. BLE Suite (HID Exploits, Flood, Auth)
            item {
                BruceSectionCard(
                    title = "BLE Suite (BLE_Suite.cpp)",
                    subtitle = "HID exploits, flood/DoS, popups, PIN brute & auth bypass"
                ) {
                    val hidExploits = listOf(
                        "AppleSpoof", "SecurityBypass", "ConnectionParam", "WindowsBypass",
                        "BootProtocol", "StateConfusion", "AndroidJustWorks",
                        "Preconnection", "AddressSpoof", "ServiceHijack"
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(hidExploits) { exploit ->
                            FilledTonalButton(
                                onClick = { viewModel.startBleSuite("hid_exploit", exploit) },
                                enabled = !isBusy
                            ) { Text(exploit) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.startBleSuite("flood", "conn_flood") },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                            modifier = Modifier.weight(1f)
                        ) { Text("Conn Flood") }
                        Button(
                            onClick = { viewModel.startBleSuite("flood", "adv_spam") },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                            modifier = Modifier.weight(1f)
                        ) { Text("Adv Spam") }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("Regular", "Fun", "Prank", "Custom")) { mode ->
                            FilterChip(
                                selected = suitePopupMode == mode,
                                onClick = { suitePopupMode = mode },
                                label = { Text("Popup: $mode") }
                            )
                        }
                    }
                    if (suitePopupMode == "Custom") {
                        OutlinedTextField(
                            value = suiteCustomText,
                            onValueChange = { suiteCustomText = it },
                            label = { Text("Custom Popup Text") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                viewModel.startBleSuite(
                                    "popup",
                                    suitePopupMode,
                                    suiteCustomText.ifBlank { null }
                                )
                            },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Launch Popup") }
                        OutlinedButton(
                            onClick = { viewModel.startBleSuite("auth", "pin_brute") },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("PIN Brute") }
                        OutlinedButton(
                            onClick = { viewModel.startBleSuite("auth", "auth_bypass") },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Auth Bypass") }
                    }
                }
            }

            // 3. BadBLE & HID Modes
            item {
                BruceSectionCard(
                    title = "BadBLE & HID Modes",
                    subtitle = "DuckyScript v3 over BLE, Keyboard, Media & Presenter"
                ) {
                    OutlinedTextField(
                        value = badBleScript,
                        onValueChange = { badBleScript = it },
                        label = { Text("BadBLE Script Path") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.startBadBle(badBleScript.ifBlank { null }) },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = BaiAccent),
                            modifier = Modifier.weight(1f)
                        ) { Text("Run BadBLE") }
                        OutlinedButton(
                            onClick = { viewModel.startBleKeyboard() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("BLE Keyboard") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.startBleMediaCmds() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Media Cmds") }
                        OutlinedButton(
                            onClick = { viewModel.startBlePresenter() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Presenter") }
                        OutlinedButton(
                            onClick = { viewModel.startBleNinebot() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Ninebot") }
                    }
                }
            }

            // 4. iBeacon & Recon
            item {
                BruceSectionCard(
                    title = "iBeacon & BLE Recon",
                    subtitle = "Broadcast custom iBeacon or scan/sniff nearby BLE"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = beaconName,
                            onValueChange = { beaconName = it },
                            label = { Text("Name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = beaconMajor,
                            onValueChange = { beaconMajor = it.filter(Char::isDigit) },
                            label = { Text("Major") },
                            singleLine = true,
                            modifier = Modifier.weight(0.6f)
                        )
                    }
                    OutlinedTextField(
                        value = beaconUuid,
                        onValueChange = { beaconUuid = it },
                        label = { Text("iBeacon UUID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.startIBeacon(
                                    name = beaconName.ifBlank { "Bruce" },
                                    uuid = beaconUuid,
                                    major = beaconMajor.toIntOrNull() ?: 76
                                )
                            },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Start iBeacon") }
                        OutlinedButton(
                            onClick = { viewModel.scanBle() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.AutoMirrored.Filled.BluetoothSearching, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("BLE Scan")
                        }
                        OutlinedButton(
                            onClick = { viewModel.startBleSniffer() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Sniffer") }
                    }
                }
            }

            item {
                BruceLiveLogCard(logs = logs, onClear = { viewModel.clearLogs() })
            }
        }
    }
}
