package com.bai.studio.ai

import com.bai.studio.domain.model.ChallengeBrief
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChallengeExtractorTest {

    @Test
    fun `htmlToReadableText strips scripts and extracts title links and list items`() {
        val html = """
            <!doctype html>
            <html>
              <head>
                <title>RF Capture CTF 2026</title>
                <script>console.log('ignore me');</script>
                <style>.hidden { display: none; }</style>
              </head>
              <body>
                <h1>RF Capture CTF 2026</h1>
                <p>Decode the rolling signal &amp; submit the flag.</p>
                <h2>Rules</h2>
                <ul>
                  <li>No jamming outside 433.92 MHz</li>
                  <li>One submission per team</li>
                </ul>
                <p>Docs: <a href="https://example.com/rules.txt">Official Spec</a></p>
              </body>
            </html>
        """.trimIndent()

        val parsed = ChallengeExtractor.htmlToReadableText(html)
        assertEquals("RF Capture CTF 2026", parsed.title)
        assertFalse(parsed.text.contains("ignore me"))
        assertTrue(parsed.text.contains("Decode the rolling signal & submit the flag."))
        assertTrue(parsed.text.contains("- No jamming outside 433.92 MHz"))
        assertTrue(parsed.extractedLinks.any { it.contains("https://example.com/rules.txt") })
    }

    @Test
    fun `extractDeterministic parses rules scoring links and formats copyable text`() {
        val raw = """
            Sub-GHz Hardware Challenge
            Capture and analyze the beacon frame.

            Rules:
            1. Only test on authorized lab frequencies
            2. Do not brute-force the portal

            Scoring:
            500 points + hardware badge prize

            Links:
            https://ctf.example.org/challenge/1
        """.trimIndent()

        val brief: ChallengeBrief = ChallengeExtractor.extractDeterministic(
            rawText = raw,
            sourceUrl = "https://ctf.example.org/challenge/1"
        )

        assertEquals("Sub-GHz Hardware Challenge", brief.title)
        assertTrue(brief.summary.contains("Capture and analyze the beacon frame."))
        assertEquals(2, brief.rules.size)
        assertEquals("Only test on authorized lab frequencies", brief.rules[0])
        assertTrue(brief.scoringAndInfo.contains("500 points"))
        assertTrue(brief.linksAndHints.contains("https://ctf.example.org/challenge/1"))

        val copyable = brief.toCopyableText()
        assertTrue(copyable.contains("=== Sub-GHz Hardware Challenge ==="))
        assertTrue(copyable.contains("1. Only test on authorized lab frequencies"))
        assertTrue(copyable.contains("https://ctf.example.org/challenge/1"))
    }
}
