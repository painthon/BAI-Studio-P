package com.bai.studio.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class DojoTier(
    val id: String,
    val number: Int,
    val title: String,
    val topic: TacticalTopic,
    val difficulty: String,
    val mission: String,
    val hint: String,
    val requiredConcepts: List<List<String>>,
    val solutionSummary: String
)

data class DojoEvalResult(
    val passed: Boolean,
    val scorePercent: Int,
    val feedback: String
)

@Serializable
data class DojoProgressState(
    val completedTierIds: Set<String> = emptySet(),
    val xp: Int = 0
)

object BruceDojoCatalog {
    val tiers: List<DojoTier> = listOf(
        DojoTier("tier01", 1, "ISM Band & Antenna Check", TacticalTopic.SUBGHZ, "Novice",
            "Before transmitting on 433.92 MHz with the CC1101 Plus, what physical check prevents PA mismatch and what modulation do most garage/gate remotes use?",
            "Think SMA antenna + ASK/OOK.",
            listOf(listOf("antenna", "sma"), listOf("ook", "ask")),
            "Always seat the SMA antenna before TX; most simple remotes use ASK/OOK on 315/433.92 MHz."),
        DojoTier("tier02", 2, "Fixed vs Rolling Code", TacticalTopic.SUBGHZ, "Novice",
            "Two consecutive captures of a 315 MHz fob show identical 24-bit timings. Is this fixed-code (e.g. Princeton/EV1527) or rolling-code (KeeLoq), and why?",
            "Identical frames across presses mean no counter/crypto rotation.",
            listOf(listOf("fixed", "static", "princeton", "ev1527"), listOf("identical", "same", "repeat")),
            "Identical frames across presses indicate a static fixed code (Princeton/EV1527), not a rolling counter."),
        DojoTier("tier03", 3, "RAW .sub Demod & Trim", TacticalTopic.SUBGHZ, "Apprentice",
            "A RAW `.sub` capture has 3 seconds of background noise before the burst. Which two tools in BAI-Studio clean and inspect it?",
            "Check Signal Arsenal and Spectral Oracle.",
            listOf(listOf("arsenal", "oracle"), listOf("trim", "demod", "demodulate")),
            "Use Signal Arsenal (Demodulate & Trim) and Spectral Oracle to strip dead air and decode pulse timings."),
        DojoTier("tier04", 4, "De Bruijn Keyspace Sweep", TacticalTopic.SUBGHZ, "Adept",
            "Why does a De Bruijn sequence beat naive brute-forcing on fixed-code 12-bit dip-switch receivers?",
            "Think overlapping bit windows.",
            listOf(listOf("overlap", "window", "bit"), listOf("faster", "shorter", "time", "efficient")),
            "De Bruijn sequences pack every n-bit combination into overlapping windows, cutting TX time dramatically."),
        DojoTier("tier05", 5, "IR 38 kHz Carrier & NEC", TacticalTopic.IR, "Novice",
            "What carrier frequency do standard TV/AC IR remotes use, and what protocol is most common for 32-bit address+command frames?",
            "38 kHz + NEC.",
            listOf(listOf("38", "38khz"), listOf("nec", "samsung", "sony")),
            "Consumer IR blasters modulate at 38 kHz; NEC is the most widespread 32-bit IR protocol."),
        DojoTier("tier06", 6, "Universal IR Power Sweep", TacticalTopic.IR, "Apprentice",
            "When you don't have a specific `.ir` file for a display in your lab, which BAI-Studio generator builds a multi-vendor sweep?",
            "Look in Wireless Ops -> IR Sweep.",
            listOf(listOf("universal", "sweep", "power"), listOf("ir", "infrared")),
            "Wireless Ops includes IrPayloadGenerator for Universal 38 kHz Power/Mute sweeps."),
        DojoTier("tier07", 7, "nRF24L01+ ESB Sniffing", TacticalTopic.NRF24, "Adept",
            "Which 2.4 GHz transceiver on the T-Embed sniffs Enhanced ShockBurst (ESB) packets from legacy wireless keyboards/mice?",
            "Starts with nRF24...",
            listOf(listOf("nrf24", "nrf24l01"), listOf("esb", "mousejack", "2.4")),
            "The nRF24L01+ module sniffs 2.4 GHz ESB frames and enables MouseJack testing on unpatched dongles."),
        DojoTier("tier08", 8, "MouseJack Hardening", TacticalTopic.NRF24, "Specialist",
            "How do vendors remediate MouseJack unencrypted HID injection on wireless dongles?",
            "Think firmware + encryption/pairing.",
            listOf(listOf("encrypt", "aes", "auth"), listOf("firmware", "patch", "update")),
            "Update dongle firmware and enforce encrypted, authenticated HID frames."),
        DojoTier("tier09", 9, "Bruce & Marauder AP Recon", TacticalTopic.WIFI, "Novice",
            "In Wireless Ops, how does BAI-Studio ensure Wi-Fi AP scanning works across both Bruce and Marauder firmwares?",
            "Think automatic command fallback.",
            listOf(listOf("fallback", "multi", "marauder", "bruce"), listOf("scan", "scanap", "wifi")),
            "Wireless Ops chains `wifi scan` -> Marauder `scanap`/`stopscan`/`list -a` -> BruceJS `wifi.scan()` automatically."),
        DojoTier("tier10", 10, "Deauth vs PMF (802.11w)", TacticalTopic.WIFI, "Apprentice",
            "Why do 802.11 deauthentication frames fail against modern WPA3-SAE networks?",
            "Think Protected Management Frames.",
            listOf(listOf("pmf", "802.11w", "protected"), listOf("wpa3", "management")),
            "WPA3 mandates 802.11w Protected Management Frames (PMF), signing deauth/disassoc frames."),
        DojoTier("tier11", 11, "Evil Portal Staging", TacticalTopic.WIFI, "Adept",
            "Where on the T-Embed SD card are captive Evil Portal HTML templates stored for Bruce firmware?",
            "Check /sdcard/portals/.",
            listOf(listOf("/sdcard/portals", "portals"), listOf("html", "captive", "portal")),
            "Evil Portal templates live under `/sdcard/portals/` and should only be tested on owned client devices."),
        DojoTier("tier12", 12, "BLE Tracker Fingerprinting", TacticalTopic.BLE, "Adept",
            "Why can BAI-Studio's Device Tracker classify AirTags and SmartTags even when they rotate BLE MAC addresses?",
            "Think manufacturer/service payload bytes.",
            listOf(listOf("payload", "manufacturer", "service", "fingerprint", "uuid"), listOf("mac", "random", "rotate")),
            "BleFingerprintClassifier inspects Apple/Samsung/Google manufacturer & service advertisement bytes rather than static MACs."),
        DojoTier("tier13", 13, "PN532 Tag Identification", TacticalTopic.NFC_RFID, "Novice",
            "Before cloning an access badge with PN532, why must you distinguish MIFARE Classic from DESFire EV2/EV3?",
            "Think crypt1 vs AES mutual auth.",
            listOf(listOf("desfire", "aes", "mutual"), listOf("classic", "mifare", "uid")),
            "MIFARE Classic uses legacy Crypto1/UID checks, whereas DESFire EV2/EV3 enforces AES mutual authentication."),
        DojoTier("tier14", 14, "125 kHz vs 13.56 MHz", TacticalTopic.NFC_RFID, "Apprentice",
            "EM4100/HID Prox badges operate at 125 kHz LF, while PN532 NFC operates at which HF frequency?",
            "13.56 MHz.",
            listOf(listOf("13.56"), listOf("hf", "nfc", "pn532")),
            "PN532 NFC operates at 13.56 MHz HF; legacy EM4100/HID Prox uses 125 kHz LF."),
        DojoTier("tier15", 15, "BadUSB Enumeration Delay", TacticalTopic.BADUSB, "Novice",
            "Why should every BadUSB DuckyScript begin with `DELAY 1500` or higher?",
            "Think USB HID driver enumeration.",
            listOf(listOf("delay", "1500", "wait"), listOf("enumerat", "hid", "os", "driver")),
            "Host OSes need 1–2 seconds to enumerate a newly plugged USB HID keyboard before accepting keystrokes."),
        DojoTier("tier16", 16, "Keyboard Layout Pitfalls", TacticalTopic.BADUSB, "Apprentice",
            "What happens if a DuckyScript written for a US layout runs on a European AZERTY/QWERTZ host?",
            "Think mangled special characters.",
            listOf(listOf("layout", "azerty", "qwertz", "keymap"), listOf("char", "symbol", "mangle", "wrong")),
            "Special characters like `/`, `|`, and `\"` map to wrong scancodes unless the target layout matches."),
        DojoTier("tier17", 17, "BruceJS SD Card Paths", TacticalTopic.BRUCE_JS, "Adept",
            "Where does Bruce Firmware store single-file BruceJS scripts vs 320x170 theme packs on `/sdcard/`?",
            "BruceJS vs BruceThemes.",
            listOf(listOf("brucejs"), listOf("brucethemes", "theme")),
            "Scripts install to `/sdcard/BruceJS/<Category>/` and multi-file themes install to `/sdcard/BruceThemes/<Theme>/`."),
        DojoTier("tier18", 18, "ESP32-S3 USB OTG Flashing", TacticalTopic.HARDWARE, "Specialist",
            "What magic byte does `Esp32UsbFlasher` verify at offset 0 of a Bruce `.bin` image before flashing over SLIP?",
            "0xE9.",
            listOf(listOf("0xe9", "e9"), listOf("slip", "bootloader", "header", "esp32")),
            "ESP32 firmware images start with magic byte `0xE9`; `Esp32UsbFlasher` validates it before SLIP ROM flashing."),
        DojoTier("tier19", 19, "Hybrid Transport Selection", TacticalTopic.HARDWARE, "Adept",
            "When transferring large `/sdcard/` loot or flashing updates, why prefer Bruce Wi-Fi Direct (`192.168.4.1`) over BLE?",
            "Think throughput and MTU.",
            listOf(listOf("wifi", "wi-fi", "192.168.4.1", "http"), listOf("speed", "fast", "throughput", "mtu", "ble")),
            "BLE GATT MTU limits throughput; Bruce Wi-Fi Direct HTTP/WebSocket transfers large captures much faster."),
        DojoTier("tier20", 20, "Zero-Simulation & Risk Tiers", TacticalTopic.HARDWARE, "Master",
            "In BAI-Studio's Risk Engine, what confirmation is required for High-Risk RF TX or destructive operations?",
            "Think 1.5s hold or physical IO0 encoder press.",
            listOf(listOf("hold", "1.5", "confirm"), listOf("io0", "encoder", "rotary", "button")),
            "High-risk RF TX requires a 1.5s hold-to-confirm or physical T-Embed `IO0` encoder press, and protected paths are blocked.")
    )

    fun evaluate(tier: DojoTier, userInput: String): DojoEvalResult {
        val norm = userInput.trim().lowercase()
        if (norm.length < 4) {
            return DojoEvalResult(false, 0, "Write a short hypothesis or command explanation first.")
        }
        val hits = tier.requiredConcepts.count { synonyms ->
            synonyms.any { kw -> norm.contains(kw) }
        }
        val total = tier.requiredConcepts.size.coerceAtLeast(1)
        val pct = (hits * 100) / total
        val passed = hits == total
        val feedback = if (passed) {
            "Tier ${tier.number} Mastered ($pct%)! ${tier.solutionSummary}"
        } else {
            "Partial match ($pct% — $hits/$total key concepts). Hint: ${tier.hint}"
        }
        return DojoEvalResult(passed, pct, feedback)
    }
}

@Singleton
class BruceDojoProgressManager @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val file: File by lazy {
        File(context.filesDir, "dojo/dojo_progress.json").apply { parentFile?.mkdirs() }
    }

    private val _progress = MutableStateFlow(load())
    val progress: StateFlow<DojoProgressState> = _progress.asStateFlow()

    private fun load(): DojoProgressState {
        if (!file.exists()) return DojoProgressState()
        return runCatching { json.decodeFromString<DojoProgressState>(file.readText()) }
            .getOrDefault(DojoProgressState())
    }

    fun markCompleted(tierId: String) {
        val cur = _progress.value
        if (tierId in cur.completedTierIds) return
        val next = cur.copy(
            completedTierIds = cur.completedTierIds + tierId,
            xp = cur.xp + 50
        )
        _progress.value = next
        runCatching { file.writeText(json.encodeToString(next)) }
    }
}
