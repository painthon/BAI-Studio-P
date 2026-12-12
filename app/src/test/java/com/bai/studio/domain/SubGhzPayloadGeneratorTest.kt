package com.bai.studio.domain

import com.bai.studio.domain.model.SubGhzPayloadGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubGhzPayloadGeneratorTest {

    @Test
    fun `deBruijnBits contains every n-bit codeword`() {
        val n = 6
        val bits = SubGhzPayloadGenerator.generateDeBruijnBits(n)
        assertEquals((1 shl n) + (n - 1), bits.size)

        val observedCodes = mutableSetOf<Int>()
        for (i in 0 until (bits.size - n + 1)) {
            var code = 0
            for (bitIdx in 0 until n) {
                code = (code shl 1) or bits[i + bitIdx]
            }
            observedCodes.add(code)
        }
        assertEquals(1 shl n, observedCodes.size)
    }

    @Test
    fun `buildDeBruijnSubContent emits valid RAW Flipper header and bounded lines`() {
        val content = SubGhzPayloadGenerator.buildDeBruijnSubContent(
            protocol = SubGhzPayloadGenerator.DeBruijnProtocol.CHAMBERLAIN_9BIT,
            frequencyHz = 315_000_000L
        )
        assertTrue(content.contains("Filetype: Flipper SubGhz RAW File"))
        assertTrue(content.contains("Frequency: 315000000"))
        assertTrue(content.contains("Protocol: RAW"))
        assertTrue(content.contains("RAW_Data: "))
        val rawLines = content.lines().filter { it.startsWith("RAW_Data:") }
        assertTrue(rawLines.isNotEmpty())
        rawLines.forEach { line ->
            val values = line.removePrefix("RAW_Data:").trim().split(" ")
            assertTrue(values.size <= 48)
        }
    }

    @Test
    fun `buildPrincetonKeySubContent formats 24-bit padded key`() {
        val sub = SubGhzPayloadGenerator.buildPrincetonKeySubContent("a5f", 433_920_000L, 350)
        assertTrue(sub.contains("Protocol: Princeton"))
        assertTrue(sub.contains("Bit: 24"))
        assertTrue(sub.contains("Key: 00 00 00 00 00 00 0A 5F"))
        assertTrue(sub.contains("TE: 350"))
    }

    @Test
    fun `findProtocol resolves common gate and doorbell queries`() {
        assertEquals(SubGhzPayloadGenerator.DeBruijnProtocol.CAME_12BIT, SubGhzPayloadGenerator.findProtocol("came gate"))
        assertEquals(SubGhzPayloadGenerator.DeBruijnProtocol.PRINCETON_8BIT, SubGhzPayloadGenerator.findProtocol("ev1527"))
        assertNotNull(SubGhzPayloadGenerator.findProtocol("nice"))
    }
}
