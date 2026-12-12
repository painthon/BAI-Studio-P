package com.bai.studio.domain.model

/**
 * Deterministic Sub-GHz payload synthesizer targeting LilyGO T-Embed CC1101 Plus (Bruce Firmware).
 *
 * Generates compact Flipper/Bruce `.sub` files using:
 * - FKM De Bruijn sequences to sweep fixed-code OOK keyspaces without inter-frame gaps
 * - Single-key Princeton 24-bit protocol files
 */
object SubGhzPayloadGenerator {

    enum class DeBruijnProtocol(
        val id: String,
        val displayName: String,
        val defaultFrequencyHz: Long,
        val bitWidth: Int,
        val teUs: Int,
        val zeroHighMult: Int = 1,
        val zeroLowMult: Int = 2,
        val oneHighMult: Int = 2,
        val oneLowMult: Int = 1,
        val preset: String = "FuriHalSubGhzPresetOok650Async",
        val tags: List<String> = emptyList()
    ) {
        CAME_12BIT(
            id = "came_12",
            displayName = "CAME 12-bit",
            defaultFrequencyHz = 433_920_000L,
            bitWidth = 12,
            teUs = 320,
            tags = listOf("came", "gate", "garage")
        ),
        NICE_FLO_12BIT(
            id = "nice_flo_12",
            displayName = "Nice FLO 12-bit",
            defaultFrequencyHz = 433_920_000L,
            bitWidth = 12,
            teUs = 700,
            tags = listOf("nice", "flo", "gate")
        ),
        LINEAR_10BIT(
            id = "linear_10",
            displayName = "Linear 10-bit",
            defaultFrequencyHz = 300_000_000L,
            bitWidth = 10,
            teUs = 500,
            zeroHighMult = 1,
            zeroLowMult = 3,
            oneHighMult = 3,
            oneLowMult = 1,
            tags = listOf("linear", "garage", "300mhz")
        ),
        CHAMBERLAIN_9BIT(
            id = "chamberlain_9",
            displayName = "Chamberlain 9-bit",
            defaultFrequencyHz = 315_000_000L,
            bitWidth = 9,
            teUs = 1000,
            zeroHighMult = 1,
            zeroLowMult = 2,
            oneHighMult = 2,
            oneLowMult = 1,
            tags = listOf("chamberlain", "dip", "315mhz", "garage")
        ),
        HOLTEK_12BIT(
            id = "holtek_12",
            displayName = "Holtek HT12E 12-bit",
            defaultFrequencyHz = 433_920_000L,
            bitWidth = 12,
            teUs = 430,
            tags = listOf("holtek", "ht12", "outlet", "remote")
        ),
        PRINCETON_8BIT(
            id = "princeton_8",
            displayName = "Princeton Quick 8-bit",
            defaultFrequencyHz = 433_920_000L,
            bitWidth = 8,
            teUs = 350,
            zeroHighMult = 1,
            zeroLowMult = 3,
            oneHighMult = 3,
            oneLowMult = 1,
            tags = listOf("princeton", "ev1527", "pt2262", "doorbell", "outlet")
        );

        val totalCombinations: Int
            get() = 1 shl bitWidth

        val totalStreamBits: Int
            get() = totalCombinations + (bitWidth - 1)
    }

    /**
     * Generates a cyclic binary De Bruijn sequence B(2, n) wrapped by (n - 1) wraparound bits
     * so every n-bit codeword appears contiguously in a single RF sweep.
     */
    fun generateDeBruijnBits(n: Int): List<Int> {
        val width = n.coerceIn(1, 14)
        val a = IntArray(width * 2)
        val sequence = ArrayList<Int>(1 shl width)

        fun db(t: Int, p: Int) {
            if (t > width) {
                if (width % p == 0) {
                    for (j in 1..p) {
                        sequence.add(a[j])
                    }
                }
            } else {
                a[t] = a[t - p]
                db(t + 1, p)
                for (j in (a[t - p] + 1) until 2) {
                    a[t] = j
                    db(t + 1, t)
                }
            }
        }

        db(1, 1)
        if (width > 1 && sequence.size >= width - 1) {
            for (i in 0 until (width - 1)) {
                sequence.add(sequence[i])
            }
        }
        return sequence
    }

    /**
     * Builds a valid Flipper/Bruce `.sub` RAW transmission payload encoding a full
     * De Bruijn bit-stream for the chosen protocol.
     */
    fun buildDeBruijnSubContent(
        protocol: DeBruijnProtocol,
        frequencyHz: Long? = null,
        repeatPreamble: Boolean = true
    ): String {
        val freq = (frequencyHz ?: protocol.defaultFrequencyHz).coerceIn(300_000_000L, 928_000_000L)
        val bits = generateDeBruijnBits(protocol.bitWidth)
        val timings = ArrayList<Int>(bits.size * 2 + 4)

        if (repeatPreamble) {
            // Wake-up pilot pulse followed by silent AGC settle gap
            timings.add(protocol.teUs)
            timings.add(-(protocol.teUs * 12))
        }

        for (bit in bits) {
            if (bit == 0) {
                timings.add(protocol.teUs * protocol.zeroHighMult)
                timings.add(-(protocol.teUs * protocol.zeroLowMult))
            } else {
                timings.add(protocol.teUs * protocol.oneHighMult)
                timings.add(-(protocol.teUs * protocol.oneLowMult))
            }
        }

        return buildString {
            appendLine("Filetype: Flipper SubGhz RAW File")
            appendLine("Version: 1")
            appendLine("# Generated by BAI-Studio DeBruijn Synthesizer (${protocol.displayName}, ${bits.size} bits / ${protocol.totalCombinations} codes)")
            appendLine("Frequency: $freq")
            appendLine("Preset: ${protocol.preset}")
            appendLine("Protocol: RAW")
            val chunkSize = 48
            var index = 0
            while (index < timings.size) {
                val end = (index + chunkSize).coerceAtMost(timings.size)
                append("RAW_Data: ")
                for (i in index until end) {
                    if (i > index) append(' ')
                    append(timings[i])
                }
                appendLine()
                index = end
            }
        }
    }

    /**
     * Builds a deterministic 24-bit Princeton decoded key file playable by Bruce CC1101 firmware.
     */
    fun buildPrincetonKeySubContent(
        hexCode: String,
        frequencyHz: Long = 433_920_000L,
        teUs: Int = 350
    ): String {
        val normalizedHex = hexCode
            .uppercase()
            .replace(Regex("[^0-9A-F]"), "")
            .takeLast(6)
            .padStart(6, '0')
        val b1 = normalizedHex.substring(0, 2)
        val b2 = normalizedHex.substring(2, 4)
        val b3 = normalizedHex.substring(4, 6)
        val freq = frequencyHz.coerceIn(300_000_000L, 928_000_000L)
        val clampedTe = teUs.coerceIn(150, 1200)

        return buildString {
            appendLine("Filetype: Flipper SubGhz Key File")
            appendLine("Version: 1")
            appendLine("Frequency: $freq")
            appendLine("Preset: FuriHalSubGhzPresetOok650Async")
            appendLine("Protocol: Princeton")
            appendLine("Bit: 24")
            appendLine("Key: 00 00 00 00 00 $b1 $b2 $b3")
            append("TE: $clampedTe")
        }
    }

    /**
     * Resolves a [DeBruijnProtocol] from natural-language queries or enum identifiers.
     */
    fun findProtocol(query: String): DeBruijnProtocol? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        return DeBruijnProtocol.entries.firstOrNull { proto ->
            proto.name.equals(q, ignoreCase = true) ||
                proto.id.equals(q, ignoreCase = true) ||
                proto.displayName.equals(q, ignoreCase = true) ||
                proto.tags.any { q.contains(it) } ||
                q.contains(proto.id.replace("_", " "))
        }
    }
}
