package com.bai.studio.firmware

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.Inflater

class BruceFirmwareFlasherTest {

    @Test
    fun `slipEncode and SlipFrameDecoder round-trip special bytes across split chunks`() {
        val original = byteArrayOf(0x01, 0xC0.toByte(), 0x55, 0xDB.toByte(), 0xDC.toByte(), 0xDD.toByte(), 0x7F)
        val encoded = Esp32BootloaderProtocol.slipEncode(original)

        assertEquals(Esp32BootloaderProtocol.SLIP_END, encoded.first())
        assertEquals(Esp32BootloaderProtocol.SLIP_END, encoded.last())

        val decoder = Esp32BootloaderProtocol.SlipFrameDecoder()
        val mid = encoded.size / 2
        val part1 = decoder.feed(encoded.copyOfRange(0, mid))
        val part2 = decoder.feed(encoded.copyOfRange(mid, encoded.size))

        val frames = part1 + part2
        assertEquals(1, frames.size)
        assertArrayEquals(original, frames[0])
    }

    @Test
    fun `computeChecksum uses 0xEF XOR magic`() {
        val data = byteArrayOf(0x10, 0x20, 0x33)
        // 0xEF ^ 0x10 ^ 0x20 ^ 0x33 = 0xEC
        val expected = 0xEF xor 0x10 xor 0x20 xor 0x33
        assertEquals(expected, Esp32BootloaderProtocol.computeChecksum(data))
    }

    @Test
    fun `parseResponseFrame decodes ESP32 ROM success and error status`() {
        // Response: dir=0x01, op=0x08 (SYNC), size=2, val=0x12345678, data=[0x00, 0x00]
        val okFrame = byteArrayOf(
            0x01, 0x08, 0x02, 0x00,
            0x78, 0x56, 0x34, 0x12,
            0x00, 0x00
        )
        val okParsed = Esp32BootloaderProtocol.parseResponseFrame(okFrame)
        assertNotNull(okParsed)
        assertTrue(okParsed!!.isSuccess)
        assertEquals(0x08.toByte(), okParsed.opcode)
        assertEquals(0x12345678, okParsed.value)

        val errFrame = byteArrayOf(
            0x01, 0x10, 0x02, 0x00,
            0x00, 0x00, 0x00, 0x00,
            0x01, 0x05
        )
        val errParsed = Esp32BootloaderProtocol.parseResponseFrame(errFrame)
        assertNotNull(errParsed)
        assertFalse(errParsed!!.isSuccess)
        assertEquals(1, errParsed.status)
        assertEquals(5, errParsed.error)
    }

    @Test
    fun `deflateCompress produces valid zlib stream and FlashDefl payloads have expected sizes`() {
        val raw = ByteArray(32 * 1024) { (it % 251).toByte() }
        val compressed = Esp32BootloaderProtocol.deflateCompress(raw)
        assertTrue(compressed.isNotEmpty())
        assertTrue(compressed.size < raw.size)

        // Verify zlib decompression matches original
        val inflater = Inflater()
        inflater.setInput(compressed)
        val restored = ByteArray(raw.size)
        val count = inflater.inflate(restored)
        inflater.end()
        assertEquals(raw.size, count)
        assertArrayEquals(raw, restored)

        val begin = Esp32BootloaderProtocol.buildFlashDeflBeginPayload(
            uncompressedSize = raw.size,
            numBlocks = 2,
            blockSize = Esp32BootloaderProtocol.FLASH_WRITE_SIZE,
            offset = 0
        )
        assertEquals(16, begin.size)

        val dataPacket = Esp32BootloaderProtocol.buildFlashDeflDataPayload(compressed.copyOfRange(0, 128), seq = 0)
        assertEquals(16 + 128, dataPacket.size)

        val endPacket = Esp32BootloaderProtocol.buildFlashDeflEndPayload(reboot = true)
        assertEquals(4, endPacket.size)
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), endPacket)
    }

    @Test
    fun `parseLatestBetaReleaseFromList prioritizes betaRelease prerelease and uses asset updated_at`() {
        val json = """
            [
              {
                "tag_name": "1.17",
                "name": "Bruce Release 1.17",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-11-12T22:26:17Z",
                "html_url": "https://github.com/BruceDevices/firmware/releases/tag/1.17",
                "assets": [
                  {
                    "name": "Bruce-lilygo-t-embed-cc1101.bin",
                    "size": 4644672,
                    "updated_at": "2026-11-12T23:43:14Z",
                    "browser_download_url": "https://github.com/BruceDevices/firmware/releases/download/1.17/Bruce-lilygo-t-embed-cc1101.bin"
                  }
                ]
              },
              {
                "tag_name": "betaRelease",
                "name": "betaRelease commit (6c8ae73)",
                "draft": false,
                "prerelease": true,
                "published_at": "2025-09-03T00:01:20Z",
                "html_url": "https://github.com/BruceDevices/firmware/releases/tag/betaRelease",
                "assets": [
                  {
                    "name": "Bruce-lilygo-t-embed-cc1101.bin",
                    "size": 4662512,
                    "updated_at": "2026-12-08T18:03:56Z",
                    "browser_download_url": "https://github.com/BruceDevices/firmware/releases/download/betaRelease/Bruce-lilygo-t-embed-cc1101.bin"
                  },
                  {
                    "name": "Bruce-lilygo-t-embed.bin",
                    "size": 4651488,
                    "updated_at": "2026-12-08T18:03:56Z",
                    "browser_download_url": "https://github.com/BruceDevices/firmware/releases/download/betaRelease/Bruce-lilygo-t-embed.bin"
                  }
                ]
              }
            ]
        """.trimIndent()

        val cc1101 = BruceReleaseService.parseLatestBetaReleaseFromList(
            json,
            BruceBoardVariant.T_EMBED_CC1101
        )
        assertNotNull(cc1101)
        assertEquals("betaRelease", cc1101!!.tagName)
        assertEquals("2026-12-08T18:03:56Z", cc1101.publishedAt)
        assertEquals("Bruce-lilygo-t-embed-cc1101.bin", cc1101.assetName)
        assertEquals(4662512L, cc1101.sizeBytes)

        val standard = BruceReleaseService.parseLatestBetaReleaseFromList(
            json,
            BruceBoardVariant.T_EMBED
        )
        assertNotNull(standard)
        assertEquals("Bruce-lilygo-t-embed.bin", standard!!.assetName)

        // Draft releases must still be rejected
        val draftObj = """
            {
              "tag_name": "betaRelease",
              "prerelease": true,
              "draft": true,
              "assets": [
                {
                  "name": "Bruce-lilygo-t-embed-cc1101.bin",
                  "size": 4600000,
                  "browser_download_url": "https://github.com/BruceDevices/firmware/releases/download/betaRelease/Bruce-lilygo-t-embed-cc1101.bin"
                }
              ]
            }
        """.trimIndent()
        assertNull(
            BruceReleaseService.parseLatestBetaReleaseFromObject(
                draftObj,
                BruceBoardVariant.T_EMBED_CC1101
            )
        )
    }

    @Test
    fun `bruce beta battery and attack command builders work as expected`() {
        assertEquals(85, com.bai.studio.ble.BruceFileSystem.parseBatteryPercent("[BAT] 85% charging=0"))
        assertFalse(com.bai.studio.ble.BruceFileSystem.parseChargingState("[BAT] 85% charging=0"))
        assertTrue(com.bai.studio.ble.BruceFileSystem.parseChargingState("[BAT] 85% charging=1 adc=2100mV"))

        assertEquals(
            "wifi karma start hop=2000 deauth=30000 threshold=3 delay=2000 portal=login",
            com.bai.studio.ble.BruceProtocol.buildKarmaAttackCommand(portalName = "login")
        )
        assertEquals(
            "ble_spam apple adv=100 gap=20 tx=9 rand=1",
            com.bai.studio.ble.BruceProtocol.buildConfiguredBleSpamCommand(target = "apple")
        )
        assertEquals(
            "rfid emulate AA:BB:CC:DD",
            com.bai.studio.ble.BruceProtocol.buildRfidEmulateArgsCommand("AA:BB:CC:DD")
        )
    }

    @Test
    fun `board variant targets T-Embed CC1101 and prompt gates nRF24`() {
        assertEquals("T-Embed CC1101", BruceBoardVariant.T_EMBED_CC1101.displayName)
        assertEquals("Bruce-lilygo-t-embed-cc1101.bin", BruceBoardVariant.T_EMBED_CC1101.assetName)

        val defaultPrompt = com.bai.studio.ai.BaiPrompts.systemPrompt(externalNrf24Enabled = false)
        assertTrue(defaultPrompt.contains("LilyGO T-Embed CC1101"))
        assertFalse(defaultPrompt.contains("nrf24_scan"))
        assertFalse(defaultPrompt.contains("nrf24_mousejack"))

        val nrfPrompt = com.bai.studio.ai.BaiPrompts.systemPrompt(externalNrf24Enabled = true)
        assertTrue(nrfPrompt.contains("nrf24_scan"))
        assertTrue(nrfPrompt.contains("nrf24_mousejack"))
    }
}
