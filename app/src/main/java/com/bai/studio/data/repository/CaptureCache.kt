package com.bai.studio.data.repository

import com.bai.studio.domain.model.FileEntry
import com.bai.studio.security.SecurityUtils
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bounded LRU cache for device capture/payload text content keyed by normalized path,
 * byte size, and optional modification timestamp.
 * Avoids redundant BLE/Wi-Fi file reads across Signal Arsenal, Spectral Oracle, and Alchemy Lab.
 */
@Singleton
class CaptureCache @Inject constructor() {

    private data class CachedEntry(
        val content: String,
        val size: Long,
        val modifiedTimestamp: Long?
    )

    private val lock = Any()
    private val cache = object : LinkedHashMap<String, CachedEntry>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntry>?): Boolean {
            if (size > MAX_ENTRIES && eldest != null) {
                totalChars = (totalChars - eldest.value.content.length).coerceAtLeast(0L)
                return true
            }
            return false
        }
    }
    private var totalChars = 0L

    fun get(
        path: String,
        expectedSize: Long? = null,
        expectedModifiedTimestamp: Long? = null
    ): String? {
        val normalized = normalizeKey(path)
        synchronized(lock) {
            val entry = cache[normalized] ?: return null
            if (expectedSize != null && expectedSize > 0L && entry.size > 0L && entry.size != expectedSize) {
                removeLocked(normalized)
                return null
            }
            if (expectedModifiedTimestamp != null && entry.modifiedTimestamp != null &&
                entry.modifiedTimestamp != expectedModifiedTimestamp
            ) {
                removeLocked(normalized)
                return null
            }
            return entry.content
        }
    }

    fun put(
        path: String,
        content: String,
        size: Long = content.length.toLong(),
        modifiedTimestamp: Long? = null
    ) {
        if (content.length > MAX_SINGLE_FILE_CHARS) return
        val normalized = normalizeKey(path)
        synchronized(lock) {
            removeLocked(normalized)
            val entry = CachedEntry(content = content, size = size, modifiedTimestamp = modifiedTimestamp)
            cache[normalized] = entry
            totalChars += content.length

            while (totalChars > MAX_TOTAL_CHARS && cache.isNotEmpty()) {
                val eldestKey = cache.entries.first().key
                removeLocked(eldestKey)
            }
        }
    }

    fun invalidate(path: String) {
        val normalized = normalizeKey(path)
        val prefix = if (normalized.endsWith("/")) normalized else "$normalized/"
        synchronized(lock) {
            val keysToRemove = cache.keys.filter { it == normalized || it.startsWith(prefix) }
            keysToRemove.forEach { removeLocked(it) }
        }
    }

    fun clear() {
        synchronized(lock) {
            cache.clear()
            totalChars = 0L
        }
    }

    /**
     * Load file contents for [entries] with cache lookup and bounded concurrency.
     */
    suspend fun readBatch(
        entries: List<FileEntry>,
        maxConcurrency: Int,
        loader: suspend (FileEntry) -> Result<String>
    ): Map<String, Result<String>> {
        if (entries.isEmpty()) return emptyMap()
        val results = linkedMapOf<String, Result<String>>()
        val missing = mutableListOf<FileEntry>()

        for (entry in entries) {
            val cached = get(
                path = entry.path,
                expectedSize = entry.size,
                expectedModifiedTimestamp = entry.modifiedTimestamp
            )
            if (cached != null) {
                results[entry.path] = Result.success(cached)
            } else {
                missing.add(entry)
            }
        }

        if (missing.isEmpty()) return results

        val semaphore = Semaphore(maxConcurrency.coerceIn(1, 8))
        val fetched = coroutineScope {
            missing.map { entry ->
                async {
                    semaphore.withPermit {
                        val loaded = loader(entry)
                        if (loaded.isSuccess) {
                            put(
                                path = entry.path,
                                content = loaded.getOrThrow(),
                                size = entry.size,
                                modifiedTimestamp = entry.modifiedTimestamp
                            )
                        }
                        entry.path to loaded
                    }
                }
            }.awaitAll()
        }

        for ((path, result) in fetched) {
            results[path] = result
        }
        return results
    }

    private fun removeLocked(key: String) {
        val removed = cache.remove(key) ?: return
        totalChars = (totalChars - removed.content.length).coerceAtLeast(0L)
    }

    private fun normalizeKey(path: String): String =
        SecurityUtils.normalizeDevicePath(path)

    companion object {
        private const val MAX_ENTRIES = 128
        private const val MAX_SINGLE_FILE_CHARS = 512 * 1024
        private const val MAX_TOTAL_CHARS = 4L * 1024 * 1024
    }
}
