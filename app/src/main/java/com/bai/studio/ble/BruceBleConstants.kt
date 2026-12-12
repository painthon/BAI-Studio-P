package com.bai.studio.ble

import java.util.UUID

/**
 * Bruce Firmware & LilyGO T-Embed CC1101 Plus BLE / Hardware Constants.
 */
object BruceBleConstants {

    // Bruce Primary Custom BLE Service & Characteristic (Write + Notify)
    val BRUCE_SERVICE_UUID: UUID = UUID.fromString("4371EC0B-3D43-49F9-B731-7C72A4A7BB91")
    val BRUCE_SERIAL_CHAR_UUID: UUID = UUID.fromString("D555ED97-BF2A-4F46-B3EB-D1FCDD7325E9")

    // Nordic UART Fallback Service & Characteristics
    val NORDIC_UART_SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
    val NORDIC_UART_RX_CHAR_UUID: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
    val NORDIC_UART_TX_CHAR_UUID: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")

    // Standard Bluetooth Battery Service
    val BATTERY_SERVICE_UUID: UUID = UUID.fromString("0000180F-0000-1000-8000-00805F9B34FB")
    val BATTERY_LEVEL_CHAR_UUID: UUID = UUID.fromString("00002A19-0000-1000-8000-00805F9B34FB")

    // Client Characteristic Configuration Descriptor (CCCD)
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    // Scan filters
    val BRUCE_SCAN_SERVICES = listOf(
        BRUCE_SERVICE_UUID,
        NORDIC_UART_SERVICE_UUID
    )

    // Recognized device name prefixes
    val BRUCE_NAME_PREFIXES = listOf(
        "Bruce",
        "Bruce-",
        "Bruce_",
        "T-Embed",
        "LilyGO",
        "TEMBED"
    )

    const val DEFAULT_DEVICE_NAME = "Bruce T-Embed"
    const val HARDWARE_MODEL_NAME = "LilyGO T-Embed CC1101 Plus (Antenna Version)"
    const val DEFAULT_STORAGE_ROOT = "/sdcard"

    // ESP32-S3 Optimal ATT MTU
    const val TARGET_ATT_MTU = 512
    const val FALLBACK_CHUNK_SIZE = 20

    // BAI-Studio Delimiters for Bruce Command Pipeline
    const val DELIMITER_START = "[BAI:START]"
    const val DELIMITER_OK = "[BAI:OK"
    const val DELIMITER_ERR = "[BAI:ERR"
    const val DELIMITER_STUDIO_START = "[BAI-STUDIO:START]"
    const val DELIMITER_STUDIO_OK = "[BAI-STUDIO:OK"
    const val DELIMITER_STUDIO_ERR = "[BAI-STUDIO:ERR"
    const val PROMPT_SUFFIX = "> "
}
