# NeuroEdge V2 — Stage 2D: Physical Android Verification & 8 GB RAM Resource Strategy

**Date:** 2026-12-16  
**Branch:** `v2-dev` (preserving `main` untouched at `19f26f7`)  
**Previous Verified Commit:** `3e69937` (Stage 2C Offline TTS Update)  
**Target Physical Device:** Redmi Note 14 Pro 5G (`24090RA29I`, `malachite_in`, MediaTek Dimensity 7300-Ultra, 8 GB Physical RAM + 4 GB virtual memory extension [excluded from AI RAM budget], 256 GB storage / 91.6 GB free, Android 16, HyperOS 3.0.305.0)

---

## 1. Verified Software Implementation (Stage 2C → Stage 2D)

### 1.1 Native On-Device Speech Recognition Audit
Inspected [AndroidSpeechDiagnosticsRepository.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/AndroidSpeechDiagnosticsRepository.kt):
- Uses `SpeechRecognizer.isRecognitionAvailable(context)` and `SpeechRecognizer.isOnDeviceRecognitionAvailable(context)` (API 31+).
- Uses `SpeechRecognizer.createOnDeviceSpeechRecognizer(context)` (API 31+) — **never silently falls back** to `SpeechRecognizer.createSpeechRecognizer(context)` (online).
- Uses `checkRecognitionSupport(intent, executor, RecognitionSupportCallback)` (API 33+) sequentially for `en-IN`, `hi-IN`, and `mr-IN` with `RecognizerIntent.EXTRA_PREFER_OFFLINE = true`.
- Reports exact `SpeechRecognizer.ERROR_*` integer codes and descriptions via `SpeechErrorMapper`, and measures **recognition latency (`lastRecognitionLatencyMs`)** in milliseconds from `onEndOfSpeech` (or `startListening` fallback) to `onResults` / `onError` (added in Stage 2D and surfaced in [SpeechDiagnosticsScreen.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/speech/SpeechDiagnosticsScreen.kt)).
- Cleans up `SpeechRecognizer` instances via `destroy()`, releases `AudioFocusRequest`, and stops active capture/TTS on `Lifecycle.Event.ON_STOP` and `ViewModel.onCleared()`.
- **Gboard vs. Third-Party App Boundary:** Confirmed offline Gboard dictation does **not** imply third-party app access via Android's `SpeechRecognizer` API. Offline STT inside NeuroEdge remains explicitly **unverified / pending** until tested on-device, and `PlaceholderOfflineWhisperEngine` remains `SpeechEngineStatus.NOT_INTEGRATED`.

### 1.2 Latest Build & Unit Test Verification
- **Debug APK Build:** `.\gradlew.bat assembleDebug --no-daemon --stacktrace` (from `Final Product\BlindAssistCompanion`)
  - **Exit Code:** `0` (`BUILD SUCCESSFUL in 55s`)
  - **APK Output Path:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`
  - **APK Size:** `61,981,199` bytes (`59.11 MiB`)
- **Unit Tests:** `.\gradlew.bat testDebugUnitTest --no-daemon --stacktrace`
  - **Exit Code:** `0` (`BUILD SUCCESSFUL in 36s`)
  - **Total:** `22` passed, `0` failed, `0` skipped, `0` errors:
    - `CameraArchitectureTest`: `5` passed
    - `DescribeSurroundingsAndAiTest`: `3` passed
    - `DashboardViewModelTest`: `3` passed
    - `SosViewModelTest`: `3` passed
    - `SpeechDiagnosticsTest`: `6` passed (includes `lastRecognitionLatencyMs` propagation)
    - `MainScreenViewModelTest`: `2` passed

---

## 2. Verified Physical Device Results

- **Initial ADB Detection:** `adb devices -l` initially detected:
  `MF55HMXSYPVGJ7WK       device product:malachite_in model:24090RA29I device:malachite transport_id:1`
- **Subsequent ADB Install/Inspection Attempt:** Disconnected before `getprop` / `adb install -r` completed (`adb.exe: no devices/emulators found`).
- **User-Confirmed Preliminary Benchmarks (External / Pre-Stage 2D APK):**
  - Offline Gboard STT: English, Hindi, Marathi reported as clear/accurate (keyboard IME only; not third-party `SpeechRecognizer`).
  - Offline Android System TTS: English, Hindi, Marathi confirmed natural and clear.
  - Gemma 4 E2B: Offline visual inference demonstrated via Google AI Edge Gallery.
- **Stage 2D APK Live Device Results:** **None recorded yet** (waiting for device reconnection and authorized ADB install).

---

## 3. Pending Physical Tests (Blocked on Device Reconnection)

Once the Redmi Note 14 Pro 5G is reconnected and authorized via ADB:

1. **Device Inspection & Install (Task 2):**
   - Verify `adb devices -l`, `getprop`, `/proc/meminfo`, `/data` free space.
   - Install APK without erasing user data:
     `adb install -r "Final Product\BlindAssistCompanion\app\build\outputs\apk\debug\app-debug.apk"`
   - Launch:
     `adb shell am start -W -n com.example.blindassistcompanion/.MainActivity`

2. **Physical Speech Diagnostics in Airplane Mode (Task 3):**
   With **Airplane Mode ON** and **Wi-Fi OFF**, record actual observed values in `Speech & Audio Diagnostics`:

   | Locale | On-Device `SpeechRecognizer` Support | Recognized Text | Recognition Latency (ms) | Error Code / Message | Selected Offline TTS Voice | Custom Sentence TTS Result |
   | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
   | `en-IN` | Pending | Pending | Pending | Pending | Pending | Pending |
   | `hi-IN` | Pending | Pending | Pending | Pending | Pending | Pending |
   | `mr-IN` | Pending | Pending | Pending | Pending | Pending | Pending |

   Also verify **Start PCM Mic** → **Stop & Save** produces non-zero peak amplitude and valid 16 kHz mono WAV output offline.

3. **Application Regression & Logcat Checks (Task 4):**
   - Dashboard launches and displays `Camera: Disconnected`, `Camera FPS: Unavailable`, `Camera latency: Unavailable`, `Battery: Unavailable`, `AI engine: Not configured`.
   - Assistant quick action, Settings (`SpeechDiagnostics`), Family Enrollment (`FamilyList` → `AddFamily` → `Enrollment`), and SOS Dry-Run mode open and execute without contacting real emergency numbers or crashing.
   - TalkBack navigation reads headings, controls, sliders, and live status regions clearly.
   - Language switching (`en-IN` ↔ `hi-IN` ↔ `mr-IN`) causes zero crashes.
   - Inspect `adb logcat` for `AndroidRuntime` crashes or speech errors.

---

## 4. Known Limitations

1. Gboard's offline STT engine is not guaranteed to be exposed to third-party apps via `SpeechRecognizer`; on-device `SpeechRecognizer` availability for `en-IN`, `hi-IN`, and `mr-IN` on HyperOS 3 / Android 16 remains pending physical verification.
2. Offline Whisper STT (`OfflineSpeechToTextEngine`) is still `NOT_INTEGRATED` (interface + 16 kHz PCM capture ready).
3. ZOSMIC Bluetooth sunglasses SCO microphone routing is preserved in `BluetoothAudioRecorderImpl` but unverified without physical glasses.
4. ESP32-S3 OV3660 local Wi-Fi streaming (`Esp32CameraSourcePlaceholder`), MobileFaceNet embeddings (`FaceEmbeddingPipelineImpl`), encrypted Room embedding persistence (`FamilyRepositoryImpl`), and SOS delivery `PendingIntent` tracking are pending Stages 3–7.

---

## 5. 8 GB Physical RAM Resource Management Strategy (Dimensity 7300-Ultra, Android 16 / HyperOS 3)

**Hard Constraint:** Budget strictly against **8 GB physical RAM**. Exclude the 4 GB virtual memory extension (swap/zRAM) from AI memory capacity planning, as swap paging causes severe latency spikes and thermal throttling. Assuming Android OS + HyperOS 3 + system services consume `~3.0–4.0 GB`, NeuroEdge V2 should target an active app footprint under **1.5–2.2 GB** during normal continuous navigation and **<= 3.2 GB** peak during on-demand multimodal inference (leaving safety headroom to prevent Android LMK / `kswapd` kills).

1. **Lightweight Continuous YOLO Inference (Stage 4):**
   - Run **LiteRT YOLOv8n INT8** (`~3–6 MB` weights, compact tensor arena) as the sole always-on vision model.
   - Benchmark XNNPACK CPU vs GPU/NNAPI delegates on Dimensity 7300-Ultra; throttle continuous cadence (e.g., `5–10 FPS`) rather than full camera frame rate to bound RAM churn and thermal output.
   - Pre-allocate and reuse input `ByteBuffer` / `Bitmap` buffers; avoid per-frame allocations.

2. **On-Demand Multimodal Model Execution — Gemma (Stage 6):**
   - **Never** run full continuous VLM inference in the background. Load/run Gemma on-demand only for `Describe Surroundings` or `AI Assistant` queries (unless Redmi Note 14 Pro benchmarks confirm safe warm-residency within RAM headroom).
   - Release/close the VLM inference session or trim KV caches proactively on `onTrimMemory` or inactivity timeout.
   - Always prioritize urgent obstacle detection over VLM generation: if a high-priority obstacle alert fires while Gemma is running, cancel or defer the conversational response immediately.

3. **Bounded Camera Frame Queues:**
   - Use a **conflated capacity-1 buffer** (`BufferOverflow.DROP_OLDEST` / single latest-frame slot) between the ESP32-S3 Wi-Fi receiver and the vision pipeline. Never queue raw decoded `Bitmap`s or JPEG frames unboundedly.

4. **Stale-Frame Rejection:**
   - Stamp every `CameraFrame` with monotonic `SystemClock.elapsedRealtime()` at receipt.
   - Discard frames older than a strict age gate (e.g., `> 500 ms` for real-time obstacle alerts, `> 2000 ms` for on-demand scene queries) before decoding/inference so delayed Wi-Fi frames never trigger false obstacle warnings.

5. **AI Task Cancellation:**
   - Bind every on-demand AI request to a cancellable coroutine `Job`. Cancel in-flight VLM/cloud calls immediately when the user dismisses, issues a new command, loses camera connection, or triggers SOS/urgent obstacle alerts.

6. **Memory Pressure Handling:**
   - Implement `ComponentCallbacks2.onTrimMemory(level)` and monitor `ActivityManager.getMemoryInfo()`:
     - `TRIM_MEMORY_RUNNING_MODERATE`: clear transient image/thumbnail caches.
     - `TRIM_MEMORY_RUNNING_LOW` / `CRITICAL`: unload warm on-demand VLM/depth sessions while preserving **YOLOv8n obstacle alerts + Android TTS + Emergency SOS**.

7. **Thermal Monitoring & Adaptive Throttling:**
   - Monitor `PowerManager.getCurrentThermalStatus()` / `addThermalStatusListener` (API 29+):
     - `THERMAL_STATUS_MODERATE`: reduce YOLO inference cadence and pause optional monocular depth.
     - `THERMAL_STATUS_SEVERE` or higher: pause on-demand VLM inference and run minimal-rate obstacle checks, keeping TTS warnings and SOS unaffected.

8. **Alert Priority Arbitration Over Conversational AI:**
   - Enforce a single **Speech & Alert Arbiter** with strict precedence:
     `EMERGENCY_SOS` > `URGENT_OBSTACLE` > `HARDWARE_DISCONNECT` > `CONVERSATIONAL_AI` > `STATUS_INFO`.
   - Urgent alerts flush ongoing conversational speech (`TextToSpeech.QUEUE_FLUSH`) and suppress lower-priority AI output during the alert window.
