# NeuroEdge V2 — Stage 3.2: Critical Functional Repair & Voice-First Assistive Experience

- **Date:** 2026-12-18
- **Branch:** `v2-dev` (`main` untouched at `19f26f7`)
- **Build Output:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`
- **APK Size / SHA-256:** `82,056,139` bytes (`~78.3 MiB`) / `93846ea42b6f5950848bd67899fbf3abcc768de1ac9a6ab6e6d7d125f94e58bc`
- **Unit Test Suite:** **65 total, 65 passed, 0 failed, 0 errors, 0 skipped** across 13 suites (`.\gradlew.bat testDebugUnitTest assembleDebug`)
- **Physical Redmi Note 14 Pro 5G Verification Status:** **Pending USB / Wireless ADB Reconnection** (`adb devices -l` currently returned zero connected devices during Stage 3.2 verification).

---

## 1. Root-Cause Audit & Fixes Implemented

### A. Microphone & Continuous Conversation Failure Root Causes
1. **Stale `400 ms` `AudioRecord` read buffer & noise-floor poisoning ([AndroidLocalPcmRecorder.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/AndroidLocalPcmRecorder.kt)):**
   - **Root Cause:** `recordingJob` read `bufferSizeBytes / 2` (`~6,400` shorts = **`400 ms`** per blocking `read()`), while the VAD loop polled every `80 ms` — causing stale RMS readings and sluggish endpointing. Additionally, the first `240 ms` calibration averaged any loud TTS speaker tail or immediate speech onset up to `900.0` RMS, locking out normal speech (`300–700` RMS) until timeout.
   - **Fix:** Capture now reads `320` shorts (**`20 ms`** frames at 16 kHz) continuously; ambient calibration is bounded safely (`[55.0..260.0]`, skipping speech spikes); speech onset triggers after `>= 2` consecutive active frames; trailing silence adapts (`1,350 ms` standard, `1,500 ms` for turns `>= 2.5s` so slow speakers are not clipped).
2. **AudioFocus deadlock & premature `LISTENING` state:**
   - **Root Cause:** `requestTransientAudioFocus` aborted capture if `AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE` returned non-granted while TTS/TalkBack settled, and `DefaultSpeechRecognitionManager` fired `onCaptureStarted()` *before* `AudioRecord` opened.
   - **Fix:** Added `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` fallback + `recordUtteranceAutoStopWithCallback` firing `onCaptureStarted` only after live `AudioRecord` frames start flowing; adjusted [LocalVoiceActivityDetector.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/LocalVoiceActivityDetector.kt) soft speech thresholds (`MIN_SPEECH_RMS = 210.0`, `MIN_PEAK_AMPLITUDE = 420`).
3. **False `"Speech not understood"` exit on silent waits & missing 30s/60s timer ([AssistantSessionStateMachine.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt)):**
   - **Root Cause:** Silence timed out after `4.5–5.5s` (`NoSpeech`), was misclassified as unintelligible speech, triggered `"Speech not understood"`, and aborted after 2 cycles (~`11s`) with zero continuous `30s`/`60s` session inactivity tracking. Native EN silence (`ERROR_NO_MATCH` / `ERROR_SPEECH_TIMEOUT`) also fell through into a redundant second PCM recording pass.
   - **Fix:** Introduced `NoSpeechTimeoutException` cleanly across [LocalPcmRecorder.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/LocalPcmRecorder.kt), [AndroidNativeEnglishRecognizer.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/AndroidNativeEnglishRecognizer.kt), and [DefaultSpeechRecognitionManager.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/DefaultSpeechRecognitionManager.kt). Silent turns silently accumulate only `listeningInactivityMs` (excluding speech, TTS playback, and inference duration) up to `sessionInactivityTimeoutSec` (`30s` default, `60s` option in [SettingsScreen.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/settings/SettingsScreen.kt)), then speak `"Listening ended due to inactivity."` and release mic resources cleanly.
4. **Repeat overlap, Emergency/Navigation leakage & ActivityResult churn:**
   - **Fix:** Added `repeatLastResponseAndAwait` and explicit `setRepeatableResponse(...)` in [CentralAudioArbitrator.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/CentralAudioArbitrator.kt) so Repeat waits for TTS completion before resuming the mic and never repeats emergency or navigation actions. Updated [DashboardScreen.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardScreen.kt) to skip runtime permission launcher churn when `RECORD_AUDIO` / `CAMERA` are already granted.
5. **Non-visual conversational dead-end:**
   - **Fix:** Added `handleGeneralNonVisualQuestion` in [AssistantSessionStateMachine.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt) so time/date/identity/capability questions respond immediately without falsely blocking on disconnected cameras or absent Gemma weights.

---

### B. OCR Root Causes, High-Res Still Capture & Natural Reading Controller
1. **Root Cause of Random Word/Number Fragments:**
   - OCR previously shared the continuous `640×480` `ImageAnalysis` preview buffer with no `ImageCapture` still path and zero autofocus trigger, blurring small printed/flex-board text.
   - Phrases like `"Read the text in front of me which is on the flex board"` missed `VoiceCommandRouter`'s exact-phrase check and dropped into `FreeformAssistantQuestion` (Gemma/YOLO) instead of OCR.
   - `VisualPipelineCoordinator` flattened all newlines into a single space (`replace('\n', ' ')`), speaking every line as one breathless TTS utterance.
2. **Fixes Implemented:**
   - Added high-resolution `ImageCapture` (`1920×1080+` capped cleanly at `2,048 px` long edge, `JPEG 92%`) + center `FocusMeteringAction` (AF/AE) `captureHighResStill()` in [PhoneCameraSource.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/camera/PhoneCameraSource.kt) and [CameraRepositoryImpl.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/repository/CameraRepositoryImpl.kt).
   - Added 1 bounded still retry + grounded exposure/glare/blur positioning feedback (`sharpness < 38`, `meanLuma < 28`, `meanLuma > 235`) in [MlKitOcrEngine.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/MlKitOcrEngine.kt) and [VisualPipelineCoordinator.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/vision/VisualPipelineCoordinator.kt).
   - Upgraded [OcrReadingOrderFormatter.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/OcrReadingOrderFormatter.kt) with speck filtering, wide-column separation, and heading/paragraph reconstruction (`OcrParagraph`).
   - Created [AccessibleReadingController.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/AccessibleReadingController.kt) splitting documents into heading/sentence chunks with `320 ms` sentence pauses, `620–680 ms` heading/paragraph pauses, decimal/abbreviation protection (`Dr.`, `Rs.`, `10:30 PM`, dates verbatim), and voice `Pause reading` / `Continue reading` / `Repeat reading` / `Stop reading`.

---

### C. Dynamic Natural-Language Navigation
- Updated [VoiceCommandRouter.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/VoiceCommandRouter.kt) to dynamically extract destinations across English (`"Navigate me to Noble Hospital in Hadapsar"`, `"Take me to Pune Railway Station"`, `"Navigate to the nearest pharmacy"`), Hindi (`"मुझे नोबल हॉस्पिटल हड़पसर ले चलो"`), and Marathi (`"मला हडपसरमधील नोबल हॉस्पिटलमध्ये घेऊन चल"`), plus `AskNavigationDestination` spoken clarification for ambiguous `"Navigate"`.
- Saved Places remain optional shortcuts; destinations launch Google Maps walking mode (`google.navigation:q=...&mode=w`, fallback `geo:0,0?q=...`). NeuroEdge awaits spoken confirmation before releasing audio focus and launching Google Maps.
- **Limitation Documented:** Google Maps owns turn-by-turn TTS once launched and does not expose a public intent extra to override its internal navigation voice language dynamically per command.

---

### D. Automated Priority-Based Emergency SOS
- Created [EmergencySettingsRepository.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/EmergencySettingsRepository.kt) & [SharedPreferencesEmergencySettingsRepository.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/sos/SharedPreferencesEmergencySettingsRepository.kt) storing primary contact priority UUID, 5-second countdown, and explicit one-time `autoEmergencyConsentGranted` flag.
- Upgraded [AndroidSosPlatformGateway.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/sos/AndroidSosPlatformGateway.kt), [SosViewModel.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/sos/SosViewModel.kt), [SosScreen.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/sos/SosScreen.kt), and [AndroidManifest.xml](Final%20Product/BlindAssistCompanion/app/src/main/AndroidManifest.xml) (`CALL_PHONE`):
  - Single unified flow: `5s` cancellable spoken countdown -> bounded `4,000 ms` GPS lookup (sends without location if unavailable) -> deduplicated SMS to all emergency contacts with carrier `PendingIntent` sent/delivered listeners -> automatic `ACTION_CALL` (`ACTION_DIAL` fallback) on the `#1` primary contact without visual screen selection.
  - Preserves Dev SOS Dry-Run mode (`0` real SMS/calls) and complete cloud/AI independence.
  - **Play Store Restriction Note:** Google Play restricts `SEND_SMS` and `CALL_PHONE` runtime permissions on consumer Play Store distributions to apps with an approved emergency/assistant declaration; sideloaded APK testing supports both cleanly once granted in Android permissions.

---

### E. Real Object Detection & Bounded Continuous Obstacle Monitor
- Updated [ObjectDetectionPostProcessor.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/ObjectDetectionPostProcessor.kt) and [LiteRtObjectDetector.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/LiteRtObjectDetector.kt) so EfficientDet-Lite0 INT8 SSD coordinates restore accurately through letterbox padding (`LEFT` / `CENTER` / `RIGHT`).
- Implemented [ObstacleAlertMonitor.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/vision/ObstacleAlertMonitor.kt) wired to both the dashboard `"Obstacle alerts"` tile and voice `"Enable obstacle alerts"` / `"Disable obstacle alerts"`:
  - `750 ms` adaptive loop (`1,350 ms` under `Moderate` thermal or low RAM; auto-pauses on `Severe`/`Critical`/`Emergency`), `2`-frame `ObstacleTemporalTracker` consistency (`conf >= 0.45f`), `5,000 ms` duplicate suppression, `AudioPriority.OBSTACLE_WARNING` announcements without invented distances or route-safety claims.

---

## 2. Multilingual & Sarvam Configuration Audit

- **Local Offline Engines:** Verified `ggml-tiny-q5_1.bin` (`whisper.cpp v1.9.6`) and Android On-Device `SpeechRecognizer` (`en-IN`) + offline TTS (`en-IN`, `hi-IN`, `mr-IN`) code paths remain intact with `language="auto"` and per-utterance resolution (`LanguageDetectionResolver`).
- **Sarvam Cloud Status (`BLOCKER FOR LIVE ONLINE MULTILINGUAL TEST`):** Verified `Final Product/BlindAssistCompanion/local.properties` currently has **no `SARVAM_PROXY_URL`, `SARVAM_PROXY_TOKEN`, or `SARVAM_API_KEY` configured**. Therefore, online `saaras:v4` transcription is **not live-verified yet** until credentials/proxy deployment are supplied; offline fallback executes automatically at `₹0` cloud cost.

---

## 3. Unit Test & Physical Verification Ledger

- **Automated JVM Unit Tests (`.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon --stacktrace`):**
  - **65 total, 65 passed, 0 failed, 0 errors, 0 skipped** across 13 suites (preserving all 59 prior tests + 6 new Stage 3.2 tests in [Stage32CoreRepairTest.kt](Final%20Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/stage32/Stage32CoreRepairTest.kt) using mocked audio/TTS/camera/SOS gateways).
- **Physical Acceptance Tests on Redmi Note 14 Pro 5G (`Tests 1–9`):**
  - **Status:** **PENDING DEVICE RECONNECTION** (`adb devices -l` reported zero attached devices at build completion). Physical install (`adb install -r`) and interactive execution of Tests 1–9 have NOT been run yet and are NOT claimed passed.
