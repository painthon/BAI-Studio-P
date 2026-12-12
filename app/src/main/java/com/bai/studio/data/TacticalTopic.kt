package com.bai.studio.data

import kotlinx.serialization.Serializable

/**
 * Canonical topic hub linking App Screens, Bruce Docs, Bruce Dojo, Tactical Coach, and MindMap.
 */
@Serializable
enum class TacticalTopic(
    val id: String,
    val title: String,
    val shortLabel: String,
    val docSlug: String,
    val screenRoute: String,
    val coachDomain: CoachDomain
) {
    SUBGHZ(
        id = "subghz",
        title = "Sub-GHz & RF (CC1101)",
        shortLabel = "Sub-GHz",
        docSlug = "subghz",
        screenRoute = "arsenal",
        coachDomain = CoachDomain.RF_SIGNALS
    ),
    IR(
        id = "ir",
        title = "Infrared (38 kHz)",
        shortLabel = "IR",
        docSlug = "ir",
        screenRoute = "oracle",
        coachDomain = CoachDomain.RF_SIGNALS
    ),
    WIFI(
        id = "wifi",
        title = "Wi-Fi & Evil Portals",
        shortLabel = "Wi-Fi",
        docSlug = "wifi",
        screenRoute = "wireless_ops",
        coachDomain = CoachDomain.WIRELESS
    ),
    BLE(
        id = "ble",
        title = "BLE Spam & Tracker Recon",
        shortLabel = "BLE",
        docSlug = "ble",
        screenRoute = "device_tracker",
        coachDomain = CoachDomain.WIRELESS
    ),
    NRF24(
        id = "nrf24",
        title = "nRF24L01+ & MouseJack",
        shortLabel = "nRF24",
        docSlug = "nrf24",
        screenRoute = "wireless_ops",
        coachDomain = CoachDomain.RF_SIGNALS
    ),
    NFC_RFID(
        id = "nfc_rfid",
        title = "NFC & RFID (PN532)",
        shortLabel = "NFC/RFID",
        docSlug = "rfid",
        screenRoute = "oracle",
        coachDomain = CoachDomain.NFC_HID
    ),
    BADUSB(
        id = "badusb",
        title = "BadUSB & DuckyScript",
        shortLabel = "BadUSB",
        docSlug = "badusb",
        screenRoute = "payload_lab",
        coachDomain = CoachDomain.NFC_HID
    ),
    BRUCE_JS(
        id = "bruce_js",
        title = "BruceJS & Themes",
        shortLabel = "BruceJS",
        docSlug = "brucejs",
        screenRoute = "faphub",
        coachDomain = CoachDomain.STUDIO
    ),
    HARDWARE(
        id = "hardware",
        title = "T-Embed Hardware & Flashing",
        shortLabel = "Hardware",
        docSlug = "hardware",
        screenRoute = "device",
        coachDomain = CoachDomain.PSYCHOLOGY
    );

    companion object {
        fun fromRoute(route: String?): TacticalTopic = when (route) {
            "wireless_ops" -> WIFI
            "device_tracker" -> BLE
            "arsenal" -> SUBGHZ
            "oracle" -> SUBGHZ
            "payload_lab" -> BADUSB
            "faphub" -> BRUCE_JS
            "device", "files", "ops_center" -> HARDWARE
            else -> SUBGHZ
        }

        fun fromDocSlug(slug: String): TacticalTopic =
            entries.firstOrNull { slug.contains(it.docSlug, ignoreCase = true) || slug.contains(it.id, ignoreCase = true) }
                ?: HARDWARE

        fun fromDomain(domain: CoachDomain): TacticalTopic = when (domain) {
            CoachDomain.RF_SIGNALS -> SUBGHZ
            CoachDomain.WIRELESS -> WIFI
            CoachDomain.NFC_HID -> NFC_RFID
            CoachDomain.STUDIO -> BRUCE_JS
            CoachDomain.PSYCHOLOGY -> HARDWARE
        }
    }
}
