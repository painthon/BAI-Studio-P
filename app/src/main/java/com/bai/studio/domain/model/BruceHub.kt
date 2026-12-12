package com.bai.studio.domain.model

import com.bai.studio.security.SecurityUtils
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLEncoder

/**
 * T-Embed Hub - BruceJS App Store & LilyGO T-Embed CC1101 Plus Online Sources.
 *
 * Syncs T-Embed CC1101 Plus compatible BruceJS apps and 320x170 UI themes from the official
 * BruceDevices/App-Store-Data feed (`releases/category-all.json`), and organizes verified
 * firmware, hardware, RF, IR, BadUSB, Evil Portal, NFC, and documentation repositories.
 */

@Serializable
data class HubAssetFile(
    val downloadUrl: String,
    val relativePath: String
)

@Serializable
data class FapApp(
    val id: String,
    val name: String,
    val description: String,
    val category: FapCategory,
    val author: String,
    val version: String,
    val downloadUrl: String,
    val iconUrl: String? = null,
    val screenshots: List<String> = emptyList(),
    val size: Long = 0,
    val downloads: Int = 0,
    val rating: Float = 0f,
    val updatedAt: Long = 0,
    val sdkVersion: String = "BruceJS",
    val targetFirmware: String = "Bruce (T-Embed CC1101 Plus)",
    val isInstalled: Boolean = false,
    val installedVersion: String? = null,
    val installPathHint: String? = null,
    val files: List<HubAssetFile> = emptyList(),
    val deviceSupport: String? = null,
    val isOfficialBruceStore: Boolean = false
) {
    /** True when this entry has direct raw file URL(s) installable onto `/sdcard/`. */
    val isDirectDownload: Boolean
        get() {
            if (files.isNotEmpty()) return true
            val lower = downloadUrl.substringBefore('?').lowercase()
            return lower.endsWith(".js") ||
                lower.endsWith(".bin") ||
                lower.endsWith(".json") ||
                lower.endsWith(".sub") ||
                lower.endsWith(".ir") ||
                lower.endsWith(".txt") ||
                lower.endsWith(".html") ||
                lower.endsWith(".fap") ||
                downloadUrl.contains("raw.githubusercontent.com", ignoreCase = true)
        }

    val isMultiFile: Boolean
        get() = files.size > 1

    /** Safe directory on `/sdcard/` where this app or theme is installed. */
    fun installDirectory(): String {
        val safeFolder = SecurityUtils.sanitizeIdentifier(name, maxLength = 64, fallback = id)
        return when {
            category == FapCategory.THEMES -> "${FapCategory.THEMES.bruceInstallDir}/$safeFolder"
            resolvedAssetFiles().size > 1 -> "${category.bruceInstallDir}/$safeFolder"
            else -> category.bruceInstallDir
        }
    }

    /** Normalized list of files to write into [installDirectory] (or [installPathHint]). */
    fun resolvedAssetFiles(): List<HubAssetFile> {
        if (files.isNotEmpty()) return files
        val fallbackName = installPathHint?.substringAfterLast('/')
            ?: downloadUrl.substringBefore('?').substringAfterLast('/').takeIf { it.contains('.') }
            ?: "${SecurityUtils.sanitizeIdentifier(name, maxLength = 64, fallback = id)}.${inferExtension(downloadUrl)}"
        return listOf(HubAssetFile(downloadUrl = downloadUrl, relativePath = fallbackName))
    }

    /** Candidate names matched against `/sdcard/` scan results to detect installed state. */
    fun installMatchKeys(): Set<String> {
        val keys = mutableSetOf<String>()
        keys.add(SecurityUtils.sanitizeIdentifier(id, fallback = id).lowercase())
        keys.add(SecurityUtils.sanitizeIdentifier(name, maxLength = 64, fallback = id).lowercase())
        installPathHint?.substringAfterLast('/')?.let {
            keys.add(stripSupportedExtension(it).lowercase())
        }
        resolvedAssetFiles().firstOrNull()?.relativePath?.substringAfterLast('/')?.let {
            keys.add(stripSupportedExtension(it).lowercase())
        }
        return keys
    }

    companion object {
        fun inferExtension(url: String): String {
            val clean = url.substringBefore('?').lowercase()
            return when {
                clean.endsWith(".fap") -> "fap"
                clean.endsWith(".bin") -> "bin"
                clean.endsWith(".json") -> "json"
                clean.endsWith(".sub") -> "sub"
                clean.endsWith(".ir") -> "ir"
                clean.endsWith(".txt") -> "txt"
                clean.endsWith(".html") -> "html"
                clean.endsWith(".wav") -> "wav"
                clean.endsWith(".gif") -> "gif"
                clean.endsWith(".png") -> "png"
                else -> "js"
            }
        }

        private fun stripSupportedExtension(name: String): String {
            val dot = name.lastIndexOf('.')
            return if (dot > 0) name.substring(0, dot) else name
        }

        /**
         * Build a validated target path on `/sdcard/` for an app or multi-file theme asset,
         * rejecting traversal segments and sanitizing control characters.
         */
        fun buildSafeTargetPath(baseDir: String, relativePath: String): String {
            val cleanBase = SecurityUtils.validateDevicePath(baseDir.trimEnd('/'))
            val rawSegments = relativePath
                .replace('\\', '/')
                .split('/')
            require(rawSegments.none { it == ".." }) { "Path traversal is not allowed in asset path" }
            val segments = rawSegments
                .filter { it.isNotBlank() && it != "." }
                .map { seg -> seg.replace(Regex("[\\r\\n\\u0000]"), "_").trim() }
                .filter { it.isNotEmpty() }
            val joined = if (segments.isEmpty()) "asset.js" else segments.joinToString("/")
            return SecurityUtils.validateDevicePath("$cleanBase/$joined")
        }
    }
}

@Serializable
enum class FapCategory(
    val displayName: String,
    val icon: String,
    val bruceFolder: String
) {
    @SerialName("wifi") WIFI("Wi-Fi", "📶", "WiFi"),
    @SerialName("subghz") SUBGHZ("Sub-GHz", "📡", "SubGHz"),
    @SerialName("infrared") INFRARED("Infrared", "🔴", "Infrared"),
    @SerialName("nfc") NFC("NFC / RFID", "💳", "RFID"),
    @SerialName("bluetooth") BLUETOOTH("Bluetooth", "🔵", "Bluetooth"),
    @SerialName("usb") USB("BadUSB", "🔌", "USB"),
    @SerialName("tools") TOOLS("Tools", "🔧", "Tools"),
    @SerialName("gpio") GPIO("Hardware", "⚡", "GPIO"),
    @SerialName("themes") THEMES("Themes", "🎨", "Themes"),
    @SerialName("media") MEDIA("Audio & Media", "🎵", "Audio"),
    @SerialName("games") GAMES("Games", "🎮", "Games"),
    @SerialName("misc") MISC("Utilities", "📦", "Utilities");

    val bruceInstallDir: String
        get() = if (this == THEMES) "/sdcard/BruceThemes" else "/sdcard/BruceJS/$bruceFolder"

    companion object {
        fun fromBruceStoreCategory(raw: String): FapCategory {
            return when (raw.trim().lowercase()) {
                "wifi" -> WIFI
                "rf", "subghz", "sub-ghz" -> SUBGHZ
                "infrared", "ir" -> INFRARED
                "rfid", "nfc" -> NFC
                "bluetooth", "ble" -> BLUETOOTH
                "usb", "badusb" -> USB
                "tools" -> TOOLS
                "gpio" -> GPIO
                "themes", "theme" -> THEMES
                "audio", "media" -> MEDIA
                "games", "game" -> GAMES
                "utilities", "utility", "misc" -> MISC
                else -> MISC
            }
        }
    }
}

@Serializable
data class FapCatalog(
    val apps: List<FapApp>,
    val totalCount: Int,
    val page: Int,
    val pageSize: Int,
    val lastUpdated: Long
)

sealed class InstallStatus {
    object Idle : InstallStatus()
    data class Downloading(val progress: Float, val label: String? = null) : InstallStatus()
    object Installing : InstallStatus()
    object Success : InstallStatus()
    data class Error(val message: String) : InstallStatus()
}

// ═══════════════════════════════════════════════════════════
// BRUCE APP STORE LIVE FEED PARSER (T-EMBED CC1101 PLUS)
// ═══════════════════════════════════════════════════════════

object BruceAppStoreFeed {
    const val CATEGORY_ALL_URL =
        "https://raw.githubusercontent.com/BruceDevices/App-Store-Data/main/releases/category-all.json"
    const val STORE_RAW_BASE =
        "https://raw.githubusercontent.com/BruceDevices/App-Store-Data/main/"
    const val TEMBED_SCREEN_SIZE = "320x170"

    private val TEMBED_DEVICE_NAMES = listOf(
        "Lilygo T-Embed CC1101",
        "Lilygo T-Embed",
        "T-Embed CC1101",
        "T-Embed"
    )

    /**
     * Checks whether a Bruce App Store entry supports LilyGO T-Embed CC1101 Plus (320x170 ST7789).
     */
    fun isCompatibleWithTEmbedCC1101(
        supportedDevices: JsonElement?,
        screenSize: String?,
        isTheme: Boolean
    ): Boolean {
        if (isTheme) {
            return screenSize.isNullOrBlank() || screenSize.equals(TEMBED_SCREEN_SIZE, ignoreCase = true)
        }
        if (supportedDevices == null || supportedDevices is JsonNull) return true

        val patterns = when (supportedDevices) {
            is JsonPrimitive -> listOfNotNull(supportedDevices.contentOrNull?.takeIf { it.isNotBlank() })
            is JsonArray -> supportedDevices.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
            else -> emptyList()
        }
        if (patterns.isEmpty()) return true

        return patterns.any { pattern ->
            if (TEMBED_DEVICE_NAMES.any { it.equals(pattern, ignoreCase = true) }) {
                true
            } else {
                val regex = runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
                regex != null && TEMBED_DEVICE_NAMES.any { regex.containsMatchIn(it) }
            }
        }
    }

    /**
     * Parses `releases/category-all.json` from `BruceDevices/App-Store-Data` into
     * T-Embed CC1101 Plus compatible [FapApp] models with commit-pinned raw file URLs.
     */
    fun parseCategoryAllJson(jsonText: String): List<FapApp> {
        val root = BaiJson.default.parseToJsonElement(jsonText) as? JsonObject ?: return emptyList()
        val categories = root["categories"] as? JsonArray ?: return emptyList()
        val results = mutableListOf<FapApp>()

        for (catElem in categories) {
            val catObj = catElem as? JsonObject ?: continue
            val rawCatName = (catObj["name"] as? JsonPrimitive)?.contentOrNull ?: continue
            val category = FapCategory.fromBruceStoreCategory(rawCatName)
            val isTheme = category == FapCategory.THEMES
            val appsArray = catObj["apps"] as? JsonArray ?: continue

            for (appElem in appsArray) {
                val appObj = appElem as? JsonObject ?: continue
                val name = (appObj["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                val description = (appObj["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val version = (appObj["version"] as? JsonPrimitive)?.contentOrNull ?: "1.0.0"
                val owner = (appObj["owner"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                val repo = (appObj["repo"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                val commit = (appObj["commit"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: "HEAD"
                val basePath = (appObj["path"] as? JsonPrimitive)?.contentOrNull ?: "/"
                val slug = (appObj["slug"] as? JsonPrimitive)?.contentOrNull ?: "$owner/$repo/$name"
                val metadataPath = (appObj["metadataPath"] as? JsonPrimitive)?.contentOrNull
                val screenSize = (appObj["supported-screen-size"] as? JsonPrimitive)?.contentOrNull
                val supportedDevicesElem = appObj["supported-devices"]
                val lastUpdatedSec = (appObj["lastUpdated"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L

                if (!isCompatibleWithTEmbedCC1101(supportedDevicesElem, screenSize, isTheme)) {
                    continue
                }

                val filesElem = appObj["files"] as? JsonArray ?: continue
                val assetFiles = mutableListOf<HubAssetFile>()
                for (fileElem in filesElem) {
                    when (fileElem) {
                        is JsonPrimitive -> {
                            val rel = fileElem.contentOrNull?.trimStart('/')?.takeIf { it.isNotBlank() } ?: continue
                            assetFiles.add(
                                HubAssetFile(
                                    downloadUrl = buildGitHubRawUrl(owner, repo, commit, basePath, rel),
                                    relativePath = rel
                                )
                            )
                        }
                        is JsonObject -> {
                            val src = (fileElem["source"] as? JsonPrimitive)?.contentOrNull?.trimStart('/') ?: continue
                            val dst = (fileElem["destination"] as? JsonPrimitive)?.contentOrNull?.trimStart('/') ?: src
                            assetFiles.add(
                                HubAssetFile(
                                    downloadUrl = buildGitHubRawUrl(owner, repo, commit, basePath, src),
                                    relativePath = dst
                                )
                            )
                        }
                        else -> Unit
                    }
                }
                if (assetFiles.isEmpty()) continue

                val primaryFile = assetFiles.firstOrNull {
                    it.relativePath.endsWith(".js", ignoreCase = true) ||
                        it.relativePath.endsWith(".json", ignoreCase = true) ||
                        it.relativePath.endsWith(".bin", ignoreCase = true)
                } ?: assetFiles.first()

                val iconUrl = metadataPath
                    ?.substringBeforeLast('/', "")
                    ?.takeIf { it.isNotBlank() }
                    ?.let { "${STORE_RAW_BASE}${encodePathSegments("$it/logo.png")}" }

                val deviceLabel = when {
                    isTheme -> "320×170"
                    supportedDevicesElem is JsonPrimitive -> supportedDevicesElem.contentOrNull
                    supportedDevicesElem is JsonArray -> supportedDevicesElem
                        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        .firstOrNull { it.contains("T-Embed", ignoreCase = true) }
                        ?: "T-Embed CC1101"
                    else -> "Universal"
                }

                val safeId = SecurityUtils.sanitizeIdentifier(
                    slug.replace('/', '_').lowercase(),
                    maxLength = 80,
                    fallback = "bruce_app"
                )
                val safeAppFolder = SecurityUtils.sanitizeIdentifier(name, maxLength = 64, fallback = safeId)
                val pathHint = when {
                    isTheme -> "/sdcard/BruceThemes/$safeAppFolder/${primaryFile.relativePath.substringAfterLast('/')}"
                    assetFiles.size > 1 -> "${category.bruceInstallDir}/$safeAppFolder/${primaryFile.relativePath.substringAfterLast('/')}"
                    else -> "${category.bruceInstallDir}/${primaryFile.relativePath.substringAfterLast('/')}"
                }

                results.add(
                    FapApp(
                        id = safeId,
                        name = name,
                        description = description.ifBlank { "Official Bruce App Store package from $owner/$repo" },
                        category = category,
                        author = owner,
                        version = version,
                        downloadUrl = primaryFile.downloadUrl,
                        iconUrl = iconUrl,
                        updatedAt = lastUpdatedSec * 1000L,
                        sdkVersion = if (primaryFile.relativePath.endsWith(".bin", ignoreCase = true)) "ESP32-S3 Binary" else if (isTheme) "Bruce Theme" else "MicroQuickJS",
                        targetFirmware = "Bruce (T-Embed CC1101 Plus)",
                        installPathHint = pathHint,
                        files = assetFiles,
                        deviceSupport = deviceLabel,
                        isOfficialBruceStore = true
                    )
                )
            }
        }
        return results.distinctBy { it.id }
    }

    fun buildGitHubRawUrl(
        owner: String,
        repo: String,
        ref: String,
        basePath: String,
        filePath: String
    ): String {
        val cleanBase = basePath.trim('/')
        val cleanFile = filePath.trimStart('/')
        val fullRel = if (cleanBase.isEmpty()) cleanFile else "$cleanBase/$cleanFile"
        return "https://raw.githubusercontent.com/$owner/$repo/$ref/${encodePathSegments(fullRel)}"
    }

    private fun encodePathSegments(path: String): String {
        return path.split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { seg ->
                URLEncoder.encode(seg, Charsets.UTF_8.name()).replace("+", "%20")
            }
    }
}

// ═══════════════════════════════════════════════════════════
// ONLINE SOURCES & ASSET LIBRARIES (LILYGO T-EMBED CC1101 PLUS)
// ═══════════════════════════════════════════════════════════

enum class ResourceGroup(val displayName: String, val sortOrder: Int) {
    BRUCE_CORE("Bruce Core & Firmware", 0),
    SCRIPTS_AND_THEMES("BruceJS & 320×170 Themes", 1),
    SIGNALS_AND_PAYLOADS("Signals, IR, BadUSB & Portals", 2),
    HARDWARE_AND_DOCS("Hardware & Documentation", 3)
}

/**
 * A verified public repository or web tool for LilyGO T-Embed CC1101 Plus / Bruce Firmware.
 */
data class FlipperResourceRepo(
    val id: String,
    val name: String,
    val description: String,
    val author: String,
    val resourceType: FlipperResourceType,
    val group: ResourceGroup,
    val repoUrl: String,
    val stars: Int = 0,
    val fileCount: Int = 0,
    val lastUpdated: String = "",
    val tags: List<String> = emptyList(),
    val defaultBrowsePath: String = ""
) {
    val isGitHubRepo: Boolean
        get() = repoUrl.startsWith("https://github.com/")

    val sourceKindLabel: String
        get() = if (isGitHubRepo) "GitHub Repo" else "Web Tool / Docs"
}

enum class FlipperResourceType(
    val displayName: String,
    val icon: String,
    val color: Long,
    val flipperDir: String
) {
    FIRMWARE("Firmware & Flashers", "⚡", 0xFF3B82F6, "/sdcard/update"),
    BRUCE_SCRIPTS("BruceJS & Store", "📜", 0xFF0EA5E9, "/sdcard/BruceJS"),
    BRUCE_THEMES("Themes (320×170)", "🎨", 0xFFA855F7, "/sdcard/BruceThemes"),
    SUB_GHZ("Sub-GHz (CC1101)", "📡", 0xFFFF9800, "/sdcard/subghz"),
    IR_REMOTE("IR Remotes", "🔴", 0xFFF44336, "/sdcard/ir"),
    BAD_USB("BadUSB (DuckyScript)", "💀", 0xFF9C27B0, "/sdcard/badusb"),
    EVIL_PORTAL("Evil Portal", "🕸", 0xFFE91E63, "/sdcard/portals"),
    NFC_FILES("NFC (PN532)", "💳", 0xFF4CAF50, "/sdcard/nfc"),
    MUSIC("Music / RTTTL", "🎵", 0xFF2196F3, "/sdcard/music"),
    GPIO_TOOLS("Hardware & Docs", "🛠", 0xFF14B8A6, "/sdcard")
}

/**
 * A file or directory entry within a public GitHub repository.
 */
data class RepoFileEntry(
    val name: String,
    val path: String,
    val downloadUrl: String,
    val size: Long = 0,
    val type: String = "file"
)

/**
 * Shared GitHub repository URL/Contents API parser used by online resource tools and [com.bai.studio.domain.executor.CommandExecutor].
 */
object GitHubRepoHelper {

    fun parseOwnerRepo(repoUrl: String): Pair<String, String>? {
        if (!repoUrl.startsWith("https://github.com/")) return null
        val ghPath = repoUrl.removePrefix("https://github.com/").removeSuffix(".git").trimEnd('/')
        val parts = ghPath.split("/").filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        return parts[0] to parts[1]
    }

    fun buildContentsApiUrl(owner: String, repo: String, subPath: String = ""): String {
        val cleanSub = subPath.trim('/')
        return if (cleanSub.isEmpty()) {
            "https://api.github.com/repos/$owner/$repo/contents"
        } else {
            val encoded = cleanSub.split('/')
                .filter { it.isNotEmpty() }
                .joinToString("/") { URLEncoder.encode(it, Charsets.UTF_8.name()).replace("+", "%20") }
            "https://api.github.com/repos/$owner/$repo/contents/$encoded"
        }
    }

    fun parseContentsJson(json: String): List<RepoFileEntry> {
        val entries = mutableListOf<RepoFileEntry>()
        val element = runCatching { BaiJson.default.parseToJsonElement(json) }.getOrNull()
            ?: return entries

        val array = when (element) {
            is JsonArray -> element
            is JsonObject -> JsonArray(listOf(element))
            else -> return entries
        }

        for (item in array) {
            val obj = item as? JsonObject ?: continue
            val name = (obj["name"] as? JsonPrimitive)?.contentOrNull ?: continue
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull ?: "file"
            val size = (obj["size"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L
            val downloadUrl = (obj["download_url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val path = (obj["path"] as? JsonPrimitive)?.contentOrNull ?: name
            entries.add(
                RepoFileEntry(
                    name = name,
                    path = path,
                    downloadUrl = downloadUrl,
                    size = size,
                    type = type
                )
            )
        }
        return entries
    }

    fun inferDeviceTargetPath(repo: FlipperResourceRepo, fileName: String): String {
        val cleanName = SecurityUtils.sanitizeIdentifier(fileName, maxLength = 96, fallback = "asset")
        val lower = cleanName.lowercase()
        val dir = when {
            lower.endsWith(".sub") -> "/sdcard/subghz"
            lower.endsWith(".ir") -> "/sdcard/ir"
            lower.endsWith(".nfc") -> "/sdcard/nfc"
            lower.endsWith(".js") -> "/sdcard/BruceJS/Tools"
            lower.endsWith(".html") -> "/sdcard/portals"
            lower.endsWith(".txt") && repo.resourceType == FlipperResourceType.BAD_USB -> "/sdcard/badusb"
            lower.endsWith(".txt") && repo.resourceType == FlipperResourceType.MUSIC -> "/sdcard/music"
            else -> repo.resourceType.flipperDir
        }
        return "$dir/$cleanName"
    }
}

/**
 * Curated, verified, non-duplicate directory of online sources for the LilyGO T-Embed CC1101 Plus.
 */
object FlipperResourceLibrary {

    val repositories = listOf(
        // ── 1. Bruce Core & Firmware ───────────────────────────────
        FlipperResourceRepo(
            id = "bruce_firmware",
            name = "Bruce Firmware (Official)",
            description = "Primary ESP32-S3 firmware for LilyGO T-Embed CC1101 Plus: CC1101 Sub-GHz, Wi-Fi, BLE, PN532 NFC, IR, BadUSB, nRF24 & MicroQuickJS.",
            author = "BruceDevices",
            resourceType = FlipperResourceType.FIRMWARE,
            group = ResourceGroup.BRUCE_CORE,
            repoUrl = "https://github.com/BruceDevices/firmware",
            stars = 7250,
            tags = listOf("T-Embed CC1101 Plus", "ESP32-S3", "CC1101", "PN532", "Wi-Fi", "BLE"),
            defaultBrowsePath = "sd_files"
        ),
        FlipperResourceRepo(
            id = "bruce_web_flasher",
            name = "Bruce Web Flasher & MyBruce",
            description = "Official browser-based WebSerial flasher and remote MyBruce dashboard for flashing T-Embed CC1101 Plus over USB.",
            author = "BruceDevices",
            resourceType = FlipperResourceType.FIRMWARE,
            group = ResourceGroup.BRUCE_CORE,
            repoUrl = "https://bruce.computer/flasher",
            tags = listOf("WebSerial", "Flasher", "OTA", "MyBruce")
        ),
        FlipperResourceRepo(
            id = "m5_launcher",
            name = "Launcher (Multi-Boot Bootloader)",
            description = "SD-card & OTA multi-firmware bootloader supporting LilyGO T-Embed CC1101 to switch between Bruce, CapibaraZero, and tools.",
            author = "bmorcelli",
            resourceType = FlipperResourceType.FIRMWARE,
            group = ResourceGroup.BRUCE_CORE,
            repoUrl = "https://github.com/bmorcelli/Launcher",
            stars = 1200,
            tags = listOf("Bootloader", "Multi-Boot", "OTA", "SD Card")
        ),
        FlipperResourceRepo(
            id = "capibarazero",
            name = "CapibaraZero Firmware",
            description = "Alternative open-source ESP32-S3 multi-tool firmware with native LilyGO T-Embed CC1101 support.",
            author = "CapibaraZero",
            resourceType = FlipperResourceType.FIRMWARE,
            group = ResourceGroup.BRUCE_CORE,
            repoUrl = "https://github.com/CapibaraZero/fw",
            stars = 800,
            tags = listOf("Alternative FW", "ESP32-S3", "Sub-GHz", "Wi-Fi")
        ),

        // ── 2. BruceJS Scripts & 320×170 Themes ────────────────────
        FlipperResourceRepo(
            id = "bruce_app_store_data",
            name = "Bruce App Store Registry",
            description = "Official OTA index (`releases/category-all.json`) powering the T-Embed Hub live catalog of BruceJS scripts and 320×170 themes.",
            author = "BruceDevices",
            resourceType = FlipperResourceType.BRUCE_SCRIPTS,
            group = ResourceGroup.SCRIPTS_AND_THEMES,
            repoUrl = "https://github.com/BruceDevices/App-Store-Data",
            tags = listOf("Live Feed", "BruceJS", "Themes", "OTA")
        ),
        FlipperResourceRepo(
            id = "bruce_app_store_client",
            name = "Bruce On-Device App Store",
            description = "Official on-device App Store script and ESP32-S3 binary (`App Store.bin`) for managing scripts from Bruce itself.",
            author = "BruceDevices",
            resourceType = FlipperResourceType.BRUCE_SCRIPTS,
            group = ResourceGroup.SCRIPTS_AND_THEMES,
            repoUrl = "https://github.com/BruceDevices/App-Store",
            tags = listOf("On-Device", "BruceJS", "Tools")
        ),
        FlipperResourceRepo(
            id = "bruce_js_tooling",
            name = "BruceJS Tooling & SDK",
            description = "Official type definitions, compiler, and developer tooling for authoring custom MicroQuickJS apps for Bruce.",
            author = "BruceDevices",
            resourceType = FlipperResourceType.BRUCE_SCRIPTS,
            group = ResourceGroup.SCRIPTS_AND_THEMES,
            repoUrl = "https://github.com/BruceDevices/bruce-js-tooling",
            tags = listOf("SDK", "TypeScript", "MicroQuickJS")
        ),
        FlipperResourceRepo(
            id = "protopirate_bruce",
            name = "ProtoPirate Bruce (CC1101)",
            description = "Sub-GHz protocol decoder and RF analysis script built specifically for LilyGO T-Embed CC1101.",
            author = "jsauce454",
            resourceType = FlipperResourceType.BRUCE_SCRIPTS,
            group = ResourceGroup.SCRIPTS_AND_THEMES,
            repoUrl = "https://github.com/jsauce454/ProtoPirate-Bruce",
            tags = listOf("CC1101", "Sub-GHz", "Decoder", "BruceJS")
        ),
        FlipperResourceRepo(
            id = "bruce_scripts_community",
            name = "BruceScripts Collection",
            description = "Community MicroQuickJS utility scripts, network tools, and audio helpers written for Bruce devices.",
            author = "badgib",
            resourceType = FlipperResourceType.BRUCE_SCRIPTS,
            group = ResourceGroup.SCRIPTS_AND_THEMES,
            repoUrl = "https://github.com/badgib/BruceScripts",
            tags = listOf("Community", "BruceJS", "Utilities")
        ),
        FlipperResourceRepo(
            id = "bruce_app_store_themes",
            name = "Bruce Official Theme Packs",
            description = "Curated 320×170 T-Embed theme packs (Dark Mode, Cyberpunk, Flipper, Watch Dogs, GhostStrats, SciFi).",
            author = "BruceDevices",
            resourceType = FlipperResourceType.BRUCE_THEMES,
            group = ResourceGroup.SCRIPTS_AND_THEMES,
            repoUrl = "https://github.com/BruceDevices/App-Store-Apps",
            tags = listOf("320×170", "Themes", "Theme.json"),
            defaultBrowsePath = "Themes"
        ),
        FlipperResourceRepo(
            id = "bruce_themes_custom",
            name = "Bruce Custom Themes (anonimoKali)",
            description = "Stealth and high-contrast custom themes optimized for the T-Embed CC1101 320×170 ST7789 IPS display.",
            author = "anonimoKali",
            resourceType = FlipperResourceType.BRUCE_THEMES,
            group = ResourceGroup.SCRIPTS_AND_THEMES,
            repoUrl = "https://github.com/anonimoKali/Bruce-Themes",
            tags = listOf("320×170", "Stealth", "T-Embed")
        ),
        FlipperResourceRepo(
            id = "bruce_themes_animated",
            name = "Bruce Animated Themes (wendells01)",
            description = "Animated GIF boot splashes and custom color theme packages for Bruce firmware.",
            author = "wendells01",
            resourceType = FlipperResourceType.BRUCE_THEMES,
            group = ResourceGroup.SCRIPTS_AND_THEMES,
            repoUrl = "https://github.com/wendells01/Bruce-Themes",
            tags = listOf("Animated", "GIF", "Theme.json")
        ),
        FlipperResourceRepo(
            id = "bruce_theme_builder",
            name = "Bruce Online Theme Builder",
            description = "Interactive web studio for generating custom static and animated Bruce `Theme.json` packs for 320×170 displays.",
            author = "BruceDevices",
            resourceType = FlipperResourceType.BRUCE_THEMES,
            group = ResourceGroup.SCRIPTS_AND_THEMES,
            repoUrl = "https://bruce.computer/build_theme.html",
            tags = listOf("Theme Builder", "Theme.json", "Web Tool")
        ),

        // ── 3. Signals, IR, BadUSB, Portals, NFC & RTTTL ──────────
        FlipperResourceRepo(
            id = "subghz_bruteforce",
            name = "Sub-GHz Bruteforce Files (.sub)",
            description = "Pre-generated `.sub` bruteforce captures compatible with the T-Embed CC1101 transceiver (CAME, Nice, Linear, gates).",
            author = "tobiabocchi",
            resourceType = FlipperResourceType.SUB_GHZ,
            group = ResourceGroup.SIGNALS_AND_PAYLOADS,
            repoUrl = "https://github.com/tobiabocchi/flipperzero-bruteforce",
            stars = 1800,
            tags = listOf("CC1101", "Bruteforce", "Garage", "Gate")
        ),
        FlipperResourceRepo(
            id = "uberguidoz_archive",
            name = "UberGuidoZ RF/IR/BadUSB Archive",
            description = "Large community archive of `.sub` signals (Tesla, weather, fans), universal `.ir` remotes, BadUSB scripts, and RTTTL ringtones.",
            author = "UberGuidoZ",
            resourceType = FlipperResourceType.SUB_GHZ,
            group = ResourceGroup.SIGNALS_AND_PAYLOADS,
            repoUrl = "https://github.com/UberGuidoZ/Flipper",
            stars = 13000,
            tags = listOf("Sub-GHz", "IR", "BadUSB", "RTTTL", "Archive"),
            defaultBrowsePath = "Sub-GHz"
        ),
        FlipperResourceRepo(
            id = "irdb",
            name = "Flipper-IRDB (IR Remotes)",
            description = "Comprehensive `.ir` remote database compatible with the T-Embed CC1101 onboard IR blaster (TVs, ACs, projectors, audio).",
            author = "logickworkshop",
            resourceType = FlipperResourceType.IR_REMOTE,
            group = ResourceGroup.SIGNALS_AND_PAYLOADS,
            repoUrl = "https://github.com/logickworkshop/Flipper-IRDB",
            stars = 2200,
            tags = listOf("IR", "Infrared", "Samsung", "LG", "Sony", "AC", "Projectors")
        ),
        FlipperResourceRepo(
            id = "badusb_scripts",
            name = "BadUSB DuckyScript Payloads",
            description = "DuckyScript payloads for recon, diagnostics, and authorized HID testing over T-Embed ESP32-S3 USB OTG & BadBLE.",
            author = "I-Am-Jakoby",
            resourceType = FlipperResourceType.BAD_USB,
            group = ResourceGroup.SIGNALS_AND_PAYLOADS,
            repoUrl = "https://github.com/I-Am-Jakoby/Flipper-Zero-BadUSB",
            stars = 2500,
            tags = listOf("DuckyScript", "USB OTG", "BadBLE", "Windows", "macOS")
        ),
        FlipperResourceRepo(
            id = "evil_portal_html",
            name = "Evil Portal HTML Templates",
            description = "Captive portal HTML pages compatible with `/sdcard/portals/` on Bruce's native ESP32-S3 Wi-Fi AP.",
            author = "bigbrodude6119",
            resourceType = FlipperResourceType.EVIL_PORTAL,
            group = ResourceGroup.SIGNALS_AND_PAYLOADS,
            repoUrl = "https://github.com/bigbrodude6119/flipper-zero-evil-portal",
            stars = 1200,
            tags = listOf("Captive Portal", "HTML", "ESP32-S3", "Wi-Fi AP")
        ),
        FlipperResourceRepo(
            id = "evil_portal_custom",
            name = "RogueMaster Portal & Asset Collection",
            description = "Community captive portal HTML pages and asset packs adaptable for `/sdcard/portals/` on Bruce.",
            author = "RogueMaster",
            resourceType = FlipperResourceType.EVIL_PORTAL,
            group = ResourceGroup.SIGNALS_AND_PAYLOADS,
            repoUrl = "https://github.com/RogueMaster/flipperzero-firmware-wPlugins",
            stars = 3500,
            tags = listOf("Portals", "HTML", "Community")
        ),
        FlipperResourceRepo(
            id = "nfc_amiibo",
            name = "FlipperAmiibo NFC Collection (PN532)",
            description = "NTAG215 `.nfc` dump collection usable with the T-Embed CC1101 Plus onboard PN532 13.56MHz RFID/NFC module.",
            author = "Gioman101",
            resourceType = FlipperResourceType.NFC_FILES,
            group = ResourceGroup.SIGNALS_AND_PAYLOADS,
            repoUrl = "https://github.com/Gioman101/FlipperAmiibo",
            stars = 500,
            tags = listOf("PN532", "NTAG215", "Amiibo", "13.56MHz")
        ),
        FlipperResourceRepo(
            id = "music_rtttl",
            name = "RTTTL Music Collection",
            description = "RTTTL melody files playable via Bruce's audio / buzzer output on the T-Embed CC1101 Plus.",
            author = "neverfa11ing",
            resourceType = FlipperResourceType.MUSIC,
            group = ResourceGroup.SIGNALS_AND_PAYLOADS,
            repoUrl = "https://github.com/neverfa11ing/FlipperMusicRTTTL",
            stars = 200,
            tags = listOf("RTTTL", "Audio", "Ringtones")
        ),

        // ── 4. Hardware & Documentation ────────────────────────────
        FlipperResourceRepo(
            id = "lilygo_tembed_cc1101",
            name = "LilyGO T-Embed CC1101 Official",
            description = "Manufacturer hardware repository: ESP32-S3 schematics, Plus/non-Plus pinouts, RadioLib/PN532 examples, and 3D case STLs.",
            author = "Xinyuan-LilyGO",
            resourceType = FlipperResourceType.GPIO_TOOLS,
            group = ResourceGroup.HARDWARE_AND_DOCS,
            repoUrl = "https://github.com/Xinyuan-LilyGO/T-Embed-CC1101",
            stars = 500,
            tags = listOf("Schematics", "Pinout", "RadioLib", "3D Case", "Hardware")
        ),
        FlipperResourceRepo(
            id = "bruce_wiki",
            name = "Bruce Wiki & SD Structure Docs",
            description = "Official documentation covering T-Embed CC1101 Plus setup, SD folder layout, WebUI, BLE API, and MicroQuickJS API.",
            author = "BruceDevices",
            resourceType = FlipperResourceType.GPIO_TOOLS,
            group = ResourceGroup.HARDWARE_AND_DOCS,
            repoUrl = "https://wiki.bruce.computer/",
            tags = listOf("Docs", "JS API", "SD Card", "WebUI", "BLE")
        ),
        FlipperResourceRepo(
            id = "bruce_wiki_repo",
            name = "Bruce Wiki Source (Markdown)",
            description = "Browseable Markdown source of the official Bruce documentation and reference guides on GitHub.",
            author = "BruceDevices",
            resourceType = FlipperResourceType.GPIO_TOOLS,
            group = ResourceGroup.HARDWARE_AND_DOCS,
            repoUrl = "https://github.com/BruceDevices/Wiki",
            tags = listOf("Wiki", "Markdown", "Guides", "Reference")
        )
    )

    fun getByType(type: FlipperResourceType): List<FlipperResourceRepo> {
        return repositories.filter { it.resourceType == type }
    }

    fun getByGroup(group: ResourceGroup): List<FlipperResourceRepo> {
        return repositories.filter { it.group == group }
    }

    fun search(query: String): List<FlipperResourceRepo> {
        val lq = query.lowercase()
        return repositories.filter {
            it.name.lowercase().contains(lq) ||
                it.description.lowercase().contains(lq) ||
                it.tags.any { t -> t.lowercase().contains(lq) } ||
                it.author.lowercase().contains(lq) ||
                it.resourceType.displayName.lowercase().contains(lq)
        }
    }
}

// ═══════════════════════════════════════════════════════════
// CURATED OFFLINE FALLBACK CATALOG (DIRECTLY INSTALLABLE APPS)
// ═══════════════════════════════════════════════════════════

/**
 * Curated offline fallback of directly installable BruceJS scripts for LilyGO T-Embed CC1101 Plus.
 * Online live catalog feed parser for [BruceAppStoreFeed.CATEGORY_ALL_URL].
 */
object FapHubCatalog {

    val featuredApps = listOf(
        FapApp(
            id = "jsauce454_protopirate-bruce_protopirate",
            name = "ProtoPirate",
            description = "Sub-GHz protocol decoder and RF signal inspector built for the LilyGO T-Embed CC1101.",
            category = FapCategory.SUBGHZ,
            author = "jsauce454",
            version = "2.2.0",
            downloadUrl = "https://raw.githubusercontent.com/jsauce454/ProtoPirate-Bruce/main/ProtoPirate.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/SubGHz/ProtoPirate.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/jsauce454/ProtoPirate-Bruce/main/ProtoPirate.js",
                    relativePath = "ProtoPirate.js"
                )
            ),
            deviceSupport = "Lilygo T-Embed CC1101",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "brucedevices_firmware_rf_brute_force",
            name = "RF Brute Force",
            description = "Automated Sub-GHz fixed-code brute-force transmitter script using the T-Embed CC1101 radio.",
            category = FapCategory.SUBGHZ,
            author = "BruceDevices",
            version = "1.0.3",
            downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/rf_brute.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/SubGHz/RF Brute Force.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/rf_brute.js",
                    relativePath = "RF Brute Force.js"
                )
            ),
            deviceSupport = "Universal",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "brucedevices_firmware_wifi_brute_force",
            name = "WiFi Brute Force",
            description = "Wordlist-based Wi-Fi authentication tester script running on the ESP32-S3 radio.",
            category = FapCategory.WIFI,
            author = "BruceDevices",
            version = "1.0.3",
            downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/wifi_brute.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/WiFi/WiFi Brute Force.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/wifi_brute.js",
                    relativePath = "WiFi Brute Force.js"
                )
            ),
            deviceSupport = "Universal",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "brucedevices_firmware_ir_brute_force",
            name = "IR Brute Force",
            description = "Cycles common infrared power and control codes through the T-Embed onboard IR emitter.",
            category = FapCategory.INFRARED,
            author = "BruceDevices",
            version = "1.0.1",
            downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/ir_brute.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Infrared/IR Brute Force.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/ir_brute.js",
                    relativePath = "IR Brute Force.js"
                )
            ),
            deviceSupport = "Universal",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "brucedevices_firmware_ir2keyboard",
            name = "IR2Keyboard",
            description = "Maps received infrared remote signals into BadUSB/BLE HID keyboard actions.",
            category = FapCategory.INFRARED,
            author = "BruceDevices",
            version = "1.0.1",
            downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/ir2keys.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Infrared/IR2Keyboard.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/ir2keys.js",
                    relativePath = "IR2Keyboard.js"
                )
            ),
            deviceSupport = "Universal",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "saspes_key-decoding_key_decoding",
            name = "Key Decoding",
            description = "Mechanical pin-tumbler key bitting decoder utility tailored for LilyGO T-Embed CC1101.",
            category = FapCategory.TOOLS,
            author = "SasPes",
            version = "1.17.0",
            downloadUrl = "https://raw.githubusercontent.com/SasPes/key-decoding/main/KeyDecoding.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Tools/Key Decoding.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/SasPes/key-decoding/main/KeyDecoding.js",
                    relativePath = "Key Decoding.js"
                )
            ),
            deviceSupport = "T-Embed CC1101",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "emericklaw_bruce-device-info-app_device_info",
            name = "Device Info",
            description = "Displays ESP32-S3 hardware stats, memory, storage, and firmware diagnostics on-screen.",
            category = FapCategory.TOOLS,
            author = "emericklaw",
            version = "1.0.1",
            downloadUrl = "https://raw.githubusercontent.com/emericklaw/Bruce-Device-Info-App/e6607d9c4e049d3f2590d7b9e7acb7dd14259ec7/Device%20Info.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Tools/Device Info.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/emericklaw/Bruce-Device-Info-App/e6607d9c4e049d3f2590d7b9e7acb7dd14259ec7/Device%20Info.js",
                    relativePath = "Device Info.js"
                )
            ),
            deviceSupport = "Universal",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "emericklaw_bruce-lock-device-app_lock_device",
            name = "Lock Device",
            description = "Quick PIN/button screen lock utility to secure your T-Embed when idle.",
            category = FapCategory.TOOLS,
            author = "emericklaw",
            version = "1.1.1",
            downloadUrl = "https://raw.githubusercontent.com/emericklaw/Bruce-Lock-Device-App/fb875da3b0ec47a4d2e726a83a07b818e33a6a8e/Lock%20Device.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Tools/Lock Device.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/emericklaw/Bruce-Lock-Device-App/fb875da3b0ec47a4d2e726a83a07b818e33a6a8e/Lock%20Device.js",
                    relativePath = "Lock Device.js"
                )
            ),
            deviceSupport = "Universal",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "brucedevices_firmware_calculator_t-embed",
            name = "Calculator",
            description = "Rotary-encoder friendly scientific/basic calculator adapted for LilyGO T-Embed.",
            category = FapCategory.MISC,
            author = "BruceDevices",
            version = "1.0.1",
            downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/calculator_t-embed.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Utilities/Calculator.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/calculator_t-embed.js",
                    relativePath = "Calculator.js"
                )
            ),
            deviceSupport = "T-Embed",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "brucedevices_firmware_web_browser",
            name = "Web Browser",
            description = "Lightweight text HTTP viewer script for quick network connectivity checks on Bruce.",
            category = FapCategory.MISC,
            author = "BruceDevices",
            version = "1.0.1",
            downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/browser_bruce.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Utilities/Web Browser.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/browser_bruce.js",
                    relativePath = "Web Browser.js"
                )
            ),
            deviceSupport = "Universal",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "saspes_morse-code_morse_code",
            name = "Morse Code",
            description = "Encode and transmit Morse code via T-Embed screen, buzzer, and LEDs.",
            category = FapCategory.MISC,
            author = "SasPes",
            version = "1.0.0",
            downloadUrl = "https://raw.githubusercontent.com/SasPes/morse-code/main/MorseCode.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Utilities/Morse Code.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/SasPes/morse-code/main/MorseCode.js",
                    relativePath = "Morse Code.js"
                )
            ),
            deviceSupport = "T-Embed CC1101",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "brucedevices_firmware_dtmf_tones",
            name = "DTMF Tones",
            description = "Generate dual-tone multi-frequency keypad tones via the T-Embed speaker output.",
            category = FapCategory.MEDIA,
            author = "BruceDevices",
            version = "1.0.1",
            downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/dtmf.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Audio/DTMF Tones.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/dtmf.js",
                    relativePath = "DTMF Tones.js"
                )
            ),
            deviceSupport = "Universal",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "brucedevices_firmware_dino",
            name = "Dino",
            description = "Endless runner mini-game tailored for the T-Embed rotary encoder and 320×170 screen.",
            category = FapCategory.GAMES,
            author = "BruceDevices",
            version = "1.0.1",
            downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/dino_game.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Games/Dino.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/BruceDevices/firmware/main/sd_files/interpreter/dino_game.js",
                    relativePath = "Dino.js"
                )
            ),
            deviceSupport = "T-Embed",
            isOfficialBruceStore = true
        ),
        FapApp(
            id = "saspes_magic-8-ball_magic_8_ball",
            name = "Magic 8 Ball",
            description = "Interactive Magic 8 Ball app built for LilyGO T-Embed CC1101.",
            category = FapCategory.GAMES,
            author = "SasPes",
            version = "1.14.0",
            downloadUrl = "https://raw.githubusercontent.com/SasPes/magic-8-ball/main/Magic8ball.js",
            sdkVersion = "MicroQuickJS",
            targetFirmware = "Bruce (T-Embed CC1101 Plus)",
            installPathHint = "/sdcard/BruceJS/Games/Magic 8 Ball.js",
            files = listOf(
                HubAssetFile(
                    downloadUrl = "https://raw.githubusercontent.com/SasPes/magic-8-ball/main/Magic8ball.js",
                    relativePath = "Magic 8 Ball.js"
                )
            ),
            deviceSupport = "T-Embed CC1101",
            isOfficialBruceStore = true
        )
    )

    @Volatile
    private var liveAppsCache: List<FapApp>? = null

    val allApps: List<FapApp>
        get() = liveAppsCache ?: featuredApps

    /**
     * Merge live Bruce App Store entries with curated offline entries that are absent
     * from the live feed so UI search and AI tool execution share the same catalog.
     */
    fun updateLiveApps(liveApps: List<FapApp>): List<FapApp> {
        if (liveApps.isEmpty()) return allApps
        val uniqueLive = liveApps.distinctBy { it.id }
        val liveIds = uniqueLive.map { it.id }.toSet()
        val liveKeys = uniqueLive.map { "${it.category.name}:${it.name.lowercase()}" }.toSet()
        val fallbackOnly = featuredApps.filterNot {
            it.id in liveIds || "${it.category.name}:${it.name.lowercase()}" in liveKeys
        }
        return (uniqueLive + fallbackOnly)
            .distinctBy { it.id }
            .also { liveAppsCache = it }
    }

    fun clearLiveAppsCache() {
        liveAppsCache = null
    }

    fun getAppsByCategory(category: FapCategory): List<FapApp> =
        allApps.filter { it.category == category }

    fun searchApps(query: String): List<FapApp> {
        val lq = query.lowercase()
        return allApps.filter {
            it.name.lowercase().contains(lq) ||
                it.description.lowercase().contains(lq) ||
                it.author.lowercase().contains(lq) ||
                it.category.displayName.lowercase().contains(lq)
        }
    }
}
