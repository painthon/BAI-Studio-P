# BAI-Studio Documentation Hub

Welcome to the documentation for **BAI-Studio** — the Android hardware command center and optional AI assistant for the **LilyGO T-Embed CC1101** (non-Plus) and **LilyGO T-Embed CC1101 Plus** running **Bruce Firmware Beta** (`betaRelease` / `dev`).

---

## Guides & Technical References

| Document | Audience | Contents |
| :--- | :--- | :--- |
| **[User Guide & Manual](USER_GUIDE.md)** | Operators & New Users | First-launch setup, BLE / Wi-Fi / USB-C OTG pairing, AI Chat & `/voice`, all 12 Studio hardware tabs, in-app Dojo/Coach/MindMap, USB-C firmware flashing, and troubleshooting. |
| **[Capabilities Reference](CAPABILITIES.md)** | Power Users & Evaluators | Feature matrix across Bruce Beta wireless tools, Sub-GHz/IR/NFC/RFID synthesis, offline signal intelligence, risk classification, and privacy controls. |
| **[System Architecture](architecture.md)** | Contributors & Security Reviewers | Package structure, multi-transport multiplexer (`USB -> Wi-Fi -> BLE`), AI tool-execution pipeline, Room persistence, and Android security model. |
| **[Unified AI Router](AI_ROUTER.md)** | AI & Local LLM Users | Configuration and telemetry details for `LOCAL` loopback models (`OlliteRT`, `Ollama`, `llama.cpp`) and `OPENAI_COMPATIBLE` HTTPS endpoints. |
| **[Firmware Integration Guide](../firmware/README.md)** | Firmware Builders | LilyGO T-Embed CC1101 (non-Plus) & CC1101 Plus GPIO pinout, flashing Bruce Beta (`dev`), and optional rotary-encoder (`IO0`) hardware approval hooks. |

---

## Open-Source Governance

- **[README](../README.md)** — Project overview and quick start
- **[CONTRIBUTING](../CONTRIBUTING.md)** — Development setup, code conventions, and pull request workflow
- **[SECURITY](../SECURITY.md)** — Responsible vulnerability disclosure and security scope
- **[LICENSE](../LICENSE)** — GNU Affero General Public License v3.0 (`AGPL-3.0`)
