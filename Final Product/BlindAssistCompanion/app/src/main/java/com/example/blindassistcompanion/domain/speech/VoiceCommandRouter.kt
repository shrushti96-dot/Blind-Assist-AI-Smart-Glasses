package com.example.blindassistcompanion.domain.speech

sealed interface VoiceCommandIntent {
    data object ActivateAssistant : VoiceCommandIntent
    data object StopListening : VoiceCommandIntent
    data object DescribeSurroundings : VoiceCommandIntent
    data object ReadText : VoiceCommandIntent
    data object CheckDeviceStatus : VoiceCommandIntent
    data object CheckGlasses : VoiceCommandIntent
    data object CheckCamera : VoiceCommandIntent
    data object BatteryStatus : VoiceCommandIntent
    data object RepeatLastResponse : VoiceCommandIntent
    data object StopSpeaking : VoiceCommandIntent
    data class EmergencyHelp(val requiresConfirmation: Boolean = true) : VoiceCommandIntent
    data object CancelEmergency : VoiceCommandIntent
    data object Help : VoiceCommandIntent
    data class ChangePreferredLanguage(val targetLocale: SupportedTtsLocale) : VoiceCommandIntent
    data class FreeformAssistantQuestion(val question: String) : VoiceCommandIntent
    data class UncertainOrBlocked(val rawTranscript: String, val reason: String) : VoiceCommandIntent
}

/**
 * Deterministic voice command router independent of generative AI.
 * Strictly guards emergency intents against ambiguous, negated, or non-Devanagari hallucinated transcripts.
 */
object VoiceCommandRouter {

    private val punctuationRegex = Regex("[.,!?;:\"'।]+")
    private val whitespaceRegex = Regex("\\s+")

    private val emergencyNegations = listOf(
        "cancel", "stop", "no ", "not ", "don't", "dont", "false", "mistake",
        "रद्द", "बंद", "नहीं", "मत", "नको", "चूक"
    )

    fun route(
        transcript: String,
        selectedLocale: SupportedTtsLocale,
        fromOfflineWhisper: Boolean = false
    ): VoiceCommandIntent {
        val trimmed = transcript.trim()
        val validation = SpeechTranscriptValidator.validateForLocale(
            transcript = trimmed,
            locale = selectedLocale,
            requireDevanagariScript = fromOfflineWhisper
        )
        if (validation.isFailure) {
            val err = validation.exceptionOrNull()
            return VoiceCommandIntent.UncertainOrBlocked(
                rawTranscript = trimmed,
                reason = err?.message ?: "Speech recognition was unclear."
            )
        }

        val normalized = normalize(trimmed)

        // 1. Cancel emergency & stop speaking/listening first (highest safety priority)
        if (matchesAny(
                normalized,
                "cancel emergency", "cancel sos", "stop emergency", "false alarm",
                "इमरजेंसी रद्द", "एसओएस रद्द", "मदद रद्द", "आणीबाणी रद्द"
            )
        ) {
            return VoiceCommandIntent.CancelEmergency
        }

        if (matchesAny(
                normalized,
                "stop speaking", "be quiet", "mute", "shut up", "stop talking", "stop audio",
                "बोलना बंद", "चुप", "रुकें", "आवाज बंद", "थांबा", "बोलणे थांबवा"
            )
        ) {
            return VoiceCommandIntent.StopSpeaking
        }

        if (matchesAny(
                normalized,
                "stop listening", "stop assistant", "exit assistant", "close assistant",
                "cancel listening", "cancel mic", "stop mic",
                "सुनना बंद", "असिस्टेंट बंद", "माइक बंद", "ऐकणे थांबवा", "असिस्टंट थांबवा"
            )
        ) {
            return VoiceCommandIntent.StopListening
        }

        // 2. Emergency SOS intent (only if unambiguous and NOT negated)
        val hasEmergencyPhrase = matchesAny(
            normalized,
            "emergency", "sos", "s o s", "help me emergency", "call emergency",
            "आपातकालीन", "इमरजेंसी", "एसओएस", "मदद करो", "बचाओ", "संकट",
            "आणीबाणी", "आपत्कालीन", "मदत करा", "वाचवा"
        )
        if (hasEmergencyPhrase) {
            val isNegated = emergencyNegations.any { normalized.contains(it) }
            if (isNegated) {
                return VoiceCommandIntent.CancelEmergency
            }
            return VoiceCommandIntent.EmergencyHelp(requiresConfirmation = true)
        }

        // 3. Language switching
        if (matchesAny(
                normalized,
                "switch to hindi", "change language to hindi", "hindi language", "speak hindi",
                "हिंदी भाषा", "हिन्दी भाषा", "हिंदी में बात", "हिंदी सुरू करा"
            )
        ) {
            return VoiceCommandIntent.ChangePreferredLanguage(SupportedTtsLocale.HI_IN)
        }
        if (matchesAny(
                normalized,
                "switch to marathi", "change language to marathi", "marathi language", "speak marathi",
                "मराठी भाषा", "मराठी में बात", "मराठी सुरू करा"
            )
        ) {
            return VoiceCommandIntent.ChangePreferredLanguage(SupportedTtsLocale.MR_IN)
        }
        if (matchesAny(
                normalized,
                "switch to english", "change language to english", "english language", "speak english",
                "अंग्रेजी भाषा", "इंग्लिश भाषा", "इंग्रजी भाषा"
            )
        ) {
            return VoiceCommandIntent.ChangePreferredLanguage(SupportedTtsLocale.EN_IN)
        }

        // 4. Assistive feature commands
        if (matchesAny(
                normalized,
                "repeat that", "repeat last response", "repeat", "say again", "say that again", "pardon",
                "दोहराएं", "फिर से बोलो", "पुन्हा सांगा", "परत सांगा"
            )
        ) {
            return VoiceCommandIntent.RepeatLastResponse
        }

        if (matchesAny(
                normalized,
                "describe surroundings", "describe scene", "what is around me", "around me",
                "what's in front of me", "what is in front of me",
                "आसपास क्या है", "मेरे सामने क्या है", "सामने क्या है",
                "माझ्यासमोर काय आहे", "समोर काय आहे", "आजूबाजूला काय आहे"
            )
        ) {
            return VoiceCommandIntent.DescribeSurroundings
        }

        if (matchesAny(
                normalized,
                "read text", "read this", "scan text", "ocr", "what does it say",
                "टेक्स्ट पढ़ो", "यह पढ़ो", "लिखा हुआ पढ़ो", "मजकूर वाचा", "हे वाचा"
            )
        ) {
            return VoiceCommandIntent.ReadText
        }

        if (matchesAny(
                normalized,
                "battery status", "battery level", "check battery", "battery",
                "बैटरी स्टेटस", "बैटरी कितनी है", "बॅटरी स्थिती", "बॅटरी"
            )
        ) {
            return VoiceCommandIntent.BatteryStatus
        }

        if (matchesAny(
                normalized,
                "check glasses", "glasses status", "are glasses connected", "bluetooth glasses",
                "चश्मा चेक", "चश्मा स्टेटस", "चष्मा स्थिती"
            )
        ) {
            return VoiceCommandIntent.CheckGlasses
        }

        if (matchesAny(
                normalized,
                "check camera", "camera status", "is camera connected",
                "कैमरा चेक", "कैमरा स्टेटस", "कॅमेरा स्थिती"
            )
        ) {
            return VoiceCommandIntent.CheckCamera
        }

        if (matchesAny(
                normalized,
                "device status", "connection status", "check status",
                "डिवाइस स्टेटस", "उपकरण स्थिती"
            )
        ) {
            return VoiceCommandIntent.CheckDeviceStatus
        }

        if (matchesAny(
                normalized,
                "hey neuro", "hi neuro", "activate assistant", "start assistant", "hey neuroedge", "neuroedge",
                "असिस्टेंट चालू करो", "असिस्टेंट शुरू", "असिस्टंट सुरू कर", "असिस्टंट सुरू"
            )
        ) {
            return VoiceCommandIntent.ActivateAssistant
        }

        if (matchesAny(
                normalized,
                "what can you do", "help", "commands", "available commands", "help commands",
                "voice commands", "सहायता", "मदत", "मदद विकल्प", "कमांड बताओ", "आवाज कमांड", "मदत पर्याय"
            )
        ) {
            return VoiceCommandIntent.Help
        }

        return VoiceCommandIntent.FreeformAssistantQuestion(trimmed)
    }

    private fun normalize(text: String): String {
        return text.lowercase()
            .replace(punctuationRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
    }

    private fun matchesAny(normalized: String, vararg patterns: String): Boolean {
        return patterns.any { p ->
            normalized == p ||
                normalized.startsWith("$p ") ||
                normalized.endsWith(" $p") ||
                normalized.contains(" $p ")
        }
    }
}
