# BAI-Studio Capabilities Reference

> **Navigation**: [Documentation Hub](README.md) • [User Guide & Manual](USER_GUIDE.md) • **Capabilities Reference** • [System Architecture](architecture.md) • [AI Router](AI_ROUTER.md)

BAI-Studio pairs a **LilyGO T-Embed CC1101** (non-Plus) or **LilyGO T-Embed CC1101 Plus** running **Bruce Firmware Beta** (`betaRelease` / `dev`) with an Android companion app over **USB-C OTG Serial**, **Wi-Fi Direct / WebUI**, and **Bluetooth Low Energy (BLE)**.

---

## 1. Multi-Transport Hardware Multiplexer (`BruceTransportMultiplexer`)

- **Automatic Transport Failover**: Prioritizes `USB CDC Serial -> Wi-Fi WebSocket/HTTP -> BLE GATT NUS` for low-latency command dispatch and high-speed `/sdcard/` file transfers, with live status badges (`USB`, `WI-FI`, `BLE`, `HYBRID`, `OFFLINE`).
- **BLE GATT Engine (`BaiBleService` & `BruceBleTransport`)**: Supports Bruce's Nordic UART Service (`6E400001-B5A3-F393-E0A9-E50E24DCCA9E`), dynamic MTU negotiation up to 512 bytes, chunked stream framing, and foreground service persistence.
- **Bruce Wi-Fi Direct Client (`BruceWifiClient`)**: Connects to `192.168.4.1` (`BruceNet` AP mode) or `bruce.local` (LAN mode) over HTTP `/cm` + WebSocket `/ws` and multipart `/sdcard/` file endpoints.
- **USB-C OTG Serial & Firmware Flasher (`Esp32UsbFlasher` & `BruceReleaseService`)**: Queries live `BruceDevices/firmware` `betaRelease` builds and flashes ESP32-S3 images directly from the phone over USB-C OTG using SLIP bootloader framing (or stages `.bin` updates to `/sdcard/update/`).
- **Honest Offline Telemetry**: Battery (`[BAT]`), charging state, firmware build, and `/sdcard/` capacity are parsed strictly from real hardware responses — disconnected links always report `Disconnected` or `--`.

---

## 2. AI Operator, `/voice` Loop & Prompt Studio

- **Two-Mode AI Router (`AiClient` & `AIProviderRepository`)**: Works 100% offline against loopback servers (`OlliteRT`, `Ollama`, `llama.cpp`) or online over HTTPS against any OpenAI-compatible provider.
- **Structured Hardware Tool Pipeline (`BaiAgent` & `CommandExecutor`)**: Multi-step tool execution covering `/sdcard/` filesystem operations, Sub-GHz/IR/NFC synthesis & replay, Wi-Fi/BLE scans, BadUSB DuckyScript v3 authoring, and audited GitHub resource downloads.
- **Hands-Free `/voice` Conversation (`VoiceConversationController`)**: Typing `/voice` in Chat activates an on-device `SpeechRecognizer -> BaiAgent -> BaiTtsService` loop using neural offline Android Text-to-Speech voices; stops cleanly on `/voice stop` or spoken *"stop"* / *"hang up"*.
- **Prompt Studio (`PromptStudioEngine`)**: Per-session system prompt overrides, `/slash` controls (`/temp`, `/tokens`, `/json`, `/model`, `/save`, `/load`), `{{variable:default}}` template interpolation, draft undo/redo, and A/B snapshot comparison.
- **Camera & Image Inspection**: Captures hardware labels, PCBs, or remotes via scoped `FileProvider` cache paths for multimodal protocol analysis.
- **Fullscreen & Resizable Text Answers (`FullscreenTextAnswer.kt`)**: Any AI or text answer across Chat, Tactical Coach, Spectral Oracle, Payload Lab, Dojo, and Challenge Intel can be dragged vertically to resize, expanded in width, scaled with multiline `A-` / `A+` font-size buttons, or opened in a fullscreen reader with font-size `-` / `+`, monospace toggle, text selection, copy, and TTS.

---

## 3. 12-Tab Studio Hardware Workbench

| Studio Tab | Core Capabilities |
| :--- | :--- |
| **Forge (`AlchemyLabScreen`)** | Synthesize, preview, diff, and push `.sub`, `.ir`, `.nfc`, `.rfid`, DuckyScript `.txt`, and Evil Portal `.html` artifacts; browse the `/sdcard/` Loot Vault. |
| **Wireless (`WirelessOpsScreen`)** | Multi-format Bruce + phone Wi-Fi/BLE recon, De Bruijn fixed-code & 24-bit Princeton `.sub` generators, Universal 38 kHz IR sweep builder, WS2812 LED ring control, and raw Serial CLI console. |
| **Wi-Fi Atks (`WifiAttacksScreen`)** | Emergency Stop-All, Karma Attack, Target AP Deauth / Handshake / Clone / Verify, Deauth Flood, Enhanced Deauth (`All` / `Single Station` / `List`), Beacon SPAM, Evil Portal, Sniffer, ARP, NetCut, Channel Analyzer, Jam Detect, and WiFite. |
| **BLE Atks (`BleAttacksScreen`)** | BLE Spam (`All`, `Apple`, `Windows`, `Android Fast Pair`, `Samsung`) with timing/TX-power/MAC controls, BLE Suite HID exploits/floods/popups/PIN brute, BadBLE, BLE Keyboard/Media/Presenter/Ninebot, and iBeacon broadcaster. |
| **RFID/NFC (`RfidOpsScreen`)** | Native Bruce Beta `rfid` CLI (`read`, `write`, `clone`, `emulate`, `erase`, `info`, `save`, `loadfile`, `ndef`, `reset`, `autotest`) plus EMV, 125 kHz, SRIX, Amiibolink, Chameleon, and PN532 modes. |
| **All Tools (`BruceAllToolsScreen`)** | TV-B-Gone, IR Read/Jammer/TX, Sub-GHz ProtoPirate/RAW Record/Spectrum/Bruteforce/Jammer, nRF24 MouseJack/Sniff/Jammer/Attack, FM Broadcast/Hijack TA, BadUSB/U2F/iButton/Megalodon/QR, Wire (`UART`/`I2C`/`SPI`/`JTAG`/Multimeter), GPS Wardriving, and `BruceJS`. |
| **Oracle (`SpectralOracleScreen`)** | Offline `SubGhzParser` + `RawSubGhzDemodulator` OOK/pulse clustering paired with optional AI protocol & vulnerability analysis. |
| **Arsenal (`SignalArsenalScreen`)** | Searchable `/sdcard/` signal library, interactive pulse waveform canvas, RAW `.sub` silence trimmer, and one-tap transmit. |
| **Payloads (`PayloadLabScreen`)** | Guided multi-OS DuckyScript v3 generator and self-contained Evil Portal HTML builder. |
| **Tracker (`DeviceTrackerScreen`)** | Live multi-radio radar with `BleFingerprintClassifier` identifying AirTag/FindMy, SmartTag, Google Fast Pair, Tile, beacons, and repeat sightings stored in Room (`DeviceDatabase`). |
| **Challenges (`ChallengeIntelScreen`)** | Extracts structured CTF / lab targets, frequency bands, allowed actions, and rules of engagement from text or HTTPS pages. |
| **Buttons (`QuickActionsScreen`)** | User-customizable one-tap CLI and AI prompt macro tiles. |

---

## 4. Offline Manuals, Dojo, Coach & Encrypted MindMap

- **Searchable Offline Docs (`BruceDocsScreen`)**: Bundles the full BAI-Studio User Guide and 23 official Bruce Wiki manuals in `assets/bruce_docs/` with instant cross-doc search, GitHub `dev` sync, and offline TTS Read Aloud.
- **20-Tier Bruce Dojo (`DojoScreen`)**: Offline interactive drills covering RF physics, modulation, Wi-Fi/BLE protocols, NFC/RFID, BadUSB, BruceJS, and ESP32-S3 hardware.
- **Tactical Coach (`IntelligentCoachSheet`)**: Context-aware mentor sheet supporting 6 modes (`Socratic`, `Tactical`, `Psychology`, `Blue-Team`, `Critique`, `Drill`) with deterministic offline fallback (`CoachOfflineResponder`).
- **Encrypted MindMap Studio (`MindMapStudioDialog`)**: Interactive Tree/Radial/Org mind-map canvas with lossless Markdown outline import/export backed by AES-256-GCM encrypted storage.

---

## 5. Defense-in-Depth Security Controls

- **4-Tier Risk Engine (`RiskAssessor`, `PermissionService`, `DiffService`, `AuditService`)**: Categorizes every AI action into `Low`, `Medium` (inline unified diff approval), `High` (1.5s hold-to-confirm + optional hardware `IO0` click), or `Blocked` (protected system paths), recording every decision to a local Room audit log.
- **Biometric Enclave & `FLAG_SECURE` (`BiometricAuthManager`, `MainActivity`)**: Zero-timeout lock on background/screen-off with recents/screenshot shielding and full UI state continuity underneath.
- **Encrypted Secrets & SSRF Protection (`SecurePreferencesManager`, `BaiHttp`, `SecurityUtils`)**: Fail-closed AES-256-GCM credential & MindMap storage, cloud-backup exclusion, constant-time widget token verification, strict path sanitization, and DNS-rebinding/SSRF blocking on remote HTTPS fetches.
