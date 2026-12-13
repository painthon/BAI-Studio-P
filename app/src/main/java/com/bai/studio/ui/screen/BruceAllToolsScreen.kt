package com.bai.studio.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.bai.studio.ui.theme.BaiAccent
import com.bai.studio.ui.theme.BaiBackdropBrush
import com.bai.studio.ui.theme.BaiPrimary
import com.bai.studio.ui.theme.RiskHigh
import com.bai.studio.ui.viewmodel.BruceAttacksViewModel

@Composable
fun BruceAllToolsScreen(
    viewModel: BruceAttacksViewModel = hiltViewModel()
) {
    val activeTransport by viewModel.activeTransport.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val statusBanner by viewModel.statusBanner.collectAsState()
    val errorBanner by viewModel.errorBanner.collectAsState()
    val logs by viewModel.consoleLogs.collectAsState()
    val externalNrf24Enabled by viewModel.externalNrf24Enabled.collectAsState()

    val listState = rememberLazyListState()

    var irFreqKhz by rememberSaveable { mutableStateOf("38") }
    var irPath by rememberSaveable { mutableStateOf("/sdcard/ir/tv.ir") }
    var rfJamFreqMhz by rememberSaveable { mutableStateOf("433.92") }
    var nrfChannel by rememberSaveable { mutableStateOf("40") }
    var nrfTargetAddr by rememberSaveable { mutableStateOf("A1B2C3D4E5") }
    var badUsbPath by rememberSaveable { mutableStateOf("/sdcard/badusb/payload.txt") }
    var jsPath by rememberSaveable { mutableStateOf("/sdcard/BruceJS/script.js") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BaiBackdropBrush)
    ) {
        BruceAttackHeader(
            title = "All Bruce Beta Tools",
            subtitle = if (externalNrf24Enabled) {
                "IR, Sub-GHz RF, nRF24, FM, BadUSB/HID, Wire, GPS & BruceJS"
            } else {
                "IR, Sub-GHz RF, FM, BadUSB/HID, Wire, GPS & BruceJS"
            },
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
            // 1. Infrared (IRMenu.cpp)
            item {
                BruceSectionCard(
                    title = "Infrared (IRMenu)",
                    subtitle = "TV-B-Gone, IR Read, IR Jammer & IR TX File"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.irTvBGone() },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary),
                            modifier = Modifier.weight(1f)
                        ) { Text("TV-B-Gone") }
                        Button(
                            onClick = { viewModel.irRx() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("IR Read") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = irFreqKhz,
                            onValueChange = { irFreqKhz = it.filter(Char::isDigit) },
                            label = { Text("Carrier (kHz)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { viewModel.irJammer(irFreqKhz.toIntOrNull() ?: 38) },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                            modifier = Modifier.weight(1f)
                        ) { Text("IR Jammer") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = irPath,
                            onValueChange = { irPath = it },
                            label = { Text("IR File Path") },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                        OutlinedButton(
                            onClick = { viewModel.irTxFile(irPath) },
                            enabled = !isBusy && irPath.isNotBlank(),
                            modifier = Modifier.weight(0.8f)
                        ) { Text("IR TX") }
                    }
                }
            }

            // 2. Sub-GHz RF (RFMenu.cpp)
            item {
                BruceSectionCard(
                    title = "Sub-GHz RF (RFMenu)",
                    subtitle = "Scan/Copy, ProtoPirate, Record RAW, Spectrum, Bruteforce & Jammer"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.rfScan() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Scan/Copy") }
                        Button(onClick = { viewModel.rfProtoPirate() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("ProtoPirate") }
                        Button(onClick = { viewModel.rfRecordRaw() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Record RAW") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.rfSpectrum() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Spectrum") }
                        OutlinedButton(onClick = { viewModel.rfRssiSpectrum() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("RSSI Spec") }
                        OutlinedButton(onClick = { viewModel.rfSquareWave() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("SquareWave") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.rfSpectrogram() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Spectrogram") }
                        OutlinedButton(onClick = { viewModel.rfListen() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Listen") }
                        OutlinedButton(onClick = { viewModel.rfBruteforce() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Bruteforce") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = rfJamFreqMhz,
                            onValueChange = { rfJamFreqMhz = it },
                            label = { Text("Jam MHz") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { viewModel.rfJammer(rfJamFreqMhz) },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                            modifier = Modifier.weight(1f)
                        ) { Text("RF Jammer") }
                        OutlinedButton(onClick = { viewModel.rfSelftest() }, enabled = !isBusy, modifier = Modifier.weight(0.9f)) { Text("Selftest") }
                    }
                }
            }

            // 3. nRF24 (NRF24.cpp) — shown only when External nRF24 Module is enabled
            if (externalNrf24Enabled) {
                item {
                    BruceSectionCard(
                        title = "nRF24 2.4GHz (NRF24)",
                        subtitle = "Info, Spectrum, MouseJack, Jammer, Sniff & Attack"
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { viewModel.nrfInfo() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Info") }
                            OutlinedButton(onClick = { viewModel.nrfSpectrum() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Spectrum") }
                            Button(onClick = { viewModel.nrfMouseJack() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("MouseJack") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = nrfChannel,
                                onValueChange = { nrfChannel = it.filter(Char::isDigit) },
                                label = { Text("Ch (0-125)") },
                                singleLine = true,
                                modifier = Modifier.weight(0.8f)
                            )
                            OutlinedButton(
                                onClick = { viewModel.nrfSniff(nrfChannel.toIntOrNull()) },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) { Text("Sniff") }
                            Button(
                                onClick = { viewModel.nrfJammer() },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                                modifier = Modifier.weight(1f)
                            ) { Text("NRF Jammer") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = nrfTargetAddr,
                                onValueChange = { nrfTargetAddr = it },
                                label = { Text("Target Address (Hex)") },
                                singleLine = true,
                                modifier = Modifier.weight(1.3f)
                            )
                            Button(
                                onClick = { viewModel.nrfAttack(nrfTargetAddr) },
                                enabled = !isBusy && nrfTargetAddr.isNotBlank(),
                                modifier = Modifier.weight(0.8f)
                            ) { Text("Attack") }
                        }
                    }
                }
            }

            // 4. FM Radio (FMMenu.cpp)
            item {
                BruceSectionCard(
                    title = "FM Radio (FMMenu)",
                    subtitle = "Broadcast Std/Rsvd, Stop, FM Spectrum & Hijack TA"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.fmBroadcast(false) }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Brdcast Std") }
                        Button(onClick = { viewModel.fmBroadcast(true) }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Brdcast Rsvd") }
                        OutlinedButton(onClick = { viewModel.fmStop() }, enabled = !isBusy, modifier = Modifier.weight(0.8f)) { Text("Stop") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.fmSpectrum() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("FM Spectrum") }
                        Button(
                            onClick = { viewModel.fmHijackTa() },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = RiskHigh),
                            modifier = Modifier.weight(1f)
                        ) { Text("Hijack TA") }
                    }
                }
            }

            // 5. BadUSB, HID & Others (OthersMenu.cpp)
            item {
                BruceSectionCard(
                    title = "BadUSB, HID & Others",
                    subtitle = "DuckyScript v3, USB HID, iButton, Mic, Megalodon & QR"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = badUsbPath,
                            onValueChange = { badUsbPath = it },
                            label = { Text("BadUSB Script") },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                        Button(
                            onClick = { viewModel.badUsbRunFile(badUsbPath) },
                            enabled = !isBusy && badUsbPath.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = BaiAccent),
                            modifier = Modifier.weight(0.8f)
                        ) { Text("BadUSB") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.usbKeyboard() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("USB Keybd") }
                        OutlinedButton(onClick = { viewModel.usbClicker() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Clicker") }
                        OutlinedButton(onClick = { viewModel.usbU2f() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("USB U2F") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.runIButton() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("iButton") }
                        OutlinedButton(onClick = { viewModel.micSpectrum() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Mic Spec") }
                        OutlinedButton(onClick = { viewModel.micRecord() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Mic Rec") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.runMegalodon() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Megalodon") }
                        OutlinedButton(onClick = { viewModel.runQrCodes() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("QR Codes") }
                    }
                }
            }

            // 6. Wire Tools, GPS & BruceJS
            item {
                BruceSectionCard(
                    title = "Wire Tools, GPS & BruceJS",
                    subtitle = "UART, I2C, SPI, JTAG, Multimeter, Wardriving & JS"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.wireUart() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("UART") }
                        OutlinedButton(onClick = { viewModel.wireI2c() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("I2C") }
                        OutlinedButton(onClick = { viewModel.wireSpi() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("SPI") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { viewModel.wireJtag() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("JTAG") }
                        OutlinedButton(onClick = { viewModel.wireMultimeter() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Multimeter") }
                        OutlinedButton(onClick = { viewModel.gpsTracker() }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("GPS Track") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { viewModel.gpsWardriving("wifi") }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Wardrive WiFi") }
                        Button(onClick = { viewModel.gpsWardriving("ble") }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Wardrive BLE") }
                        Button(onClick = { viewModel.gpsWardriving("both") }, enabled = !isBusy, modifier = Modifier.weight(1f)) { Text("Both") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = jsPath,
                            onValueChange = { jsPath = it },
                            label = { Text("BruceJS Script Path") },
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                        Button(
                            onClick = { viewModel.runBruceJsFile(jsPath) },
                            enabled = !isBusy && jsPath.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary),
                            modifier = Modifier.weight(0.8f)
                        ) { Text("Run JS") }
                    }
                }
            }

            item {
                BruceLiveLogCard(logs = logs, onClear = { viewModel.clearLogs() })
            }
        }
    }
}
