package com.bai.studio.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bai.studio.ble.ActiveTransport
import com.bai.studio.ble.BruceCommandLog
import com.bai.studio.ble.BruceProtocol
import com.bai.studio.ble.BruceTransportMultiplexer
import com.bai.studio.ble.DeviceFileSystem
import com.bai.studio.ble.WiFiNetwork
import com.bai.studio.data.SettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Shared ViewModel backing the dedicated Bruce Firmware Beta attack/tool tabs:
 * Wi-Fi Attacks, Bluetooth/BLE Attacks, and RFID/NFC Operations.
 */
@HiltViewModel
class BruceAttacksViewModel @Inject constructor(
    private val bruceProtocol: BruceProtocol,
    private val fileSystem: DeviceFileSystem,
    transportMultiplexer: BruceTransportMultiplexer,
    settingsStore: SettingsStore
) : ViewModel() {

    val externalNrf24Enabled: StateFlow<Boolean> = settingsStore.externalNrf24Enabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val activeTransport: StateFlow<ActiveTransport> = transportMultiplexer.activeTransport
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ActiveTransport.NONE)

    private val _consoleLogs = MutableStateFlow<List<BruceCommandLog>>(emptyList())
    val consoleLogs: StateFlow<List<BruceCommandLog>> = _consoleLogs.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _errorBanner = MutableStateFlow<String?>(null)
    val errorBanner: StateFlow<String?> = _errorBanner.asStateFlow()

    private val _wifiNetworks = MutableStateFlow<List<WiFiNetwork>>(emptyList())
    val wifiNetworks: StateFlow<List<WiFiNetwork>> = _wifiNetworks.asStateFlow()

    private val _portalFiles = MutableStateFlow<List<String>>(emptyList())
    val portalFiles: StateFlow<List<String>> = _portalFiles.asStateFlow()

    private val _lastOutput = MutableStateFlow<String?>(null)
    val lastOutput: StateFlow<String?> = _lastOutput.asStateFlow()

    fun clearBanners() {
        _statusBanner.value = null
        _errorBanner.value = null
    }

    fun clearLogs() {
        _consoleLogs.value = emptyList()
        _lastOutput.value = null
    }

    // -----------------------------------------------------------------------
    // Wi-Fi Attacks (Bruce Beta)
    // -----------------------------------------------------------------------

    fun scanWifi() = runAction("Scanning Wi-Fi APs...") {
        val networks = bruceProtocol.scanWiFi().getOrThrow()
        _wifiNetworks.value = networks
        "Found ${networks.size} Wi-Fi network(s)"
    }

    fun loadPortals() = runAction("Listing /sdcard/portals...") {
        val entries = fileSystem.listDirectory("/sdcard/portals").getOrThrow()
        val names = entries.map { it.name }.sorted()
        _portalFiles.value = names
        "Loaded ${names.size} portal(s)"
    }

    fun startKarmaAttack(
        hopMs: Int,
        deauthMs: Int,
        threshold: Int,
        autoPortalDelayMs: Int,
        portalName: String?
    ) = runCommandAction("Karma Attack") {
        bruceProtocol.startKarmaAttack(hopMs, deauthMs, threshold, autoPortalDelayMs, portalName)
    }

    fun stopKarmaAttack() = runCommandAction("Stop Karma") {
        bruceProtocol.stopKarmaAttack()
    }

    fun startDeauth(bssid: String, channel: Int?) = runCommandAction("Target Deauth") {
        bruceProtocol.deauthWiFi(bssid, channel)
    }

    fun captureHandshake(bssid: String, channel: Int?) = runCommandAction("Capture Handshake") {
        bruceProtocol.captureWifiHandshake(bssid, channel)
    }

    fun clonePortal(ssid: String, channel: Int?, withDeauth: Boolean, withVerify: Boolean) =
        runCommandAction("Clone Portal") {
            bruceProtocol.clonePortalAttack(ssid, channel, withDeauth, withVerify)
        }

    fun startDeauthFlood() = runCommandAction("Deauth Flood") {
        bruceProtocol.startDeauthFlood()
    }

    fun startEnhancedDeauth(mode: String, targetMac: String?, channel: Int?) =
        runCommandAction("Enhanced Deauth ($mode)") {
            bruceProtocol.startEnhancedDeauth(mode, targetMac, channel)
        }

    fun startBeaconSpam(mode: String, customValue: String?) =
        runCommandAction("Beacon SPAM ($mode)") {
            bruceProtocol.startBeaconSpamMode(mode, customValue)
        }

    fun stopBeaconSpam() = runCommandAction("Stop Beacon SPAM") {
        bruceProtocol.beaconSpam(stop = true)
    }

    fun startEvilPortal(portalName: String, gatewayIp: String?, passwordMode: Boolean) =
        runCommandAction("Evil Portal") {
            bruceProtocol.startEvilPortalConfigured(portalName, gatewayIp, passwordMode)
        }

    fun stopEvilPortal() = runCommandAction("Stop Evil Portal") {
        bruceProtocol.stopEvilPortal()
    }

    fun startWifiSniffer() = runCommandAction("Wi-Fi Sniffer") {
        bruceProtocol.startWifiSniffer()
    }

    fun scanArpHosts() = runCommandAction("ARP Host Scan") {
        bruceProtocol.scanArpHosts()
    }

    fun startNetCut(targetIp: String?) = runCommandAction("NetCut") {
        bruceProtocol.startNetCut(targetIp)
    }

    fun startChannelAnalyzer() = runCommandAction("Channel Analyzer") {
        bruceProtocol.startChannelAnalyzer()
    }

    fun startJamDetect() = runCommandAction("Jam Detect") {
        bruceProtocol.startJamDetect()
    }

    fun startWifite() = runCommandAction("WiFite") {
        bruceProtocol.startWifite()
    }

    fun stopAllWifi() = runCommandAction("Stop Wi-Fi Attacks") {
        bruceProtocol.stopWifiAttacks()
    }

    // -----------------------------------------------------------------------
    // Bluetooth / BLE Attacks (Bruce Beta)
    // -----------------------------------------------------------------------

    fun startBleSpam(
        target: String,
        advMs: Int,
        gapMs: Int,
        txPowerDbm: Int,
        macRandom: Boolean
    ) = runCommandAction("BLE Spam ($target)") {
        bruceProtocol.startBleSpamConfigured(target, advMs, gapMs, txPowerDbm, macRandom)
    }

    fun stopBleSpam() = runCommandAction("Stop BLE Spam") {
        bruceProtocol.stopBleSpam()
    }

    fun startBleSuite(category: String, mode: String, customText: String? = null) =
        runCommandAction("BLE Suite ($mode)") {
            bruceProtocol.startBleSuiteAttack(category, mode, customText)
        }

    fun startBadBle(scriptPath: String?) = runCommandAction("Bad BLE") {
        bruceProtocol.startBadBle(scriptPath)
    }

    fun startBleKeyboard() = runCommandAction("BLE Keyboard") {
        bruceProtocol.startBleKeyboard()
    }

    fun startBleMediaCmds() = runCommandAction("BLE Media Cmds") {
        bruceProtocol.startBleMediaCmds()
    }

    fun startBlePresenter() = runCommandAction("BLE Presenter") {
        bruceProtocol.startBlePresenter()
    }

    fun startIBeacon(name: String, uuid: String, major: Int) = runCommandAction("iBeacon") {
        bruceProtocol.startIBeacon(name, uuid, major)
    }

    fun startBleNinebot() = runCommandAction("BLE Ninebot") {
        bruceProtocol.startBleNinebot()
    }

    fun scanBle() = runCommandAction("BLE Scan") {
        bruceProtocol.scanBle()
    }

    fun startBleSniffer() = runCommandAction("BLE Sniffer") {
        bruceProtocol.startBleSniffer()
    }

    fun stopAllBle() = runCommandAction("Stop BLE") {
        bruceProtocol.stopBleAttacks()
    }

    // -----------------------------------------------------------------------
    // RFID / NFC Operations (Bruce Beta)
    // -----------------------------------------------------------------------

    fun rfidRead() = runCommandAction("RFID Read") { bruceProtocol.rfidRead() }
    fun rfidWrite() = runCommandAction("RFID Write") { bruceProtocol.rfidWrite() }
    fun rfidClone() = runCommandAction("RFID Clone UID") { bruceProtocol.rfidClone() }
    fun rfidEmulate(args: String?) = runCommandAction("RFID Emulate") { bruceProtocol.rfidEmulate(args) }
    fun rfidErase() = runCommandAction("RFID Erase") { bruceProtocol.rfidErase() }
    fun rfidInfo() = runCommandAction("RFID Info") { bruceProtocol.rfidInfo() }
    fun rfidSave(path: String) = runCommandAction("RFID Save") { bruceProtocol.rfidSave(path) }
    fun rfidLoadFile(path: String) = runCommandAction("RFID Load") { bruceProtocol.rfidLoadFile(path) }
    fun rfidNdef(payload: String) = runCommandAction("RFID NDEF") { bruceProtocol.rfidNdef(payload) }
    fun rfidReset() = runCommandAction("RFID Reset") { bruceProtocol.rfidReset() }
    fun rfidAutotest(mode: String?) = runCommandAction("RFID Autotest") { bruceProtocol.rfidAutotest(mode) }

    fun rfidReadEmv() = runCommandAction("Read EMV") { bruceProtocol.rfidReadEmv() }
    fun rfidRead125kHz() = runCommandAction("Read 125kHz") { bruceProtocol.rfidRead125kHz() }
    fun rfidScanTags() = runCommandAction("Scan Tags") { bruceProtocol.rfidScanTags() }
    fun rfidSrixTool() = runCommandAction("SRIX Tool") { bruceProtocol.rfidSrixTool() }
    fun rfidAmiibolink() = runCommandAction("Amiibolink") { bruceProtocol.rfidAmiibolink() }
    fun rfidChameleon() = runCommandAction("Chameleon") { bruceProtocol.rfidChameleon() }
    fun rfidPn532Ble() = runCommandAction("PN532 BLE") { bruceProtocol.rfidPn532Ble() }
    fun rfidPn532Uart() = runCommandAction("PN532 UART") { bruceProtocol.rfidPn532Uart() }

    // -----------------------------------------------------------------------
    // Remaining Bruce Beta Menu Features (IR, RF, nRF24, FM, Wire, GPS, JS)
    // -----------------------------------------------------------------------

    fun irTvBGone() = runCommandAction("TV-B-Gone") { bruceProtocol.irTvBGone() }
    fun irRx() = runCommandAction("IR Read") { bruceProtocol.irRx() }
    fun irJammer(freqKhz: Int) = runCommandAction("IR Jammer") { bruceProtocol.irJammer(freqKhz) }
    fun irTxFile(path: String) = runCommandAction("IR TX File") { bruceProtocol.irTxFile(path) }

    fun rfScan() = runCommandAction("RF Scan/Copy") { bruceProtocol.rfScan() }
    fun rfProtoPirate() = runCommandAction("ProtoPirate") { bruceProtocol.rfProtoPirate() }
    fun rfRecordRaw() = runCommandAction("RF Record RAW") { bruceProtocol.rfRecordRaw() }
    fun rfSpectrum() = runCommandAction("RF Spectrum") { bruceProtocol.rfSpectrum() }
    fun rfRssiSpectrum() = runCommandAction("RSSI Spectrum") { bruceProtocol.rfRssiSpectrum() }
    fun rfSquareWave() = runCommandAction("SquareWave Spec") { bruceProtocol.rfSquareWave() }
    fun rfSpectrogram() = runCommandAction("Spectrogram") { bruceProtocol.rfSpectrogram() }
    fun rfListen() = runCommandAction("RF Listen") { bruceProtocol.rfListen() }
    fun rfBruteforce() = runCommandAction("RF Bruteforce") { bruceProtocol.rfBruteforce() }
    fun rfJammer(freqMhz: String) = runCommandAction("RF Jammer") { bruceProtocol.rfJammer(freqMhz) }
    fun rfSelftest() = runCommandAction("RF Selftest") { bruceProtocol.rfSelftest() }

    fun nrfInfo() = runCommandAction("nRF24 Info") { bruceProtocol.nrfInfo() }
    fun nrfSpectrum() = runCommandAction("nRF24 Spectrum") { bruceProtocol.scanNrf24() }
    fun nrfMouseJack() = runCommandAction("MouseJack") { bruceProtocol.nrfMouseJack() }
    fun nrfJammer() = runCommandAction("nRF24 Jammer") { bruceProtocol.nrfJammer() }
    fun nrfSniff(channel: Int?) = runCommandAction("nRF24 Sniff") { bruceProtocol.sniffNrf24(channel) }
    fun nrfAttack(address: String) = runCommandAction("nRF24 Attack") { bruceProtocol.attackNrf24(address) }

    fun fmBroadcast(reserved: Boolean) = runCommandAction(if (reserved) "FM Brdcast Rsvd" else "FM Brdcast Std") {
        bruceProtocol.fmBroadcast(reserved)
    }
    fun fmStop() = runCommandAction("FM Stop") { bruceProtocol.fmStop() }
    fun fmSpectrum() = runCommandAction("FM Spectrum") { bruceProtocol.fmSpectrum() }
    fun fmHijackTa() = runCommandAction("FM Hijack TA") { bruceProtocol.fmHijackTa() }

    fun badUsbRunFile(path: String) = runCommandAction("BadUSB Run") { bruceProtocol.badUsbRunFile(path) }
    fun usbKeyboard() = runCommandAction("USB Keyboard") { bruceProtocol.usbKeyboard() }
    fun usbClicker() = runCommandAction("USB Clicker") { bruceProtocol.usbClicker() }
    fun usbU2f() = runCommandAction("USB U2F") { bruceProtocol.usbU2f() }
    fun runIButton() = runCommandAction("iButton") { bruceProtocol.runIButton() }
    fun micSpectrum() = runCommandAction("Mic Spectrum") { bruceProtocol.micSpectrum() }
    fun micRecord() = runCommandAction("Mic Record") { bruceProtocol.micRecord() }
    fun runMegalodon() = runCommandAction("Megalodon") { bruceProtocol.runMegalodon() }
    fun runQrCodes() = runCommandAction("QR Codes") { bruceProtocol.runQrCodes() }

    fun wireUart() = runCommandAction("UART Terminal") { bruceProtocol.wireUart() }
    fun wireI2c() = runCommandAction("I2C Bus") { bruceProtocol.wireI2c() }
    fun wireSpi() = runCommandAction("SPI Bus") { bruceProtocol.wireSpi() }
    fun wireJtag() = runCommandAction("JTAG Scanner") { bruceProtocol.wireJtag() }
    fun wireMultimeter() = runCommandAction("Multimeter") { bruceProtocol.wireMultimeter() }

    fun gpsWardriving(mode: String) = runCommandAction("Wardriving ($mode)") { bruceProtocol.gpsWardriving(mode) }
    fun gpsTracker() = runCommandAction("GPS Tracker") { bruceProtocol.gpsTracker() }
    fun runBruceJsFile(path: String) = runCommandAction("BruceJS Run") { bruceProtocol.runBruceJsFile(path) }

    private fun runCommandAction(label: String, block: suspend () -> Result<String>) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorBanner.value = null
            _statusBanner.value = "$label..."
            runCatching { block().getOrThrow() }
                .onSuccess { out ->
                    _lastOutput.value = out.ifBlank { "(ok)" }
                    _consoleLogs.value = (_consoleLogs.value + BruceCommandLog(
                        timestampMs = System.currentTimeMillis(),
                        command = label,
                        ok = true,
                        output = out
                    )).takeLast(40)
                    _statusBanner.value = if (out.isBlank()) "$label dispatched" else "$label: ${out.lines().first().take(80)}"
                }
                .onFailure { err ->
                    val msg = err.message ?: "Command failed"
                    _consoleLogs.value = (_consoleLogs.value + BruceCommandLog(
                        timestampMs = System.currentTimeMillis(),
                        command = label,
                        ok = false,
                        output = msg
                    )).takeLast(40)
                    _statusBanner.value = null
                    _errorBanner.value = msg
                }
            _isBusy.value = false
        }
    }

    private fun runAction(loadingMessage: String, block: suspend () -> String) {
        viewModelScope.launch {
            _isBusy.value = true
            _errorBanner.value = null
            _statusBanner.value = loadingMessage
            runCatching { block() }
                .onSuccess { msg -> _statusBanner.value = msg }
                .onFailure { err ->
                    _statusBanner.value = null
                    _errorBanner.value = err.message ?: "Command failed"
                }
            _isBusy.value = false
        }
    }
}
