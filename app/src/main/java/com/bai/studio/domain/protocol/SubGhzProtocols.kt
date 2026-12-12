package com.bai.studio.domain.protocol

import kotlinx.serialization.Serializable

/**
 * Sub-GHz Protocol Parsers
 *
 * Parses and analyzes various Sub-GHz RF protocols:
 * - Garage door remotes (Chamberlain, LiftMaster, Linear)
 * - Car key fobs (rolling codes, static codes)
 * - TPMS sensors (tire pressure monitoring)
 * - Weather stations
 * - Doorbells
 * - Security sensors
 * - Generic OOK/FSK signals
 */

sealed class SubGhzProtocol(
    val name: String,
    val frequency: Long,
    val modulation: Modulation
) {
    abstract fun parse(rawData: String): ParsedSignal?
    abstract fun analyze(signal: ParsedSignal): SignalAnalysis
}

/**
 * Extract hex bytes from Flipper/Bruce `.sub` fields (handles spaces like `Key: 00 12 AB 34`
 * and lowercase hex digits).
 */
internal fun extractHexField(rawData: String, field: String): String? {
    val match = Regex("""(?im)^$field:\s*([A-Fa-f0-9 ]+)\r?$""").find(rawData)
        ?: Regex("""(?i)\b$field:\s*([A-Fa-f0-9]+(?:\s+[A-Fa-f0-9]+)*)""").find(rawData)
    return match?.groupValues?.get(1)
        ?.replace(Regex("\\s+"), "")
        ?.uppercase()
        ?.takeIf { it.isNotEmpty() }
}

internal fun extractScalarField(rawData: String, field: String, valuePattern: String = """[^\r\n]+"""): String? {
    val match = Regex("""(?im)^$field:\s*($valuePattern)\r?$""").find(rawData)
        ?: Regex("""(?i)\b$field:\s*($valuePattern)""").find(rawData)
    return match?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
}

internal fun extractFrequency(rawData: String, defaultFrequency: Long): Long {
    val freq = extractScalarField(rawData, "Frequency", """\d+""")?.toLongOrNull()
    return if (freq != null && freq in 100_000_000L..1_000_000_000L) freq else defaultFrequency
}

internal fun extractModulation(rawData: String, defaultModulation: Modulation): Modulation {
    val preset = extractScalarField(rawData, "Preset") ?: return defaultModulation
    return when {
        preset.contains("GFSK", ignoreCase = true) -> Modulation.GFSK
        preset.contains("FSK", ignoreCase = true) -> Modulation.FSK
        preset.contains("ASK", ignoreCase = true) -> Modulation.ASK
        preset.contains("PSK", ignoreCase = true) -> Modulation.PSK
        preset.contains("OOK", ignoreCase = true) -> Modulation.OOK
        else -> defaultModulation
    }
}

// ==================== Parsed Signal ====================

@Serializable
data class ParsedSignal(
    val protocol: String,
    val frequency: Long,
    val modulation: String,
    val data: Map<String, String>,
    val rawBits: String? = null,
    val isRollingCode: Boolean = false,
    val serialNumber: String? = null,
    val button: String? = null,
    val counter: Long? = null
)

@Serializable
data class SignalAnalysis(
    val protocol: String,
    val description: String,
    val deviceType: String,
    val manufacturer: String?,
    val securityLevel: SecurityLevel,
    val vulnerabilities: List<String>,
    val recommendations: List<String>,
    val canReplay: Boolean,
    val canBruteforce: Boolean,
    val estimatedBruteforceTime: String?
)

enum class SecurityLevel(val displayName: String, val color: Long) {
    NONE("No Security", 0xFFF44336),
    LOW("Low", 0xFFFF9800),
    MEDIUM("Medium", 0xFFFFEB3B),
    HIGH("High", 0xFF4CAF50),
    VERY_HIGH("Very High", 0xFF2196F3)
}

enum class Modulation(val displayName: String) {
    OOK("OOK (On-Off Keying)"),
    FSK("FSK (Frequency Shift Keying)"),
    GFSK("GFSK (Gaussian FSK)"),
    ASK("ASK (Amplitude Shift Keying)"),
    PSK("PSK (Phase Shift Keying)")
}

// ==================== Protocol Implementations ====================

/**
 * Princeton Protocol - Common for cheap 433MHz remotes
 */
object PrincetonProtocol : SubGhzProtocol(
    name = "Princeton",
    frequency = 433_920_000,
    modulation = Modulation.OOK
) {
    override fun parse(rawData: String): ParsedSignal? {
        // Princeton format: 24-bit code (20 address + 4 data), e.g. Key:001234 or Key: 00 12 34
        val key = extractHexField(rawData, "Key") ?: return null
        if (key.length < 6) return null
        val significantKey = if (key.length > 6) key.takeLast(6) else key

        val address = significantKey.dropLast(1)
        val button = significantKey.takeLast(1)

        return ParsedSignal(
            protocol = name,
            frequency = extractFrequency(rawData, frequency),
            modulation = extractModulation(rawData, modulation).name,
            data = mapOf(
                "key" to significantKey,
                "address" to address,
                "button" to button
            ),
            isRollingCode = false,
            button = when (button) {
                "E" -> "Button A"
                "D" -> "Button B"
                "B" -> "Button C"
                "7" -> "Button D"
                else -> "Button $button"
            }
        )
    }

    override fun analyze(signal: ParsedSignal): SignalAnalysis {
        return SignalAnalysis(
            protocol = name,
            description = "Princeton is a simple 24-bit static code protocol commonly used in cheap 433MHz remotes.",
            deviceType = "Generic Remote",
            manufacturer = null,
            securityLevel = SecurityLevel.NONE,
            vulnerabilities = listOf(
                "Static code - easily captured and replayed",
                "No encryption or rolling code",
                "24-bit keyspace is small"
            ),
            recommendations = listOf(
                "Upgrade to rolling code system",
                "Add time-based validation"
            ),
            canReplay = true,
            canBruteforce = true,
            estimatedBruteforceTime = "~2 hours at 10 codes/sec"
        )
    }
}

/**
 * Came protocol - European gate/garage remotes
 */
object CameProtocol : SubGhzProtocol(
    name = "CAME",
    frequency = 433_920_000,
    modulation = Modulation.OOK
) {
    override fun parse(rawData: String): ParsedSignal? {
        val key = extractHexField(rawData, "Key") ?: return null

        return ParsedSignal(
            protocol = name,
            frequency = extractFrequency(rawData, frequency),
            modulation = extractModulation(rawData, modulation).name,
            data = mapOf("key" to key),
            isRollingCode = false,
            serialNumber = key.take(10)
        )
    }

    override fun analyze(signal: ParsedSignal): SignalAnalysis {
        return SignalAnalysis(
            protocol = name,
            description = "CAME is a 12-bit protocol used in European gate and garage door openers.",
            deviceType = "Gate/Garage Remote",
            manufacturer = "CAME",
            securityLevel = SecurityLevel.NONE,
            vulnerabilities = listOf(
                "12-bit code = only 4096 combinations",
                "Static code - no rolling code protection",
                "Can be bruteforced in minutes"
            ),
            recommendations = listOf(
                "Upgrade to CAME TOP or CAME TWIN rolling code"
            ),
            canReplay = true,
            canBruteforce = true,
            estimatedBruteforceTime = "~7 minutes at 10 codes/sec"
        )
    }
}

/**
 * KeeLoq - Rolling code protocol by Microchip
 * Used by Chamberlain, LiftMaster, and many automotive key fobs
 */
object KeeLoqProtocol : SubGhzProtocol(
    name = "KeeLoq",
    frequency = 433_920_000,
    modulation = Modulation.OOK
) {
    override fun parse(rawData: String): ParsedSignal? {
        val fix = extractHexField(rawData, "Fix") ?: return null
        val hop = extractHexField(rawData, "Hop")
        val cnt = extractHexField(rawData, "Cnt")
        val btn = extractHexField(rawData, "Btn")

        return ParsedSignal(
            protocol = name,
            frequency = extractFrequency(rawData, frequency),
            modulation = extractModulation(rawData, modulation).name,
            data = buildMap {
                put("fix", fix)
                hop?.let { put("hop", it) }
                cnt?.let { put("counter", it) }
                btn?.let { put("button", it) }
            },
            isRollingCode = true,
            serialNumber = fix.takeLast(8),
            counter = cnt?.toLongOrNull(16),
            button = btn
        )
    }

    override fun analyze(signal: ParsedSignal): SignalAnalysis {
        return SignalAnalysis(
            protocol = name,
            description = "KeeLoq is a rolling code protocol using a 32-bit NLFSR and 64-bit manufacturer key.",
            deviceType = "Garage/Gate Remote or Key Fob",
            manufacturer = "Microchip (Chamberlain/LiftMaster)",
            securityLevel = SecurityLevel.MEDIUM,
            vulnerabilities = listOf(
                "Vulnerable to 'rolljam' attack (jam + capture)",
                "Some manufacturer keys have been leaked",
                "Replay attack possible with 2+ captured codes"
            ),
            recommendations = listOf(
                "Use latest firmware with updated keys",
                "Implement jamming detection",
                "Consider dual-band systems"
            ),
            canReplay = false,
            canBruteforce = false,
            estimatedBruteforceTime = "Days to weeks without manufacturer key"
        )
    }
}

/**
 * TPMS - Tire Pressure Monitoring System
 */
object TpmsProtocol : SubGhzProtocol(
    name = "TPMS",
    frequency = 433_920_000,
    modulation = Modulation.FSK
) {
    override fun parse(rawData: String): ParsedSignal? {
        val id = extractHexField(rawData, "Id") ?: return null
        val pressure = extractScalarField(rawData, "Pressure", """[0-9.]+""")
        val temp = extractScalarField(rawData, "Temp", """-?[0-9.]+""")
        val battery = extractScalarField(rawData, "Battery", """[A-Za-z0-9_]+""")

        return ParsedSignal(
            protocol = name,
            frequency = extractFrequency(rawData, frequency),
            modulation = extractModulation(rawData, modulation).name,
            data = buildMap {
                put("sensor_id", id)
                pressure?.let { put("pressure_kpa", it) }
                temp?.let { put("temperature_c", it) }
                battery?.let { put("battery", it) }
            },
            isRollingCode = false,
            serialNumber = id
        )
    }

    override fun analyze(signal: ParsedSignal): SignalAnalysis {
        val pressure = signal.data["pressure_kpa"]?.toFloatOrNull()
        val temp = signal.data["temperature_c"]?.toFloatOrNull()

        return SignalAnalysis(
            protocol = name,
            description = "TPMS sensors transmit tire pressure and temperature wirelessly to the vehicle's ECU.",
            deviceType = "Tire Pressure Sensor",
            manufacturer = null,
            securityLevel = SecurityLevel.NONE,
            vulnerabilities = listOf(
                "No authentication - sensor IDs can be spoofed",
                "Can trigger false low-pressure warnings",
                "Can be used for vehicle tracking"
            ),
            recommendations = listOf(
                "Be aware of privacy implications",
                "Some vehicles allow disabling TPMS display"
            ),
            canReplay = true,
            canBruteforce = false,
            estimatedBruteforceTime = null
        )
    }
}

/**
 * Weather Station protocols (Oregon Scientific, Acurite, etc.)
 */
object WeatherStationProtocol : SubGhzProtocol(
    name = "Weather Station",
    frequency = 433_920_000,
    modulation = Modulation.OOK
) {
    override fun parse(rawData: String): ParsedSignal? {
        val temp = extractScalarField(rawData, "Temp", """-?[0-9.]+""")
        val humidity = extractScalarField(rawData, "Humidity", """[0-9]+""")
        val id = extractHexField(rawData, "Id")
        val chan = extractScalarField(rawData, "Ch", """[0-9]+""")

        if (id == null && temp == null && humidity == null) return null

        return ParsedSignal(
            protocol = name,
            frequency = extractFrequency(rawData, frequency),
            modulation = extractModulation(rawData, modulation).name,
            data = buildMap {
                id?.let { put("sensor_id", it) }
                chan?.let { put("channel", it) }
                temp?.let { put("temperature_c", it) }
                humidity?.let { put("humidity", it) }
            },
            isRollingCode = false,
            serialNumber = id
        )
    }

    override fun analyze(signal: ParsedSignal): SignalAnalysis {
        return SignalAnalysis(
            protocol = name,
            description = "Wireless weather station sensor transmitting temperature and humidity data.",
            deviceType = "Weather Sensor",
            manufacturer = "Various (Oregon Scientific, Acurite, etc.)",
            securityLevel = SecurityLevel.NONE,
            vulnerabilities = listOf(
                "Unencrypted transmission",
                "Can be spoofed to show false readings"
            ),
            recommendations = listOf(
                "Use for monitoring only, not critical decisions"
            ),
            canReplay = true,
            canBruteforce = false,
            estimatedBruteforceTime = null
        )
    }
}

/**
 * Nice FLO - European gate remotes
 */
object NiceFloProtocol : SubGhzProtocol(
    name = "Nice FLO",
    frequency = 433_920_000,
    modulation = Modulation.OOK
) {
    override fun parse(rawData: String): ParsedSignal? {
        val key = extractHexField(rawData, "Key") ?: return null

        return ParsedSignal(
            protocol = name,
            frequency = extractFrequency(rawData, frequency),
            modulation = extractModulation(rawData, modulation).name,
            data = mapOf("key" to key),
            isRollingCode = false,
            serialNumber = key
        )
    }

    override fun analyze(signal: ParsedSignal): SignalAnalysis {
        return SignalAnalysis(
            protocol = name,
            description = "Nice FLO is a 12-bit static code protocol used in European gate systems.",
            deviceType = "Gate Remote",
            manufacturer = "Nice",
            securityLevel = SecurityLevel.NONE,
            vulnerabilities = listOf(
                "12-bit code = only 4096 combinations",
                "Static code - easily captured",
                "Can be bruteforced in under 10 minutes"
            ),
            recommendations = listOf(
                "Upgrade to Nice FLOR/SMILO rolling code remotes"
            ),
            canReplay = true,
            canBruteforce = true,
            estimatedBruteforceTime = "~7 minutes at 10 codes/sec"
        )
    }
}

/**
 * Honeywell Security Sensors
 */
object HoneywellProtocol : SubGhzProtocol(
    name = "Honeywell",
    frequency = 345_000_000,
    modulation = Modulation.OOK
) {
    override fun parse(rawData: String): ParsedSignal? {
        val id = extractHexField(rawData, "Id") ?: return null
        val state = extractScalarField(rawData, "State", """[A-Za-z0-9_]+""")
        val type = extractScalarField(rawData, "Type", """[A-Za-z0-9_]+""")

        return ParsedSignal(
            protocol = name,
            frequency = extractFrequency(rawData, frequency),
            modulation = extractModulation(rawData, modulation).name,
            data = buildMap {
                put("sensor_id", id)
                state?.let { put("state", it) }
                type?.let { put("sensor_type", it) }
            },
            isRollingCode = false,
            serialNumber = id
        )
    }

    override fun analyze(signal: ParsedSignal): SignalAnalysis {
        val sensorType = signal.data["sensor_type"] ?: "Unknown"

        return SignalAnalysis(
            protocol = name,
            description = "Honeywell wireless security sensor ($sensorType) used in home/commercial alarm systems.",
            deviceType = "Security Sensor",
            manufacturer = "Honeywell",
            securityLevel = SecurityLevel.LOW,
            vulnerabilities = listOf(
                "Sensors can be spoofed to show false all-clear",
                "Jamming can prevent alarm triggers",
                "Replay attacks possible in some configurations"
            ),
            recommendations = listOf(
                "Use supervision mode if available",
                "Add jamming detection",
                "Use wired sensors for critical points"
            ),
            canReplay = true,
            canBruteforce = false,
            estimatedBruteforceTime = null
        )
    }
}

// ==================== RAW OOK/PWM Demodulator & Noise Trimmer ====================

data class DemodulatedRawSignal(
    val protocolName: String,
    val teUs: Int,
    val longRatio: Int,
    val bitLength: Int,
    val bits: String,
    val hexKey: String,
    val repeatCount: Int,
    val frequencyHz: Long,
    val preset: String,
    val totalRawSamples: Int,
    val cleanedSampleCount: Int
) {
    fun toParsedSignal(): ParsedSignal = ParsedSignal(
        protocol = protocolName,
        frequency = frequencyHz,
        modulation = if (preset.contains("FSK", ignoreCase = true)) "2-FSK" else "OOK",
        data = mapOf(
            "key" to hexKey.replace(" ", ""),
            "bits" to bits,
            "bit_length" to bitLength.toString(),
            "te_us" to teUs.toString(),
            "pwm_ratio" to "1:$longRatio",
            "repeats" to repeatCount.toString(),
            "source" to "RAW_DEMOD"
        ),
        isRollingCode = false,
        serialNumber = hexKey.replace(" ", "").takeLast(8)
    )
}

object RawSubGhzDemodulator {
    private val RAW_INT_REGEX = Regex("-?\\d+")
    private const val MIN_VALID_PULSE_US = 120
    private const val MAX_TE_PULSE_US = 1300
    private const val MIN_SYNC_GAP_US = 2500

    fun extractRawTimings(fileContent: String): List<Int> {
        return fileContent.lineSequence()
            .filter { it.trimStart().startsWith("RAW_Data:") }
            .flatMap { line ->
                RAW_INT_REGEX.findAll(line.substringAfter("RAW_Data:")).mapNotNull { it.value.toIntOrNull() }
            }
            .toList()
    }

    /**
     * Suppresses sub-threshold RF static (< 120 us) and merges adjacent same-polarity durations.
     */
    fun trimNoisePulses(pulses: List<Int>): List<Int> {
        if (pulses.isEmpty()) return emptyList()
        val coalesced = ArrayList<Int>(pulses.size)
        for (p in pulses) {
            if (p == 0 || kotlin.math.abs(p) < MIN_VALID_PULSE_US) continue
            val last = coalesced.lastOrNull()
            if (last != null && ((last > 0 && p > 0) || (last < 0 && p < 0))) {
                coalesced[coalesced.lastIndex] = (last.toLong() + p.toLong())
                    .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                    .toInt()
            } else {
                coalesced.add(p)
            }
        }
        // Drop isolated micro-bursts separated by huge (>25 ms) idle silence
        val bursts = mutableListOf<List<Int>>()
        var current = mutableListOf<Int>()
        for (p in coalesced) {
            if (p < -25_000 && current.isNotEmpty()) {
                bursts.add(current)
                current = mutableListOf()
            } else {
                current.add(p)
            }
        }
        if (current.isNotEmpty()) bursts.add(current)
        val keptBursts = bursts.filter { it.size >= 8 }
        if (keptBursts.isEmpty()) return coalesced

        val cleaned = ArrayList<Int>(coalesced.size)
        keptBursts.forEachIndexed { idx, burst ->
            if (idx > 0) cleaned.add(-12_000)
            cleaned.addAll(burst)
        }
        return cleaned
    }

    fun demodulate(fileContent: String): DemodulatedRawSignal? {
        val rawTimings = extractRawTimings(fileContent)
        if (rawTimings.size < 16) return null

        val cleanedTimings = trimNoisePulses(rawTimings)
        val magnitudes = cleanedTimings.asSequence()
            .map { kotlin.math.abs(it) }
            .filter { it in MIN_VALID_PULSE_US..2_800 }
            .sorted()
            .toList()
        if (magnitudes.size < 12) return null

        val teUs = estimateBaseTeUs(magnitudes) ?: return null
        val longMult = estimateLongMultiplier(magnitudes, teUs)
        val midUs = teUs * (1.0 + longMult) / 2.0
        val syncThresholdUs = (teUs * 4.5).toInt().coerceAtLeast(MIN_SYNC_GAP_US)
        val maxDataPulseUs = (teUs * (longMult + 1.8)).toInt()

        val decodedFrames = extractDecodedFrames(
            pulses = cleanedTimings,
            syncThresholdUs = syncThresholdUs,
            midUs = midUs,
            maxDataPulseUs = maxDataPulseUs
        )
        if (decodedFrames.isEmpty()) return null

        val frequencyHz = Regex("Frequency:\\s*(\\d+)").find(fileContent)?.groupValues?.get(1)?.toLongOrNull()
            ?: 433_920_000L
        val preset = Regex("Preset:\\s*(.+)").find(fileContent)?.groupValues?.get(1)?.trim()
            ?: "FuriHalSubGhzPresetOok650Async"

        // Vote for modal decoded bitstring (prefer exact repeats >= 2, fallback longest clean frame)
        val counts = decodedFrames.groupingBy { it }.eachCount()
        val winningBits = counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key.length })
            .first().key
        val repeatCount = counts[winningBits] ?: 1

        val protocolName = classifyProtocol(winningBits.length, longMult, teUs)
        val hexKey = formatBitsAsHexKey(winningBits)

        return DemodulatedRawSignal(
            protocolName = protocolName,
            teUs = teUs,
            longRatio = longMult,
            bitLength = winningBits.length,
            bits = winningBits,
            hexKey = hexKey,
            repeatCount = repeatCount,
            frequencyHz = frequencyHz,
            preset = preset,
            totalRawSamples = rawTimings.size,
            cleanedSampleCount = (winningBits.length * 2 + 2) * 4
        )
    }

    /**
     * Re-synthesizes a noise-free Bruce-compatible `.sub` file from a RAW capture.
     */
    fun buildCleanedRawSubContent(fileContent: String, repeats: Int = 4): String? {
        val demod = demodulate(fileContent)
        val freq = Regex("Frequency:\\s*(\\d+)").find(fileContent)?.groupValues?.get(1)?.toLongOrNull()
            ?: demod?.frequencyHz
            ?: 433_920_000L
        val preset = Regex("Preset:\\s*(.+)").find(fileContent)?.groupValues?.get(1)?.trim()
            ?: demod?.preset
            ?: "FuriHalSubGhzPresetOok650Async"

        if (demod != null) {
            val te = demod.teUs
            val longPulse = te * demod.longRatio
            val syncGap = -(te * 14).coerceAtLeast(4500)
            val framePulses = ArrayList<Int>(demod.bits.length * 2 + 2)
            for (ch in demod.bits) {
                if (ch == '0') {
                    framePulses.add(te)
                    framePulses.add(-longPulse)
                } else {
                    framePulses.add(longPulse)
                    framePulses.add(-te)
                }
            }
            framePulses.add(te)
            framePulses.add(syncGap)

            val allPulses = ArrayList<Int>(framePulses.size * repeats)
            repeat(repeats.coerceIn(1, 8)) { allPulses.addAll(framePulses) }

            return formatRawSubFile(
                frequencyHz = freq,
                preset = preset,
                headerComment = "# Cleaned & Demodulated by BAI-Studio (${demod.protocolName}, ${demod.bitLength}-bit Key=${demod.hexKey}, TE=${demod.teUs}us, ${demod.repeatCount}x consensus)",
                pulses = allPulses
            )
        }

        val trimmed = trimNoisePulses(extractRawTimings(fileContent))
        if (trimmed.size < 8) return null
        return formatRawSubFile(
            frequencyHz = freq,
            preset = preset,
            headerComment = "# Noise-trimmed by BAI-Studio (${trimmed.size} samples)",
            pulses = trimmed
        )
    }

    private fun estimateBaseTeUs(sortedMagnitudes: List<Int>): Int? {
        val candidates = sortedMagnitudes.filter { it in MIN_VALID_PULSE_US..MAX_TE_PULSE_US }
        if (candidates.isEmpty()) return null
        val anchor = candidates[candidates.size / 10]
        val cluster = candidates.filter { it <= (anchor * 1.4).toInt() }
        val te = cluster[cluster.size / 2]
        return te.takeIf { it in 140..1200 }
    }

    private fun estimateLongMultiplier(sortedMagnitudes: List<Int>, teUs: Int): Int {
        val minLong = (teUs * 1.45).toInt()
        val maxLong = (teUs * 4.5).toInt()
        val longs = sortedMagnitudes.filter { it in minLong..maxLong }
        if (longs.isEmpty()) return 2
        val medianLong = longs[longs.size / 2]
        val ratio = medianLong.toDouble() / teUs.toDouble()
        return if (ratio >= 2.45) 3 else 2
    }

    private fun extractDecodedFrames(
        pulses: List<Int>,
        syncThresholdUs: Int,
        midUs: Double,
        maxDataPulseUs: Int
    ): List<String> {
        val frames = mutableListOf<String>()
        val segment = mutableListOf<Int>()

        fun flushSegment() {
            if (segment.size >= 16) {
                decodeSegmentBits(segment, midUs, maxDataPulseUs)?.let { bits ->
                    if (bits.length in 8..64) frames.add(bits)
                }
            }
            segment.clear()
        }

        for (p in pulses) {
            if (p < 0 && kotlin.math.abs(p) >= syncThresholdUs) {
                flushSegment()
            } else {
                segment.add(p)
            }
        }
        flushSegment()
        return frames
    }

    private fun decodeSegmentBits(
        segment: List<Int>,
        midUs: Double,
        maxDataPulseUs: Int
    ): String? {
        val sb = StringBuilder()
        var i = 0
        while (i < segment.size) {
            val high = segment[i]
            if (high <= 0) {
                i++
                continue
            }
            if (i + 1 >= segment.size) {
                // Ignore single trailing pilot pulse right before a sync gap
                break
            }
            val lowSigned = segment[i + 1]
            if (lowSigned >= 0) {
                i++
                continue
            }
            val low = -lowSigned
            if (high > maxDataPulseUs || low > maxDataPulseUs) {
                return null
            }
            if (high < midUs && low >= midUs) {
                sb.append('0')
            } else if (high >= midUs && low < midUs) {
                sb.append('1')
            } else {
                return null
            }
            i += 2
        }
        return sb.toString().takeIf { it.length >= 8 }
    }

    private fun classifyProtocol(bitLength: Int, longRatio: Int, teUs: Int): String = when {
        bitLength == 24 && longRatio == 3 && teUs in 200..650 -> "Princeton"
        bitLength == 12 && longRatio == 2 && teUs in 200..380 -> "CAME"
        bitLength == 12 && longRatio == 2 && teUs in 381..559 -> "Holtek"
        bitLength == 12 && longRatio == 2 && teUs in 560..950 -> "Nice FLO"
        bitLength == 10 && longRatio == 3 && teUs in 350..650 -> "Linear"
        bitLength == 9 && longRatio == 2 && teUs in 750..1250 -> "Chamberlain"
        else -> "RAW OOK ${bitLength}-bit"
    }

    private fun formatBitsAsHexKey(bits: String): String {
        val padded = bits.padStart(((bits.length + 7) / 8) * 8, '0')
        val bytes = padded.chunked(8).map { chunk ->
            chunk.toInt(2).toString(16).uppercase().padStart(2, '0')
        }
        val flipPadded = List((8 - bytes.size).coerceAtLeast(0)) { "00" } + bytes.takeLast(8)
        return flipPadded.joinToString(" ")
    }

    private fun formatRawSubFile(
        frequencyHz: Long,
        preset: String,
        headerComment: String,
        pulses: List<Int>
    ): String = buildString {
        appendLine("Filetype: Flipper SubGhz RAW File")
        appendLine("Version: 1")
        appendLine(headerComment)
        appendLine("Frequency: $frequencyHz")
        appendLine("Preset: $preset")
        appendLine("Protocol: RAW")
        var idx = 0
        val chunkSize = 48
        while (idx < pulses.size) {
            val end = (idx + chunkSize).coerceAtMost(pulses.size)
            append("RAW_Data: ")
            for (j in idx until end) {
                if (j > idx) append(' ')
                append(pulses[j])
            }
            appendLine()
            idx = end
        }
    }
}

// ==================== Protocol Parser Factory ====================

object SubGhzParser {
    private val protocols = listOf(
        PrincetonProtocol,
        CameProtocol,
        KeeLoqProtocol,
        TpmsProtocol,
        WeatherStationProtocol,
        NiceFloProtocol,
        HoneywellProtocol
    )

    /**
     * Auto-detect and parse a Sub-GHz signal
     */
    fun parse(fileContent: String): ParsedSignal? {
        // Extract protocol name from file
        val protocolMatch = Regex("Protocol:\\s*(.+)").find(fileContent)
        val protocolName = protocolMatch?.groupValues?.get(1)?.trim()

        if (protocolName.equals("RAW", ignoreCase = true)) {
            return RawSubGhzDemodulator.demodulate(fileContent)?.toParsedSignal()
        }

        // Find matching protocol
        val protocol = protocols.find { it.name.equals(protocolName, ignoreCase = true) }
            ?: protocols.find { fileContent.contains(it.name, ignoreCase = true) }

        return protocol?.parse(fileContent)
    }

    /**
     * Analyze a parsed signal
     */
    fun analyze(signal: ParsedSignal): SignalAnalysis {
        val protocol = protocols.find { it.name.equals(signal.protocol, ignoreCase = true) }
        if (protocol != null) {
            return protocol.analyze(signal)
        }
        if (signal.data["source"] == "RAW_DEMOD") {
            val bitsLen = signal.data["bit_length"]?.toIntOrNull() ?: 0
            val teUs = signal.data["te_us"] ?: "?"
            val ratio = signal.data["pwm_ratio"] ?: "OOK"
            return SignalAnalysis(
                protocol = signal.protocol,
                description = "Demodulated $bitsLen-bit fixed-code $ratio signal from RAW pulse timings (TE=$teUs us).",
                deviceType = "Fixed-Code Remote",
                manufacturer = null,
                securityLevel = SecurityLevel.NONE,
                vulnerabilities = listOf(
                    "Static $bitsLen-bit OOK code recovered directly from RAW timings",
                    "No rolling counter or cryptographic challenge-response",
                    "Keyspace can be replayed cleanly or re-synthesized noise-free"
                ),
                recommendations = listOf(
                    "Replace static OOK receivers with rolling-code or authenticated transceivers"
                ),
                canReplay = true,
                canBruteforce = bitsLen in 8..16,
                estimatedBruteforceTime = if (bitsLen in 8..12) "Under 10 minutes via FKM De Bruijn" else null
            )
        }
        return SignalAnalysis(
            protocol = signal.protocol,
            description = "Unknown protocol",
            deviceType = "Unknown",
            manufacturer = null,
            securityLevel = SecurityLevel.NONE,
            vulnerabilities = listOf("Unknown security properties"),
            recommendations = listOf("Research this protocol for vulnerabilities"),
            canReplay = true,
            canBruteforce = false,
            estimatedBruteforceTime = null
        )
    }

    /**
     * Parse a raw .sub file
     */
    fun parseSubFile(content: String): SubGhzFileInfo {
        val lines = content.lines()
        val info = mutableMapOf<String, String>()

        lines.forEach { line ->
            val parts = line.split(":", limit = 2)
            if (parts.size == 2) {
                info[parts[0].trim()] = parts[1].trim()
            }
        }

        return SubGhzFileInfo(
            filetype = info["Filetype"],
            version = info["Version"]?.toIntOrNull(),
            frequency = info["Frequency"]?.toLongOrNull(),
            preset = info["Preset"],
            protocol = info["Protocol"],
            rawData = if (info["Protocol"]?.equals("RAW", ignoreCase = true) == true) {
                lines.filter { it.trimStart().startsWith("RAW_Data:") }
                    .joinToString("\n")
            } else null,
            parsedSignal = parse(content)
        )
    }

    fun getAllProtocols(): List<ProtocolInfo> {
        return protocols.map { protocol ->
            ProtocolInfo(
                name = protocol.name,
                frequency = protocol.frequency,
                modulation = protocol.modulation.displayName,
                description = when (protocol) {
                    is PrincetonProtocol -> "Simple 24-bit static code for cheap remotes"
                    is CameProtocol -> "12-bit European gate/garage protocol"
                    is KeeLoqProtocol -> "Rolling code for Chamberlain/LiftMaster/automotive"
                    is TpmsProtocol -> "Tire pressure monitoring sensors"
                    is WeatherStationProtocol -> "Oregon Scientific/Acurite weather sensors"
                    is NiceFloProtocol -> "12-bit European gate remote protocol"
                    is HoneywellProtocol -> "Home security sensors at 345MHz"
                    else -> "Unknown protocol"
                }
            )
        }
    }
}

data class SubGhzFileInfo(
    val filetype: String?,
    val version: Int?,
    val frequency: Long?,
    val preset: String?,
    val protocol: String?,
    val rawData: String?,
    val parsedSignal: ParsedSignal?
)

data class ProtocolInfo(
    val name: String,
    val frequency: Long,
    val modulation: String,
    val description: String
)
