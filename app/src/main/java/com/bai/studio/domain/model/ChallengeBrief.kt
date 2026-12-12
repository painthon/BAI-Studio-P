package com.bai.studio.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Structured brief extracted from a competition/CTF webpage or pasted challenge text.
 */
@Serializable
data class ChallengeBrief(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    @SerialName("source_url")
    val sourceUrl: String? = null,
    @SerialName("raw_source_text")
    val rawSourceText: String,
    val summary: String = "",
    val rules: List<String> = emptyList(),
    @SerialName("scoring_and_info")
    val scoringAndInfo: String = "",
    @SerialName("links_and_hints")
    val linksAndHints: List<String> = emptyList(),
    val notes: String = "",
    @SerialName("created_at")
    val createdAt: Long = System.currentTimeMillis(),
    @SerialName("updated_at")
    val updatedAt: Long = System.currentTimeMillis()
) {
    /**
     * Format the entire challenge brief as clean copy-pasteable text.
     */
    fun toCopyableText(): String = buildString {
        appendLine("=== $title ===")
        sourceUrl?.takeIf { it.isNotBlank() }?.let { appendLine("Source: $it") }
        appendLine()
        if (summary.isNotBlank()) {
            appendLine("## Challenge Info")
            appendLine(summary.trim())
            appendLine()
        }
        if (rules.isNotEmpty()) {
            appendLine("## Rules")
            rules.forEachIndexed { index, rule ->
                appendLine("${index + 1}. $rule")
            }
            appendLine()
        }
        if (scoringAndInfo.isNotBlank()) {
            appendLine("## Scoring / Details")
            appendLine(scoringAndInfo.trim())
            appendLine()
        }
        if (linksAndHints.isNotEmpty()) {
            appendLine("## Links & Hints")
            linksAndHints.forEach { item ->
                appendLine("- $item")
            }
            appendLine()
        }
        if (notes.isNotBlank()) {
            appendLine("## Notes")
            appendLine(notes.trim())
        }
    }.trim()
}
