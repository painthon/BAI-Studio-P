package com.bai.studio.domain

import com.bai.studio.domain.protocol.RawSubGhzDemodulator
import com.bai.studio.domain.protocol.SubGhzParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RawSubGhzDemodulatorTest {

    @Test
    fun `demodulate decodes CAME 12-bit RAW OOK timings`() {
        val te = 320
        val bits = "101011001101" // 0xACD
        val frame = buildString {
            for (ch in bits) {
                if (ch == '0') append("$te ${-(te * 2)} ")
                else append("${te * 2} -$te ")
            }
            append("$te ${-(te * 18)}")
        }
        val content = """
            Filetype: Flipper SubGhz RAW File
            Version: 1
            Frequency: 433920000
            Preset: FuriHalSubGhzPresetOok650Async
            Protocol: RAW
            RAW_Data: 45 -50 $frame $frame $frame
        """.trimIndent()

        val demod = RawSubGhzDemodulator.demodulate(content)
        assertNotNull(demod)
        assertEquals("CAME", demod!!.protocolName)
        assertEquals(bits, demod.bits)
        assertEquals(320, demod.teUs)
        assertEquals(2, demod.longRatio)
        assertEquals("00 00 00 00 00 00 0A CD", demod.hexKey)
        assertEquals(3, demod.repeatCount)

        val parsed = SubGhzParser.parse(content)
        assertNotNull(parsed)
        assertEquals("CAME", parsed!!.protocol)
        assertEquals("0000000000000ACD", parsed.data["key"])
    }

    @Test
    fun `demodulate decodes Princeton 24-bit 1 to 3 PWM with sync pilot`() {
        val te = 350
        val bits = "000100100011010001010110" // 0x123456
        val frame = buildString {
            for (ch in bits) {
                if (ch == '0') append("$te ${-(te * 3)} ")
                else append("${te * 3} -$te ")
            }
            // Trailing PT2262 pilot high pulse + long sync gap
            append("$te ${-(te * 30)}")
        }
        val content = """
            Filetype: Flipper SubGhz RAW File
            Version: 1
            Frequency: 433920000
            Preset: FuriHalSubGhzPresetOok650Async
            Protocol: RAW
            RAW_Data: $frame $frame
        """.trimIndent()

        val demod = RawSubGhzDemodulator.demodulate(content)
        assertNotNull(demod)
        assertEquals("Princeton", demod!!.protocolName)
        assertEquals(24, demod.bitLength)
        assertEquals("00 00 00 00 00 12 34 56", demod.hexKey)
        assertEquals(3, demod.longRatio)

        val cleaned = RawSubGhzDemodulator.buildCleanedRawSubContent(content)
        assertNotNull(cleaned)
        assertTrue(cleaned!!.contains("Protocol: RAW"))
        assertTrue(cleaned.contains("Frequency: 433920000"))
        assertTrue(cleaned.contains("Princeton"))
    }
}
