package com.bai.studio.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossModuleIntegrationTest {

    @Test
    fun tacticalTopicMapsConsistentlyAcrossModules() {
        assertEquals(TacticalTopic.WIFI, TacticalTopic.fromRoute("wireless_ops"))
        assertEquals(TacticalTopic.WIFI, TacticalTopic.fromDocSlug("WiFi.md"))
        assertEquals(CoachDomain.WIRELESS, TacticalTopic.WIFI.coachDomain)

        assertEquals(TacticalTopic.SUBGHZ, TacticalTopic.fromRoute("arsenal"))
        assertEquals(TacticalTopic.BADUSB, TacticalTopic.fromRoute("payload_lab"))
        assertEquals(TacticalTopic.HARDWARE, TacticalTopic.fromRoute("device"))
    }

    @Test
    fun dojoCatalogHas20TiersAndEvaluatesCorrectly() {
        assertEquals(20, BruceDojoCatalog.tiers.size)
        val tier1 = BruceDojoCatalog.tiers.first()
        val pass = BruceDojoCatalog.evaluate(tier1, "Seat the SMA antenna and use ASK/OOK modulation")
        assertTrue(pass.passed)
        assertEquals(100, pass.scorePercent)

        val fail = BruceDojoCatalog.evaluate(tier1, "Check the screen brightness")
        assertFalse(fail.passed)
    }

    @Test
    fun mindMapOutlineCodecRoundTripsCleanly() {
        val root = MindMapNode(
            label = "Wi-Fi Field Plan",
            note = "Lab only",
            children = listOf(
                MindMapNode(label = "AP Recon", note = "Wireless Ops"),
                MindMapNode(label = "PMF Check")
            )
        )
        val md = MindMapOutlineCodec.toMarkdownOutline(root)
        val parsed = MindMapOutlineCodec.fromMarkdownOutline(md)
        assertEquals("Wi-Fi Field Plan", parsed.label)
        assertEquals("Lab only", parsed.note)
        assertEquals(2, parsed.children.size)
        assertEquals("AP Recon", parsed.children[0].label)
        assertEquals("Wireless Ops", parsed.children[0].note)
        assertEquals("PMF Check", parsed.children[1].label)
    }

    @Test
    fun mindMapManagerStoreInitializesWithoutNpeOnFreshPrefs() {
        val prefs = org.mockito.kotlin.mock<android.content.SharedPreferences>()
        val editor = org.mockito.kotlin.mock<android.content.SharedPreferences.Editor>()
        org.mockito.kotlin.whenever(prefs.getString("docs_json", null)).thenReturn(null)
        org.mockito.kotlin.whenever(prefs.edit()).thenReturn(editor)
        org.mockito.kotlin.whenever(editor.putString(org.mockito.kotlin.any(), org.mockito.kotlin.any())).thenReturn(editor)

        val ctx = org.mockito.kotlin.mock<android.content.Context>()

        val store = MindMapManagerStore(ctx, prefs)
        assertTrue(store.documents.value.isNotEmpty())
    }

    @Test
    fun allBundledBruceDocsAndUserManualAssetsExistOnDisk() {
        val assetsDir = java.io.File("src/main/assets/bruce_docs")
        assertTrue("bruce_docs assets folder must exist", assetsDir.isDirectory)
        val manual = java.io.File(assetsDir, "BAI-Studio-Manual.md")
        assertTrue("Bundled in-app BAI-Studio-Manual.md must exist and be non-empty", manual.isFile && manual.length() > 1000L)
        val mdFiles = assetsDir.listFiles { f -> f.isFile && f.name.endsWith(".md") }.orEmpty()
        assertEquals("Expected BAI-Studio-Manual.md + 23 Bruce Wiki docs", 24, mdFiles.size)
    }
}
