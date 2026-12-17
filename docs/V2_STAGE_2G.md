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

### Task 4 — Urgent Language Audit, Native Validation & Script Guard (Post-Benchmark Corrective Update)
- **Complete Pipeline Trace (`Compose -> ViewModel -> SpeechRecognitionManager -> WhisperCppSpeechRecognitionEngine -> whisper_jni.cpp -> whisper.cpp v1.9.6`):**
  - Confirmed `en-IN -> "en"`, `hi-IN -> "hi"`, `mr-IN -> "mr"`, `whisper_lang_id("hi") = 17`, `whisper_lang_id("mr") = 61`, `params.translate = false`, `params.detect_language = false`, `params.no_context = true`, and raw UTF-8 `jbyteArray` Devanagari decoding work cleanly.
  - Added explicit `initial_prompt = nullptr` / `carry_initial_prompt = false`, `whisper_is_multilingual()` check, `whisper_lang_id()` validation, and detailed `NeuroEdgeWhisperJNI` native parameter logging (`multilingual`, `n_vocab`, `req_lang`, `eff_lang`, `translate`, `detect`, `no_context`) inside `whisper_jni.cpp`.
  - Cleared `_lastResult` whenever `transcribePcm16()`, `unloadModel()`, or `SpeechDiagnosticsViewModel.startPcmRecording()` starts so stale English transcripts never linger across Hindi/Marathi runs.
  - **Root-Cause Conclusion for Hindi/Marathi Output:** Quantized `ggml-tiny-q5_1.bin` (`39M` params quantized Q5_1) exhibits known accuracy limitations on Hindi and Marathi speech, generating phonetic Latin hallucinations (*"My dear, sammi kya hai."*, *"Mahaj has some order, kaayahi."*) or English leakage even with explicit `<|hi|>` / `<|mr|>` and `translate = false`.
  - **Uncertain Recognition Guard (`SpeechTranscriptValidator`):** When offline Whisper is run for `hi-IN` or `mr-IN` and returns zero Devanagari characters (`\u0900`–`\u097F`) or blank/non-verbal markers, `DefaultSpeechRecognitionManager` raises `UncertainRecognitionException`, and `AiAssistantUseCase` speaks an accessible localized retry prompt instead of passing invalid text downstream.
- **Sarvam Online STT Fix & Credential Audit:**
  - Fixed multipart field name in `SarvamApiService.kt` from `@Part("language-code")` to official `@Part("language_code")`, and updated `DefaultSpeechRecognitionManager.trySarvamTranscribe` to send `model = "saaras:v4"`, `mode = "transcribe"`, and explicit `language_code = locale.tag`.
  - Audited `Final Product/BlindAssistCompanion/local.properties`: only `sdk.dir` is set; **`SARVAM_API_KEY` and `GEMINI_API_KEY` are blank/unconfigured**. Dashboard now surfaces `"Online STT key missing — local STT active"` honestly whenever Wi-Fi is on without `SARVAM_API_KEY`.

---

## 3. Files Modified & Added

- `app/src/main/cpp/whisper_jni.cpp` (added multilingual/lang_id checks, explicit prompt reset, native parameter logs)
- `data/sarvam/SarvamApiService.kt` (fixed official `@Part("language_code")` multipart field name)
- `domain/repository/TtsRepository.kt` & `data/tts/AndroidTtsRepositoryImpl.kt` (added `speakAndAwait` utterance completion listener)
- `domain/repository/LocalPcmRecorder.kt` & `data/audio/AndroidLocalPcmRecorder.kt` (added RMS voice-activity silence auto-stop `recordUtteranceAutoStop`)
- `domain/repository/WhisperModelManager.kt` & `data/speech/AndroidWhisperModelManager.kt` (added `hasVerifiedModel` & SHA-256 metadata cache)
- `domain/speech/SpeechRecognitionManager.kt` (added `NormalAssistantStatus`, `HybridSpeechResult`, `OfflineSetupRequiredException`, `UncertainRecognitionException`, `SpeechTranscriptValidator`, `ensureLoaded`, `clearLastResult`, hybrid recognition contract)
- `data/speech/AndroidNativeEnglishRecognizer.kt` (added one-shot offline `en-IN` recognizer wrapper)
- `data/speech/AndroidNetworkConnectivityChecker.kt` (added `ConnectivityManager` validated internet check)
- `data/speech/WhisperCppSpeechRecognitionEngine.kt` (added `ensureLoaded`, `clearLastResult`, clears `_lastResult` on new inference/unload)
- `data/speech/DefaultSpeechRecognitionManager.kt` (implemented hybrid Sarvam `saaras:v4` `transcribe` -> Whisper fallback, native EN -> Whisper fallback, direct offline HI/MR Whisper routing + Devanagari script check + missing credential message)
- `di/AppModule.kt` (bound `NetworkConnectivityChecker` and `NativeEnglishRecognizer`)
- `domain/scene/AiAssistantUseCase.kt` (rewired to `SpeechRecognitionManager`, `TtsPreferencesRepository`, uncertain-recognition retry prompt, honest offline visual limitation)
- `presentation/dashboard/DashboardViewModel.kt` & `presentation/dashboard/DashboardScreen.kt` (normal status pills, language selection, honest missing-key warning, auto-setup banner, Stop/Cancel overlay)
- `presentation/speech/SpeechDiagnosticsViewModel.kt` & `presentation/speech/SpeechDiagnosticsScreen.kt` (clears stale result on new recording, displays Tiny Q5_1 non-Devanagari warning when applicable)
- `NavigationKeys.kt`, `Navigation.kt`, `presentation/settings/SettingsScreen.kt` (clean Settings screen + developer diagnostics sub-route)
- `app/build.gradle.kts` (`BUILD_STAGE = "Stage 2G"`)
- `app/src/test/java/com/example/blindassistcompanion/speech/HybridAssistantIntegrationTest.kt` (9 focused Stage 2G tests)
- `app/src/test/java/com/example/blindassistcompanion/speech/WhisperIntegrationTest.kt` (updated `unloadModel` stale-result assertion)

---

## 4. Build, Unit Test & Physical Verification Results

- **Build + Test Command:** `.\gradlew.bat assembleDebug testDebugUnitTest --no-daemon --stacktrace`
- **Result:** Exit code `0` (`BUILD SUCCESSFUL in 32s`)
- **APK:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk` (`42,730,349` bytes)
- **Unit Tests (`38 tests, 0 failures, 0 skipped`):**
  - `CameraArchitectureTest` (5), `DescribeSurroundingsAndAiTest` (3), `DashboardViewModelTest` (3), `SosViewModelTest` (3), `SpeechDiagnosticsTest` (6), `WhisperIntegrationTest` (7), `MainScreenViewModelTest` (2), `HybridAssistantIntegrationTest` (9).

### Physical Redmi Install & Persistence Verification
Verified on connected Redmi Note 14 Pro 5G (`MF55HMXSYPVGJ7WK`, `model:24090RA29I`, `arm64-v8a`):
- **`adb install -r`:** `Performing Streamed Install -> Success` (`lastUpdateTime=2026-12-17 09:46:38`).
- **Model Persistence Check (`run-as ... ls -la files/whisper_models`):** `ggml-tiny-q5_1.bin` (`32,152,673` bytes) preserved across update without re-downloading.
- **Cold Launch & Live UI Check (`am start -W`, `uiautomator dump`):** Launched cleanly (`TotalTime: 2364 ms`) and immediately rendered `AI engine: Offline Speech Ready | Visual AI: Pending` on the Dashboard.

### Remaining Live Dashboard Test & Blockers
1. **Sarvam Online STT & Gemini Cloud Vision:** Currently blocked by missing `SARVAM_API_KEY` and `GEMINI_API_KEY` in `local.properties` (never hardcoded or committed). Configure a valid `SARVAM_API_KEY` (and optional `GEMINI_API_KEY`) or backend proxy before testing online Hindi/Marathi recognition.
2. **Offline Hindi/Marathi Model Accuracy:** `ggml-tiny-q5_1.bin` produces unreliable non-Devanagari output for Marathi/Hindi; unsafe transcripts now trigger a polite spoken retry rather than reaching Gemini.
3. **Interactive 3-Question Dashboard Mic Verification (Pending User Speech):** Ask 1 question each on the live Dashboard **Voice Assistant** card (`What is in front of me?`, `मेरे सामने क्या है?`, `माझ्यासमोर काय आहे?`) while offline/Airplane Mode and inspect `NeuroEdgeWhisperJNI` logcat logs.
