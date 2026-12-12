package com.bai.studio.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class MindMapNode(
    val id: String = UUID.randomUUID().toString().take(8),
    val label: String,
    val note: String = "",
    val collapsed: Boolean = false,
    val children: List<MindMapNode> = emptyList()
)

@Serializable
data class MindMapDocument(
    val id: String = UUID.randomUUID().toString().take(8),
    val title: String,
    val topic: TacticalTopic = TacticalTopic.SUBGHZ,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val root: MindMapNode
)

/**
 * Bidirectional MindMap <-> Indented Markdown Outline codec.
 */
object MindMapOutlineCodec {

    fun toMarkdownOutline(root: MindMapNode): String = buildString {
        fun walk(node: MindMapNode, depth: Int) {
            val indent = "  ".repeat(depth)
            append(indent).append("- ").append(node.label)
            if (node.note.isNotBlank()) {
                append(" :: ").append(node.note.replace("\n", " "))
            }
            appendLine()
            node.children.forEach { walk(it, depth + 1) }
        }
        walk(root, 0)
    }.trimEnd()

    fun fromMarkdownOutline(raw: String, fallbackTitle: String = "Central Idea"): MindMapNode {
        val lines = raw.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return MindMapNode(label = fallbackTitle)

        data class ParsedLine(val depth: Int, val label: String, val note: String)

        val parsed = lines.mapNotNull { line ->
            val trimmedStart = line.trimStart()
            val leadingSpaces = line.length - trimmedStart.length
            val depth = leadingSpaces / 2
            val cleaned = trimmedStart
                .removePrefix("- ")
                .removePrefix("* ")
                .trim()
            if (cleaned.isEmpty()) return@mapNotNull null
            val parts = cleaned.split("::", limit = 2)
            val label = parts[0].trim()
            val note = parts.getOrNull(1)?.trim().orEmpty()
            ParsedLine(depth, label, note)
        }
        if (parsed.isEmpty()) return MindMapNode(label = fallbackTitle)

        data class MutableNode(
            val id: String = UUID.randomUUID().toString().take(8),
            val label: String,
            val note: String,
            val depth: Int,
            val children: MutableList<MutableNode> = mutableListOf()
        ) {
            fun toImmutable(): MindMapNode = MindMapNode(
                id = id,
                label = label,
                note = note,
                children = children.map { it.toImmutable() }
            )
        }

        val rootParsed = parsed.first()
        val root = MutableNode(label = rootParsed.label, note = rootParsed.note, depth = 0)
        val stack = mutableListOf(root)

        parsed.drop(1).forEach { item ->
            val node = MutableNode(label = item.label, note = item.note, depth = item.depth)
            while (stack.size > 1 && stack.last().depth >= item.depth) {
                stack.removeAt(stack.lastIndex)
            }
            stack.last().children.add(node)
            stack.add(node)
        }
        return root.toImmutable()
    }
}

@Singleton
class MindMapManagerStore internal constructor(
    @param:ApplicationContext private val context: Context,
    private val prefsOverride: SharedPreferences? = null
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(context, null)

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val masterKey: MasterKey by lazy {
        try {
            MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .setRequestStrongBoxBacked(true)
                .build()
        } catch (_: Exception) {
            MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
        }
    }

    private val prefs: SharedPreferences by lazy {
        prefsOverride ?: run {
            runCatching { context.deleteSharedPreferences("bai_mindmap_store_fallback") }
            createEncryptedPrefs(allowRecovery = true)
        }
    }

    private fun createEncryptedPrefs(allowRecovery: Boolean): SharedPreferences {
        return try {
            EncryptedSharedPreferences.create(
                context,
                "bai_mindmap_store",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            if (allowRecovery) {
                context.deleteSharedPreferences("bai_mindmap_store")
                createEncryptedPrefs(allowRecovery = false)
            } else {
                throw IllegalStateException("EncryptedSharedPreferences unavailable; refusing plaintext fallback", e)
            }
        }
    }

    private val _documents = MutableStateFlow(loadDocs())
    val documents: StateFlow<List<MindMapDocument>> = _documents.asStateFlow()

    private fun loadDocs(): List<MindMapDocument> {
        val raw = prefs.getString("docs_json", null)
        if (!raw.isNullOrBlank()) {
            val decoded = runCatching { json.decodeFromString<List<MindMapDocument>>(raw) }.getOrNull()
            if (!decoded.isNullOrEmpty()) return decoded
        }
        val seeded = defaultSeedDocuments()
        // Do not call saveDocs() here because _documents is still initializing.
        runCatching {
            prefs.edit().putString("docs_json", json.encodeToString(seeded)).apply()
        }
        return seeded
    }

    private fun saveDocs(list: List<MindMapDocument>) {
        _documents.value = list
        runCatching {
            prefs.edit().putString("docs_json", json.encodeToString(list)).apply()
        }
    }

    fun upsertDocument(doc: MindMapDocument) {
        val updated = doc.copy(updatedAtMs = System.currentTimeMillis())
        val current = _documents.value.toMutableList()
        val idx = current.indexOfFirst { it.id == updated.id }
        if (idx >= 0) current[idx] = updated else current.add(0, updated)
        saveDocs(current)
    }

    fun deleteDocument(id: String) {
        val next = _documents.value.filterNot { it.id == id }
        saveDocs(if (next.isEmpty()) defaultSeedDocuments() else next)
    }

    fun createNew(title: String, topic: TacticalTopic): MindMapDocument {
        val doc = MindMapDocument(
            title = title.ifBlank { "Untitled ${topic.shortLabel} Map" },
            topic = topic,
            root = MindMapNode(
                label = title.ifBlank { topic.title },
                children = listOf(
                    MindMapNode(label = "Recon & Baseline"),
                    MindMapNode(label = "Execution / Capture"),
                    MindMapNode(label = "Hardening & Notes")
                )
            )
        )
        upsertDocument(doc)
        return doc
    }

    private fun defaultSeedDocuments(): List<MindMapDocument> = listOf(
        MindMapDocument(
            id = "seed_subghz",
            title = "Sub-GHz Signal Triage Tree",
            topic = TacticalTopic.SUBGHZ,
            root = MindMapNode(
                label = "Sub-GHz Triage (CC1101)",
                note = "300-928 MHz",
                children = listOf(
                    MindMapNode(
                        label = "Identify Band & Antenna",
                        note = "315 / 433.92 / 868.35 / 915 MHz",
                        children = listOf(
                            MindMapNode(label = "Check SMA antenna seating"),
                            MindMapNode(label = "Verify ASK/OOK vs 2-FSK")
                        )
                    ),
                    MindMapNode(
                        label = "Capture & Compare 2 Presses",
                        children = listOf(
                            MindMapNode(label = "Identical timings -> Fixed Code (Princeton/EV1527)"),
                            MindMapNode(label = "Rotating payload -> Rolling Code (KeeLoq)")
                        )
                    ),
                    MindMapNode(
                        label = "Analyze in Oracle & Arsenal",
                        note = "Demodulate & Trim RAW .sub"
                    )
                )
            )
        ),
        MindMapDocument(
            id = "seed_wifi",
            title = "Wi-Fi & Evil Portal Field Plan",
            topic = TacticalTopic.WIFI,
            root = MindMapNode(
                label = "Wi-Fi Field Workflow",
                note = "Authorized lab scope only",
                children = listOf(
                    MindMapNode(label = "AP Recon (Wireless Ops)", note = "Bruce wifi scan / Marauder fallback"),
                    MindMapNode(label = "Check PMF (802.11w)", note = "WPA3 blocks unauthenticated deauth"),
                    MindMapNode(label = "Evil Portal (/sdcard/portals/)", note = "Test only against owned client")
                )
            )
        )
    )
}
