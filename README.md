```
 ██████╗  █████╗ ██╗      ███████╗████████╗██╗   ██╗██████╗ ██╗ ██████╗ 
 ██╔══██╗██╔══██╗██║      ██╔════╝╚══██╔══╝██║   ██║██╔══██╗██║██╔═══██╗
 ██████╔╝███████║██║█████╗███████╗   ██║   ██║   ██║██║  ██║██║██║   ██║
 ██╔══██╗██╔══██║██║╚════╝╚════██║   ██║   ██║   ██║██║  ██║██║██║   ██║
 ██████╔╝██║  ██║██║      ███████║   ██║   ╚██████╔╝██████╔╝██║╚██████╔╝
 ╚═════╝ ╚═╝  ╚═╝╚═╝      ╚══════╝   ╚═╝    ╚═════╝ ╚═════╝ ╚═╝ ╚═════╝ 
```

# BAI-Studio — AI Command Center for LilyGO T-Embed CC1101 Plus

Android companion app for controlling a **LilyGO T-Embed CC1101 Plus** running **Bruce Firmware Beta** (`betaRelease` / `dev`) over Bluetooth LE, Wi-Fi, or USB-C OTG — using **hands-free voice (`/voice`)**, natural-language chat, or dedicated hardware attack & recon screens.

[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-green.svg)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-purple.svg)](https://kotlinlang.org)
[![Bruce Firmware](https://img.shields.io/badge/Bruce_Firmware-Beta_(dev)-9B51E0.svg)](https://github.com/BruceDevices/firmware)
[![Release](https://img.shields.io/github/v/release/painthon/BAI-Studio-P?label=Release)](https://github.com/painthon/BAI-Studio-P/releases/latest)
[![Download APK](https://img.shields.io/badge/Download-Signed_APK_(v1.0.0)-brightgreen.svg)](https://github.com/painthon/BAI-Studio-P/releases/download/v1.0.0/BAI-Studio-P-release.apk)

> [!TIP]
> **Don't want to build from source?** **[Download the signed APK (`v1.0.0`)](https://github.com/painthon/BAI-Studio-P/releases/download/v1.0.0/BAI-Studio-P-release.apk)** directly and install it on your Android 8.0+ device, or view [GitHub Releases](https://github.com/painthon/BAI-Studio-P/releases/latest).

> **Quick Navigation**: [Overview](#overview) • [Quick Start](#quick-start) • [What's Inside](#whats-inside) • [AI Backends](#ai-backends) • [Architecture](#architecture) • [Troubleshooting](#troubleshooting)  
> **Manual & Docs**: [Documentation Hub](docs/README.md) • [User Guide & Manual](docs/USER_GUIDE.md) • [Capabilities Reference](docs/CAPABILITIES.md) • [System Architecture](docs/architecture.md) • [AI Router](docs/AI_ROUTER.md) • [Firmware Guide](firmware/README.md)

---

## Overview

The LilyGO T-Embed CC1101 Plus running Bruce Firmware Beta packs an ESP32-S3, CC1101 Sub-GHz transceiver, nRF24L01+, PN532 NFC/RFID interface, 38 kHz IR blaster, microphone/speaker, and 8-LED WS2812 ring into one handheld tool. **BAI-Studio** gives you a clean mobile touchscreen cockpit and optional AI assistant over BLE, Wi-Fi (`192.168.4.1` / `bruce.local`), or USB-C OTG:

- **Direct Bruce Beta Hardware Tabs** — Dedicated touch panels for **Wi-Fi Attacks** (Karma, Deauth, Handshake, Beacon SPAM, Evil Portal, Sniffer, ARP, NetCut, WiFite), **BLE Attacks** (BLE Spam, BLE Suite HID Exploits, BadBLE, iBeacon), **RFID & NFC** (`rfid` CLI, NDEF, EMV, 125 kHz, Chameleon), and **All Tools** (Infrared, Sub-GHz RF, nRF24, FM, BadUSB DuckyScript v3, Wire Tools, GPS Wardriving, BruceJS).
- **Full Hands-Free Voice Control (`/voice`) & Natural-Language AI** — Perform **any** operation by voice—run Wi-Fi, BLE, RFID/NFC, IR, Sub-GHz, or BadUSB commands, inspect `/sdcard/` files, check device telemetry, identify an FCC ID, synthesize signals, or build payloads—via continuous hands-free `/voice`, text chat, or camera photo.
- **Offline-First & Private** — Works 100% offline for direct hardware control, searchable in-app manuals, and local loopback LLMs (`OlliteRT`, `Ollama`, `llama.cpp`), or connects to any HTTPS OpenAI-compatible API with AES-256-GCM encrypted keys.
- **Exact State Preservation & Biometric Lock** — Zero-timeout biometric lock with `FLAG_SECURE` recents shielding that keeps your active page, scroll position, and typed configurations intact when returning from the background.
- **Safety-First Risk Engine** — Every AI action is risk-classified (`Low`, `Medium`, `High`, `Blocked`) with inline file diffs, hold-to-confirm gates, optional physical rotary-button confirmation (`IO0`), and a local Room audit log.

---

## Quick Start

### Requirements

| Item | Notes |
| :--- | :--- |
| **Hardware** | LilyGO T-Embed CC1101 Plus (or standard T-Embed) running **Bruce Firmware Beta** (`betaRelease` / `dev`) |
| **Android Phone** | Android 8.0+ (API 26+), Bluetooth LE, Wi-Fi, optional USB-C OTG cable for direct flashing/serial |
| **AI Backend** | *Optional for manual tabs.* Local Model (`OlliteRT`, `Ollama`, `llama.cpp`) or any HTTPS OpenAI-compatible API |

### 1. Install or Build

- **Pre-built Release (No Build Required)**: **[Download `BAI-Studio-P-release.apk` (`v1.0.0`)](https://github.com/painthon/BAI-Studio-P/releases/download/v1.0.0/BAI-Studio-P-release.apk)** directly (or browse [GitHub Releases](https://github.com/painthon/BAI-Studio-P/releases/latest)) and install it on your Android 8.0+ device.
- **Build from Source**:

```bash
git clone https://github.com/painthon/BAI-Studio-P.git
cd BAI-Studio-P
./gradlew assembleDebug
# Output APK: app/build/outputs/apk/debug/app-debug.apk
```

Or open the folder in **Android Studio** (JDK 17+, Android SDK 35) and press **Run**.

### 2. Flash or Connect Your T-Embed (Bruce Beta)

- **Flash directly from your phone**: Open **Device -> Bruce Firmware Flasher**, select your T-Embed board, tap **Refresh** to pull the latest `betaRelease` (`dev`) image from `BruceDevices/firmware`, plug in a USB-C OTG cable, and tap **Flash Now**.
- **Connect wirelessly**:
  - **BLE**: On Bruce, enable `Config -> Advanced -> Toggle BLE API -> ON`, then tap **Scan** in **Device**.
  - **Wi-Fi**: On Bruce, start `Files -> WebUI` (`AP Mode` at `192.168.4.1` or `My Network` at `bruce.local`), then tap **Connect Wi-Fi** in **Device**.

### 3. Optional: Configure AI & Start Exploring

- Open **Settings -> AI Provider** to pick **Local Model** (`http://127.0.0.1:8000/v1` or `:11434/v1`) or **OpenAI-Compatible API** (`https://.../v1` + API key).
- Open **Docs & Manual** from the top command palette anytime for the built-in **searchable offline User Guide** and 23 official Bruce Wiki manuals with offline Read Aloud.

---

## What's Inside

### 1. AI Chat, `/voice` & Prompt Studio (`Chat`)
- **Plain-English Hardware Operator**: List/edit `/sdcard/` captures, check `[BAT]` battery/charging telemetry, generate `.sub` / `.ir` / DuckyScript v3 payloads, or download community scripts from GitHub.
- **Hands-Free `/voice` (Full Voice Operation)**: Type `/voice` in Chat (after granting microphone access once) to run **all** hardware, file, recon, and payload operations completely hands-free via a continuous phone-side `SpeechRecognizer -> AI -> Android TTS` voice loop; stop anytime with `/voice stop` or by saying *"stop"*.
- **Collapsible Prompt Studio**: Per-session system instructions, quick technique chips (`Sub-GHz`, `BadUSB`, `Bruce CLI`, `JSON`), `/slash` commands, `{{variable:default}}` templates, and A/B run comparison.

### 2. Studio Workbench (`Studio` — 12 Tabs)

| Tab | Purpose |
| :--- | :--- |
| **Forge** | Synthesize & edit Sub-GHz, IR, NFC, BadUSB, and Evil Portal artifacts + browse the `/sdcard/` Loot Vault |
| **Wireless** | Multi-format Wi-Fi/BLE recon, Sub-GHz De Bruijn & Princeton synthesizers, Universal IR sweep, LED ring & CLI console |
| **Wi-Fi Atks** | Bruce Beta Karma Attack, Target Deauth/Handshake/Clone, Deauth Flood, Enhanced Deauth, Beacon SPAM, Evil Portal, Sniffer, ARP, NetCut, WiFite |
| **BLE Atks** | BLE Spam (`Apple`, `Windows`, `Android Fast Pair`, `Samsung`, `All`), BLE Suite HID exploits/floods/popups, BadBLE, iBeacon, Sniffer |
| **RFID/NFC** | Native Bruce Beta `rfid` CLI (`read`, `write`, `clone`, `emulate`, `erase`, `info`, `save`, `loadfile`, `ndef`, `reset`, `autotest`) + EMV, 125 kHz, SRIX, Amiibolink, Chameleon, PN532 |
| **All Tools** | Infrared (`TV-B-Gone`, `IR Read`, `IR Jammer`, `IR TX`), Sub-GHz RF (`ProtoPirate`, `Record RAW`, `Spectrum`, `Bruteforce`, `Jammer`), nRF24 (`MouseJack`, `Jammer`), FM Radio, BadUSB/HID, Wire (`UART`/`I2C`/`SPI`/`JTAG`), GPS Wardriving, `BruceJS` |
| **Oracle** | AI + offline (`SubGhzParser` / `RawSubGhzDemodulator`) signal & tracked-device intelligence |
| **Arsenal** | Searchable `/sdcard/*` capture browser, waveform viewer, RAW `.sub` noise trimmer, and live replay |
| **Payloads** | Guided DuckyScript v3 and captive Evil Portal builder |
| **Tracker** | Multi-radio recon radar with `BleFingerprintClassifier` (AirTag, SmartTag, Fast Pair, Tile, wearables) |
| **Challenges** | Local CTF / lab rule & target brief extractor (`ChallengeIntelScreen`) |
| **Buttons** | One-tap customizable quick-action buttons (`QuickActionsScreen`) |

### 3. Device, Files, Learning & Planning
- **Device & Flasher (`Device`)**: BLE/USB/Wi-Fi connection manager, live battery/storage telemetry, diagnostic probes, and USB-C OTG **Bruce Firmware Beta Flasher** (`Esp32UsbFlasher`).
- **SD File Browser (`Files`)**: Full `/sdcard/` explorer with breadcrumbs, text/hex viewer & editor, multi-select copy/move/delete, and phone import/export.
- **Searchable Manual & Bruce Docs (`Docs`)**: Built-in **BAI-Studio User Guide** + 23 offline Bruce Wiki docs with instant keyword search, GitHub `dev` sync, and offline TTS Read Aloud.
- **20-Tier Dojo, Tactical Coach & MindMap Studio**: Offline RF/hardware training challenges (`DojoScreen`), context-aware 5-pillar mentor (`IntelligentCoachSheet`), and AES-256-GCM encrypted MindMap <-> Markdown outliner (`MindMapStudioDialog`).

---

## AI Backends

BAI-Studio uses a streamlined two-mode OpenAI-compatible router ([docs/AI_ROUTER.md](docs/AI_ROUTER.md)):

| Mode | Endpoint Examples | Highlights |
| :--- | :--- | :--- |
| **Local Model (`LOCAL`)** | `http://127.0.0.1:8000/v1` (`OlliteRT`)<br>`http://127.0.0.1:11434/v1` (`Ollama`)<br>`http://127.0.0.1:8080/v1` (`llama.cpp`) | 100% offline, zero API key, automatic `/models` & `/api/tags` discovery |
| **OpenAI-Compatible (`OPENAI_COMPATIBLE`)** | OpenAI, Gemini, DeepSeek, OpenRouter, Groq, or custom `https://.../v1` | SSE streaming, live `/models` discovery, genuine `usage` token counters, AES-256-GCM encrypted API keys |

---

## Architecture

```text
┌──────────────────────────────────────────────────────────────┐
│  UI Layer (Jetpack Compose + Hilt)                           │
│  ├── Chat, /voice & Prompt Studio                            │
│  ├── Studio Workbench (12 Hardware & Recon Tabs)             │
│  ├── Device Manager, USB-C Beta Flasher & SD File Browser    │
│  └── Searchable Manual/Docs, 20-Tier Dojo, Coach & MindMap   │
├──────────────────────────────────────────────────────────────┤
│  Domain Layer                                                │
│  ├── BaiAgent & CommandExecutor (multi-tool risk pipeline)   │
│  ├── RiskAssessor, PermissionService, DiffService & Audit    │
│  └── SubGhzPayloadGenerator, RawSubGhzDemodulator & Parsers  │
├──────────────────────────────────────────────────────────────┤
│  Data & Transport Layer                                      │
│  ├── AiClient & AIProviderRepository (Local + HTTPS OpenAI)  │
│  ├── BruceTransportMultiplexer (USB CDC / Wi-Fi / BLE GATT)  │
│  ├── BruceProtocol, BruceFileSystem & BruceReleaseService    │
│  └── Room Databases + AES-256-GCM SecurePreferencesManager   │
└──────────────────────────────────────────────────────────────┘
```

For full package and security details, see [docs/architecture.md](docs/architecture.md) and [docs/CAPABILITIES.md](docs/CAPABILITIES.md).

---

## Troubleshooting

- **Device shows `OFFLINE`**: Enable `Config -> Advanced -> Toggle BLE API -> ON` on Bruce for BLE, or start `Files -> WebUI` and connect to `192.168.4.1` / `bruce.local` in **Device**.
- **Menu-only attack returns CLI error on stock Bruce**: Stock Bruce Beta Serial CLI natively handles `rfid`, `sniffer`, `arp`, `ir`, `rf`, `badusb`, `js`, `storage`, `battery`, and `info`. Menu-only attacks (`wifi karma`, `ble_spam`, etc.) dispatch structured CLI commands and honestly report device errors unless firmware CLI hooks are present — see [docs/USER_GUIDE.md §8](docs/USER_GUIDE.md#8-troubleshooting).
- **USB OTG flash doesn't enter bootloader**: Hold the T-Embed center rotary button (`IO0`), tap Reset, release `IO0`, then tap **Flash Now**.

---

## Contributing, Security & Legal

- **Contributing**: See [CONTRIBUTING.md](CONTRIBUTING.md) for setup, code style, and PR guidelines.
- **Security**: Report vulnerabilities privately per [SECURITY.md](SECURITY.md).
- **Responsible Use**: BAI-Studio is built for **education, authorized security testing, and hardware research**. Only test devices and networks you own or have explicit written permission to assess.
- **License**: **AGPL-3.0** — see [LICENSE](LICENSE) for full terms.
