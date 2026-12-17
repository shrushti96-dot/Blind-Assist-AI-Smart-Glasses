# NeuroEdge V2 — Stage 2H: Accessibility-First User Experience

**Branch:** `v2-dev` (`main` preserved unchanged at `19f26f7`)  
**Previous Commit:** `b4d8da0` (Stage 2G Corrective Verification)  
**Target Hardware:** Redmi Note 14 Pro 5G (`24090RA29I`, Android 16, ARM64), ZOSMIC Bluetooth Audio Sunglasses (pending physical pairing), ESP32-S3 OV3660 Camera (pending Stage 3 Wi-Fi transport)

---

## 1. Accessibility Audit Findings (Pre-Stage 2H Baseline)

An inspection of all active Jetpack Compose screens and platform gateways revealed the following accessibility and safety barriers:

1. **Inoperable Emergency SOS Gesture Under TalkBack (`SosScreen.kt`):** The primary SOS circle used custom `.pointerInput { detectTapGestures(onPress = 3s hold, onTap = onSceneDescribe, onDoubleTap = onAiAssistant) }`. Under Android TalkBack Explore-by-Touch, double-tap activates a focused button rather than performing custom timing holds, and no accessible button role/state semantics or cancellation button existed. Four secondary SOS buttons (`Call contact`, `Share location`, `WhatsApp alert`, `Send SMS`, and `Add emergency contact`) had empty `{ /* TODO */ }` handlers.
2. **SOS Delivery State & Offline/Cellular Handling (`AndroidSosPlatformGateway.kt`, `SosViewModel.kt`):** `sendTextMessage` used `null` delivery intents without checking Airplane Mode or cellular/SIM availability, and did not distinguish `CALL_INITIATED`, `DELIVERY_UNCONFIRMED`, or `FAILED`.
3. **Font Clipping & Non-Assistive Home Layout (`DashboardScreen.kt`):** Home screen contained developer metrics (`Camera FPS`, `Camera latency`, `Battery`), lacked primary assistive items (**Obstacle Alerts**, **Read Text**), and used fixed-height (`264.dp` / `76.dp`) non-scrollable `LazyVerticalGrid` cards liable to clip large system fonts (`1.5x`–`2.0x`).
4. **Bright Purple/Blue Palette Violations:** Active purple/blue gradients (`#8E2DE2`, `#6A11CB`, `#4A00E0`, `#7986CB`, `#64B5F6`) appeared on `DashboardScreen`, `DeviceStatusScreen` (`Connect`), `FamilyListScreen` (FAB), and `SosScreen` contact badges.
5. **Missing TalkBack Semantics & Traversal:** Missing `heading()`, `Role.Button` / `Role.Switch`, `mergeDescendants`, `stateDescription`, and `liveRegion` across status cards, language toggles, device status cards, and family contact items.
6. **Silent / Overlapping Audio Paths:** No central priority queue separated emergency feedback from general hints, and Bluetooth audio disconnect lacked automatic speaker fallback + announcement.

---

## 2. Changes Implemented

### Accessibility UI & Color Normalization
- **Assistive Home Screen ([DashboardScreen.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardScreen.kt)):** Replaced developer grid/metrics with a vertical-scrolling accessible layout (`>= 56dp`–`84dp` touch targets, `heading()`, `Role.Button`/`Role.Switch`, `liveRegion`, `mergeDescendants`):
  1. Actual hardware summary (`Camera: Disconnected / Connected`, `Glasses Audio: Disconnected / Connected`)
  2. Large central **Activate AI Assistant Microphone** button (`84.dp` min height) + **Follow-up conversation mode** toggle + **English / हिन्दी / मराठी** language buttons + **Repeat** / **Stop Audio**
  3. **Obstacle Alerts** (honestly announces detector pending integration)
  4. **Read Text** (honestly announces offline OCR pending integration)
  5. **Device Status**, **Emergency SOS**, and **Accessible Settings**
- **Separated Settings ([SettingsScreen.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/settings/SettingsScreen.kt)):** Cleanly groups Preferred Language, Voice Speed & Pitch, Emergency Contacts (`Faces`), Bluetooth Glasses & Speaker Fallback privacy toggle, Camera Configuration, Offline Resource Setup, and **Advanced / Developer Settings** (`SpeechDiagnosticsScreen` + `DeviceStatusScreen`).
- **Accessible SOS ([SosScreen.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/sos/SosScreen.kt), [SosViewModel.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/sos/SosViewModel.kt), [AndroidSosPlatformGateway.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/sos/AndroidSosPlatformGateway.kt)):** Replaced hold-gesture trap with a large TalkBack double-tap SOS button + confirmation dialog, wired working **Call Contact** (`ACTION_DIAL`), **Send SMS Now**, **Cancel Emergency**, and **Add Emergency Contact**, enforced Airplane Mode / cellular checks, and added `SosDeliveryState` (`IDLE`, `CALL_INITIATED`, `DELIVERY_UNCONFIRMED`, `FAILED`).
- **Palette & TalkBack Cleanup ([DeviceStatusScreen.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/device/DeviceStatusScreen.kt), [FamilyListScreen.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/faces/FamilyListScreen.kt)):** Replaced all purple/blue accents with `#80B8A8` teal / `#142822` text, `#0B0B0F` / `#13131D` dark surfaces, and `#D32F2F` emergency highlights.

### Audio, Command Routing & Hardware Contracts
- **Central Audio Arbitrator ([AudioArbitrator.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/audio/AudioArbitrator.kt), [CentralAudioArbitrator.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/CentralAudioArbitrator.kt)):** Enforces strict 5-tier priority (`1: EMERGENCY`, `2: OBSTACLE_WARNING`, `3: DEVICE_FAILURE`, `4: ASSISTANT_RESPONSE`, `5: GENERAL_FEEDBACK`), supports interruption (`interruptAndClear`) and repetition (`repeatLastResponse`), triggers localized Bluetooth-disconnect speaker fallback (respecting privacy mute toggle), coordinates TalkBack touch-exploration overlap, and triggers haptic/tone cues via `AndroidFeedbackCuePlayer`.
- **Voice Command Router ([VoiceCommandRouter.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/VoiceCommandRouter.kt)):** Deterministic command routing independent of generative AI supporting `EN`, `HI`, `MR` variations across all required intents (`ActivateAssistant`, `StopListening`, `DescribeSurroundings`, `ReadText`, `CheckDeviceStatus`, `BatteryStatus`, `RepeatLastResponse`, `StopSpeaking`, `EmergencyHelp`, `CancelEmergency`, `Help`, `ChangePreferredLanguage`). Rejects negated emergency statements and non-Devanagari offline Whisper hallucinations via `SpeechTranscriptValidator`, requiring confirmation before SOS activation.
- **Assistant State Machine ([AssistantSessionStateMachine.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt)):** Explicit states (`IDLE`, `READY`, `LISTENING`, `PROCESSING`, `SPEAKING`, `ERROR`, `STOPPED`), duplicate mic-session prevention, TTS-first listening cues so mic never records own speech, delayed `"Processing your request."` feedback (`1.8s`), optional follow-up conversation loop, and localized `en-IN` / `hi-IN` / `mr-IN` prompts.
- **Wake-Word & BT MediaSession Contracts ([WakeWordAndGlassesContracts.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/hardware/WakeWordAndGlassesContracts.kt), [AndroidMediaButtonGlassesHandler.kt](file:///C:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/hardware/AndroidMediaButtonGlassesHandler.kt)):** `UnintegratedWakeWordEngine` honestly reports not integrated (never runs Whisper continuously in background); `AndroidMediaButtonGlassesHandler` monitors Bluetooth audio devices via `AudioDeviceCallback` and prepares standard Android `MediaSession` transport during foreground user-initiated sessions.

---

## 3. Visually Impaired User Journey

1. Launch **NeuroEdge Assist** -> hears/reads `Assistant ready` plus real Camera/Glasses status.
2. Select preferred language once (`English`, `हिन्दी`, or `मराठी`). (Whisper `tiny-q5_1` auto-initializes when needed with no setup repeat.)
3. Double-tap the large top **Activate AI Assistant Microphone** button (or TalkBack explore-by-touch) -> phone gives haptic click + speaks `"Listening."` -> user speaks a command or question -> auto-stops on silence (or tap **Stop Listening**).
4. Deterministic commands (e.g., `"Device status"`, `"Stop speaking"`, `"Repeat"`, `"Help"`) execute locally without generative AI; visual questions use online Gemini when configured or honestly state that offline visual AI is unavailable.
5. For **Emergency SOS**: either open **Emergency SOS** directly (1-tap from Home) or say `"Emergency help"` (opens explicit confirmation card before dialing or sending SMS). Non-voice fallback buttons (`Call Contact`, `Send SMS Now`, `Cancel Emergency`) remain operable even if speech fails.

---

## 4. Android 16 Background Microphone & Hardware Capability Notes

- **Android 16 Microphone Restrictions:** Background `RECORD_AUDIO` capture from a sleeping or backgrounded app is prohibited on Android 16 without an active user-initiated `FOREGROUND_SERVICE_TYPE_MICROPHONE` service displaying a persistent notification. Current implementation strictly keeps microphone capture scoped to foreground user-initiated sessions.
- **ZOSMIC Glasses Hardware:** Bluetooth A2DP/SCO/BLE audio presence is detected dynamically via `AudioDeviceCallback`, and standard Android `MediaSession` key events (`KEYCODE_HEADSETHOOK`, `KEYCODE_MEDIA_PLAY_PAUSE`, `KEYCODE_MEDIA_STOP`) are handled during foreground sessions. Custom ZOSMIC single/double/long-press gestures are **not assumed or claimed supported** until tested with physical sunglasses.

---

## 5. Verification Results (`Build`, `Unit Tests`, `Redmi Install`)

- **Build + Tests:** `.\gradlew.bat assembleDebug testDebugUnitTest --no-daemon --stacktrace` -> exit code `0` (`BUILD SUCCESSFUL in 30s`).
- **APK:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk` (`42,730,349` bytes).
- **Unit Tests (`45 tests, 0 failures, 0 skipped`):**
  - `Stage2HAccessibilityTest` (7 tests: multilingual routing, emergency ambiguity/hallucination block, central audio priority & BT speaker fallback, assistant state transitions & honest obstacle/OCR announcements, `WakeWordEngine` non-fake failure, missing camera/BT dashboard state, SOS Airplane Mode/dial/delivery-unconfirmed/cancel).
  - Preserved all 38 prior tests across `CameraArchitectureTest` (5), `DescribeSurroundingsAndAiTest` (3), `DashboardViewModelTest` (3), `SosViewModelTest` (3), `HybridAssistantIntegrationTest` (9), `SpeechDiagnosticsTest` (6), `WhisperIntegrationTest` (7), and `MainScreenViewModelTest` (2).
- **Physical Redmi Verification (`MF55HMXSYPVGJ7WK`, `24090RA29I`):**
  - `adb install -r` -> `Performing Streamed Install -> Success`
  - Existing `ggml-tiny-q5_1.bin` (`32,152,673` bytes) confirmed intact under `files/whisper_models`
  - Cold launch (`TotalTime: 1831 ms`) & live `uiautomator` accessibility dump confirmed all Stage 2H controls (`NeuroEdge Assist`, `Activate AI Assistant Microphone [130,1134][1090,1407]`, language toggles, `Repeat`, `Stop Audio`, `Obstacle Alerts`, `Read Text`, `Device Status`, `Emergency SOS`, `Accessible Settings`) rendered cleanly with large touch targets and semantic descriptions.
  - System `font_scale` programmatic ADB override was blocked by HyperOS `WRITE_SETTINGS` shell security (`SecurityException`), so large-font + TalkBack manual swipe walkthrough remains to be performed directly on the phone.

---

## 6. Pending Features & Remaining Blockers

- **Physically Pending:** User TalkBack + large system font swipe verification directly on Redmi; physical Airplane-Mode SOS dry-run & ZOSMIC glasses Bluetooth testing.
- **Unintegrated AI/Hardware Modules (by Stage scope):** Live ESP32-S3 camera streaming (Stage 3), continuous YOLO obstacle detector + offline OCR (Stage 4), and multimodal Gemma vision model.
- **Offline Multilingual Accuracy & Online Keys:** Offline Hindi/Marathi `tiny-q5_1` remains unreliable (`UncertainRecognitionException` safely prevents bad actions); online `SARVAM_API_KEY` and `GEMINI_API_KEY` are currently unset in `local.properties`.

---

## 7. Concise Next Action for User

Enable **TalkBack** (or swipe through the newly installed **NeuroEdge Assist** home screen on your Redmi), tap **Activate AI Assistant Microphone**, speak `"Device status"`, `"Obstacle alerts"`, and `"Emergency help"` (confirming the cancellation flow), and inspect **Accessible Settings** -> **Emergency Contacts** and **Emergency SOS** (using **Dev SOS Dry-Run Mode** safely).
