# NeuroEdge V2 — Stage 2C: On-Device Speech, Local PCM Capture, TTS Diagnostics & SOS Dry-Run

**Date:** 2026-12-16  
**Branch:** `v2-dev` (preserving `main` untouched at `19f26f7`)  
**Previous Verified Commit:** `d696430` (Stage 2A & 2B)  
**Target Physical Test Device:** Redmi Note 14 Pro 5G (Android 16, HyperOS 3, 256 GB storage, physical RAM pending ADB confirmation)

---

## 1. Implemented Capabilities

1. **Speech & Audio Diagnostics Screen (`SpeechDiagnosticsScreen` + `SpeechDiagnosticsViewModel`):**
   - Accessible from the main Dashboard (`Speech & audio diagnostics` card + `Settings` route) and from `DeviceStatusScreen` (`Open Speech & Audio Diagnostics`).
   - Built with TalkBack accessibility semantics (`heading()`, explicit `contentDescription` labels on interactive controls, `LiveRegionMode.Polite` status regions, `>= 48.dp` touch targets).
2. **Android On-Device Speech Recognition Audit (`AndroidSpeechDiagnosticsRepository`):**
   - Checks `SpeechRecognizer.isRecognitionAvailable(context)` and `SpeechRecognizer.isOnDeviceRecognitionAvailable(context)`.
   - Queries `SpeechRecognizer.createOnDeviceSpeechRecognizer(context).checkRecognitionSupport(...)` separately for `en-IN`, `hi-IN`, and `mr-IN` using `EXTRA_PREFER_OFFLINE = true`.
   - Reports `RECORD_AUDIO` permission status and exact `SpeechRecognizer.ERROR_*` codes/descriptions.
   - **Strict Offline Guarantee:** Refuses to fall back to online `SpeechRecognizer.createSpeechRecognizer(context)` when on-device recognition is unavailable.
3. **Local 16 kHz Mono PCM Recording (`AndroidLocalPcmRecorder` + `WavHeaderUtil`):**
   - Captures raw 16 kHz mono 16-bit PCM directly via Android `AudioRecord` (`MediaRecorder.AudioSource.VOICE_RECOGNITION`) without depending on Google Speech Services, writing a valid 44-byte RIFF/WAVE file (`whisper_diag_pcm16.wav` in app `cacheDir`) and computing sample count, duration, and peak amplitude.
   - Defines `OfflineSpeechToTextEngine` and `PlaceholderOfflineWhisperEngine` (`SpeechEngineStatus.NOT_INTEGRATED`) — explicitly marked **not operational** until Whisper weights/runtime are integrated in a later stage.
4. **Android 16 / HyperOS 3 Lifecycle, Permissions & AudioFocus Handling:**
   - Explicit runtime check for `RECORD_AUDIO` and `BLUETOOTH_CONNECT` before microphone or Bluetooth inspection.
   - Foreground-only capture policy: `SpeechDiagnosticsScreen` observes `Lifecycle.Event.ON_STOP` and automatically stops active PCM recording, offline recognition, and TTS playback without covert background recording or an unrequested microphone foreground service.
   - Requests and abandons `AudioFocusRequest` (`AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE` for mic/STT, `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` for TTS).
5. **TextToSpeech Voice Enumeration & Offline Synthesis Testing:**
   - Enumerates all installed `TextToSpeech.voices`, reporting `isNetworkConnectionRequired` and `KEY_FEATURE_NOT_INSTALLED`.
   - Checks `isLanguageAvailable(...)` and tests offline synthesis separately for `en-IN`, `hi-IN`, and `mr-IN` using installed offline voices (`!requiresNetwork && isInstalled`) with `KEY_FEATURE_NETWORK_SYNTHESIS = "false"`; blocks synthesis rather than silently falling back to online voices if offline voice data is missing.
6. **Preserved Bluetooth Audio Status:**
   - `BluetoothAudioRecorderImpl.kt` is preserved unchanged; `SpeechDiagnosticsScreen` inspects connected Bluetooth audio inputs/outputs via `AudioManager.getDevices(...)` and explicitly reports that Bluetooth SCO mic routing remains **unverified until tested with physical ZOSMIC glasses**.
7. **Development-Only SOS Dry-Run Mode (`SosViewModel` + `SosScreen`):**
   - Added `Dev SOS Dry-Run Mode` switch and `Run SOS Dry-Run Test (No Real SMS)` action on `SosScreen`.
   - When enabled, `SosViewModel.triggerSos()` simulates contact/location lookup and speaks confirmation **without ever invoking `SosPlatformGateway.sendSms(...)`**.

---

## 2. Added & Modified Files

### Added Files
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/SpeechDiagnosticsModels.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/TtsSettingsAndTemplates.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/LocalPcmRecorder.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/SpeechDiagnosticsRepository.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/TtsPreferencesRepository.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/AndroidLocalPcmRecorder.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/PlaceholderOfflineWhisperEngine.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/AndroidSpeechDiagnosticsRepository.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/tts/SharedPreferencesTtsPreferencesRepository.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/speech/SpeechDiagnosticsViewModel.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/speech/SpeechDiagnosticsScreen.kt`
- `Final Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/speech/SpeechDiagnosticsTest.kt`

### Modified Files
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/di/AppModule.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/TtsRepository.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/tts/AndroidTtsRepositoryImpl.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/tts/SarvamTtsRepositoryImpl.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/NavigationKeys.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/Navigation.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardScreen.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/device/DeviceStatusScreen.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/sos/SosViewModel.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/sos/SosScreen.kt`
- `Final Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/presentation/sos/SosViewModelTest.kt`

---

## 3. Build & Unit Test Verification

- **Debug APK Build:**
  - Command: `.\gradlew.bat assembleDebug --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
  - Exit Code: `0` (`BUILD SUCCESSFUL in 1m 15s`)
  - APK Path: `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`
  - APK Size: `61,895,888` bytes (`59.03 MiB`)
- **Unit Tests:**
  - Command: `.\gradlew.bat testDebugUnitTest --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
  - Exit Code: `0` (`BUILD SUCCESSFUL in 37s`)
  - Total: `22` tests passed, `0` failures, `0` errors, `0` skipped:
    - `CameraArchitectureTest`: `5` passed
    - `DescribeSurroundingsAndAiTest`: `3` passed
    - `DashboardViewModelTest`: `3` passed
    - `SosViewModelTest`: `3` passed (including dry-run verification)
    - `SpeechDiagnosticsTest`: `6` passed (including `OfflineVoiceSelector`, `WarningTemplates`, `TtsPreferences`, arbitrary synthesis, and lifecycle cleanup)
    - `MainScreenViewModelTest`: `2` passed

---

## 4. Confirmed Offline TTS Benchmark Results & Architecture Decisions (Redmi Note 14 Pro 5G)

Physical testing on the **Redmi Note 14 Pro 5G** (Android 16, HyperOS 3) with Google's installed Android `TextToSpeech` engine offline:

| Locale | Language | Offline Benchmark Result |
| :--- | :--- | :--- |
| `en-IN` | English (India) | **PASSED** (natural and clear offline speech) |
| `hi-IN` | Hindi (India) | **PASSED** (natural and clear offline speech) |
| `mr-IN` | Marathi (India) | **PASSED** (natural and clear offline speech) |

### Resulting TTS Architecture Decisions
1. **Primary TTS Engine:** Android native `TextToSpeech` (`AndroidTtsRepositoryImpl`) bound as `TtsRepository` in Hilt (`AppModule`), explicitly selecting installed non-network voices (`!isNetworkConnectionRequired && !KEY_FEATURE_NOT_INSTALLED`) for `en-IN`, `hi-IN`, and `mr-IN`.
2. **No Extra TTS Models:** Additional TTS models (Kokoro, PocketTTS, Phonon) are **not** integrated at this stage.
3. **Optional Online Provider:** `SarvamTtsRepositoryImpl` and `SarvamApiService` are preserved strictly as optional online-only providers and are never invoked silently when offline.
4. **Missing-Voice Detection & User Controls:** `OfflineVoiceSelector` + `SharedPreferencesTtsPreferencesRepository` provide explicit missing-voice detection, offline availability status, persisted user language (`en-IN` / `hi-IN` / `mr-IN`), speech rate (`0.5x–2.0x`), pitch (`0.5x–2.0x`), grounded multilingual `WarningTemplates`, and arbitrary sentence offline testing inside `SpeechDiagnosticsScreen`.
5. **Offline Speech Recognition Status:** Offline STT remains **unverified / pending** until independently verified on-device (Whisper remains `SpeechEngineStatus.NOT_INTEGRATED`).

---

## 5. Physical Device Installation & Testing Commands (Redmi Note 14 Pro 5G)

Run from PowerShell (`Final Product\BlindAssistCompanion` or repo root) with USB Debugging enabled on the Redmi Note 14 Pro 5G:

### 5.1 Verify Device Connection & Hardware Specs
```powershell
adb devices -l
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb shell getprop ro.soc.model
adb shell getprop ro.board.platform
adb shell cat /proc/meminfo | Select-String "MemTotal"
adb shell df -h /data
```

### 5.2 Install & Launch Debug APK
```powershell
adb install -r "Final Product\BlindAssistCompanion\app\build\outputs\apk\debug\app-debug.apk"
adb shell am start -n com.example.blindassistcompanion/.MainActivity
```

### 5.3 Airplane-Mode Verification Checklist on Redmi Note 14 Pro 5G
1. Enable **Airplane Mode** (Wi-Fi and mobile data OFF).
2. Open **Blind Assist Companion** → verify Dashboard shows `Camera: Disconnected`, `Camera FPS: Unavailable`, `Camera latency: Unavailable`, `Battery: Unavailable`, `AI engine: Not configured`.
3. Open **Speech & audio diagnostics**:
   - Tap **Request Audio Permissions** and grant Microphone + Nearby devices (`BLUETOOTH_CONNECT`).
   - Tap **Check en-IN, hi-IN & mr-IN Offline Support** and record which locales are `Installed offline` vs `Unavailable offline` (and exact `SpeechRecognizer` error codes).
   - Tap **Listen en-IN** / **hi-IN** / **mr-IN** in Airplane Mode to verify on-device recognition behavior and confirm no silent online fallback occurs.
   - Tap **Start PCM Mic**, speak for 3–5 seconds, tap **Stop & Save**, and confirm non-zero `peak` amplitude and 16 kHz mono WAV sample count.
   - Tap **Check Whisper Interface Status** and confirm it reports `NOT_INTEGRATED`.
   - Under **Primary TTS Preferences & Offline Controls**, select `en-IN`, `hi-IN`, and `mr-IN`, adjust **Speech Rate** and **Pitch**, tap **Speak Warning Template**, and enter arbitrary sentences in English, Hindi, and Marathi in **Arbitrary Offline Verification Sentence** → tap **Speak Custom Sentence Offline** to verify inside NeuroEdge with internet disabled.
   - Tap **Speak Offline Test** for `en-IN`, `hi-IN`, and `mr-IN` separately, and toggle **Show Voices** to inspect `Offline` vs `Network required` voices.
4. Open **Emergency SOS** → enable **Dev SOS Dry-Run Mode** → tap **Run SOS Dry-Run Test (No Real SMS)** and confirm no SMS is sent while the dry-run summary displays.
5. Enable **TalkBack** (Settings → Accessibility → TalkBack) and navigate **Speech & Audio Diagnostics** to confirm headings, buttons, sliders, and live regions read clearly.

### 5.4 Capture Runtime Logs During Testing
```powershell
adb logcat -c
adb logcat -s AndroidRuntime SpeechRecognizer TextToSpeech AudioRecord
```
