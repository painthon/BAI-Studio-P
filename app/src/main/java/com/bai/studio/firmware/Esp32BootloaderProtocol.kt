package com.bai.studio.firmware

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

/**
 * Pure-Kotlin ESP32/ESP32-S3 ROM Bootloader SLIP framing and command packet codec.
 * Supports SYNC, SPI_ATTACH, SPI_SET_PARAMS, CHANGE_BAUDRATE, and compressed
 * FLASH_DEFL_BEGIN / FLASH_DEFL_DATA / FLASH_DEFL_END flashing.
 */
object Esp32BootloaderProtocol {

    const val SLIP_END: Byte = 0xC0.toByte()
    const val SLIP_ESC: Byte = 0xDB.toByte()
    const val SLIP_ESC_END: Byte = 0xDC.toByte()
    const val SLIP_ESC_ESC: Byte = 0xDD.toByte()

    const val DIR_REQUEST: Byte = 0x00
    const val DIR_RESPONSE: Byte = 0x01

    const val CMD_FLASH_BEGIN: Byte = 0x02
    const val CMD_FLASH_DATA: Byte = 0x03
    const val CMD_FLASH_END: Byte = 0x04
    const val CMD_SYNC: Byte = 0x08
    const val CMD_SPI_SET_PARAMS: Byte = 0x0B
    const val CMD_SPI_ATTACH: Byte = 0x0D
    const val CMD_CHANGE_BAUDRATE: Byte = 0x0F
    const val CMD_FLASH_DEFL_BEGIN: Byte = 0x10
    const val CMD_FLASH_DEFL_DATA: Byte = 0x11
    const val CMD_FLASH_DEFL_END: Byte = 0x12

    const val ESP_CHECKSUM_MAGIC: Int = 0xEF
    const val FLASH_WRITE_SIZE: Int = 0x4000 // 16 KiB per block
    const val DEFAULT_FLASH_SIZE_BYTES: Int = 16 * 1024 * 1024 // 16 MiB (T-Embed CC1101)

    data class ResponseFrame(
        val direction: Int,
        val opcode: Byte,
        val value: Int,
        val data: ByteArray,
        val status: Int,
        val error: Int
    ) {
        val isSuccess: Boolean get() = direction == 0x01 && status == 0
    }

    fun slipEncode(payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(payload.size + 16)
        out.write(SLIP_END.toInt() and 0xFF)
        for (b in payload) {
            when (b) {
                SLIP_END -> {
                    out.write(SLIP_ESC.toInt() and 0xFF)
                    out.write(SLIP_ESC_END.toInt() and 0xFF)
                }
                SLIP_ESC -> {
                    out.write(SLIP_ESC.toInt() and 0xFF)
                    out.write(SLIP_ESC_ESC.toInt() and 0xFF)
                }
                else -> out.write(b.toInt() and 0xFF)
            }
        }
        out.write(SLIP_END.toInt() and 0xFF)
        return out.toByteArray()
    }

    class SlipFrameDecoder {
        private val buffer = ByteArrayOutputStream(256)
        private var inFrame = false
        private var escaped = false

        fun feed(bytes: ByteArray, length: Int = bytes.size): List<ByteArray> {
            val frames = mutableListOf<ByteArray>()
            for (i in 0 until length) {
                val b = bytes[i]
                if (!inFrame) {
                    if (b == SLIP_END) {
                        inFrame = true
                        escaped = false
                        buffer.reset()
                    }
                    continue
                }

                if (escaped) {
                    escaped = false
                    when (b) {
                        SLIP_ESC_END -> buffer.write(SLIP_END.toInt() and 0xFF)
                        SLIP_ESC_ESC -> buffer.write(SLIP_ESC.toInt() and 0xFF)
                        else -> buffer.write(b.toInt() and 0xFF)
                    }
                } else {
                    when (b) {
                        SLIP_END -> {
                            if (buffer.size() > 0) {
                                frames.add(buffer.toByteArray())
                                buffer.reset()
                            }
                            // Stay inFrame=true so back-to-back 0xC0 delimiters still work
                        }
                        SLIP_ESC -> escaped = true
                        else -> buffer.write(b.toInt() and 0xFF)
                    }
                }
            }
            return frames
        }

        fun reset() {
            buffer.reset()
            inFrame = false
            escaped = false
        }
    }

    fun computeChecksum(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var state = ESP_CHECKSUM_MAGIC
        val end = offset + length
        for (i in offset until end) {
            state = state xor (data[i].toInt() and 0xFF)
        }
        return state and 0xFF
    }

    fun buildCommandPacket(
        opcode: Byte,
        payload: ByteArray = ByteArray(0),
        checksum: Int = 0
    ): ByteArray {
        val raw = ByteArray(8 + payload.size)
        raw[0] = DIR_REQUEST
        raw[1] = opcode
        putU16LE(raw, 2, payload.size)
        putU32LE(raw, 4, checksum)
        if (payload.isNotEmpty()) {
            System.arraycopy(payload, 0, raw, 8, payload.size)
        }
        return slipEncode(raw)
    }

    fun parseResponseFrame(frame: ByteArray): ResponseFrame? {
        if (frame.size < 8) return null
        val direction = frame[0].toInt() and 0xFF
        val opcode = frame[1]
        val dataSize = (frame[2].toInt() and 0xFF) or ((frame[3].toInt() and 0xFF) shl 8)
        val value = getU32LE(frame, 4)
        val available = (frame.size - 8).coerceAtLeast(0)
        val actualDataSize = dataSize.coerceAtMost(available)
        val data = frame.copyOfRange(8, 8 + actualDataSize)

        val status: Int
        val error: Int
        if (data.size >= 2) {
            status = data[data.size - 2].toInt() and 0xFF
            error = data[data.size - 1].toInt() and 0xFF
        } else {
            status = 1
            error = 0xFF
        }

        return ResponseFrame(
            direction = direction,
            opcode = opcode,
            value = value,
            data = data,
            status = status,
            error = error
        )
    }

    fun buildSyncPayload(): ByteArray {
        val payload = ByteArray(36)
        payload[0] = 0x07
        payload[1] = 0x07
        payload[2] = 0x12
        payload[3] = 0x20
        for (i in 4 until 36) {
            payload[i] = 0x55
        }
        return payload
    }

    fun buildSpiAttachPayload(): ByteArray = ByteArray(8)

    fun buildSpiSetParamsPayload(
        totalFlashBytes: Int = DEFAULT_FLASH_SIZE_BYTES,
        blockSize: Int = 64 * 1024,
        sectorSize: Int = 4096,
        pageSize: Int = 256,
        statusMask: Int = 0xFFFF
    ): ByteArray {
        val payload = ByteArray(24)
        putU32LE(payload, 0, 0) // fl_id
        putU32LE(payload, 4, totalFlashBytes)
        putU32LE(payload, 8, blockSize)
        putU32LE(payload, 12, sectorSize)
        putU32LE(payload, 16, pageSize)
        putU32LE(payload, 20, statusMask)
        return payload
    }

    fun buildChangeBaudratePayload(newBaud: Int, oldBaud: Int = 0): ByteArray {
        val payload = ByteArray(8)
        putU32LE(payload, 0, newBaud)
        putU32LE(payload, 4, oldBaud)
        return payload
    }

    fun buildFlashDeflBeginPayload(
        uncompressedSize: Int,
        numBlocks: Int,
        blockSize: Int = FLASH_WRITE_SIZE,
        offset: Int = 0
    ): ByteArray {
        val payload = ByteArray(16)
        putU32LE(payload, 0, uncompressedSize)
        putU32LE(payload, 4, numBlocks)
        putU32LE(payload, 8, blockSize)
        putU32LE(payload, 12, offset)
        return payload
    }

    fun buildFlashDeflDataPayload(compressedChunk: ByteArray, seq: Int): ByteArray {
        val payload = ByteArray(16 + compressedChunk.size)
        putU32LE(payload, 0, compressedChunk.size)
        putU32LE(payload, 4, seq)
        putU32LE(payload, 8, 0)
        putU32LE(payload, 12, 0)
        System.arraycopy(compressedChunk, 0, payload, 16, compressedChunk.size)
        return payload
    }

    fun buildFlashDeflEndPayload(reboot: Boolean = true): ByteArray {
        val payload = ByteArray(4)
        putU32LE(payload, 0, if (reboot) 0 else 1)
        return payload
    }

    fun deflateCompress(raw: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        return try {
            deflater.setInput(raw)
            deflater.finish()
            val out = ByteArrayOutputStream(raw.size / 2)
            val buf = ByteArray(16 * 1024)
            while (!deflater.finished()) {
                val count = deflater.deflate(buf)
                if (count > 0) {
                    out.write(buf, 0, count)
                } else if (deflater.needsInput()) {
                    break
                }
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun putU16LE(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putU32LE(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun getU32LE(src: ByteArray, offset: Int): Int {
        return (src[offset].toInt() and 0xFF) or
            ((src[offset + 1].toInt() and 0xFF) shl 8) or
            ((src[offset + 2].toInt() and 0xFF) shl 16) or
            ((src[offset + 3].toInt() and 0xFF) shl 24)
    }
}
