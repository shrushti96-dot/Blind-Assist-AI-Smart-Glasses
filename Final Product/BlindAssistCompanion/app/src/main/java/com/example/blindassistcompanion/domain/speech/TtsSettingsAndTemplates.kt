package com.example.blindassistcompanion.domain.speech

enum class SupportedTtsLocale(val tag: String, val displayName: String) {
    EN_IN("en-IN", "English (India)"),
    HI_IN("hi-IN", "Hindi (India)"),
    MR_IN("mr-IN", "Marathi (India)");

    companion object {
        fun fromTag(tag: String?): SupportedTtsLocale {
            return entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) } ?: EN_IN
        }
    }
}

data class LanguageSupportProfile(
    val localeTag: String,
    val languageCode: String,
    val displayName: String,
    val offlineTtsVerified: Boolean,
    val offlineRecognitionStatus: String,
    val onlineRecognitionStatus: String
) {
    val isFullyVerifiedOffline: Boolean
        get() = offlineTtsVerified && offlineRecognitionStatus == "Verified"
}

object ExtensibleLanguageRegistry {
    val supportedProfiles: List<LanguageSupportProfile> = listOf(
        LanguageSupportProfile(
            localeTag = SupportedTtsLocale.EN_IN.tag,
            languageCode = "en",
            displayName = SupportedTtsLocale.EN_IN.displayName,
            offlineTtsVerified = true,
            offlineRecognitionStatus = "Verified",
            onlineRecognitionStatus = "Supported via Sarvam when key configured"
        ),
        LanguageSupportProfile(
            localeTag = SupportedTtsLocale.HI_IN.tag,
            languageCode = "hi",
            displayName = SupportedTtsLocale.HI_IN.displayName,
            offlineTtsVerified = true,
            offlineRecognitionStatus = "Experimental (Whisper Tiny Q5_1)",
            onlineRecognitionStatus = "Supported via Sarvam when key configured"
        ),
        LanguageSupportProfile(
            localeTag = SupportedTtsLocale.MR_IN.tag,
            languageCode = "mr",
            displayName = SupportedTtsLocale.MR_IN.displayName,
            offlineTtsVerified = true,
            offlineRecognitionStatus = "Experimental (Whisper Tiny Q5_1)",
            onlineRecognitionStatus = "Supported via Sarvam when key configured"
        )
    )

    fun resolveBcp47ToTtsLocale(
        languageCodeOrTag: String?,
        fallback: SupportedTtsLocale = SupportedTtsLocale.EN_IN
    ): SupportedTtsLocale {
        val code = languageCodeOrTag?.trim()?.lowercase().orEmpty()
        return when {
            code.startsWith("hi") -> SupportedTtsLocale.HI_IN
            code.startsWith("mr") -> SupportedTtsLocale.MR_IN
            code.startsWith("en") -> SupportedTtsLocale.EN_IN
            else -> fallback
        }
    }
}

data class TtsPreferences(
    val preferredLocale: SupportedTtsLocale = SupportedTtsLocale.EN_IN,
    val autoDetectLanguage: Boolean = true,
    val speechRate: Float = 1.0f,
    val pitch: Float = 1.0f
) {
    fun normalized(): TtsPreferences = copy(
        speechRate = speechRate.coerceIn(MIN_RATE, MAX_RATE),
        pitch = pitch.coerceIn(MIN_PITCH, MAX_PITCH)
    )

    companion object {
        const val MIN_RATE = 0.5f
        const val MAX_RATE = 2.0f
        const val MIN_PITCH = 0.5f
        const val MAX_PITCH = 2.0f
    }
}

data class OfflineVoiceAvailability(
    val localeTag: String,
    val displayName: String,
    val isLanguageSupported: Boolean,
    val hasInstalledOfflineVoice: Boolean,
    val selectedVoiceName: String?,
    val missingReason: String?
)

enum class WarningTemplateKey {
    CAMERA_DISCONNECTED,
    AUDIO_DISCONNECTED,
    OBSTACLE_AHEAD,
    OBSTACLE_LEFT,
    OBSTACLE_RIGHT,
    SOS_ACTIVATED,
    MISSING_OFFLINE_VOICE
}

/**
 * Grounded multilingual assistive warning templates for English (India), Hindi, and Marathi.
 * Directional/status warnings only; never fabricates unmeasured distances.
 */
object WarningTemplates {

    private val templates: Map<WarningTemplateKey, Map<SupportedTtsLocale, String>> = mapOf(
        WarningTemplateKey.CAMERA_DISCONNECTED to mapOf(
            SupportedTtsLocale.EN_IN to "Camera disconnected. Visual guidance is unavailable.",
            SupportedTtsLocale.HI_IN to "कैमरा डिस्कनेक्ट हो गया है। दृश्य सहायता उपलब्ध नहीं है।",
            SupportedTtsLocale.MR_IN to "कॅमेरा डिस्कनेक्ट झाला आहे. दृश्य मार्गदर्शन उपलब्ध नाही."
        ),
        WarningTemplateKey.AUDIO_DISCONNECTED to mapOf(
            SupportedTtsLocale.EN_IN to "Bluetooth audio disconnected. Switching to phone speaker.",
            SupportedTtsLocale.HI_IN to "ब्लूटूथ ऑडियो डिस्कनेक्ट हो गया है। फोन स्पीकर का उपयोग किया जा रहा है।",
            SupportedTtsLocale.MR_IN to "ब्लूटूथ ऑडिओ डिस्कनेक्ट झाला आहे. फोन स्पीकर वापरला जात आहे."
        ),
        WarningTemplateKey.OBSTACLE_AHEAD to mapOf(
            SupportedTtsLocale.EN_IN to "Warning. Obstacle ahead.",
            SupportedTtsLocale.HI_IN to "सावधान। सामने बाधा है।",
            SupportedTtsLocale.MR_IN to "सावधान. पुढे अडथळा आहे."
        ),
        WarningTemplateKey.OBSTACLE_LEFT to mapOf(
            SupportedTtsLocale.EN_IN to "Warning. Obstacle on your left.",
            SupportedTtsLocale.HI_IN to "सावधान। आपके बाईं ओर बाधा है।",
            SupportedTtsLocale.MR_IN to "सावधान. तुमच्या डाव्या बाजूला अडथळा आहे."
        ),
        WarningTemplateKey.OBSTACLE_RIGHT to mapOf(
            SupportedTtsLocale.EN_IN to "Warning. Obstacle on your right.",
            SupportedTtsLocale.HI_IN to "सावधान। आपके दाईं ओर बाधा है।",
            SupportedTtsLocale.MR_IN to "सावधान. तुमच्या उजव्या बाजूला अडथळा आहे."
        ),
        WarningTemplateKey.SOS_ACTIVATED to mapOf(
            SupportedTtsLocale.EN_IN to "Emergency SOS activated.",
            SupportedTtsLocale.HI_IN to "आपातकालीन एसओएस सक्रिय हो गया है।",
            SupportedTtsLocale.MR_IN to "आपत्कालीन एसओएस सुरू झाले आहे."
        ),
        WarningTemplateKey.MISSING_OFFLINE_VOICE to mapOf(
            SupportedTtsLocale.EN_IN to "Offline voice pack is missing for the selected language.",
            SupportedTtsLocale.HI_IN to "चयनित भाषा के लिए ऑफलाइन आवाज पैक उपलब्ध नहीं है।",
            SupportedTtsLocale.MR_IN to "निवडलेल्या भाषेसाठी ऑफलाइन आवाज पॅक उपलब्ध नाही."
        )
    )

    fun get(key: WarningTemplateKey, locale: SupportedTtsLocale): String {
        return templates[key]?.get(locale)
            ?: templates[key]?.get(SupportedTtsLocale.EN_IN)
            ?: ""
    }
}

/**
 * Pure voice selection logic ensuring only installed non-network voices are chosen for offline TTS.
 */
object OfflineVoiceSelector {
    fun selectBestOfflineVoice(
        voices: List<TtsVoiceInfo>,
        targetLocaleTag: String
    ): TtsVoiceInfo? {
        val offlineInstalled = voices.filter { !it.requiresNetwork && it.isInstalled }
        val exact = offlineInstalled.firstOrNull {
            it.localeTag.equals(targetLocaleTag, ignoreCase = true)
        }
        if (exact != null) return exact

        val targetLang = targetLocaleTag.substringBefore('-').lowercase()
        return offlineInstalled.firstOrNull {
            it.localeTag.substringBefore('-').equals(targetLang, ignoreCase = true)
        }
    }

    fun evaluateAvailability(
        voices: List<TtsVoiceInfo>,
        locale: SupportedTtsLocale,
        isLanguageAvailableInEngine: Boolean
    ): OfflineVoiceAvailability {
        val selected = selectBestOfflineVoice(voices, locale.tag)
        val hasOfflineVoice = isLanguageAvailableInEngine && selected != null
        val missingReason = when {
            !isLanguageAvailableInEngine -> "Language ${locale.tag} is missing data or unsupported by the TTS engine."
            selected == null -> "No installed non-network voice found for ${locale.tag}; online fallback is disabled."
            else -> null
        }
        return OfflineVoiceAvailability(
            localeTag = locale.tag,
            displayName = locale.displayName,
            isLanguageSupported = isLanguageAvailableInEngine,
            hasInstalledOfflineVoice = hasOfflineVoice,
            selectedVoiceName = selected?.name,
            missingReason = missingReason
        )
    }
}
