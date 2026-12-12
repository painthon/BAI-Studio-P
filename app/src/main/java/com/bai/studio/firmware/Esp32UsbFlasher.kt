package com.bai.studio.firmware

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.hoho.android.usbserial.driver.CdcAcmSerialDriver
import com.hoho.android.usbserial.driver.ProbeTable
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

data class Esp32UsbCandidate(
    val deviceId: Int,
    val displayName: String,
    val vendorId: Int,
    val productId: Int,
    val hasPermission: Boolean,
    val isEspressifNativeUsb: Boolean
)

enum class FlashStage {
    PREPARING,
    SYNCING_BOOTLOADER,
    ERASING_AND_BEGIN,
    WRITING_FLASH,
    REBOOTING,
    COMPLETED
}

data class FlashProgress(
    val stage: FlashStage,
    val bytesWritten: Int = 0,
    val totalBytes: Int = 0,
    val message: String = ""
) {
    val fraction: Float
        get() = if (totalBytes > 0) (bytesWritten.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Direct USB-C OTG ESP32-S3 ROM Bootloader flasher for LilyGO T-Embed CC1101 / T-Embed.
 * Uses Android USB Host API + usb-serial-for-android to speak SLIP ROM Bootloader protocol.
 */
@Singleton
class Esp32UsbFlasher @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val espProber: UsbSerialProber by lazy {
        val table = ProbeTable().apply {
            addProduct(ESPRESSIF_VID, 0x1001, CdcAcmSerialDriver::class.java) // ESP32-S3 USB JTAG/Serial
            addProduct(ESPRESSIF_VID, 0x0002, CdcAcmSerialDriver::class.java) // ESP32-S2/S3 USB CDC
            addProduct(ESPRESSIF_VID, 0x0009, CdcAcmSerialDriver::class.java) // ESP32-S3 TinyUSB CDC
        }
        UsbSerialProber(table)
    }

    fun listCandidateDevices(): List<Esp32UsbCandidate> {
        val manager = usbManager ?: return emptyList()
        return manager.deviceList.values
            .filter { findDriverForDevice(it) != null || isSupportedEsp32UsbBridge(it) }
            .sortedByDescending { it.vendorId == ESPRESSIF_VID }
            .map { device ->
                val label = device.productName?.takeIf { it.isNotBlank() }
                    ?: if (device.vendorId == ESPRESSIF_VID) "ESP32-S3 USB-JTAG/Serial" else "USB-UART Bridge"
                Esp32UsbCandidate(
                    deviceId = device.deviceId,
                    displayName = "$label (VID:${hex4(device.vendorId)} PID:${hex4(device.productId)})",
                    vendorId = device.vendorId,
                    productId = device.productId,
                    hasPermission = manager.hasPermission(device),
                    isEspressifNativeUsb = device.vendorId == ESPRESSIF_VID
                )
            }
    }

    suspend fun flashFirmware(
        firmwareBytes: ByteArray,
        preferredDeviceId: Int? = null,
        onProgress: (FlashProgress) -> Unit = {}
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val manager = usbManager ?: return@withContext Result.failure(
            IllegalStateException("Android USB Host is unavailable on this device.")
        )

        val candidates = manager.deviceList.values
            .filter { findDriverForDevice(it) != null || isSupportedEsp32UsbBridge(it) }
            .sortedByDescending { it.vendorId == ESPRESSIF_VID }

        val targetDevice = candidates.firstOrNull { preferredDeviceId != null && it.deviceId == preferredDeviceId }
            ?: candidates.firstOrNull()
            ?: return@withContext Result.failure(
                IOException("No ESP32-S3 / USB-UART device detected. Connect your T-Embed via USB-C OTG cable.")
            )

        if (!manager.hasPermission(targetDevice)) {
            val granted = requestUsbPermission(manager, targetDevice)
            if (!granted) {
                return@withContext Result.failure(
                    SecurityException("USB permission denied for ${targetDevice.productName ?: "ESP32-S3"}.")
                )
            }
        }

        val driver = findDriverForDevice(targetDevice)
            ?: return@withContext Result.failure(
                IOException("No compatible USB serial driver for VID:${hex4(targetDevice.vendorId)} PID:${hex4(targetDevice.productId)}")
            )

        val port = driver.ports.firstOrNull()
            ?: return@withContext Result.failure(IOException("USB device has no serial ports."))

        var connection: UsbDeviceConnection? = null
        try {
            connection = manager.openDevice(targetDevice)
                ?: return@withContext Result.failure(IOException("Failed to open USB device connection."))

            port.open(connection)
            port.setParameters(115_200, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
            port.dtr = false
            port.rts = false

            onProgress(
                FlashProgress(
                    stage = FlashStage.PREPARING,
                    message = "Compressing Bruce firmware (${firmwareBytes.size / 1024} KB)..."
                )
            )
            val compressed = Esp32BootloaderProtocol.deflateCompress(firmwareBytes)
            val blockSize = Esp32BootloaderProtocol.FLASH_WRITE_SIZE
            val numBlocks = (compressed.size + blockSize - 1) / blockSize

            onProgress(
                FlashProgress(
                    stage = FlashStage.SYNCING_BOOTLOADER,
                    message = "Entering ESP32-S3 bootloader (if it stalls, hold center rotary/BOOT and tap Reset)..."
                )
            )
            enterBootloaderAndSync(port)

            // Attach default SPI flash & configure 16 MiB flash parameters
            sendCommandAndExpectAck(
                port = port,
                opcode = Esp32BootloaderProtocol.CMD_SPI_ATTACH,
                payload = Esp32BootloaderProtocol.buildSpiAttachPayload(),
                timeoutMs = 2_000L
            )
            sendCommandAndExpectAck(
                port = port,
                opcode = Esp32BootloaderProtocol.CMD_SPI_SET_PARAMS,
                payload = Esp32BootloaderProtocol.buildSpiSetParamsPayload(),
                timeoutMs = 2_000L
            )

            // For external USB-UART bridges (CP210x/CH340), bump to 460800 baud for faster transfer.
            // Native ESP32-S3 USB-CDC ignores baudrate and already runs at full USB speed.
            if (targetDevice.vendorId != ESPRESSIF_VID) {
                runCatching {
                    sendCommandAndExpectAck(
                        port = port,
                        opcode = Esp32BootloaderProtocol.CMD_CHANGE_BAUDRATE,
                        payload = Esp32BootloaderProtocol.buildChangeBaudratePayload(460_800, 115_200),
                        timeoutMs = 1_500L
                    )
                    port.setParameters(460_800, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
                    delay(50)
                }
            }

            onProgress(
                FlashProgress(
                    stage = FlashStage.ERASING_AND_BEGIN,
                    bytesWritten = 0,
                    totalBytes = compressed.size,
                    message = "Erasing flash & preparing $numBlocks compressed blocks..."
                )
            )
            sendCommandAndExpectAck(
                port = port,
                opcode = Esp32BootloaderProtocol.CMD_FLASH_DEFL_BEGIN,
                payload = Esp32BootloaderProtocol.buildFlashDeflBeginPayload(
                    uncompressedSize = firmwareBytes.size,
                    numBlocks = numBlocks,
                    blockSize = blockSize,
                    offset = 0
                ),
                timeoutMs = 30_000L
            )

            var offset = 0
            for (seq in 0 until numBlocks) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val end = (offset + blockSize).coerceAtMost(compressed.size)
                val chunk = compressed.copyOfRange(offset, end)
                val dataPayload = Esp32BootloaderProtocol.buildFlashDeflDataPayload(chunk, seq)
                val checksum = Esp32BootloaderProtocol.computeChecksum(chunk)

                sendCommandAndExpectAck(
                    port = port,
                    opcode = Esp32BootloaderProtocol.CMD_FLASH_DEFL_DATA,
                    payload = dataPayload,
                    checksum = checksum,
                    timeoutMs = 5_000L
                )

                offset = end
                onProgress(
                    FlashProgress(
                        stage = FlashStage.WRITING_FLASH,
                        bytesWritten = offset,
                        totalBytes = compressed.size,
                        message = "Flashing block ${seq + 1}/$numBlocks (${(offset * 100L / compressed.size)}%)"
                    )
                )
            }

            onProgress(
                FlashProgress(
                    stage = FlashStage.REBOOTING,
                    bytesWritten = compressed.size,
                    totalBytes = compressed.size,
                    message = "Finalizing flash & rebooting T-Embed..."
                )
            )
            runCatching {
                sendCommandAndExpectAck(
                    port = port,
                    opcode = Esp32BootloaderProtocol.CMD_FLASH_DEFL_END,
                    payload = Esp32BootloaderProtocol.buildFlashDeflEndPayload(reboot = true),
                    timeoutMs = 2_000L
                )
            }

            // Hardware RTS reset pulse to guarantee reboot out of ROM bootloader
            runCatching {
                port.dtr = false
                port.rts = true
                delay(100)
                port.rts = false
            }

            onProgress(
                FlashProgress(
                    stage = FlashStage.COMPLETED,
                    bytesWritten = compressed.size,
                    totalBytes = compressed.size,
                    message = "Bruce firmware flashed successfully!"
                )
            )
            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { port.close() }
            runCatching { connection?.close() }
        }
    }

    private suspend fun enterBootloaderAndSync(port: UsbSerialPort) {
        val decoder = Esp32BootloaderProtocol.SlipFrameDecoder()
        val syncPacket = Esp32BootloaderProtocol.buildCommandPacket(
            opcode = Esp32BootloaderProtocol.CMD_SYNC,
            payload = Esp32BootloaderProtocol.buildSyncPayload()
        )

        // Try classic esptool DTR/RTS auto-reset sequence first
        triggerAutoReset(port)
        drainInput(port, 120L)

        for (attempt in 1..24) {
            if (attempt == 10 || attempt == 18) {
                triggerAutoReset(port)
                drainInput(port, 80L)
            }
            port.write(syncPacket, 500)
            val response = readResponseForOpcode(
                port = port,
                decoder = decoder,
                expectedOpcode = Esp32BootloaderProtocol.CMD_SYNC,
                timeoutMs = 180L
            )
            if (response != null && response.isSuccess) {
                // Drain extra sync responses queued by ROM bootloader
                drainInput(port, 80L)
                return
            }
            delay(80L)
        }

        throw IOException(
            "Timed out syncing with ESP32-S3 ROM bootloader. Hold the center rotary button (IO0), tap Reset, and retry."
        )
    }

    private suspend fun triggerAutoReset(port: UsbSerialPort) {
        runCatching {
            port.dtr = false
            port.rts = true
            delay(100)
            port.dtr = true
            port.rts = false
            delay(50)
            port.dtr = false
        }
    }

    private fun drainInput(port: UsbSerialPort, durationMs: Long) {
        val buf = ByteArray(512)
        val deadline = System.currentTimeMillis() + durationMs
        while (System.currentTimeMillis() < deadline) {
            val read = runCatching { port.read(buf, 30) }.getOrDefault(0)
            if (read <= 0) break
        }
    }

    private fun sendCommandAndExpectAck(
        port: UsbSerialPort,
        opcode: Byte,
        payload: ByteArray,
        checksum: Int = 0,
        timeoutMs: Long
    ): Esp32BootloaderProtocol.ResponseFrame {
        val packet = Esp32BootloaderProtocol.buildCommandPacket(opcode, payload, checksum)
        var written = 0
        while (written < packet.size) {
            val chunkSize = (packet.size - written).coerceAtMost(1024)
            val slice = packet.copyOfRange(written, written + chunkSize)
            port.write(slice, 1_500)
            written += chunkSize
        }

        val decoder = Esp32BootloaderProtocol.SlipFrameDecoder()
        val response = readResponseForOpcode(port, decoder, opcode, timeoutMs)
            ?: throw IOException("No response from ESP32-S3 for command 0x${(opcode.toInt() and 0xFF).toString(16)}")

        if (!response.isSuccess) {
            throw IOException(
                "ESP32-S3 command 0x${(opcode.toInt() and 0xFF).toString(16)} failed (status=${response.status}, error=${response.error})"
            )
        }
        return response
    }

    private fun readResponseForOpcode(
        port: UsbSerialPort,
        decoder: Esp32BootloaderProtocol.SlipFrameDecoder,
        expectedOpcode: Byte,
        timeoutMs: Long
    ): Esp32BootloaderProtocol.ResponseFrame? {
        val readBuf = ByteArray(512)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val remaining = (deadline - System.currentTimeMillis()).toInt().coerceIn(10, 200)
            val count = runCatching { port.read(readBuf, remaining) }.getOrDefault(0)
            if (count > 0) {
                val frames = decoder.feed(readBuf, count)
                for (frame in frames) {
                    val parsed = Esp32BootloaderProtocol.parseResponseFrame(frame)
                    if (parsed != null &&
                        parsed.direction == 0x01 &&
                        parsed.opcode == expectedOpcode
                    ) {
                        return parsed
                    }
                }
            }
        }
        return null
    }

    private fun findDriverForDevice(device: UsbDevice): UsbSerialDriver? {
        return espProber.probeDevice(device)
            ?: UsbSerialProber.getDefaultProber().probeDevice(device)
    }

    private fun isSupportedEsp32UsbBridge(device: UsbDevice): Boolean {
        return device.vendorId in SUPPORTED_VENDORS
    }

    private suspend fun requestUsbPermission(manager: UsbManager, device: UsbDevice): Boolean {
        return withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { cont ->
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        if (intent?.action != ACTION_USB_PERMISSION) return
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        runCatching { context.unregisterReceiver(this) }
                        if (cont.isActive) cont.resume(granted)
                    }
                }

                val filter = IntentFilter(ACTION_USB_PERMISSION)
                ContextCompat.registerReceiver(
                    context,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )

                cont.invokeOnCancellation {
                    runCatching { context.unregisterReceiver(receiver) }
                }

                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

                val permissionIntent = PendingIntent.getBroadcast(
                    context,
                    device.deviceId,
                    Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
                    flags
                )
                manager.requestPermission(device, permissionIntent)
            }
        } ?: false
    }

    private fun hex4(value: Int): String =
        value.toString(16).uppercase().padStart(4, '0')

    companion object {
        private const val ACTION_USB_PERMISSION = "com.bai.studio.USB_FLASH_PERMISSION"
        private const val ESPRESSIF_VID = 0x303A
        private val SUPPORTED_VENDORS = setOf(
            ESPRESSIF_VID, // Espressif native USB-JTAG/Serial & CDC
            0x10C4,        // Silicon Labs CP210x
            0x1A86,        // WCH CH340 / CH9102
            0x0403,        // FTDI
            0x067B         // Prolific
        )
    }
}
