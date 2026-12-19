# NEUROEDGE V2 — STAGE 3.2 PHYSICAL VERIFICATION AND TARGETED REPAIR

**Branch:** `v2-dev` (`main` untouched at `19f26f7`)  
**Physical Test Device:** Redmi Note 14 Pro 5G (`24090RA29I`, `MF55HMXSYPVGJ7WK`, MediaTek Dimensity 7300-Ultra, 8 GB Physical RAM, Android 16, HyperOS 3.0.305.0)  
**Consolidated Final APK:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`  
- **Size:** `82,243,486` bytes  
- **SHA-256 (verified matching installed `base.apk` on Redmi):** `3f99000537a373de664a305afca6b3789d1a3b1461ea70a84f3d50f3a97c9d13`  
- **Unit Tests:** `68 total, 0 failed, 0 skipped` (`.\gradlew.bat testDebugUnitTest --no-daemon --stacktrace`)  
- **Preserved Device Data:** `files/whisper_models/ggml-tiny-q5_1.bin` (`32,152,673` bytes), `neuroedge_saved_places.xml` (`Home -> Mit adt loni kalbhor`), contacts, TTS prefs, and cloud quota ledger.

---

## 1. Root Causes Discovered During Physical Verification

1. **Outdated Pre-3.2 APK Installed Initially:**  
   At Stage 3.2 start, the phone held a prior APK (`8e0de821...`, updated `2026-12-18 10:31:27`) where local VAD had blocked 4 clips (`blocked_vad_count = 4`) before Stage 3.2 improvements took effect.
2. **Silence Inside `LISTENING` State During Offline Whisper Decode (`~2.9–3.6 s`):**  
   `SpeechRecognitionManager.recognizeSingleUtterance` previously only notified `onCaptureStarted`. After `AudioRecord` auto-stopped on trailing silence (`1510–1527 ms`), `AssistantSessionStateMachine` remained visually and semantically in `LISTENING` while Whisper ran pass-1 language detection and pass-2 decode (`2894–3595 ms` measured on Redmi). Users tapped the screen thinking the mic was stuck, cancelling `whisper_full` mid-encode (`whisper_full_with_state: failed to encode`).  
   **Fix:** Added `onProcessingStarted` callback to `SpeechRecognitionManager` / `DefaultSpeechRecognitionManager`, immediately transitioning to `PROCESSING` with bounded `"Processing your request."` feedback (`2.2 s` delay if still busy) and kept VAD-trimmed WAV (`vad_*.wav`) for Whisper decode to avoid leading-silence overhead.
3. **20 ms Acoustic Spikes / Emergency Speaker Echo:**  
   - `AndroidLocalPcmRecorder` previously allowed 2 frames (`40 ms`) to trip speech onset; tightened to sustained 4 frames (`80 ms`) or 2 strong frames (`>= 380` RMS) to prevent random taps from forcing 4-second Whisper runs during quiet inactivity checks.  
   - `CentralAudioArbitrator` now calls `speechRecognitionManager?.stopActiveRecognition()` when speaking `AudioPriority.EMERGENCY`, and `AssistantSessionStateMachine` stops active listening if the user manually taps **Obstacle alerts** or **Read text**, preventing speaker echo from being captured by `AudioRecord`.
4. **Language Mismatch Across Modules (Greeting EN vs. Obstacles/OCR HI):**  
   - `ObstacleAlertMonitor`, `SosViewModel`, `CentralAudioArbitrator`, and `DashboardViewModel.repeatLastResponse()` previously read static `ttsPreferencesRepository.preferences.value.preferredLocale` (which stayed Hindi on some phones) instead of active session/interaction language.  
   - `VisualPipelineCoordinator.readTextFromFreshFrame` and `ReadingSpeechFormatter.resolveParagraphLocale` used `containsDevanagari` (`>= 1` glyph including `।` / `॥`), so a single stray danda artifact (`"FREE |॥"`) flipped an English page into `[hi-IN]` TTS!  
   **Fix:** Implemented `@Singleton UnifiedLanguageManager` holding active session locale (`EN_IN` baseline in Auto mode), separating **conversation language** from **printed OCR document script** (`hasSubstantialDevanagari`: requires `>= 2` real Devanagari letters when Latin is absent, or `>= 3` letters and `>= 1/3` ratio against Latin letters), and filtering stray `।` / `॥` background specks in `OcrReadingOrderFormatter`.
5. **CameraX Auto-Recovery After Backgrounding (Dialer / Google Maps):**  
   When SOS Dialer or Google Maps launched, `MainActivity.onStop()` unbound CameraX (`Disconnected`), and returning caused `"Camera disconnected"` on Obstacle Alerts / OCR. `DashboardViewModel.setSampleTestMode(false)` also reverted to `ESP32_WIFI` instead of `PHONE_CAMERAX`.  
   **Fix:** `CameraRepositoryImpl.captureLatestFrame()` and `captureHighResStill()` now automatically select/reconnect `PhoneCameraSource` whenever `ESP32_WIFI` is disconnected OR `PHONE_CAMERAX` unbound after backgrounding.

---

## 2. Verification Matrix (Honest Classification)

### PHYSICALLY VERIFIED (On Connected Redmi Note 14 Pro 5G + Consolidated APK)
- **APK Integrity & Non-Destructive Install:** Installed via `adb install -r`; device `base.apk` SHA-256 matches `3f990005...`; `ggml-tiny-q5_1.bin` (`32,152,673` bytes) and saved `Home` address (`Mit adt loni kalbhor`) preserved.
- **Dashboard & Accessibility Layout:** Dark theme (`#0B0B0F`), `#80B8A8` accent, Automatic Language pill, Glasses/Phone Camera status card, circular AI Assistant mic, `2 x 2` feature grid (`Obstacle alerts`, `Read text`, `Navigation`, `Settings`), red `Emergency SOS`, Team NeuroEdge credits, `DeviceStatusScreen` (`29.4 FPS · 1 ms`, `Unavailable` wearable battery), and `Emergency SOS` screen visually verified on device screenshots.
- **End-to-End Voice Capture, Auto-Endpointing, Whisper Transcription & Multi-Turn Resume:** Live logcat observed: Greeting TTS `[en-IN]` -> `AudioRecord(VOICE_RECOGNITION, 16kHz)` started -> Voice onset at `903 ms` (`rms=624, peak=2939`) -> Auto-stopped on `1510 ms` trailing silence (`spoken=4051 ms`) -> Immediate `End-of-speech captured; processing speech` -> `Whisper Offline (auto -> en-IN)` (`2894–3595 ms`) -> Spoken reply `[en-IN]` -> Automatic microphone restart on Turn 2 (`12:43:45.870`) -> Voice SOS confirmation prompt banner (`Confirm SOS` / `Cancel`) -> Live Automated SOS (`Emergency SMS submitted for 1 contacts` + `Calling Shrushti Shinde`).
- **ESP32-Free Phone CameraX Object Detection (`ObstacleAlertMonitor`):** `efficientdet_lite0_int8.tflite` (`320x320` UINT8, `90` labels) initialized without ESP32 hardware; cold inference `284 ms`, warm inference `98–175 ms` (normal) / `200–367 ms` (concurrent with active mic/OCR); `availRam=2371–2754 MB`, `PSS=197–575 MB`, `Thermal: Nominal`; announced in `en-IN`.
- **ESP32-Free Still OCR (`MlKitOcrEngine` + `PhoneCameraSource`):** `1440x1920` high-res still captured in `1175–1712 ms`; ML Kit OCR v2 ran in `483–1057 ms`; stray danda no longer flipped `[en-IN]` TTS into `[hi-IN]`.

### IMPLEMENTED BUT UNVERIFIED (Unit-Tested; Needs Interactive Human Test / No False Claim)
- **5 Consecutive Spoken Questions & Exact 30s/60s Quiet Inactivity Shutdown:** Automated unit tests pass (`Stage32CoreRepairTest`); Redmi run proved 2 consecutive spoken turns + auto-restart cleanly, while ambient speech/movement overlapped the full 30s quiet window during automated ADB tests. Needs one uninterrupted 5-question + 30s silence check by user.
- **Multilingual En -> Hi -> Mr -> En Code-Switching Accuracy:** `UnifiedLanguageManager` + `VoiceCommandRouter` tested in unit tests across English/Hindi/Marathi; live Hindi/Marathi recognition still depends on either offline `ggml-tiny-q5_1.bin` (previously observed inaccurate on Hindi/Marathi Devanagari) or live **Sarvam AI Online (`saaras:v4`)** once credentials are supplied.
- **Printed Document Natural Pause Evaluation (CER/WER) & Dynamic Navigation Launch:** `AccessibleReadingController` inserts TTS completion callbacks + `320 ms` sentence / `680 ms` paragraph / `620 ms` heading pauses (code + unit tests verified); `VoiceCommandRouter` extracts unsaved destinations (`Noble Hospital in Hadapsar`, `Pune Railway Station`, `nearest pharmacy`) and `AndroidNavigationCoordinator` builds `google.navigation:q=...&mode=w` intents (unit-tested; real Google Maps walking launch & printed EN/HI/MR document CER/WER require user physical walkthrough).
- **Handwriting Photography:** Not evaluated cleanly with physical handwritten samples; printed text remains primary supported target (offline ML Kit v2 has limited accuracy on cursive/messy handwriting).

### BLOCKED / CONFIGURATION REQUIRED
- **Live Sarvam AI Online STT (`saaras:v4`) & Bulbul TTS Evaluation:**  
  `local.properties` currently has **no** `SARVAM_PROXY_URL` or `SARVAM_API_KEY`, so runtime router reports `sarvam=false`.  
  - **Official Sarvam API Contract Verified:**  
    - STT Endpoint: `POST https://api.sarvam.ai/speech-to-text`, header `api-subscription-key`, multipart form `model="saaras:v4"`, `mode="transcribe"`, `language_code="unknown"` (already implemented in `SarvamApiService.kt`, `DefaultSpeechRecognitionManager.kt`, and `backend/sarvam_proxy/main.py`).  
    - TTS Endpoint (for optional future evaluation only; **remains disabled** to avoid charges): `POST https://api.sarvam.ai/text-to-speech` supports `bulbul:v4-flash` (latest low-latency) and `bulbul:v3` (stable). Android offline native TTS remains the free primary default.

---

## 3. Minimal Owner Setup for Live Sarvam AI STT (`saaras:v4`)

Never commit API keys into Git or APK `BuildConfig` for production builds. Recommended minimal path using the existing `backend/sarvam_proxy/`:

1. **Create a Sarvam AI API Key:** Sign in to the Sarvam AI dashboard and copy your `api-subscription-key`.
2. **Configure Proxy Secrets Server-Side:** In `backend/sarvam_proxy/`:
   ```bash
   export SARVAM_API_KEY="<your-sarvam-key>"
   export NEUROEDGE_PROXY_TOKEN="<random-bearer-secret>"
   uvicorn main:app --host 0.0.0.0 --port 8080
   ```
   *(Deploy behind HTTPS—e.g. an existing institutional HTTPS reverse proxy or Cloud Run/Render when approved.)*
3. **Point Local Developer Build at Proxy (`Final Product/BlindAssistCompanion/local.properties`, gitignored):**
   ```properties
   SARVAM_PROXY_URL=https://<your-proxy-host>/
   SARVAM_PROXY_TOKEN=<same-bearer-secret>
   ```
4. Rebuild (`assembleDebug`) — `DefaultSpeechRecognitionManager` automatically routes online English/Hindi/Marathi utterances to `saaras:v4` (gated by local VAD + daily/monthly cloud quota limits in `CloudGovernancePolicy`) while retaining free local fallback whenever offline or capped.

---

## 4. Modified & Added Files (Stage 3.2 Consolidated Pass)

- Added: `app/src/main/java/com/example/blindassistcompanion/domain/speech/UnifiedLanguageManager.kt`
- Updated: `app/src/main/java/com/example/blindassistcompanion/domain/speech/SpeechRecognitionManager.kt` (`onProcessingStarted` callback)
- Updated: `app/src/main/java/com/example/blindassistcompanion/data/speech/DefaultSpeechRecognitionManager.kt` (`onProcessingStarted`, trimmed WAV reused for Whisper, redacted logcat transcripts)
- Updated: `app/src/main/java/com/example/blindassistcompanion/data/audio/AndroidLocalPcmRecorder.kt` (`4`-frame sustained speech onset threshold)
- Updated: `app/src/main/java/com/example/blindassistcompanion/data/audio/CentralAudioArbitrator.kt` (`UnifiedLanguageManager` BT fallback locale, stop active mic before `EMERGENCY` TTS)
- Updated: `app/src/main/java/com/example/blindassistcompanion/data/tts/AndroidTtsRepositoryImpl.kt` (explicit missing offline voice warning log)
- Updated: `app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt` (`UnifiedLanguageManager`, immediate `PROCESSING` state transition on end-of-speech, mic yield on manual visual actions)
- Updated: `app/src/main/java/com/example/blindassistcompanion/domain/speech/AccessibleReadingController.kt` (script-threshold paragraph locale resolution)
- Updated: `app/src/main/java/com/example/blindassistcompanion/domain/vision/ObstacleAlertMonitor.kt` (`UnifiedLanguageManager` interaction locale)
- Updated: `app/src/main/java/com/example/blindassistcompanion/domain/vision/VisualPipelineCoordinator.kt` (`UnifiedLanguageManager.resolveDocumentLocale`)
- Updated: `app/src/main/java/com/example/blindassistcompanion/data/vision/OcrReadingOrderFormatter.kt` (danda speck suppression + clean Latin priority over 1-char Devanagari artifacts)
- Updated: `app/src/main/java/com/example/blindassistcompanion/data/repository/CameraRepositoryImpl.kt` (ESP32-disconnected & lifecycle-unbound `PHONE_CAMERAX` automatic fallback/recovery)
- Updated: `app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardViewModel.kt` (`UnifiedLanguageManager`, Sample Mode exit reverts to `PHONE_CAMERAX`)
- Updated: `app/src/main/java/com/example/blindassistcompanion/presentation/sos/SosViewModel.kt` (`UnifiedLanguageManager` spoken SOS locale)
- Updated: `app/src/test/java/com/example/blindassistcompanion/stage32/Stage32CoreRepairTest.kt`, `Stage2HAccessibilityTest.kt`, `Stage2IVoiceFirstTest.kt` (`68/68` unit tests passing)
- Added: `docs/V2_STAGE_3_2_PHYSICAL_VERIFICATION.md`
