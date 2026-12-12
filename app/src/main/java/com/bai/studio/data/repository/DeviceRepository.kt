package com.bai.studio.data.repository

import com.bai.studio.data.db.*
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Device Repository
 *
 * Provides access to device tracking data with intelligent
 * device classification and fingerprinting.
 */
@Singleton
class DeviceRepository @Inject constructor(
    private val database: DeviceDatabase
) {
    private val deviceDao = database.deviceDao()
    private val sightingDao = database.sightingDao()
    private val noteDao = database.noteDao()

    // ==================== Device Operations ====================

    fun getAllDevices(): Flow<List<TrackedDevice>> = deviceDao.getAllDevices()

    fun getDevicesByType(type: DeviceType): Flow<List<TrackedDevice>> =
        deviceDao.getDevicesByType(type)

    fun getDevicesByCategory(category: DeviceCategory): Flow<List<TrackedDevice>> =
        deviceDao.getDevicesByCategory(category)

    fun getFavoriteDevices(): Flow<List<TrackedDevice>> = deviceDao.getFavoriteDevices()

    fun getVisibleDevices(): Flow<List<TrackedDevice>> = deviceDao.getVisibleDevices()

    fun searchDevices(query: String): Flow<List<TrackedDevice>> = deviceDao.searchDevices(query)

    fun getDeviceCount(): Flow<Int> = deviceDao.getDeviceCount()

    fun getRecentDeviceCount(since: Long): Flow<Int> = deviceDao.getRecentDeviceCount(since)

    suspend fun getDeviceById(id: String): TrackedDevice? = deviceDao.getDeviceById(id)

    suspend fun getDeviceByIdentifier(identifier: String): TrackedDevice? =
        deviceDao.getDeviceByIdentifier(identifier)

    /**
     * Record a device sighting - creates new device if not seen before,
     * or updates existing device's last seen time and sighting count.
     */
    suspend fun recordDevice(
        identifier: String,
        name: String?,
        type: DeviceType,
        rssi: Int? = null,
        frequency: Long? = null,
        metadata: String? = null,
        latitude: Double? = null,
        longitude: Double? = null
    ): TrackedDevice {
        val existing = deviceDao.getDeviceByIdentifier(identifier)

        val device = if (existing != null) {
            // Update existing device
            deviceDao.updateSighting(existing.id)

            // Record sighting
            sightingDao.insertSighting(
                DeviceSighting(
                    deviceId = existing.id,
                    rssi = rssi,
                    frequency = frequency,
                    latitude = latitude,
                    longitude = longitude,
                    rawData = metadata
                )
            )

            val enrichedName = existing.name ?: name
            val enrichedMeta = metadata ?: existing.metadata
            val updatedClassification = if (existing.category == DeviceCategory.UNKNOWN ||
                existing.manufacturer == null ||
                (existing.name == null && name != null)
            ) {
                classifyDevice(identifier, enrichedName, type, enrichedMeta)
            } else {
                null
            }

            val updated = existing.copy(
                name = enrichedName,
                manufacturer = updatedClassification?.manufacturer ?: existing.manufacturer,
                category = if (existing.category == DeviceCategory.UNKNOWN && updatedClassification != null) {
                    updatedClassification.category
                } else {
                    existing.category
                },
                subType = existing.subType ?: updatedClassification?.subType,
                metadata = enrichedMeta,
                lastSeen = System.currentTimeMillis(),
                sightingCount = existing.sightingCount + 1
            )
            if (updated != existing.copy(lastSeen = updated.lastSeen, sightingCount = updated.sightingCount)) {
                deviceDao.updateDevice(updated)
            }
            updated
        } else {
            // Create new device with auto-classification
            val classified = classifyDevice(identifier, name, type, metadata)

            deviceDao.insertDevice(classified)

            // Record initial sighting
            sightingDao.insertSighting(
                DeviceSighting(
                    deviceId = classified.id,
                    rssi = rssi,
                    frequency = frequency,
                    latitude = latitude,
                    longitude = longitude,
                    rawData = metadata
                )
            )

            classified
        }

        return device
    }

    suspend fun updateDevice(device: TrackedDevice) = deviceDao.updateDevice(device)

    suspend fun deleteDevice(device: TrackedDevice) = deviceDao.deleteDevice(device)

    suspend fun deleteDevicesByIds(ids: List<String>) {
        if (ids.isEmpty()) return
        ids.chunked(500).forEach { chunk ->
            deviceDao.deleteDevicesByIds(chunk)
        }
    }

    suspend fun deleteAllDevices() = deviceDao.deleteAllDevices()

    suspend fun setDeviceAlias(id: String, alias: String?) = deviceDao.updateAlias(id, alias)

    suspend fun setDeviceFavorite(id: String, favorite: Boolean) =
        deviceDao.updateFavorite(id, favorite)

    suspend fun setDeviceHidden(id: String, hidden: Boolean) =
        deviceDao.updateHidden(id, hidden)

    suspend fun setThreatLevel(id: String, threat: ThreatLevel) =
        deviceDao.updateThreatLevel(id, threat)

    // ==================== Sighting Operations ====================

    fun getSightingsForDevice(deviceId: String): Flow<List<DeviceSighting>> =
        sightingDao.getSightingsForDevice(deviceId)

    fun getRecentSightings(deviceId: String, limit: Int = 50): Flow<List<DeviceSighting>> =
        sightingDao.getRecentSightings(deviceId, limit)

    suspend fun cleanupOldSightings(daysToKeep: Int = 30) {
        val cutoff = System.currentTimeMillis() - (daysToKeep * 24 * 60 * 60 * 1000L)
        sightingDao.deleteOldSightings(cutoff)
    }

    // ==================== Note Operations ====================

    fun getNotesForDevice(deviceId: String): Flow<List<DeviceNote>> =
        noteDao.getNotesForDevice(deviceId)

    suspend fun addNote(deviceId: String, content: String, isAiGenerated: Boolean = false) {
        noteDao.insertNote(
            DeviceNote(
                deviceId = deviceId,
                content = content,
                isAiGenerated = isAiGenerated
            )
        )
    }

    suspend fun deleteNote(note: DeviceNote) = noteDao.deleteNote(note)

    // ==================== Device Classification ====================

    /**
     * Auto-classify a device based on its identifier, name, and type.
     * Uses manufacturer prefixes and known patterns.
     */
    private fun classifyDevice(
        identifier: String,
        name: String?,
        type: DeviceType,
        metadata: String?
    ): TrackedDevice {
        val (manufacturer, category, subType) = when (type) {
            DeviceType.BLE -> BleFingerprintClassifier.classify(identifier, name, metadata)
            DeviceType.WIFI -> classifyWifiDevice(identifier, name)
            DeviceType.SUBGHZ -> classifySubGhzDevice(identifier, metadata)
            DeviceType.NFC -> classifyNfcDevice(identifier, metadata)
            DeviceType.RFID -> Triple(null, DeviceCategory.ACCESS_CONTROL, null)
            DeviceType.INFRARED -> Triple(null, DeviceCategory.REMOTE, null)
            DeviceType.IBUTTON -> Triple(null, DeviceCategory.ACCESS_CONTROL, null)
        }

        return TrackedDevice(
            identifier = identifier,
            name = name,
            type = type,
            manufacturer = manufacturer,
            category = category,
            subType = subType,
            metadata = metadata
        )
    }

    private fun classifyBleDevice(
        mac: String,
        name: String?,
        metadata: String? = null
    ): Triple<String?, DeviceCategory, String?> =
        BleFingerprintClassifier.classify(mac, name, metadata)

    private fun classifyWifiDevice(
        mac: String,
        name: String?
    ): Triple<String?, DeviceCategory, String?> {
        val oui = mac.replace(":", "").take(6).uppercase()
        val manufacturer = WIFI_MANUFACTURERS[oui]

        // Classify by SSID patterns
        val nameLower = name?.lowercase() ?: ""
        val (category, subType) = when {
            nameLower.contains("iphone") || nameLower.contains("android") ->
                DeviceCategory.PHONE to "Hotspot"
            nameLower.contains("printer") || nameLower.contains("hp-") || nameLower.contains("epson") ->
                DeviceCategory.COMPUTER to "Printer"
            nameLower.contains("camera") || nameLower.contains("nest") || nameLower.contains("ring") ->
                DeviceCategory.SMART_HOME to "Camera"
            nameLower.contains("router") || nameLower.contains("gateway") ->
                DeviceCategory.SMART_HOME to "Router"
            else -> DeviceCategory.UNKNOWN to null
        }

        return Triple(manufacturer, category, subType)
    }

    private fun classifySubGhzDevice(
        identifier: String,
        metadata: String?
    ): Triple<String?, DeviceCategory, String?> {
        // Parse metadata for protocol information
        val metaLower = metadata?.lowercase() ?: ""

        val (category, subType) = when {
            metaLower.contains("tesla") ->
                DeviceCategory.VEHICLE to "Tesla Key"
            metaLower.contains("garage") || metaLower.contains("liftmaster") || metaLower.contains("chamberlain") ->
                DeviceCategory.ACCESS_CONTROL to "Garage Door"
            metaLower.contains("car") || metaLower.contains("keyfob") || metaLower.contains("remote start") ->
                DeviceCategory.KEY_FOB to "Car Key Fob"
            metaLower.contains("gate") ->
                DeviceCategory.ACCESS_CONTROL to "Gate Remote"
            metaLower.contains("weather") || metaLower.contains("temp") || metaLower.contains("humidity") ->
                DeviceCategory.SENSOR to "Weather Sensor"
            metaLower.contains("tpms") || metaLower.contains("tire") ->
                DeviceCategory.SENSOR to "TPMS Sensor"
            metaLower.contains("doorbell") ->
                DeviceCategory.SMART_HOME to "Doorbell"
            else -> DeviceCategory.REMOTE to "RF Remote"
        }

        return Triple(null, category, subType)
    }

    private fun classifyNfcDevice(
        uid: String,
        metadata: String?
    ): Triple<String?, DeviceCategory, String?> {
        val metaLower = metadata?.lowercase() ?: ""

        val (category, subType) = when {
            metaLower.contains("mifare") && metaLower.contains("classic") ->
                DeviceCategory.ACCESS_CONTROL to "Mifare Classic"
            metaLower.contains("mifare") && metaLower.contains("desfire") ->
                DeviceCategory.ACCESS_CONTROL to "Mifare DESFire"
            metaLower.contains("mifare") && metaLower.contains("ultralight") ->
                DeviceCategory.CARD to "Mifare Ultralight"
            metaLower.contains("ntag") ->
                DeviceCategory.CARD to "NTAG"
            metaLower.contains("iclass") || metaLower.contains("hid") ->
                DeviceCategory.ACCESS_CONTROL to "HID iClass"
            metaLower.contains("felica") ->
                DeviceCategory.CARD to "FeliCa"
            metaLower.contains("emv") || metaLower.contains("visa") || metaLower.contains("mastercard") ->
                DeviceCategory.CARD to "Payment Card"
            else -> DeviceCategory.CARD to "NFC Tag"
        }

        return Triple(null, category, subType)
    }

    companion object {
        private val WIFI_MANUFACTURERS = mapOf(
            "00A040" to "Apple",
            "40F4FD" to "Samsung",
            "00155D" to "Microsoft",
            "000C29" to "VMware",
            "005056" to "VMware",
            "001B63" to "Apple",
            "4C3488" to "Google"
        )
    }
}

/**
 * Pure-Kotlin BLE advertising fingerprint classifier using Bluetooth SIG Company IDs,
 * advertised 16-bit/128-bit Service UUIDs, Continuity payload bytes, OUI prefixes, and names.
 * Works accurately even when peripherals randomize their MAC address.
 */
object BleFingerprintClassifier {
    // Bluetooth SIG Assigned Company Identifiers
    private val SIG_COMPANY_IDS = mapOf(
        0x004C to "Apple",
        0x0006 to "Microsoft",
        0x00E0 to "Google",
        0x0075 to "Samsung",
        0x0059 to "Nordic Semiconductor",
        0x000F to "Broadcom",
        0x000A to "Qualcomm",
        0x000D to "Texas Instruments",
        0x004D to "Motorola",
        0x0057 to "Harman",
        0x0078 to "Nike",
        0x0087 to "Garmin",
        0x0157 to "Anhui Huami (Amazfit/Xiaomi)",
        0x01AB to "Meta",
        0x038F to "Xiaomi",
        0x0499 to "Ruuvi",
        0x060F to "Bose",
        0x012D to "Sony",
        0x02E5 to "Espressif"
    )

    private val LEGACY_OUI_MANUFACTURERS = mapOf(
        "00A040" to "Apple",
        "DCFBF8" to "Apple",
        "AC3C0B" to "Apple",
        "F0D1A9" to "Apple",
        "34AB37" to "Apple",
        "002142" to "Apple",
        "7CD1C3" to "Apple",
        "A4C361" to "Apple",
        "DC2B2A" to "Apple",
        "40F4FD" to "Samsung",
        "78BD57" to "Samsung",
        "5C3E1B" to "Samsung",
        "A08CF8" to "Samsung",
        "30CDA7" to "Google",
        "54271E" to "Google",
        "F8A9D0" to "Google",
        "A4DA22" to "Google",
        "001A7D" to "Sony",
        "7CBFB1" to "Sony",
        "B8F6B1" to "Microsoft",
        "00155D" to "Microsoft",
        "7C1E52" to "Huawei",
        "5C6377" to "Huawei"
    )

    private val COMPANY_ID_ARRAY_REGEX = Regex("\"company_ids\"\\s*:\\s*\\[([^\\]]*)\\]")
    private val SERVICE_UUID_ARRAY_REGEX = Regex("\"service_uuids\"\\s*:\\s*\\[([^\\]]*)\\]")
    private val MFG_ENTRY_REGEX = Regex("\"(\\d+)\"\\s*:\\s*\"([0-9A-Fa-f]+)\"")

    fun classify(
        mac: String,
        name: String?,
        metadata: String?
    ): Triple<String?, DeviceCategory, String?> {
        val companyIds = extractCompanyIds(metadata)
        val serviceUuids = extractServiceUuids(metadata)
        val mfgHexByCompany = extractManufacturerPayloads(metadata)

        val oui = mac.replace(":", "").take(6).uppercase()
        val sigManufacturer = companyIds.firstNotNullOfOrNull { SIG_COMPANY_IDS[it] }
            ?: when {
                serviceUuids.any { it == "FE2C" } -> "Google"
                serviceUuids.any { it == "FD44" || it.startsWith("7DFC9000") } -> "Apple"
                serviceUuids.any { it == "FD5A" || it == "FD59" } -> "Samsung"
                serviceUuids.any { it == "FEED" } -> "Tile"
                else -> null
            }
        val manufacturer = sigManufacturer ?: LEGACY_OUI_MANUFACTURERS[oui]

        val applePayload = mfgHexByCompany[0x004C]?.uppercase().orEmpty()
        val isAppleFindMy = 0x004C in companyIds && (
            applePayload.startsWith("1219") ||
                applePayload.startsWith("1202") ||
                serviceUuids.any { it == "FD44" || it.startsWith("7DFC9000") }
            )
        val isAppleAudio = 0x004C in companyIds && applePayload.startsWith("07")
        val isIBeacon = 0x004C in companyIds && applePayload.startsWith("0215")

        val nameLower = name?.lowercase() ?: ""
        val (category, subType) = when {
            isAppleFindMy -> DeviceCategory.TRACKER to "Apple AirTag / FindMy"
            serviceUuids.any { it == "FD5A" || it == "FD59" } ->
                DeviceCategory.TRACKER to "Samsung SmartTag"
            serviceUuids.any { it == "FEED" } ->
                DeviceCategory.TRACKER to "Tile Tracker"
            serviceUuids.any { it == "FE2C" } && (nameLower.contains("tag") || nameLower.contains("tracker") || nameLower.isEmpty()) ->
                DeviceCategory.TRACKER to "Google Find My / Fast Pair"
            serviceUuids.any { it == "FEAA" } || isIBeacon ->
                DeviceCategory.BEACON to if (isIBeacon) "iBeacon" else "Eddystone Beacon"
            serviceUuids.any { it == "1812" } ->
                DeviceCategory.COMPUTER to "BLE HID Input"
            serviceUuids.any { it == "FD6F" } ->
                DeviceCategory.BEACON to "Exposure Notification Beacon"
            isAppleAudio -> DeviceCategory.WEARABLE to "Apple Audio / AirPods"
            nameLower.contains("airtag") || nameLower.contains("tile") || nameLower.contains("smarttag") ->
                DeviceCategory.TRACKER to "Tracker"
            nameLower.contains("iphone") || nameLower.contains("ipad") ->
                DeviceCategory.PHONE to "Apple iPhone"
            nameLower.contains("galaxy") || nameLower.contains("samsung") ->
                DeviceCategory.PHONE to "Samsung Galaxy"
            nameLower.contains("pixel") ->
                DeviceCategory.PHONE to "Google Pixel"
            nameLower.contains("watch") || nameLower.contains("band") || nameLower.contains("garmin") ->
                DeviceCategory.WEARABLE to "Smartwatch"
            nameLower.contains("airpod") || nameLower.contains("buds") || nameLower.contains("bose") || nameLower.contains("wh-1000") ->
                DeviceCategory.WEARABLE to "Earbuds"
            nameLower.contains("beacon") || nameLower.contains("ruuvi") ->
                DeviceCategory.BEACON to "BLE Beacon"
            nameLower.contains("tesla") ->
                DeviceCategory.VEHICLE to "Tesla"
            nameLower.contains("lock") || nameLower.contains("yale") || nameLower.contains("august") ->
                DeviceCategory.ACCESS_CONTROL to "Smart Lock"
            nameLower.contains("light") || nameLower.contains("bulb") || nameLower.contains("hue") ->
                DeviceCategory.SMART_HOME to "Smart Light"
            nameLower.contains("speaker") || nameLower.contains("echo") || nameLower.contains("homepod") ->
                DeviceCategory.SMART_HOME to "Smart Speaker"
            manufacturer == "Apple" -> DeviceCategory.PHONE to "Apple Continuity"
            manufacturer == "Samsung" -> DeviceCategory.PHONE to "Samsung BLE"
            manufacturer == "Google" -> DeviceCategory.PHONE to "Google BLE"
            manufacturer == "Microsoft" -> DeviceCategory.COMPUTER to "Windows / Swift Pair"
            manufacturer == "Garmin" -> DeviceCategory.WEARABLE to "Garmin Wearable"
            manufacturer == "Bose" || manufacturer == "Sony" -> DeviceCategory.WEARABLE to "$manufacturer Audio"
            manufacturer == "Espressif" -> DeviceCategory.BEACON to "ESP32 Peripheral"
            else -> DeviceCategory.UNKNOWN to null
        }

        return Triple(manufacturer, category, subType)
    }

    private fun extractCompanyIds(metadata: String?): List<Int> {
        if (metadata.isNullOrBlank()) return emptyList()
        val match = COMPANY_ID_ARRAY_REGEX.find(metadata) ?: return emptyList()
        return match.groupValues[1]
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() }
    }

    private fun extractServiceUuids(metadata: String?): List<String> {
        if (metadata.isNullOrBlank()) return emptyList()
        val match = SERVICE_UUID_ARRAY_REGEX.find(metadata) ?: return emptyList()
        return match.groupValues[1]
            .split(",")
            .mapNotNull { token ->
                token.trim().trim('"').takeIf { it.isNotEmpty() }?.uppercase()
            }
    }

    private fun extractManufacturerPayloads(metadata: String?): Map<Int, String> {
        if (metadata.isNullOrBlank()) return emptyMap()
        return MFG_ENTRY_REGEX.findAll(metadata)
            .mapNotNull { m ->
                val id = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                id to m.groupValues[2]
            }
            .toMap()
    }
}
