package com.bai.studio.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import com.bai.studio.domain.model.BaiJson
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
enum class PromptCategory {
    USER_PROMPT,
    SYSTEM_PROMPT
}

@Serializable
data class PromptHistoryEntry(
    val text: String,
    val lastUsedAt: Long = System.currentTimeMillis(),
    val useCount: Int = 1
)

@Serializable
data class PromptHistorySnapshot(
    val buckets: Map<PromptCategory, List<PromptHistoryEntry>> = emptyMap(),
    val templates: List<SavedPromptTemplate> = emptyList()
)

object PromptHistoryMatcher {

    fun record(
        entries: List<PromptHistoryEntry>,
        value: String,
        nowMs: Long = System.currentTimeMillis(),
        maxEntries: Int = 50
    ): List<PromptHistoryEntry> {
        val trimmed = value.trim()
        if (trimmed.length < 2) return entries

        val existingIdx = entries.indexOfFirst { it.text == trimmed }
        val updated = if (existingIdx >= 0) {
            val existing = entries[existingIdx]
            entries.toMutableList().apply {
                this[existingIdx] = existing.copy(
                    lastUsedAt = nowMs,
                    useCount = existing.useCount + 1
                )
            }
        } else {
            listOf(PromptHistoryEntry(text = trimmed, lastUsedAt = nowMs, useCount = 1)) + entries
        }

        return updated.sortedByDescending { it.lastUsedAt }.take(maxEntries)
    }

    fun getSuggestions(
        entries: List<PromptHistoryEntry>,
        query: String,
        extraBuiltIns: List<String> = emptyList(),
        limit: Int = 6
    ): List<String> {
        val q = query.trim()
        val rankedHistory = if (q.isEmpty()) {
            entries.sortedByDescending { it.lastUsedAt }.map { it.text }
        } else {
            val prefix = mutableListOf<PromptHistoryEntry>()
            val sub = mutableListOf<PromptHistoryEntry>()
            for (entry in entries) {
                if (entry.text.equals(q, ignoreCase = true)) continue
                when {
                    entry.text.startsWith(q, ignoreCase = true) -> prefix.add(entry)
                    entry.text.contains(q, ignoreCase = true) -> sub.add(entry)
                }
            }
            val cmp = compareByDescending<PromptHistoryEntry> { it.useCount }
                .thenByDescending { it.lastUsedAt }
            (prefix.sortedWith(cmp) + sub.sortedWith(cmp)).map { it.text }
        }

        if (rankedHistory.size >= limit || extraBuiltIns.isEmpty()) {
            return rankedHistory.take(limit)
        }

        val seen = rankedHistory.map { it.lowercase() }.toMutableSet()
        val combined = rankedHistory.toMutableList()
        val matchingBuiltIns = if (q.isEmpty()) {
            extraBuiltIns
        } else {
            extraBuiltIns.filter { !it.equals(q, ignoreCase = true) && it.contains(q, ignoreCase = true) }
        }
        for (item in matchingBuiltIns) {
            if (combined.size >= limit) break
            if (seen.add(item.lowercase())) combined.add(item)
        }
        return combined
    }
}

@Singleton
class PromptHistoryManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val ioMutex = Mutex()
    private val json = BaiJson.pretty
    private val historyFile: File
        get() = File(File(context.filesDir, "history").apply { mkdirs() }, "prompt_history.json")

    private val _history = MutableStateFlow<Map<PromptCategory, List<PromptHistoryEntry>>>(emptyMap())
    val history: StateFlow<Map<PromptCategory, List<PromptHistoryEntry>>> = _history.asStateFlow()

    private val _templates = MutableStateFlow<List<SavedPromptTemplate>>(emptyList())
    val templates: StateFlow<List<SavedPromptTemplate>> = _templates.asStateFlow()

    init {
        scope.launch {
            loadFromDisk()
        }
    }

    private suspend fun loadFromDisk() {
        ioMutex.withLock {
            runCatching {
                if (historyFile.exists()) {
                    val snapshot = json.decodeFromString<PromptHistorySnapshot>(historyFile.readText())
                    _history.value = snapshot.buckets
                    _templates.value = sortTemplates(snapshot.templates)
                }
            }
        }
    }

    private fun persistToDisk(
        buckets: Map<PromptCategory, List<PromptHistoryEntry>> = _history.value,
        templates: List<SavedPromptTemplate> = _templates.value
    ) {
        scope.launch {
            ioMutex.withLock {
                runCatching {
                    val target = historyFile
                    val tmp = File(target.parentFile, "${target.name}.tmp")
                    tmp.writeText(
                        json.encodeToString(PromptHistorySnapshot(buckets = buckets, templates = templates))
                    )
                    if (!tmp.renameTo(target)) {
                        target.writeText(tmp.readText())
                        tmp.delete()
                    }
                }
            }
        }
    }

    private fun sortTemplates(list: List<SavedPromptTemplate>): List<SavedPromptTemplate> {
        return list.sortedWith(
            compareByDescending<SavedPromptTemplate> { it.isPinned }
                .thenByDescending { it.updatedAt }
        )
    }

    fun recordEntry(category: PromptCategory, value: String) {
        val trimmed = value.trim()
        if (trimmed.length < 2) return
        _history.update { current ->
            val updatedList = PromptHistoryMatcher.record(current[category].orEmpty(), trimmed)
            val next = current.toMutableMap().apply { put(category, updatedList) }
            persistToDisk(buckets = next)
            next
        }
    }

    fun removeEntry(category: PromptCategory, value: String) {
        _history.update { current ->
            val updatedList = current[category].orEmpty().filterNot { it.text == value }
            val next = current.toMutableMap().apply { put(category, updatedList) }
            persistToDisk(buckets = next)
            next
        }
    }

    fun seedDefaultTemplatesIfEmpty(defaults: List<SavedPromptTemplate>) {
        if (defaults.isEmpty()) return
        _templates.update { current ->
            if (current.isNotEmpty()) return@update current
            val sorted = sortTemplates(defaults)
            persistToDisk(templates = sorted)
            sorted
        }
    }

    fun saveTemplate(
        title: String,
        systemPrompt: String,
        userPrompt: String,
        tags: List<String> = emptyList(),
        config: PromptGenerationConfig = PromptGenerationConfig(),
        existingId: String? = null
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return
        val now = System.currentTimeMillis()
        _templates.update { current ->
            val matchIdx = current.indexOfFirst {
                (existingId != null && it.id == existingId) ||
                    it.title.equals(cleanTitle, ignoreCase = true)
            }
            val updated = if (matchIdx >= 0) {
                val existing = current[matchIdx]
                current.toMutableList().apply {
                    this[matchIdx] = existing.copy(
                        title = cleanTitle,
                        systemPrompt = systemPrompt.trim(),
                        userPrompt = userPrompt.trim(),
                        tags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                        temperature = config.temperature,
                        maxTokens = config.maxTokens,
                        jsonOutputMode = config.jsonOutputMode,
                        updatedAt = now
                    )
                }
            } else {
                listOf(
                    SavedPromptTemplate(
                        id = UUID.randomUUID().toString().take(8),
                        title = cleanTitle,
                        systemPrompt = systemPrompt.trim(),
                        userPrompt = userPrompt.trim(),
                        tags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                        temperature = config.temperature,
                        maxTokens = config.maxTokens,
                        jsonOutputMode = config.jsonOutputMode,
                        updatedAt = now
                    )
                ) + current
            }
            val sorted = sortTemplates(updated)
            persistToDisk(templates = sorted)
            sorted
        }
    }

    fun togglePinTemplate(id: String) {
        _templates.update { current ->
            val updated = current.map {
                if (it.id == id) it.copy(isPinned = !it.isPinned) else it
            }
            val sorted = sortTemplates(updated)
            persistToDisk(templates = sorted)
            sorted
        }
    }

    fun deleteTemplate(id: String) {
        _templates.update { current ->
            val updated = current.filterNot { it.id == id }
            persistToDisk(templates = updated)
            updated
        }
    }

    fun exportTemplatesJson(): String = json.encodeToString(_templates.value)

    fun importTemplatesJson(rawJson: String): Int {
        val imported = runCatching {
            json.decodeFromString<List<SavedPromptTemplate>>(rawJson.trim())
        }.getOrNull() ?: return 0
        if (imported.isEmpty()) return 0
        var addedCount = 0
        _templates.update { current ->
            val map = current.associateBy { it.title.lowercase() }.toMutableMap()
            for (tpl in imported) {
                if (tpl.title.isBlank()) continue
                val key = tpl.title.trim().lowercase()
                if (!map.containsKey(key)) addedCount++
                map[key] = tpl.copy(
                    id = tpl.id.ifBlank { UUID.randomUUID().toString().take(8) },
                    title = tpl.title.trim()
                )
            }
            val sorted = sortTemplates(map.values.toList())
            persistToDisk(templates = sorted)
            sorted
        }
        return addedCount
    }
}
