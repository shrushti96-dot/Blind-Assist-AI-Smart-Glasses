# NEUROEDGE V2 — STAGE 4.2: REAL-TIME SPEECH INTERRUPTION & EMERGENCY PRIORITY REPAIR

**Branch:** `v2-dev` (`main` untouched at `19f26f7a07ca527ccde3a33659950bef26ab41c5`)  
**Target Device:** Redmi Note 14 Pro 5G (`24090RA29I`, `MF55HMXSYPVGJ7WK`, Android 16, HyperOS 3.0.305.0)  
**Stage 4.2 Candidate APK:** `Final Product/BlindAssistCompanion/app/build/outputs/apk/debug/app-debug.apk`  
- **Size:** `82,214,608` bytes  
- **SHA-256:** `f0007c24a7494a4d687ec34c6e33d4fd8d4074b47cb04d604d8c594f550f366c`  
- **Unit Tests (`.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon --stacktrace`):** `74 total, 0 failed, 0 skipped`

---

## 1. Exact Root Causes Discovered in Stage 4.1 Codebase

1. **Primary Failure — Microphone Monitor Locked Out by `TTS_SPEAKING` (`DefaultSpeechRecognitionManager.kt`):**
   - `CentralAudioArbitrator.announceAndAwait(...)` called `speechRecognitionManager?.notifyTtsSpeaking(true)`, setting `_activeMicOwner = ActiveMicOwner.TTS_SPEAKING`.
   - Concurrently, `DefaultSpeechRecognitionManager.captureAndRecognizeDuringPlayback(...)` called `acquireMicForPcmRecorder()` -> `acquireInternal(ActiveMicOwner.LOCAL_PCM_RECORDER)` which rejected any state other than `ActiveMicOwner.NONE`, returning `Result.failure("Microphone/audio busy (TextToSpeech Output)")`.
   - `captureAndRecognizeDuringPlayback` swallowed that failure and silently returned `Result.success(null)` — **meaning `AudioRecord` never even started monitoring during TTS playback.**
2. **Missing `UtteranceProgressListener.onStop()` & Uncancelled `ttsJob.join()` (`AndroidTtsRepositoryImpl.kt`, `AssistantSessionStateMachine.kt`):**
   - `UtteranceProgressListener` only handled `onDone` and `onError`, omitting `onStop(utteranceId, interrupted)`.
   - `speakAndAwait` always executed trailing `delay(180L)` even after interruption, and `AssistantSessionStateMachine` called `ttsJob.join()` without cancelling `ttsJob` in `onBargeInDetected`.
3. **Barge-In Disabled Across Most Speech Sources (`AssistantSessionStateMachine.kt`):**
   - Previous logic only ran `captureAndRecognizeDuringPlayback` when `isRepeatableContent && reply.length >= 24`, leaving activation greetings, short replies, status/help outputs, and manual **Read text** completely uninterruptible.
4. **Over-Restrictive Speaker Barge-In Floor (`AndroidLocalPcmRecorder.kt`):**
   - Loudspeaker threshold `maxOf(920.0, echoFloorRms * 2.45)` + `1450` peak + `9` frames (`180 ms`) could swallow normal conversational voice (~`450–900` RMS under hardware AEC), and prepended `1.2 s` of ring-buffer audio (excessive stale TTS tail) instead of `560 ms`.
5. **Missing Urgent HI/MR Emergency & Compound Stop Phrases (`VoiceCommandRouter.kt`, `EmergencySettingsRepository.kt`):**
   - Added requested English, Hindi, and Marathi urgent phrases (`"मुझे तुरंत मदद चाहिए"`, `"मेरे घरवालों को फोन करो"`, `"मला तातडीने मदत हवी आहे"`, `"माझ्या घरच्यांना लगेच फोन करा"`, `"Call my emergency contact"`, `"Please call my family, I need help"`, etc.), `"what is an emergency number"` informational non-dispatch guard, `"Stop, tell me something else"` conjunction unwrapping, and persisted `dryRunMode` in `EmergencyPreferences`.

---

## 2. Files Modified in Stage 4.2

- [DefaultSpeechRecognitionManager.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/speech/DefaultSpeechRecognitionManager.kt) (`acquireMicForBargeInDuringTts`, lock-skip warning log, monotonic `STT_COMPLETED` & `LANGUAGE_DETECTED` logs)
- [AndroidTtsRepositoryImpl.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/tts/AndroidTtsRepositoryImpl.kt) (`onStop` resumption + zero post-stop delay when interrupted)
- [CentralAudioArbitrator.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/CentralAudioArbitrator.kt) (`TTS_STARTED`, `TTS_STOP_REQUESTED`, `TTS_STOPPED` monotonic trace logs)
- [AndroidLocalPcmRecorder.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/audio/AndroidLocalPcmRecorder.kt) (`560 ms` circular pre-roll ring buffer, AEC-aware `420` RMS / `950` peak / `120 ms` speaker threshold, monotonic `MIC_MONITOR_ACTIVE` / `USER_SPEECH_ONSET` / `BARGE_IN_DETECTED` / `USER_CAPTURE_COMPLETED` telemetry)
- [AssistantSessionStateMachine.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/assistant/AssistantSessionStateMachine.kt) (shared `speakAndMonitorBargeIn` helper across greetings, short/long replies, voice/manual OCR reading, and status responses; immediate `ttsJob.cancel()`; urgent consented SOS priority routing & trace logs)
- [VoiceCommandRouter.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/speech/VoiceCommandRouter.kt) (urgent EN/HI/MR emergency phrases, informational safety guard, `"Stop, ..."` follow-up unwrapping preserving `"Stop listening"` / `"Stop assistant"` / `"Stop reading"`)
- [EmergencySettingsRepository.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/domain/repository/EmergencySettingsRepository.kt), [SharedPreferencesEmergencySettingsRepository.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/data/sos/SharedPreferencesEmergencySettingsRepository.kt), [SosViewModel.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/main/java/com/example/blindassistcompanion/presentation/sos/SosViewModel.kt) (persisted `dryRunMode` across screens for safe voice SOS testing)
- [Stage4ProductAccelerationTest.kt](file:///c:/Users/Shrushti%20Shinde/Downloads/Internship-workflow-main/NeuroEdge-V2/Final%20Product/BlindAssistCompanion/app/src/test/java/com/example/blindassistcompanion/stage4/Stage4ProductAccelerationTest.kt) (`stage42` tests for EN/HI/MR emergency routing, safety guard, compound stop-followup, and `TTS_SPEAKING` co-existence with barge-in recording)

---

## 3. Verification Status & Honest Physical Results

- **Unit Tests:** `74/74` passed (`0` failed, `0` skipped) — confirms routing, safety guards, compound stop unwrapping, and that `DefaultSpeechRecognitionManager.captureAndRecognizeDuringPlayback` now opens `LocalPcmRecorder` even while `TTS_SPEAKING` is active.
- **Physical Redmi Installation Status (`BLOCKED — Awaiting HyperOS Allow Tap`):**
  `adb install -r` failed cleanly with `Failure [INSTALL_FAILED_USER_RESTRICTED: Install canceled by user]` because the HyperOS USB install approval dialog was not accepted within the prompt window.
- **Physical Redmi Tests A–L, Interruption Latency (`<= 300 ms` target), False-Interruption Rate & BT Glasses Repeat Tests:**
  **NOT YET EXECUTED / PENDING.** Stage 4.2 **cannot** be signed off as complete until the updated APK (`f0007c24...`) is installed on the Redmi Note 14 Pro 5G and live `NeuroEdgeBargeTrace` measurements confirm human speech interruption stops TTS reliably across Tests A–L without self-triggering.

### Known External Limitation
- **Google Maps Turn-by-Turn Audio:** Spoken navigation prompts inside Google Maps are synthesized by the external Maps process after NeuroEdge hands off `google.navigation:q=...&mode=w`. NeuroEdge cannot directly cancel another foreground app's private TTS session.
