# NEUROEDGE V2 — STAGE 4: PRODUCT ACCELERATION REPORT

**Branch:** `v2-dev` (`main` untouched at `19f26f7`)  
**Target Physical Device:** Redmi Note 14 Pro 5G (`24090RA29I`, MediaTek Dimensity 7300-Ultra, 8 GB Physical RAM, Android 16, HyperOS 3.0.305.0)  
**Latest Verified Build (`DashboardScreen` nested-scroll fix):** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`  
- **Size:** `82,405,240` bytes  
- **SHA-256:** `7e107fc846a036b35af7af8204a4ec7162488f8b134f1cea6148de77d5dc8950`  
- **Unit Tests:** `71 total, 0 failed, 0 skipped` (`.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon --stacktrace`)

---

## 1. Workstream Implementation Summary (A–M)

| Workstream | Scope & Engineering Changes | Key Files |
|---|---|---|
| **A — Human-Centred Assistive Home** | Redesigned primary home to a minimal single-mic layout (`NeuroEdge`, `Your intelligent companion`, `Ready whenever you need me`, `220.dp` teal `#80B8A8` `Talk to me` circle, `Tap once to start`, `Speak naturally in your language`, `Swipe up for more` + nested-scroll overscroll + clickable affordance + TalkBack custom action). Moved secondary tools, Connected Devices (`Glasses`, `Camera`, Operating Mode), Developer Speech & Audio Diagnostics, and Team NeuroEdge credits (`Samarth Kale`, `Shrushti Shinde`, `Shrikant Kudale`) to `CompanionControlsScreen`. | `DashboardScreen.kt`, `CompanionControlsScreen.kt`, `NavigationKeys.kt`, `Navigation.kt` |
| **B — Interruption-Aware Continuous Voice (Barge-In)** | Single coordinated `AudioRecord` (`VOICE_RECOGNITION`) with hardware `AcousticEchoCanceler` + `NoiseSuppressor`. Added `awaitBargeInOrCaptureWithRingBuffer(...)` using a `1.2 s` circular pre-roll ring buffer (`19,200` shorts), `260 ms` speaker-echo baseline calibration, `7`-frame (`140 ms`) sustained speech threshold, zero Whisper execution during TTS playback, and non-interruptible `AudioPriority.EMERGENCY` protection + tactile `interruptAndListen(...)` cancellation of non-emergency speech. | `LocalPcmRecorder.kt`, `AndroidLocalPcmRecorder.kt`, `SpeechRecognitionManager.kt`, `DefaultSpeechRecognitionManager.kt`, `AssistantSessionStateMachine.kt`, `DashboardViewModel.kt` |
| **C — Gemma Multimodal Engine & Camera Grounding** | Upgraded `GemmaVisualAiEngine` prompts for structured room layout, signs, garments/patterns/buttons, and honest legibility boundaries on handwriting (`gemma-4-E2B-it.litertlm`, `litertlm-android:0.20.1`). `VisualPipelineCoordinator` always captures a fresh frame per question while maintaining a bounded `2`-turn short visual context. Confirmed `2,588,147,712`-byte `gemma-4-E2B-it.litertlm` (`SHA-256: 181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c`) already resides in Google AI Edge Gallery's scoped external storage on the Redmi, ready for user SAF import into `files/vision_models/` without bypassing Android app sandbox restrictions. | `GemmaVisualAiEngine.kt`, `VisualPipelineCoordinator.kt` |
| **D, E, F — Natural Hybrid Routing, Live Facts Boundary & EN/HI/MR Phrasing** | Extended `VoiceCommandRouter` for messy/broken grammar (`"take me mall near"`, `"What there front me?"`, `"Call help my family"`, `"मुझे नजदीक अस्पताल जाना है"`, `"माझ्या समोर काय आहे बघ"`, `"companion controls"` / `"open menu"`) and `LiveKnowledgeQuestion` classification. Enforced honest offline live-facts refusal when disconnected; refined conversational responses (`"I'm listening."`, `"Let me check."`, `"I've opened directions to ... in Google Maps for you."`) across EN/HI/MR via `UnifiedLanguageManager`. | `VoiceCommandRouter.kt`, `AssistantSessionStateMachine.kt` |
| **G — Consented Automated Emergency SOS** | Timestamped `EMERGENCY SOS (YYYY-MM-DD HH:MM)` SMS with GPS link + Call Priority Contact #1 + sequential `callNextContact()` escalation (`Call Next Priority Contact (#2+)` button in `SosScreen`). Documents Android platform limitation that third-party apps cannot reliably intercept carrier busy/unanswered call states programmatically without privileged carrier APIs. | `SosViewModel.kt`, `SosScreen.kt` |
| **H — My People (Face Recognition Boundary)** | Kept `FamilyListScreen` accessible under Companion Controls as **"My People"** with explicit labeling that offline `MobileFaceNet` weights are not yet bundled (`FaceEmbeddingPipelineImpl.isModelLoaded = false`), and prevented Gemma from guessing names for unverified individuals. | `FamilyListScreen.kt`, `FaceEmbeddingPipelineImpl.kt` |
| **I — Overhead / Upper-Body Obstacle Alerts** | Updated `ObstacleAlertMonitor` so elevated bounding boxes (`box.top < 0.42f && box.bottom < 0.72f`) announce spatial elevation warnings (`"overhead ahead"`, `"सामने ऊंचाई पर"`, `"समोर उंचावर"`). Evaluated COCO-90 taxonomy gap: standard COCO lacks dedicated stairs, curbs, potholes, wet-floor, and overhanging-branch classes — see Section 6 for planned custom dataset augmentation. | `ObstacleAlertMonitor.kt` |
| **J — DFRobot ESP32-S3 (`DFR1154` v1.1 + `OV3660`) Firmware & Auto-Discovery** | Authored `neuroedge_dfr1154_cam.ino` with verified DFR1154 OV3660 pinout (`XCLK=5`, `SIOD=8`, `SIOC=9`, `VSYNC=1`, `HREF=2`, `PCLK=15`, `Y2..Y9=16,18,21,17,14,7,6,4`, `LED=3`), `8 MB` OPI PSRAM, simultaneous `WIFI_AP_STA` (`NeuroEdge-Cam` SoftAP + phone-hotspot STA coexistence), `/health` JSON telemetry, `/capture` JPEG endpoint, and mDNS `neuroedge-cam.local` (`_http._tcp`). Implemented `Esp32HttpCameraSource` using Android `NsdManager` auto-discovery and automatic fallback to `PhoneCameraSource` inside `CameraRepositoryImpl`. | `firmware/esp32_s3_dfr1154/neuroedge_dfr1154_cam.ino`, `firmware/esp32_s3_dfr1154/README.md`, `Esp32HttpCameraSource.kt`, `CameraRepositoryImpl.kt` |
| **K — Bluetooth Glasses Audio Routing (`ZOSMIC`)** | Added `preferBluetoothScoMicrophone(enabled: Boolean)` in `WakeWordAndGlassesContracts` / `AndroidMediaButtonGlassesHandler` using Android API 31+ `AudioManager.setCommunicationDevice(...)` targeting `TYPE_BLE_HEADSET` / `TYPE_BLUETOOTH_SCO`, alongside existing `AudioDeviceCallback` and `MediaSession` hardware-button listeners. | `WakeWordAndGlassesContracts.kt`, `AndroidMediaButtonGlassesHandler.kt` |
| **L & M — Adaptive RAM Governance, BOM & Enclosure Spec** | Added `DeviceOperatingMode` (`ESSENTIAL_LOCAL`, `ENHANCED_LOCAL_GEMMA`, `ONLINE_HYBRID`) inside `SystemResourceGovernor` gating Gemma on physical `totalMem >= 5,500 MB` and `availMem >= 1,600 MB` (never counting virtual RAM). Documented hardware BOM, cloud economics, and wearable enclosure constraints below. | `SystemResourceGovernor.kt`, `docs/V2_STAGE_4_PRODUCT_ACCELERATION.md` |

---

## 2. Honest Verification Matrix

### PHYSICALLY VERIFIED (On Redmi Note 14 Pro 5G + `v2-dev`)
1. **Single-Mic Minimal Assistive Home UI:** Rendered screenshot verified dark `#0B0B0F` background, `NeuroEdge / Your intelligent companion` header, `Ready whenever you need me`, large `#80B8A8` circular `Talk to me` mic button, `Tap once to start`, `Speak naturally in your language`, and `Swipe up for more` footer.
2. **Hardware Echo Cancellation, Noise Suppression & Live Mic Capture (`task-2405` Logcat):**
   - `14:07:56.483` Assistant session started (`autoDetect=true fallback=en-IN continuous=true`)
   - `14:07:56.610` Spoken greeting queued offline (`"I'm listening."`)
   - `14:07:59.042` `NeuroEdgePcm: Attached audio effects aec=true ns=true` (confirmed physical AEC + NS attached to `AudioRecord`)
   - `14:07:59.065` Microphone capture confirmed started
   - `14:07:59.869` Voice onset at `1359 ms` (`rms=974`, `peak=3253`, `thr=210`)
   - `14:08:03.616` Auto-stopped on `1506 ms` trailing silence (`spoken=3748 ms`, `peak=5513`)
   - `14:08:06.089` Spoken status queued offline (`"Let me check."`)
3. **Baseline Core Capabilities Carried Forward (from verified `Stage 3.2` on Redmi):**
   - Offline CameraX rear capture (`29.4 FPS`), EfficientDet-Lite0 INT8 (`98–175 ms` warm / `284 ms` cold), ML Kit OCR v2 (`483–1057 ms`), Android Offline TTS (`en-IN`, `hi-IN`, `mr-IN`), `ggml-tiny-q5_1.bin` (`32,152,673` bytes) preserved across updates, Emergency SMS + Priority Contact Call #1, Google Maps walking navigation.
   - Startup Redmi resource envelope (`Stage 3` / `3.2`): Physical `MemTotal 7,606,940 kB` (`~7.25 GiB`), idle `PSS 247,909 kB` (`~242 MB`), `RSS 361,720 kB` (`~353 MB`), `Thermal: Nominal (0)`.

### IMPLEMENTED & UNIT-TESTED (Needs Interactive Human / Physical Run Before Full Sign-Off)
- **Full-Duplex Barge-In Accuracy & False-Interruption Rate During TTS Playback:** Unit tests verify `AssistantSessionStateMachine` & router logic; live acoustic interruption latency and speaker-echo false-positive rate with phone speakers vs. BT glasses still need quiet/noisy human speech testing after final APK install.
- **Swipe-Up `nestedScroll` Gesture to `CompanionControlsScreen`:** An earlier Stage 4 ADB swipe test (`stage4_companion_controls.png`) on build `67d24246...` caught that inner `verticalScroll` absorbed vertical drags before `pointerInput(detectVerticalDragGestures)`. Replaced with `Modifier.nestedScroll` overscroll detection in `DashboardScreen.kt` and rebuilt cleanly (`7e107fc8...`); physical ADB install and swipe verification are pending USB reconnection (`adb devices -l` showed no attached device after the rebuild).
- **Gemma-4-E2B-it Live On-Device Inference (`gemma-4-E2B-it.litertlm`):** Code pipeline & verified artifact (`2,588,147,712` bytes, SHA-256 `18193810...` already on device inside Google AI Edge Gallery) are confirmed; user SAF import (`Settings -> Import Gemma Model` from user-accessible `/sdcard/Download/`) is required to execute non-sandbox-violating cold/warm `Gemma-4-E2B-it` inference and measure peak RAM on Redmi.
- **Live Cloud Hybrid STT (`Sarvam saaras:v4`):** Code ready; `SARVAM_PROXY_URL` / `SARVAM_API_KEY` remain intentionally absent from Git and `local.properties` until the project owner supplies credentials.

### BLOCKED ON EXTERNAL HARDWARE (Honest Gaps)
- **DFRobot ESP32-S3 (`DFR1154`) USB Flashing & Live Wi-Fi Streaming:** Host PC returned zero USB serial ports (`Get-CimInstance Win32_SerialPort` empty). Firmware could not be flashed or physically benchmarked over Wi-Fi; requires physical USB-C connection and Arduino compilation/flash by owner.
- **ZOSMIC Bluetooth Glasses Hands-Free Audio Routing:** Sunglasses were not paired/tested in this session; `TYPE_BLE_HEADSET` / `TYPE_BLUETOOTH_SCO` mic routing, battery drain, and physical barge-in echo behavior remain unverified until paired with Redmi.
- **Enrolled Face Recognition (`MobileFaceNet`):** `FaceEmbeddingPipelineImpl` stays `isModelLoaded = false` until compatible INT8 MobileFaceNet `.tflite` weights are validated and bundled.

---

## 3. Model Provenance, Licenses & Smartphone Compatibility Tiers

| Component | Artifact / Version | License | Commercial / Redistribution Note |
|---|---|---|---|
| **Whisper Multilingual Tiny** | `whisper.cpp v1.9.6` / `ggml-tiny-q5_1.bin` (`32.15 MB`) | **MIT License** | Commercial/non-commercial redistribution permitted; preserve MIT copyright notice. |
| **Gemma-4-E2B-it + LiteRT-LM** | `gemma-4-E2B-it.litertlm` (`2.59 GB`) / `litertlm-android:0.20.1` | **Apache-2.0** | Commercial redistribution permitted under Apache-2.0; retain license/notice files. |
| **EfficientDet-Lite0 INT8 + LiteRT** | Bundled `assets/models/efficientdet_lite0_int8.tflite` (`4.60 MB`) / `litert:2.4.1` | **Apache-2.0** | Bundled in APK; include Apache-2.0 license/notice on release. |
| **ML Kit Text Recognition v2 & Face Detection** | Google Play / Bundled AAR (`16.0.1`, `16.1.6`) | **Google APIs ToS / ML Kit Terms** | Allowed inside Android app; do not redistribute extracted model blobs separately. |
| **Android On-Device STT & System TTS** | OS / Google Speech Services (`en-IN`, `hi-IN`, `mr-IN`) | **Android System License** | Free OS service; zero token fees. |
| **Sarvam AI (`saaras:v4`) & Gemini (`gemini-2.5-flash-lite`)** | Cloud REST APIs (Optional) | **Commercial Cloud API ToS** | Strictly optional fallback; zero mandatory dependency. |

### Smartphone RAM Tiers (`DeviceOperatingMode` in `SystemResourceGovernor.kt`)
- **4 GB Physical RAM Phones (`ESSENTIAL_LOCAL`):** `totalMem < 5,500 MB` -> disables `gemma-4-E2B-it` automatically. Runs CameraX + EfficientDet-Lite0 INT8 + ML Kit OCR + Whisper/Android EN STT + Android TTS + SOS offline.
- **6 GB Physical RAM Phones (`ESSENTIAL_LOCAL` / Conditional `ENHANCED_LOCAL_GEMMA`):** `totalMem >= 5,500 MB` permits Gemma only if live free physical RAM `availMem >= 1,600 MB` and `!isLowMemory`; automatically drops back under background pressure.
- **8 GB+ Physical RAM Phones (Redmi Note 14 Pro 5G, Dimensity 7300-Ultra, `7,606,940 kB` physical):** Full `ENHANCED_LOCAL_GEMMA` (once `.litertlm` imported via SAF) or `ONLINE_HYBRID` (when internet + Sarvam proxy configured). Virtual memory extension (`+4 GB`) is strictly ignored.

---

## 4. Product Safety Limitations (Mandatory User Disclosures)

1. **Not a Primary Mobility Aid:** Computer vision camera latency (`~100–350 ms` object detection), lighting glare, motion blur, and monocular 2D bounding boxes **cannot replace a white cane or guide dog**. Distances are never fabricated in meters unless calibrated hardware sensing exists.
2. **Staircases, Curbs & Potholes:** COCO-90 `efficientdet_lite0_int8.tflite` does not contain stair, curb, open-drain, or pothole classes; drop-offs and subtle floor hazards cannot be assumed detectable until a specialized fine-tuned hazard detector is integrated and field-validated.
3. **Emergency Calling & Carrier Behavior:** Android prevents third-party apps from programmatically detecting carrier busy/unanswered call states after handing off to the telecom dialer. NeuroEdge automates timestamped SMS dispatch + Contact #1 call attempt and offers an accessible **Call Next Priority Contact (#2+)** action if #1 does not connect.
4. **People Identification:** Until `MobileFaceNet` weights are integrated, NeuroEdge **refuses** to guess names via VLM/LLM prompting to prevent false familiarity errors.
5. **Cloud Accuracy & Privacy:** Spoken transcripts are routed to Sarvam only when user-enabled, online, VAD-verified (silence discarded locally), and within daily/monthly quotas; proxy `backend/sarvam_proxy/main.py` avoids persisting raw audio or transcripts.

---

## 5. Estimated Hardware BOM & Recurring Operating Costs

### Prototype Wearable Kit BOM (Per Unit — Single-Unit Maker Estimate)
| Item | Specification | Est. Unit Cost (INR) | Est. Unit Cost (USD) | Notes |
|---|---|---|---|---|
| **Camera Compute Module** | DFRobot `DFR1154` ESP32-S3 AI Camera V1.1 (`OV3660`, 8 MB OPI PSRAM, 16 MB Flash) | ₹1,600 – ₹2,200 | \$18 – \$25 | Direct Wi-Fi camera; zero Raspberry Pi |
| **Audio Sunglasses** | `ZOSMIC` Bluetooth audio glasses (or equivalent open-ear BT temple frames) | ₹1,800 – ₹3,000 | \$20 – \$35 | Dedicated internal battery |
| **External Power Supply & Cable** | Compact `3,000–5,000 mAh` 5V pocket power bank + right-angle `90°` light USB-C braided cable | ₹600 – ₹900 | \$7 – \$11 | Pocket/collar clipped to keep temple weight minimal |
| **Enclosure & Temple Clip** | 3D-printed matte PETG/ASA vented housing (`~15–20 g` filament) + M2 hardware / silicone pad | ₹150 – ₹300 | \$2 – \$4 | Prevents temple sag |
| **Smartphone** | User's existing Android 13–16 phone (4 GB–8 GB+ RAM, e.g. Redmi Note 14 Pro 5G) | ₹0 incremental | \$0 incremental | Existing daily device |
| **Total Incremental Accessory Kit** | *(Excludes user's smartphone)* | **₹4,150 – ₹6,400** | **~\$47 – \$75** | Highly affordable assistive add-on |

### Recurring Cloud Cost Envelope
- **Pure Offline / Local-First Mode (`LOCAL_ONLY_FREE`):** **₹0 / \$0 per month** (Android EN STT + Whisper Tiny + EfficientDet + ML Kit OCR + Gemma SAF + Android TTS).
- **Capped Hybrid Mode (`LOCAL_FIRST_HYBRID` Defaults):**
  - **Sarvam AI `saaras:v4`:** `~₹0.49/min` PAYG; capped at `1,800 s` (`30 min`) / month -> **≤ ₹14.70/month** (`~\$0.16/month`).
  - **Gemini `gemini-2.5-flash-lite` fallback:** Capped at `150` calls / month -> **< \$0.02/month** (`< ₹2/month`).

---

## 6. Enclosure Design, Thermal & Custom Hazard Roadmap

### Physical Mounting & Enclosure Requirements (`DFR1154` `42 mm × 42 mm` Module)
- **Weight & Center of Mass:** Because `DFR1154` (`42 mm × 42 mm` PCB) sits on one temple or nose-bridge side, housing power externally via a flexible right-angle USB-C cable routed along the temple arm to a collar/shirt-pocket battery pack removes lithium-cell mass from the glasses frame.
- **Camera Optical Alignment (`OV3660` 160° Wide-Angle):** Mount with a fixed **`12°–15°` downward pitch** relative to horizontal eyeline so walking-path obstacles (`~1 m–4 m` ahead) AND upper-body/overhead hazards stay inside the central frame without neck strain. Maintain `>= 1.5 mm` unobstructed bezel clearance around the `160°` lens to eliminate vignetting.
- **Thermal Venting & Ingress Protection:** Expose dorsal/lateral ventilation slots over the ESP32-S3 shield + OPI PSRAM while shielding upward crevices against light rain/sweat (`~IP52` target using snap-fit matte PETG/TPU gasket), plus mechanical recessed button/cutout access for `GPIO 0 (BOOT)` and light-pipe window for `GPIO 3` status LED.
- **IR Safety Notice:** `DFR1154` onboard IR LEDs (`GPIO 47`) remain OFF by default during daytime outdoor use (`IR_LED_PIN = 47` held LOW in `neuroedge_dfr1154_cam.ino`) to save battery and prevent unnecessary heat.

### Custom Mobility Hazard Dataset Plan (Post-COCO-90)
To upgrade obstacle detection past generic COCO classes (`person`, `chair`, `car`, `bicycle`), train a lightweight `320×320` INT8 detector (YOLOv8n INT8 or EfficientDet-Lite1 INT8) on Indian street/indoor mobility hazards:
1. **Target Classes (10–12 Priority Classes):** `descending_stairs`, `ascending_stairs`, `curb_drop`, `pothole`, `open_drain`, `low_hanging_branch`, `bollard_pole`, `parked_two_wheeler`, `glass_door_frame`, `wet_floor_sign`, `stray_animal`, `pedestrian`.
2. **Collection & Validation Protocol:** Real phone + OV3660 160° captures across daylight, indoor corridor lighting, and evening street lamps (`> 5,000` annotated frames with strict train/val scene separation), requiring `>= 85%` recall on `descending_stairs` / `open_drain` before spoken hazard promises are enabled.
