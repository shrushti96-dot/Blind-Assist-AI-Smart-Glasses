# NeuroEdge V2 — Stage 5.2 Standalone Product Recovery Report

**Branch:** `v2-dev` (preserving `main` unchanged at `19f26f7`)  
**Previous Verified Commit:** `d61cfe7`  
**Target Hardware:**
- **Smartphone:** Redmi Note 14 Pro 5G (`24090RA29I`, Android 16, HyperOS, ARM64, 8 GB physical RAM, 256 GB storage)
- **Glasses Camera:** DFRobot ESP32-S3 AI Camera (`DFR1154`, rev 0, `OV3660`, 16 MB Flash, 8 MB OPI PSRAM)
- **ESP32 SoftAP Credentials (verified in firmware & Android):**
  - **SSID:** `NeuroEdge-Cam`
  - **Password:** `neuroedge123`
  - **Channel / Mode:** Channel `6`, pure `WIFI_AP` when no external STA network is provisioned (`ap_ip=192.168.4.1`)

---

## 1. Root-Cause Findings & Fixes Implemented

### A. ESP32 Standalone Wi-Fi Drop & Android Auto-Connect Failure
- **Root Cause 1 (Firmware):** `firmware/esp32_s3_dfr1154_prod/src/main.cpp` previously ran `runBootHardwareBench()` on cold boot and unconditionally switched to `WIFI_AP_STA` calling periodic `WiFi.reconnect()` every 15s even when `staProvisioned = false`. Off-channel STA scans on ESP32 caused periodic SoftAP beacon drops and client disconnections on charger power.
  - **Fix:** Removed `runBootHardwareBench()`, booted directly into `PROFILE_BALANCED` (`800x600`), defaulted `sta_provisioned = false`, booted into pure `WiFi.mode(WIFI_AP)` on fixed `AP_CHANNEL = 6` with `WiFi.setSleep(false)`, preserved existing NVS `auth_token` (`prefs.begin("neuroedge_cam", false)`), bounded `HEARTBEAT_STANDBY_TIMEOUT_MS = 120000UL`, gated STA reconnect attempts (`60000UL`) on `staProvisioned && !streamingActive && hbAge > 20000UL`, flushed 3 buffered frames on profile change, and updated `/health` tag to `"neuroedge-prod-stage52"`.
- **Root Cause 2 (Android Network Binding & Permissions):**
  - `Esp32WifiConnector.kt` mixed passive internet Wi-Fi with the ESP32 local network (`_passiveWifiNetwork` vs `_boundWifiNetwork`), could race concurrent `connectMutex` callers, lacked `CHANGE_WIFI_STATE` / `NEARBY_WIFI_DEVICES` (`neverForLocation`) in `AndroidManifest.xml`, and lacked OS suggestion registration (`WifiNetworkSuggestion`) plus clear waiting-for-OS-consent spoken guidance.
  - **Fix:** Added `CHANGE_WIFI_STATE` and `NEARBY_WIFI_DEVICES`, separated passive Wi-Fi from `isNetworkEsp32Candidate()`, registered `WifiNetworkSuggestion`, verified a live authenticated JPEG SOI frame (`FF D8`, `>= 120` bytes) via `verifyFreshAuthenticatedFrame()` before transitioning to `Connected`, persisted `userPreferredEsp32` pairing preference, added automatic ESP32 recovery in `CameraRepositoryImpl`, and added privacy-safe `StandaloneDiagnosticLog` (`files/neuroedge_diagnostics.log`) exportable from Accessible Settings.

### B. Startup Welcome & Camera Announcement Collision
- **Observed Bug During Live Verification:** On APK `a4c1ec60`, `"Welcome to NeuroEdge, your intelligent companion..."` queued via `GENERAL_FEEDBACK` was cut off 214 ms later when `"Glasses camera connected."` also fired with `GENERAL_FEEDBACK` + `QueueMode.FLUSH`.
- **Fix:** Updated `DashboardViewModel.kt` to await `!audioArbitrator.isSpeaking` (up to 8s) and check `AssistantSessionState.IDLE` before speaking `"Glasses camera connected."`, and updated `CentralAudioArbitrator.kt` so an equal-rank `GENERAL_FEEDBACK` call cannot preempt another active `GENERAL_FEEDBACK` utterance.

### C. V1 vs V2 Speed & Hybrid Intelligence
- **V1 Reference:** V1 was fast because it used cloud Sarvam STT + Gemini Vision directly over internet without local LLM startup or multi-rotation CPU overhead.
- **V2 Stage 5.2 Hybrid Design (`VisualPipelineCoordinator.kt`, `GeminiGenerativeAiRepositoryImpl.kt`, `SharedPreferencesCloudUsageRepository.kt`):**
  - Added `"Fast Online Hybrid (V1 Speed)"` (`preferOnlineVisionWhenAvailable = true`) in `Accessible Settings`: when internet + configured API keys + quota are available, `GeminiGenerativeAiRepositoryImpl` runs fast bounded inference (`maxOutputTokens = 200`, `<= 1024px`); when offline or unconfigured, it automatically routes presence/obstacle questions to fast local EfficientDet YOLO (`Vision`), printed reading to ML Kit OCR (`Read text`), and complex reasoning/descriptions to pre-initialized `Gemma-4-E2B-it` (`GPU` backend, `~7.7–8.1s` background init).
  - Reduced VAD silence endpoint (`AndroidLocalPcmRecorder.kt` / `LocalPcmRecorder.kt`) from `1350 ms` to `950 ms` (`1150 ms` adaptive for utterances >2.5s), `noSpeechTimeoutMs = 5500 ms`.
  - Added ASR confusion normalization in `VoiceCommandRouter.kt` (`"subscribe my surroundings"` / `"subscribe ..."` -> `"describe my surroundings"`, `"red text"` / `"lead text"` -> `"read text"`) and expanded Romanized Hindi/Marathi detection cues (`LanguageDetectionResolver`).

### D. Multilingual OCR, Reading Language, and Dim-Frame Noise Fix
- `OcrReadingOrderFormatter.kt`: Prevented `<3`-character garbled Latin noise from suppressing overlapping Devanagari blocks.
- `UnifiedLanguageManager.kt`: Added Marathi vs Hindi Devanagari paragraph markers in `resolveParagraphLocale()` so Marathi printed text uses `mr-IN` rather than inheriting an earlier `en-IN` conversation locale.
- `MlKitOcrEngine.kt`: Tuned `SOFT_SHARPNESS_THRESHOLD = 65f`, `MIN_READABLE_CHARS = 24`, added 5-tap unsharp edge sharpening in `buildContrastStretchedBitmap`, added 3-frame sharpness burst selection in `VisualPipelineCoordinator.captureBestFrameForOcr()`, fixed `"pass="` diagnostic log redaction to `"mode="`, and added dark/enhancement noise suppression (`meanLuma < 42f && chars < 6` or `enhanced` single-char noise) after live testing caught a 2-character `"यु"` hallucination at `luma=31` on a dark frame.

---

## 2. Verified Hardware, Firmware, Build, and Benchmark Results

### A. Firmware Flash Verification (`COM3`)
- **Command:** `pio.exe run -d "firmware\esp32_s3_dfr1154_prod" -t upload --upload-port COM3`
- **Serial Boot Output (`115200` baud):**
  - `NeuroEdge Prod Stage 5.2 Boot: chip=ESP32-S3 rev=0 flash=16777216 psram=YES (8386295 bytes) sta_prov=0`
  - `HTTP Production Server READY state=READY ap_ip=192.168.4.1 sta_ip=0.0.0.0`
- **NVS Auth Preservation:** Confirmed `uniqueAuth=true` maintained on live `/capture` after flashing.

### B. Consolidated Android APK Build & Unit Tests
- **Command:** `.\gradlew.bat testDebugUnitTest assembleDebug` (`Final Product\BlindAssistCompanion`)
- **Unit Tests:** `84` run, `0` failures, `0` skipped (`Stage52RecoveryTest` + all prior test suites passing).
- **Final APK Path:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`
- **Size:** `82,543,310` bytes
- **SHA-256 (verified matching installed `/data/app/.../base.apk`):** `989622711D289736ED062542622FDF79F1AF2D81378CED165E6098C46DFF7703`
- **Preserved On-Device Models (`run-as com.example.blindassistcompanion`):**
  - `files/vision_models/gemma-4-E2B-it.litertlm`: `2,588,147,712` bytes
  - `files/whisper_models/ggml-tiny-q5_1.bin`: `32,152,673` bytes
  - `files/whisper_models/ggml-base-q5_1.bin`: `59,707,625` bytes (SHA-256 `422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898`)

### C. Whisper Tiny vs Base Multilingual Physical Benchmark (Redmi Note 14 Pro 5G)

Measured alongside pre-initialized `Gemma-4-E2B-it` GPU (`2.4 GB` model resident):

| Metric / Test Clip | `ggml-tiny-q5_1.bin` (`30.7 MiB`) | `ggml-base-q5_1.bin` (`56.9 MiB`) |
|---|---:|---:|
| Model Init Latency | `100–139 ms` | `123 ms` |
| Clip A: `3020 ms` room ambient (`en` explicit) | Cold `1533 ms` / Warm `1559 ms` (`RTF 0.52`), `[BLANK_AUDIO]` | Cold `3253 ms` / Warm `3097 ms` (`RTF 1.03`), `[BLANK_AUDIO]` |
| Clip B: `4330 ms` synthesized speech *"Describe my surroundings. What is in front of me?"* (`en` explicit) | **`1450 ms` (`RTF 0.33`)**, output: `"describe my surroundings. What is in front of me?"` | **`3206 ms` (`RTF 0.74`)**, `out_bytes=50` |
| Clip B (`auto` Lang-ID + decode) | **`2696–2902 ms` (`RTF 0.62–0.67`)**, `p(en)=0.4327`, output: `"describe my surroundings. What is in front of me?"` | **`6090–6112 ms` (`RTF 1.41`)**, **`p(en)=0.9952`**, output: `"describe my surroundings. What is in front of me?"` |
| Process Memory (with Gemma GPU loaded) | `RSS 1327 MB` / `PSS 2054 MB` | `RSS 1400–1877 MB` / `PSS 2124–2289 MB` |

**Selected Offline Default (`DefaultSpeechRecognitionManager.preferredOfflineWhisperVariant`):** `ggml-base-q5_1.bin` (`BASE_Q5_1`) when verified on disk, with `ggml-tiny-q5_1.bin` (`TINY_Q5_1`) preserved on device as fallback/diagnostic option.
- **Justification:** `base-q5_1` fits cleanly inside 8 GB physical RAM (`+70–230 MB` PSS delta with Gemma loaded), eliminates low-confidence `auto` detection (`p=0.9952` vs `0.4327`), and has 2x parameter capacity to reduce acoustic errors (`"Describe"` vs `"Subscribe"`), while `VoiceCommandRouter` handles residual confusion patterns and short 1.5–2.5s commands remain fast. Explicit language mode is ~2x faster than `auto` because Whisper skips its separate language-ID pass.

### D. Post-Flash Live End-to-End Verification (`MF55HMXSYPVGJ7WK` + `COM3` ESP32)
Observed on final APK `98962271...` with Home Wi-Fi active on the Redmi:
1. **Automatic Cold-Launch ESP32 Connection (no diagnostic buttons):**
   - `13:23:37.176`: `[APP] NeuroEdge Application started`
   - `13:23:37.854`: `[ESP32] Requesting OS local Wi-Fi specifier for NeuroEdge-Cam`
   - `13:23:38.885`: `[WIFI] Specifier network bound cleanly`
   - `13:23:39.505`: `[ESP32] Connected & verified live frame at http://192.168.4.1 (uniqueAuth=true)` (**`1697 ms`** connect time)
   - Remained connected continuously across **80+ seconds** of operation without any Wi-Fi drop.
2. **Startup Welcome & Voice Lifecycle:**
   - `13:23:39.409`: Spoken welcome queued cleanly (`Welcome to NeuroEdge...`) with zero mid-sentence truncation.
   - `13:24:43.010`: Tapping `"Talk to me"` bound `[CAM_REPO] Assistive session bound to ESP32-S3 glasses camera`, queued `"I'm listening."`, activated `AudioRecord` (`aec=true ns=true`), ran VAD listen/timeout cycles (`5520 ms`), and cleanly restarted continuous listening.
3. **Live ESP32 OCR Verification:**
   - `13:24:57`: `Read text` captured `1600x1200` `ESP32_WIFI` frame (`cam=848 ms`, `ocr=1219 ms`, `e2e=2074 ms`, `sharp=130`, `luma=32`). Dark/blank noise filter suppressed false `"यु"` hallucinations and honestly announced `"No clear printed text found in front of the camera."`.
   - Earlier bright `PHONE_CAMERAX` fallback test (`12:30:06`, `1440x1920`, `sharp=3685`, `luma=89`) returned `1044` characters across `6` paragraphs (`82` blocks) in `1225 ms` OCR (`4952 ms` e2e).

---

## 3. Honest Status of Cloud Configuration & Known Limitations

1. **Cloud Hybrid Configuration (`Gemini + Sarvam`):**
   - **Code Status:** Fully implemented (`GeminiGenerativeAiRepositoryImpl`, `SarvamSttService`, `DefaultSpeechRecognitionManager`, `VisualPipelineCoordinator`, quota controls in `SharedPreferencesCloudUsageRepository`, and `"Fast Online Hybrid (V1 Speed)"` switch in `SettingsScreen`).
   - **Key Status on This Machine:** **Not provisioned.** `Final Product/BlindAssistCompanion/local.properties` currently configures `sdk.dir` only; `GEMINI_API_KEY`, `SARVAM_API_KEY`, `SARVAM_PROXY_URL`, and `SARVAM_PROXY_TOKEN` are unset (and `backend/sarvam_proxy/.env` is absent). Consequently, live cloud Sarvam STT and Gemini Vision were **not executed against live cloud servers** during this session; the app automatically runs local offline mode (`Whisper` + `YOLO` + `ML Kit` + `Gemma-4-E2B-it` + `Android TTS`).
   - **How to Enable V1-Speed Online Hybrid:** Add your private keys to `Final Product/BlindAssistCompanion/local.properties` (excluded from Git) and rebuild once, or deploy `backend/sarvam_proxy/.env`:
     ```properties
     GEMINI_API_KEY=your_gemini_key
     SARVAM_PROXY_URL=https://your-proxy-url
     SARVAM_PROXY_TOKEN=your_proxy_token
     ```
2. **Offline Hindi & Marathi STT Accuracy:**
   - Pre-recorded Hindi and Marathi human voice clips were not evaluated on `ggml-base-q5_1.bin` during this desk session. Real-world offline Hindi/Marathi command accuracy must be verified during your standalone user test below; enabling Sarvam proxy/API key provides cloud multilingual accuracy alongside local offline Whisper.
3. **OV3660 Fixed-Focus Lens & Lighting for Printed OCR:**
   - Live ESP32 OCR verified framing, transfer latency (`~850 ms`), and dark-frame noise rejection (`luma=32`), but legible English/Hindi/Marathi printed text extraction depends on ambient lighting and keeping the printed page ~25–45 cm from the fixed-focus OV3660 lens.

---

## 4. Reproducible Disconnected Standalone User Acceptance Protocol

Perform this **completely standalone** (laptop unplugged, ESP32-S3 powered by wall charger/power bank, Redmi Developer Options & USB debugging OFF, Home Wi-Fi ON):

1. **Power & Launch:** Power ESP32-S3 via wall charger/power bank (wait 2s). Open **NeuroEdge** on Redmi.
   - *Verify:* `"Welcome to NeuroEdge..."` plays without getting cut off, followed cleanly by `"Glasses camera connected."` (accept Android OS Wi-Fi consent once if prompted).
2. **Home Wi-Fi Coexistence & Stability (>2 min):** Leave NeuroEdge open on Home Wi-Fi for 2 minutes.
   - *Verify:* Camera remains connected with zero reconnect loops.
3. **Voice Interaction (EN / HI / MR):** Tap **"Talk to me"** once and ask naturally after `"I'm listening"`:
   - *"Describe my surroundings."* (and cover Redmi rear camera to verify response comes from ESP32!)
   - *"Read this text"* while holding printed English, Hindi, or Marathi text ~30 cm in front of the ESP32-S3 under good room light.
   - Optional Hindi/Marathi question (*"मेरे सामने क्या है?"* / *"माझ्या समोर काय आहे?"*).
   - *Verify:* Automatic end-of-speech stops listening without manual taps, spoken reply matches scene/text/language, and continuous follow-up listening restarts cleanly.
4. **Obstacle Alerts & SOS Safety:** Open **Companion Controls** -> **Obstacle alerts** -> walk past a doorway/chair; verify **Emergency SOS** works cleanly (`Dry-Run` toggle in Settings if testing!).
5. **Export Standalone Diagnostic Log (if anything fails):** Open **Companion Controls -> Saved Addresses & Settings -> Advanced / Developer Settings -> Export Standalone Diagnostic Log** to save `neuroedge_diagnostics.log` and inspect timestamps without ADB.
