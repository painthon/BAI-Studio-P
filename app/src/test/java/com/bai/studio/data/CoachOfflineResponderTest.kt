package com.bai.studio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachOfflineResponderTest {

    private val sampleCtx = CoachContextSnapshot(
        activeTransport = "BLE",
        wifiTargetIp = "192.168.4.1",
        activeProvider = "GEMINI",
        activeRouteTitle = "Chat"
    )

    @Test
    fun subGhzQuerySuggestsOracleAndArsenal() {
        val reply = CoachOfflineResponder.respond(
            userText = "How do I decode a 433.92 MHz .sub capture?",
            domain = CoachDomain.RF_SIGNALS,
            mode = CoachMode.TACTICAL,
            ctx = sampleCtx
        )
        assertTrue(reply.isOfflineFallback)
        assertTrue(reply.actions.any { it.type == CoachActionType.OPEN_ORACLE })
        assertTrue(reply.actions.any { it.type == CoachActionType.OPEN_ARSENAL })
    }

    @Test
    fun wifiQuerySuggestsWirelessOps() {
        val reply = CoachOfflineResponder.respond(
            userText = "Run Wi-Fi AP recon and Evil Portal test",
            domain = CoachDomain.WIRELESS,
            mode = CoachMode.TACTICAL,
            ctx = sampleCtx
        )
        assertTrue(reply.actions.any { it.type == CoachActionType.OPEN_WIRELESS_OPS })
    }

    @Test
    fun badUsbQuerySuggestsPayloadLabAndHeader() {
        val reply = CoachOfflineResponder.respond(
            userText = "Write a BadUSB DuckyScript",
            domain = CoachDomain.NFC_HID,
            mode = CoachMode.TACTICAL,
            ctx = sampleCtx
        )
        assertTrue(reply.actions.any { it.type == CoachActionType.OPEN_PAYLOAD_LAB })
        assertTrue(reply.actions.any { it.type == CoachActionType.COPY_PAYLOAD })
    }

    @Test
    fun drillAndBlueTeamModesRespondCleanly() {
        val drill = CoachOfflineResponder.respond(
            userText = "Give me a drill",
            domain = CoachDomain.RF_SIGNALS,
            mode = CoachMode.DRILL,
            ctx = sampleCtx
        )
        assertEquals(CoachMode.DRILL, drill.mode)
        assertTrue(drill.text.contains("Field Drill"))

        val blue = CoachOfflineResponder.respond(
            userText = "How do I defend?",
            domain = CoachDomain.RF_SIGNALS,
            mode = CoachMode.BLUE_TEAM,
            ctx = sampleCtx
        )
        assertTrue(blue.text.contains("Hardening"))
    }
}
