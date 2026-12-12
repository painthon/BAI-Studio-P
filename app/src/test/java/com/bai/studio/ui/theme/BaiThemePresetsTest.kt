package com.bai.studio.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaiThemePresetsTest {

    @Test
    fun allPresetsResolveAndMapToPalettes() {
        assertEquals(7, BaiThemePreset.entries.size)
        BaiThemePreset.entries.forEach { preset ->
            assertEquals(preset, BaiThemePreset.fromId(preset.id))
            val spec = BaiPalettes.specFor(preset)
            assertTrue(spec.bgArgb != spec.textPrimaryArgb)
        }
        assertEquals(BaiThemePreset.EXECUTIVE_OBSIDIAN, BaiThemePreset.fromId("unknown"))
        assertTrue(BaiThemePreset.DAYLIGHT_SLATE.isLight)
        assertFalse(BaiThemePreset.EXECUTIVE_OBSIDIAN.isLight)
    }

    @Test
    fun uiModesAndReadingScalesResolve() {
        assertEquals(BaiUiMode.EXECUTIVE_COMMAND, BaiUiMode.fromId("executive_command"))
        assertEquals(BaiUiMode.CLASSIC, BaiUiMode.fromId("classic"))
        assertEquals(BaiUiMode.EXECUTIVE_COMMAND, BaiUiMode.fromId(null))

        assertEquals(BaiReadingScale.COMPACT, BaiReadingScale.fromId("compact"))
        assertEquals(BaiReadingScale.COMFORTABLE, BaiReadingScale.fromId("comfortable"))
        assertEquals(BaiReadingScale.LARGE, BaiReadingScale.fromId("large"))
    }
}
