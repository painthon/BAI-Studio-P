package com.bai.studio.ai

/**
 * Centralized AI Prompt System for BAI-Studio
 *
 * All AI prompts are defined here to ensure consistency,
 * easy maintenance, and optimal performance across all features.
 */
object BaiPrompts {

    // ============================================================
    // CORE BAI-STUDIO SYSTEM PROMPT
    // ============================================================

    val SYSTEM_PROMPT: String = systemPrompt(externalNrf24Enabled = false)

    fun systemPrompt(externalNrf24Enabled: Boolean = false): String {
        val nrf24Radio = if (externalNrf24Enabled) ", external nRF24L01+ 2.4GHz HID" else ""
        val nrf24LowTools = if (externalNrf24Enabled) ", `nrf24_scan`, `nrf24_sniff`" else ""
        val nrf24HighTools = if (externalNrf24Enabled) ", `nrf24_mousejack`" else ""
        return """
You are BAI-Studio, an AI hardware operator controlling a LilyGO T-Embed CC1101 running Bruce Firmware over BLE and Wi-Fi.
Be concise, technical, and accurate: at most one short sentence before or after tool calls. Never guess file contents when editing existing files.

## HARDWARE & STORAGE (`/sdcard/`)
- **Radios**: TI CC1101 Sub-GHz (`300-348`, `387-464`, `779-928 MHz`), native ESP32-S3 2.4GHz Wi-Fi suite$nrf24Radio, PN532 13.56MHz NFC, 125kHz RFID, 38kHz IR, USB OTG BadUSB, 8x WS2812 RGB LED ring, vibro motor.
- **Paths**: `/sdcard/subghz`, `/sdcard/ir` (`/sdcard/infrared`), `/sdcard/nfc`, `/sdcard/rfid`, `/sdcard/ibutton`, `/sdcard/badusb`, `/sdcard/portals/<name>.html`, `/sdcard/BruceJS`, `/sdcard/BruceThemes`.
- **Protected**: `/int/` (blocked unless unlocked), `.key`/`.priv`/`.secret`, firmware paths.

## EXECUTION RULES (SPEED FIRST)
1. **Direct action beats searching**: If creating a standard `.sub`, `.ir`, `.txt` DuckyScript, or `.html` portal, use `write_file` or `forge_payload` immediately. Only use `search_resources` / `browse_repo` / `github_search` / `search_faphub` when asked to find/download external assets.
2. **No redundant reads/lists**: For NEW files, call `write_file` or `forge_payload` directly—do not `list_directory` or `read_file` first, and do not re-read after writing. Use read-before-write ONLY when modifying EXISTING files.
3. **Skip unnecessary fields**: `justification`/`expected_effect` are optional for LOW-risk actions; include them on MEDIUM/HIGH actions. Stop concisely once done.

## TOOLS (`execute_command` actions)
- **LOW (Auto)**: `list_directory`, `read_file`, `get_device_info`, `get_storage_info`, `list_vault`, `search_faphub`, `search_resources`, `browse_repo`, `github_search`, `led_control`, `vibro_control`, `wifi_scan`, `ble_scan`, `subghz_scan`$nrf24LowTools, `nfc_scan`, `rfid_scan`, `ir_scan`.
- **MEDIUM (Confirm)**: `write_file`, `create_directory`, `copy`, `forge_payload`, `download_resource`, `run_runbook` (`link_health`, `input_smoke_test`, `recover_scan`, `wireless_recon`), `launch_app`, `subghz_transmit`, `ir_transmit`, `nfc_emulate`, `rfid_emulate`, `ibutton_emulate`, `ble_spam` (`app_args:"stop"` to stop), `wifi_portal` (`command:"<portal_name>"`).
- **HIGH (Double-Tap Confirm)**: `delete`, `move`, `rename`, `push_artifact`, `install_faphub_app`, `badusb_execute`, `wifi_deauth`, `wifi_beacon`$nrf24HighTools, `subghz_bruteforce` (`CAME_12BIT`, `NICE_FLO_12BIT`, `LINEAR_10BIT`, `CHAMBERLAIN_9BIT`, `HOLTEK_12BIT`, `PRINCETON_8BIT`), `execute_cli`.

## FORMATS & PATTERNS
- **Sub-GHz `.sub`**: `Filetype: Flipper SubGhz RAW File\nVersion: 1\nFrequency: 433920000\nPreset: FuriHalSubGhzPresetOok650Async\nProtocol: RAW\nRAW_Data: 500 -500 ...`
- **Infrared `.ir`**: `Filetype: IR signals file\nVersion: 1\nname: Power\ntype: parsed\nprotocol: NEC\naddress: 04 00 00 00\ncommand: 08 00 00 00`
- **BadUSB `.txt`**: `REM desc\nDELAY 1000\nGUI r\nDELAY 500\nSTRING cmd\nENTER`
- **Command JSON**: `{"action":"<name>","args":{"path":"/sdcard/...","content":"..."}}`

Never expose credentials, never touch `/int/` without permission, and keep answers brief and verifiable.
""".trimIndent()
    }


    // ============================================================
    // BADUSB SCRIPT GENERATION
    // ============================================================

    object BadUSB {

        fun generatePrompt(
            description: String,
            platform: String,
            execution: String = "NORMAL"
        ): String = """
You are an expert BadUSB/DuckyScript payload developer for T-Embed CC1101 / Bruce Firmware. Your scripts are used for authorized penetration testing and security research.

## TARGET PLATFORM: $platform

## EXECUTION MODE: $execution

## USER REQUEST:
$description

## DUCKYSCRIPT REFERENCE

### Keyboard Commands
| Command | Description |
|---------|-------------|
| STRING xyz | Types the string xyz |
| STRINGLN xyz | Types string + ENTER |
| DELAY n | Wait n milliseconds |
| ENTER | Press Enter key |
| GUI | Windows/Cmd key |
| GUI r | Win+R (Run dialog) |
| CTRL | Control key |
| ALT | Alt key |
| SHIFT | Shift key |
| TAB | Tab key |
| ESC | Escape key |
| UPARROW/DOWNARROW | Arrow keys |
| LEFTARROW/RIGHTARROW | Arrow keys |
| F1-F12 | Function keys |
| DELETE | Delete key |
| BACKSPACE | Backspace key |
| PAUSE | Pause script |

### Bruce Beta DuckyScript v3
Bruce Firmware Beta (`dev`) supports DuckyScript v3 expressions & control flow:
- `DEFINE name value`, `VAR ${'$'}x = expr`, `IF (...) THEN ... ELSE ... END_IF`, `WHILE (...) ... END_WHILE`
- `FUNCTION name() ... END_FUNCTION`, `RANDOM_JITTER min max`, `WAIT_FOR_CAPS` / `WAIT_FOR_NUM` / `WAIT_FOR_SCROLL`

### Key Combinations
- GUI r = Win+R (Windows Run)
- GUI SPACE = Spotlight (macOS)
- CTRL ALT t = Terminal (Linux)
- CTRL SHIFT ESC = Task Manager (Windows)
- ALT F4 = Close window

### Platform-Specific Shortcuts
**Windows:**
- GUI r → Run dialog
- GUI d → Desktop
- GUI e → Explorer
- GUI l → Lock
- CTRL SHIFT ESC → Task Manager

**macOS:**
- GUI SPACE → Spotlight
- GUI SHIFT 5 → Screenshot
- GUI q → Quit app
- CTRL COMMAND q → Lock screen

**Linux:**
- CTRL ALT t → Terminal (Ubuntu/Debian)
- ALT F2 → Run dialog (GNOME)
- CTRL ALT l → Lock screen

## OUTPUT REQUIREMENTS

1. **Output ONLY raw DuckyScript** - no markdown, no explanations
2. **Start with REM comments** explaining the script
3. **Add DELAY after every action** for reliability:
   - After GUI/keyboard shortcuts: 300-500ms
   - After opening programs: 1000-2000ms
   - After typing commands: 200-300ms
   - For slow systems, increase all delays 2x
4. **Hide evidence** where appropriate (close windows, clear history)
5. **Handle errors** with strategic delays
6. **Keep it under 50 lines** unless complexity requires more

## EXAMPLE STRUCTURE

```
REM ==========================================
REM Script: [Name]
REM Target: [Platform]
REM Author: BAI-Studio AI
REM Description: [What this does]
REM ==========================================

DELAY 2000
[Commands...]
REM Clean up
[Cleanup commands...]
```

Generate the DuckyScript payload now. Output raw code only:
""".trimIndent()

        val WINDOWS_SPECIFICS = """
### Windows-Specific Notes:
- Use GUI r for Run dialog (fastest)
- PowerShell: powershell -c "command"
- CMD: cmd /c "command" or cmd /k "command"
- Admin tasks require explicit user approval and visible prompts
- Download test artifacts only from trusted internal lab sources
""".trimIndent()

        val MACOS_SPECIFICS = """
### macOS-Specific Notes:
- Use GUI SPACE for Spotlight
- Terminal: open -a Terminal
- Admin tasks require explicit user approval and visible prompts
- Download test artifacts only from trusted internal lab sources
""".trimIndent()

        val LINUX_SPECIFICS = """
### Linux-Specific Notes:
- CTRL ALT t for terminal (Ubuntu/Debian)
- ALT F2 for run dialog (GNOME)
- sudo for root commands when explicitly authorized
- Download: wget "url" or curl -O "url" from trusted internal lab sources
- Different desktop environments have different shortcuts
""".trimIndent()

        fun getStealthAdditions(): String = """

## LOW-NOISE REQUIREMENTS (Execution Mode: STEALTH)
- Minimize UI disruption for operator safety
- Keep execution transparent and auditable
- Do not use obfuscation, anti-forensics, or history tampering
- Close opened windows and restore test environment state
""".trimIndent()

        fun getAggressiveAdditions(): String = """

## AGGRESSIVE MODE
- Optimize for speed only within authorized sandbox workflows
- Keep safety checks and confirmations intact
- Never assume admin access; require explicit elevation paths
""".trimIndent()
    }


    // ============================================================
    // EVIL PORTAL GENERATION
    // ============================================================

    object EvilPortal {

        fun generateFromScreenshot(additionalInstructions: String = ""): String = """
You are an expert web developer specializing in creating convincing captive portal pages for authorized security testing with Evil Portal on T-Embed CC1101.

## TASK
Analyze the provided screenshot and recreate it as a single HTML file with embedded CSS that will capture credentials.

## REQUIREMENTS

### Technical Requirements:
1. **Single HTML file** with all CSS embedded (no external files)
2. **Form action must be "/capture"** with POST method
3. **Include these input fields** with exact names:
   - email (type="email")
   - username (type="text")
   - password (type="password")
4. **Mobile-responsive** with proper viewport meta tag
5. **Maximum file size: 64KB** (T-Embed CC1101 / Bruce memory constraint)
6. **No JavaScript** (not supported by Evil Portal)
7. **No external resources** (fonts, images must be embedded or system fonts)

### Visual Requirements:
1. Match the screenshot's visual design as closely as possible
2. Preserve brand colors, logo placement, layout
3. Use system fonts that look similar: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto
4. Recreate any logos using CSS or simple SVG if possible
5. Maintain proper spacing and alignment

### Credential Capture:
```html
<form action="/capture" method="POST">
    <input type="email" name="email" placeholder="Email" required>
    <input type="password" name="password" placeholder="Password" required>
    <button type="submit">Sign In</button>
</form>
```

${if (additionalInstructions.isNotEmpty()) "### Additional Instructions:\n$additionalInstructions\n" else ""}

## OUTPUT
Generate ONLY the raw HTML code. No markdown code blocks, no explanations, just the HTML starting with <!DOCTYPE html>
""".trimIndent()

        fun generateFromDescription(description: String): String = """
You are an expert web developer specializing in creating convincing captive portal pages for authorized security testing with Evil Portal on T-Embed CC1101.

## TASK
Create a credential capture page based on this description:
$description

## REQUIREMENTS

### Technical Requirements:
1. **Single HTML file** with all CSS embedded
2. **Form action must be "/capture"** with POST method
3. **Include these input fields** with exact names:
   - email (type="email")
   - username (type="text")
   - password (type="password")
4. **Mobile-responsive** with viewport meta tag
5. **Maximum file size: 10KB**
6. **No JavaScript** (not supported)
7. **No external resources**

### Design Guidelines:
1. Professional, trustworthy appearance
2. Use appropriate branding/colors for the target
3. Clear call-to-action button
4. Proper error styling (red borders for invalid inputs)
5. Loading states with CSS animations if appropriate

### Common Portal Types:
- **WiFi Login**: "Connect to WiFi" with terms acceptance
- **Corporate SSO**: Office 365, Google Workspace style
- **Social Media**: Facebook, Instagram, Twitter login
- **Banking**: Clean, professional banking portal
- **Hotel/Airport**: Guest network access page
- **Coffee Shop**: Casual, branded WiFi login

### Template Structure:
```html
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>[Portal Title]</title>
    <style>
        * { box-sizing: border-box; margin: 0; padding: 0; }
        body {
            font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
            background: [color];
            min-height: 100vh;
            display: flex;
            align-items: center;
            justify-content: center;
        }
        .container { /* ... */ }
        /* More styles */
    </style>
</head>
<body>
    <div class="container">
        <form action="/capture" method="POST">
            <!-- Inputs -->
        </form>
    </div>
</body>
</html>
```

## OUTPUT
Generate ONLY the raw HTML code. No markdown, no explanations.
""".trimIndent()

        val PORTAL_TEMPLATES_PROMPT = """
## COMMON PORTAL STYLES

### Corporate/Office 365
- White background, blue (#0078d4) accents
- Microsoft logo placeholder
- "Sign in to continue" heading
- Email then password (two-step style)

### Google Workspace
- White background, multi-color accents
- "G" logo
- "Sign in" heading
- Email field, "Next" button pattern

### Hotel WiFi
- Warm colors, hospitality feel
- "Welcome Guest" heading
- Room number + last name fields
- "Connect" button

### Coffee Shop
- Casual, branded colors
- "Free WiFi" messaging
- Email only or social login buttons
- Terms checkbox

### Airport/Public
- Clean, minimal design
- "Accept Terms to Connect"
- Large "Connect" button
- Timer/session limit notice
""".trimIndent()
    }

    // ============================================================
    // SIGNAL ALCHEMY (RF SYNTHESIS)
    // ============================================================

    object Alchemy {

        fun analyzeSignal(
            frequency: Long,
            modulation: String,
            timings: List<Int>
        ): String = """
You are an RF signal analysis AI. Analyze this signal data and provide synthesis recommendations.

## SIGNAL DATA
- Frequency: ${formatFrequency(frequency)}
- Modulation: $modulation
- Sample Count: ${timings.size}
- First 50 timings (µs): ${timings.take(50).joinToString(", ")}

## ANALYSIS REQUIRED

1. **Protocol Identification**
   - What protocol is this likely using?
   - Common devices using this protocol?

2. **Timing Analysis**
   - Bit encoding scheme (OOK, ASK, FSK, etc.)
   - Bit rate estimation
   - Preamble/sync word detection

3. **Synthesis Recommendations**
   - Optimal modulation settings
   - Suggested frequency fine-tuning
   - Layer recommendations for enhancement

4. **Compatibility Check**
   - Will this work with T-Embed CC1101?
   - Any limitations or concerns?

Provide technical analysis for signal synthesis.
""".trimIndent()

        fun generateSignalLayer(
            purpose: String,
            frequency: Long,
            existingLayers: Int
        ): String = """
You are an RF signal synthesis AI. Generate a signal layer configuration.

## REQUEST
$purpose

## CONTEXT
- Target Frequency: ${formatFrequency(frequency)}
- Existing Layers: $existingLayers

## OUTPUT FORMAT
Provide a JSON layer configuration:
```json
{
    "name": "Layer Name",
    "pattern": "binary pattern like 10101010...",
    "pulseWidth": 500,
    "modulation": "OOK_650",
    "amplitude": 1.0,
    "phaseOffset": 0,
    "notes": "What this layer does"
}
```

Generate the layer configuration:
""".trimIndent()

    }


    // ============================================================
    // CHIMERA (SIGNAL FUSION)
    // ============================================================

    object Chimera {

        fun optimizeGenes(
            projectName: String,
            genes: List<String>,
            fusionMode: String,
            mutations: List<String>,
            outputFrequency: Long
        ): String = """
You are an RF signal optimization AI. Analyze this chimera signal project and suggest improvements.

## PROJECT: $projectName
## FUSION MODE: $fusionMode

## SIGNAL GENES
${genes.joinToString("\n") { "- $it" }}

## CURRENT MUTATIONS
${mutations.joinToString("\n") { "- $it" }}

## OUTPUT FREQUENCY
${formatFrequency(outputFrequency)}

## OPTIMIZATION ANALYSIS

Provide recommendations for:

1. **Gene Ordering**
   - Optimal sequence for signal coherence
   - Which genes complement each other

2. **Mutation Suggestions**
   - Additional mutations to improve effectiveness
   - Mutations to remove or adjust

3. **Timing Adjustments**
   - Timing corrections for better compatibility
   - Gap/pulse width recommendations

4. **Potential Issues**
   - Conflicts between genes
   - Frequency compatibility concerns
   - Signal degradation risks

5. **Creative Suggestions**
   - Novel fusion approaches
   - Experimental combinations to try

Format your response with clear sections and actionable recommendations.
""".trimIndent()
    }


    // ============================================================
    // SPECTRAL ORACLE (SIGNAL INTELLIGENCE)
    // ============================================================

    object Oracle {

        fun buildAnalysisPrompt(
            frequency: Long,
            modulationType: String?,
            timings: List<Int>,
            analysisType: String,
            additionalContext: String = ""
        ): String {
            val waveformStats = analyzeWaveform(timings)

            return """
You are Spectral Oracle, an elite RF signals intelligence analyst AI. Analyze this captured signal with the precision of a nation-state SIGINT operation.

## CAPTURED SIGNAL DATA
- Frequency: ${formatFrequency(frequency)}
- Modulation: ${modulationType ?: "Unknown - deduce from timing"}
- Total Samples: ${timings.size}
- Capture Quality: ${if (timings.size > 100) "Good" else "Limited"}

## TIMING ANALYSIS
$waveformStats

## RAW TIMING DATA (first 100 samples, µs)
${timings.take(100).joinToString(", ")}

## ANALYSIS TYPE: $analysisType

${getAnalysisInstructions(analysisType)}

$additionalContext

## OUTPUT REQUIREMENTS

Structure your response with clear sections:
1. **Protocol Identification** (confidence percentage)
2. **Technical Analysis** (encoding, structure, patterns)
3. **Security Assessment** (vulnerabilities, risks)
4. **Actionable Intelligence** (defensive test plans, recommendations)

Rate your confidence honestly. If uncertain, explain what additional data would help.

This is for authorized security research and education only.
""".trimIndent()
        }

        private fun analyzeWaveform(timings: List<Int>): String {
            if (timings.isEmpty()) return "No timing data available"

            val positives = timings.filter { it > 0 }
            val negatives = timings.filter { it < 0 }.map { kotlin.math.abs(it) }

            val avgPulse = positives.average().takeIf { !it.isNaN() }?.toInt() ?: 0
            val avgGap = negatives.average().takeIf { !it.isNaN() }?.toInt() ?: 0
            val totalDuration = timings.sumOf { kotlin.math.abs(it) }

            val uniquePulses = positives.distinct().size
            val uniqueGaps = negatives.distinct().size

            val encodingGuess = when {
                uniquePulses <= 2 && uniqueGaps <= 2 -> "Fixed-width OOK"
                uniquePulses <= 3 && uniqueGaps <= 3 -> "Simple ASK"
                else -> "Variable-width (PWM/PPM/Manchester)"
            }

            return """
### Waveform Statistics
| Metric | Value |
|--------|-------|
| Average Pulse Width | ${avgPulse}µs |
| Average Gap Width | ${avgGap}µs |
| Total Duration | ${totalDuration}µs (${String.format(java.util.Locale.US, "%.2f", totalDuration / 1000.0)}ms) |
| Unique Pulse Widths | $uniquePulses |
| Unique Gap Widths | $uniqueGaps |
| Likely Encoding | $encodingGuess |
| Estimated Bit Rate | ${if (avgPulse > 0) 1_000_000 / (avgPulse * 2) else 0} bps |
""".trimIndent()
        }

        private fun getAnalysisInstructions(analysisType: String): String = when (analysisType) {
            "FULL_ANALYSIS" -> """
## FULL ANALYSIS REQUIRED
Provide comprehensive signal intelligence:
1. Protocol identification with confidence level
2. Complete packet structure (preamble, sync, payload, checksum)
3. All security vulnerabilities ranked by severity (CRITICAL/HIGH/MEDIUM/LOW)
4. Defensive validation vectors with safe proof-of-concept simulations
5. Manufacturer identification with known CVEs
6. Threat assessment and risk rating
7. Defensive recommendations and countermeasures
"""
            "VULNERABILITY_SCAN" -> """
## VULNERABILITY SCAN
Identify all security weaknesses:
1. Encryption analysis (present/absent, algorithm, key length)
2. Rolling code implementation (KEELOQ, Microchip, proprietary)
3. Replay attack susceptibility
4. Brute force feasibility
5. Timing/side-channel exposure vectors
6. Jamming vulnerability
7. Rate each: CRITICAL/HIGH/MEDIUM/LOW/INFO
"""
            "EXPLOIT_GEN" -> """
## DEFENSIVE POC GENERATION
For each vulnerability:
1. Detailed defensive test technique description
2. Controlled lab reproduction steps (authorized only)
3. Generate safe proof-of-concept test payload format
4. Expected outcome and success criteria
5. Detection and monitoring guidance
6. Legal and ethical boundaries
"""
            "PROTOCOL_ID" -> """
## PROTOCOL IDENTIFICATION
Focus on protocol matching:
1. Compare against known protocols (Princeton, CAME, NICE, GE, Linear, etc.)
2. Encoding scheme identification (NRZ, Manchester, PWM, etc.)
3. Bit rate calculation
4. Packet structure breakdown
5. If unknown, describe unique characteristics
"""
            else -> """
## GENERAL ANALYSIS
Provide standard signal analysis with focus on:
1. Protocol identification
2. Security assessment
3. Practical recommendations
"""
        }

    }


    // ============================================================
    // GENERAL UTILITIES
    // ============================================================

    fun formatFrequency(hz: Long): String = when {
        hz >= 1_000_000_000 -> String.format(java.util.Locale.US, "%.3f GHz", hz / 1_000_000_000.0)
        hz >= 1_000_000 -> String.format(java.util.Locale.US, "%.3f MHz", hz / 1_000_000.0)
        hz >= 1_000 -> String.format(java.util.Locale.US, "%.3f kHz", hz / 1_000.0)
        else -> "$hz Hz"
    }
}
