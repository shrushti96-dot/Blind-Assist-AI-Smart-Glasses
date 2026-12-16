# NeuroEdge V2 — Stage 2F: Multilingual Offline Whisper Integration

**Branch:** `v2-dev` (`main` preserved unchanged at `19f26f7`)  
**Previous Stage Commit:** `238acc3` (Stage 2E)  
**Target Device:** Redmi Note 14 Pro 5G (`24090RA29I`, MediaTek Dimensity 7300-Ultra / `arm64-v8a`, 8 GB physical RAM, Android 16 / SDK 36, HyperOS `OS3.0.305.0.WOOINXM`)

---

## 1. Selected Whisper Implementation & Native Build Audit

| Component | Verified Value |
|---|---|
| Upstream Repository | `ggml-org/whisper.cpp` |
| Pinned Tag / Commit | `v1.9.6` (`96ec4d9823e9d0211944172da35f9f29134af990`) |
| Upstream License | MIT License (`app/src/main/cpp/whisper.cpp/LICENSE`) |
| Native Target | `libneuroedge_whisper.so` (`arm64-v8a` only) |
| Android NDK / CMake | NDK `28.2.13676358`, CMake `3.31.6` |
| ISA & Compiler Flags | `-march=armv8.2-a+fp16`, `-O3`, `-ffunction-sections -fdata-sections`, `-fvisibility=hidden` |
| 16 KB ELF Page Alignment | Verified via NDK `llvm-readelf.exe -l`: all 3 `LOAD` segments have `Align = 0x4000` (16,384 bytes) |
| APK Native Packaging | `packaging.jniLibs.useLegacyPackaging = false`, `-Wl,-z,max-page-size=16384`, `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON` |

### Why a Custom `whisper_jni.cpp` Was Written Instead of Upstream `jni.c`
The upstream `examples/whisper.android/.../jni.c` sample hardcodes `params.language = "en"`, omits an `abort_callback` for mid-utterance cancellation, and uses `(*env)->NewStringUTF`, which risks `CheckJNI` aborts on UTF-8 sequences such as Devanagari (`hi` / `mr`). Our `app/src/main/cpp/whisper_jni.cpp`:
- Explicitly accepts `languageCode` (`"en"`, `"hi"`, `"mr"`), sets `params.translate = false`, and sets `params.detect_language = false`.
- Enforces single-session execution via `std::unique_lock<std::mutex>(handle->mutex, std::try_to_lock)`.
- Wires both `abort_callback` and `encoder_begin_callback` to an atomic `cancel_requested` flag for responsive cancellation and safe `whisper_free`.
- Returns raw UTF-8 `jbyteArray` payloads prefixed with status bytes (`0 = OK`, `1 = CANCELLED`, `2 = BUSY`, `3 = ERROR`), decoded in Kotlin with `StandardCharsets.UTF_8`.

---

## 2. Model Details, Licensing, and Verification

Models are downloaded once on user action via HTTPS from official HuggingFace `ggerganov/whisper.cpp` storage into app-private `context.filesDir/whisper_models`. **No `.bin` model weights are bundled in the APK**, and no automatic multi-model download is performed. English-only `.en` models are explicitly excluded.

| Variant Enum | File Name | Expected Bytes | Verified SHA-256 | Role |
|---|---|---|---|---|
| `TINY_Q5_1` | `ggml-tiny-q5_1.bin` | `32,152,673` (~30.7 MiB) | `818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7` | Default multilingual model |
| `TINY_Q8_0` | `ggml-tiny-q8_0.bin` | `43,537,433` (~41.5 MiB) | `c2085835d3f50733e2ff6e4b41ae8a2b8d8110461e18821b09a15c40c42d1cca` | Higher-precision Tiny benchmark |
| `TINY_FP16` | `ggml-tiny.bin` | `77,691,713` (~74.1 MiB) | `be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21` | Standard Tiny baseline |
| `BASE_Q5_1` | `ggml-base-q5_1.bin` | `59,707,625` (~56.9 MiB) | `422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898` | Optional Base benchmark |

- **Download lifecycle states:** `NOT_DOWNLOADED`, `DOWNLOADING`, `DOWNLOAD_FAILED`, `MODEL_VERIFIED`, `LOADING`, `READY`, `TRANSCRIBING`, `ERROR`.
- **Integrity guarantees:** Downloads stream to `<filename>.part` with byte-count + SHA-256 validation before atomic promote.

---

## 3. Stage 2F Architecture & Coexistence Strategy

### Core Modules
1. **Model Management (`AndroidWhisperModelManager` / `WhisperModelManager`):** Manages `filesDir/whisper_models`, verifies exact byte length + SHA-256 before native loading, and exposes real lifecycle progress/errors.
2. **Offline Inference Engine (`WhisperCppSpeechRecognitionEngine`):** Reuses `AndroidLocalPcmRecorder` 16 kHz mono 16-bit WAV output (`WavPcmReader`), normalizes PCM to `[-1f, 1f]`, runs `whisper.cpp` on `Dispatchers.IO`, protects native context with a coroutine `Mutex`, tracks cold/warm latency + Real-Time Factor + `/proc/self/status` `VmRSS` / `Debug.getPss()`, and keeps `SpeechEngineStatus` non-operational until a real transcription succeeds.
3. **Speech Recognition Router & Arbitration (`DefaultSpeechRecognitionManager` / `SpeechEngineRouter`):**
   - `AUTO_ROUTED`: routes `en-IN` to `ANDROID_ON_DEVICE` when offline support is verified (otherwise offline Whisper fallback), and routes `hi-IN` and `mr-IN` directly to `WHISPER_OFFLINE`. Never silently switches to cloud recognition.
   - Supports diagnostic overrides: `NATIVE_ANDROID_ONLY` and `WHISPER_OFFLINE_ONLY`.
   - Enforces single-owner mic/audio exclusion (`ActiveMicOwner`: `NONE`, `ANDROID_NATIVE_STT`, `LOCAL_PCM_RECORDER`, `TTS_SPEAKING`) so TTS playback never triggers self-transcription and `AudioRecord` / `SpeechRecognizer` cannot collide.
4. **8 GB Physical RAM Policy (Keep-Loaded vs. Unload):**
   - Because `ggml-tiny-q5_1.bin` occupies ~31 MB quantized weight storage plus modest runtime scratch buffers, keeping it loaded during active voice diagnostics/commands avoids repeated load latency while Coexisting with lightweight continuous YOLO.
   - Before invoking large on-demand multimodal VLMs (future Gemma integration) or when Android triggers `TRIM_MEMORY_RUNNING_CRITICAL` / `TRIM_MEMORY_COMPLETE`, `BlindAssistApplication.onTrimMemory` automatically unloads the idle native Whisper context to free RAM immediately.

---

## 4. Files Added & Modified

### Native C/C++ & Build
- `Final Product/BlindAssistCompanion/app/src/main/cpp/CMakeLists.txt` (added)
- `Final Product/BlindAssistCompanion/app/src/main/cpp/whisper_jni.cpp` (added)
- `Final Product/BlindAssistCompanion/app/src/main/cpp/whisper.cpp/**` (vendored unmodified upstream `v1.9.6` C/C++ + `PINNED_VERSION.txt`)
- `Final Product/BlindAssistCompanion/app/build.gradle.kts` (modified: NDK `28.2.13676358`, `arm64-v8a` ABI filter, CMake `3.31.6`, 16 KB page flags, `useLegacyPackaging = false`, `BUILD_COMMIT` / `BUILD_STAGE` `BuildConfig` fields)

### Domain, Data, DI, Application, UI, Tests
- `domain/speech/WhisperModels.kt` (added)
- `domain/repository/WhisperModelManager.kt` (added)
- `domain/speech/SpeechRecognitionManager.kt` (added)
- `data/speech/WhisperNativeBridge.kt` (added)
- `data/speech/AndroidWhisperModelManager.kt` (added)
- `data/speech/WhisperCppSpeechRecognitionEngine.kt` (added)
- `data/speech/DefaultSpeechRecognitionManager.kt` (added)
- `di/AppModule.kt` (modified: binds `WhisperModelManager`, `WhisperSpeechRecognitionEngine`, `OfflineSpeechToTextEngine`, `SpeechRecognitionManager`)
- `BlindAssistApplication.kt` (modified: `onTrimMemory` Whisper unload guard)
- `presentation/speech/SpeechDiagnosticsViewModel.kt` (modified: routing, mic arbitration, Whisper download/load/unload/transcribe/cancel actions)
- `presentation/speech/SpeechDiagnosticsScreen.kt` (modified: preserves dark theme & screen-local `#80B8A8` / `#142822` accents while adding build identity row `App Build Identity`, routing, model management, and transcription diagnostics)
- `app/src/test/java/com/example/blindassistcompanion/speech/WhisperIntegrationTest.kt` (added: 7 new unit tests)

*(Existing global `Color.kt`, `Theme.kt`, and `PlaceholderOfflineWhisperEngine.kt` were preserved untouched.)*

---

## 5. Software Build & Verification Results

### Gradle Build & Unit Tests
Command executed cleanly after final code edits:
```powershell
.\gradlew.bat assembleDebug testDebugUnitTest --no-daemon --stacktrace
```
- **Exit Code:** `0` (`BUILD SUCCESSFUL in 1m 20s`)
- **APK Path:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`
- **APK Size:** `40,217,772` bytes (~38.4 MiB)
- **APK Native Library Entry Verified via Zip Inspection:** `lib/arm64-v8a/libneuroedge_whisper.so` (`2,872,248` bytes), ELF `LOAD` segment alignment = `0x4000` (16 KB)

### Unit Test Summary (`29 tests, 0 failures, 0 skipped`)
- `CameraArchitectureTest`: 5 passed
- `DescribeSurroundingsAndAiTest`: 3 passed
- `DashboardViewModelTest`: 3 passed
- `SosViewModelTest`: 3 passed
- `SpeechDiagnosticsTest`: 6 passed (all Stage 2C–2E speech diagnostics preserved)
- `WhisperIntegrationTest`: 7 passed (model catalog/no `tiny.en`, size/SHA-256 verification, router logic for `en`/`hi`/`mr`, JNI UTF-8/Devanagari/cancel/busy/error decoding, engine lifecycle + cold/warm tracking, mic/TTS mutual exclusion, 16 kHz mono WAV reader)
- `MainScreenViewModelTest`: 2 passed

---

## 6. Physical Device Verification & Audit Findings

### 6.1 Root Cause of Stage 2E Screenshots & Device Install Verification
When physical verification began (`2026-12-16 18:00`), `adb devices -l` showed Redmi Note 14 Pro 5G (`MF55HMXSYPVGJ7WK`, `model:24090RA29I`, `arm64-v8a`) connected with `lastUpdateTime=2026-12-16 12:22:45` (the earlier Stage 2E APK), explaining why `Whisper diagnostics still show NOT_INTEGRATED` appeared in the screenshots.

Actions verified via ADB after rebuilding with visible `BuildConfig.BUILD_STAGE` / `BuildConfig.BUILD_COMMIT`:
- **Installed via `adb install -r` (data preserved):** `Performing Streamed Install -> Success`
- **Updated `lastUpdateTime`:** `2026-12-16 18:01:57` (`primaryCpuAbi=arm64-v8a`, `versionCode=1`, `targetSdk=36`)
- **Live UI Hierarchy (`uiautomator dump`):** Confirmed `Speech & Audio Diagnostics` open on device showing `App Build Identity: v1.0 (Stage 2F / 1e37a8d)`, `Microphone (RECORD_AUDIO): Granted`, `Bluetooth (BLUETOOTH_CONNECT): Granted`, with `airplane_mode_on = 0` and `wifi_on = 1` ready for one-time `tiny-q5_1` download.
- **Logcat Check:** Zero `AndroidRuntime` or `UnsatisfiedLinkError` exceptions observed after launch.
- **UI Input Automation Limit on Device:** HyperOS blocked synthetic `adb shell input swipe` (`SecurityException: Injecting input events requires INJECT_EVENTS`), and physical speech tests require live human voice input, so on-device interaction beyond launch/inspection awaits user execution on the phone.

### 6.2 DI & Main AI Assistant Audit (`AiAssistantUseCase.kt`)
- **DI Bindings (`di/AppModule.kt`):** Confirmed `OfflineSpeechToTextEngine` and `WhisperSpeechRecognitionEngine` are both bound to `WhisperCppSpeechRecognitionEngine` (not `PlaceholderOfflineWhisperEngine`).
- **Why Dashboard AI Assistant Reports `"Offline speech recognition is not configured yet."`:** Inspected `domain/scene/AiAssistantUseCase.kt` (lines 22–71). It still injects legacy `AudioRecorder` (`.m4a` recording) and `SarvamApiService` rather than `SpeechRecognitionManager` or `WhisperSpeechRecognitionEngine`. At lines 53–58, when `BuildConfig.SARVAM_API_KEY.isBlank()`, it immediately emits `"Offline speech recognition is not configured yet."`. Left untouched in Stage 2F per scope (no Gemma or assistant redesign during this stage).

### 6.3 Physical Model Download & Airplane-Mode Benchmark Status
Because HyperOS blocks `INJECT_EVENTS` and `run-as ... ls files/whisper_models` returned `No such file or directory` before user interaction, the physical model download and 30-sentence Airplane-Mode benchmark remain **Pending User Interactive Execution** on the connected Redmi:

| Verification Milestone | Status | Notes |
|---|---|---|
| Software compilation (`libneuroedge_whisper.so`, 16 KB ELF, 29 tests) | Verified | `assembleDebug testDebugUnitTest` exited `0` |
| Redmi ADB `install -r` & live Stage 2F `Speech & Audio Diagnostics` launch | Verified | `lastUpdateTime=2026-12-16 18:01:57`, `Stage 2F / 1e37a8d` visible |
| `ggml-tiny-q5_1.bin` (`32,152,673` bytes) download & SHA-256 verification on Redmi | Pending user tap | Tap **Download Model** while `wifi_on = 1` |
| Airplane-Mode `en`, `hi`, `mr` (10 sentences each, Devanagari, quiet vs. noise) | Pending physical speech | Enable Airplane Mode + Wi-Fi OFF after model download |
| Cold/warm init latency, transcription RTF, RSS/PSS, unload/reload & TTS coexistence | Pending physical speech | Values render live in Whisper Diagnostics card |

### Exact User Test Steps on Connected Redmi (`MF55HMXSYPVGJ7WK`)
1. Confirm **App Build Identity** shows `v1.0 (Stage 2F / 1e37a8d)` on the open **Speech & Audio Diagnostics** screen and scroll to **Whisper Offline STT & Local PCM Capture**.
2. With Wi-Fi ON and variant `tiny-q5_1` selected (`30.7 MiB`), tap **Download Model** and wait until status reads **Model verified** (`32,152,673` bytes, SHA-256 verified). Do not download other models.
3. **Turn Airplane Mode ON and Wi-Fi OFF.**
4. Tap **Load Model** and record **Model Init Time (ms)**.
5. Speak **10 sentences** in each language (`en-IN`, `hi-IN`, `mr-IN`) in quiet surroundings and moderate noise (`Record Speech` -> `Stop Recording` -> select language -> `Transcribe Last Recording`). Verify Devanagari output for `hi`/`mr`, cold vs. warm latency, RTF, process RSS/PSS memory, **Unload**/**Load** reload, **Cancel**, and **Speak Warning Template** offline TTS output.
6. Capture device JNI logs over USB if needed:
   ```powershell
   & "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe" logcat -s NeuroEdgeWhisperJNI SpeechDiagnostics SpeechDiagnosticsVM
   ```

---

## 7. Remaining Blockers

- Physical Redmi Note 14 Pro 5G ADB attachment & user-spoken Airplane-Mode 30-sentence validation matrix (`en` / `hi` / `mr`) to record real-world WER/Devanagari quality, cold/warm latency, RAM, and whether `tiny-q5_1` suffices or `base-q5_1` is warranted.
- Gemma, YOLO, ESP32-S3 camera streaming, and ZOSMIC Bluetooth glasses validation remain deferred to subsequent stages.
