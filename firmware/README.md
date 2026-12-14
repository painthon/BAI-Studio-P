# Bruce Firmware Integration: LilyGO T-Embed CC1101 & CC1101 Plus

This directory contains the firmware patches, pin definitions, and flashing guides for running **Bruce Firmware Beta** (`betaRelease` / `dev`) on both the **LilyGO T-Embed CC1101** (non-Plus) and **LilyGO T-Embed CC1101 Plus** as the hardware endpoint for **BAI-Studio**.

---

## 1. Hardware Pinout Reference (T-Embed CC1101 / Plus)

| Peripheral | ESP32-S3 GPIO | Bus / Protocol | Notes |
| :--- | :--- | :--- | :--- |
| **CC1101 CS** | `IO44` | SPI | Chip Select |
| **CC1101 GDO0 / CE** | `IO43` | Interrupt / Control | Packet handler line |
| **CC1101 MOSI** | `IO9` | SPI | Shared SPI bus |
| **CC1101 MISO** | `IO10` | SPI | Shared SPI bus |
| **CC1101 SCK** | `IO11` | SPI | Shared SPI bus |
| **ST7789 LCD CS** | `IO38` | SPI | Display Controller (320x170 IPS) |
| **ST7789 LCD DC** | `IO39` | GPIO | Data / Command select |
| **ST7789 LCD RST** | `IO40` | GPIO | Display Reset |
| **ST7789 LCD BL** | `IO41` | PWM | Display Backlight |
| **Rotary Encoder A**| `IO1` | Quadrature Input | Encoder Phase A |
| **Rotary Encoder B**| `IO2` | Quadrature Input | Encoder Phase B |
| **Rotary Encoder Key**| `IO0` | Active Low Input | Center-push click (used for BAI-Studio Hardware Approval) |
| **WS2812 LED Ring** | `IO7` | Single-wire RMT | 8x Addressable RGB LEDs |
| **PN532 NFC SDA** | `IO8` | I2C | Internal expansion I2C bus (`0x24`) |
| **PN532 NFC SCL** | `IO18` | I2C | Internal expansion I2C bus |
| **Power Management**| `IO4` / I2C | I2C | BQ25896 charger (`0x6B`) + BQ27220 fuel gauge (`0x55`) |
| **I2S Audio (Mic)** | `IO12`, `IO13`, `IO14` | I2S | ES7210 microphone |
| **I2S Audio (Spk)** | `IO15`, `IO16`, `IO17` | I2S | MAX98357A speaker amp |

---

## 2. Flashing Bruce Firmware Beta

### Option A: In-App USB-C OTG Flasher or Web Flasher (Easiest)
1. **Directly from BAI-Studio**: Open **Device -> Bruce Firmware Flasher**, choose **T-Embed CC1101** (or **T-Embed CC1101 Plus**), tap **Refresh** (fetches `betaRelease` from `BruceDevices/firmware`), connect via USB-C OTG, and tap **Flash Now**.
2. **Or via Browser**: Connect your LilyGO T-Embed to a computer using a USB-C data cable, open **[bruce.computer/flasher](https://bruce.computer/flasher)** in Chrome/Edge, select **Beta** for **LilyGO T-Embed CC1101** or **LilyGO T-Embed CC1101 Plus**, and flash.
3. Once complete, boot the device and enable the BLE API:
   * Navigate on device: `Config` -> `Advanced` -> `Toggle BLE API` -> **ON**.

### Option B: Build Bruce Beta (`dev`) from Source (with BAI-Studio Hooks)
To include the native rotary encoder hardware approval and WS2812 LED ring status engine:
1. Clone the Bruce firmware `dev` (beta) branch:
   ```bash
   git clone -b dev https://github.com/BruceDevices/firmware.git
   cd firmware
   ```
2. Copy `firmware/bruce_t_embed_patch/bai_bruce_hooks.cpp` and `bai_bruce_hooks.h` into Bruce's `src/` directory.
3. Build for T-Embed CC1101 (non-Plus) or CC1101 Plus:
   ```bash
   # Non-Plus:
   pio run -e lilygo-t-embed-cc1101 -t upload
   # Plus:
   pio run -e lilygo-t-embed-cc1101-plus -t upload
   ```

---

## 3. BAI-Studio Hardware Approval Workflow

When BAI-Studio issues a **High-Risk** action (such as `subghz_transmit`, `badusb_execute`, or `wifi_deauth`):
1. Android sends a structured request over BLE:
   ```text
   bai:approval_prompt <ACTION> <TARGET>
   ```
2. The T-Embed LCD switches to the BAI-Studio Approval Modal:
   * Action name & target path displayed in high contrast.
   * 8-LED WS2812 ring pulses amber.
3. **Physical Confirmation**:
   * **Press center rotary button**: Sends `[BAI:APPROVED]` -> action executes on hardware.
   * **Rotate knob (or timeout)**: Sends `[BAI:REJECTED]` -> action blocked safely.

---

## 4. WS2812 LED Ring Visual States

| State | LED Pattern | Meaning |
| :--- | :--- | :--- |
| **Idle** | Breathing Dark Blue | Connected and awaiting AI command |
| **AI Thinking** | Cyan Chase (Clockwise) | AI agent generating tool payload |
| **Executing** | Solid Green Pulse | Command active on device |
| **Transmitting RF**| Fast Violet Pulse | CC1101 Sub-GHz radio broadcasting |
| **Approval Required**| Pulsing Amber | Waiting for physical rotary knob click |
| **Blocked / Error** | Double Red Flash | Permission denied or command error |
