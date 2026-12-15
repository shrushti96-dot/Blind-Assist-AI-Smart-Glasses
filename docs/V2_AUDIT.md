# NeuroEdge V2 — Stage 1 Repository Audit & Baseline Build Report

**Date:** 2026-12-15  
**Target Upgrade:** NeuroEdge Blind Assist Companion V1 → V2 (ESP32-S3 OV3660 + Android Offline-First Edge AI + ZOSMIC Bluetooth Audio Sunglasses)  
**Git Branch Strategy:** Original V1 baseline preserved untouched on `main`; V2 audit and upcoming staged work isolated on `v2-dev`.

---

## 1. Repository Structure & Project Identification

### 1.1 Android Gradle Project Root
- **Actual Android Gradle Root:** `Final Product/BlindAssistCompanion/`
  - `settings.gradle.kts` (`rootProject.name = "Blind Assist Companion"`, `include(":app")`)
  - `build.gradle.kts` (top-level plugin declarations)
  - `gradle.properties` (`org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8`, `android.useAndroidX=true`, `android.nonTransitiveRClass=true`)
  - `gradlew` / `gradlew.bat` + `gradle/wrapper/`
  - `gradle/libs.versions.toml`
  - `app/build.gradle.kts` (`applicationId = "com.example.blindassistcompanion"`)

### 1.2 Final-Product Android Source vs. Legacy Phases
- **Final-Product Android App (V1 Baseline):** `Final Product/BlindAssistCompanion/app/src/`
  - `main/AndroidManifest.xml`
  - `main/java/com/example/blindassistcompanion/` (MVVM + Hilt + Room + Jetpack Compose + Navigation 3)
  - `main/res/`
  - `test/` and `androidTest/` (leftover template unit/UI tests)
- **Deprecated / Legacy V1 & Prototype Artifacts:**
  - `Final Product/BlindAssistCompanion/server.py` — Raspberry Pi Zero 2W Flask HTTP backend (`gpiozero`, `rpicam-jpeg`, `arecord`). **Not started; to be excluded from V2 runtime.**
  - `Final Product/BlindAssistCompanion/english_test.wav` & `temp_test.m4a` (0 bytes) — ad-hoc test audio files.
  - `Final Product/BlindAssistCompanion/artifacts/implementation_plan.md` — empty 0-byte file.
  - `Final Product/BlindAssistCompanion/build_errors.txt` — prior `JAVA_HOME` error log.
  - `phase 1/` — early Python desktop/Pi prototype (`main.py`, `camera/webcam.py`, `detection/detector.py` using Ultralytics `yolov8n.pt`, `audio/speaker.py` using `pygame.mixer`, `voice/listener.py` using `vosk-model-small-en-us-0.15/`, `config/settings.py`, `utils/fps.py`, `deployment_notes.txt`).
  - `project images/` — documentation banners, hackathon photos, V1 UI screenshots, and V2 sunglasses concept image.

---

## 2. Gradle, SDK, Kotlin, JDK & Tooling Inspection

### 2.1 Gradle & Dependency Versions (`gradle/wrapper/gradle-wrapper.properties`, `gradle/libs.versions.toml`, `app/build.gradle.kts`)
| Component | Configured Value |
| :--- | :--- |
| **Gradle Wrapper** | `9.1.0` (`gradle-9.1.0-bin.zip`) |
| **Android Gradle Plugin (AGP)** | `9.0.1` |
| **Kotlin** | `2.3.20` (`compose-compiler`, `kotlin-serialization`) |
| **KSP** | `2.3.9` |
| **Java / JVM Toolchain** | `JavaVersion.VERSION_17`, `jvmToolchain(17)` (`.idea/misc.xml` specifies `project-jdk-name="jbr-21"`) |
| **Foojay Toolchain Resolver** | `org.gradle.toolchains.foojay-resolver-convention` `1.0.0` |
| **Android SDK** | `compileSdk = 36`, `targetSdk = 36`, `minSdk = 26` |
| **Compose BOM** | `2026.03.01` |
| **AndroidX Core / Lifecycle / Activity** | `core-ktx` `1.18.0`, `lifecycle` `2.10.0`, `activity-compose` `1.13.0` |
| **Navigation 3** | `androidx.navigation3:navigation3-runtime/ui` `1.0.1`, `lifecycle-viewmodel-navigation3` `2.10.0` |
| **Hilt** | `2.59.2`, `androidx-hilt-navigation-compose` `1.2.0` |
| **CameraX** | `1.4.0-beta01` (`core`, `camera2`, `lifecycle`, `view`) |
| **ML Kit Face Detection** | `com.google.mlkit:face-detection:16.1.6` |
| **Room** | `2.7.0-alpha11` (`room-runtime`, `room-ktx`, `room-compiler` via KSP) |
| **Gemini SDK** | `com.google.ai.client.generativeai:generativeai:0.9.0` |
| **Networking & Serialization** | `retrofit:2.9.0`, `okhttp:4.12.0`, `okhttp-logging:4.12.0`, `kotlinx-serialization-json:1.6.3`, `retrofit2-kotlinx-serialization-converter:1.0.0` |
| **Location** | `play-services-location:21.0.1`, `kotlinx-coroutines-play-services:1.7.3` |

### 2.2 Installed Local Tools
| Tool | Status | Details |
| :--- | :--- | :--- |
| **Git** | Installed | `C:\Users\Shrushti Shinde\AppData\Local\Microsoft\WinGet\Packages\Git.MinGit_Microsoft.Winget.Source_8wekyb3d8bbwe\cmd\git.exe` |
| **GitHub CLI (`gh`)** | Installed & Authenticated | `C:\Program Files\GitHub CLI\gh.exe` (logged in as `shrushti96-dot`) |
| **Java / JDK (Android Studio JBR)** | Installed & Configured (Stage 1.5) | `C:\Program Files\Android\Android Studio\jbr` (`openjdk version "25.0.4.1"`); `JAVA_HOME` and User `PATH` configured; Gradle `9.1.0` confirms full Java 25 support |
| **Android SDK & ADB** | Installed & Configured (Stage 1.5) | `C:\Users\Shrushti Shinde\AppData\Local\Android\Sdk`; `ANDROID_HOME`, `ANDROID_SDK_ROOT`, User `PATH`, and git-ignored `local.properties` configured. Installed packages: `platforms;android-36`, `platforms;android-37.0`, `build-tools;36.0.0`, `platform-tools` (`adb` `1.0.41` / `37.0.3`), `cmdline-tools;latest` (`19.0` / `13114758`) |

---

## 3. Existing Architecture & Feature Audit

### 3.1 Raspberry Pi, Flask, ToF, Hardcoded IP & Python Backend Dependencies
1. `Final Product/BlindAssistCompanion/server.py` — Flask server on port `5000` with `gpiozero` (`BUTTON_PIN = 17`), `rpicam-jpeg`, `arecord`, and hardcoded `"tofStatus": "ACTIVE"` / `"tofDistanceMm": 0.0` in `/api/v1/status`.
2. `data/remote/PiCameraClientImpl.kt` — Hardcodes `http://10.72.59.7:5000/api/v1/` endpoints (`camera/snapshot`, `status`, `camera/audio`, `trigger/ai`, `resume`, `pause`).
3. `data/tts/PiTtsRepositoryImpl.kt` — Hardcodes `http://10.72.59.7:5000/api/v1/speaker/speak` and is currently the **active** `TtsRepository` binding in `di/AppModule.kt`.
4. `domain/model/PiTelemetry.kt` — Pi-coupled telemetry schema (`tofStatus`, `tofDistanceMm`, Pi CPU temperature, battery/voltage, firmware version).
5. `data/repository/Stubs.kt` (`DeviceRepositoryImpl`, `HotspotRepositoryImpl`) — Polls `piCameraClient.fetchTelemetry()` every 1s; stub hotspot connect/disconnect.
6. `data/ble/` (`BleScannerImpl.kt`, `BleConnectionManager.kt`, `GattServiceDefinitions.kt`, `BleRepositoryImpl.kt`) — BLE GATT client targeting Pi service UUID `12345678-1234-5678-1234-56789abcdef0`, decoding `tofStatus` and encoding Pi commands (`StartWifi`, `RebootDevice`, `ShutdownDevice`, etc.).
7. `domain/scene/DescribeSurroundingsUseCase.kt` & `domain/usecase/SyncFamilyDatabaseUseCase.kt` — Call `piCameraClient.pauseBackgroundAi()`/`resumeBackgroundAi()`, `DeviceCommand.StartWifi`, and hardcoded SoftAP `"BlindAssist_Pi"` / `"blindassist123"`.
8. `domain/scene/AiAssistantUseCase.kt` — Calls `piCameraClient.pauseBackgroundAi()`, `fetchLatestSnapshot()`, `resumeBackgroundAi()`.
9. `presentation/dashboard/DashboardViewModel.kt` — Handles `"OBSTACLE_CLOSE"` with ToF prompt (`"WARNING: The ToF sensor has detected an obstacle..."`), calls `piCameraClient.triggerAiRecording()`.
10. `presentation/dashboard/DashboardScreen.kt` — Displays `"Connected with raspi zero 2 w"` and `"Pi diagnostics"`.
11. `presentation/faces/EnrollmentProgressViewModel.kt` & `FamilyDetailsScreen.kt` — Reference `"Synced to Raspberry Pi!"` / `"the Raspberry Pi"`.
12. `presentation/sos/SosViewModel.kt` — Injects `PiCameraClient` and calls `piCameraClient.resumeBackgroundAi()` in `finally`.
13. `phase 1/` — Standalone Python/OpenCV/Ultralytics/Pygame/Vosk prototype.

### 3.2 Existing AI, Audio, Family DB & SOS Implementations
- **Gemini Cloud:** `GeminiGenerativeAiRepositoryImpl.kt` uses `GenerativeModel(modelName = "gemini-2.5-flash-lite", ...)` with `maxOutputTokens = 60`.
- **Sarvam AI (Cloud STT/TTS):** `SarvamApiService.kt` (`https://api.sarvam.ai/`, `sarvam-1` TTS, `saaras:v3` STT) + `SarvamTtsRepositoryImpl.kt` (cache WAV + `MediaPlayer` with `USAGE_VOICE_COMMUNICATION`). Used by `AiAssistantUseCase.kt` for STT transcription.
- **TTS & Audio Recording:**
  - `AndroidTtsRepositoryImpl.kt`: Uses Android `TextToSpeech` with `USAGE_VOICE_COMMUNICATION` (currently injected directly only for `"Listening"` prompt in `AiAssistantUseCase`).
  - `PiTtsRepositoryImpl.kt`: Bound as `TtsRepository` in `AppModule.kt`.
  - `BluetoothAudioRecorderImpl.kt`: Records M4A/AAC via `MediaRecorder` (`VOICE_COMMUNICATION`) and toggles `startBluetoothSco()`/`stopBluetoothSco()`.
- **Family Recognition & Room DB:**
  - `AppDatabase.kt` (Room v2, `"blind_assist_db"`), `FamilyDao.kt`, `FamilyMemberEntity.kt` (`encryptedEmbedding: ByteArray`).
  - Enrollment flow: `AddFamilyScreen.kt` → `EnrollmentProgressScreen.kt` + `FaceAnalyzer.kt` (CameraX + ML Kit Face Detection for 5 angles) → `EnrollmentProgressViewModel.kt` → `FaceEmbeddingPipelineImpl.kt` → `FamilyRepositoryImpl.kt`.
  - Recognition helper: `RecognizeFamilyMemberUseCase.kt` (cosine similarity `>= 0.65`, directional `"on left"` / `"ahead"` / `"on right"` TTS). **Not currently wired to any live camera stream.**
- **Emergency SOS:**
  - `SosViewModel.kt`: Fetches `FusedLocationProviderClient.lastLocation` and loops over `emergencyPriority` contacts calling `SmsManager.sendTextMessage(...)` with `null` sent/delivery `PendingIntent`s; coupled to `PiCameraClient`.
  - `SosScreen.kt`: Requires a 3-second hold on the main red button to launch SOS permissions/trigger; single-tap and double-tap on the SOS button trigger `onSceneDescribe` and `onAiAssistant`.

### 3.3 Simulated Hardware Telemetry, Compile Errors & Incomplete Implementations
1. **Compile-time Blocker (`Navigation.kt`):** Imports and calls `com.example.blindassistcompanion.presentation.device.DeviceStatusScreen` (lines 15, 42), which **does not exist** in `app/src/`.
2. **Dead Navigation Callbacks (`Navigation.kt`):** `onNavigateToSettings = { /* TODO */ }` and `onNavigateToAssistant = { /* TODO */ }`.
3. **Fake Dashboard Connection UI (`DashboardScreen.kt`):** `HeaderSection` hardcodes `"Device connected"` regardless of `connectionState`; `ConnectionSuccessCard` hardcodes `"Connection Successful"`, `"Connected with raspi zero 2 w"`, `"Strong Signal"`, `"12 ms"`, `"Secure / Encrypted"`.
4. **Demo Spoofing (`DashboardViewModel.kt`, `RunDemoUseCase.kt`):** `_demoActive` fabricates `ConnectionState.Connected` and synthetic `PiTelemetry` (`12.0f` V, `15f` FPS, `v1.0-DEMO`); `RunDemoUseCase` speaks hardcoded `"Mother detected ahead"` and fake scene text.
5. **Stubbed ML & Persistence (`FaceEmbeddingPipelineImpl.kt`, `FamilyRepositoryImpl.kt`):**
   - `FaceEmbeddingPipelineImpl.generateEmbedding()` is an MVP stub returning `(face.boundingBox.width() + i) / 1000f` — no actual MobileFaceNet / LiteRT inference.
   - `FamilyRepositoryImpl.encodeEmbedding()` returns `ByteArray(embedding.size * 4)` (all zeros) and `decodeEmbedding()` returns `FloatArray(bytes.size / 4)` (all zeros) — embeddings are neither encrypted nor persisted.
6. **Stubbed Device/Hotspot/BLE (`Stubs.kt`, `BleConnectionManager.kt`, `BleRepositoryImpl.kt`, `SyncFamilyDatabaseUseCase.kt`):**
   - `DeviceRepositoryImpl.syncFaceEmbeddings` and `requestSceneDescription` are stubs.
   - `HotspotRepositoryImpl` flips a boolean without performing Wi-Fi connection.
   - `BleConnectionManager` hardcodes `firmwareVersion = "1.0.0"`, leaves `EMERGENCY_CHARACTERISTIC_UUID` empty, and `BleRepositoryImpl._telemetryFlow` is unused.
   - `SyncFamilyDatabaseUseCase` only logs JSON.
7. **Unimplemented SOS & Details Actions (`SosScreen.kt`, `FamilyDetailsScreen.kt`):**
   - `SosScreen` buttons `"Call contact"`, `"Share location"`, `"WhatsApp alert"`, and `"Send SMS"` all have `onClick = { /* TODO */ }`.
   - `SosViewModel` lacks `PendingIntent` delivery/failure tracking for SMS.
   - `FamilyDetailsScreen` edit icon is `onClick = { /* Handle Edit */ }`.
8. **Unused Scaffold Remnants:** `ui/main/MainScreen.kt`, `MainScreenViewModel.kt`, `data/DataRepository.kt`, `MainScreenTest.kt`, `MainScreenViewModelTest.kt`.

### 3.4 Credential & Secret Scan
- **No live API keys, tokens, or secrets were found in the repository.**
- `GeminiGenerativeAiRepositoryImpl.kt` line 16 contains the placeholder string `"YOUR_GEMINI_API_KEY_HERE"`.
- `app/build.gradle.kts` reads `SARVAM_API_KEY` from `local.properties` (which is absent in the workspace, defaulting to `""`).
- **Security Note for V2:** `AppModule.kt` line 95 enables `HttpLoggingInterceptor.Level.BODY` on an `OkHttpClient` carrying the `api-subscription-key` header; logging must be redacted/disabled in release builds and Gemini keys must be supplied safely via `BuildConfig` / user settings rather than source literals.

---

## 4. File Classification for NeuroEdge V2

### 4.1 Files to Retain (with targeted updates as needed)
- `Final Product/BlindAssistCompanion/gradle/*`, `gradlew`, `gradlew.bat`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`
- `Final Product/BlindAssistCompanion/app/build.gradle.kts`, `app/src/main/AndroidManifest.xml` (permissions/deps updated per stage)
- `BlindAssistApplication.kt`, `MainActivity.kt`, `NavigationKeys.kt`, `theme/*`
- `data/local/AppDatabase.kt`, `FamilyDao.kt`, `FamilyMemberEntity.kt`
- `domain/model/ConnectionState.kt`, `FaceModels.kt`
- `domain/repository/FamilyRepository.kt`, `TtsRepository.kt`, `AudioRecorder.kt`
- `domain/usecase/FamilyUseCases.kt`, `RecognizeFamilyMemberUseCase.kt`
- `data/tts/AndroidTtsRepositoryImpl.kt`, `data/audio/BluetoothAudioRecorderImpl.kt`
- `presentation/faces/AddFamilyScreen.kt`, `EnrollmentProgressScreen.kt`, `FamilyListScreen.kt`, `FamilyDetailsScreen.kt` (remove Pi wording), `camera/FaceAnalyzer.kt`

### 4.2 Files to Refactor
- `di/AppModule.kt` (bind `AndroidTtsRepositoryImpl` as primary `TtsRepository`, remove `PiCameraClient`/Pi bindings, add ESP32 Wi-Fi frame source + LiteRT/AI bindings, fix HTTP logging)
- `Navigation.kt` (implement `DeviceStatusScreen` for ESP32 + phone + BT audio, wire `Settings` and `Assistant` routes)
- `presentation/dashboard/DashboardScreen.kt` & `DashboardViewModel.kt` (remove spoofed `ConnectionSuccessCard` / `raspi zero 2 w` / ToF prompt / demo telemetry; show real ESP32 Wi-Fi stream, phone AI, and BT audio status; wire safety alert priority)
- `presentation/sos/SosViewModel.kt` & `SosScreen.kt` (decouple from `PiCameraClient`, add SMS `SENT`/`DELIVERED`/`FAILED` tracking via `PendingIntent`, implement `Call contact` / `Share location` / `Send SMS` / `WhatsApp alert` or remove unsupported stubs cleanly, keep SOS independent of AI)
- `data/ml/FaceEmbeddingPipelineImpl.kt` & `data/repository/FamilyRepositoryImpl.kt` (replace stub with real MobileFaceNet LiteRT inference + Android Keystore AES-GCM encryption of embeddings in Room)
- `presentation/faces/EnrollmentProgressViewModel.kt` (remove Pi sync step/messages)
- `domain/scene/DescribeSurroundingsUseCase.kt` & `AiAssistantUseCase.kt` (switch frame source from Pi to ESP32 local Wi-Fi frame buffer; route offline speech/local multimodal first with optional Gemini cloud fallback; avoid blocking audio/camera)
- `data/ai/GeminiGenerativeAiRepositoryImpl.kt` (optional cloud fallback only; secure API key loading; align prompts with grounded safety rules)

### 4.3 Files to Remove from the V2 Runtime
- `Final Product/BlindAssistCompanion/server.py` (Raspberry Pi Flask backend)
- `Final Product/BlindAssistCompanion/english_test.wav`, `temp_test.m4a`, `build_errors.txt`, `artifacts/implementation_plan.md`
- `data/remote/PiCameraClientImpl.kt` & `PiCameraClient` interface in `domain/repository/SceneRepositories.kt`
- `data/tts/PiTtsRepositoryImpl.kt`
- `domain/model/PiTelemetry.kt` & `DeviceCommand.kt` (replace with ESP32/local-system status models)
- `data/ble/BleConnectionManager.kt`, `BleScannerImpl.kt`, `GattServiceDefinitions.kt`, `data/repository/BleRepositoryImpl.kt`, `domain/repository/BleRepository.kt`
- `data/repository/Stubs.kt` (`DeviceRepositoryImpl`, `HotspotRepositoryImpl`), `domain/repository/DeviceRepository.kt`, `HotspotRepository.kt`
- `domain/usecase/DeviceUseCases.kt`, `SyncFamilyDatabaseUseCase.kt`, `RunDemoUseCase.kt`
- `data/sarvam/SarvamApiService.kt`, `data/tts/SarvamTtsRepositoryImpl.kt` (unless explicitly retained as optional cloud fallback)
- Unused template files (`ui/main/MainScreen.kt`, `MainScreenViewModel.kt`, `data/DataRepository.kt`, `MainScreenTest.kt`, `MainScreenViewModelTest.kt`)
- `phase 1/` (retain only as historical reference on `main`/repo archive, excluded from V2 Android build/runtime)

---

## 5. Baseline Build Status (Stage 1 → Stage 1.5)

### 5.1 Initial Stage 1 Failure (Pre-Environment Setup)
- **Command:** `Push-Location "Final Product\BlindAssistCompanion"; .\gradlew.bat assembleDebug --no-daemon`
- **Exit Status:** `1` (`ERROR: JAVA_HOME is not set and no 'java' command could be found in your PATH.`)

### 5.2 First Post-Environment Compilation Attempt (Pre-Fix)
- **Command:** `.\gradlew.bat assembleDebug --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
- **Exit Status:** `1` (`BUILD FAILED in 6m 19s`)
- **Failure:** `:app:compileDebugKotlin` failed exclusively on:
  - `Navigation.kt:15:54 Unresolved reference 'device'.`
  - `Navigation.kt:42:13 Unresolved reference 'DeviceStatusScreen'.`

### 5.3 Stage 1.5 Verified Baseline Build & Unit Tests (Post-Fix)
- **Fix Applied:** Added minimal [DeviceStatusScreen.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/device/DeviceStatusScreen.kt) (`onNavigateBack: () -> Unit`) using the existing Compose dark Material 3 styling and displaying explicit `Disconnected` / `Unavailable` status without fabricated telemetry.
- **Debug APK Build Command:** `.\gradlew.bat assembleDebug --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
  - **Exit Status:** `0` (`BUILD SUCCESSFUL in 1m 29s`)
  - **APK Output Path:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`
  - **APK Size:** `61,725,450` bytes (`58.87 MiB`)
- **Unit Test Command:** `.\gradlew.bat testDebugUnitTest --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
  - **Exit Status:** `0` (`BUILD SUCCESSFUL in 1m 11s`)
  - **Test Results (`MainScreenViewModelTest`):** `2` tests run, `0` failures, `0` errors, `0` skipped.
- **Modified / Added Tracked Files in Stage 1.5 (`v2-dev`):**
  - `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/device/DeviceStatusScreen.kt` (added)
  - `docs/V2_AUDIT.md` (updated)
  - `.gitignore` (added at repo root to keep `.idea/`, `local.properties`, and generated artifacts untracked)
  - `Final Product/BlindAssistCompanion/local.properties` (created locally; verified ignored by Git)

---

## 6. Proposed Stage-by-Stage V2 Migration Plan

1. **Stage 1 (Completed Audit):** Preserve V1 on `main`, branch `v2-dev`, document audit & initial build blockers in `docs/V2_AUDIT.md`.
2. **Stage 1.5 (Completed Baseline Build):** Configure Android Studio JBR (Java 25), Android SDK Platform 36, `cmdline-tools`, `local.properties`, and minimal `DeviceStatusScreen.kt`; verify `assembleDebug` APK and `testDebugUnitTest` pass on `v2-dev`.
3. **Stage 2 (V2 Skeleton Cleanup & Removal of Pi/ToF/Demo Spoofing):** Remove unused template/Pi/ToF/BLE/Sarvam-coupling blockers, replace spoofed dashboard telemetry and demo spoofing with honest state, and prepare clean V2 interfaces.
3. **Stage 3 (ESP32-S3 Wi-Fi Camera Transport & Disconnection Handling):** Implement ESP32-S3 OV3660 local Wi-Fi HTTP/MJPEG/JPEG frame receiver with explicit connection health, latency/FPS telemetry, and immediate spoken camera/Bluetooth audio disconnection alerts.
4. **Stage 4 (Offline Core Vision — LiteRT YOLOv8n INT8 & Obstacle Tracking):** Integrate LiteRT runtime + INT8 YOLOv8n detection, frame-to-frame object tracking, directional zones (left/center/right), urgency prioritization over normal AI speech, and grounded warnings (no fabricated physical distances).
5. **Stage 5 (Offline OCR, Colour Analysis & Real MobileFaceNet):** Bundle offline OCR (ML Kit Text Recognition / bundled model), local colour analysis, real MobileFaceNet LiteRT inference, Keystore AES-GCM encrypted Room embeddings, and live camera family recognition.
6. **Stage 6 (Offline Speech, Multimodal Local AI & Redmi Note 14 Pro Benchmarking):** Confirm Redmi Note 14 Pro hardware specs, benchmark candidate local multimodal/depth models via AI Edge Gallery, integrate offline STT + Android TTS + selected local multimodal model + optional Gemini cloud fallback.
7. **Stage 7 (Independent Emergency SOS & End-to-End Verification):** Refactor SOS to operate independently of AI with SMS `SENT`/`DELIVERED`/`FAILED` `PendingIntent` tracking, real emergency action buttons, accessibility polish, and on-device verification.
