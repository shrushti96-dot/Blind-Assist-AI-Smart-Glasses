# NeuroEdge V2 — Stage 2E: Targeted Colour Correction, Offline STT Debugging & WAV Verification

**Date:** 2026-12-16  
**Branch:** `v2-dev` (preserving `main` untouched at `19f26f7`)  
**Previous Verified Commit:** `0f0a0ad` (Stage 2D)

---

## 1. Screen-Local UI Colour Correction

Modified **only** [SpeechDiagnosticsScreen.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/speech/SpeechDiagnosticsScreen.kt) using screen-local colour constants:
- `LocalDiagnosticAccent = Color(0xFF80B8A8)`
- `LocalTextOnAccent = Color(0xFF142822)`

### Replaced Saturated Blue-Purple Accents (`SpeechDiagnosticsScreen.kt` Only)
- **Request Audio Permissions** button: `0xFF4A00E0` → `LocalDiagnosticAccent` (`#80B8A8`) with `LocalTextOnAccent` (`#142822`) text
- **Check en-IN, hi-IN & mr-IN Offline Support** button: `0xFF4A00E0` → `#80B8A8` with `#142822` text
- **Recognition Result / Error** card title: `0xFFB39DDB` → `#80B8A8`
- **Start PCM Mic** & **Play Last WAV** buttons: `0xFF4A00E0` → `#80B8A8` with `#142822` text
- **Selected language buttons (`en-IN`, `hi-IN`, `mr-IN`)**: selected `0xFF4A00E0` → `#80B8A8` with `#142822` text (unselected `0xFF232334` / `Color.White` preserved)
- **Speech Rate & Pitch Sliders**: `thumbColor` (`0xFFB39DDB`) & `activeTrackColor` (`0xFF4A00E0`) → `#80B8A8` (with `inactiveTrackColor = 0xFF2C2C3C`)
- **Speak Warning Template** button: `0xFF4A00E0` → `#80B8A8` with `#142822` text
- **Arbitrary Sentence `OutlinedTextField` focused border**: `0xFF8E2DE2` → `#80B8A8`

**Global Theme Confirmation:** `Color.kt`, `Theme.kt`, `DashboardScreen.kt`, `DeviceStatusScreen.kt`, `SosScreen.kt`, `Navigation.kt`, typography, backgrounds (`#0B0B0F`), and card surfaces (`#13131D`) remain 100% unchanged.

---

## 2. Offline STT Debugging Findings & Fixes

### Root Causes Identified in Stage 2D Code & Device Environment
1. **Missing Android 11+ / API 36 Manifest `<queries>`:** `AndroidManifest.xml` lacked `<queries>` intent visibility for `android.speech.RecognitionService` and `android.intent.action.TTS_SERVICE`. Added both to `AndroidManifest.xml`.
2. **Unbounded `checkRecognitionSupport` Queue Hang (`hi-IN` stuck on `Checking...`):** `AndroidSpeechDiagnosticsRepository` previously awaited `RecognitionSupportCallback` indefinitely before advancing the sequential queue (`en-IN` → `hi-IN` → `mr-IN`). Added a **5,000 ms bounded timeout** (`SUPPORT_CHECK_TIMEOUT_MS`) guarded by `AtomicBoolean` so stalled callbacks cleanly transition to `timedOut = true` and advance the queue.
3. **Premature `destroy()` in `stopOfflineRecognitionTest()`:** Calling `stopListening()` followed immediately by `destroy()` severed the recognizer binder before `onResults()` could arrive. Updated `stopOfflineRecognitionTest()` to call `stopListening()`, transition to `RecognitionPhase.PROCESSING`, and allow `3,000 ms` (`STOP_RESULT_TIMEOUT_MS`) for final callback delivery before cleanup.
4. **AudioFocus Contention & Mic Resource Isolation:** Changed recognizer focus request from `AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE` to `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, and ensured `SpeechDiagnosticsViewModel.startOfflineRecognitionTest()` stops any active `LocalPcmRecorder` capture/playback and TTS before starting `SpeechRecognizer`.
5. **Explicit Recognition States & Callback Trace:** Added `RecognitionPhase` (`READY`, `CHECKING_SUPPORT`, `LISTENING`, `PROCESSING`, `TRANSCRIPT_RECEIVED`, `LANGUAGE_UNAVAILABLE`, `RECOGNITION_FAILED`) and `callbackSequence` logging (`startListening`, `onReadyForSpeech`, `onBeginningOfSpeech`, `onRmsChanged`, `onEndOfSpeech`, `onPartialResults`, `onResults`/`onError`) plus `EXTRA_LANGUAGE_PREFERENCE` and `EXTRA_PARTIAL_RESULTS`.
6. **Device `RecognitionService` Inspection (Redmi Note 14 Pro 5G via ADB):**
   - `pm query-services -a android.speech.RecognitionService` found two services:
     1. `com.google.android.as/com.google.android.apps.miphone.aiai.app.AiAiSpeechRecognitionService` (Android System Intelligence)
     2. `com.google.android.tts/com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService`
   - `settings get secure voice_recognition_service` → `com.google.android.tts/...GoogleTTSRecognitionService`
   - `settings get secure on_device_speech_recognizer_component` → `null`

---

## 3. PCM Audio Verification & WAV Playback

- Preserved `AndroidLocalPcmRecorder` 16 kHz mono 16-bit WAV capture (`whisper_diag_pcm16.wav`).
- Added `playLastRecording()`, `stopPlayback()`, and `isPlayingBack` (`MediaPlayer` with transient audio focus and `ON_STOP` cleanup) so recorded WAV audio can be verified directly on-device.
- Explicitly labeled the PCM section as audio capture only (`Whisper` remains `SpeechEngineStatus.NOT_INTEGRATED`; no synthetic transcripts are ever emitted).

---

## 4. Build & Unit Test Results

- **Debug APK Build:** `.\gradlew.bat assembleDebug --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
  - **Exit Code:** `0` (`BUILD SUCCESSFUL in 1m`)
  - **APK Output Path:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`
  - **APK Size:** `61,918,760` bytes (`59.05 MiB`)
- **Unit Tests:** `.\gradlew.bat testDebugUnitTest --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
  - **Exit Code:** `0` (`BUILD SUCCESSFUL in 36s`)
  - **Total:** `22` passed, `0` failed, `0` skipped, `0` errors:
    - `CameraArchitectureTest`: `5` passed
    - `DescribeSurroundingsAndAiTest`: `3` passed
    - `DashboardViewModelTest`: `3` passed
    - `SosViewModelTest`: `3` passed
    - `SpeechDiagnosticsTest`: `6` passed (includes `ERROR_LANGUAGE_NOT_SUPPORTED` / `RecognitionPhase` mapping, `timedOut` state, `callbackSequence`, and WAV playback state)
    - `MainScreenViewModelTest`: `2` passed

---

## 5. Physical Device Status & Test Matrix (Redmi Note 14 Pro 5G)

- **ADB Connection Verified:** `MF55HMXSYPVGJ7WK` (`24090RA29I`, `malachite_in`, `MT6878`, Android `16` / SDK `36`, HyperOS `OS3.0.305.0.WOOINXM`).
- **Observed Memory & Storage (`/proc/meminfo`, `df -h /data`):**
  - `MemTotal: 7,606,940 kB` (~7.25 GiB physical RAM), `MemAvailable: 2,879,428 kB` (~2.75 GiB available)
  - `/data`: `227G` total, `142G` used, `85G` available
- **Stage 2E APK Install & Cold Launch:**
  - `adb install -r "Final Product\BlindAssistCompanion\app\build\outputs\apk\debug\app-debug.apk"` → `Success` (`INSTALL_EXIT=0`, user data preserved)
  - `adb shell am start -W -n com.example.blindassistcompanion/.MainActivity` → `Status: ok`, `LaunchState: COLD`, `TotalTime: 2693 ms`, zero `AndroidRuntime:E` crashes.

### Airplane-Mode Physical Test Matrix (Pending User Execution on Stage 2E APK)
*(Previously confirmed on Stage 2D: Microphone & Bluetooth permissions granted; offline TTS natural & clear in `en-IN`, `hi-IN`, `mr-IN`; PCM recording works; `en-IN` failed recognition, `hi-IN` stuck in `Checking`, `mr-IN` unavailable offline, `ERROR_LANGUAGE_NOT_SUPPORTED (12)` observed.)*

| Locale | Support Check Result (Stage 2E) | Recognition State & Callback Trace | Transcript | Latency (ms) | Error Code | Offline TTS Result |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `en-IN` | Pending user test | Pending | Pending | Pending | Pending | Previously PASSED (re-verify) |
| `hi-IN` | Pending user test | Pending | Pending | Pending | Pending | Previously PASSED (re-verify) |
| `mr-IN` | Pending user test | Pending | Pending | Pending | Pending | Previously PASSED (re-verify) |

---

## 6. Remaining Blockers & Next-Stage Recommendation

- **Remaining Blockers:** Live user verification of the Stage 2E APK in Airplane Mode (confirming whether `en-IN`/`hi-IN`/`mr-IN` support checks resolve without hanging, whether `en-IN` produces a real transcript or still returns `ERROR_LANGUAGE_NOT_SUPPORTED (12)` / `13` from `AiAiSpeechRecognitionService`, and verifying **Play Last WAV** audio playback).
- **Recommendation (Task 6 — Whisper Decision):** Because offline Gboard dictation does not expose third-party app recognition and Google's `OnDeviceSpeechRecognizer` (`com.google.android.as`) already failed on `en-IN` (`ERROR_LANGUAGE_NOT_SUPPORTED (12)`) and lacked offline `mr-IN` support on the Redmi Note 14 Pro 5G, **if Stage 2E physical testing still fails to yield reliable offline transcripts across English, Hindi, and Marathi, proceed directly to multilingual on-device Whisper integration in the next stage**, feeding the already-verified 16 kHz mono PCM capture pipeline into `OfflineSpeechToTextEngine`.
