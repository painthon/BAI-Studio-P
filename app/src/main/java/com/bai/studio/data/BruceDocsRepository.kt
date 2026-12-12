package com.bai.studio.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BruceDocMeta(
    val fileName: String,
    val title: String,
    val category: String,
    val topic: TacticalTopic,
    val upstreamUrl: String
)

@Serializable
data class BruceDocsSyncMetadata(
    val lastSyncedMs: Long = 0L,
    val syncedFiles: Int = 0
)

sealed class BruceDocsSyncStatus {
    data object Idle : BruceDocsSyncStatus()
    data class Syncing(val completed: Int, val total: Int, val currentFile: String) : BruceDocsSyncStatus()
    data class Synced(val updatedCount: Int, val timestampMs: Long) : BruceDocsSyncStatus()
    data class Failed(val message: String) : BruceDocsSyncStatus()
}

data class BruceDocSearchHit(
    val doc: BruceDocMeta,
    val snippet: String
)

@Singleton
class BruceDocsRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val httpClient: OkHttpClient
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val syncDir: File by lazy {
        File(context.filesDir, "bruce_docs").apply { mkdirs() }
    }
    private val metaFile: File by lazy { File(syncDir, "_sync_meta.json") }

    private val _syncMeta = MutableStateFlow(loadSyncMeta())
    val syncMeta: StateFlow<BruceDocsSyncMetadata> = _syncMeta.asStateFlow()

    private val _syncStatus = MutableStateFlow<BruceDocsSyncStatus>(BruceDocsSyncStatus.Idle)
    val syncStatus: StateFlow<BruceDocsSyncStatus> = _syncStatus.asStateFlow()

    val catalog: List<BruceDocMeta> = listOf(
        BruceDocMeta("BAI-Studio-Manual.md", "BAI-Studio User Guide & Manual", "Manual", TacticalTopic.HARDWARE, ""),
        BruceDocMeta("Firmware-README.md", "Bruce Firmware Overview", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/BruceDevices/firmware/dev/README.md"),
        BruceDocMeta("Home.md", "Bruce Wiki Home", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Home.md"),
        BruceDocMeta("Installing.md", "Installing Bruce Firmware", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Installing.md"),
        BruceDocMeta("Building-from-source.md", "Building from Source", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Building-from-source.md"),
        BruceDocMeta("Interface.md", "Device Interface & Controls", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Interface.md"),
        BruceDocMeta("Files.md", "SD Card & LittleFS Files", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Files.md"),
        BruceDocMeta("SD-Layout.md", "SD Card Directory Layout", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/BruceDevices/firmware/dev/LAYOUT.md"),
        BruceDocMeta("bruce.conf.md", "bruce.conf Configuration", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/bruce.conf.md"),
        BruceDocMeta("FAQ.md", "Frequently Asked Questions", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/FAQ.md"),
        BruceDocMeta("WiFi.md", "Wi-Fi Operations & Portals", "Wireless", TacticalTopic.WIFI, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/WiFi.md"),
        BruceDocMeta("Wardriving.md", "Wardriving & GPS Logging", "Wireless", TacticalTopic.WIFI, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Wardriving.md"),
        BruceDocMeta("BLE.md", "Bluetooth LE & BadBLE", "Wireless", TacticalTopic.BLE, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/BLE.md"),
        BruceDocMeta("RF.md", "Sub-GHz RF Operations", "RF & IR", TacticalTopic.SUBGHZ, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/RF.md"),
        BruceDocMeta("CC1101.md", "CC1101 Wiring & Tuning", "RF & IR", TacticalTopic.SUBGHZ, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/CC1101.md"),
        BruceDocMeta("FM.md", "FM Radio & Spectrum", "RF & IR", TacticalTopic.SUBGHZ, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/FM.md"),
        BruceDocMeta("IR.md", "Infrared (38 kHz) Blaster", "RF & IR", TacticalTopic.IR, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/IR.md"),
        BruceDocMeta("RFID.md", "RFID & PN532 NFC", "NFC & HID", TacticalTopic.NFC_RFID, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/RFID.md"),
        BruceDocMeta("Serial.md", "Serial CLI & BadUSB/HID", "NFC & HID", TacticalTopic.BADUSB, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Serial.md"),
        BruceDocMeta("Interpreter.md", "BruceJS Interpreter API", "Scripting", TacticalTopic.BRUCE_JS, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Interpreter.md"),
        BruceDocMeta("InterpreterTypescript.md", "BruceJS TypeScript Types", "Scripting", TacticalTopic.BRUCE_JS, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/InterpreterTypescript.md"),
        BruceDocMeta("InterpreterLegacy.md", "BruceJS Legacy API", "Scripting", TacticalTopic.BRUCE_JS, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/InterpreterLegacy.md"),
        BruceDocMeta("Develop-with-Bruce.md", "Develop with Bruce", "Scripting", TacticalTopic.BRUCE_JS, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Develop-with-Bruce.md"),
        BruceDocMeta("Others.md", "Other Tools & Utilities", "Core", TacticalTopic.HARDWARE, "https://raw.githubusercontent.com/wiki/BruceDevices/firmware/Others.md")
    )

    private fun loadSyncMeta(): BruceDocsSyncMetadata {
        if (!metaFile.exists()) return BruceDocsSyncMetadata()
        return runCatching { json.decodeFromString<BruceDocsSyncMetadata>(metaFile.readText()) }
            .getOrDefault(BruceDocsSyncMetadata())
    }

    fun isSyncedLocally(fileName: String): Boolean = File(syncDir, fileName).exists()

    suspend fun readDoc(fileName: String): String = withContext(Dispatchers.IO) {
        val synced = File(syncDir, fileName)
        if (synced.exists()) {
            return@withContext synced.readText()
        }
        runCatching {
            context.assets.open("bruce_docs/$fileName").bufferedReader().use { it.readText() }
        }.getOrElse { "Unable to load $fileName: ${it.message}" }
    }

    suspend fun searchDocs(query: String): List<BruceDocSearchHit> = withContext(Dispatchers.IO) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return@withContext emptyList()
        catalog.mapNotNull { doc ->
            val content = readDoc(doc.fileName)
            val idx = content.lowercase().indexOf(q)
            if (doc.title.lowercase().contains(q) || idx >= 0) {
                val snippet = if (idx >= 0) {
                    val start = (idx - 40).coerceAtLeast(0)
                    val end = (idx + 100).coerceAtMost(content.length)
                    content.substring(start, end).replace("\n", " ").trim()
                } else {
                    "${doc.category} · ${doc.topic.title}"
                }
                BruceDocSearchHit(doc, snippet)
            } else {
                null
            }
        }
    }

    suspend fun syncAllFromGitHub(): Result<Int> = withContext(Dispatchers.IO) {
        var updated = 0
        try {
            val remoteDocs = catalog.filter { it.upstreamUrl.isNotBlank() }
            val total = remoteDocs.size
            remoteDocs.forEachIndexed { index, doc ->
                _syncStatus.value = BruceDocsSyncStatus.Syncing(index, total, doc.fileName)
                val req = Request.Builder()
                    .url(doc.upstreamUrl)
                    .header("User-Agent", "BAI-Studio-DocsSync")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code} fetching ${doc.fileName}")
                    }
                    val body = resp.body?.string().orEmpty()
                    if (body.isNotBlank()) {
                        val target = File(syncDir, doc.fileName)
                        val existing = if (target.exists()) target.readText() else null
                        if (existing != body) {
                            target.writeText(body)
                            updated++
                        }
                    }
                }
            }
            val now = System.currentTimeMillis()
            val nextMeta = BruceDocsSyncMetadata(lastSyncedMs = now, syncedFiles = total)
            metaFile.writeText(json.encodeToString(nextMeta))
            _syncMeta.value = nextMeta
            _syncStatus.value = BruceDocsSyncStatus.Synced(updated, now)
            Result.success(updated)
        } catch (e: Exception) {
            val msg = e.message ?: "Sync failed"
            _syncStatus.value = BruceDocsSyncStatus.Failed(msg)
            Result.failure(e)
        }
    }
}
