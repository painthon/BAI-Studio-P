```
 ██████╗  █████╗ ██╗      ███████╗████████╗██╗   ██╗██████╗ ██╗ ██████╗ 
 ██╔══██╗██╔══██╗██║      ██╔════╝╚══██╔══╝██║   ██║██╔══██╗██║██╔═══██╗
 ██████╔╝███████║██║█████╗███████╗   ██║   ██║   ██║██║  ██║██║██║   ██║
 ██╔══██╗██╔══██║██║╚════╝╚════██║   ██║   ██║   ██║██║  ██║██║██║   ██║
 ██████╔╝██║  ██║██║      ███████║   ██║   ╚██████╔╝██████╔╝██║╚██████╔╝
 ╚═════╝ ╚═╝  ╚═╝╚═╝      ╚══════╝   ╚═╝    ╚═════╝ ╚═════╝ ╚═╝ ╚═════╝ 
```

# BAI-Studio — Android Companion for LilyGO T-Embed CC1101 & CC1101 Plus

Control a **LilyGO T-Embed CC1101** (non-Plus) or **LilyGO T-Embed CC1101 Plus** running **Bruce Firmware Beta** (`dev`) from your Android phone over Bluetooth, Wi-Fi, or a USB cable—using touch controls, plain-English chat, or hands-free `/voice`.

[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-green.svg)](https://developer.android.com)
[![Release](https://img.shields.io/github/v/release/painthon/BAI-Studio-P?label=Release)](https://github.com/painthon/BAI-Studio-P/releases/latest)
[![Download APK](https://img.shields.io/badge/Download-APK_(v1.0.2)-brightgreen.svg)](https://github.com/painthon/BAI-Studio-P/releases/download/v1.0.2/BAI-Studio-P-release.apk)

---

## Quick Start

1. **Install the app** (Android 8.0+):
   - **[Download `BAI-Studio-P-release.apk` (v1.0.2)](https://github.com/painthon/BAI-Studio-P/releases/download/v1.0.2/BAI-Studio-P-release.apk)** directly, or build from source:
     ```bash
     git clone https://github.com/painthon/BAI-Studio-P.git
     cd BAI-Studio-P
     ./gradlew assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
     ./gradlew assembleRelease  # app/build/outputs/apk/release/app-release.apk
     ```
2. **Connect your T-Embed**:
   - **Flash Bruce Beta**: Open **Device → Bruce Firmware Flasher**, plug in a USB cable, and tap **Flash Now**.
   - **Bluetooth**: On Bruce, turn on `Config → Advanced → Toggle BLE API`, then tap **Scan** in **Device**.
   - **Wi-Fi**: On Bruce, start `Files → WebUI` (`192.168.4.1` or `bruce.local`), then tap **Connect Wi-Fi** in **Device**.
3. **Optional — Add an AI model**:
   - Open **Settings → AI Provider** to use a local model (`OlliteRT`, `Ollama`, `llama.cpp`) or any OpenAI-compatible server. Manual hardware tabs work 100% offline without AI.

---

## Key Features

- **Hardware Control (`Studio`)** — Touch panels for Wi-Fi, Bluetooth, smart cards and tags, infrared, sub-GHz radio, BadUSB scripts, signal synthesis, capture replay, and tracked-device radar.
- **Voice & AI Chat (`Chat`)** — Run hardware actions, inspect SD card files, or generate payloads using plain English or continuous hands-free `/voice` mode. Every AI action passes through risk checks, confirmation prompts, and a local audit log.
- **Device & Files (`Device`)** — Live battery and storage status, USB firmware flashing, and a full SD card file browser and editor.
- **Offline Learning (`Docs`, `Dojo`, `Coach`, `Map`)** — Searchable User Guide, 23 offline Bruce Wiki manuals with read-aloud, 20 training challenges, an AI mentor, and a mind-map note editor.
- **Privacy & Security** — Works offline with encrypted key storage and an instant fingerprint/PIN lock that hides screen previews when switching apps.

---

## Documentation

| Guide | What's Inside |
| :--- | :--- |
| [User Guide & Manual](docs/USER_GUIDE.md) | Walkthrough of every tab, `/voice`, and troubleshooting |
| [Capabilities Reference](docs/CAPABILITIES.md) | Complete list of hardware tools and supported commands |
| [System Architecture](docs/architecture.md) | App layers, transport protocols, and security design |
| [AI Router](docs/AI_ROUTER.md) | Local and cloud AI setup details |
| | [Firmware Guide](firmware/README.md) | Flashing and configuring Bruce Firmware Beta (CC1101 & CC1101 Plus) |
| [Docs Hub](docs/README.md) | Index of all project documentation |

---

## Troubleshooting

- **Device shows Offline**: Enable `Toggle BLE API` on Bruce for Bluetooth, or start `Files → WebUI` for Wi-Fi.
- **USB flash fails to enter bootloader**: Hold the T-Embed center wheel (`IO0`), tap Reset, release `IO0`, and tap **Flash Now**.
- **Command returns an error on stock Bruce**: Some menu-only features require matching firmware hooks; see [Troubleshooting](docs/USER_GUIDE.md#8-troubleshooting).

---

## Contributing, Security & Legal

- **Contributing**: See [CONTRIBUTING.md](CONTRIBUTING.md).
- **Security**: Report vulnerabilities privately via [SECURITY.md](SECURITY.md).
- **Responsible Use & License**: Built for education, authorized testing, and hardware research. Licensed under [AGPL-3.0](LICENSE).
