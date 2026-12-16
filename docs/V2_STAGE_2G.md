# NeuroEdge V2 — Stage 2G: Simplified Hybrid Assistant Integration

**Branch:** `v2-dev` (`main` preserved unchanged at `19f26f7`)  
**Previous Commit:** `5cd8aaf` (Stage 2F Verification)  
**Target Device:** Redmi Note 14 Pro 5G (`24090RA29I`, MediaTek Dimensity 7300-Ultra, 8 GB physical RAM, Android 16)

---

## 1. Confirmed Physical Baseline Entering Stage 2G

Verified on Redmi Note 14 Pro 5G during Stage 2F:
- **Offline Whisper runtime:** `whisper.cpp v1.9.6`, `ggml-tiny-q5_1.bin` (`32,152,673` bytes) loaded and `Ready`
- **Model init time:** `114 ms`
- **Audio duration / warm inference:** `4,680 ms` audio -> `1,953 ms` latency (Real-Time Factor `0.42`)
- **Process memory:** RSS `436 MB`, PSS `348 MB`
- **Android native STT:** `en-IN` functional; `hi-IN` support check timed out; `mr-IN` unavailable
- **Android native offline TTS:** Verified in English (`en-IN`), Hindi (`hi-IN`), and Marathi (`mr-IN`)

*(Note: Multilingual Whisper transcription accuracy in spoken Hindi and Marathi remains pending dedicated single-utterance confirmation on device.)*

---

## 2. Architecture & Workflow Improvements Implemented

### Task 1 — Persistent, Auto-Detected, Auto-Initialized Whisper Model
- Reuses `context.filesDir/whisper_models/ggml-tiny-q5_1.bin`, which persists across app restarts and `adb install -r` upgrades.
- Added verified file stamp caching (`length`, `lastModified`, SHA-256) in `AndroidWhisperModelManager.verifyModelFile` so verified models are detected instantly on startup without re-downloading or re-hashing on every turn.
- Added `WhisperSpeechRecognitionEngine.ensureLoaded(WhisperModelVariant.TINY_Q5_1)`, which automatically loads the native context into RAM on first need. Manual **Load Model** / **Unload** steps are removed from the normal assistant workflow while remaining available under **Advanced Speech & Audio Developer Diagnostics**.
- Only if `ggml-tiny-q5_1.bin` is missing or corrupt does the UI display a single **One-time Offline Setup (31 MB)** action.

### Task 2 — Hybrid Speech Recognition (`DefaultSpeechRecognitionManager`)
- Removed the incorrect `BuildConfig.SARVAM_API_KEY.isBlank()` blocker in `AiAssistantUseCase.kt` that previously rejected offline usage with *"Offline speech recognition is not configured yet."*
- `DefaultSpeechRecognitionManager.recognizeSingleUtterance` routes consistently using the user's selected `SupportedTtsLocale` (`EN_IN`, `HI_IN`, `MR_IN`) without repeated native `hi-IN`/`mr-IN` checks or silent translation:
  - **Online + Sarvam key configured:** Captures 16 kHz mono WAV once via RMS auto-stop capture (`AndroidLocalPcmRecorder.recordUtteranceAutoStop`) and sends it to `SarvamApiService.transcribeSpeech` with the selected `locale.tag`. If Sarvam fails (network loss, timeout, HTTP error), falls back automatically on the **same recorded audio** to offline Whisper.
  - **Offline English (`en-IN`):** Tries `AndroidNativeEnglishRecognizer` (`SpeechRecognizer.createOnDeviceSpeechRecognizer`) first, falling back automatically to offline Whisper (`en`, `translate = false`) if native STT fails.
  - **Offline Hindi (`hi-IN`) & Marathi (`mr-IN`):** Routes directly to offline Whisper with `hi` / `mr` and `translate = false` so Devanagari output is preserved cleanly.
- Enforces single-owner microphone & audio focus exclusion (`ActiveMicOwner`) across native STT, `AudioRecord`, and TTS.

### Task 3 & Task 4 — Simple Main Assistant Experience & Honest Visual AI
- `AiAssistantUseCase` speaks the `"Listening"` cue (`TtsRepository.speakAndAwait` with `UtteranceProgressListener`) **before** opening the microphone so the assistant does not transcribe its own TTS output.
- Added RMS voice-activity + silence detection auto-stop (`recordUtteranceAutoStop`, 1.3 s silence after speech onset, 4.5 s no-speech timeout, 10 s cap) plus a **Stop / Cancel** button on `SceneDescriptionOverlay`.
- **Visual AI preservation:** When online and Gemini is configured (`GenerativeAiRepository.isConfigured`), reuses existing `askAssistant(...)`. When offline or unconfigured, never fabricates camera scene descriptions — instead confirms what was heard and clearly states in the user's selected language (`en-IN`, `hi-IN`, or `mr-IN`) that offline visual AI is not integrated yet, speaking the response aloud via offline Android TTS.

### Task 5 — Simplified UI & Preserved Visual Identity
- Replaced the developer-facing *"Speech & audio diagnostics"* card on `DashboardScreen` with `AssistantQuickControlCard`, showing only clean status (`Assistant ready`, `Listening`, `Processing`, `Online mode`, `Offline mode`, `One-time setup required`, `Feature unavailable`), a quick **Ask** mic button, 3 language chips (`English`, `हिन्दी`, `मराठी`), and conditional one-time setup when missing.
- Added user-friendly [SettingsScreen.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/settings/SettingsScreen.kt) on the `Settings` route, placing verbose Whisper telemetry under **Advanced Speech & Audio Diagnostics**.
- Preserved `#0B0B0F` / `#13131D` dark palette, screen-local `#80B8A8` / `#142822` teal accents, existing quick actions, and SOS behavior without introducing new blue/purple accents.

---

## 3. Files Modified & Added

- `domain/repository/TtsRepository.kt` & `data/tts/AndroidTtsRepositoryImpl.kt` (added `speakAndAwait` utterance completion listener)
- `domain/repository/LocalPcmRecorder.kt` & `data/audio/AndroidLocalPcmRecorder.kt` (added RMS voice-activity silence auto-stop `recordUtteranceAutoStop`)
- `domain/repository/WhisperModelManager.kt` & `data/speech/AndroidWhisperModelManager.kt` (added `hasVerifiedModel` & SHA-256 metadata cache)
- `domain/speech/SpeechRecognitionManager.kt` (added `NormalAssistantStatus`, `HybridSpeechResult`, `OfflineSetupRequiredException`, `ensureLoaded`, hybrid recognition contract)
- `data/speech/AndroidNativeEnglishRecognizer.kt` (added one-shot offline `en-IN` recognizer wrapper)
- `data/speech/AndroidNetworkConnectivityChecker.kt` (added `ConnectivityManager` validated internet check)
- `data/speech/WhisperCppSpeechRecognitionEngine.kt` (added idempotent `ensureLoaded`)
- `data/speech/DefaultSpeechRecognitionManager.kt` (implemented hybrid Sarvam -> Whisper fallback, native EN -> Whisper fallback, direct offline HI/MR Whisper routing)
- `di/AppModule.kt` (bound `NetworkConnectivityChecker` and `NativeEnglishRecognizer`)
- `domain/scene/AiAssistantUseCase.kt` (rewired to `SpeechRecognitionManager`, `TtsPreferencesRepository`, honest offline visual limitation)
- `presentation/dashboard/DashboardViewModel.kt` & `presentation/dashboard/DashboardScreen.kt` (normal status pills, language selection, auto-setup banner, Stop/Cancel overlay)
- `NavigationKeys.kt`, `Navigation.kt`, `presentation/settings/SettingsScreen.kt` (clean Settings screen + developer diagnostics sub-route)
- `app/build.gradle.kts` (`BUILD_STAGE = "Stage 2G"`)
- `app/src/test/java/com/example/blindassistcompanion/speech/HybridAssistantIntegrationTest.kt` (6 focused Stage 2G integration tests)

---

## 4. Build, Unit Test & Physical Verification Results

- **Build + Test Command:** `.\gradlew.bat assembleDebug testDebugUnitTest --no-daemon --stacktrace`
- **Result:** Exit code `0` (`BUILD SUCCESSFUL in 55s`)
- **APK:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk` (`40,200,953` bytes)
- **Unit Tests (`35 tests, 0 failures, 0 skipped`):**
  - Preserved all 29 existing tests across `CameraArchitectureTest` (5), `DescribeSurroundingsAndAiTest` (3), `DashboardViewModelTest` (3), `SosViewModelTest` (3), `SpeechDiagnosticsTest` (6), `WhisperIntegrationTest` (7), `MainScreenViewModelTest` (2).
  - Added 6 new tests in `HybridAssistantIntegrationTest` covering persistent model reuse, Sarvam failure -> Whisper fallback, offline EN native -> Whisper fallback, missing offline setup handling, end-to-end offline Marathi `AiAssistantUseCase`, and `DashboardUiState` normal status mapping.

### Physical Redmi Install & End-to-End Test Status
- At Stage 2G APK completion, `adb devices -l` reported `List of devices attached` (no device plugged in via USB at that moment), so `adb install -r` and the 3-language live dashboard microphone test (`1` English, `1` Hindi, `1` Marathi question in Airplane Mode) remain **Pending USB Reconnection & User Physical Test**:
  ```powershell
  & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" install -r "Final Product\BlindAssistCompanion\app\build\outputs\apk\debug\app-debug.apk"
  & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" shell am start -n com.example.blindassistcompanion/.MainActivity
  ```
- Existing downloaded `ggml-tiny-q5_1.bin` inside app storage will be preserved across `adb install -r` and auto-detected on startup.
