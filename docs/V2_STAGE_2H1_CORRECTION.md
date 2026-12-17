# NeuroEdge V2 — Stage 2H.1: Reference Dashboard Correction & Assistant Pipeline Repair

- **Date:** 2026-12-17
- **Branch:** `v2-dev` (`main` untouched at `19f26f7`)
- **Hardware Target:** Redmi Note 14 Pro 5G (`24090RA29I`, Android 16, HyperOS 3.0.305.0, ADB serial `MF55HMXSYPVGJ7WK`)

## 1. Root-Cause Audit of Stage 2H Failures

Tracing the runtime path (`DashboardScreen` -> `DashboardViewModel` -> `AssistantSessionStateMachine` -> `SpeechRecognitionManager` -> `AndroidNativeEnglishRecognizer` / `AndroidLocalPcmRecorder` -> `VoiceCommandRouter` -> `CentralAudioArbitrator` -> `AndroidTtsRepositoryImpl`) uncovered six real runtime issues:

1. **Premature `LISTENING` State:** `AssistantSessionStateMachine.startOrToggleSession` set `AssistantSessionState.LISTENING` immediately on tap before permission confirmation, provider readiness verification, and `"Listening."` TTS completion. `runAssistiveLoop` then set `LISTENING` again before `AudioRecord` or `SpeechRecognizer.onReadyForSpeech` actually opened the microphone. Fixed by adding an `onCaptureStarted` callback fired strictly inside `RecognitionListener.onReadyForSpeech` or after `AudioRecord` initialization succeeds, and blocking assistant launch when `isSpeechProviderReady(locale)` is false.
2. **Audio Cue Cutoff:** `AndroidFeedbackCuePlayer.playCue()` invoked `ToneGenerator.startTone(...)` and immediately called `tg.release()` inside a synchronous `finally` block, terminating the tone before playback began. Moved release behind a non-blocking `150 ms` coroutine delay.
3. **Cold-Start TTS Initialization Race & Call-Mode Routing:** `AndroidTtsRepositoryImpl.speakAndAwait()` dropped announcements when `!isInitialized` immediately after launch, configured `AudioAttributes.USAGE_VOICE_COMMUNICATION` (putting HyperOS into call/earpiece routing), and used a fixed `4,000 ms` timeout that could cut short multi-sentence help replies. Updated to await `CompletableDeferred` initialization up to `2,000 ms`, use `AudioAttributes.USAGE_ASSISTANT`, and compute utterance await timeouts from text length (`6,000–20,000 ms`).
4. **Locale Hardcoding in `CentralAudioArbitrator`:** The Hilt `@Inject` constructor passed `{ SupportedTtsLocale.EN_IN }` instead of injecting `TtsPreferencesRepository`. Fixed so Bluetooth disconnect warnings follow the user's selected locale.
5. **Fixed PCM Auto-Stop Thresholds:** `AndroidLocalPcmRecorder.recordUtteranceAutoStop()` relied on static `420.0` onset / `260.0` silence RMS thresholds. Added a `240 ms` ambient noise-floor calibration window before adapting thresholds.
6. **Missing Command Phrases & Disconnected-Camera Guard:** Added Section 6/7 variations (`What can you do?`, `Check glasses`, `Check camera`, `Repeat that`, `Stop assistant`, `Hey Neuro`, `असिस्टेंट चालू करो`, `असिस्टंट सुरू कर`) and ensured visual questions return an honest localized camera-disconnected reply immediately when no camera is connected.

## 2. Files Modified in Stage 2H.1

- `Final Product/BlindAssistCompanion/app/build.gradle.kts` (`BUILD_STAGE` bumped to `"Stage 2H.1"`)
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardScreen.kt` (rebuilt to match reference layout: title, subtitle, compact language selector, Glasses/Camera card, circular `#80B8A8` AI Assistant mic button, 2×2 feature grid, full-width muted red `#9E2A35` Emergency SOS, Team NeuroEdge footer)
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardViewModel.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/settings/SettingsScreen.kt` (moved Follow-up conversation toggle + added `About NeuroEdge` credits)
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/SpeechRecognitionManager.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/VoiceCommandRouter.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/CentralAudioArbitrator.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/AndroidLocalPcmRecorder.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/tts/AndroidTtsRepositoryImpl.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/AndroidNativeEnglishRecognizer.kt`
- `Final Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/DefaultSpeechRecognitionManager.kt`
- `Final Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/accessibility/Stage2HAccessibilityTest.kt`
- `Final Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/speech/HybridAssistantIntegrationTest.kt`

## 3. Build, Unit Test, and Physical Installation Results

- **Gradle command:** `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon --stacktrace`
  - Unit tests: **47 passed, 0 failed, 0 skipped**
  - APK output: `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk` (`42,730,349` bytes)
  - APK SHA-256: `7A8FDDCF26365125C0752AE14D9F3E3B536BBDE79CF5351702F9A4A6E92947C0`
- **Physical install (`adb install -r`):** `Success`; installed `base.apk` SHA-256 matches `7a8fddcf...`; `lastUpdateTime=2026-12-17 11:06:08`; preserved `files/whisper_models/ggml-tiny-q5_1.bin` (`32,152,673` bytes).

## 4. Physically Verified Behaviour

- **UI screenshot verified:** Circular teal mic button, `Glasses`/`Camera` card, 2×2 grid, muted red `Emergency SOS`, and `Developed by Team NeuroEdge` rendered on Redmi. Observed minor bottom edge clipping of the three team names below `"Developed by Team NeuroEdge"` at default viewport height (queued for Stage 2I refinement).
- **Live microphone & TTS logcat verified:**
  - `NeuroEdgeTts`: offline synthesis confirmed in `hi-IN` and `en-IN`.
  - Mic tap at `11:06:56.297`: announced `"Listening."` first (`11:06:56.434`), waited for completion, confirmed `onReadyForSpeech (en-IN)` (`11:06:57.899`), transcribed `"start the emergency service"` via `Android On-Device (EN)` (`11:07:03.031`), and spoke SOS confirmation / cancellation prompts without crashes.

## 5. Remaining Limitations at End of Stage 2H.1

- No `SARVAM_API_KEY` configured (`sarvam=false` in logs); offline `hi-IN`/`mr-IN` remain constrained by Whisper Tiny Q5_1 accuracy.
- Bottom credit names clipped slightly above Android navigation bar prior to scrolling.
- Hardware integrations (`ESP32-S3` Wi-Fi camera, ZOSMIC glasses audio/button verification, YOLO, OCR, Gemma, wake-word) remain pending later stages.
