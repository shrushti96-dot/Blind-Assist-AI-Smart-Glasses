# NeuroEdge V2 — Stage 2A & 2B: Android Architecture Migration

**Date:** 2026-12-16  
**Branch:** `v2-dev` (preserving `main` untouched at `19f26f7`)  
**Previous Verified Baseline:** `55718a2`  
**Android Gradle Root:** `Final Product/BlindAssistCompanion`

---

## 1. Summary of Migration

Stage 2A & 2B removes active Raspberry Pi, Flask HTTP, VL53L1X ToF, custom Pi BLE GATT, and demo-spoofing runtime dependencies from the Android application (`com.example.blindassistcompanion`) and replaces them with a camera-source-independent Clean Architecture abstraction (`CameraSource` + `CameraRepository`), honest disconnected/unavailable dashboard and device status reporting, camera-independent Emergency SOS, and startup without cloud API keys.

Historical Python prototypes (`phase 1/` and `Final Product/BlindAssistCompanion/server.py`) and Stage 1 documentation remain preserved as archived V1 reference material and are never started or required by the Android runtime.

---

## 2. Removed Runtime Dependencies

The following legacy V1 Raspberry Pi, ToF, BLE GATT, and spoofed-telemetry files were removed from the Android app source tree (`Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/`):

- `data/remote/PiCameraClientImpl.kt` (hardcoded `10.72.59.7:5000` HTTP client)
- `data/tts/PiTtsRepositoryImpl.kt` (hardcoded `10.72.59.7:5000/api/v1/speaker/speak`)
- `domain/model/PiTelemetry.kt` (Raspberry Pi + `tofStatus` / `tofDistanceMm` telemetry schema)
- `domain/model/DeviceCommand.kt` (Pi Wi-Fi / reboot / shutdown command enum)
- `domain/model/ConnectionState.kt` (legacy Pi BLE connection state)
- `data/repository/Stubs.kt` (`DeviceRepositoryImpl` 1s Pi poller + `HotspotRepositoryImpl` SoftAP stub)
- `domain/repository/DeviceRepository.kt`
- `domain/repository/HotspotRepository.kt`
- `domain/usecase/DeviceUseCases.kt`
- `domain/usecase/SyncFamilyDatabaseUseCase.kt` (Pi SoftAP/BLE embedding sync)
- `domain/usecase/RunDemoUseCase.kt` (spoofed connection, FPS, voltage, and scripted TTS)
- `data/ble/BleConnectionManager.kt` (Pi GATT client)
- `data/ble/BleScannerImpl.kt` (Pi GATT UUID scanner)
- `data/ble/GattServiceDefinitions.kt` (Pi GATT UUIDs)
- `data/repository/BleRepositoryImpl.kt`
- `domain/repository/BleRepository.kt`

Legitimate Android Bluetooth audio components required for future ZOSMIC Bluetooth sunglasses integration were retained: `BluetoothAudioRecorderImpl.kt`, `AndroidTtsRepositoryImpl.kt` (`USAGE_VOICE_COMMUNICATION`), `AppModule.provideBluetoothAdapter(...)`, and `BLUETOOTH_CONNECT` in `AndroidManifest.xml`.

---

## 3. New Generic Camera Architecture

- **Domain Models (`domain/model/CameraModels.kt`):**
  - `CameraSourceType` (`ESP32_WIFI`, `SAMPLE_IMAGE`)
  - `CameraConnectionState` (`Disconnected`, `Connecting`, `Connected`, `Error(message)`)
  - `CameraFrame` (`imageBytes`, `width`, `height`, `capturedAtEpochMs`, `receivedAtEpochMs`, `sourceType`, `isTestSample`)
  - `SystemStatusSnapshot`
- **Abstractions (`domain/repository/`):**
  - `CameraSource`: exposes `sourceType`, `connectionState`, `latestFrame`, `measuredFps`, `measuredLatencyMs`, `connect()`, `disconnect()`, `captureFrame()`.
  - `CameraRepository`: manages active source switching (`selectSource`), connection lifecycle, and frame requests (`captureLatestFrame()`), exposing `isSampleMode` alongside reactive `StateFlow` properties.
- **Implementations (`data/camera/`, `data/repository/`):**
  - `Esp32CameraSourcePlaceholder`: default active source; remains `Disconnected` with `null` FPS/latency and fails `captureFrame()` honestly until Stage 3 implements ESP32-S3 OV3660 Wi-Fi streaming.
  - `SampleImageCameraSource` + `AndroidSampleFrameProvider`: explicit development-only test source marking every frame `isTestSample = true` while keeping physical FPS/latency `null` (`Unavailable`).
  - `CameraRepositoryImpl`: `@Singleton` coordinator syncing state from the active `CameraSource`.

---

## 4. Modified & Added Files

### Added Production Files
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/model/CameraModels.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/CameraSource.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/CameraRepository.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/SosPlatformGateway.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/camera/Esp32CameraSourcePlaceholder.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/camera/SampleImageCameraSource.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/repository/CameraRepositoryImpl.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/sos/AndroidSosPlatformGateway.kt`

### Modified Production & Build Files
- `Final Product/BlindAssistCompanion/app/build.gradle.kts` — added `GEMINI_API_KEY` `BuildConfig` field sourced from `local.properties` (defaulting to `""`).
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/di/AppModule.kt` — bound `AndroidTtsRepositoryImpl`, `CameraRepositoryImpl`, `AndroidSampleFrameProvider`, `AndroidSosPlatformGateway`; removed Pi/BLE/Stub bindings and `HttpLoggingInterceptor.Level.BODY`.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/SceneRepositories.kt` — removed `PiCameraClient`; added `isConfigured` to `GenerativeAiRepository`.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/ai/GeminiGenerativeAiRepositoryImpl.kt` — optional lazy `GenerativeModel` initialization via `BuildConfig.GEMINI_API_KEY`; safe null/unconfigured handling.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/scene/DescribeSurroundingsUseCase.kt` — switched to `CameraRepository.captureLatestFrame()`; announces camera disconnection or unconfigured AI honestly.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/scene/AiAssistantUseCase.kt` — switched to `CameraRepository.captureLatestFrame()`; removed Pi pause/resume; guarded blank `SARVAM_API_KEY`.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/usecase/FamilyUseCases.kt` — added `RequestEnrollmentFrameUseCase` backed by `CameraRepository`.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/ml/FaceEmbeddingPipelineImpl.kt` — added `isModelLoaded = false` flag clearly marking MobileFaceNet inference as pending Stage 5.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/faces/EnrollmentProgressViewModel.kt` — removed `SyncFamilyDatabaseUseCase` and Pi sync messaging; injected `RequestEnrollmentFrameUseCase`.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/faces/FamilyDetailsScreen.kt` — removed Raspberry Pi reference in delete confirmation dialog.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/sos/SosViewModel.kt` — removed `PiCameraClient`; decoupled platform location/SMS via `SosPlatformGateway` so SOS runs independently of camera state.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardViewModel.kt` — removed demo spoofing, ToF prompt, and Pi polling; derives `DashboardUiState` from `CameraRepository`.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardScreen.kt` — replaced fabricated `ConnectionSuccessCard` and `"Device connected"` header with honest `SystemStatusCard` (`Camera: Disconnected`, `Camera FPS: Unavailable`, `Camera latency: Unavailable`, `Battery: Unavailable`, `AI engine: Not configured`) and explicit `TEST MODE` banner for sample-image mode.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/device/DeviceStatusScreen.kt` — backed by `DashboardViewModel` / `CameraRepository` with explicit sample-image test mode toggle.
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/Navigation.kt` — passed `hiltViewModel()` into `DeviceStatusScreen`.

### Added Unit Tests
- `Final Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/camera/CameraArchitectureTest.kt` (5 tests)
- `Final Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/domain/DescribeSurroundingsAndAiTest.kt` (3 tests)
- `Final Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/presentation/dashboard/DashboardViewModelTest.kt` (3 tests)
- `Final Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/presentation/sos/SosViewModelTest.kt` (2 tests)

---

## 5. Build & Test Verification Results

- **Debug APK Build:**
  - Command: `.\gradlew.bat assembleDebug --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
  - Exit Code: `0` (`BUILD SUCCESSFUL in 47s`)
  - APK Output Path: `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`
  - APK Size: `61,807,574` bytes (`58.94 MiB`)
- **Unit Tests:**
  - Command: `.\gradlew.bat testDebugUnitTest --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
  - Exit Code: `0` (`BUILD SUCCESSFUL in 31s`)
  - Test Summary (`15` tests total, `0` failures, `0` errors, `0` skipped):
    - `CameraArchitectureTest`: `5` passed
    - `DescribeSurroundingsAndAiTest`: `3` passed
    - `DashboardViewModelTest`: `3` passed
    - `SosViewModelTest`: `2` passed
    - `MainScreenViewModelTest`: `2` passed

---

## 6. Remaining Incomplete Features (Targeted for Upcoming Stages)

1. **ESP32-S3 OV3660 Wi-Fi Streaming (Stage 3):** `Esp32CameraSourcePlaceholder` is intentionally disconnected; local Wi-Fi JPEG/MJPEG streaming and hardware disconnect announcements are not yet implemented.
2. **Offline Object Detection & Visual Obstacle Tracking (Stage 4):** LiteRT YOLOv8n INT8 detection and directional tracking are not yet integrated.
3. **Offline OCR, Colour Analysis & Real MobileFaceNet (Stage 5):** `FaceEmbeddingPipelineImpl` (`isModelLoaded = false`) and `FamilyRepositoryImpl` embedding encryption/serialization remain MVP stubs; `RecognizeFamilyMemberUseCase` is not yet wired to a live camera stream.
4. **Offline Speech & Local Multimodal Model (Stage 6):** Waiting on Redmi Note 14 Pro Gemma-4-E2B-it benchmark results; `AiAssistantUseCase` still depends on optional `SarvamApiService` STT until offline STT is integrated.
5. **Bluetooth Audio Sunglasses Integration & Settings UI:** `Navigation.kt` `onNavigateToSettings` and `FamilyDetailsScreen` edit action remain placeholders; explicit ZOSMIC Bluetooth audio disconnect monitoring is pending.
6. **Emergency SOS Full Delivery Tracking & Secondary Actions (Stage 7):** `AndroidSosPlatformGateway` invokes `SmsManager.sendTextMessage` without `PendingIntent` SENT/DELIVERED/FAILED broadcast tracking yet, and `SosScreen` secondary action buttons (`Call contact`, `Share location`, `WhatsApp alert`, `Send SMS`) remain unimplemented.
