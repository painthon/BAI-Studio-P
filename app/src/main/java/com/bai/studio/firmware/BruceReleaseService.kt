package com.bai.studio.firmware

import android.content.Context
import com.bai.studio.domain.model.BaiHttp
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Supported LilyGO T-Embed hardware variants for Bruce Firmware releases.
 */
enum class BruceBoardVariant(
    val displayName: String,
    val assetName: String,
    val description: String
) {
    T_EMBED_CC1101(
        displayName = "T-Embed CC1101 / Plus",
        assetName = "Bruce-lilygo-t-embed-cc1101.bin",
        description = "LilyGO T-Embed CC1101 & CC1101 Plus (ESP32-S3)"
    ),
    T_EMBED(
        displayName = "T-Embed (Standard)",
        assetName = "Bruce-lilygo-t-embed.bin",
        description = "LilyGO T-Embed without CC1101 (ESP32-S3)"
    )
}

@Serializable
data class BruceReleaseInfo(
    val tagName: String,
    val name: String,
    val publishedAt: String,
    val htmlUrl: String,
    val assetName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val bodyPreview: String = ""
)

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val body: String? = null,
    val assets: List<GitHubAssetDto> = emptyList()
)

@Serializable
internal data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = ""
)

/**
 * Fetches latest beta Bruce Firmware release metadata from GitHub (`betaRelease` / `dev`)
 * and downloads/caches the merged ESP32-S3 firmware binary for LilyGO T-Embed devices.
 */
@Singleton
class BruceReleaseService @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    private val httpClient = BaiHttp.client(
        connectTimeoutSec = 15,
        readTimeoutSec = 60,
        writeTimeoutSec = 15
    )

    suspend fun fetchLatestBetaRelease(
        board: BruceBoardVariant = BruceBoardVariant.T_EMBED_CC1101
    ): Result<BruceReleaseInfo> = withContext(Dispatchers.IO) {
        try {
            val betaRequest = Request.Builder()
                .url(BETA_RELEASE_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            httpClient.newCall(betaRequest).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    val parsed = parseLatestBetaReleaseFromObject(body, board)
                    if (parsed != null) {
                        return@withContext Result.success(parsed)
                    }
                }
            }

            // Fallback to /releases list if /releases/tags/betaRelease didn't include the asset
            val listRequest = Request.Builder()
                .url(RELEASES_LIST_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            httpClient.newCall(listRequest).execute().use { response ->
                if (!response.isSuccessful) {
                    val hint = if (response.code == 403 || response.code == 429) {
                        " (GitHub API rate limit reached — try again in a few minutes)"
                    } else ""
                    return@withContext Result.failure(
                        IOException("GitHub API returned HTTP ${response.code}$hint")
                    )
                }
                val body = response.body?.string().orEmpty()
                val parsed = parseLatestBetaReleaseFromList(body, board)
                    ?: return@withContext Result.failure(
                        IOException("No beta Bruce release found containing ${board.assetName}")
                    )
                Result.success(parsed)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadFirmware(
        release: BruceReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            BaiHttp.validateRemoteUrl(release.downloadUrl)

            val safeTag = release.tagName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val safeBuild = (release.publishedAt.ifBlank { release.name })
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .take(48)
                .ifBlank { "latest" }
            val safeAsset = release.assetName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val tagRoot = File(context.cacheDir, "bruce_firmware/$safeTag")
            val dir = File(tagRoot, safeBuild).apply { mkdirs() }
            // Prune older rolling builds under the same tag to bound cache usage
            tagRoot.listFiles()?.forEach { sibling ->
                if (sibling.isDirectory && sibling.name != safeBuild) {
                    runCatching { sibling.deleteRecursively() }
                }
            }
            val targetFile = File(dir, safeAsset)

            if (isCachedFirmwareValid(targetFile, release.sizeBytes)) {
                val total = targetFile.length()
                onProgress(total, total)
                return@withContext Result.success(targetFile)
            }

            val tempFile = File(dir, "$safeAsset.tmp")
            if (tempFile.exists()) tempFile.delete()

            val request = Request.Builder()
                .url(release.downloadUrl)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException("Firmware download failed with HTTP ${response.code}")
                    )
                }
                val body = response.body ?: return@withContext Result.failure(
                    IOException("Empty response body from GitHub")
                )
                val expectedTotal = body.contentLength().takeIf { it > 0L } ?: release.sizeBytes
                if (expectedTotal > MAX_FIRMWARE_BYTES) {
                    return@withContext Result.failure(
                        IOException("Firmware size ($expectedTotal bytes) exceeds ${MAX_FIRMWARE_BYTES / (1024 * 1024)} MB safety limit")
                    )
                }

                var downloaded = 0L
                val buffer = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            downloaded += read
                            if (downloaded > MAX_FIRMWARE_BYTES) {
                                throw IOException("Firmware download exceeded ${MAX_FIRMWARE_BYTES / (1024 * 1024)} MB limit")
                            }
                            output.write(buffer, 0, read)
                            onProgress(downloaded, expectedTotal)
                        }
                    }
                }
            }

            if (!hasValidEsp32Magic(tempFile)) {
                tempFile.delete()
                return@withContext Result.failure(
                    IOException("Downloaded file is not a valid ESP32 firmware image (missing 0xE9 header)")
                )
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            Result.success(targetFile)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        private const val BETA_RELEASE_URL =
            "https://api.github.com/repos/BruceDevices/firmware/releases/tags/betaRelease"
        private const val RELEASES_LIST_URL =
            "https://api.github.com/repos/BruceDevices/firmware/releases?per_page=15"
        private const val USER_AGENT = "BAI-Studio-Android"
        private const val MAX_FIRMWARE_BYTES = 16L * 1024L * 1024L
        private const val ESP32_IMAGE_MAGIC: Byte = 0xE9.toByte()

        private val json = com.bai.studio.domain.model.BaiJson.default

        internal fun parseLatestBetaReleaseFromObject(
            jsonString: String,
            board: BruceBoardVariant
        ): BruceReleaseInfo? {
            if (jsonString.isBlank()) return null
            val dto = json.decodeFromString<GitHubReleaseDto>(jsonString)
            return dtoToReleaseInfo(dto, board)
        }

        internal fun parseLatestBetaReleaseFromList(
            jsonString: String,
            board: BruceBoardVariant
        ): BruceReleaseInfo? {
            if (jsonString.isBlank()) return null
            val list = json.decodeFromString<List<GitHubReleaseDto>>(jsonString)
            val prioritized = list.sortedByDescending {
                it.tagName.equals("betaRelease", ignoreCase = true) || it.prerelease
            }
            for (dto in prioritized) {
                val info = dtoToReleaseInfo(dto, board)
                if (info != null) return info
            }
            return null
        }

        private fun dtoToReleaseInfo(
            dto: GitHubReleaseDto,
            board: BruceBoardVariant
        ): BruceReleaseInfo? {
            if (dto.draft) return null
            val asset = dto.assets.firstOrNull {
                it.name.equals(board.assetName, ignoreCase = true)
            } ?: return null
            if (asset.browserDownloadUrl.isBlank()) return null
            BaiHttp.validateRemoteUrl(asset.browserDownloadUrl)

            val preview = dto.body
                ?.trim()
                ?.replace("\r\n", "\n")
                ?.take(400)
                .orEmpty()

            return BruceReleaseInfo(
                tagName = dto.tagName.ifBlank { dto.name },
                name = dto.name.ifBlank { "Bruce ${dto.tagName}" },
                publishedAt = asset.updatedAt.ifBlank { dto.publishedAt },
                htmlUrl = dto.htmlUrl,
                assetName = asset.name,
                downloadUrl = asset.browserDownloadUrl,
                sizeBytes = asset.size,
                bodyPreview = preview
            )
        }

        internal fun isCachedFirmwareValid(file: File, expectedSize: Long): Boolean {
            if (!file.exists() || !file.isFile) return false
            val len = file.length()
            if (len < 1024L) return false
            if (expectedSize > 0L && len != expectedSize) return false
            return hasValidEsp32Magic(file)
        }

        internal fun hasValidEsp32Magic(file: File): Boolean {
            if (!file.exists() || file.length() < 16L) return false
            return try {
                file.inputStream().use { stream ->
                    stream.read() == (ESP32_IMAGE_MAGIC.toInt() and 0xFF)
                }
            } catch (_: Exception) {
                false
            }
        }
    }
}
