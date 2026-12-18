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
    val onlineRecognitionStatus: String,
    val commandRoutingSupported: Boolean = false
) {
    val isFullyVerifiedOffline: Boolean
        get() = offlineTtsVerified && offlineRecognitionStatus == "Verified"
}

/**
 * Extensible registry covering all 23 Sarvam Saaras v4 BCP-47 languages plus offline/routing capability flags.
 * Only marks offline TTS or command routing supported where physically verified.
 */
object ExtensibleLanguageRegistry {
    val supportedProfiles: List<LanguageSupportProfile> = listOf(
        LanguageSupportProfile("en-IN", "en", "English (India)", offlineTtsVerified = true, offlineRecognitionStatus = "Verified (Android On-Device / Whisper fallback)", onlineRecognitionStatus = "Sarvam saaras:v4", commandRoutingSupported = true),
        LanguageSupportProfile("hi-IN", "hi", "Hindi (हिन्दी)", offlineTtsVerified = true, offlineRecognitionStatus = "Experimental (Whisper Tiny Q5_1)", onlineRecognitionStatus = "Sarvam saaras:v4", commandRoutingSupported = true),
        LanguageSupportProfile("mr-IN", "mr", "Marathi (मराठी)", offlineTtsVerified = true, offlineRecognitionStatus = "Experimental (Whisper Tiny Q5_1)", onlineRecognitionStatus = "Sarvam saaras:v4", commandRoutingSupported = true),
        LanguageSupportProfile("bn-IN", "bn", "Bengali", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("ta-IN", "ta", "Tamil", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("te-IN", "te", "Telugu", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("kn-IN", "kn", "Kannada", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("ml-IN", "ml", "Malayalam", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("gu-IN", "gu", "Gujarati", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("pa-IN", "pa", "Punjabi", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("od-IN", "od", "Odia", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("as-IN", "as", "Assamese", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("ur-IN", "ur", "Urdu", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("ne-IN", "ne", "Nepali", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("kok-IN", "kok", "Konkani", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("ks-IN", "ks", "Kashmiri", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("sd-IN", "sd", "Sindhi", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("sa-IN", "sa", "Sanskrit", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("sat-IN", "sat", "Santali", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("mni-IN", "mni", "Manipuri", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("brx-IN", "brx", "Bodo", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("mai-IN", "mai", "Maithili", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4"),
        LanguageSupportProfile("doi-IN", "doi", "Dogri", offlineTtsVerified = false, offlineRecognitionStatus = "Unverified", onlineRecognitionStatus = "Sarvam saaras:v4")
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
    val pitch: Float = 1.0f,
    val sessionInactivityTimeoutSec: Int = DEFAULT_INACTIVITY_TIMEOUT_SEC
) {
    fun normalized(): TtsPreferences = copy(
        speechRate = speechRate.coerceIn(MIN_RATE, MAX_RATE),
        pitch = pitch.coerceIn(MIN_PITCH, MAX_PITCH),
        sessionInactivityTimeoutSec = if (sessionInactivityTimeoutSec >= EXTENDED_INACTIVITY_TIMEOUT_SEC) {
            EXTENDED_INACTIVITY_TIMEOUT_SEC
        } else {
            DEFAULT_INACTIVITY_TIMEOUT_SEC
        }
    )

    companion object {
        const val MIN_RATE = 0.5f
        const val MAX_RATE = 2.0f
        const val MIN_PITCH = 0.5f
        const val MAX_PITCH = 2.0f
        const val DEFAULT_INACTIVITY_TIMEOUT_SEC = 30
        const val EXTENDED_INACTIVITY_TIMEOUT_SEC = 60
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
