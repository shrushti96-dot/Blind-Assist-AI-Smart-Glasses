# NEUROEDGE V2 — STAGE 5: PHYSICAL HARDWARE INTEGRATION & ENCLOSURE REQUIREMENTS

**Branch:** `v2-dev` (`main` untouched at `19f26f7a07ca527ccde3a33659950bef26ab41c5`)  
**Smartphone Host:** Redmi Note 14 Pro 5G (`24090RA29I`, Android 16, Dimensity 7300-Ultra, 8 GB Physical RAM)

---

## 1. ESP32-S3 (`DFR1154` v1.1 + `OV3660`) Integration Audit

### Software & Firmware Ready ([neuroedge_dfr1154_cam.ino](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/firmware/esp32_s3_dfr1154/neuroedge_dfr1154_cam.ino), [Esp32HttpCameraSource.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/camera/Esp32HttpCameraSource.kt))
- **Verified DFRobot `DFR1154` v1.1 OV3660 Pin Map:** `XCLK=5`, `PCLK=15`, `VSYNC=1`, `HREF=2`, `SIOD=8`, `SIOC=9`, `Y2..Y9=16,18,21,17,14,7,6,4`, `USER_LED=3`, `IR_LED=47` (held `LOW` cleanly at boot), `8 MB` OPI PSRAM required.
- **Stage 5 Firmware Hardening Applied:**
  - Tracks `currentFrameSize` and flushes one queued camera buffer when switching between `FRAMESIZE_VGA` (live obstacle alerts) and `FRAMESIZE_SXGA` (`?still=1` OCR) so stale buffered images are never returned.
  - Exposes `psram_found`, `free_psram`, `sta_ip`, `ap_ip`, and `rssi` in `GET /health`.
  - Adds `15 s` background STA Wi-Fi reconnect retry inside `loop()` alongside persistent SoftAP (`NeuroEdge-Cam`, `192.168.4.1`) and mDNS (`neuroedge-cam.local`, `_http._tcp`).
- **Android Transport & Fallback ([CameraRepositoryImpl.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/repository/CameraRepositoryImpl.kt)):**
  - Uses Android `NsdManager` to discover `neuroedge-cam` automatically over local Wi-Fi (no laptop required).
  - Automatically falls back to `PhoneCameraSource` (`CameraX`) whenever `ESP32_WIFI` is disconnected.

### Physical Connection & Flashing Blockers Observed on Windows Host
- `Get-CimInstance Win32_SerialPort` returned **0 attached COM ports** (`Win32_PnPEntity` showed only generic USB hubs/card reader).
- `arduino-cli`, `esptool`, and `idf.py` are not installed on the Windows host (`Get-Command` empty).
- **Status:** Firmware authoring & Android client are **IMPLEMENTED**; physical board verification, flashing, live Wi-Fi capture latency, reconnection stress test, and ESP32 -> Gemma inference are **BLOCKED** until the physical DFR1154 is plugged into USB-C and ESP32 toolchain is installed.

### Owner Instructions to Flash `DFR1154`
1. Connect DFRobot `DFR1154` to USB-C (hold `BOOT (GPIO 0)` while plugging in or tapping `RESET` if Windows fails to enumerate USB-CDC COM port).
2. Install **Arduino IDE 2.x** (or `arduino-cli`) with `esp32` board package (`>= 3.x`), set:
   - **Board:** `ESP32S3 Dev Module`
   - **PSRAM:** `OPI PSRAM`
   - **Flash Size:** `16MB (128Mb)`
   - **USB CDC On Boot:** `Enabled`
3. Update `STA_SSID` / `STA_PASS` in `firmware/esp32_s3_dfr1154/neuroedge_dfr1154_cam.ino` to your Redmi hotspot credentials, upload, verify `NeuroEdge DFR1154 ready: cam=1 psram=...` on `115200` baud Serial Monitor, and enable the Redmi hotspot.

---

## 2. ZOSMIC Bluetooth Audio Glasses Integration Audit

### Android Implementation Status ([AndroidMediaButtonGlassesHandler.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/hardware/AndroidMediaButtonGlassesHandler.kt), [CentralAudioArbitrator.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/CentralAudioArbitrator.kt))
- `AudioDeviceCallback` tracks `TYPE_BLUETOOTH_A2DP`, `TYPE_BLUETOOTH_SCO`, `TYPE_BLE_HEADSET`, and `TYPE_BLE_SPEAKER` dynamically.
- API 31+ `AudioManager.setCommunicationDevice(...)` helper targets Bluetooth HFP/BLE headset mic when BT mic routing is enabled; `MediaSession` listens for `KEYCODE_MEDIA_PLAY_PAUSE` / `KEYCODE_HEADSETHOOK` / `KEYCODE_MEDIA_STOP`.

### Physical Status Observed on Redmi
- `CompanionControlsScreen` screenshot (`stage41_swipe_open.png`) and `dumpsys bluetooth_manager` confirm **no bonded/connected ZOSMIC glasses** during this run (`Glasses: Disconnected`).
- **Status:** Speaker output, glasses mic vs phone mic HFP routing, barge-in over Bluetooth, Google Maps turn audio over BT, carrier call handoff, reconnect behavior, physical media-button capability, and simultaneous ESP32 Wi-Fi + BT coexistence are **BLOCKED** until physical glasses are powered on and paired with the Redmi.

---

## 3. STEP 10 — Physical Design & Enclosure Measurements

Do **not** fabricate permanent enclosures before validating optical downward tilt (`12°–15°`), continuous thermal rise, and Wi-Fi RF clearance on the live hardware.

### Confirmed Reference Dimensions vs. Pending Bench Measurements
| Component | Property / Requirement | Verified Specification or Bench Status |
|---|---|---|
| **Redmi Note 14 Pro 5G** | Physical RAM / Free Storage | Verified: `7,606,940 kB` (`8 GB` tier), `227G` user data (`83G` free), `USB-C` |
| **DFR1154 ESP32-S3 Board + OV3660** | PCB Dimensions (`L × W`) & Sensor | Spec: `42 mm × 42 mm` PCB, `OV3660` `160°` lens (`>= 1.5 mm` bezel clearance); **exact thickness with lens/heatsink & total grams pending caliper/scale measurement** |
| **ZOSMIC Glasses Temples** | Temple Width, Thickness & Temple Balance | **Pending physical caliper & mass measurement when paired** |
| **External USB Power Supply** | Battery Wh/mAh, Size, Mass, Continuous Draw | Recommended `3,000–5,000 mAh` collar/pocket pack + `90°` light USB-C tether; **exact mA/watt draw & surface temp (°C) under `/capture` Wi-Fi load pending USB power-meter test** |
| **Enclosure Mounting Constraints** | Optical Angle & Venting | Fixed **`12°–15°` downward pitch** so floor obstacles (`1–4 m`) and overhead hazards stay centered; top/side vents over ESP32 shield + OPI PSRAM; recessed cutout for `GPIO 0 (BOOT)` & `GPIO 3` LED; `GPIO 47` IR LEDs kept `LOW` for daytime battery/heat |
