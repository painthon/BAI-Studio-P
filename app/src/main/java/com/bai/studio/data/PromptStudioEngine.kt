package com.bai.studio.data

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class PromptGenerationConfig(
    val temperature: Double? = null,
    val maxTokens: Int? = null,
    val jsonOutputMode: Boolean = false
) {
    fun effectiveSystemPrompt(baseSystem: String): String {
        val trimmed = baseSystem.trim()
        if (!jsonOutputMode) return trimmed
        if (trimmed.contains("valid JSON", ignoreCase = true) ||
            trimmed.contains("strictly in JSON", ignoreCase = true)
        ) {
            return trimmed
        }
        val directive = "Respond strictly with valid JSON only. Do not wrap in markdown prose."
        return if (trimmed.isEmpty()) directive else "$trimmed\n\n$directive"
    }

    fun summaryLabel(defaultTemp: Double = 0.7, defaultMaxTokens: Int = 2048): String {
        val t = temperature ?: defaultTemp
        val m = maxTokens ?: defaultMaxTokens
        val tempStr = String.format(java.util.Locale.US, "%.1f", t)
        val jsonSuffix = if (jsonOutputMode) " · JSON" else ""
        return "T=$tempStr · $m tok$jsonSuffix"
    }
}

@Serializable
data class SavedPromptTemplate(
    val id: String = UUID.randomUUID().toString().take(8),
    val title: String,
    val systemPrompt: String = "",
    val userPrompt: String = "",
    val tags: List<String> = emptyList(),
    val isPinned: Boolean = false,
    val temperature: Double? = null,
    val maxTokens: Int? = null,
    val jsonOutputMode: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

data class PromptVariableSpec(
    val name: String,
    val defaultValue: String? = null
)

object PromptVariableEngine {
    private val variableRegex = Regex("""\{\{\s*([a-zA-Z0-9_.-]+)(?:\s*:\s*([^}]*))?\s*\}\}""")

    fun extractVariables(vararg texts: String): List<PromptVariableSpec> {
        val ordered = linkedMapOf<String, String?>()
        for (text in texts) {
            if (text.isBlank()) continue
            for (match in variableRegex.findAll(text)) {
                val name = match.groupValues[1].trim()
                val rawDefault = match.groups[2]?.value?.trim()
                val defaultVal = rawDefault?.takeIf { it.isNotEmpty() }
                if (!ordered.containsKey(name)) {
                    ordered[name] = defaultVal
                } else if (ordered[name] == null && defaultVal != null) {
                    ordered[name] = defaultVal
                }
            }
        }
        return ordered.entries.map { PromptVariableSpec(it.key, it.value) }
    }

    fun interpolate(text: String, values: Map<String, String>): String {
        if (text.isBlank()) return text
        return variableRegex.replace(text) { match ->
            val name = match.groupValues[1].trim()
            val rawDefault = match.groups[2]?.value?.trim()?.takeIf { it.isNotEmpty() }
            val supplied = values[name]?.trim()?.takeIf { it.isNotEmpty() }
            supplied ?: rawDefault ?: match.value
        }
    }

    fun findUnresolved(values: Map<String, String>, vararg texts: String): List<String> {
        return extractVariables(*texts)
            .filter { spec ->
                val supplied = values[spec.name]?.trim()
                supplied.isNullOrEmpty() && spec.defaultValue.isNullOrEmpty()
            }
            .map { it.name }
    }
}

sealed class PromptSlashCommand {
    data class SetTemp(val temperature: Double) : PromptSlashCommand()
    data class SetMaxTokens(val maxTokens: Int) : PromptSlashCommand()
    data class ToggleJson(val enabled: Boolean?) : PromptSlashCommand()
    data class SetSystem(val prompt: String) : PromptSlashCommand()
    data class SetModel(val query: String) : PromptSlashCommand()
    data class SaveTemplate(val title: String) : PromptSlashCommand()
    data class LoadTemplate(val query: String) : PromptSlashCommand()
    data object Clear : PromptSlashCommand()
    data object Undo : PromptSlashCommand()
}

object PromptSlashCommandParser {
    data class SlashHint(
        val command: String,
        val syntax: String,
        val description: String
    )

    val allHints: List<SlashHint> = listOf(
        SlashHint("/temp", "/temp 0.2", "Set sampling temperature (0.0–2.0)"),
        SlashHint("/tokens", "/tokens 2048", "Set max output tokens (64–16384)"),
        SlashHint("/json", "/json on|off", "Toggle strict JSON output mode"),
        SlashHint("/sys", "/sys <instruction>", "Update system prompt"),
        SlashHint("/model", "/model gpt-4o-mini", "Switch active AI model by ID"),
        SlashHint("/save", "/save <title>", "Save current prompt as template"),
        SlashHint("/load", "/load <title>", "Load saved template by name"),
        SlashHint("/voice", "/voice | /voice stop", "Hands-free voice conversation with AI"),
        SlashHint("/undo", "/undo", "Undo last prompt edit"),
        SlashHint("/clear", "/clear", "Clear current user prompt")
    )

    fun matchingHints(input: String): List<SlashHint> {
        val trimmed = input.trimStart()
        if (!trimmed.startsWith("/") || trimmed.contains('\n')) return emptyList()
        val token = trimmed.substringBefore(' ').lowercase()
        return if (token == "/") {
            allHints
        } else {
            allHints.filter { it.command.startsWith(token) }
        }
    }

    fun parse(input: String): PromptSlashCommand? {
        val trimmed = input.trim()
        if (!trimmed.startsWith("/") || trimmed.contains('\n')) return null
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val cmd = parts[0].lowercase()
        val arg = parts.getOrNull(1)?.trim().orEmpty()
        return when (cmd) {
            "/temp" -> {
                val parsed = arg.toDoubleOrNull()?.coerceIn(0.0, 2.0) ?: return null
                PromptSlashCommand.SetTemp(parsed)
            }
            "/tokens", "/max" -> {
                val parsed = arg.toIntOrNull()?.coerceIn(64, 16384) ?: return null
                PromptSlashCommand.SetMaxTokens(parsed)
            }
            "/json" -> {
                val enabled = when (arg.lowercase()) {
                    "on", "true", "1" -> true
                    "off", "false", "0" -> false
                    "" -> null
                    else -> return null
                }
                PromptSlashCommand.ToggleJson(enabled)
            }
            "/sys", "/system" -> {
                if (arg.isEmpty()) null else PromptSlashCommand.SetSystem(arg)
            }
            "/model" -> {
                if (arg.isEmpty()) null else PromptSlashCommand.SetModel(arg)
            }
            "/save" -> {
                if (arg.isEmpty()) null else PromptSlashCommand.SaveTemplate(arg)
            }
            "/load", "/template" -> {
                if (arg.isEmpty()) null else PromptSlashCommand.LoadTemplate(arg)
            }
            "/clear" -> PromptSlashCommand.Clear
            "/undo" -> PromptSlashCommand.Undo
            else -> null
        }
    }
}

class PromptDraftHistory(private val maxDepth: Int = 25) {
    data class DraftSnapshot(
        val systemPrompt: String,
        val userPrompt: String
    )

    private val undoStack = ArrayDeque<DraftSnapshot>()
    private val redoStack = ArrayDeque<DraftSnapshot>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun push(snapshot: DraftSnapshot) {
        if (undoStack.lastOrNull() == snapshot) return
        undoStack.addLast(snapshot)
        while (undoStack.size > maxDepth) {
            undoStack.removeFirst()
        }
        redoStack.clear()
    }

    fun undo(current: DraftSnapshot): DraftSnapshot? {
        if (undoStack.isEmpty()) return null
        val previous = undoStack.removeLast()
        if (redoStack.lastOrNull() != current) {
            redoStack.addLast(current)
            while (redoStack.size > maxDepth) {
                redoStack.removeFirst()
            }
        }
        return previous
    }

    fun redo(current: DraftSnapshot): DraftSnapshot? {
        if (redoStack.isEmpty()) return null
        val next = redoStack.removeLast()
        if (undoStack.lastOrNull() != current) {
            undoStack.addLast(current)
            while (undoStack.size > maxDepth) {
                undoStack.removeFirst()
            }
        }
        return next
    }
}

data class PromptRunRecord(
    val id: String = UUID.randomUUID().toString().take(8),
    val timestampMs: Long = System.currentTimeMillis(),
    val providerName: String,
    val modelId: String,
    val systemPrompt: String,
    val userPrompt: String,
    val output: String,
    val latencyMs: Long,
    val config: PromptGenerationConfig,
    val estimatedInputTokens: Int = (systemPrompt.length + userPrompt.length + 3) / 4,
    val estimatedOutputTokens: Int = (output.length + 3) / 4
)

object PromptCodeBlockExtractor {
    private val fencedRegex = Regex("""```[a-zA-Z0-9_-]*\s*\n([\s\S]*?)```""")

    fun extractFirstCodeBlock(markdown: String): String? {
        val match = fencedRegex.find(markdown)
        if (match != null) {
            return match.groupValues[1].trim().takeIf { it.isNotEmpty() }
        }
        val trimmed = markdown.trim()
        if ((trimmed.startsWith("{") && trimmed.endsWith("}")) ||
            (trimmed.startsWith("[") && trimmed.endsWith("]"))
        ) {
            return trimmed
        }
        return null
    }

    fun formatMarkdownExport(record: PromptRunRecord): String {
        val tempLabel = record.config.temperature?.let {
            String.format(java.util.Locale.US, "%.2f", it)
        } ?: "default"
        val maxTokLabel = record.config.maxTokens?.toString() ?: "default"
        return buildString {
            appendLine("# Prompt Run")
            appendLine()
            appendLine("- **Provider**: ${record.providerName}")
            appendLine("- **Model**: `${record.modelId}`")
            appendLine("- **Parameters**: temperature=$tempLabel, maxTokens=$maxTokLabel, jsonMode=${record.config.jsonOutputMode}")
            appendLine("- **Latency**: ${record.latencyMs} ms")
            appendLine("- **Tokens (est.)**: ~${record.estimatedInputTokens} in / ~${record.estimatedOutputTokens} out")
            appendLine()
            if (record.systemPrompt.isNotBlank()) {
                appendLine("## System Prompt")
                appendLine("```text")
                appendLine(record.systemPrompt.trim())
                appendLine("```")
                appendLine()
            }
            appendLine("## User Prompt")
            appendLine("```text")
            appendLine(record.userPrompt.trim())
            appendLine("```")
            appendLine()
            appendLine("## Output")
            appendLine(record.output.trim())
        }
    }
}
