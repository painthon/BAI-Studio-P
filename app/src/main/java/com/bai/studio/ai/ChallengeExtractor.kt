package com.bai.studio.ai

import com.bai.studio.domain.model.BaiHttp
import com.bai.studio.domain.model.BaiJson
import com.bai.studio.domain.model.ChallengeBrief
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetches webpages or parses pasted text to extract challenge descriptions, rules,
 * scoring/metadata, and links into a persistent [ChallengeBrief].
 * Uses active AI provider when available and falls back to deterministic offline parsing.
 */
@Singleton
class ChallengeExtractor @Inject constructor(
    private val aiProviderRepository: AIProviderRepository
) {
    private val json = BaiJson.default

    @Serializable
    private data class AiChallengePayload(
        val title: String = "",
        val summary: String = "",
        val rules: List<String> = emptyList(),
        @SerialName("scoring_and_info")
        val scoringAndInfo: String = "",
        @SerialName("links_and_hints")
        val linksAndHints: List<String> = emptyList()
    )

    data class ParsedWebPage(
        val title: String?,
        val text: String,
        val extractedLinks: List<String>
    )

    suspend fun fetchAndExtractFromUrl(url: String): Result<ChallengeBrief> {
        val trimmedUrl = url.trim()
        val uri = try {
            BaiHttp.validateRemoteUrl(trimmedUrl)
        } catch (e: Exception) {
            return Result.failure(e)
        }

        val fetched = withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(uri.toURL())
                    .header("User-Agent", "BAI-Studio/1.0 (Android)")
                    .header("Accept", "text/html,application/xhtml+xml,text/plain,application/json;q=0.9,*/*;q=0.5")
                    .get()
                    .build()

                BaiHttp.client(connectTimeoutSec = 15, readTimeoutSec = 25).newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}: ${response.message}")
                    }
                    val body = response.body ?: throw IOException("Empty response body")
                    val bytes = BaiHttp.readBoundedBytes(body, MAX_PAGE_BYTES)
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    val raw = String(bytes, Charsets.UTF_8)
                    val isHtml = contentType.contains("html") ||
                        raw.trimStart().startsWith("<!doctype", ignoreCase = true) ||
                        raw.trimStart().startsWith("<html", ignoreCase = true)
                    if (isHtml) {
                        htmlToReadableText(raw)
                    } else {
                        ParsedWebPage(
                            title = uri.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() },
                            text = raw.trim(),
                            extractedLinks = extractUrlsFromText(raw)
                        )
                    }
                }
            }
        }

        val page = fetched.getOrElse { return Result.failure(it) }
        if (page.text.isBlank()) {
            return Result.failure(IOException("Webpage returned no readable text"))
        }

        val brief = extractWithOptionalAi(
            rawText = page.text,
            sourceUrl = trimmedUrl,
            titleHint = page.title,
            extraLinks = page.extractedLinks
        )
        return Result.success(brief)
    }

    suspend fun extractFromText(rawText: String, titleHint: String? = null): Result<ChallengeBrief> {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Challenge text cannot be empty"))
        }
        val brief = extractWithOptionalAi(
            rawText = cleaned,
            sourceUrl = null,
            titleHint = titleHint?.trim()?.takeIf { it.isNotEmpty() },
            extraLinks = extractUrlsFromText(cleaned)
        )
        return Result.success(brief)
    }

    private suspend fun extractWithOptionalAi(
        rawText: String,
        sourceUrl: String?,
        titleHint: String?,
        extraLinks: List<String>
    ): ChallengeBrief {
        val deterministic = extractDeterministic(rawText, sourceUrl, titleHint, extraLinks)
        val clipped = rawText.take(MAX_AI_INPUT_CHARS)
        val prompt = """
            Extract structured challenge details from the following text.
            Return ONLY valid JSON with these keys:
            {
              "title": "short challenge title",
              "summary": "concise summary of the challenge objective and key context",
              "rules": ["rule 1", "rule 2"],
              "scoring_and_info": "scoring, prizes, deadlines, format, target info",
              "links_and_hints": ["https://...", "important hint or endpoint"]
            }
            Only include facts explicitly present in the text. Do not invent rules or URLs.

            TEXT:
            $clipped
        """.trimIndent()

        val aiResult = runCatching {
            aiProviderRepository.generateText(
                prompt = prompt,
                systemPrompt = "You extract structured challenge briefs and rules strictly from provided text as JSON."
            )
        }.getOrNull()

        val aiRaw = aiResult?.getOrNull()?.trim()
        if (aiRaw.isNullOrBlank()) return deterministic

        val parsed = parseAiJson(aiRaw) ?: return deterministic
        val mergedLinks = (parsed.linksAndHints + deterministic.linksAndHints)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        return deterministic.copy(
            title = parsed.title.trim().ifEmpty { deterministic.title },
            summary = parsed.summary.trim().ifEmpty { deterministic.summary },
            rules = parsed.rules.map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { deterministic.rules },
            scoringAndInfo = parsed.scoringAndInfo.trim().ifEmpty { deterministic.scoringAndInfo },
            linksAndHints = mergedLinks
        )
    }

    private fun parseAiJson(raw: String): AiChallengePayload? {
        val unwrapped = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = unwrapped.indexOf('{')
        val end = unwrapped.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val jsonSlice = unwrapped.substring(start, end + 1)
        return runCatching { json.decodeFromString<AiChallengePayload>(jsonSlice) }.getOrNull()
    }

    companion object {
        private const val MAX_PAGE_BYTES = 2 * 1024 * 1024
        private const val MAX_AI_INPUT_CHARS = 12_000

        private val TITLE_REGEX = Regex("(?is)<title[^>]*>(.*?)</title>")
        private val COMMENT_REGEX = Regex("(?is)<!--.*?-->")
        private val STRIP_BLOCK_REGEX = Regex("(?is)<(script|style|noscript|svg|head)[^>]*>.*?</\\1>")
        private val LINK_REGEX = Regex("(?is)<a\\s+[^>]*href\\s*=\\s*[\"']([^\"'#][^\"']*)[\"'][^>]*>(.*?)</a>")
        private val LIST_ITEM_OPEN_REGEX = Regex("(?is)<li[^>]*>")
        private val BLOCK_BREAK_REGEX = Regex("(?is)</?(p|div|section|article|header|footer|h[1-6]|tr|ul|ol|blockquote|pre|br\\s*/?)[^>]*>")
        private val ALL_TAGS_REGEX = Regex("(?is)<[^>]+>")
        private val URL_REGEX = Regex("https?://[^\\s<>\"'\\)\\]]+")
        private val NUMERIC_ENTITY_REGEX = Regex("&#(x?[0-9a-fA-F]+);")

        private val RULE_HEADINGS = setOf("rules", "rule", "requirements", "constraints", "scope", "eligibility", "prohibited", "terms", "guidelines")
        private val SCORING_HEADINGS = setOf("scoring", "points", "prizes", "rewards", "deadline", "schedule", "timeline", "format", "submission")
        private val HINT_HEADINGS = setOf("hints", "hint", "links", "resources", "references", "endpoints", "attachments", "files")
        private val SUMMARY_HEADINGS = setOf("description", "overview", "challenge", "objective", "about", "summary", "prompt", "task")

        fun htmlToReadableText(html: String): ParsedWebPage {
            val title = TITLE_REGEX.find(html)?.groupValues?.get(1)
                ?.let { decodeHtmlEntities(it).trim() }
                ?.takeIf { it.isNotEmpty() }

            val extractedLinks = mutableListOf<String>()
            var body = html
                .replace(COMMENT_REGEX, " ")
                .replace(STRIP_BLOCK_REGEX, "\n")

            body = LINK_REGEX.replace(body) { match ->
                val href = decodeHtmlEntities(match.groupValues[1]).trim()
                val label = decodeHtmlEntities(match.groupValues[2].replace(ALL_TAGS_REGEX, "")).trim()
                if (href.startsWith("http://", true) || href.startsWith("https://", true)) {
                    extractedLinks.add(if (label.isNotEmpty() && !label.equals(href, true)) "$label ($href)" else href)
                }
                if (label.isNotEmpty()) label else href
            }

            body = body
                .replace(LIST_ITEM_OPEN_REGEX, "\n- ")
                .replace(BLOCK_BREAK_REGEX, "\n")
                .replace(ALL_TAGS_REGEX, " ")

            val decoded = decodeHtmlEntities(body)
            val lines = decoded.lineSequence()
                .map { it.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").trim() }
                .filter { it.isNotEmpty() }
                .toList()

            return ParsedWebPage(
                title = title,
                text = lines.joinToString("\n"),
                extractedLinks = extractedLinks.distinct()
            )
        }

        fun extractDeterministic(
            rawText: String,
            sourceUrl: String? = null,
            titleHint: String? = null,
            extraLinks: List<String> = emptyList()
        ): ChallengeBrief {
            val lines = rawText.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()

            val summaryLines = mutableListOf<String>()
            val rules = mutableListOf<String>()
            val scoringLines = mutableListOf<String>()
            val hintLines = mutableListOf<String>()

            var currentSection = "summary"
            var detectedTitle: String? = titleHint?.trim()?.takeIf { it.isNotEmpty() }

            for ((index, line) in lines.withIndex()) {
                val headingCandidate = line
                    .removePrefix("#").removePrefix("#").removePrefix("#")
                    .trim()
                    .trimEnd(':')
                    .lowercase()

                if (index == 0 && detectedTitle == null && line.length <= 120 && !line.startsWith("http", true)) {
                    detectedTitle = line.removePrefix("#").trim()
                    continue
                }

                val isHeadingLike = line.startsWith("#") ||
                    (line.endsWith(":") && line.length <= 60) ||
                    headingCandidate in RULE_HEADINGS ||
                    headingCandidate in SCORING_HEADINGS ||
                    headingCandidate in HINT_HEADINGS ||
                    headingCandidate in SUMMARY_HEADINGS

                if (isHeadingLike) {
                    when {
                        RULE_HEADINGS.any { headingCandidate.contains(it) } -> {
                            currentSection = "rules"
                            continue
                        }
                        SCORING_HEADINGS.any { headingCandidate.contains(it) } -> {
                            currentSection = "scoring"
                            continue
                        }
                        HINT_HEADINGS.any { headingCandidate.contains(it) } -> {
                            currentSection = "hints"
                            continue
                        }
                        SUMMARY_HEADINGS.any { headingCandidate.contains(it) } -> {
                            currentSection = "summary"
                            continue
                        }
                    }
                }

                val cleanItem = line.replace(Regex("^[-*•]|^\\d+[.)]\\s*"), "").trim()
                when (currentSection) {
                    "rules" -> if (cleanItem.isNotEmpty()) rules.add(cleanItem)
                    "scoring" -> if (cleanItem.isNotEmpty()) scoringLines.add(cleanItem)
                    "hints" -> if (cleanItem.isNotEmpty()) hintLines.add(cleanItem)
                    else -> {
                        if (line.matches(Regex("^([-*•]|\\d+[.)])\\s+.*")) &&
                            (line.contains("must", true) || line.contains("do not", true) || line.contains("no ", true) || line.contains("allowed", true))
                        ) {
                            rules.add(cleanItem)
                        } else {
                            summaryLines.add(line)
                        }
                    }
                }
            }

            val allLinks = (hintLines + extraLinks + extractUrlsFromText(rawText))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

            val title = detectedTitle
                ?: sourceUrl?.substringAfter("://")?.substringBefore("/")
                ?: "Saved Challenge"

            val summary = summaryLines.take(8).joinToString("\n").ifBlank {
                lines.take(5).joinToString("\n")
            }

            return ChallengeBrief(
                title = title.take(120),
                sourceUrl = sourceUrl,
                rawSourceText = rawText,
                summary = summary,
                rules = rules.distinct(),
                scoringAndInfo = scoringLines.joinToString("\n"),
                linksAndHints = allLinks
            )
        }

        fun extractUrlsFromText(text: String): List<String> =
            URL_REGEX.findAll(text).map { it.value.trimEnd('.', ',', ';') }.distinct().toList()

        private fun decodeHtmlEntities(input: String): String {
            val basic = input
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&nbsp;", " ")
            return NUMERIC_ENTITY_REGEX.replace(basic) { match ->
                val raw = match.groupValues[1]
                val code = if (raw.startsWith("x", true)) {
                    raw.drop(1).toIntOrNull(16)
                } else {
                    raw.toIntOrNull(10)
                }
                if (code != null && code in 1..0xFFFF) code.toChar().toString() else match.value
            }
        }
    }
}
