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
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
enum class CoachDomain(
    val id: String,
    val label: String,
    val shortLabel: String
) {
    RF_SIGNALS("rf_signals", "RF, Sub-GHz & IR", "RF/IR"),
    WIRELESS("wireless", "Wi-Fi, BLE & Portals", "Wireless"),
    NFC_HID("nfc_hid", "NFC, RFID & BadUSB", "NFC/HID"),
    STUDIO("studio", "Studio, BruceJS & Hub", "Studio"),
    PSYCHOLOGY("psychology", "Fieldcraft & Mindset", "Mindset")
}

@Serializable
enum class CoachMode(
    val id: String,
    val label: String,
    val subtitle: String
) {
    SOCRATIC("socratic", "Socratic", "Guided RF & protocol reasoning without raw spoilers"),
    TACTICAL("tactical", "Tactical", "Concrete Bruce CLI commands, frequencies & step-by-step ops"),
    PSYCHOLOGY("psychology", "Psychology", "Operator de-tilt, rabbit-hole breakers & authorized scope"),
    BLUE_TEAM("blue_team", "Blue-Team", "RF/NFC/Wi-Fi hardening, rolling-code defense & physical security"),
    CRITIQUE("critique", "Critique", "Diagnose .sub/.ir/.nfc captures, CLI errors & link dropouts"),
    DRILL("drill", "Drill", "Interactive RF, protocol & Bruce firmware sparring")
}

@Serializable
enum class CoachActionType {
    SEND_TO_CHAT,
    OPEN_WIRELESS_OPS,
    OPEN_ORACLE,
    OPEN_ARSENAL,
    OPEN_PAYLOAD_LAB,
    OPEN_DEVICE,
    OPEN_DOC,
    OPEN_DOJO,
    OPEN_MINDMAP,
    COPY_PAYLOAD
}

@Serializable
data class CoachActionCard(
    val id: String = UUID.randomUUID().toString(),
    val type: CoachActionType,
    val title: String,
    val summary: String,
    val payloadText: String = "",
    val tag: String = "",
    val topic: TacticalTopic? = null
)

@Serializable
data class CoachMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val domain: CoachDomain,
    val mode: CoachMode,
    val timestampMs: Long = System.currentTimeMillis(),
    val isOfflineFallback: Boolean = false,
    val pinned: Boolean = false,
    val actions: List<CoachActionCard> = emptyList()
)

data class CoachContextSnapshot(
    val activeTransport: String = "NONE",
    val wifiTargetIp: String? = null,
    val activeProvider: String = "GEMINI",
    val activeRouteTitle: String = "Chat",
    val cachedCaptureCount: Int = 0
)

data class FieldcraftPlaybookCard(
    val id: String,
    val title: String,
    val category: String,
    val summary: String,
    val checklist: List<String>
)

object CoachPlaybookAtlas {
    val playbooks: List<FieldcraftPlaybookCard> = listOf(
        FieldcraftPlaybookCard(
            id = "rf_rabbit_hole",
            title = "20-Minute RF Rabbit-Hole Breaker",
            category = "Focus",
            summary = "Stop burning battery on noisy ISM bands without verifying modulation and antenna tuning.",
            checklist = listOf(
                "Confirm target FCC ID or crystal frequency (315 / 433.92 / 868.35 / 915 MHz) before brute-forcing.",
                "Switch to RAW capture if fixed-code decoders miss; inspect pulses in Signal Arsenal or Spectral Oracle.",
                "Confirm Sub-GHz band (315/433/868/915 MHz) and clear line-of-sight on the T-Embed CC1101 before any TX or range test."
            )
        ),
        FieldcraftPlaybookCard(
            id = "de_tilt_dropouts",
            title = "De-Tilting on BLE / Wi-Fi Dropouts",
            category = "Resilience",
            summary = "RF hardware links drop when switching radios or running heavy scans on ESP32-S3.",
            checklist = listOf(
                "Expect Wi-Fi AP disconnection during promiscuous channel hopping or deauth bursts.",
                "Use USB-C OTG or Bruce Wi-Fi Direct (192.168.4.1) for large /sdcard/ transfers and flashing.",
                "Check Ops Center / Device Manager diagnostics before assuming firmware corruption."
            )
        ),
        FieldcraftPlaybookCard(
            id = "rolling_code_discipline",
            title = "Fixed vs. Rolling Code Discipline",
            category = "RF Craft",
            summary = "Separate static dip-switch protocols (Princeton/EV1527) from KeeLoq/rolling counters immediately.",
            checklist = listOf(
                "Capture two consecutive button presses and compare RAW hex/timings in Spectral Oracle.",
                "Identical frames = static replayable code; shifting encrypted payload = rolling code.",
                "Never desync an authorized vehicle or garage fob during live owner use."
            )
        ),
        FieldcraftPlaybookCard(
            id = "nfc_methodology",
            title = "PN532 NFC & RFID Triage Loop",
            category = "NFC/HID",
            summary = "Identify tag family (MIFARE Classic, NTAG, DESFire, EM4100) before attempting reads or emulation.",
            checklist = listOf(
                "Hold tag flat against the T-Embed PN532 coil for 1-2 seconds; avoid metal backing interference.",
                "Save verified dumps under /sdcard/nfc/ or /sdcard/rfid/ with clear target labels.",
                "Remember: UID-only clones fail against challenge-response or crypt1-protected readers."
            )
        ),
        FieldcraftPlaybookCard(
            id = "authorized_scope",
            title = "Authorized Scope & Lab Hygiene",
            category = "Compliance",
            summary = "Keep RF TX, Evil Portals, and BadUSB payloads strictly inside owned lab hardware and authorized scopes.",
            checklist = listOf(
                "Use Faraday pouches or low-power indoor tests when prototyping Sub-GHz or BLE beacons.",
                "Verify Evil Portal SSIDs and captive templates target only your test devices.",
                "Keep BAI-Studio Risk Tiers enabled so High-risk TX requires hold-to-confirm or IO0 press."
            )
        ),
        FieldcraftPlaybookCard(
            id = "badusb_safety",
            title = "BadUSB / BadBLE Dry-Run Mindset",
            category = "HID Ops",
            summary = "Test DuckyScript timing and OS keyboard layouts safely before plugging into a target host.",
            checklist = listOf(
                "Add initial DELAY 1500+ for USB HID enumeration on Windows/macOS/Linux.",
                "Verify target keyboard layout (US vs EU) so special characters like /, |, and \" don't mangle.",
                "Stage diagnostic scripts in Payload Lab and review Risk diff before saving to /sdcard/badusb/."
            )
        )
    )

    val rfQuickMatrix: List<Pair<String, String>> = listOf(
        "Sub-GHz (300–928 MHz)" to "CC1101 ASK/OOK & 2-FSK. Common ISM: 315, 433.92, 868.35, 915 MHz. Check RAW + Princeton/Came/KeeLoq.",
        "Infrared (38 kHz)" to "NEC, Samsung32, Sony SIRC, RC5/RC6. Use Universal IR Power/Mute sweep or /sdcard/ir/ captures.",
        "NFC / RFID (13.56 MHz / 125 kHz)" to "PN532 reads MIFARE Classic, NTAG21x, DESFire UID; EM4100/HID Prox on 125 kHz.",
        "Wi-Fi (ESP32-S3 2.4 GHz)" to "AP recon (Bruce/Marauder), BSSID deauth, beacon spam, and captive Evil Portals in /sdcard/portals/.",
        "BLE & Tracker Recon" to "Advertising spam (iOS/Android/Windows) & unfiltered BLE Recon classifying AirTag, SmartTag, Fast Pair.",
        "nRF24L01+ (2.4 GHz)" to "Promiscuous ESB packet sniffing and MouseJack HID injection on vulnerable wireless dongles.",
        "BadUSB / BadBLE" to "DuckyScript HID keystroke payloads over USB OTG or Bluetooth HID (/sdcard/badusb/).",
        "BruceJS & Themes" to "JavaScript device applets (/sdcard/BruceJS/) and 320x170 UI themes (/sdcard/BruceThemes/)."
    )
}

object CoachOfflineResponder {
    fun respond(
        userText: String,
        domain: CoachDomain,
        mode: CoachMode,
        ctx: CoachContextSnapshot
    ): CoachMessage {
        val q = userText.lowercase()
        val actions = mutableListOf<CoachActionCard>()
        val reply = buildString {
            appendLine("[Offline Hybrid Coach · ${domain.shortLabel} / ${mode.label}]")
            when {
                q.contains("subghz") || q.contains("sub-ghz") || q.contains("433") || q.contains("315") || q.contains("868") || q.contains("cc1101") || q.contains(".sub") -> {
                    appendLine("1. Verify your SMA antenna is attached and tune CC1101 to the region ISM band (315 MHz NA, 433.92 MHz EU/global, 868.35 MHz EU).")
                    appendLine("2. Capture two presses: if RAW timings repeat identically, it's static OOK (e.g., Princeton/EV1527); if payloads rotate, it's rolling code.")
                    appendLine("3. Use Spectral Oracle or Signal Arsenal to demodulate/trim noisy RAW `.sub` files.")
                    actions += CoachActionCard(
                        type = CoachActionType.OPEN_ORACLE,
                        title = "Open Spectral Oracle",
                        summary = "Analyze .sub / .ir / .nfc captures with offline demodulator"
                    )
                    actions += CoachActionCard(
                        type = CoachActionType.OPEN_ARSENAL,
                        title = "Open Signal Arsenal",
                        summary = "Inspect waveforms, trim RAW .sub, or build De Bruijn sweep"
                    )
                    actions += CoachActionCard(
                        type = CoachActionType.OPEN_DOC,
                        title = "Read Sub-GHz & CC1101 Docs",
                        summary = "Open offline Bruce RF & CC1101 documentation",
                        topic = TacticalTopic.SUBGHZ
                    )
                    actions += CoachActionCard(
                        type = CoachActionType.OPEN_DOJO,
                        title = "Practice in Sub-GHz Dojo",
                        summary = "Train on Tiers 1–4 in Offline Bruce Dojo",
                        topic = TacticalTopic.SUBGHZ
                    )
                }
                q.contains("wifi") || q.contains("wi-fi") || q.contains("deauth") || q.contains("portal") || q.contains("ble") || q.contains("airtag") || q.contains("beacon") -> {
                    appendLine("1. Run AP Recon in Wireless Ops (automatically handles Bruce `wifi scan`, Marauder `scanap`/`list -a`, and BruceJS fallback).")
                    appendLine("2. For Evil Portals, stage HTML templates under `/sdcard/portals/` and test against an owned client device.")
                    appendLine("3. For BLE trackers (AirTag/SmartTag/Fast Pair), use Payload Lab -> Device Tracker Recon.")
                    actions += CoachActionCard(
                        type = CoachActionType.OPEN_WIRELESS_OPS,
                        title = "Open Wireless Ops",
                        summary = "Launch AP recon, beacon spam, Evil Portal, or BLE/nRF24 tools"
                    )
                    actions += CoachActionCard(
                        type = CoachActionType.OPEN_DOC,
                        title = "Read Wi-Fi & BLE Docs",
                        summary = "Open offline Bruce Wi-Fi documentation",
                        topic = TacticalTopic.WIFI
                    )
                    actions += CoachActionCard(
                        type = CoachActionType.OPEN_DOJO,
                        title = "Practice in Wi-Fi Dojo",
                        summary = "Train on Tiers 9–12 in Offline Bruce Dojo",
                        topic = TacticalTopic.WIFI
                    )
                }
                q.contains("badusb") || q.contains("ducky") || q.contains("hid") || q.contains("nfc") || q.contains("rfid") || q.contains("pn532") -> {
                    appendLine("1. For BadUSB DuckyScript, start with `DELAY 1500` so the host OS finishes HID enumeration.")
                    appendLine("2. Stage and validate scripts in Payload Lab before writing to `/sdcard/badusb/`.")
                    appendLine("3. For PN532 NFC, hold the card flat on the coil and verify tag type before cloning or emulating.")
                    actions += CoachActionCard(
                        type = CoachActionType.OPEN_PAYLOAD_LAB,
                        title = "Open Payload Lab",
                        summary = "Generate DuckyScript / BruceJS payloads targeting /sdcard/"
                    )
                    actions += CoachActionCard(
                        type = CoachActionType.COPY_PAYLOAD,
                        title = "Copy Safe DuckyScript Header",
                        summary = "DELAY 1500 + benign echo test template",
                        payloadText = "DELAY 1500\nREM Safe BAI-Studio HID enumeration check\nSTRING bai-studio-hid-ok\nENTER"
                    )
                }
                q.contains("ble") || q.contains("connect") || q.contains("flash") || q.contains("firmware") || q.contains("transport") || q.contains("usb") -> {
                    appendLine("1. Active transport is currently `${ctx.activeTransport}`${ctx.wifiTargetIp?.let { " ($it)" } ?: ""}.")
                    appendLine("2. Use BLE for quick CLI commands, or Bruce Wi-Fi Direct (`192.168.4.1:80`) for fast `/sdcard/` transfers.")
                    appendLine("3. For ESP32-S3 firmware updates, connect USB-C OTG and use Device Manager -> Bruce Firmware Flasher.")
                    actions += CoachActionCard(
                        type = CoachActionType.OPEN_DEVICE,
                        title = "Open Device Manager",
                        summary = "Check BLE / Wi-Fi link, /sdcard/ files, or USB OTG flasher"
                    )
                }
                mode == CoachMode.BLUE_TEAM -> {
                    appendLine("RF & Physical Hardening Checklist:")
                    appendLine("- Replace static OOK/DIP remotes with authenticated rolling-code or AES-encrypted transceivers.")
                    appendLine("- Upgrade legacy MIFARE Classic / UID-only access badges to DESFire EV2/EV3 with mutual auth.")
                    appendLine("- Enforce WPA3-SAE / PMF (802.11w) to block unauthenticated Wi-Fi deauth frames.")
                }
                mode == CoachMode.DRILL -> {
                    appendLine("Quick Field Drill: You capture a 433.92 MHz gate remote twice in Signal Arsenal. Press 1 and Press 2 show identical 24-bit OOK timings (`TE=350us`).")
                    appendLine("Question: Is this fixed-code or rolling-code, which decoder family likely applies, and what is the primary physical defense?")
                    appendLine("Hint: Identical 24-bit OOK frames = static fixed code (Princeton / EV1527); upgrade receiver to rolling-code or encrypted auth.")
                }
                else -> {
                    appendLine("Hardware Context: Transport=${ctx.activeTransport}, Provider=${ctx.activeProvider}, Cached Captures=${ctx.cachedCaptureCount}.")
                    appendLine("Ask about a specific subsystem (Sub-GHz 433/315 MHz, IR, PN532 NFC, Wi-Fi/BLE, nRF24, BadUSB DuckyScript, or BruceJS) and I'll guide you step by step.")
                    actions += CoachActionCard(
                        type = CoachActionType.SEND_TO_CHAT,
                        title = "Ask Tactical Chat",
                        summary = "Send a hardware status & /sdcard/ scan prompt to main Chat",
                        payloadText = "Check my LilyGO T-Embed connection status and list recent captures on /sdcard/."
                    )
                }
            }
        }.trim()

        return CoachMessage(
            isUser = false,
            text = reply,
            domain = domain,
            mode = mode,
            isOfflineFallback = true,
            actions = actions
        )
    }
}

@Serializable
data class CoachPersistedState(
    val messages: List<CoachMessage> = emptyList(),
    val drillsCompleted: Int = 0
)

@Singleton
class CoachMemoryManager @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val file: File by lazy {
        File(context.filesDir, "coach/coach_memory.json").apply { parentFile?.mkdirs() }
    }

    private val _state = MutableStateFlow(loadFromDisk())
    val state: StateFlow<CoachPersistedState> = _state.asStateFlow()

    private fun loadFromDisk(): CoachPersistedState {
        if (!file.exists()) return CoachPersistedState()
        return runCatching { json.decodeFromString<CoachPersistedState>(file.readText()) }
            .getOrDefault(CoachPersistedState())
    }

    private fun persist(next: CoachPersistedState) {
        _state.value = next
        runCatching { file.writeText(json.encodeToString(next)) }
    }

    fun appendMessages(vararg msgs: CoachMessage) {
        val merged = (_state.value.messages + msgs).takeLast(80)
        persist(_state.value.copy(messages = merged))
    }

    fun togglePin(messageId: String) {
        val updated = _state.value.messages.map {
            if (it.id == messageId) it.copy(pinned = !it.pinned) else it
        }
        persist(_state.value.copy(messages = updated))
    }

    fun incrementDrillMastery() {
        persist(_state.value.copy(drillsCompleted = _state.value.drillsCompleted + 1))
    }

    fun clearHistory() {
        val pinnedOnly = _state.value.messages.filter { it.pinned }
        persist(_state.value.copy(messages = pinnedOnly))
    }

    fun buildSystemPrompt(domain: CoachDomain, mode: CoachMode, ctx: CoachContextSnapshot): String {
        return buildString {
            appendLine("You are BAI-Studio Intelligent Tactical Coach (${domain.label} · ${mode.label} mode) for the LilyGO T-Embed CC1101 running Bruce firmware.")
            appendLine("Operate strictly within authorized lab/hardware-ownership scope. Never fabricate hardware telemetry, scan results, or file contents.")
            appendLine("Current App Context: Screen=${ctx.activeRouteTitle}, Transport=${ctx.activeTransport}${ctx.wifiTargetIp?.let { " ($it)" } ?: ""}, AI Provider=${ctx.activeProvider}, CachedCaptures=${ctx.cachedCaptureCount}.")
            appendLine("Mode guidance: ${mode.subtitle}. Keep answers concise, accurate, and actionable for mobile operators.")
        }
    }
}
