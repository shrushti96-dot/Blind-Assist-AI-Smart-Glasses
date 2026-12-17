# NeuroEdge V2 — Stage 2I: Voice-First Intelligent Assistant & Automatic Multilingual Interaction

- **Date:** 2026-12-17
- **Branch:** `v2-dev` (`main` untouched at `19f26f7`)
- **Hardware Target:** Redmi Note 14 Pro 5G (`24090RA29I`, Android 16, HyperOS 3.0.305.0, ADB serial `MF55HMXSYPVGJ7WK`)
- **Build Stage:** `Stage 2I`

---

## 1. Summary of Stage 2I Implementation Changes

1. **Per-Utterance Automatic Language Detection & Metadata (`HybridSpeechResult`, `LanguageDetectionResolver`, JNI):**
   - Updated [whisper_jni.cpp](Final%20Product/BlindAssistCompanion/app/src/main/cpp/whisper_jni.cpp) with `"auto"` language parameter support (`params.language = "auto"`, `params.detect_language = false`, `params.translate = false`) and `nativeTranscribePcmWithMeta` returning the detected Whisper language code from `whisper_full_lang_id()`.
   - Updated [WhisperNativeBridge.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/WhisperNativeBridge.kt), [WhisperModels.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/WhisperModels.kt) (`WhisperSpeechLanguage.AUTO`), and [WhisperCppSpeechRecognitionEngine.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/WhisperCppSpeechRecognitionEngine.kt) to preserve detected language without fabricating confidence floats.
   - Updated [AndroidNativeEnglishRecognizer.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/AndroidNativeEnglishRecognizer.kt) to read genuine `SpeechRecognizer.CONFIDENCE_SCORES` when provided (`null` otherwise).
   - Updated [SarvamApiService.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/sarvam/SarvamApiService.kt) / [DefaultSpeechRecognitionManager.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/DefaultSpeechRecognitionManager.kt) so online Sarvam `saaras:v4` receives `language_code = "unknown"` in Automatic mode and `mode = "transcribe"`, and offline Automatic mode routes through multilingual Whisper `AUTO` instead of forcing an English-only native recognizer ahead of Hindi/Marathi.
   - Added `LanguageDetectionResolver` ([SpeechRecognitionManager.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/SpeechRecognitionManager.kt)) and `ExtensibleLanguageRegistry` ([TtsSettingsAndTemplates.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/TtsSettingsAndTemplates.kt)) to detect EN/HI/MR per utterance cleanly, handle short/code-mixed inputs via previous-turn fallback, and persist `autoDetectLanguage` (default `true`) in [SharedPreferencesTtsPreferencesRepository.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/tts/SharedPreferencesTtsPreferencesRepository.kt).

2. **Centralized Voice Action Registry & Router (`VoiceCommandRouter.kt`):**
   - Added `VoiceActionId` & `VoiceActionRegistry` covering all 21 required actions: `ACTIVATE_ASSISTANT`, `STOP_ASSISTANT`, `HELP`, `DESCRIBE_SCENE`, `DETECT_OBJECTS`, `ENABLE_OBSTACLE_ALERTS`, `DISABLE_OBSTACLE_ALERTS`, `READ_TEXT`, `IDENTIFY_COLOR`, `RECOGNIZE_PERSON`, `NAVIGATE_HOME`, `NAVIGATE_TO_DESTINATION`, `CURRENT_LOCATION`, `DEVICE_STATUS`, `BATTERY_STATUS`, `EMERGENCY_HELP`, `CONFIRM_EMERGENCY`, `CANCEL_EMERGENCY`, `REPEAT_RESPONSE`, `STOP_AUDIO`, and `OPEN_SETTINGS` (plus `CHECK_GLASSES`, `CHECK_CAMERA`, `SWITCH_LANGUAGE`).
   - Added multi-language and code-mixed token matching (English, Hindi, Marathi, Hinglish/Marathi-English phrases) and strict pending-confirmation gating for `CONFIRM_EMERGENCY`.

3. **Natural Multi-Turn Conversation Lifecycle (`AssistantSessionStateMachine.kt`):**
   - Speaks localized activation greeting (`"NeuroEdge is active. How can I help you?"`) before starting microphone capture.
   - Resolves and responds in the **detected utterance language** without permanently overwriting the user's saved fallback preference.
   - Runs continuous follow-up listening during an active session (`defaultConversationMode = true` in Hilt injection) with bounded uncertain-turn exit (`2` consecutive failures) and explicit voice/tap cancellation.

4. **Voice-Controlled Navigation Foundation & Saved Places (`NavigationModels.kt`, `SharedPreferencesSavedPlacesRepository.kt`, `AndroidNavigationCoordinator.kt`):**
   - Added `SavedPlacesRepository` for configuring `Home` and custom destinations in Settings.
   - Implemented `AndroidNavigationCoordinator` checking saved Home/destination, internet connectivity, and Google Maps package availability (`<queries>` in [AndroidManifest.xml](Final%20Product/BlindAssistCompanion/app/src/main/AndroidManifest.xml)), clearing NeuroEdge TTS focus before launching `google.navigation:q=...&mode=w`.
   - Never claims offline walking directions exist or fabricates addresses/distances.

5. **Dashboard Refinement & Settings Update (`DashboardScreen.kt`, `DashboardViewModel.kt`, `SettingsScreen.kt`):**
   - Replaced manual language selector buttons on Home with a compact `Automatic Language` status pill.
   - Retained `Glasses` / `Camera` connection card (clickable for `DeviceStatusScreen`), circular `#80B8A8` `AI Assistant` mic button, full-width `#9E2A35` `Emergency SOS` button, and all three Team NeuroEdge names (`Samarth Kale • Shrushti Shinde • Shrikant Kudale`) cleanly above the navigation bar.
   - Updated the 2×2 grid to: `Obstacle alerts`, `Read text`, `Navigation`, `Settings`.
   - Added `Automatic language detection` switch (with optional manual fallback selector) and `Saved Places & Navigation` editor in [SettingsScreen.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/settings/SettingsScreen.kt).

---

## 2. Automatic Language Detection Behavior

- **Online (when `SARVAM_API_KEY` is configured):** Passes `language_code = "unknown"`, `mode = "transcribe"` to Sarvam `saaras:v4`, reads returned `language_code` + script cues, and responds in the detected language.
- **Offline Automatic mode:** Reuses verified `ggml-tiny-q5_1.bin` (`32,152,673` bytes) with `language = "auto"`, `detect_language = false`, `translate = false`. Raw `effective_lang` from `whisper_full_lang_id` is paired with Devanagari/Marathi/Hindi script marker resolution (`LanguageDetectionResolver`) so English, Hindi, and Marathi utterances do not lock permanently into the previous turn's language.
- **Confidence scores:** Only populated when supplied by Android `SpeechRecognizer.CONFIDENCE_SCORES`; left `null` for Whisper single-pass and Sarvam where language-ID probability is not returned directly.

---

## 3. Supported & Verified Languages

| Language | Offline TTS | Offline Recognition | Online Sarvam | Status |
|---|---|---|---|---|
| English (`en-IN`) | Verified (Stage 2C) | Verified via Android On-Device / Whisper Tiny Q5_1 fallback | Supported when key configured | Offline + Online capable |
| Hindi (`hi-IN`) | Verified (Stage 2C) | Experimental (`ggml-tiny-q5_1.bin` `auto`/`hi`) | Supported via `saaras:v4` (`unknown` / `hi-IN`) when key configured | Live Stage 2I multilingual speech test pending user input |
| Marathi (`mr-IN`) | Verified (Stage 2C) | Experimental (`ggml-tiny-q5_1.bin` `auto`/`mr`) | Supported via `saaras:v4` (`unknown` / `mr-IN`) when key configured | Live Stage 2I multilingual speech test pending user input |

**Remaining Multilingual Recognition Limitations:**
- `SARVAM_API_KEY` is not embedded in the APK (`sarvam=false` in `local.properties`), so live online multilingual STT via Sarvam requires providing a configured API key or secure backend proxy.
- Offline `ggml-tiny-q5_1.bin` accuracy for short spoken Hindi and Marathi utterances (and distinguishing Devanagari Marathi vs Hindi in `auto` mode) remains limited by the Tiny model's capacity; automatic language detection does **not** eliminate Tiny Q5_1 transcription errors on Indian languages.

---

## 4. Navigation & Wake-Word Status

- **Navigation (`NAVIGATE_HOME` / `NAVIGATE_TO_DESTINATION` / `CURRENT_LOCATION`):** Implemented cleanly via Android `google.navigation:q=...&mode=w` intent targeting Google Maps when online, with honest spoken setup guidance when `Home` is unconfigured and explicit offline/Maps-unavailable notices. Physical end-to-end launch after user configures a Home address in Settings is pending live user test.
- **Wake-Word (`"Hey Neuro"`):** Audited in [WakeWordAndGlassesContracts.kt](Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/hardware/WakeWordAndGlassesContracts.kt). Remains **pending** because Android 16 restricts silent background `RECORD_AUDIO` capture, continuous Whisper polling would exceed the 8 GB thermal/CPU budget, and no dedicated lightweight KWS weights were added in this stage. No unsupported wake-word instructions are shown to users.

---

## 5. Build, Unit Test, and Physical Installation Results

- **Gradle command:** `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon --stacktrace`
  - Unit tests: **51 passed, 0 failed, 0 skipped** (includes new `Stage2IVoiceFirstTest` verifying all 21 `VoiceActionId` routes, EN -> HI -> MR -> EN continuous switching, short-turn fallback, pending SOS gating, and navigation states).
  - Local APK: `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`
  - APK size: `42,731,341` bytes
  - APK SHA-256: `DA43B59CA665B4217F0664F19D6AF1A28D1B7AAF7C7B5F2BFA913EC7AFB29BCA`
- **Physical Redmi Note 14 Pro 5G Install (`adb install -r`):** `Success`
  - Installed `base.apk` SHA-256: `da43b59ca665b4217f0664f19d6af1a28d1b7aaf7c7b5f2bfa913ec7afb29bca` (exact match)
  - `lastUpdateTime=2026-12-17 11:26:09` (`firstInstallTime=2026-12-16 11:51:58`)
  - Preserved Whisper model: `files/whisper_models/ggml-tiny-q5_1.bin` (`32,152,673` bytes) intact.
- **Verified Dashboard Screenshot:** `after_stage2i.png` inspected via ADB screencap; renders `NeuroEdge`, `Assistive Companion V2`, `Automatic Language · हिंदी`, `Glasses`/`Camera Disconnected`, `Ready to assist`, circular `#80B8A8` `AI Assistant` mic, 2×2 grid (`Obstacle alerts`, `Read text`, `Navigation`, `Settings`), red `Emergency SOS`, and all three credits (`Samarth Kale • Shrushti Shinde • Shrikant Kudale`) unclipped above the navigation bar. `NeuroEdgeTts` initialized cleanly (`11:26:29.780`).

---

## 6. Pending Physical Tests & Blockers

- Live spoken continuous conversation test (`What can you do?` -> `मेरे चश्मे की स्थिति क्या है?` -> `माझ्या कॅमेऱ्याची स्थिती काय आहे?` -> `Stop assistant.`) in online and airplane modes on the Redmi Note 14 Pro 5G.
- Live Google Maps walking navigation test after user saves a real Home address in **Settings -> Saved Places & Navigation**.
- Hardware stages (`ESP32-S3` Wi-Fi camera, ZOSMIC glasses audio/button verification, YOLO obstacle/object detection, offline OCR, MobileFaceNet, Gemma Scene AI, and low-power wake word) remain unintegrated by scope.
