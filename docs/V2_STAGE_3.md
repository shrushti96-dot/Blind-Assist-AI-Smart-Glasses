# NeuroEdge V2 — Stage 3: Multilingual Speech, On-Device Visual Intelligence, Object Detection & OCR

- **Date:** 2026-12-17
- **Branch:** `v2-dev` (`main` untouched at `19f26f7`)
- **Hardware Target:** Redmi Note 14 Pro 5G (`24090RA29I`, Android 16, HyperOS 3.0.305.0, MediaTek MT6878, 8 GB physical RAM, `arm64-v8a`, ADB serial `MF55HMXSYPVGJ7WK`)
- **Build Stage:** `Stage 3`
- **APK Size / SHA-256:** `81,677,381` bytes (`~77.9 MiB`) / `6eb4f8bed3f31854dd42a3829425f61dec2347be5366b2f22661775704bd82e3`

---

## 1. Completed Software Architecture & Implementation (3A–3F)

### Stage 3A — Sarvam Multilingual STT Proxy, Hindi-Lock Fix & Phone CameraX Source
- **Sarvam `saaras:v4` & 23-Language Registry:**
  - Updated [SarvamApiService.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/sarvam/SarvamApiService.kt) to parse optional `language_probability` alongside `transcript` and `language_code`.
  - Updated [AppModule.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/di/AppModule.kt) so Retrofit routes to `BuildConfig.SARVAM_PROXY_URL` with an `Authorization: Bearer <SARVAM_PROXY_TOKEN>` header when configured, and only hits `https://api.sarvam.ai/` directly if a local developer key is configured in `local.properties` (never committed).
  - Expanded `ExtensibleLanguageRegistry` in [TtsSettingsAndTemplates.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/TtsSettingsAndTemplates.kt) to all 23 Sarvam `saaras:v4` languages while marking `offlineTtsVerified` and `commandRoutingSupported` honestly per language.
- **Stage 2I Hindi-Lock Bug Fix:**
  - Updated `LanguageDetectionResolver` in [SpeechRecognitionManager.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/SpeechRecognitionManager.kt), [DefaultSpeechRecognitionManager.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/DefaultSpeechRecognitionManager.kt), and [AssistantSessionStateMachine.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt) so uncalibrated Whisper `"hi"` language tags no longer lock clear ASCII English utterances into Hindi (`providerConfidence >= 0.65f` is required to override ASCII script), Devanagari script alone never picks Hindi vs Marathi, and Automatic mode starts sessions at `EN_IN` rather than inheriting stale Hindi fallback.
- **Minimal Sarvam FastAPI Proxy (`backend/sarvam_proxy/`):**
  - Added [main.py](backend/sarvam_proxy/main.py), [requirements.txt](backend/sarvam_proxy/requirements.txt), [Dockerfile](backend/sarvam_proxy/Dockerfile), [.env.example](backend/sarvam_proxy/.env.example), and [README.md](backend/sarvam_proxy/README.md).
  - Enforces server-side `SARVAM_API_KEY` env var, client Bearer auth (`NEUROEDGE_PROXY_TOKEN`), per-IP sliding-window rate limiting (`30 req / 60s`), `2 MiB` max in-memory audio payload, `15.0s` upstream timeout, zero disk audio retention, and zero transcript logging.
- **Lifecycle-Aware Phone CameraX Source:**
  - Added `CameraSourceType.PHONE_CAMERAX` in [CameraModels.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/model/CameraModels.kt) and implemented [PhoneCameraSource.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/camera/PhoneCameraSource.kt) with `ProcessCameraProvider`, rear `ImageAnalysis` (`RGBA_8888`, `STRATEGY_KEEP_ONLY_LATEST`), rotation correction, explicit `CAMERA` runtime permission verification, `CameraFrameFreshnessGuard` (`1,500 ms` age window rejecting stale/pre-request frames), and clean resource unbinding.
  - Updated [CameraRepositoryImpl.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/repository/CameraRepositoryImpl.kt), [MainActivity.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/MainActivity.kt), [DashboardViewModel.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardViewModel.kt), and [DeviceStatusScreen.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/device/DeviceStatusScreen.kt) with a runtime camera source toggle (`Phone Cam` default standby / `ESP32-S3` placeholder).

### Stage 3B — Offline Object Detection
- **Runtime & Dependencies:** `com.google.ai.edge.litert:{litert,litert-api,litert-support}:2.4.1` (Java packages `org.tensorflow.lite.{Interpreter,DataType,Tensor}` + 16 KB aligned `libLiteRt.so` & `liblitert_jni.so`).
- **Bundled Model & Provenance:**
  - Path: [efficientdet_lite0_int8.tflite](Final%20Product/BlindAssistCompanion/app/src/main/assets/models/efficientdet_lite0_int8.tflite) (stored uncompressed via `noCompress += listOf("tflite", "litertlm", "task")`).
  - License: **Apache-2.0** (official TensorFlow Lite / Edge EfficientDet-Lite0 INT8 COCO detector with embedded `labels.txt` metadata, 90 COCO labels).
  - Size: `4,602,795` bytes (`~4.39 MiB`).
  - SHA-256: `0720bf247bd76e6594ea28fa9c6f7c5242be774818997dbbeffc4da460c723bb`.
  - Optional future upgrade slot: places user-supplied YOLOv8n INT8 weights at `files/vision_models/yolov8n_int8.tflite` automatically if present.
- **Implementation:** [VisionModels.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/vision/VisionModels.kt), [ObjectDetectionPostProcessor.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/ObjectDetectionPostProcessor.kt), and [LiteRtObjectDetector.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/LiteRtObjectDetector.kt) supporting 4-tensor SSD outputs and 1-tensor YOLOv8 letterbox + NMS outputs, horizontal image zones (`LEFT`, `CENTER`, `RIGHT`), latency measurement, and explicit refusal to fabricate physical distances or route safety claims.

### Stage 3C — Offline Bundled OCR
- **Runtime:** Google ML Kit Text Recognition v2 bundled dependencies `com.google.mlkit:text-recognition:16.0.1` and `com.google.mlkit:text-recognition-devanagari:16.0.1` (`libmlkit_google_ocr_pipeline.so`, works offline with zero manual model download).
- **Implementation:** [MlKitOcrEngine.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/MlKitOcrEngine.kt) and [OcrReadingOrderFormatter.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/OcrReadingOrderFormatter.kt) providing dual Latin + Devanagari recognition on fresh camera frames, overlap deduplication preserving Devanagari script, top-to-bottom/left-to-right reading-order reconstruction, Laplacian variance blur detection (`< 38.0f`) and low-luma darkness warning (`< 28.0f`), verbatim preservation of numbers/names/addresses, and Android TTS readout.

### Stage 3D — Offline Gemma-4-E2B-it Multimodal & Local Color Backup
- **Verified Gemma Specification (`litertlm-android:0.20.1`):**
  - Model ID: `litert-community/gemma-4-E2B-it-litert-lm`
  - Filename: `gemma-4-E2B-it.litertlm` (`2,588,147,712` bytes, SHA-256 `181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c`)
  - Runtime: `com.google.ai.edge.litertlm:litertlm-android:0.20.1` (`Engine`, `EngineConfig`, `Backend.GPU()` with `Backend.CPU(numOfThreads = 4)` fallback, `ConversationConfig`, `Contents.of(Content.ImageBytes(...), Content.Text(...))`).
  - Note: Google AI Edge Gallery's private app storage cannot be read cross-app on Android 16; therefore, [GemmaVisualAiEngine.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/GemmaVisualAiEngine.kt) and [SettingsScreen.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/settings/SettingsScreen.kt) provide a **one-time Storage Access Framework (SAF) `.litertlm` file import** that verifies size/SHA-256 and persists weights in `files/vision_models/` across APK upgrades. Never bundled in APK and never auto-downloaded without user action.
- **Zero-Weight Color Backup & Cloud Fallback:**
  - Added [AndroidLocalColorAnalyzer.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/AndroidLocalColorAnalyzer.kt) (HSV center-ROI color classification without neural weights).
  - Retained existing optional cloud `GeminiGenerativeAiRepositoryImpl` as secondary fallback for advanced questions when online & configured.

### Stage 3E — Unified Voice & Visual Pipeline
- Added [VisualPipelineCoordinator.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/vision/VisualPipelineCoordinator.kt) and wired it into [AssistantSessionStateMachine.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt) and [DashboardScreen.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardScreen.kt).
- Connects `DESCRIBE_SCENE`, `DETECT_OBJECTS`, `READ_TEXT`, `IDENTIFY_COLOR`, visual follow-ups, and the `Read text` dashboard quick button (including runtime `CAMERA` permission prompting) while preserving the Stage 2I dark `#0B0B0F` / soft teal `#80B8A8` dashboard design.

### Stage 3F — 8 GB Physical RAM, Thermal & Lifecycle Governance
- Added [SystemResourceGovernor.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/performance/SystemResourceGovernor.kt) reading real `ActivityManager.MemoryInfo`, process `PSS`/`RSS`, and `PowerManager.currentThermalStatus`.
- Enforces mutual exclusion on 8 GB physical RAM: unloads `WhisperSpeechRecognitionEngine` and `LocalObjectDetector` before loading Gemma, blocks Gemma initialization if `availPhysicalRamMb < 1,600 MB` or thermal status is `Severe`/`Critical`/`Emergency`, and unloads Gemma + LiteRT detector in [BlindAssistApplication.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/BlindAssistApplication.kt) `onTrimMemory()`.
- Surfaced measured metrics and thermal status on [DeviceStatusScreen.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/device/DeviceStatusScreen.kt).
- **Build Compatibility Fix in [app/build.gradle.kts](Final%20Product/BlindAssistCompanion/app/build.gradle.kts):** `litertlm-android:0.20.1` and `litert-api:2.4.1` ship Kotlin 2.4.0 metadata (`mv=[2,4,0]`), which exceeded Hilt `2.59.2`'s default `kotlin-metadata-jvm` reader (`2.3.0`). Added a scoped `resolutionStrategy.force("org.jetbrains.kotlin:kotlin-metadata-jvm:2.4.21")` strictly on annotation-processor / KSP / Hilt processor configurations so Hilt compiles cleanly without altering runtime Kotlin or Hilt versions.

---

## 2. Native Binary 16 KB Alignment & Build Verification

Verified via `llvm-readelf.exe -l` from NDK `28.2.13676358` across all 9 `lib/arm64-v8a/*.so` libraries packaged inside `app-debug.apk`:

| Library | Size (bytes) | `LOAD` `p_align` | Source |
|---|---:|---|---|
| `libLiteRt.so` | 5,935,696 | `0x4000` (16 KB) | `litert:2.4.1` |
| `libLiteRtClGlAccelerator.so` | 3,415,408 | `0x4000` (16 KB) | `litert:2.4.1` |
| `liblitert_jni.so` | 220,808 | `0x4000` (16 KB) | `litert:2.4.1` |
| `liblitertlm_jni.so` | 10,858,072 | `0x4000` (16 KB) | `litertlm-android:0.20.1` |
| `libmlkit_google_ocr_pipeline.so` | 11,064,544 | `0x4000` (16 KB) | ML Kit Text Recognition `16.0.1` |
| `libface_detector_v2_jni.so` | 8,335,920 | `0x4000` (16 KB) | ML Kit Face Detection `16.1.6` |
| `libneuroedge_whisper.so` | 2,874,808 | `0x4000` (16 KB) | Built CMake `whisper.cpp v1.9.6` |
| `libimage_processing_util_jni.so` | 29,008 | `0x4000` (16 KB) | CameraX `1.4.0-beta01` |
| `libandroidx.graphics.path.so` | 10,096 | `0x4000` (16 KB) | Jetpack Compose / Graphics |

### Gradle & Python Verification Results
- **Unit Test & Build Command:** `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon --stacktrace` -> **exit `0` (`BUILD SUCCESSFUL`)**
- **Unit Tests (`TEST-*.xml`):** **55 total, 55 passed, 0 failed, 0 errors, 0 skipped** across 11 suites:
  - Existing 51 tests preserved (`Stage2HAccessibilityTest`: 9, `CameraArchitectureTest`: 5, `DescribeSurroundingsAndAiTest`: 3, `DashboardViewModelTest`: 3, `SosViewModelTest`: 3, `HybridAssistantIntegrationTest`: 9, `SpeechDiagnosticsTest`: 6, `Stage2IVoiceFirstTest`: 4, `WhisperIntegrationTest`: 7, `MainScreenViewModelTest`: 2)
  - New `Stage3VisionAndSpeechTest`: 4 passed (`languageDetectionResolver_doesNotLockAsciiEnglishToHindiWithoutHighConfidence`, `cameraFrameFreshnessGuard_rejectsStaleAndPreRequestFrames`, `objectDetectionPostProcessor_parsesSsdAndYoloWithNmsAndZones`, `ocrReadingOrderFormatter_preservesVerbatimNumbersAndDevanagariAndReadingOrder`)
- **Sarvam Proxy Syntax Check:** `python -m py_compile backend/sarvam_proxy/main.py` -> **exit `0`**

---

## 3. Physical Redmi Verification vs. Pending Interactive Tests

### Verified Directly on Connected Redmi Note 14 Pro 5G (`MF55HMXSYPVGJ7WK`)
- **`adb install -r`:** `Performing Streamed Install` -> **`Success`** (`lastUpdateTime=2026-12-17 18:14:49`), existing data untouched.
- **Installed `base.apk` SHA-256:** `6eb4f8bed3f31854dd42a3829425f61dec2347be5366b2f22661775704bd82e3` (exact match to build output).
- **Whisper Model Preserved:** `files/whisper_models/ggml-tiny-q5_1.bin` (`32,152,673` bytes) verified intact after install via `run-as`. `files/vision_models/` created cleanly.
- **Startup UI Verification (`after_stage3.png`):** Cleanly launches with zero crashes, dark `#0B0B0F` / teal `#80B8A8` dashboard, `Automatic Language · English` pill, `Glasses: Disconnected`, `Camera: Phone Camera (Standby)`, 2×2 grid (`Obstacle alerts`, `Read text`, `Navigation`, `Settings`), full-width red `Emergency SOS`, and `Developed by Team NeuroEdge`.
- **Startup Device Telemetry (`dumpsys meminfo`, `/proc/meminfo`, `dumpsys thermalservice`):**
  - Kernel physical RAM (`MemTotal`): `7,606,940 kB` (~7.25 GiB) | `MemAvailable`: `2,894,196 kB` (~2.76 GiB)
  - App idle memory: `TOTAL PSS = 233,507 kB` (`~228 MB`), `TOTAL RSS = 347,560 kB` (`~339 MB`)
  - Thermal status: `0` (Nominal), HAL CPU `50.96°C`, GPU `50.96°C`, Battery `36.0°C`
  - Package permissions pre-interaction: `RECORD_AUDIO: granted=true`, `CAMERA: granted=false` (requested automatically on first `Read text` tap or visual voice command).

### Pending Physical Interactive Benchmarks (Not Claimed Passed Yet)
The following end-to-end tests require interactive permission grant, spoken/printed test inputs, or external setup on the device:
1. Interactive `Read text` tap -> runtime `CAMERA` permission grant -> offline printed English, Hindi, and Marathi OCR readout & measured `ocrLatencyMs`.
2. Voice `"Detect objects"` / `"Describe surroundings"` -> live CameraX frame capture + bundled EfficientDet-Lite0 INT8 latency & RSS/PSS measurement.
3. One-time SAF import of `gemma-4-E2B-it.litertlm` (`2.59 GB`) in **Settings -> Offline Visual Intelligence (Gemma)** and GPU/CPU inference benchmark inside NeuroEdge.
4. Deployment of `backend/sarvam_proxy/` with `SARVAM_API_KEY` + live Sarvam `saaras:v4` Hindi/Marathi/English voice round-trip.

---

## 4. Language & Feature Capability Matrix

| Language / Mode | Offline TTS | Online STT (Sarvam `saaras:v4`) | Offline STT (`ggml-tiny-q5_1` / Native) | Bundled Offline OCR | Offline Scene Description (Gemma E2B) |
|---|---|---|---|---|---|
| `en-IN` | Verified | Ready via proxy config | Native EN verified offline + Whisper | Bundled Latin v2 | Pending `.litertlm` import |
| `hi-IN` | Verified | Ready via proxy config | Low accuracy on Tiny Q5_1 | Bundled Devanagari v2 | Pending `.litertlm` import |
| `mr-IN` | Verified | Ready via proxy config | Low accuracy on Tiny Q5_1 | Bundled Devanagari v2 | Pending `.litertlm` import |
| Other 20 Sarvam langs | OS voice dependent | Registry entries present | Not verified | Latin/Devanagari only | Not benchmarked |

---

## 5. Remaining Blockers & Stage 4 / Stage 5 Readiness
- **Offline HI/MR STT accuracy:** Tiny Q5_1 accuracy for Hindi/Marathi remains limited when offline; Sarvam `saaras:v4` via `backend/sarvam_proxy` is recommended whenever internet is available, while offline fallback stays honest without silent translation.
- **Gemma `.litertlm` file import:** Wait for the user to import `gemma-4-E2B-it.litertlm` once via Settings so `Describe scene` works offline without Gemini cloud fallback.
- **ESP32-S3 DFR1154 & ZOSMIC Bluetooth Glasses (Stages 4 & 5):** `PhoneCameraSource` and `Esp32CameraSource` cleanly share the `CameraSource` / `CameraFrame` / `CameraFrameFreshnessGuard` pipeline, and continuous obstacle monitoring remains deferred to Stage 5 as planned.
