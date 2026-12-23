package com.example.blindassistcompanion.stage5

import com.example.blindassistcompanion.data.vision.OcrReadingOrderFormatter
import com.example.blindassistcompanion.data.vision.RawOcrBlock
import com.example.blindassistcompanion.domain.cloud.CloudQuotaLimits
import com.example.blindassistcompanion.domain.speech.LanguageDetectionResolver
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UnifiedLanguageManager
import com.example.blindassistcompanion.domain.speech.VoiceCommandIntent
import com.example.blindassistcompanion.domain.speech.VoiceCommandRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage52RecoveryTest {

    @Test
    fun voiceRouter_repairsSubscribeMySurroundingsConfusionAndRomanizedQueries() {
        val repaired = VoiceCommandRouter.route("Subscribe my surroundings", SupportedTtsLocale.EN_IN)
        assertTrue(repaired is VoiceCommandIntent.DescribeSurroundings)

        val normalDescribe = VoiceCommandRouter.route("Describe my surroundings", SupportedTtsLocale.EN_IN)
        assertTrue(normalDescribe is VoiceCommandIntent.DescribeSurroundings)

        val romanMarathi = VoiceCommandRouter.route("mazya samor kay aahe", SupportedTtsLocale.EN_IN)
        assertTrue(romanMarathi is VoiceCommandIntent.DescribeSurroundings)

        val romanHindi = VoiceCommandRouter.route("mere samne kya hai", SupportedTtsLocale.EN_IN)
        assertTrue(romanHindi is VoiceCommandIntent.DescribeSurroundings)
    }

    @Test
    fun languageResolver_preservesMarathiAndHindiAcrossRomanizedUtterancesAndOcrText() {
        val (mrLocale, _) = LanguageDetectionResolver.resolveUtteranceLocale(
            transcript = "mazya samor kay aahe",
            providerDetectedLanguage = "en",
            previousLocale = SupportedTtsLocale.EN_IN
        )
        assertEquals(SupportedTtsLocale.MR_IN, mrLocale)

        val (hiLocale, _) = LanguageDetectionResolver.resolveUtteranceLocale(
            transcript = "mere samne kya hai",
            providerDetectedLanguage = "en",
            previousLocale = SupportedTtsLocale.EN_IN
        )
        assertEquals(SupportedTtsLocale.HI_IN, hiLocale)

        // Even when prior conversation was English, Marathi printed OCR must speak using MR_IN
        val docLocale = UnifiedLanguageManager.resolveParagraphLocale(
            text = "तुमच्या समोर काय आहे आणि कृपया हे वाचा",
            conversationLocale = SupportedTtsLocale.EN_IN
        )
        assertEquals(SupportedTtsLocale.MR_IN, docLocale)
    }

    @Test
    fun ocrFormatter_keepsDevanagariBlocksWhenOverlappedByNoisyShortLatinArtifacts() {
        val blocks = listOf(
            RawOcrBlock("1/", 10, 10, 120, 48, fromDevanagariRecognizer = false, blockIndex = 0),
            RawOcrBlock("पुणे", 12, 12, 118, 46, fromDevanagariRecognizer = true, blockIndex = 0)
        )
        val merged = OcrReadingOrderFormatter.mergeAndOrderBlocks(blocks)
        assertTrue(merged.contains("पुणे"))
    }

    @Test
    fun cloudQuotaDefaults_preferFastOnlineVisionWithoutDisablingOfflineFallback() {
        val defaults = CloudQuotaLimits()
        assertTrue(defaults.preferOnlineVisionWhenAvailable)
        assertTrue(defaults.allowCloudGeminiFallback)
    }
}
