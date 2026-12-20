# NEUROEDGE V2 — STAGE 5
## Intelligent ESP32 Camera Integration, Adaptive Image Quality, and Low-Light Assistance

**Branch:** `v2-dev` (baseline `main` preserved untouched at `19f26f7a07ca527ccde3a33659950bef26ab41c5`)  
**Previous Verified Firmware Commit:** `b848471a313098fff292db39f719e5da0a669f38`  
**Status:** Production ESP32-S3 firmware flashed and physically benchmarked on `COM3`; consolidated Android APK compiled and passing `77/77` unit tests; live Redmi-to-ESP32 Wi-Fi + Cellular end-to-end tests pending physical Redmi ADB attachment (`adb devices -l` empty).

---

## 1. Workstream A — Preserved Demo & Separate Production Firmware

- **Preserved Standalone Demo & V1 Firmware:**
  - [firmware/esp32_s3_dfr1154_pio/](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/firmware/esp32_s3_dfr1154_pio/)
  - [firmware/esp32_s3_dfr1154_demo/](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/firmware/esp32_s3_dfr1154_demo/)
  - [firmware/esp32_s3_dfr1154/](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/firmware/esp32_s3_dfr1154/)
- **New Production Firmware Project:**
  - [firmware/esp32_s3_dfr1154_prod/platformio.ini](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/firmware/esp32_s3_dfr1154_prod/platformio.ini) (`espressif32@6.9.0`, `esp32-s3-devkitc-1`, `arduino`, `qio_opi` OPI PSRAM, `16MB` Flash, `huge_app.csv`, `COM3`, `115200` baud)
  - [firmware/esp32_s3_dfr1154_prod/src/main.cpp](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/firmware/esp32_s3_dfr1154_prod/src/main.cpp)
- **Verified DFR1154 OV3660 GPIO Mapping:**
  - `XCLK=5`, `SIOD=8`, `SIOC=9`, `VSYNC=1`, `HREF=2`, `PCLK=15`, `Y2..Y9=16,18,21,17,14,7,6,4`, `USER_LED=3`, `FUTURE_WHITE_LED_GPIO=-1` (explicitly disabled).
- **Preserved Android Experience:** Single-microphone Assistive Home ([DashboardScreen.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardScreen.kt)), Companion Controls, Team NeuroEdge credits (`Samarth Kale`, `Shrushti Shinde`, `Shrikant Kudale`), saved addresses, emergency contacts, Whisper (`ggml-tiny-q5_1.bin`), and offline Android TTS are preserved.

---

## 2. Workstream B & C — Automatic Lifecycle, Authenticated Endpoints, and Wi-Fi Routing

### 2.1 Camera State Machine & Standby Power Management
Implemented in [main.cpp](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/firmware/esp32_s3_dfr1154_prod/src/main.cpp) and mirrored by `Esp32LifecycleState` in [CameraModels.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/model/CameraModels.kt):
- States: `STANDBY`, `CONNECTING`, `INITIALIZING`, `READY`, `CAPTURING`, `LOW_LIGHT`, `DISCONNECTED`, `ERROR`.
- **Heartbeat & Safe Standby:** Android (`Esp32HttpCameraSource`) polls `/status` every `12 s` during an active session and calls `POST /camera/stop` in `endAssistiveCameraSession()` (`NonCancellable`). On the ESP32, a `45 s` inactivity timeout (or explicit `/camera/stop`) transitions to `STANDBY` and invokes `esp_camera_deinit()` to release PSRAM camera framebuffers. Note: electrical full power-off / cold wake-on-LAN is **not** claimed; the Wi-Fi HTTP listener remains reachable for re-initialization (`584 ms` wake-up measured on hardware).
- **Background Continuity:** Added [NeuroEdgeAssistiveService.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/service/NeuroEdgeAssistiveService.kt) (`foregroundServiceType="connectedDevice|microphone|camera"`) and manifest permissions (`CHANGE_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `FOREGROUND_SERVICE*`) in [AndroidManifest.xml](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/AndroidManifest.xml), started and stopped by [DashboardViewModel.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardViewModel.kt) during active voice sessions or obstacle monitoring.

### 2.2 Authenticated Local Endpoints
All control/media endpoints (except unauthenticated discovery `GET /health`) require NVS `Preferences`-stored `X-NeuroEdge-Token` (default `NEURO-DFR1154-LOCAL`, returning HTTP `401` on missing/invalid tokens):
- `GET /health`
- `GET /status`
- `GET /capture` (accepts `?profile=performance|balanced|reading|detailed`, emits `X-Frame-Seq` header for stale/duplicate rejection)
- `GET /stream`
- `POST /camera/start`
- `POST /camera/stop`
- `POST /camera/config` (handles profile tuning and `?low_light=1|0`)
- `POST /pair` (persists pairing credentials in NVS `Preferences` with `isKey(...)` checks)

### 2.3 Local Wi-Fi Socket Binding (Cellular Coexistence Design)
- [Esp32WifiConnector.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/camera/Esp32WifiConnector.kt) tracks passive `TRANSPORT_WIFI` + `TRANSPORT_CELLULAR` networks via `ConnectivityManager.NetworkCallback` and can request `WifiNetworkSpecifier` without `NET_CAPABILITY_INTERNET`.
- [Esp32HttpCameraSource.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/camera/Esp32HttpCameraSource.kt) binds its `OkHttpClient` (`socketFactory(wifiNet.socketFactory)`) directly to the local Wi-Fi `Network` rather than replacing the process default network, preserving Cellular availability for Sarvam/Google Maps/Gemini where supported by the OS. **Simultaneous Wi-Fi + Cellular coexistence on Redmi remains unverified on hardware until physical testing.**

---

## 3. Workstream D — Physically Verified DFR1154 OV3660 Profile Benchmarks (`COM3`)

Flashed and benchmarked over USB serial on `COM3` (`MAC: d8:85:ac:df:48:38`, `828,352` bytes written in `17.89 s`):

| Metric / Stage | Observed Hardware Output (`115200` baud) | Notes |
| --- | --- | --- |
| Chip & Memory | `chip=ESP32-S3 rev=0 flash=16777216 psram=YES (8386295 bytes)` | 16 MB Flash, 8 MB OPI PSRAM |
| `performance` (`640x480`) | `bytes=12915`, `capture_ms=10`, `free_psram=7127687` | Selected for continuous obstacles |
| `balanced` (`800x600`) | `bytes=17039`, `capture_ms=10`, `free_psram=7127687` | Selected for general objects & color |
| `reading` (`1600x1200`) | `bytes=58565`, `capture_ms=47`, `free_psram=7127687` | Selected for OCR |
| `detailed` (`2048x1536`) | `bytes=104651`, `capture_ms=65`, `free_psram=7127687` | Selected for Gemma visual Q&A |
| `STANDBY` release | `Camera entered STANDBY (bench_sleep_test), free_psram=8386215` | `~1.20 MB` PSRAM pool released cleanly |
| `STANDBY -> READY` wake | `BENCH standby_wake ok=1 wake_ms=584 state=READY free_psram=7127687` | Verified camera re-init |
| Local AP Server | `HTTP Production Server READY state=READY ap_ip=192.168.4.1 sta_ip=0.0.0.0` | `NeuroEdge-Cam` SoftAP + mDNS `neuroedge-cam.local` |

**Engineering Fix Captured on Hardware:** Initializing `esp_camera_init` at `FRAMESIZE_SVGA` caused runtime switching to `FRAMESIZE_QXGA` (`2048x1536`) to return a `NULL` framebuffer because `esp32-camera` sizes its PSRAM buffer allocation from the initialization `frame_size`. Initializing with `FRAMESIZE_QXGA` (`~1.20 MB` PSRAM) and stepping down via `s->set_framesize(...)` plus flushing `2` stale frames on every profile change resolved all 4 profiles reliably.

---

## 4. Workstream E & F — Low-Light Safety, Honest Source Switching, and Android Wiring

- **Lighting & Clarity Analysis ([ImageQualityAnalyzer.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/vision/ImageQualityAnalyzer.kt)):** Evaluates frame luminance, contrast, highlight/shadow clipping, and sharpness blur gradient into `ADEQUATE`, `LOW_LIGHT`, or `SEVERELY_LIMITED`.
  - When `LOW_LIGHT` is detected on active frames, triggers `configureEsp32LowLight(true)` (bounded AE/AGC/exposure enhancement) and appends localized EN/HI/MR caution notices.
  - When `SEVERELY_LIMITED` is detected, [VisualPipelineCoordinator.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/vision/VisualPipelineCoordinator.kt) and [ObstacleAlertMonitor.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/vision/ObstacleAlertMonitor.kt) speak an explicit low-visibility warning rather than fabricating detections or claiming the path is clear.
  - Emergency SOS and non-visual speech commands remain unaffected by dark frames.
- **IR Optics & Future White LED Honesty:** Although DFR1154 integrates 940 nm IR emitter hardware on-board, usable IR night vision depends on whether an IR-cut filter is fitted on the OV3660 lens and remains **unverified** in dark physical tests. `FUTURE_WHITE_LED_GPIO` remains `-1` (disabled) until electrical/thermal hardware validation.
- **Explicit Source Priority & Fallback ([CameraRepositoryImpl.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/repository/CameraRepositoryImpl.kt)):** Automatically prefers `ESP32_WIFI` when connected; falls back to `PhoneCameraSource` (`PHONE_CAMERAX`) only when ESP32 is disconnected or fails capture, emitting `sourceFallbackEvent` so [AssistantSessionStateMachine.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt) and the vision pipeline announce the camera switch honestly rather than silently substituting the phone camera.
- **Stale Frame Prevention:** Kept `X-Frame-Seq` validation in `Esp32HttpCameraSource` alongside `CameraFrameFreshnessGuard` in [PhoneCameraSource.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/camera/PhoneCameraSource.kt).

---

## 5. Build Verification & Workstream G Physical Test Matrix

### 5.1 Android Build & Unit Test Output
- Command: `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon --stacktrace`
- Result: **BUILD SUCCESSFUL** (exit code `0`)
- Unit Tests ([Stage5CameraIntegrationTest.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/stage5/Stage5CameraIntegrationTest.kt) + existing suites): **`77` total, `0` failed, `0` skipped**
- Consolidated APK: `Final Product\BlindAssistCompanion\app\build\outputs\apk\debug\app-debug.apk`
- APK Size: **`82,214,608` bytes**
- APK SHA-256: `d7647319bbfffd17497f3f6da397b97dd1783815b3faee487ad7117f9123ea22`

### 5.2 Physical Verification Status
- **Verified on Physical Hardware (`DFR1154` via `COM3`):**
  - Firmware compilation, flashing, boot PSRAM verification (`8,386,295` bytes free OPI PSRAM), all 4 OV3660 resolution profiles (`640x480` `10 ms`, `800x600` `10 ms`, `1600x1200` `47 ms`, `2048x1536` `65 ms`), `STANDBY` buffer release (`8,386,215` bytes free PSRAM), `584 ms` cold wake recovery, and `NeuroEdge-Cam` SoftAP startup.
- **Pending Physical Phone + Glasses Camera Verification (Redmi Note 14 Pro 5G disconnected from ADB during Stage 5):**
  1. APK installation via `adb install -r "Final Product\BlindAssistCompanion\app\build\outputs\apk\debug\app-debug.apk"`.
  2. Live Android auto-discovery / `WifiNetworkSpecifier` pairing and unauthorized `401` token rejection check against `192.168.4.1`.
  3. Simultaneous ESP32 local Wi-Fi + Cellular mobile data routing for Sarvam / Google Maps / Gemini.
  4. Screen-locked and Google Maps background camera session continuity via `NeuroEdgeAssistiveService`.
  5. Live ESP32 frames flowing end-to-end into Gemma, OCR (`1600x1200`), Obstacle Monitor (`640x480`), Low-Light warning & EN/HI/MR announcement checks, and explicit phone-camera fallback announcement upon unplugging ESP32.
