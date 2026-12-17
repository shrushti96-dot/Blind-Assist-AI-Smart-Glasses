package com.example.blindassistcompanion.vision

import com.example.blindassistcompanion.data.camera.CameraFrameFreshnessGuard
import com.example.blindassistcompanion.data.vision.LetterboxTransform
import com.example.blindassistcompanion.data.vision.ObjectDetectionPostProcessor
import com.example.blindassistcompanion.data.vision.OcrReadingOrderFormatter
import com.example.blindassistcompanion.data.vision.RawOcrBlock
import com.example.blindassistcompanion.domain.model.CameraFrame
import com.example.blindassistcompanion.domain.model.CameraSourceType
import com.example.blindassistcompanion.domain.speech.ExtensibleLanguageRegistry
import com.example.blindassistcompanion.domain.speech.LanguageDetectionResolver
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.vision.HorizontalZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage3VisionAndSpeechTest {

    @Test
    fun languageDetectionResolver_doesNotLockAsciiEnglishToHindiWithoutHighConfidence() {
        // Reproduces Stage 2I bug where uncalibrated Whisper "hi" tag with ASCII English text forced Hindi
        val (resolved, _) = LanguageDetectionResolver.resolveUtteranceLocale(
            transcript = "What can you do?",
            providerDetectedLanguage = "hi",
            previousLocale = SupportedTtsLocale.HI_IN,
            providerConfidence = null
        )
        assertEquals(SupportedTtsLocale.EN_IN, resolved)

        // When Sarvam explicitly reports high-confidence probability for transliterated Hindi, respect it
        val (sarvamHi, _) = LanguageDetectionResolver.resolveUtteranceLocale(
            transcript = "mere samne kya hai",
            providerDetectedLanguage = "hi-IN",
            previousLocale = SupportedTtsLocale.EN_IN,
            providerConfidence = 0.88f
        )
        assertEquals(SupportedTtsLocale.HI_IN, sarvamHi)

        // Extensible registry lists all 23 Sarvam languages with honest offline verification flags
        assertEquals(23, ExtensibleLanguageRegistry.supportedProfiles.size)
        val tamil = ExtensibleLanguageRegistry.supportedProfiles.first { it.localeTag == "ta-IN" }
        assertFalse(tamil.offlineTtsVerified)
        assertFalse(tamil.commandRoutingSupported)
    }

    @Test
    fun cameraFrameFreshnessGuard_rejectsStaleAndPreRequestFrames() {
        val stale = CameraFrame(
            imageBytes = byteArrayOf(1),
            width = 640,
            height = 480,
            capturedAtEpochMs = 1000L,
            receivedAtEpochMs = 1000L,
            sourceType = CameraSourceType.PHONE_CAMERAX,
            isTestSample = false
        )
        assertFalse(CameraFrameFreshnessGuard.isFresh(stale, requestEpochMs = 2000L, nowEpochMs = 3000L))
        assertFalse(CameraFrameFreshnessGuard.isFresh(stale, requestEpochMs = 1050L, nowEpochMs = 3000L))

        val fresh = stale.copy(capturedAtEpochMs = 2050L, receivedAtEpochMs = 2060L)
        assertTrue(CameraFrameFreshnessGuard.isFresh(fresh, requestEpochMs = 2000L, nowEpochMs = 2200L))
    }

    @Test
    fun objectDetectionPostProcessor_parsesSsdAndYoloWithNmsAndZones() {
        val labels = listOf("person", "chair", "bottle")
        val ssd = ObjectDetectionPostProcessor.parseSsdDetections(
            locations = floatArrayOf(
                0.1f, 0.05f, 0.8f, 0.30f, // centerX=0.175 -> LEFT
                0.2f, 0.40f, 0.9f, 0.60f, // centerX=0.50 -> CENTER
                0.1f, 0.75f, 0.7f, 0.95f  // centerX=0.85 -> RIGHT
            ),
            classes = floatArrayOf(0f, 1f, 2f),
            scores = floatArrayOf(0.85f, 0.75f, 0.30f), // 0.30 filtered below 0.40
            count = 3,
            labels = labels
        )
        assertEquals(2, ssd.size)
        assertEquals("person", ssd[0].label)
        assertEquals(HorizontalZone.LEFT, ssd[0].zone)
        assertEquals("chair", ssd[1].label)
        assertEquals(HorizontalZone.CENTER, ssd[1].zone)

        // Test YOLOv8 channelsFirst [1, 6, 2] with duplicate overlapping box filtered by NMS
        val letterbox = LetterboxTransform.compute(640, 480, 640)
        // channels = 6 (cx, cy, w, h, class0, class1), anchors = 2
        val yoloOut = floatArrayOf(
            520f, 522f, // cx (both near right side of 640)
            320f, 322f, // cy
            100f, 102f, // w
            120f, 118f, // h
            0.91f, 0.82f, // person
            0.05f, 0.04f  // chair
        )
        val yolo = ObjectDetectionPostProcessor.parseYoloDetections(
            output = yoloOut,
            numChannels = 6,
            numAnchors = 2,
            channelsFirst = true,
            labels = labels,
            letterbox = letterbox
        )
        assertEquals(1, yolo.size)
        assertEquals("person", yolo[0].label)
        assertEquals(HorizontalZone.RIGHT, yolo[0].zone)
    }

    @Test
    fun ocrReadingOrderFormatter_preservesVerbatimNumbersAndDevanagariAndReadingOrder() {
        val blocks = listOf(
            // Lower row right
            RawOcrBlock("Rupees 250", left = 300, top = 200, right = 500, bottom = 240, fromDevanagariRecognizer = false),
            // Duplicate Latin gibberish overlapping Devanagari header
            RawOcrBlock("??? ??", left = 20, top = 20, right = 250, bottom = 65, fromDevanagariRecognizer = false),
            // True Devanagari header
            RawOcrBlock("मुख्य प्रवेश द्वार", left = 22, top = 22, right = 248, bottom = 62, fromDevanagariRecognizer = true),
            // Lower row left
            RawOcrBlock("Platform 4", left = 20, top = 198, right = 180, bottom = 238, fromDevanagariRecognizer = false)
        )
        val formatted = OcrReadingOrderFormatter.mergeAndOrderBlocks(blocks)
        val lines = formatted.lines()
        assertEquals(3, lines.size)
        assertEquals("मुख्य प्रवेश द्वार", lines[0])
        assertEquals("Platform 4", lines[1])
        assertEquals("Rupees 250", lines[2])
    }
}
