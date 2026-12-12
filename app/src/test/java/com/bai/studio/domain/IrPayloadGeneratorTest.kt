package com.bai.studio.domain

import com.bai.studio.domain.model.IrPayloadGenerator
import com.bai.studio.domain.model.SignalParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IrPayloadGeneratorTest {

    @Test
    fun `buildUniversalIrContent creates valid multi-protocol Flipper IR bundle`() {
        val content = IrPayloadGenerator.buildUniversalIrContent(IrPayloadGenerator.SweepTarget.TV_POWER)
        assertTrue(content.startsWith("Filetype: IR signals file"))
        val parsed = SignalParser.parseInfrared(content, "/sdcard/ir/universal_tv_power.ir", "universal_tv_power")
        assertTrue(parsed.size >= 10)
        assertTrue(parsed.any { it.protocol == "Samsung32" })
        assertTrue(parsed.any { it.protocol == "NEC" })
        assertTrue(parsed.any { it.protocol == "SIRC" })
        assertTrue(parsed.any { it.protocol == "RC5" })
        assertEquals("Samsung_Power", parsed.first().name)
    }
}
