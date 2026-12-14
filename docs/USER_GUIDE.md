# BAI-Studio User Guide & Manual

> **Navigation**: [Documentation Hub](README.md) • **User Guide & Manual** • [Capabilities Reference](CAPABILITIES.md) • [System Architecture](architecture.md) • [AI Router](AI_ROUTER.md)

**BAI-Studio** turns your Android phone into a touch-driven hardware cockpit and optional AI assistant for the **LilyGO T-Embed CC1101** (non-Plus) and **LilyGO T-Embed CC1101 Plus** running **Bruce Firmware Beta** (`betaRelease` / `dev`).

---

## Table of Contents

1. [Getting Started](#1-getting-started)
2. [Connecting to Your T-Embed](#2-connecting-to-your-t-embed)
3. [AI Command Center (Chat, `/voice` & Prompt Studio)](#3-ai-command-center-chat-voice--prompt-studio)
4. [Studio Hardware Workbench (12 Tabs)](#4-studio-hardware-workbench-12-tabs)
   - [4.1 Wi-Fi Attacks (`Wi-Fi Atks`)](#41-wi-fi-attacks-wi-fi-atks)
   - [4.2 Bluetooth & BLE Attacks (`BLE Atks`)](#42-bluetooth--ble-attacks-ble-atks)
   - [4.3 RFID & NFC Operations (`RFID/NFC`)](#43-rfid--nfc-operations-rfidnfc)
   - [4.4 All Tools (`IR`, `Sub-GHz`, `nRF24`, `FM`, `HID`, `Wire`, `GPS`, `BruceJS`)](#44-all-tools-ir-sub-ghz-nrf24-fm-hid-wire-gps-brucejs)
   - [4.5 Forge, Wireless, Oracle, Arsenal, Payloads, Tracker, Challenges & Buttons](#45-forge-wireless-oracle-arsenal-payloads-tracker-challenges--buttons)
5. [In-App Searchable Help, Dojo, Coach & MindMap](#5-in-app-searchable-help-dojo-coach--mindmap)
6. [Security, Biometrics & State Preservation](#6-security-biometrics--state-preservation)
7. [Flashing Bruce Firmware Beta](#7-flashing-bruce-firmware-beta)
8. [Troubleshooting](#8-troubleshooting)
9. [Searchable Keyword Index](#9-searchable-keyword-index)

---

## 1. Getting Started

### What You Need
- **Android 8.0+** phone or tablet.
- **LilyGO T-Embed CC1101** (non-Plus) or **LilyGO T-Embed CC1101 Plus** running **Bruce Firmware Beta** (`betaRelease`).
- *(Optional)* **USB-C OTG data cable** for direct firmware flashing or high-speed USB serial.
- *(Optional)* **AI Backend** if you want natural-language chat or Oracle AI reports:
  - **Local (100% Offline)**: `OlliteRT` (`http://127.0.0.1:8000/v1`), `Ollama` (`http://127.0.0.1:11434/v1`), or `llama.cpp` (`http://127.0.0.1:8080/v1`).
  - **Cloud (HTTPS)**: Any OpenAI-compatible API key (OpenAI, Gemini, DeepSeek, OpenRouter, Groq, or custom HTTPS endpoint).

### First Launch Checklist
1. Authenticate with your phone's **Biometric / PIN lock** (you can toggle this anytime in **Settings**).
2. Grant **Bluetooth** and **Location** permissions when prompted (required by Android for BLE discovery).
3. If using AI features, open **Settings -> AI Provider**, select **Local Model** or **OpenAI-Compatible API**, and tap **Test / Refresh Models**.

---

## 2. Connecting to Your T-Embed

Open the **Device** tab in the bottom navigation bar. You can connect using one transport or combine BLE + Wi-Fi (`HYBRID`):

### Option A: Bluetooth Low Energy (`BLE`)
1. On your T-Embed: go to `Config -> Advanced -> Toggle BLE API -> ON`.
2. In **Device**, tap **Scan** and tap your `Bruce` / `T-Embed` device.

### Option B: Bruce Wi-Fi Direct Link (`WI-FI` — Fastest for SD files)
1. On your T-Embed: go to `Files -> WebUI` and start either:
   - **AP Mode**: Join the `BruceNet` hotspot from your phone (default host `192.168.4.1`, port `80`).
   - **My Network**: Connect Bruce to the same Wi-Fi LAN as your phone (use Bruce's IP or `bruce.local`, port `80`).
2. In **Device -> Bruce Wi-Fi Direct Link**, enter the host and port and tap **Connect Wi-Fi**.

### Option C: USB-C OTG (`USB`)
- Plug a USB-C OTG cable between your phone and the T-Embed, then approve the Android USB permission prompt.

> **Status Badge**: Every hardware screen displays a live badge (`USB`, `WI-FI`, `BLE`, `HYBRID`, or `OFFLINE`). Disconnected metrics always display honestly as `Disconnected` or `--`.

---

## 3. AI Command Center (Chat, `/voice` & Prompt Studio)

Open **Chat** to operate your T-Embed using plain language:

- **Everyday Commands**:
  - *"List everything in /sdcard/subghz"*
  - *"Check my battery percentage and SD free space"*
  - *"Create a Windows DuckyScript v3 payload that opens system info"*
- **Camera Vision**: Tap the camera/image icon to photograph a remote control, badge, or FCC ID label for protocol suggestions.
- **Hands-Free `/voice` Mode**:
  1. Tap the mic icon once to grant `RECORD_AUDIO` permission.
  2. Type `/voice` and send to start a hands-free conversation loop (phone listens -> AI replies -> phone speaks via offline TTS -> listens again).
  3. End anytime by saying *"stop"* or *"hang up"*, or typing `/voice stop`.
- **Prompt Studio**: Tap the studio toggle above the chat box to set custom system prompts, use `/temp`, `/tokens`, `/json`, `/model`, `/save`, or `/load`, and fill `{{variable:default}}` templates.

---

## 4. Studio Hardware Workbench (12 Tabs)

Tap **Studio** in the bottom bar and swipe across the top tab strip to access dedicated hardware tools. Every Studio tab remembers your typed fields, selected targets, and scroll position across tab switches and app backgrounding.

### 4.1 Wi-Fi Attacks (`Wi-Fi Atks`)
- **Stop All Wi-Fi Attacks**: Instant red emergency stop at the top of the screen.
- **Karma Attack**: Set `Hop (ms)`, `Deauth (ms)`, `Threshold`, `Portal Delay (ms)`, and optional `Portal Template`, then tap **Start Karma** or **Stop Karma**.
- **Target Attacks**: Tap **Scan Nearby APs** to pick a discovered network chip (auto-filling SSID, BSSID, and Channel) or enter them manually, then launch **Deauth**, **Handshake**, **Clone**, **Deauth+Clone**, or **+Verify**.
- **Deauth Flood & Enhanced Deauth**: Run an all-channel **Deauth Flood**, or select `All Clients`, `Single Station` (with client MAC), or `Target List`.
- **Beacon SPAM**: Choose `Funny`, `Rick Roll`, `Random`, `Single SSID`, or `Custom File` and start/stop broadcasting.
- **Evil Portal**: Tap **Refresh /sdcard/portals** to pick an HTML portal, configure `Gateway IP` (`192.168.4.1`) and **Password Mode**, and start/stop the portal.
- **Recon & LAN Tools**: One-tap buttons for **Sniffer** (`sniffer`), **ARP Scan** (`arp`), **NetCut**, **Ch Analyzer**, **Jam Detect**, and **WiFite**.

### 4.2 Bluetooth & BLE Attacks (`BLE Atks`)
- **BLE Spam**: Select `All / Mixed`, `Apple`, `Windows`, `Android Fast Pair`, or `Samsung`; adjust `Adv ms`, `Gap ms`, `TX dBm`, and **Randomize BLE MAC**; tap **Start BLE Spam** / **Stop Spam**.
- **BLE Suite**:
  - *HID Exploits*: `AppleSpoof`, `SecurityBypass`, `ConnectionParam`, `WindowsBypass`, `BootProtocol`, `StateConfusion`, `AndroidJustWorks`, `Preconnection`, `AddressSpoof`, `ServiceHijack`.
  - *Floods, Popups & Auth*: **Conn Flood**, **Adv Spam**, **Popup** (`Regular`, `Fun`, `Prank`, `Custom`), **PIN Brute**, and **Auth Bypass**.
- **BadBLE & HID Modes**: Run a DuckyScript v3 file over Bluetooth (**Run BadBLE**), or open **BLE Keyboard**, **Media Cmds**, **Presenter**, or **Ninebot**.
- **iBeacon & BLE Recon**: Broadcast a custom **iBeacon** (`Name`, `Major`, `UUID`) or run **BLE Scan** / **Sniffer**.

### 4.3 RFID & NFC Operations (`RFID/NFC`)
- **Core Native `rfid` CLI**: **Read Tag**, **Write Tag**, **Clone UID** (Magic cards), **Tag Info**, **Reset Module**, and **Erase**.
- **Emulation & NDEF**: Emulate a loaded tag (or custom UID/type arguments) and write/emulate an **NDEF** URI or text payload.
- **Dump Storage & Diagnostics**: **Save Dump** or **Load File** under `/sdcard/rfid/`, and run hardware **Autotest**.
- **Extended Tools**: **Read EMV**, **Read 125kHz**, **Scan Tags**, **SRIX Tool**, **Amiibolink**, **Chameleon**, **PN532 BLE**, and **PN532 UART**.

### 4.4 All Tools (`IR`, `Sub-GHz`, `nRF24`, `FM`, `HID`, `Wire`, `GPS`, `BruceJS`)
- **Infrared**: **TV-B-Gone**, **IR Read** (`ir rx`), **IR Jammer** (carrier kHz), and **IR TX** from `/sdcard/ir/`.
- **Sub-GHz RF**: **Scan/Copy** (`rf scan`), **ProtoPirate**, **Record RAW** (`rf rx`), **Spectrum**, **RSSI Spec**, **SquareWave**, **Spectrogram**, **Listen**, **Bruteforce**, **RF Jammer** (MHz), and **Selftest**.
- **nRF24 2.4GHz** *(enable **Settings -> External nRF24 Module** for DIY/Plus hardware)*: **Info**, **Spectrum**, **MouseJack**, **Sniff** (channel `0–125`), **NRF Jammer**, and **Attack** (target hex address).
- **FM Radio**: **Brdcast Std**, **Brdcast Rsvd**, **Stop**, **FM Spectrum**, and **Hijack TA**.
- **BadUSB, HID & Others**: **BadUSB** (`badusb run_from_file`), **USB Keybd**, **Clicker**, **USB U2F**, **iButton**, **Mic Spec**, **Mic Rec**, **Megalodon**, and **QR Codes**.
- **Wire Tools, GPS & BruceJS**: **UART**, **I2C**, **SPI**, **JTAG**, **Multimeter**, **GPS Track**, **Wardrive WiFi / BLE / Both**, and **Run JS** (`js run_from_file`).

### 4.5 Forge, Wireless, Oracle, Arsenal, Payloads, Tracker, Challenges & Buttons
- **Forge**: Build and edit signal/script files and manage your `/sdcard/` Loot Vault.
- **Wireless**: Synthesize De Bruijn fixed-code Sub-GHz sweeps, 24-bit Princeton `.sub` keys, Universal 38 kHz IR sweeps, control the 8-LED WS2812 ring, and send raw CLI commands.
- **Oracle**: Run AI or offline signal analysis on captures and tracked devices.
- **Arsenal**: Inspect waveforms, trim noise from RAW `.sub` captures, and transmit signals.
- **Payloads**: Guided Evil Portal and DuckyScript v3 payload creator.
- **Tracker**: Live BLE tracker fingerprinter (AirTag, SmartTag, Fast Pair, Tile) and multi-radio sightings radar.
- **Challenges**: Extract and store CTF/lab rules from URLs or pasted text.
- **Buttons**: Save your favorite commands or prompts as one-tap launch tiles.

---

## 5. In-App Searchable Help, Dojo, Coach & MindMap

All learning, planning, and history tools are directly visible without hunting through menus:

- **Top Bar (Always Visible)**:
  - **Docs**: Includes **this complete BAI-Studio User Guide** plus 23 official Bruce Firmware & Wiki guides bundled offline. Search across every manual at once, tap **Read Aloud** to listen hands-free, or tap **Sync** to pull the latest `dev` docs from GitHub.
  - **Dojo**: 20 offline interactive training tiers across Sub-GHz, Infrared, Wi-Fi, Bluetooth, nRF24, NFC/RFID, BadUSB, BruceJS, and Hardware.
  - **Coach**: Context-aware mentor sheet with 6 coaching modes (`Socratic`, `Tactical`, `Psychology`, `Blue-Team`, `Critique`, `Drill`) and offline fallback.
  - **Map**: Encrypted hierarchical mind-map canvas that converts losslessly to and from indented Markdown outlines.
  - **Menu (Command Palette)**: Quick-jump grid across every screen in the app.
- **Top Tabs Inside Bottom-Dock Pillars**:
  - **Chat -> Audit**: Switch between **Chat** and **Audit** at the top of the Chat screen to inspect command and approval history.
  - **Device -> Files**: Switch between **Link** and **Files** at the top of the Device screen to browse and edit `/sdcard/` files.

---

## 6. Security, Biometrics & State Preservation

- **Biometric Lock + State Continuity**: When enabled in **Settings**, switching apps or turning off your screen immediately engages the biometric shield and `FLAG_SECURE` window protection — while keeping your active tab, scroll offset, and filled-in fields preserved underneath so you pick up right where you left off.
- **4-Tier Risk Gate**:
  - **Low**: Read-only queries run immediately.
  - **Medium**: File edits show a before/after diff for approval.
  - **High**: RF transmissions, deauth, BadUSB, and deletions require a 1.5-second hold-to-confirm (or physical T-Embed rotary click `IO0`).
  - **Blocked**: Protected firmware/system paths require explicit unlock in Settings.
- **Encrypted Storage**: API keys and MindMaps are encrypted with AES-256-GCM (`EncryptedSharedPreferences`), and Android cloud backup/device-transfer export is disabled.

---

## 7. Flashing Bruce Firmware Beta

1. Go to **Device** and scroll to **Bruce Firmware Flasher**.
2. Choose **T-Embed CC1101**, **T-Embed CC1101 Plus**, or **T-Embed (Standard)**.
3. Tap the **Refresh** icon to fetch the latest `betaRelease` (`dev`) metadata from `BruceDevices/firmware`.
4. Plug in your T-Embed via USB-C OTG and tap **Flash Now** (or choose **Stage to SD** to copy the `.bin` to `/sdcard/update/`, or **Web Flasher** to open `bruce.computer/flasher`).

> **Bootloader Tip**: If automatic USB reset does not enter the ESP32-S3 ROM bootloader, hold down the center rotary encoder button (`IO0`), tap the hardware Reset button beside the ESP32-S3 chip, release `IO0`, and tap **Flash Now**.

---

## 8. Troubleshooting

| Symptom | Cause & Fix |
| :--- | :--- |
| **Header badge says `OFFLINE`** | Enable `Config -> Advanced -> Toggle BLE API -> ON` on Bruce for BLE, or start `Files -> WebUI` for Wi-Fi (`192.168.4.1` / `bruce.local`). |
| **Attack button logs `[ERR] ERROR: Command not found`** | Stock `BruceDevices/firmware` `dev` exposes `rfid`, `sniffer`, `arp`, `ir`, `rf`, `badusb`, `js`, `storage`, `battery`, and `info` over Serial CLI. Menu-only attacks (`wifi karma`, `ble_spam`, etc.) require extended CLI firmware hooks or launching on the device screen. |
| **BLE scan finds no devices** | Confirm Android **Location** and **Nearby Devices** permissions are granted and Bluetooth is turned on. |
| **Local AI model unreachable** | Verify `OlliteRT` (`:8000`), `Ollama` (`:11434`), or `llama.cpp` (`:8080`) is running, then tap **Test / Refresh Models** in **Settings**. |
| **Remote AI returns HTTP 401 / 429** | Check your API key and account quota in **Settings -> AI Provider**, or switch to a **Local Model**. |

---

## 9. Searchable Keyword Index

Search any of these terms in **Docs & Manual** inside the app (or with `Ctrl+F` on GitHub) to jump straight to the matching section:

- **Connectivity & Firmware**: `BLE`, `Wi-Fi`, `192.168.4.1`, `bruce.local`, `WebUI`, `USB-C OTG`, `HYBRID`, `Flasher`, `betaRelease`, `IO0`, `Bootloader`, `Battery`, `[BAT]`
- **Wi-Fi**: `Karma`, `Deauth`, `Handshake`, `Clone Portal`, `Deauth Flood`, `Enhanced Deauth`, `Beacon SPAM`, `Evil Portal`, `Sniffer`, `ARP Scan`, `NetCut`, `Channel Analyzer`, `Jam Detect`, `WiFite`
- **Bluetooth / BLE**: `BLE Spam`, `Swift Pair`, `Fast Pair`, `BLE Suite`, `AppleSpoof`, `Conn Flood`, `PIN Brute`, `Auth Bypass`, `BadBLE`, `BLE Keyboard`, `Presenter`, `Ninebot`, `iBeacon`
- **RFID & NFC**: `rfid read`, `rfid write`, `Clone UID`, `Emulate`, `NDEF`, `Autotest`, `EMV`, `125kHz`, `SRIX`, `Amiibolink`, `Chameleon`, `PN532`
- **RF, IR, nRF24 & FM**: `TV-B-Gone`, `IR Jammer`, `Sub-GHz`, `CC1101`, `ProtoPirate`, `De Bruijn`, `Princeton`, `Spectrum`, `Spectrogram`, `Bruteforce`, `nRF24`, `MouseJack`, `FM`, `Hijack TA`
- **HID, Wire, GPS & Scripting**: `BadUSB`, `DuckyScript v3`, `USB U2F`, `iButton`, `Megalodon`, `UART`, `I2C`, `SPI`, `JTAG`, `Multimeter`, `Wardriving`, `GPS`, `BruceJS`
- **AI, Learning & Security**: `Chat`, `/voice`, `Prompt Studio`, `Local Model`, `OlliteRT`, `Ollama`, `OpenAI`, `Dojo`, `Tactical Coach`, `MindMap`, `Biometrics`, `FLAG_SECURE`, `Risk Gate`, `Audit`
