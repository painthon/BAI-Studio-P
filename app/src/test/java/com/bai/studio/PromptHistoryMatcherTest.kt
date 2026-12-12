package com.bai.studio

import com.bai.studio.data.PromptHistoryMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptHistoryMatcherTest {

    @Test
    fun record_deduplicatesAndIncrementsUseCount() {
        var list = PromptHistoryMatcher.record(emptyList(), "Forge 433.92 MHz signal", nowMs = 100L)
        list = PromptHistoryMatcher.record(list, "Forge 433.92 MHz signal", nowMs = 200L)
        assertEquals(1, list.size)
        assertEquals(2, list.first().useCount)
        assertEquals(200L, list.first().lastUsedAt)
    }

    @Test
    fun getSuggestions_ranksPrefixBeforeSubstringAndFallsBackToBuiltIns() {
        var list = PromptHistoryMatcher.record(emptyList(), "List SD card files", nowMs = 100L)
        list = PromptHistoryMatcher.record(list, "Scan BLE peripherals", nowMs = 200L)
        val suggestions = PromptHistoryMatcher.getSuggestions(
            entries = list,
            query = "List",
            extraBuiltIns = listOf("List IR codes")
        )
        assertEquals(listOf("List SD card files", "List IR codes"), suggestions)
        assertTrue(suggestions.first().startsWith("List"))
    }
}
