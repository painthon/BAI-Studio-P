package com.bai.studio.data.repository

import android.content.Context
import com.bai.studio.domain.model.BaiJson
import com.bai.studio.domain.model.ChallengeBrief
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persistent local repository for extracted challenge briefs and rules.
 * Stores entries in app-private storage (`saved_challenges.json`) so they remain
 * accessible offline and can be copied/pasted anytime.
 */
@Singleton
class ChallengeRepository @Inject constructor(
    @ApplicationContext context: Context
) {
    private val storageFile = File(context.filesDir, "saved_challenges.json")
    private val json = BaiJson.pretty
    private val mutex = Mutex()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _challenges = MutableStateFlow<List<ChallengeBrief>>(emptyList())
    val challenges: StateFlow<List<ChallengeBrief>> = _challenges.asStateFlow()

    init {
        ioScope.launch {
            val loaded = mutex.withLock { loadFromDisk() }
            if (loaded.isNotEmpty()) {
                _challenges.value = loaded
            }
        }
    }

    suspend fun save(brief: ChallengeBrief): ChallengeBrief = mutex.withLock {
        val now = System.currentTimeMillis()
        val updated = brief.copy(updatedAt = now)
        val current = _challenges.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.id == updated.id }
        if (existingIdx >= 0) {
            current[existingIdx] = updated
        } else {
            current.add(0, updated)
        }
        val sorted = current.sortedByDescending { it.updatedAt }
        persistToDisk(sorted)
        _challenges.value = sorted
        updated
    }

    suspend fun delete(id: String): Boolean = mutex.withLock {
        val current = _challenges.value
        val filtered = current.filterNot { it.id == id }
        if (filtered.size == current.size) return@withLock false
        persistToDisk(filtered)
        _challenges.value = filtered
        true
    }

    fun getById(id: String): ChallengeBrief? = _challenges.value.firstOrNull { it.id == id }

    private fun loadFromDisk(): List<ChallengeBrief> {
        if (!storageFile.exists()) return emptyList()
        return runCatching {
            val raw = storageFile.readText(Charsets.UTF_8)
            if (raw.isBlank()) emptyList()
            else json.decodeFromString<List<ChallengeBrief>>(raw).sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    private suspend fun persistToDisk(items: List<ChallengeBrief>) = withContext(Dispatchers.IO) {
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.writeText(json.encodeToString(items), Charsets.UTF_8)
        if (!tmp.renameTo(storageFile)) {
            storageFile.writeText(tmp.readText(Charsets.UTF_8), Charsets.UTF_8)
            tmp.delete()
        }
    }
}
