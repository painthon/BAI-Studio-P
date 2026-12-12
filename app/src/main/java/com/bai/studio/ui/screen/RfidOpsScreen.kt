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
fun RfidOpsScreen(
    viewModel: BruceAttacksViewModel = hiltViewModel()
) {
    val activeTransport by viewModel.activeTransport.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val statusBanner by viewModel.statusBanner.collectAsState()
    val errorBanner by viewModel.errorBanner.collectAsState()
    val logs by viewModel.consoleLogs.collectAsState()

    val listState = rememberLazyListState()

    var filePath by rememberSaveable { mutableStateOf("/sdcard/rfid/dump.rfid") }
    var ndefPayload by rememberSaveable { mutableStateOf("https://bruce.computer") }
    var emulateArgs by rememberSaveable { mutableStateOf("") }
    var autotestMode by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BaiBackdropBrush)
    ) {
        BruceAttackHeader(
            title = "RFID & NFC Operations",
            subtitle = "PN532 / RFID2 / 125kHz / EMV / SRIX / Chameleon",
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
            // 1. Native Bruce Beta RFID CLI (rfid_commands.cpp)
            item {
                BruceSectionCard(
                    title = "Core RFID / NFC CLI (Native Bruce Beta)",
                    subtitle = "Direct rfid serial commands: read, write, clone, emulate, erase, info"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.rfidRead() },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary),
                            modifier = Modifier.weight(1f)
                        ) { Text("Read Tag") }
                        Button(
                            onClick = { viewModel.rfidWrite() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Write Tag") }
                        Button(
                            onClick = { viewModel.rfidClone() },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = BaiAccent),
                            modifier = Modifier.weight(1f)
                        ) { Text("Clone UID") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.rfidInfo() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Tag Info") }
                        OutlinedButton(
                            onClick = { viewModel.rfidReset() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Reset Module") }
                        OutlinedButton(
                            onClick = { viewModel.rfidErase() },
                            enabled = !isBusy,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = RiskHigh),
                            modifier = Modifier.weight(1f)
                        ) { Text("Erase") }
                    }
                }
            }

            // 2. Emulate & NDEF
            item {
                BruceSectionCard(
                    title = "Emulation & NDEF",
                    subtitle = "rfid emulate & rfid ndef"
                ) {
                    OutlinedTextField(
                        value = emulateArgs,
                        onValueChange = { emulateArgs = it },
                        label = { Text("Emulate Args (optional UID / type)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { viewModel.rfidEmulate(emulateArgs.ifBlank { null }) },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = BaiPrimary),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Emulate Tag") }

                    OutlinedTextField(
                        value = ndefPayload,
                        onValueChange = { ndefPayload = it },
                        label = { Text("NDEF URI / Text Payload") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = { viewModel.rfidNdef(ndefPayload) },
                        enabled = !isBusy && ndefPayload.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Write / Emulate NDEF") }
                }
            }

            // 3. Save / Load / Autotest
            item {
                BruceSectionCard(
                    title = "Dump Storage & Diagnostics",
                    subtitle = "rfid save, rfid loadfile, rfid autotest"
                ) {
                    OutlinedTextField(
                        value = filePath,
                        onValueChange = { filePath = it },
                        label = { Text("Dump File Path (/sdcard/rfid/...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.rfidSave(filePath) },
                            enabled = !isBusy && filePath.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("Save Dump") }
                        OutlinedButton(
                            onClick = { viewModel.rfidLoadFile(filePath) },
                            enabled = !isBusy && filePath.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) { Text("Load File") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = autotestMode,
                            onValueChange = { autotestMode = it },
                            label = { Text("Autotest Mode (optional)") },
                            singleLine = true,
                            modifier = Modifier.weight(1.3f)
                        )
                        OutlinedButton(
                            onClick = { viewModel.rfidAutotest(autotestMode.ifBlank { null }) },
                            enabled = !isBusy,
                            modifier = Modifier.weight(0.9f)
                        ) { Text("Autotest") }
                    }
                }
            }

            // 4. Extended Bruce Beta RFID / NFC Modules (RFIDMenu.cpp)
            item {
                BruceSectionCard(
                    title = "Extended Bruce Beta RFID Tools",
                    subtitle = "EMV, 125kHz, SRIX, Amiibolink, Chameleon & PN532 Bridges"
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.rfidReadEmv() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Read EMV") }
                        Button(
                            onClick = { viewModel.rfidRead125kHz() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Read 125kHz") }
                        Button(
                            onClick = { viewModel.rfidScanTags() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Scan Tags") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.rfidSrixTool() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("SRIX Tool") }
                        OutlinedButton(
                            onClick = { viewModel.rfidAmiibolink() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Amiibolink") }
                        OutlinedButton(
                            onClick = { viewModel.rfidChameleon() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Chameleon") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.rfidPn532Ble() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("PN532 BLE") }
                        OutlinedButton(
                            onClick = { viewModel.rfidPn532Uart() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("PN532 UART") }
                    }
                }
            }

            item {
                BruceLiveLogCard(logs = logs, onClear = { viewModel.clearLogs() })
            }
        }
    }
}
