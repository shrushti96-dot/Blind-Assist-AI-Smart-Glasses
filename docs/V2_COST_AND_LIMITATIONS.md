# NeuroEdge V2 — Cost Optimization, Licensing, Hardware & Known Limitations

- **Date:** 2026-12-18
- **Branch:** `v2-dev` (`main` untouched at `19f26f7`)
- **Verified APK SHA-256:** `8e0de82196a0b6ce9c57501b321b33816c4e2c445f28604b6877a347fc5550b4` (`81,844,783` bytes)
- **Physical Device Verified:** Redmi Note 14 Pro 5G (`24090RA29I`, Android 16, HyperOS 3.0.305.0, MediaTek MT6878, `MemTotal 7,606,940 kB`)

---

## 1. Local-First Architecture & Zero-Cost Capabilities

NeuroEdge is built so that **every safety-critical and core daily assistive feature operates offline at ₹0 / \$0 cloud cost**:

| Capability | Primary Local Engine | Cloud Required? | Cost to User |
|---|---|---|---|
| **Text-to-Speech (EN / HI / MR)** | Android System TTS (`AndroidTtsRepositoryImpl`) | No | ₹0 |
| **English Speech Recognition** | Android On-Device `SpeechRecognizer` (`en-IN`), Whisper fallback | No (even when online) | ₹0 |
| **Offline Multilingual STT Fallback** | `whisper.cpp v1.9.6` (`ggml-tiny-q5_1.bin`) | No | ₹0 |
| **Offline OCR (Latin + Devanagari)** | Bundled Google ML Kit Text Recognition v2 (`16.0.1`) | No | ₹0 |
| **Offline Object Detection** | LiteRT `2.4.1` + bundled `efficientdet_lite0_int8.tflite` | No | ₹0 |
| **Dominant Color Identification** | Deterministic HSV ROI (`AndroidLocalColorAnalyzer`) | No | ₹0 |
| **Emergency SOS (SMS + Dialer + Location)** | Cellular SMS & Dialer (`SosViewModel`, `AndroidSosPlatformGateway`) | No | Carrier SMS/voice rates only |
| **Voice Command Routing & Safety Confirmations** | Deterministic local `VoiceCommandRouter` | No | ₹0 |
| **Complex Scene Q&A (Optional)** | Imported `gemma-4-E2B-it.litertlm` (`litertlm-android:0.20.1`) | No (once imported) | ₹0 |

---

## 2. Implemented Cloud Usage Governance & Anti-Billing Safeguards

To eliminate silent charges and runaway spending when online features are enabled, the following mechanisms are enforced in code:

1. **Operating Modes ([CloudUsageGovernance.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/cloud/CloudUsageGovernance.kt)):**
   - **`LOCAL_FIRST_HYBRID` (Default):** English manual mode, OCR, Object Detection, Color, TTS, and SOS run strictly on-device (`0` cloud calls). Sarvam STT is used only when internet + service config exist for multilingual Auto/Hindi/Marathi recognition; Gemini Vision is used only when local Gemma is unavailable and fallback is allowed.
   - **`LOCAL_ONLY_FREE`:** Toggleable in **Settings -> Cost & Cloud Usage Limits**; immediately blocks all Sarvam and Gemini HTTP calls.
2. **Local Voice Activity Detection (VAD) & Silence Trimming ([LocalVoiceActivityDetector.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/LocalVoiceActivityDetector.kt)):**
   - Before any Sarvam upload, `20 ms` (`320`-sample) RMS frames compute an adaptive noise floor (`max(320.0, min(noiseFloor * 2.0, 900.0))`) and check peak amplitude (`>= 600`) and active voiced duration (`>= 120 ms` / `>= 8%` active ratio).
   - Pure silence or ambient noise is rejected locally (`0` bytes uploaded) and counted in `blockedVadSilenceCount`.
   - Leading and trailing silence are trimmed (`180 ms` pre-margin / `220 ms` post-margin) and capped to `maxSingleAudioUploadSeconds` (`12s` default) before upload so per-second billing only covers actual speech.
3. **Zero Automatic Retries & Duplicate Suppression ([AppModule.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/di/AppModule.kt), [SharedPreferencesCloudUsageRepository.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/cloud/SharedPreferencesCloudUsageRepository.kt)):**
   - Sarvam's `OkHttpClient` configures `.retryOnConnectionFailure(false)` so transient socket drops never trigger silent double-billing.
   - Single-flight locks + `15,000 ms` SHA-256 payload fingerprinting suppress accidental double-taps or duplicate retries.
4. **Configurable Daily & Monthly Quotas with Rollover:**
   - Default Sarvam STT caps: **`180s` (`3 min`) per day** / **`1,800s` (`30 min`) per month** (adjustable in Settings: `60s`, `180s`, `300s`, `600s` daily).
   - Default Gemini Vision caps: **`15` calls per day** / **`150` calls per month** (adjustable in Settings: `0`, `15`, `30`, `50` daily, plus master toggle).
5. **Graceful Credit Exhaustion & Rate-Limit Handling:**
   - HTTP `402` / insufficient credit / billing errors trigger a 6-hour credit-exhausted cooldown; HTTP `429` triggers a 60s cooldown; network timeouts trigger a 10s cooldown.
   - Every failure or quota block falls back automatically to local Whisper/Android EN STT or local EfficientDet/YOLO without disrupting emergency SOS.
6. **Optional Cloud Infrastructure:**
   - FastAPI proxy ([backend/sarvam_proxy/main.py](backend/sarvam_proxy/main.py)) holds keys strictly in server environment variables and requires explicit owner deployment; no paid cloud servers were provisioned automatically.

---

## 3. Paid API Dependencies & Expected Operating Costs

*(Pricing checked against public Sarvam AI and Google Gemini developer pricing at documentation time; actual invoices depend on provider tier changes and regional taxes.)*

| Service | Model & Usage Role | Published Unit Rate | NeuroEdge Default Cap | Worst-Case Capped Monthly Cost | Free / Local Alternative |
|---|---|---|---|---|---|
| **Sarvam AI** (`saaras:v4`) | Multilingual STT (`HI_IN` / `MR_IN` / Auto) | **₹0.49 / min** pay-as-you-go (billed per second; ~₹0.38–₹0.45/min on volume plans) | `180s/day`, `1,800s/mo` (`30 min/mo`) | **≤ ₹14.70 / month** (`~\$0.16 / mo`); **₹0** in Local-Only or EN mode | Android On-Device EN STT + `ggml-tiny-q5_1.bin` |
| **Google Gemini API** (`gemini-2.5-flash-lite`) | Optional Scene Q&A fallback if local Gemma absent | **\$0.10 / 1M input tokens**, **\$0.40 / 1M output tokens** (~258–1,120 tokens/image, ~\$0.0001/call) | `15 calls/day`, `150 calls/mo` | **< \$0.02 / month** (**< ₹2 / month**); **₹0** if Gemma imported or disabled | Local `gemma-4-E2B-it.litertlm` + LiteRT detector |
| **Self-Hosted Sarvam Proxy** (Optional) | Holds `SARVAM_API_KEY` off-device | Depends on host (free tier or ~\$5/mo VPS shared across users) | Owner-deployed only | **₹0** if using free tier / local developer config | Direct device offline mode |

---

## 4. Model Licenses & Redistribution Requirements

| Component | Source / Format | License | Redistribution & Attribution Requirements |
|---|---|---|---|
| **Whisper Tiny Q5_1** (`ggml-tiny-q5_1.bin`, `whisper.cpp v1.9.6`) | `ggerganov/whisper.cpp` (downloaded post-install into app storage) | **MIT License** | Commercial/non-commercial redistribution permitted; preserve MIT copyright & license notice in software/docs. |
| **EfficientDet-Lite0 INT8** (`4,602,795` bytes) + **LiteRT `2.4.1`** | Bundled `assets/models/efficientdet_lite0_int8.tflite` | **Apache-2.0** | Commercial use & distribution permitted; bundle Apache-2.0 `LICENSE` & `NOTICE` (if present) and state any modifications. |
| **Gemma-4-E2B-it** (`gemma-4-E2B-it.litertlm`, `2.59 GB`) + **LiteRT-LM `0.20.1`** | External user SAF import (`litert-community/gemma-4-E2B-it-litert-lm`) | **Apache-2.0** | Commercial use & redistribution permitted under Apache-2.0 (note earlier Gemma 1/2 custom terms no longer apply to Gemma 4); include `LICENSE`, `NOTICE`, and modification notices if bundled. |
| **Google ML Kit Text Recognition v2 & Face Detection** | Google Maven AARs (`16.0.1`, `16.1.6`) | **Google APIs Terms of Service / ML Kit Terms** | Free on-device execution inside Android app; do not extract, decompile, or redistribute standalone native `.so`/model binaries outside the official SDK. |
| **Optional User YOLOv8n INT8** (`files/vision_models/yolov8n_int8.tflite`) | Optional external user-supplied weight file (not bundled) | **AGPL-3.0** (standard Ultralytics open release) unless commercially licensed | Intentionally **not bundled** in NeuroEdge APK/repo to avoid AGPL-3.0 copyleft obligations on proprietary app redistribution. |
| **Android System TTS & On-Device SpeechRecognizer** | Device Google Speech Services (`en-IN`, `hi-IN`, `mr-IN`) | Android / OEM System License | Invoked via public Android APIs at ₹0; depends on installed system voice data. |

---

## 5. Measured Memory, Battery & Thermal Performance (Redmi Note 14 Pro 5G)

### Measured On-Device Snapshots ([SystemResourceGovernor.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/performance/SystemResourceGovernor.kt))
- **Startup Idle Baseline (USB-connected ADB debug build, 2026-12-18):**
  - Physical RAM (`MemTotal` / `MemAvailable`): **`7,606,940 kB`** (`~7.25 GiB`) / **`2,500,696 kB`** (`~2.38 GiB`)
  - App Memory: **`TOTAL PSS: 247,909 kB`** (`~242 MB`), **`TOTAL RSS: 361,720 kB`** (`~353 MB`), `Native Heap: 22,456 kB`, `Dalvik Heap: 15,576 kB`
  - Battery Snapshot: `level: 71%`, `USB powered: true`, `Charge counter: 3,933,613 uAh`, `temperature: 35.0°C`
  - Thermal Status (`dumpsys thermalservice`): **`0` (Nominal)** — HAL CPU `53.3°C`, GPU `53.3°C`, Battery `35.0°C`
- **Previously Measured Active Whisper Inference (`ggml-tiny-q5_1.bin` warm pass, Stage 2G):**
  - Init latency: `114 ms`, Inference latency: `1,509–1,953 ms`, `PSS: 285–348 MB`, `RSS: 378–436 MB`
- **Session Tracking Added Now:** `DeviceStatusScreen` now continuously records live `peakProcessPssKb`, `peakProcessRssKb`, `peakThermalStatusLabel`, phone `batteryPercent`, `batteryTempC`, `batteryCurrentMa`, and `batteryDrainSinceLaunchPct` alongside Camera/YOLO/OCR/Gemma latencies.
- **Pending Continuous Stress Benchmarks:** Sustained 30-minute un-tethered battery `% / hr` drain and peak PSS/thermal while running continuous CameraX + Gemma-4-E2B-it have **not yet been benchmarked interactively** and will be recorded once `.litertlm` is imported on the phone.

---

## 6. Hardware Requirements & Known Technical Limitations

### Minimum & Target Smartphone Hardware
- **Minimum Tested / Supported Floor:** Android `minSdk 26` (`targetSdk 36`), ARM64 (`arm64-v8a`), 16 KB page-size compatible (`LOAD align: 0x4000`), microphone + rear camera; **4 GB RAM** suffices for Core Offline Mode (Android STT/Whisper Tiny + EfficientDet-Lite0 + ML Kit OCR + Android TTS + SOS).
- **Recommended for Optional Local Gemma-4-E2B-it:** **≥ 8 GB physical RAM** (`>= 1,600 MB` free RAM enforced by `SystemResourceGovernor` before initialization), ARM64 SoC with OpenCL GPU or NEON CPU, ≥ 4 GB free storage (`2.59 GB` weights). Virtual RAM extension is excluded from AI memory headroom.

### Known Technical Limitations
1. **Offline Hindi & Marathi STT Accuracy:** Whisper `ggml-tiny-q5_1.bin` frequently mis-transcribes conversational Hindi/Marathi when offline; English offline (`Android On-Device EN`) is reliable. Sarvam `saaras:v4` remains the recommended path when internet is available under daily/monthly caps.
2. **Offline Gemma Response Language:** When imported, Gemma-4-E2B-it is prompted in concise English (`en-IN` TTS readout) because Stage 3 physical benchmarks noted lower reliability for direct complex Hindi/Marathi descriptions offline.
3. **Unvalidated Depth & Hazard Claims:** Single-frame COCO object detection gives category and `LEFT`/`CENTER`/`RIGHT` zone only — never physical meter distance, stair/pothole geometry, or route safety guarantees.
4. **Pending Hardware Stages (Stages 4 & 5):** DFRobot ESP32-S3 OV3660 Wi-Fi camera streaming, ZOSMIC Bluetooth glasses microphone/button routing, continuous obstacle alerts, and local face recognition matching remain queued for upcoming stages.
5. **Interactive Verification Pending:** Live Redmi camera tap (`Read text` / `Detect objects`), `.litertlm` SAF import, and live Sarvam proxy round-trip await hands-on test runs by the user.

---

## 7. Automated Test Verification (`.\gradlew.bat testDebugUnitTest assembleDebug`)
- **Total Unit Tests:** **59 total, 59 passed, 0 failed, 0 errors, 0 skipped** across 12 test suites (including 4 new tests in [CostOptimizationAndVadTest.kt](Final%20Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/cloud/CostOptimizationAndVadTest.kt) covering VAD silence gating/trimming, daily/monthly caps, 15s deduplication, HTTP `402` cooldown fallback, English `$0` routing, and SOS independence).
