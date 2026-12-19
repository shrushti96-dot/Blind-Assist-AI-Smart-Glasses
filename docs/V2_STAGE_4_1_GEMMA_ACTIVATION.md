# NEUROEDGE V2 — STAGE 4.1: GEMMA ACTIVATION & CONTINUOUS VOICE VERIFICATION

**Branch:** `v2-dev` (`main` untouched at `19f26f7a07ca527ccde3a33659950bef26ab41c5`)  
**Target Device:** Redmi Note 14 Pro 5G (`24090RA29I`, `MF55HMXSYPVGJ7WK`, Android 16, HyperOS 3.0.305.0, Dimensity 7300-Ultra, 8 GB Physical RAM, `83 GB` free on `/data/user/0`)  
**Installed & Verified APK:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`  
- **Size:** `82,076,605` bytes  
- **SHA-256 (verified matching installed `base.apk` on Redmi):** `52ba4a1935acb75076a88043864b215af8d1ddb18976b249592e3478fdbc8dba`  
- **Unit Tests:** `72 total, 0 failed, 0 skipped` (`.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon --stacktrace`)  
- **Preserved App Data Verified (`adb shell run-as`):** `files/whisper_models/ggml-tiny-q5_1.bin` (`32,152,673` bytes), `neuroedge_saved_places.xml` (`273` bytes), `neuroedge_cloud_usage.xml`, `neuroedge_tts_preferences.xml`

---

## 1. Stage 4.1 Engineering Upgrades

1. **Automatic Post-Import Gemma Initialization ([GemmaVisualAiEngine.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/vision/GemmaVisualAiEngine.kt)):**
   - Updated `importModelFromUri(uri)` so once SHA-256 (`181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c`) and exact file size (`2,588,147,712` bytes) pass verification into `filesDir/vision_models/gemma-4-E2B-it.litertlm`, `tryInitializeEngine(destFile)` automatically loads the LiteRT-LM runtime (when `SystemResourceGovernor.canLoadHeavyVisualModel()` confirms sufficient physical RAM & nominal thermals) and records cold `initLatencyMs`.
2. **Offline General Knowledge & Non-English Response Locale Preservation ([VisionModels.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/vision/VisionModels.kt), [VisualPipelineCoordinator.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/vision/VisualPipelineCoordinator.kt), [AssistantSessionStateMachine.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt)):**
   - Added `askTextQuestion(prompt, responseLocale)` so pure general-knowledge questions answer offline via Gemma without unnecessarily forcing camera capture.
   - Updated `VisualPipelineCoordinator.answerVisualQuestionFromFreshFrame` and `answerGeneralQuestion` to request English, Hindi (Devanagari), or Marathi (Devanagari) replies matching the recognized interaction locale, and resolved spoken TTS output via `UnifiedLanguageManager.hasSubstantialDevanagari(...)` rather than hardcoding `EN_IN`.
   - Unloads resident Whisper or EfficientDet before loading Gemma (`2.59 GB`) so 8 GB physical RAM stays within safe headroom.
3. **Open-Speaker Barge-In Stability ([AndroidLocalPcmRecorder.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/AndroidLocalPcmRecorder.kt)):**
   - Extended loudspeaker echo calibration (`620 ms` adaptive window covering TTS speaker ramp-up + continuous below-threshold floor smoothing) and added frame peak + `180 ms` sustained speech checks (`9` frames / `6` strong frames on open speaker vs `7` frames / `140 ms` on BT glasses) while keeping `AcousticEchoCanceler` and `NoiseSuppressor` active.
4. **Microphone-Independent Developer Gemma Benchmark ([DeviceStatusScreen.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/device/DeviceStatusScreen.kt), [DashboardViewModel.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/dashboard/DashboardViewModel.kt)):**
   - Removed duplicate camera-source button row in `DeviceStatusScreen.kt`.
   - Added the compact **"Offline Gemma Benchmark (No Mic)"** card in `DeviceStatusScreen` covering all 9 verification prompts (surroundings, front objects, color, shirt, kurta pattern, handwriting, signboard, follow-up, and offline general knowledge) with cold/warm timing, `PSS`, free RAM, and thermal logging (`NeuroEdgeGemmaBench`).

---

## 2. Verification Status (Honest Separation)

### PHYSICALLY VERIFIED
- **Baseline Integrity & Swipe-Up Navigation:** Installed APK `base.apk` SHA-256 matches `52ba4a1935acb75076a88043864b215af8d1ddb18976b249592e3478fdbc8dba` (`adb install -r`). Swipe-up (`adb shell input swipe 610 2100 610 600 300`) verified opening `CompanionControlsScreen` cleanly (`stage41_swipe_open.png`) showing Connected Devices (`Glasses: Disconnected`, `Camera: Connected (Phone Camera)`), `Obstacle alerts`, `Read text`, `Navigation`, `My People`, `Saved Addresses & Settings`, `Connected Devices`, `Developer Speech & Audio Diagnostics`, `Emergency SOS`, and Team NeuroEdge credits (`Samarth Kale • Shrushti Shinde • Shrikant Kudale`).
- **Authorized Gemma Reuse Audit on Redmi:** Verified `/sdcard/Android/data/com.google.ai.edge.gallery/files/Gemma_4_E2B_it/6e5c4f1e395deb959c494953478fa5cec4b8008f/gemma-4-E2B-it.litertlm` (`2,588,147,712` bytes) exists on Redmi and `83 GB` storage is free on `/data/user/0`. Confirmed via `dumpsys package com.google.ai.edge.gallery` that Google AI Edge Gallery registers only `FileProvider` (no `DocumentsProvider`), so Android 16 Scoped Storage intentionally prevents NeuroEdge's SAF picker from browsing inside `Android/data/com.google.ai.edge.gallery/`.

### PENDING OWNER SAF IMPORT & LIVE AIRPLANE-MODE TESTING (NOT FABRICATED)
Because copying across `Android/data/<other_package>` programmatically violates Android storage security rules, live Gemma inference on Redmi requires this one-time owner step:
1. Copy `Internal shared storage/Android/data/com.google.ai.edge.gallery/files/Gemma_4_E2B_it/6e5c4f1e395deb959c494953478fa5cec4b8008f/gemma-4-E2B-it.litertlm` once into `Internal shared storage/Download/` (using Redmi's Files app or Windows File Explorer over USB File Transfer).
2. In NeuroEdge: swipe up -> **Saved Addresses & Settings** -> **Import gemma-4-E2B-it.litertlm** and pick the file from `Downloads`. NeuroEdge verifies SHA-256 into `files/vision_models/`, auto-initializes LiteRT-LM, and requires zero runtime dependency on Google AI Edge Gallery afterwards.
3. Enable Airplane Mode, swipe up -> **Connected Devices** -> run prompts `1/9` through `9/9` in **Offline Gemma Benchmark (No Mic)**, then run live EN/HI/MR continuous voice + barge-in latency & false-trigger checks via **Talk to me**.

### Benchmark Measurement Record (Fill During Physical Run)
| Metric / Prompt | Measured Value | Status |
|---|---|---|
| Gemma Cold Init Latency (`ms`) | *Pending live SAF import* | Pending |
| Warm Inference Latency (`ms`) & Backend (`GPU`/`CPU`) | *Pending live SAF import* | Pending |
| Peak Process `PSS` / `RSS` & Available RAM | *Pending live SAF import* | Pending |
| Thermal State During Multi-Prompt Run | *Pending live SAF import* | Pending |
| Prompts 1–9 Responses (Airplane Mode, No Mic) | *Pending live SAF import* | Pending |
| Continuous Assistant + EN/HI/MR Visual + GK Replies | *Pending live SAF import* | Pending |
| Loudspeaker vs. BT Barge-In Latency (`ms`) & False Activation Rate | *Pending interactive speech run* | Pending |
