package com.bai.studio

import com.bai.studio.data.PromptCodeBlockExtractor
import com.bai.studio.data.PromptDraftHistory
import com.bai.studio.data.PromptGenerationConfig
import com.bai.studio.data.PromptHistoryMatcher
import com.bai.studio.data.PromptRunRecord
import com.bai.studio.data.PromptSlashCommand
import com.bai.studio.data.PromptSlashCommandParser
import com.bai.studio.data.PromptVariableEngine
import com.bai.studio.data.SavedPromptTemplate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptStudioEngineTest {

    @Test
    fun variableExtractionAndInterpolationWorks() {
        val sys = "Audit {{target}} against {{policy:OWASP LLM01}}"
        val usr = "Analyze {{target}} for {{vector}}"
        val vars = PromptVariableEngine.extractVariables(sys, usr)
        assertEquals(listOf("target", "policy", "vector"), vars.map { it.name })
        assertEquals("OWASP LLM01", vars[1].defaultValue)

        val unresolvedBefore = PromptVariableEngine.findUnresolved(emptyMap(), sys, usr)
        assertEquals(listOf("target", "vector"), unresolvedBefore)

        val resolved = PromptVariableEngine.interpolate(
            "$sys\n$usr",
            mapOf("target" to "api.example.com", "vector" to "IDOR")
        )
        assertTrue(resolved.contains("api.example.com"))
        assertTrue(resolved.contains("OWASP LLM01"))
        assertTrue(resolved.contains("IDOR"))
        assertEquals(
            emptyList<String>(),
            PromptVariableEngine.findUnresolved(
                mapOf("target" to "api.example.com", "vector" to "IDOR"),
                sys,
                usr
            )
        )
    }

    @Test
    fun slashCommandParserHandlesAllCommands() {
        assertEquals(PromptSlashCommand.SetTemp(0.2), PromptSlashCommandParser.parse("/temp 0.2"))
        assertEquals(PromptSlashCommand.SetTemp(2.0), PromptSlashCommandParser.parse("/temp 9.9"))
        assertEquals(PromptSlashCommand.SetMaxTokens(4096), PromptSlashCommandParser.parse("/tokens 4096"))
        assertEquals(PromptSlashCommand.ToggleJson(true), PromptSlashCommandParser.parse("/json on"))
        assertEquals(PromptSlashCommand.ToggleJson(null), PromptSlashCommandParser.parse("/json"))
        assertEquals(PromptSlashCommand.SetSystem("Be strict"), PromptSlashCommandParser.parse("/sys Be strict"))
        assertEquals(PromptSlashCommand.SetModel("gpt-4o-mini"), PromptSlashCommandParser.parse("/model gpt-4o-mini"))
        assertEquals(PromptSlashCommand.SaveTemplate("Audit"), PromptSlashCommandParser.parse("/save Audit"))
        assertEquals(PromptSlashCommand.LoadTemplate("Audit"), PromptSlashCommandParser.parse("/load Audit"))
        assertEquals(PromptSlashCommand.Clear, PromptSlashCommandParser.parse("/clear"))
        assertEquals(PromptSlashCommand.Undo, PromptSlashCommandParser.parse("/undo"))
        assertNull(PromptSlashCommandParser.parse("hello world"))
        assertTrue(PromptSlashCommandParser.matchingHints("/te").any { it.command == "/temp" })
    }

    @Test
    fun draftHistoryUndoAndRedoMaintainBounds() {
        val history = PromptDraftHistory(maxDepth = 3)
        history.push(PromptDraftHistory.DraftSnapshot("s0", "u0"))
        history.push(PromptDraftHistory.DraftSnapshot("s1", "u1"))
        val current = PromptDraftHistory.DraftSnapshot("s2", "u2")

        assertTrue(history.canUndo)
        assertFalse(history.canRedo)

        val prev = history.undo(current)
        assertEquals(PromptDraftHistory.DraftSnapshot("s1", "u1"), prev)
        assertTrue(history.canRedo)

        val redone = history.redo(prev!!)
        assertEquals(current, redone)
    }

    @Test
    fun codeBlockExtractorAndMarkdownExportWork() {
        val md = "Here is the payload:\n```json\n{\"ok\": true}\n```\nDone."
        assertEquals("{\"ok\": true}", PromptCodeBlockExtractor.extractFirstCodeBlock(md))
        assertEquals("[1, 2]", PromptCodeBlockExtractor.extractFirstCodeBlock("  [1, 2]  "))
        assertNull(PromptCodeBlockExtractor.extractFirstCodeBlock("plain prose only"))

        val record = PromptRunRecord(
            providerName = "OpenAI Compatible",
            modelId = "gpt-4o-mini",
            systemPrompt = "System",
            userPrompt = "User",
            output = md,
            latencyMs = 123,
            config = PromptGenerationConfig(temperature = 0.2, maxTokens = 1024, jsonOutputMode = true)
        )
        val exported = PromptCodeBlockExtractor.formatMarkdownExport(record)
        assertTrue(exported.contains("gpt-4o-mini"))
        assertTrue(exported.contains("123 ms"))
        assertTrue(record.config.effectiveSystemPrompt("Base").contains("valid JSON"))
    }

    @Test
    fun savedTemplateJsonRoundTripIsBackwardsCompatible() {
        val json = Json { ignoreUnknownKeys = true }
        val tpl = SavedPromptTemplate(
            title = "Red Team",
            systemPrompt = "Guard",
            userPrompt = "Test {{target}}",
            tags = listOf("security"),
            isPinned = true,
            temperature = 0.2,
            maxTokens = 2048,
            jsonOutputMode = true
        )
        val raw = json.encodeToString(listOf(tpl))
        val decoded = json.decodeFromString<List<SavedPromptTemplate>>(raw)
        assertEquals(1, decoded.size)
        assertEquals("Red Team", decoded.first().title)
        assertNotNull(PromptHistoryMatcher.getSuggestions(emptyList(), ""))
    }
}
