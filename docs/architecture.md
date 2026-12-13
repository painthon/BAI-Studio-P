# BAI-Studio System Architecture

> **Navigation**: [Documentation Hub](README.md) • [User Guide & Manual](USER_GUIDE.md) • [Capabilities Reference](CAPABILITIES.md) • **System Architecture** • [AI Router](AI_ROUTER.md)

## 1. High-Level Architecture

BAI-Studio is a single-module Android application written in **Kotlin** with **Jetpack Compose**, **Hilt** dependency injection, **Coroutines / StateFlow**, **Room**, **DataStore**, **OkHttp**, and **AndroidX Security Crypto**.

```mermaid
flowchart TB
    subgraph UI["UI Layer (com.bai.studio.ui)"]
        Main["MainActivity + BiometricLockScreen (FLAG_SECURE)"]
        Chat["ChatScreen + /voice + PromptComposerKit"]
        Studio["StudioHostScreen (12 Hardware & Recon Tabs)"]
        Ops["DeviceScreen • FileBrowserScreen • AuditScreen • SettingsScreen"]
        Learn["BruceDocsScreen • DojoScreen • IntelligentCoachSheet • MindMapStudioDialog"]
    end

    subgraph Domain["Domain Layer (com.bai.studio.domain)"]
        Agent["BaiAgent + BaiToolExecutor"]
        Exec["CommandExecutor"]
        Safety["RiskAssessor • PermissionService • DiffService • AuditService"]
        RF["SubGhzPayloadGenerator • IrPayloadGenerator • RawSubGhzDemodulator"]
        Net["BaiHttp (HTTPS + SSRF/DNS Guard + Bounded Reads)"]
    end

    subgraph Data["Data, AI, Hardware & Security Layer"]
        AI["AIProviderRepository + AiClient (LOCAL / OPENAI_COMPATIBLE)"]
        Mux["BruceTransportMultiplexer (USB CDC -> Wi-Fi -> BLE GATT)"]
        Proto["BruceProtocol + BruceFileSystem + Esp32UsbFlasher"]
        Store["Room (BaiStudioDatabase, DeviceDatabase) + DataStore + SecurePreferencesManager"]
    end

    UI --> Domain
    UI --> Data
    Domain --> Data
```

---

## 2. Package Layout (`app/src/main/java/com/bai/studio/`)

| Package | Responsibility |
| :--- | :--- |
| `ai/` | `AiClient` (OpenAI-compatible REST + SSE streaming + native loopback Ollama fallback), `AIProviderRepository`, `AIModels`, `BaiAgent`, `BaiToolExecutor`, `BaiPrompts`, `PayloadPrompts`, `ChallengeExtractor`, and `SecurityHttpExtensions`. |
| `ble/` | `BaiBleService` (foreground BLE & USB serial service), `BruceBleTransport`, `BruceWifiClient`, `BruceTransportMultiplexer`, `BruceProtocol` (validated Bruce Serial CLI builders & multi-format output parsers), `BruceFileSystem`, and `AndroidWifiScanner`. |
| `data/` | `SettingsStore` (Preferences DataStore), `BaiStudioDatabase` (chat messages, permissions, audit trail), `DeviceDatabase` & `DeviceRepository` (`BleFingerprintClassifier` tracker sightings), `BruceDocsRepository`, `BruceDojoCatalog`, `CoachModelsAndEngine`, `PromptStudioEngine`, and `MindMapManagerStore`. |
| `di/` | Hilt singleton wiring (`AppModule`). |
| `domain/` | `CommandExecutor`, `RiskAssessor`, `PermissionService`, `DiffService`, `AuditService`, `BaiHttp`, RF/IR parsers & payload synthesizers (`SubGhzProtocols`, `PwnagotchiProtocol`, `RawSubGhzDemodulator`). |
| `firmware/` | `BruceReleaseService` (GitHub `betaRelease` discovery), `Esp32BootloaderProtocol` (SLIP framing), and `Esp32UsbFlasher`. |
| `security/` | `BiometricAuthManager` (`BIOMETRIC_STRONG | DEVICE_CREDENTIAL`), `SecurePreferencesManager` (StrongBox/AES-256-GCM `EncryptedSharedPreferences`), and `SecurityUtils` (path/CLI/filename sanitization). |
| `ui/` | Compose theme & executive shell (`ExecutiveShellChrome`, `BaiDesignSystem`), 12 Studio screens & ViewModels, `VoiceConversationController`, `MindMapStudioDialog`, `IntelligentCoachSheet`, `ApprovalDialog`, and `DiffViewer`. |
| `voice/` | `BaiTtsService` (offline Android neural TTS reader) and `SpeechRecognitionHelper`. |
| `widget/` | `SignalWidget` (authenticated home-screen quick-TX receiver) and `SignalWidgetConfigActivity` (biometric-gated widget setup). |

---

## 3. AI Command & Safety Pipeline

Every AI tool call passes through a deterministic validation and consent pipeline before touching hardware:

```mermaid
sequenceDiagram
    participant User
    participant Agent as BaiAgent / AiClient
    participant Risk as RiskAssessor + SecurityUtils
    participant Gate as ApprovalDialog / Hardware IO0
    participant Mux as BruceTransportMultiplexer
    participant Audit as AuditService (Room)

    User->>Agent: Natural language or /voice request
    Agent->>Risk: Parsed Command(action, sanitized args)
    Risk-->>Agent: RiskLevel (LOW | MEDIUM | HIGH | BLOCKED)
    alt BLOCKED
        Agent-->>User: Deny (requires explicit protected-path unlock)
    else MEDIUM or HIGH
        Agent->>Gate: Show unified file diff or 1.5s hold-to-confirm (+ optional IO0)
        Gate-->>Agent: Approved / Rejected
    end
    Agent->>Mux: Dispatch via USB -> Wi-Fi -> BLE
    Mux-->>Agent: Genuine hardware response / error
    Agent->>Audit: Record action, risk level, approval source & outcome
    Agent-->>User: Render result (and speak reply if /voice active)
```

---

## 4. Security Architecture

1. **At-Rest Data Protection**:
   - API keys, widget HMAC/auth tokens, and MindMap documents are encrypted with AES-256-GCM (`EncryptedSharedPreferences`) and fail closed rather than degrading to plaintext storage.
   - `android:allowBackup="false"`, `backup_rules.xml`, and `data_extraction_rules.xml` exclude databases, preferences, and internal files from cloud backup and USB/device-to-device transfer.
2. **Network & SSRF Isolation**:
   - `network_security_config.xml` permits cleartext HTTP/WS at the OS policy layer so Bruce Wi-Fi Direct Link can connect to any arbitrary LAN/STA/AP IP (since Android XML config does not support IP CIDR ranges), while `BaiHttp.client(allowCleartext = false)` enforces TLS-only (`ConnectionSpec.MODERN_TLS` / `COMPATIBLE_TLS`) and `BaiHttp.validateRemoteUrl()` enforces HTTPS + public-DNS SSRF protection for remote downloads and scrapes.
   - `BaiHttp.validateRemoteUrl` + `publicOnlyDns` enforce HTTPS, reject loopback/private/link-local/multicast/`.local` targets at both URL-parse and DNS-resolution time, disable automatic cross-protocol redirects, and cap response sizes via `readBoundedBytes`.
3. **Command & Path Sanitization**:
   - `BruceProtocol.validateStoragePath` and `SecurityUtils` reject directory traversal (`..`), null bytes, control characters, and shell metacharacters across all CLI commands and `/sdcard/` file operations.
4. **Release Build Hardening**:
   - Release builds enable R8 code shrinking, obfuscation, and resource shrinking (`isMinifyEnabled = true`, `isShrinkResources = true`), strip `Log.v` / `Log.d` / `Log.i` calls from bytecode so hardware MACs and CLI commands never leak to `logcat`, and load signing keys strictly from untracked `local.properties` or CI secrets.
