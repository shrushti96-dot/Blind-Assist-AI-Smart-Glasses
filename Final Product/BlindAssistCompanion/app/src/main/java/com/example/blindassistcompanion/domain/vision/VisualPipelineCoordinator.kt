package com.example.blindassistcompanion.domain.vision

import com.example.blindassistcompanion.data.performance.SystemResourceGovernor
import com.example.blindassistcompanion.domain.cloud.CloudGateDecision
import com.example.blindassistcompanion.domain.cloud.CloudGovernancePolicy
import com.example.blindassistcompanion.domain.cloud.CloudUsageRepository
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraQualityProfile
import com.example.blindassistcompanion.domain.model.ImageLightingClass
import com.example.blindassistcompanion.domain.performance.PipelineProfiler
import com.example.blindassistcompanion.domain.performance.PipelineStage
import com.example.blindassistcompanion.domain.performance.StandaloneDiagnosticLog
import com.example.blindassistcompanion.domain.repository.CameraRepository
import com.example.blindassistcompanion.domain.repository.GenerativeAiRepository
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UnifiedLanguageManager
import com.example.blindassistcompanion.domain.speech.WarningTemplateKey
import com.example.blindassistcompanion.domain.speech.WarningTemplates
import com.example.blindassistcompanion.domain.speech.WhisperSpeechRecognitionEngine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

data class VisualPipelineExecutionResult(
    val spokenText: String,
    val preferredSpeechLocale: SupportedTtsLocale,
    val providerSummary: String,
    val ocrResult: OcrTextResult? = null
)

/**
 * Coordinates fresh camera frame capture, single-flight model lifecycle governance (8 GB RAM budget),
 * and selective routing across LiteRT object detection, ML Kit OCR v2, LocalColorAnalyzer,
 * offline Gemma-4-E2B-it, and optional Gemini cloud vision.
 */
@Singleton
class VisualPipelineCoordinator @Inject constructor(
    private val cameraRepository: CameraRepository,
    private val objectDetector: LocalObjectDetector,
    private val ocrEngine: OfflineOcrEngine,
    private val colorAnalyzer: LocalColorAnalyzer,
    private val gemmaEngine: OfflineVisualAiEngine,
    private val generativeAiRepository: GenerativeAiRepository,
    private val whisperEngine: WhisperSpeechRecognitionEngine,
    private val resourceGovernor: SystemResourceGovernor,
    private val cloudUsageRepository: CloudUsageRepository
) {
    private val pipelineMutex = Mutex()
    private val recentVisualContext = ArrayDeque<String>()

    fun clearVisualContext() {
        recentVisualContext.clear()
    }

    fun cancelActiveVisualGeneration() {
        gemmaEngine.cancelActiveGeneration()
    }

    suspend fun detectObjectsFromFreshFrame(locale: SupportedTtsLocale): VisualPipelineExecutionResult =
        pipelineMutex.withLock {
            val e2eStart = System.nanoTime()
            val frame = cameraRepository.captureLatestMonitorFrame().getOrNull()
                ?.takeIf { it.imageBytes.isNotEmpty() }
                ?: captureFreshFrameOrError(CameraQualityProfile.PERFORMANCE)
                ?: return@withLock VisualPipelineExecutionResult(
                    spokenText = WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, locale),
                    preferredSpeechLocale = locale,
                    providerSummary = "Camera unavailable"
                )
            val camMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)

            val mem = resourceGovernor.sampleSystemSnapshot("LiteRT Fast Object Check")
            if (gemmaEngine.isLoaded && (mem.isLowMemory || mem.availPhysicalRamMb < 1_450L)) {
                gemmaEngine.unload()
            }

            val detRes = objectDetector.detectObjects(frame.imageBytes)
            val e2eMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)
            if (detRes.isFailure) {
                resourceGovernor.recordMeasurement(cameraCaptureMs = camMs, endToEndMs = e2eMs, note = "YOLO failed")
                return@withLock VisualPipelineExecutionResult(
                    spokenText = when (locale) {
                        SupportedTtsLocale.EN_IN -> "Object detection failed on the captured image."
                        SupportedTtsLocale.HI_IN -> "ली गई तस्वीर पर वस्तु पहचान असफल रही।"
                        SupportedTtsLocale.MR_IN -> "घेतलेल्या प्रतिमेवर वस्तू ओळखता आल्या नाहीत."
                    },
                    preferredSpeechLocale = locale,
                    providerSummary = "Object detection error"
                )
            }

            val det = detRes.getOrThrow()
            resourceGovernor.recordMeasurement(
                cameraCaptureMs = camMs,
                yoloMs = det.latencyMs,
                endToEndMs = e2eMs,
                note = det.modelName
            )
            VisualPipelineExecutionResult(
                spokenText = formatDetections(det.objects, locale),
                preferredSpeechLocale = locale,
                providerSummary = "${det.modelName} (${det.latencyMs} ms)"
            )
        }

    suspend fun readTextFromFreshFrame(locale: SupportedTtsLocale): VisualPipelineExecutionResult =
        pipelineMutex.withLock {
            val e2eStart = System.nanoTime()
            var frame = captureBestFrameForOcr()
                ?: return@withLock VisualPipelineExecutionResult(
                    spokenText = WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, locale),
                    preferredSpeechLocale = locale,
                    providerSummary = "Camera unavailable"
                )
            val fallbackNotice = localizedFallbackNotice(cameraRepository.consumeSourceFallbackEvent(), locale)
            val camMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)

            var ocrRes = ocrEngine.recognizeText(frame.imageBytes)
            val firstOcr = ocrRes.getOrNull()
            if (firstOcr != null && firstOcr.fullText.isBlank() && (firstOcr.isBlurryOrDark || firstOcr.isOverexposed)) {
                val retryFrame = captureStillForOcrOrError()
                if (retryFrame != null) {
                    frame = retryFrame
                    ocrRes = ocrEngine.recognizeText(frame.imageBytes)
                }
            }

            val e2eMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)
            if (ocrRes.isFailure) {
                resourceGovernor.recordMeasurement(cameraCaptureMs = camMs, endToEndMs = e2eMs, note = "OCR failed")
                return@withLock VisualPipelineExecutionResult(
                    spokenText = when (locale) {
                        SupportedTtsLocale.EN_IN -> "Unable to run offline text recognition on this image."
                        SupportedTtsLocale.HI_IN -> "इस तस्वीर पर टेक्स्ट पहचान नहीं हो सकी।"
                        SupportedTtsLocale.MR_IN -> "या प्रतिमेवर मजकूर ओळखता आला नाही."
                    },
                    preferredSpeechLocale = locale,
                    providerSummary = "OCR error"
                )
            }

            val ocr = ocrRes.getOrThrow()
            resourceGovernor.recordMeasurement(
                cameraCaptureMs = camMs,
                ocrMs = ocr.latencyMs,
                endToEndMs = e2eMs,
                note = "ML Kit OCR v2 (Still)"
            )
            StandaloneDiagnosticLog.log(
                "OCR_PIPE",
                "src=${frame.sourceType} res=${frame.width}x${frame.height} chars=${ocr.fullText.length} sharp=${ocr.sharpnessScore.toInt()} e2e=${e2eMs}ms"
            )

            if (ocr.fullText.isBlank()) {
                val emptyReply = when {
                    ocr.isOverexposed -> when (locale) {
                        SupportedTtsLocale.EN_IN -> "Strong glare or bright light detected. Tilt the camera slightly away from the reflection and try again."
                        SupportedTtsLocale.HI_IN -> "तेज चमक दिख रही है। कृपया कैमरा थोड़ा तिरछा करके फिर कोशिश करें।"
                        SupportedTtsLocale.MR_IN -> "जास्त चमक दिसत आहे. कृपया कॅमेरा थोडा वाकवून पुन्हा प्रयत्न करा."
                    }
                    ocr.meanLuminance < 28.0f -> when (locale) {
                        SupportedTtsLocale.EN_IN -> "The area is too dark to read text. Add light and try again."
                        SupportedTtsLocale.HI_IN -> "रोशनी बहुत कम है। बेहतर रोशनी में फिर कोशिश करें।"
                        SupportedTtsLocale.MR_IN -> "खूप अंधार आहे. कृपया चांगल्या प्रकाशात पुन्हा प्रयत्न करा."
                    }
                    ocr.isBlurryOrDark -> when (locale) {
                        SupportedTtsLocale.EN_IN -> "The text looks blurry. Hold the camera steady 25 to 40 centimeters from the page in good light and try again."
                        SupportedTtsLocale.HI_IN -> "टेक्स्ट धुंधला दिख रहा है। कृपया 25 से 40 सेंटीमीटर दूरी पर कैमरा स्थिर रखकर फिर कोशिश करें।"
                        SupportedTtsLocale.MR_IN -> "मजकूर अस्पष्ट दिसत आहे. कृपया 25 ते 40 सेंटीमीटर अंतरावर कॅमेरा स्थिर धरून पुन्हा प्रयत्न करा."
                    }
                    else -> when (locale) {
                        SupportedTtsLocale.EN_IN -> "No clear printed text found in front of the camera."
                        SupportedTtsLocale.HI_IN -> "कैमरे के सामने कोई स्पष्ट पढ़ने योग्य टेक्स्ट नहीं मिला।"
                        SupportedTtsLocale.MR_IN -> "कॅमेऱ्यासमोर स्पष्ट वाचण्यायोग्य मजकूर आढळला नाही."
                    }
                }
                val withFallback = if (fallbackNotice != null) "$fallbackNotice $emptyReply" else emptyReply
                return@withLock VisualPipelineExecutionResult(withFallback, locale, "ML Kit OCR (${ocr.latencyMs} ms)")
            }

            // Preserve verbatim text; separate printed document script from conversation status language.
            val readLocale = UnifiedLanguageManager.resolveDocumentLocale(ocr.paragraphs, ocr.fullText, locale)
            val cleanForSpeech = ocr.fullText.replace('\n', ' ').trim()
            VisualPipelineExecutionResult(
                spokenText = cleanForSpeech,
                preferredSpeechLocale = readLocale,
                providerSummary = "ML Kit OCR (${ocr.latencyMs} ms)",
                ocrResult = ocr
            )
        }

    suspend fun identifyColorFromFreshFrame(locale: SupportedTtsLocale): VisualPipelineExecutionResult =
        pipelineMutex.withLock {
            val e2eStart = System.nanoTime()
            val frame = captureFreshFrameOrError(CameraQualityProfile.BALANCED)
                ?: return@withLock VisualPipelineExecutionResult(
                    spokenText = WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, locale),
                    preferredSpeechLocale = locale,
                    providerSummary = "Camera unavailable"
                )
            val camMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)

            val colorRes = colorAnalyzer.analyzeCenterColor(frame.imageBytes)
            val e2eMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)
            if (colorRes.isFailure) {
                return@withLock VisualPipelineExecutionResult(
                    spokenText = when (locale) {
                        SupportedTtsLocale.EN_IN -> "Unable to analyze the color from the camera image."
                        SupportedTtsLocale.HI_IN -> "कैमरा तस्वीर से रंग पहचाना नहीं जा सका।"
                        SupportedTtsLocale.MR_IN -> "कॅमेरा प्रतिमेतून रंग ओळखता आला नाही."
                    },
                    preferredSpeechLocale = locale,
                    providerSummary = "Color error"
                )
            }

            val c = colorRes.getOrThrow()
            resourceGovernor.recordMeasurement(cameraCaptureMs = camMs, colorMs = c.latencyMs, endToEndMs = e2eMs, note = "LocalColorAnalyzer")
            val reply = when (locale) {
                SupportedTtsLocale.EN_IN -> "The center area appears mostly ${c.englishName}."
                SupportedTtsLocale.HI_IN -> "बीच का मुख्य रंग ${c.hindiName} दिखता है।"
                SupportedTtsLocale.MR_IN -> "मध्यातील मुख्य रंग ${c.marathiName} दिसतो."
            }
            VisualPipelineExecutionResult(reply, locale, "Local Color Analyzer (${c.latencyMs} ms)")
        }

    suspend fun answerVisualQuestionFromFreshFrame(
        userQuestion: String,
        locale: SupportedTtsLocale,
        isOnline: Boolean
    ): VisualPipelineExecutionResult = answerVisualQuestionStreaming(
        userQuestion = userQuestion,
        locale = locale,
        isOnline = isOnline,
        onSentenceReady = null
    )

    suspend fun answerVisualQuestionStreaming(
        userQuestion: String,
        locale: SupportedTtsLocale,
        isOnline: Boolean,
        onSentenceReady: (suspend (String, SupportedTtsLocale) -> Unit)? = null
    ): VisualPipelineExecutionResult = pipelineMutex.withLock {
        val e2eStart = System.nanoTime()
        val desiredProfile = selectOptimalVisualProfile(userQuestion)
        val frame = captureFreshFrameOrError(desiredProfile)
            ?: return@withLock VisualPipelineExecutionResult(
                spokenText = WarningTemplates.get(WarningTemplateKey.CAMERA_DISCONNECTED, locale),
                preferredSpeechLocale = locale,
                providerSummary = "Camera unavailable"
            )
        val fallbackNotice = localizedFallbackNotice(cameraRepository.consumeSourceFallbackEvent(), locale)
        val lighting = ImageQualityAnalyzer.analyzeJpegOrBitmapBytes(frame.imageBytes)
        if (lighting != null) {
            if (lighting.lightingClass == ImageLightingClass.LOW_LIGHT) {
                cameraRepository.configureEsp32LowLight(true)
            } else if (lighting.lightingClass == ImageLightingClass.SEVERELY_LIMITED) {
                val warn = ImageQualityAnalyzer.localizedWarning(lighting.lightingClass, locale)!!
                val prefix = if (fallbackNotice != null) "$fallbackNotice " else ""
                val full = "$prefix$warn"
                onSentenceReady?.invoke(full, locale)
                return@withLock VisualPipelineExecutionResult(
                    spokenText = full,
                    preferredSpeechLocale = locale,
                    providerSummary = "Visibility severely limited (luma=${lighting.meanLuminance.toInt()})"
                )
            }
        }
        val camMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)

        // 0. Fast-path lightweight object check for pure presence/obstacle questions offline (~120 ms vs ~17 s Gemma)
        val cloudLimits = cloudUsageRepository?.limits?.value
        val preferOnlineFast = cloudLimits?.preferOnlineVisionWhenAvailable == true &&
            cloudLimits.operatingMode != com.example.blindassistcompanion.domain.cloud.CloudOperatingMode.LOCAL_ONLY_FREE &&
            cloudLimits.allowCloudGeminiFallback

        var blockedCloudReason: String? = null
        if (preferOnlineFast && isOnline && generativeAiRepository.isConfigured) {
            val reqFingerprint = CloudGovernancePolicy.fingerprintBytes(frame.imageBytes, "${locale.tag}:$userQuestion")
            val gate = cloudUsageRepository?.tryBeginGeminiVision(reqFingerprint) ?: CloudGateDecision.Allowed
            if (gate is CloudGateDecision.Allowed) {
                val langDirective = when (locale) {
                    SupportedTtsLocale.HI_IN -> "Respond ONLY in clear natural Hindi using Devanagari script."
                    SupportedTtsLocale.MR_IN -> "Respond ONLY in clear natural Marathi using Devanagari script."
                    SupportedTtsLocale.EN_IN -> "Respond clearly in English."
                }
                val prompt = """
                    You are NeuroEdge, a fast visual assistant for a blind user. $langDirective
                    Describe clearly in 2 to 3 crisp sentences: environment, key objects/people directly ahead and to the left/right, garment colours/patterns if asked, or visible text/hazards.
                    Never invent unseen objects or claim exact physical distances.
                    User question: "$userQuestion"
                """.trimIndent()
                val geminiRes = generativeAiRepository.askAssistant(frame.imageBytes, prompt)
                if (geminiRes.isSuccess) {
                    cloudUsageRepository?.recordGeminiSuccess()
                    val e2eMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)
                    resourceGovernor.recordMeasurement(cameraCaptureMs = camMs, endToEndMs = e2eMs, note = "Gemini Flash Lite (Fast Hybrid)")
                    StandaloneDiagnosticLog.log("VIS", "GeminiFast locale=${locale.tag} e2e=${e2eMs}ms")
                    val txt = geminiRes.getOrThrow()
                    val fallbackPrefix = if (fallbackNotice != null) "$fallbackNotice " else ""
                    val spoken = "$fallbackPrefix$txt".trim()
                    val resolvedLoc = resolveSpokenLocaleForAnswer(txt, locale)
                    onSentenceReady?.invoke(spoken, resolvedLoc)
                    return@withLock VisualPipelineExecutionResult(
                        spokenText = spoken,
                        preferredSpeechLocale = resolvedLoc,
                        providerSummary = "Gemini Flash Lite (${e2eMs} ms)"
                    )
                } else {
                    val err = geminiRes.exceptionOrNull()
                    cloudUsageRepository?.recordGeminiFailure(null, err?.message)
                }
            } else if (gate is CloudGateDecision.Denied) {
                blockedCloudReason = gate.reason
            }
        } else if (isQuickPresenceOrObstacleQuestion(userQuestion)) {
            val fastDet = objectDetector.detectObjects(frame.imageBytes).getOrNull()
            if (fastDet != null) {
                val e2eMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)
                resourceGovernor.recordMeasurement(cameraCaptureMs = camMs, yoloMs = fastDet.latencyMs, endToEndMs = e2eMs, note = "Fast YOLO Path")
                val spoken = formatDetections(fastDet.objects, locale)
                val full = if (fallbackNotice != null) "$fallbackNotice $spoken" else spoken
                onSentenceReady?.invoke(full, locale)
                return@withLock VisualPipelineExecutionResult(full, locale, "Fast Local YOLO (${e2eMs} ms)")
            }
        }

        // 1. Offline Gemma-4-E2B-it streaming (when imported & verified) without unloading concurrent safety detector.
        var gemmaFailureReason: String? = null
        gemmaEngine.refreshModelStatus()
        if (gemmaEngine.modelInfo.value.status == GemmaModelStatus.READY) {
            if (whisperEngine.loadedVariant.value != null && !whisperEngine.isTranscribing.value) {
                whisperEngine.unloadModel()
            }
            val mem = resourceGovernor.sampleSystemSnapshot("Gemma Pre-Infer")
            if (objectDetector.isLoaded && (mem.isLowMemory || mem.availPhysicalRamMb < 1_450L)) {
                objectDetector.unload()
            }

            val contextNote = recentVisualContext.lastOrNull()?.let { prev ->
                " Prior context (use only if helpful): $prev."
            } ?: ""
            val (visualPrompt, maxTokens) = buildStructuredVisualPrompt(userQuestion, contextNote)
            var streamedAnyChunk = false
            val gemmaRes = if (onSentenceReady != null) {
                gemmaEngine.askVisualQuestionStreaming(
                    imageBytes = frame.imageBytes,
                    englishPrompt = visualPrompt,
                    responseLocale = locale,
                    maxOutputTokens = maxTokens
                ) { sentence ->
                    if (!streamedAnyChunk && fallbackNotice != null) {
                        onSentenceReady.invoke(fallbackNotice, locale)
                    }
                    streamedAnyChunk = true
                    onSentenceReady.invoke(sentence, resolveSpokenLocaleForAnswer(sentence, locale))
                }
            } else {
                gemmaEngine.askVisualQuestion(frame.imageBytes, visualPrompt, locale)
            }

            if (gemmaRes.isSuccess) {
                val res = gemmaRes.getOrThrow()
                if (recentVisualContext.size >= 1) recentVisualContext.removeFirst()
                recentVisualContext.addLast("Q:${userQuestion.take(50)} -> A:${res.answerEnglish.take(80)}")
                val e2eMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)
                PipelineProfiler.record(PipelineStage.COMPLETE_E2E, e2eMs, isCold = res.initLatencyMs != null)
                resourceGovernor.recordMeasurement(
                    cameraCaptureMs = camMs,
                    gemmaInitMs = res.initLatencyMs,
                    gemmaInferMs = res.latencyMs,
                    endToEndMs = e2eMs,
                    note = res.providerLabel
                )
                StandaloneDiagnosticLog.log("VIS", "Gemma locale=${locale.tag} ttfb=${res.firstTokenLatencyMs}ms infer=${res.latencyMs}ms e2e=${e2eMs}ms")
                val lightCaution = if (lighting?.lightingClass == ImageLightingClass.LOW_LIGHT) {
                    ImageQualityAnalyzer.localizedWarning(ImageLightingClass.LOW_LIGHT, locale)
                } else null
                if (streamedAnyChunk && lightCaution != null && onSentenceReady != null) {
                    onSentenceReady.invoke(lightCaution, locale)
                }
                val fallbackPrefix = if (fallbackNotice != null) "$fallbackNotice " else ""
                val lightSuffix = if (lightCaution != null) " $lightCaution" else ""
                return@withLock VisualPipelineExecutionResult(
                    spokenText = "$fallbackPrefix${res.answerEnglish}$lightSuffix".trim(),
                    preferredSpeechLocale = resolveSpokenLocaleForAnswer(res.answerEnglish, locale),
                    providerSummary = "${res.providerLabel} (${res.latencyMs} ms)"
                )
            } else {
                gemmaFailureReason = gemmaRes.exceptionOrNull()?.localizedMessage ?: "Gemma inference failed"
            }
        }

        // 2. Online optional Gemini fallback ONLY if not already attempted above and permitted by quota.
        if (!preferOnlineFast && blockedCloudReason == null && isOnline && generativeAiRepository.isConfigured) {
            val reqFingerprint = CloudGovernancePolicy.fingerprintBytes(frame.imageBytes, userQuestion)
            val gate = cloudUsageRepository?.tryBeginGeminiVision(reqFingerprint) ?: CloudGateDecision.Allowed
            if (gate is CloudGateDecision.Allowed) {
                val langName = when (locale) {
                    SupportedTtsLocale.HI_IN -> "Hindi"
                    SupportedTtsLocale.MR_IN -> "Marathi"
                    SupportedTtsLocale.EN_IN -> "English"
                }
                val prompt = """
                    You are an assistive AI for a visually impaired person. Answer concisely in 1 to 2 short sentences in $langName.
                    Only describe visible elements; never claim exact physical distances or that a route is safe.
                    User question: "$userQuestion"
                """.trimIndent()
                val geminiRes = generativeAiRepository.askAssistant(frame.imageBytes, prompt)
                if (geminiRes.isSuccess) {
                    cloudUsageRepository?.recordGeminiSuccess()
                    val e2eMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)
                    resourceGovernor.recordMeasurement(cameraCaptureMs = camMs, endToEndMs = e2eMs, note = "Gemini Cloud Vision")
                    val txt = geminiRes.getOrThrow()
                    onSentenceReady?.invoke(txt, locale)
                    return@withLock VisualPipelineExecutionResult(
                        spokenText = txt,
                        preferredSpeechLocale = locale,
                        providerSummary = "Gemini Cloud"
                    )
                } else {
                    val err = geminiRes.exceptionOrNull()
                    cloudUsageRepository?.recordGeminiFailure(null, err?.message)
                }
            } else if (gate is CloudGateDecision.Denied) {
                blockedCloudReason = gate.reason
            }
        }

        // 3. Honest fallback: report Gemma pending or cloud limit + grounded local object detection findings cleanly.
        val detRes = objectDetector.detectObjects(frame.imageBytes)
        val e2eMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)
        val yoloSummary = detRes.getOrNull()?.let { det ->
            resourceGovernor.recordMeasurement(cameraCaptureMs = camMs, yoloMs = det.latencyMs, endToEndMs = e2eMs, note = "Local YOLO fallback")
            formatDetections(det.objects, locale)
        } ?: ""

        val prefix = when {
            blockedCloudReason != null -> when (locale) {
                SupportedTtsLocale.EN_IN -> blockedCloudReason
                SupportedTtsLocale.HI_IN -> "क्लाउड विजुअल सीमा समाप्त या बंद है। स्थानीय वस्तु पहचान चल रही है।"
                SupportedTtsLocale.MR_IN -> "क्लाउड व्हिज्युअल मर्यादा पूर्ण किंवा बंद आहे. स्थानिक वस्तू ओळख सुरू आहे."
            }
            gemmaFailureReason != null -> when (locale) {
                SupportedTtsLocale.EN_IN -> "Local Gemma visual analysis encountered an error: $gemmaFailureReason."
                SupportedTtsLocale.HI_IN -> "स्थानीय जेम्मा विश्लेषण में त्रुटि आई है।"
                SupportedTtsLocale.MR_IN -> "स्थानिक जेम्मा विश्लेषणात त्रुटी आली आहे."
            }
            else -> when (locale) {
                SupportedTtsLocale.EN_IN -> "Offline Gemma visual model is not imported yet."
                SupportedTtsLocale.HI_IN -> "ऑफलाइन जेम्मा विजुअल मॉडल अभी इम्पोर्ट नहीं किया गया है।"
                SupportedTtsLocale.MR_IN -> "ऑफलाइन जेम्मा व्हिज्युअल मॉडेल अद्याप इम्पोर्ट केलेले नाही."
            }
        }
        val combined = if (yoloSummary.isNotBlank()) "$prefix $yoloSummary" else prefix
        onSentenceReady?.invoke(combined, locale)
        VisualPipelineExecutionResult(
            combined,
            locale,
            blockedCloudReason ?: gemmaFailureReason ?: "Gemma not imported"
        )
    }

    private fun selectOptimalVisualProfile(question: String): CameraQualityProfile {
        val q = question.lowercase()
        val needsFineText = listOf("read", "written", "sign", "label", "handwrit", "text", "पढ़", "वाच", "लिखा")
            .any { it in q }
        return if (needsFineText) CameraQualityProfile.READING else CameraQualityProfile.BALANCED
    }

    private fun buildStructuredVisualPrompt(question: String, contextNote: String): Pair<String, Int> {
        val q = question.lowercase()
        val isClothing = listOf(
            "shirt", "tshirt", "t-shirt", "kurta", "kurti", "dress", "top", "jacket",
            "pant", "jeans", "outfit", "clothes", "pattern", "design", "colour", "color",
            "शर्ट", "कुर्ता", "कपड़", "रंग", "पैटर्न"
        ).any { it in q }
        val isSurroundings = listOf(
            "surround", "around", "room", "environment", "in front", "scene", "what do you see",
            "आसपास", "सामने क्या", "समोर काय", "आजूबाजूला"
        ).any { it in q }

        return when {
            isClothing -> (
                "Focus carefully on the clothing or item mentioned: state the garment or item type, exact primary and secondary colours, " +
                    "and visible pattern (solid, striped, checked, floral, printed) using only what is clearly visible. " +
                    "If lighting shifts the hue, say so.$contextNote Question: \"${question.take(160)}\""
                ) to 130
            isSurroundings -> (
                "Describe this scene helpfully for a blind user in 2 to 3 concise sentences covering: overall room/outdoor setting, " +
                    "main objects directly ahead and to the left/right, people or furniture/landmarks, and any visible obstacle or lighting limit. " +
                    "Never guess hidden objects or distances.$contextNote Question: \"${question.take(160)}\""
                ) to 230
            else -> (
                "Answer directly using visible details in this image (spatial layout, objects, people, colours, or readable text).$contextNote Question: \"${question.take(160)}\""
                ) to 150
        }
    }

    suspend fun answerGeneralQuestion(
        userQuestion: String,
        locale: SupportedTtsLocale,
        isOnline: Boolean
    ): VisualPipelineExecutionResult = pipelineMutex.withLock {
        val e2eStart = System.nanoTime()
        gemmaEngine.refreshModelStatus()
        if (gemmaEngine.modelInfo.value.status == GemmaModelStatus.READY) {
            if (whisperEngine.loadedVariant.value != null && !whisperEngine.isTranscribing.value) {
                whisperEngine.unloadModel()
            }
            if (objectDetector.isLoaded) {
                objectDetector.unload()
            }
            val gemmaRes = gemmaEngine.askTextQuestion(userQuestion, locale)
            if (gemmaRes.isSuccess) {
                val res = gemmaRes.getOrThrow()
                val e2eMs = ((System.nanoTime() - e2eStart) / 1_000_000L).coerceAtLeast(1L)
                resourceGovernor.recordMeasurement(
                    gemmaInitMs = res.initLatencyMs,
                    gemmaInferMs = res.latencyMs,
                    endToEndMs = e2eMs,
                    note = "${res.providerLabel} (Text)"
                )
                return@withLock VisualPipelineExecutionResult(
                    spokenText = res.answerEnglish,
                    preferredSpeechLocale = resolveSpokenLocaleForAnswer(res.answerEnglish, locale),
                    providerSummary = "${res.providerLabel} (${res.latencyMs} ms)"
                )
            }
        }

        if (isOnline && generativeAiRepository.isConfigured) {
            val gate = cloudUsageRepository?.tryBeginGeminiVision(
                CloudGovernancePolicy.fingerprintBytes(userQuestion.toByteArray(), "text-only")
            ) ?: CloudGateDecision.Allowed
            if (gate is CloudGateDecision.Allowed) {
                val langName = when (locale) {
                    SupportedTtsLocale.HI_IN -> "Hindi"
                    SupportedTtsLocale.MR_IN -> "Marathi"
                    SupportedTtsLocale.EN_IN -> "English"
                }
                val res = generativeAiRepository.askAssistant(
                    ByteArray(0),
                    "Answer concisely in 1 or 2 sentences in $langName. Question: \"$userQuestion\""
                )
                if (res.isSuccess) {
                    cloudUsageRepository?.recordGeminiSuccess()
                    val text = res.getOrThrow()
                    return@withLock VisualPipelineExecutionResult(
                        spokenText = text,
                        preferredSpeechLocale = resolveSpokenLocaleForAnswer(text, locale),
                        providerSummary = "Gemini Cloud (Text)"
                    )
                }
            }
        }

        val fallbackMsg = when (locale) {
            SupportedTtsLocale.EN_IN -> "Offline Gemma model is not imported yet, so general offline questions require importing Gemma or an internet key."
            SupportedTtsLocale.HI_IN -> "ऑफलाइन जेम्मा मॉडल अभी इम्पोर्ट नहीं हुआ है, इसलिए सामान्य प्रश्नों के लिए जेम्मा इम्पोर्ट या इंटरनेट की आवश्यकता है।"
            SupportedTtsLocale.MR_IN -> "ऑफलाइन जेम्मा मॉडेल अद्याप इम्पोर्ट केलेले नाही, त्यामुळे सामान्य प्रश्नांसाठी जेम्मा इम्पोर्ट किंवा इंटरनेट आवश्यक आहे."
        }
        VisualPipelineExecutionResult(fallbackMsg, locale, "Offline GK unavailable")
    }

    private fun resolveSpokenLocaleForAnswer(
        answerText: String,
        requestedLocale: SupportedTtsLocale
    ): SupportedTtsLocale {
        if (requestedLocale == SupportedTtsLocale.EN_IN) return SupportedTtsLocale.EN_IN
        return if (UnifiedLanguageManager.hasSubstantialDevanagari(answerText)) {
            requestedLocale
        } else {
            // Avoid forcing an ASCII English sentence through a Devanagari voice if the model replied in English.
            SupportedTtsLocale.EN_IN
        }
    }

    private suspend fun captureBestFrameForOcr(): CameraFrame? {
        var best = captureStillForOcrOrError() ?: return null
        var bestQa = ImageQualityAnalyzer.analyzeJpegOrBitmapBytes(best.imageBytes)
        if (bestQa == null || bestQa.sharpnessScore >= 58f) {
            return best
        }
        // Bounded 3-frame burst (2 extra retries max) keeping sharpest candidate for fixed-focus OV3660
        repeat(2) {
            val cand = captureStillForOcrOrError() ?: return@repeat
            val candQa = ImageQualityAnalyzer.analyzeJpegOrBitmapBytes(cand.imageBytes)
            if (candQa != null && (bestQa == null || candQa.sharpnessScore > bestQa!!.sharpnessScore)) {
                best = cand
                bestQa = candQa
                if (candQa.sharpnessScore >= 58f) return best
            }
        }
        return best
    }

    private fun isQuickPresenceOrObstacleQuestion(question: String): Boolean {
        val q = question.lowercase()
        return listOf(
            "any obstacle", "any person", "anyone ahead", "someone ahead", "how many people",
            "is anyone", "obstacles ahead", "सामने कोई", "कोई बाधा", "समोर कोणी", "अडथळा"
        ).any { q.contains(it) }
    }

    private suspend fun captureStillForOcrOrError(): CameraFrame? {
        val res = cameraRepository.captureFrameForProfile(CameraQualityProfile.READING)
        val frame = res.getOrNull() ?: return null
        return if (frame.imageBytes.isEmpty()) null else frame
    }

    private suspend fun captureFreshFrameOrError(
        profile: CameraQualityProfile = CameraQualityProfile.BALANCED
    ): CameraFrame? {
        val res = cameraRepository.captureFrameForProfile(profile)
        val frame = res.getOrNull() ?: return null
        return if (frame.imageBytes.isEmpty()) null else frame
    }

    private fun localizedFallbackNotice(rawEvent: String?, locale: SupportedTtsLocale): String? {
        if (rawEvent.isNullOrBlank()) return null
        return when (locale) {
            SupportedTtsLocale.EN_IN -> "Glasses camera disconnected; using phone camera."
            SupportedTtsLocale.HI_IN -> "चश्मे का कैमरा डिस्कनेक्ट हो गया है, फोन कैमरा उपयोग हो रहा है।"
            SupportedTtsLocale.MR_IN -> "चष्म्याचा कॅमेरा डिस्कनेक्ट झाला आहे, फोन कॅमेरा वापरला जात आहे."
        }
    }

    private fun formatDetections(objects: List<DetectedObject>, locale: SupportedTtsLocale): String {
        if (objects.isEmpty()) {
            return when (locale) {
                SupportedTtsLocale.EN_IN -> "No common objects detected with confidence in this frame."
                SupportedTtsLocale.HI_IN -> "इस तस्वीर में कोई स्पष्ट वस्तु नहीं मिली।"
                SupportedTtsLocale.MR_IN -> "या प्रतिमेमध्ये कोणतीही स्पष्ट वस्तू आढळली नाही."
            }
        }
        val top = objects.take(4)
        return when (locale) {
            SupportedTtsLocale.EN_IN -> {
                val items = top.joinToString(", ") { "${it.label} ${it.zone.englishLabel}" }
                "Detected: $items."
            }
            SupportedTtsLocale.HI_IN -> {
                val items = top.joinToString(", ") {
                    val zoneHi = when (it.zone) {
                        HorizontalZone.LEFT -> "बाईं ओर"
                        HorizontalZone.CENTER -> "सामने बीच में"
                        HorizontalZone.RIGHT -> "दाईं ओर"
                    }
                    "${it.label} $zoneHi"
                }
                "पहचानी गई वस्तुएं: $items."
            }
            SupportedTtsLocale.MR_IN -> {
                val items = top.joinToString(", ") {
                    val zoneMr = when (it.zone) {
                        HorizontalZone.LEFT -> "डाव्या बाजूला"
                        HorizontalZone.CENTER -> "समोर मध्ये"
                        HorizontalZone.RIGHT -> "उजव्या बाजूला"
                    }
                    "${it.label} $zoneMr"
                }
                "आढळलेल्या वस्तू: $items."
            }
        }
    }
}
