package com.example.blindassistcompanion.domain.speech

import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.vision.OcrParagraph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single source of truth for resolved active interaction language across voice,
 * obstacle warnings, OCR status prompts, navigation feedback, and SOS announcements.
 * Explicitly separates conversation language from printed OCR document script language.
 */
@Singleton
class UnifiedLanguageManager @Inject constructor(
    private val ttsPreferencesRepository: TtsPreferencesRepository
) {
    private val _activeInteractionLocale = MutableStateFlow(computeBaselineLocale())
    val activeInteractionLocale: StateFlow<SupportedTtsLocale> = _activeInteractionLocale.asStateFlow()

    private fun computeBaselineLocale(): SupportedTtsLocale {
        val prefs = ttsPreferencesRepository.preferences.value
        return if (prefs.autoDetectLanguage) SupportedTtsLocale.EN_IN else prefs.preferredLocale
    }

    fun resolveInteractionLocale(): SupportedTtsLocale {
        val prefs = ttsPreferencesRepository.preferences.value
        return if (prefs.autoDetectLanguage) {
            _activeInteractionLocale.value
        } else {
            prefs.preferredLocale
        }
    }

    fun beginSessionLocale(): SupportedTtsLocale {
        val baseline = computeBaselineLocale()
        _activeInteractionLocale.value = baseline
        return baseline
    }

    fun updateFromUtterance(locale: SupportedTtsLocale) {
        _activeInteractionLocale.value = locale
    }

    companion object {
        fun countDevanagariLetters(text: String): Int = text.count { ch ->
            ch in '\u0904'..'\u0939' || ch in '\u0958'..'\u0961'
        }

        fun countLatinLetters(text: String): Int = text.count { ch ->
            ch in 'a'..'z' || ch in 'A'..'Z'
        }

        fun hasSubstantialDevanagari(text: String): Boolean {
            val dev = countDevanagariLetters(text)
            if (dev <= 0) return false
            val lat = countLatinLetters(text)
            return when {
                lat == 0 -> dev >= 2
                else -> dev >= 3 && (dev * 2 >= lat)
            }
        }

        private val marathiDocMarkers = listOf(
            "ळ", "ऱ्य", "आहे", "आहेत", "नाही", "माझ्या", "तुमच्या", "आमच्या", "आणि",
            "किंवा", "मध्ये", "साठी", "होते", "असते", "करा", "सांगा", "वाचा", "येथे"
        )
        private val hindiDocMarkers = listOf(
            "है", "हैं", "नहीं", "मेरे", "मेरा", "मेरी", "आपका", "आपके", "और",
            "या", "में", "लिए", "था", "थी", "करें", "करो", "बताओ", "पढ़ो", "यहाँ"
        )

        fun resolveParagraphLocale(
            text: String,
            conversationLocale: SupportedTtsLocale
        ): SupportedTtsLocale {
            if (!hasSubstantialDevanagari(text)) {
                return SupportedTtsLocale.EN_IN
            }
            val mrHits = marathiDocMarkers.count { text.contains(it) }
            val hiHits = hindiDocMarkers.count { text.contains(it) }
            return when {
                mrHits > hiHits && mrHits >= 1 -> SupportedTtsLocale.MR_IN
                hiHits > mrHits && hiHits >= 1 -> SupportedTtsLocale.HI_IN
                conversationLocale == SupportedTtsLocale.MR_IN -> SupportedTtsLocale.MR_IN
                else -> SupportedTtsLocale.HI_IN
            }
        }

        fun resolveDocumentLocale(
            paragraphs: List<OcrParagraph>,
            fullText: String,
            conversationLocale: SupportedTtsLocale
        ): SupportedTtsLocale {
            val source = if (paragraphs.isNotEmpty()) {
                paragraphs.joinToString(" ") { it.text }
            } else {
                fullText
            }
            return resolveParagraphLocale(source, conversationLocale)
        }
    }
}
