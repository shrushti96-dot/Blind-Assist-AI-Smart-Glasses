package com.example.blindassistcompanion.domain.speech

enum class VoiceActionId {
    ACTIVATE_ASSISTANT,
    STOP_ASSISTANT,
    HELP,
    DESCRIBE_SCENE,
    DETECT_OBJECTS,
    ENABLE_OBSTACLE_ALERTS,
    DISABLE_OBSTACLE_ALERTS,
    READ_TEXT,
    IDENTIFY_COLOR,
    RECOGNIZE_PERSON,
    NAVIGATE_HOME,
    NAVIGATE_TO_DESTINATION,
    ASK_NAVIGATION_DESTINATION,
    CURRENT_LOCATION,
    DEVICE_STATUS,
    CHECK_GLASSES,
    CHECK_CAMERA,
    BATTERY_STATUS,
    EMERGENCY_HELP,
    CONFIRM_EMERGENCY,
    CANCEL_EMERGENCY,
    REPEAT_RESPONSE,
    PAUSE_READING,
    CONTINUE_READING,
    REPEAT_READING,
    STOP_AUDIO,
    OPEN_SETTINGS,
    SWITCH_LANGUAGE,
    LIVE_KNOWLEDGE_QUESTION,
    FREEFORM_QUESTION,
    UNCERTAIN
}

data class VoiceActionDescriptor(
    val actionId: VoiceActionId,
    val isDeterministicOfflineControl: Boolean,
    val requiresConfirmation: Boolean,
    val availabilityNote: String
)

object VoiceActionRegistry {
    val entries: Map<VoiceActionId, VoiceActionDescriptor> = mapOf(
        VoiceActionId.ACTIVATE_ASSISTANT to VoiceActionDescriptor(VoiceActionId.ACTIVATE_ASSISTANT, true, false, "Operational"),
        VoiceActionId.STOP_ASSISTANT to VoiceActionDescriptor(VoiceActionId.STOP_ASSISTANT, true, false, "Operational"),
        VoiceActionId.HELP to VoiceActionDescriptor(VoiceActionId.HELP, true, false, "Operational"),
        VoiceActionId.DESCRIBE_SCENE to VoiceActionDescriptor(VoiceActionId.DESCRIBE_SCENE, false, false, "Requires connected camera; offline visual AI pending"),
        VoiceActionId.DETECT_OBJECTS to VoiceActionDescriptor(VoiceActionId.DETECT_OBJECTS, false, false, "Pending YOLO camera integration"),
        VoiceActionId.ENABLE_OBSTACLE_ALERTS to VoiceActionDescriptor(VoiceActionId.ENABLE_OBSTACLE_ALERTS, false, false, "Pending YOLO obstacle detector integration"),
        VoiceActionId.DISABLE_OBSTACLE_ALERTS to VoiceActionDescriptor(VoiceActionId.DISABLE_OBSTACLE_ALERTS, true, false, "Operational status control"),
        VoiceActionId.READ_TEXT to VoiceActionDescriptor(VoiceActionId.READ_TEXT, false, false, "Pending offline OCR integration"),
        VoiceActionId.IDENTIFY_COLOR to VoiceActionDescriptor(VoiceActionId.IDENTIFY_COLOR, false, false, "Pending color analyzer + camera integration"),
        VoiceActionId.RECOGNIZE_PERSON to VoiceActionDescriptor(VoiceActionId.RECOGNIZE_PERSON, false, false, "Pending MobileFaceNet + camera integration"),
        VoiceActionId.NAVIGATE_HOME to VoiceActionDescriptor(VoiceActionId.NAVIGATE_HOME, true, false, "Google Maps walking intent with saved Home"),
        VoiceActionId.NAVIGATE_TO_DESTINATION to VoiceActionDescriptor(VoiceActionId.NAVIGATE_TO_DESTINATION, true, false, "Google Maps walking intent to any dynamic or saved destination"),
        VoiceActionId.ASK_NAVIGATION_DESTINATION to VoiceActionDescriptor(VoiceActionId.ASK_NAVIGATION_DESTINATION, true, false, "Spoken clarification for navigation target"),
        VoiceActionId.CURRENT_LOCATION to VoiceActionDescriptor(VoiceActionId.CURRENT_LOCATION, true, false, "Android location availability"),
        VoiceActionId.DEVICE_STATUS to VoiceActionDescriptor(VoiceActionId.DEVICE_STATUS, true, false, "Operational"),
        VoiceActionId.CHECK_GLASSES to VoiceActionDescriptor(VoiceActionId.CHECK_GLASSES, true, false, "Operational"),
        VoiceActionId.CHECK_CAMERA to VoiceActionDescriptor(VoiceActionId.CHECK_CAMERA, true, false, "Operational"),
        VoiceActionId.BATTERY_STATUS to VoiceActionDescriptor(VoiceActionId.BATTERY_STATUS, true, false, "Honest unavailable telemetry"),
        VoiceActionId.EMERGENCY_HELP to VoiceActionDescriptor(VoiceActionId.EMERGENCY_HELP, true, true, "Operational with countdown/confirmation"),
        VoiceActionId.CONFIRM_EMERGENCY to VoiceActionDescriptor(VoiceActionId.CONFIRM_EMERGENCY, true, false, "Operational only when SOS confirmation is pending"),
        VoiceActionId.CANCEL_EMERGENCY to VoiceActionDescriptor(VoiceActionId.CANCEL_EMERGENCY, true, false, "Operational"),
        VoiceActionId.REPEAT_RESPONSE to VoiceActionDescriptor(VoiceActionId.REPEAT_RESPONSE, true, false, "Operational"),
        VoiceActionId.PAUSE_READING to VoiceActionDescriptor(VoiceActionId.PAUSE_READING, true, false, "Operational"),
        VoiceActionId.CONTINUE_READING to VoiceActionDescriptor(VoiceActionId.CONTINUE_READING, true, false, "Operational"),
        VoiceActionId.REPEAT_READING to VoiceActionDescriptor(VoiceActionId.REPEAT_READING, true, false, "Operational"),
        VoiceActionId.STOP_AUDIO to VoiceActionDescriptor(VoiceActionId.STOP_AUDIO, true, false, "Operational"),
        VoiceActionId.OPEN_SETTINGS to VoiceActionDescriptor(VoiceActionId.OPEN_SETTINGS, true, false, "Operational"),
        VoiceActionId.SWITCH_LANGUAGE to VoiceActionDescriptor(VoiceActionId.SWITCH_LANGUAGE, true, false, "Operational"),
        VoiceActionId.LIVE_KNOWLEDGE_QUESTION to VoiceActionDescriptor(VoiceActionId.LIVE_KNOWLEDGE_QUESTION, false, false, "Requires internet connection; never guesses offline"),
        VoiceActionId.FREEFORM_QUESTION to VoiceActionDescriptor(VoiceActionId.FREEFORM_QUESTION, false, false, "Honest camera/AI boundary"),
        VoiceActionId.UNCERTAIN to VoiceActionDescriptor(VoiceActionId.UNCERTAIN, true, false, "Operational retry recovery")
    )
}

sealed interface VoiceCommandIntent {
    val actionId: VoiceActionId

    data object ActivateAssistant : VoiceCommandIntent { override val actionId = VoiceActionId.ACTIVATE_ASSISTANT }
    data object StopListening : VoiceCommandIntent { override val actionId = VoiceActionId.STOP_ASSISTANT }
    data object DescribeSurroundings : VoiceCommandIntent { override val actionId = VoiceActionId.DESCRIBE_SCENE }
    data object DetectObjects : VoiceCommandIntent { override val actionId = VoiceActionId.DETECT_OBJECTS }
    data object EnableObstacleAlerts : VoiceCommandIntent { override val actionId = VoiceActionId.ENABLE_OBSTACLE_ALERTS }
    data object DisableObstacleAlerts : VoiceCommandIntent { override val actionId = VoiceActionId.DISABLE_OBSTACLE_ALERTS }
    data object ReadText : VoiceCommandIntent { override val actionId = VoiceActionId.READ_TEXT }
    data object IdentifyColor : VoiceCommandIntent { override val actionId = VoiceActionId.IDENTIFY_COLOR }
    data object RecognizePerson : VoiceCommandIntent { override val actionId = VoiceActionId.RECOGNIZE_PERSON }
    data object NavigateHome : VoiceCommandIntent { override val actionId = VoiceActionId.NAVIGATE_HOME }
    data class NavigateToDestination(val destinationQuery: String) : VoiceCommandIntent { override val actionId = VoiceActionId.NAVIGATE_TO_DESTINATION }
    data object AskNavigationDestination : VoiceCommandIntent { override val actionId = VoiceActionId.ASK_NAVIGATION_DESTINATION }
    data object CurrentLocation : VoiceCommandIntent { override val actionId = VoiceActionId.CURRENT_LOCATION }
    data object CheckDeviceStatus : VoiceCommandIntent { override val actionId = VoiceActionId.DEVICE_STATUS }
    data object CheckGlasses : VoiceCommandIntent { override val actionId = VoiceActionId.CHECK_GLASSES }
    data object CheckCamera : VoiceCommandIntent { override val actionId = VoiceActionId.CHECK_CAMERA }
    data object BatteryStatus : VoiceCommandIntent { override val actionId = VoiceActionId.BATTERY_STATUS }
    data object RepeatLastResponse : VoiceCommandIntent { override val actionId = VoiceActionId.REPEAT_RESPONSE }
    data object PauseReading : VoiceCommandIntent { override val actionId = VoiceActionId.PAUSE_READING }
    data object ContinueReading : VoiceCommandIntent { override val actionId = VoiceActionId.CONTINUE_READING }
    data object RepeatReading : VoiceCommandIntent { override val actionId = VoiceActionId.REPEAT_READING }
    data object StopSpeaking : VoiceCommandIntent { override val actionId = VoiceActionId.STOP_AUDIO }
    data object OpenSettings : VoiceCommandIntent { override val actionId = VoiceActionId.OPEN_SETTINGS }
    data class EmergencyHelp(val requiresConfirmation: Boolean = true) : VoiceCommandIntent { override val actionId = VoiceActionId.EMERGENCY_HELP }
    data object ConfirmEmergency : VoiceCommandIntent { override val actionId = VoiceActionId.CONFIRM_EMERGENCY }
    data object CancelEmergency : VoiceCommandIntent { override val actionId = VoiceActionId.CANCEL_EMERGENCY }
    data object Help : VoiceCommandIntent { override val actionId = VoiceActionId.HELP }
    data class ChangePreferredLanguage(val targetLocale: SupportedTtsLocale) : VoiceCommandIntent { override val actionId = VoiceActionId.SWITCH_LANGUAGE }
    data class LiveKnowledgeQuestion(val question: String) : VoiceCommandIntent { override val actionId = VoiceActionId.LIVE_KNOWLEDGE_QUESTION }
    data class FreeformAssistantQuestion(val question: String) : VoiceCommandIntent { override val actionId = VoiceActionId.FREEFORM_QUESTION }
    data class UncertainOrBlocked(val rawTranscript: String, val reason: String) : VoiceCommandIntent { override val actionId = VoiceActionId.UNCERTAIN }
}

/**
 * Deterministic voice command router independent of generative AI.
 * Supports English, Hindi, Marathi, and common code-mixed phrasings without relying on exact sentence matches.
 */
object VoiceCommandRouter {

    private val punctuationRegex = Regex("[.,!?;:\"'।]+")
    private val whitespaceRegex = Regex("\\s+")

    private val emergencyNegations = listOf(
        "cancel", "stop", "no ", "not ", "don't", "dont", "false", "mistake",
        "रद्द", "बंद", "नहीं", "मत", "नको", "चूक", "nahi", "band"
    )

    fun route(
        transcript: String,
        selectedLocale: SupportedTtsLocale,
        fromOfflineWhisper: Boolean = false,
        enforceStrictDevanagari: Boolean = fromOfflineWhisper,
        pendingEmergencyConfirmation: Boolean = false
    ): VoiceCommandIntent {
        val trimmed = transcript.trim()
        val validation = SpeechTranscriptValidator.validateForLocale(
            transcript = trimmed,
            locale = selectedLocale,
            requireDevanagariScript = enforceStrictDevanagari
        )
        if (validation.isFailure) {
            val err = validation.exceptionOrNull()
            return VoiceCommandIntent.UncertainOrBlocked(
                rawTranscript = trimmed,
                reason = err?.message ?: "Speech recognition was unclear."
            )
        }

        val rawNormalized = normalizeAsrConfusions(normalize(trimmed))
        val normalized = unwrapInterruptionLead(rawNormalized)
        val unwrappedQuestion = unwrapTrimmedQuestion(trimmed, rawNormalized, normalized)

        // 1. Cancel emergency & stop speaking/listening first (highest safety priority)
        if (matchesAny(
                normalized,
                "cancel emergency", "cancel sos", "stop emergency", "false alarm",
                "इमरजेंसी रद्द", "एसओएस रद्द", "मदद रद्द", "आणीबाणी रद्द"
            ) || (pendingEmergencyConfirmation && matchesAny(normalized, "cancel", "no", "stop", "नहीं", "रद्द", "नको"))
        ) {
            return VoiceCommandIntent.CancelEmergency
        }

        if (pendingEmergencyConfirmation && matchesAny(
                normalized,
                "confirm emergency", "confirm sos", "yes send", "yes confirm", "send sos",
                "हाँ भेजो", "पुष्टि करो", "एसओएस भेजो", "होय पाठवा", "confirm"
            )
        ) {
            return VoiceCommandIntent.ConfirmEmergency
        }

        if (matchesAny(
                normalized,
                "pause reading", "pause reader", "पढ़ना रोको", "वाचन थांबवा"
            )
        ) {
            return VoiceCommandIntent.PauseReading
        }
        if (matchesAny(
                normalized,
                "continue reading", "resume reading", "keep reading", "आगे पढ़ो", "पढ़ना जारी रखो", "पुढे वाचा"
            )
        ) {
            return VoiceCommandIntent.ContinueReading
        }
        if (matchesAny(
                normalized,
                "repeat reading", "read again", "read it again", "फिर से पढ़ो", "पुन्हा वाचा"
            )
        ) {
            return VoiceCommandIntent.RepeatReading
        }

        if (matchesAny(
                normalized,
                "stop listening", "stop assistant", "exit assistant", "close assistant",
                "cancel listening", "cancel mic", "stop mic", "goodbye", "bye neuro", "cancel",
                "सुनना बंद", "असिस्टेंट बंद", "माइक बंद", "ऐकणे थांबवा", "असिस्टंट थांबवा"
            )
        ) {
            return VoiceCommandIntent.StopListening
        }

        if (normalized == "stop" || normalized == "रुको" || normalized == "थांब" || matchesAny(
                normalized,
                "stop speaking", "stop reading", "be quiet", "mute", "shut up", "stop talking", "stop audio",
                "बोलना बंद", "पढ़ना बंद", "चुप", "रुकें", "आवाज बंद", "थांबा", "बोलणे थांबवा", "वाचणे थांबवा", "awaz band"
            )
        ) {
            return VoiceCommandIntent.StopSpeaking
        }

        // 2. Emergency SOS intent (only if unambiguous actionable distress and NOT negated or informational)
        val hasEmergencyPhrase = !isInformationalEmergencyQuery(normalized) && matchesAny(
            normalized,
            "emergency", "sos", "s o s", "help me emergency", "call emergency",
            "contact sos", "contact sos urgently", "sos now", "emergency help me",
            "call my emergency contact", "please call my family i need help", "call my family",
            "i need help", "contact emergency", "contact emergency sos", "call help my family", "help my family",
            "आपातकालीन", "इमरजेंसी", "इमरजेंसी संपर्क को फोन करो", "एसओएस",
            "मदद करो", "मुझे तुरंत मदद चाहिए", "तुरंत मदद", "मेरे घरवालों को फोन करो", "घरवालों को फोन करो", "घर वालों को फोन करो",
            "बचाओ", "संकट", "परिवार को मदद",
            "आणीबाणी", "आपत्कालीन", "आपत्कालीन संपर्काला फोन करा",
            "मला तातडीने मदत हवी आहे", "तातडीने मदत हवी", "मदत हवी आहे", "मदत करा", "वाचवा",
            "माझ्या घरच्यांना लगेच फोन करा", "घरच्यांना लगेच फोन करा", "घरच्यांना फोन करा"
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
                "हिंदी भाषा", "हिन्दी भाषा", "हिंदी में बात", "हिंदी सुरू करा", "hindi me"
            )
        ) {
            return VoiceCommandIntent.ChangePreferredLanguage(SupportedTtsLocale.HI_IN)
        }
        if (matchesAny(
                normalized,
                "switch to marathi", "change language to marathi", "marathi language", "speak marathi",
                "मराठी भाषा", "मराठी में बात", "मराठी सुरू करा", "marathi madhe"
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

        // 4. Repeat & Settings
        if (matchesAny(
                normalized,
                "repeat that", "repeat last response", "repeat", "say again", "say that again", "pardon",
                "दोहराएं", "फिर से बताओ", "फिर से बोलो", "पुन्हा सांग", "पुन्हा सांगा", "परत सांग", "परत सांगा"
            )
        ) {
            return VoiceCommandIntent.RepeatLastResponse
        }

        if (matchesAny(
                normalized,
                "open settings", "go to settings", "settings", "preferences",
                "companion controls", "open controls", "open menu", "more options",
                "सेटिंग्स खोलो", "सेटिंग्ज उघडा", "सेटिंग्स", "सेटिंग्ज"
            )
        ) {
            return VoiceCommandIntent.OpenSettings
        }

        // 5. Navigation & Location
        if (matchesAny(
                normalized,
                "navigate home", "take me home", "go home", "directions home", "route home", "walk home",
                "घर चलो", "घर जाना है", "घर नेविगेट", "घरी जायचे", "घरी चला", "ghar jana", "ghari jayche"
            )
        ) {
            return VoiceCommandIntent.NavigateHome
        }

        extractNavigationDestination(normalized)?.let { dest ->
            return if (dest == "__AMBIGUOUS__") {
                VoiceCommandIntent.AskNavigationDestination
            } else {
                VoiceCommandIntent.NavigateToDestination(dest)
            }
        }

        if (matchesAny(
                normalized,
                "current location", "where am i", "my location", "what is my location",
                "मैं कहाँ हूँ", "मेरी लोकेशन", "लोकेशन बताओ", "मी कुठे आहे", "माझे ठिकाण"
            )
        ) {
            return VoiceCommandIntent.CurrentLocation
        }

        // 6. Camera / Vision / Safety intents (including code-mixed keyword combinations)
        if (containsStemGroup(normalized, listOf("disable", "turn off", "stop", "बंद"), listOf("obstacle", "बाधा", "अडथळा"))) {
            return VoiceCommandIntent.DisableObstacleAlerts
        }

        if (containsStemGroup(normalized, listOf("enable", "start", "turn on", "activate", "चालू", "सुरू"), listOf("obstacle", "बाधा", "अडथळा")) ||
            matchesAny(normalized, "obstacle alerts", "obstacle detection", "बाधा चेतावनी", "अडथळा सूचना")
        ) {
            return VoiceCommandIntent.EnableObstacleAlerts
        }

        if (matchesAny(
                normalized,
                "detect objects", "identify objects", "scan objects", "what objects",
                "is anyone there", "is someone there", "anyone in front", "anyone ahead",
                "how many people", "count people", "any obstacles",
                "वस्तु पहचानो", "चीजें बताओ", "वस्तू ओळखा", "object detect",
                "कोई है क्या", "सामने कोई है", "समोर कोणी आहे का"
            )
        ) {
            return VoiceCommandIntent.DetectObjects
        }

        // Route garment, pattern, and object-specific color questions to rich visual analysis
        // rather than raw center-pixel RGB averaging.
        val mentionsClothingOrPattern = matchesAny(
            normalized,
            "shirt", "tshirt", "t-shirt", "kurta", "kurti", "dress", "top", "jacket",
            "pant", "pants", "trouser", "jeans", "saree", "scarf", "cap", "hat", "bag",
            "shoes", "outfit", "clothes", "clothing", "pattern", "design", "stripes", "checked", "floral",
            "शर्ट", "कुर्ता", "कपड़े", "कपडे", "ड्रेस", "पैटर्न", "डिजाइन"
        )
        if (mentionsClothingOrPattern) {
            return VoiceCommandIntent.DescribeSurroundings
        }

        if (matchesAny(
                normalized,
                "identify color", "identify colour", "what color", "what colour", "which color", "which colour",
                "रंग बताओ", "कौन सा रंग", "रंग कोणता", "रंग सांगा", "color kya"
            )
        ) {
            return VoiceCommandIntent.IdentifyColor
        }

        if (matchesAny(
                normalized,
                "recognize person", "identify person", "who is this", "who is there", "who is in front",
                "व्यक्ति पहचानो", "सामने कौन है", "हा कोण आहे", "कोण आहे", "kaun hai"
            )
        ) {
            return VoiceCommandIntent.RecognizePerson
        }

        if (matchesAny(
                normalized,
                "describe my surroundings", "describe the surroundings", "describe surroundings",
                "describe scene", "describe room", "room layout", "describe what you see",
                "what is around me", "around me", "tell me what is around me", "tell me what you see",
                "what do you see", "what is ahead", "what is ahead of me", "whats ahead", "what's ahead",
                "what's in front of me", "what is in front of me", "what there front me", "front me",
                "see in front", "look around",
                "आसपास क्या है", "मेरे सामने क्या है", "सामने क्या है", "मेरे सामने क्या",
                "आसपास देखो", "क्या दिख रहा है",
                "माझ्यासमोर काय आहे", "माझ्या समोर काय आहे", "माझ्या समोर काय आहे बघ",
                "समोर काय आहे", "समोर काय आहे बघ", "आजूबाजूला काय आहे", "काय दिसते",
                "samne kya hai", "mere samne kya hai", "aaspas kya hai",
                "mazya samor kay aahe", "majhya samor kay aahe", "samor kay aahe", "aajubajula kay"
            )
        ) {
            return VoiceCommandIntent.DescribeSurroundings
        }

        if (matchesAny(
                normalized,
                "read text", "read this", "scan text", "ocr", "what does it say", "read what is written",
                "read the text", "read the page", "read sign", "read board",
                "टेक्स्ट पढ़ो", "यह पढ़ो", "लिखा हुआ पढ़ो", "क्या लिखा है", "पढ़ के बताओ",
                "मजकूर वाचा", "हे वाचा", "काय लिहिले आहे", "वाचून दाखवा",
                "ye padho", "kya likha hai", "he vacha", "kay lihile", "vachun dakhav"
            ) || containsStemGroup(
                normalized,
                listOf("read", "scan", "पढ़", "पढ़ो", "वाच", "वाचा", "padh", "vach"),
                listOf(
                    "text", "flex", "board", "sign", "signboard", "label", "paragraph",
                    "document", "page", "paper", "card", "letter", "menu", "notice", "written",
                    "this", "that", "it",
                    "टेक्स्ट", "बोर्ड", "फ्लेक्स", "लिखा", "मजकूर", "फलक", "पाटी", "कागद"
                )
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

        if (containsStemGroup(
                normalized,
                listOf("glasses", "headset", "चश्मे", "चश्मा", "चष्मा", "चष्म्या", "chashme", "chashma"),
                listOf("status", "connected", "check", "स्थिति", "हाल", "स्थिती", "कनेक्ट", "sthiti", "condition")
            ) || matchesAny(normalized, "check glasses", "glasses status", "bluetooth glasses")
        ) {
            return VoiceCommandIntent.CheckGlasses
        }

        if (containsStemGroup(
                normalized,
                listOf("camera", "कैमरा", "कैमरे", "कॅमेरा", "कॅमेऱ्या"),
                listOf("status", "connected", "check", "स्थिति", "स्थिती", "कनेक्ट", "sthiti")
            ) || matchesAny(normalized, "check camera", "camera status")
        ) {
            return VoiceCommandIntent.CheckCamera
        }

        if (matchesAny(
                normalized,
                "device status", "connection status", "check status",
                "डिवाइस स्टेटस", "डिवाइस स्थिति", "उपकरण स्थिती"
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

        if (isLiveKnowledgeQuery(normalized)) {
            return VoiceCommandIntent.LiveKnowledgeQuestion(unwrappedQuestion)
        }

        return VoiceCommandIntent.FreeformAssistantQuestion(unwrappedQuestion)
    }

    private fun unwrapTrimmedQuestion(original: String, rawNormalized: String, normalized: String): String {
        if (rawNormalized == normalized) return original
        val cleaned = original.replace(Regex("^(stop|रुको|थांब|थांबा)[,\\s]+", RegexOption.IGNORE_CASE), "")
            .trim()
            .trimEnd('.', '।', ',', ' ')
        return cleaned.ifBlank { original }
    }

    private fun isLiveKnowledgeQuery(normalized: String): Boolean {
        return matchesAny(
            normalized,
            "prime minister", "president", "chief minister", "weather", "temperature",
            "forecast", "news today", "latest news", "stock price", "score",
            "प्रधानमंत्री", "राष्ट्रपति", "मौसम", "ताजा खबर",
            "पंतप्रधान", "राष्ट्रपती", "हवामान", "बातम्या"
        )
    }

    private fun extractNavigationDestination(normalized: String): String? {
        if (matchesAny(
                normalized,
                "navigate", "start navigation", "navigation", "take me somewhere", "directions",
                "मुझे कहीं ले चलो", "मला कुठेतरी घेऊन चल"
            ) && normalized.split(" ").size <= 3
        ) {
            return "__AMBIGUOUS__"
        }

        val englishPrefixes = listOf(
            "can you navigate me to ", "please navigate me to ", "navigate me to ", "navigate me ",
            "can you navigate to ", "please navigate to ", "navigate to ",
            "can you take me to ", "please take me to ", "take me to ", "take me ",
            "get me directions to ", "directions to ", "route to ",
            "walk me to ", "walk me ", "walk to ", "head to ", "go to ", "go "
        )
        for (prefix in englishPrefixes) {
            val idx = normalized.indexOf(prefix)
            if (idx >= 0) {
                val raw = normalized.substring(idx + prefix.length).trim()
                val cleaned = raw
                    .removePrefix("the ")
                    .removePrefix("a ")
                    .removeSuffix(" please")
                    .removeSuffix(" now")
                    .trim()
                if (cleaned.isNotBlank() && cleaned != "home" && cleaned != "settings" && cleaned != "somewhere") {
                    if (cleaned.endsWith(" near")) {
                        val place = cleaned.removeSuffix(" near").trim()
                        if (place.isNotBlank()) return "$place near me"
                    }
                    return cleaned
                }
                if (cleaned == "somewhere") return "__AMBIGUOUS__"
            }
        }

        // Hindi natural navigation patterns ("मुझे नोबल हॉस्पिटल हड़पसर ले चलो" / "मुझे नजदीक अस्पताल जाना है")
        val hindiLeadMarkers = listOf("मुझे ", "कृपया मुझे ")
        val hindiTrailMarkers = listOf(" ले चलो", " ले जाओ", " जाना है", " का रास्ता बताओ", " तक चलो", " की दिशा बताओ")
        for (trail in hindiTrailMarkers) {
            if (normalized.endsWith(trail)) {
                var body = normalized.removeSuffix(trail).trim()
                hindiLeadMarkers.forEach { lead ->
                    if (body.startsWith(lead)) body = body.removePrefix(lead).trim()
                }
                body = body.removeSuffix(" के लिए").removeSuffix(" तक").removeSuffix(" में").trim()
                if (body.isNotBlank() && body != "घर" && body != "कहीं") {
                    return body
                }
            }
        }

        // Marathi natural navigation patterns ("मला हडपसरमधील नोबल हॉस्पिटलमध्ये घेऊन चल")
        val marathiLeadMarkers = listOf("मला ", "कृपया मला ")
        val marathiTrailMarkers = listOf(" घेऊन चल", " घेऊन जा", " ला जायचे आहे", " ला जायचे", " ला जायचंय", " कडे ने", " चा रस्ता सांग", " पर्यंत चल")
        for (trail in marathiTrailMarkers) {
            if (normalized.endsWith(trail)) {
                var body = normalized.removeSuffix(trail).trim()
                marathiLeadMarkers.forEach { lead ->
                    if (body.startsWith(lead)) body = body.removePrefix(lead).trim()
                }
                body = body
                    .removeSuffix("मध्ये")
                    .removeSuffix("मधे")
                    .removeSuffix("ला")
                    .removeSuffix("कडे")
                    .trim()
                if (body.isNotBlank() && body != "घरी" && body != "घर" && body != "कुठेतरी") {
                    return body
                }
            }
        }

        return null
    }

    private fun unwrapInterruptionLead(normalized: String): String {
        val exactProtectedStops = setOf(
            "stop", "stop speaking", "stop reading", "stop listening", "stop assistant",
            "stop talking", "stop audio", "stop mic", "stop emergency", "stop sos",
            "रुको", "रुकें", "थांब", "थांबा"
        )
        if (normalized in exactProtectedStops) return normalized
        val leadPrefixes = listOf("stop ", "रुको ", "थांब ", "थांबा ")
        for (prefix in leadPrefixes) {
            if (normalized.startsWith(prefix)) {
                val remainder = normalized.removePrefix(prefix).trim()
                val firstWord = remainder.substringBefore(' ')
                if (remainder.split(' ').size >= 2 && firstWord !in setOf("speaking", "reading", "listening", "assistant", "talking", "audio", "mic", "emergency", "sos")) {
                    return remainder
                }
            }
        }
        return normalized
    }

    private fun isInformationalEmergencyQuery(normalized: String): Boolean {
        val informationalStarts = listOf(
            "what is ", "what does ", "how does ", "explain ", "tell me about ", "who is ",
            "इमरजेंसी क्या", "आपातकालीन क्या", "आपत्कालीन म्हणजे काय", "एसओएस क्या"
        )
        return informationalStarts.any { normalized.startsWith(it) }
    }

    private fun containsStemGroup(
        normalized: String,
        groupA: List<String>,
        groupB: List<String>
    ): Boolean {
        return groupA.any { normalized.contains(it) } && groupB.any { normalized.contains(it) }
    }

    private fun normalize(text: String): String {
        return text.lowercase()
            .replace(punctuationRegex, " ")
            .replace(whitespaceRegex, " ")
            .trim()
    }

    /**
     * Context-aware phonetic/ASR repair for common Whisper/Android Indian-accent misrecognitions
     * so corrupted phrasing like "subscribe my surroundings" resolves accurately to the visual scene task.
     */
    private fun normalizeAsrConfusions(normalized: String): String {
        var repaired = normalized
        if (repaired.contains("surrounding") &&
            (repaired.contains("subscribe") || repaired.contains("discribe") ||
                repaired.contains("the scribe") || repaired.contains("perscribe") ||
                repaired.contains("prescribe") || repaired.contains("inscribe"))
        ) {
            return "describe my surroundings"
        }
        repaired = repaired
            .replace("red text", "read text")
            .replace("lead text", "read text")
            .replace("retest", "read text")
            .replace("read this please", "read this")
            .replace("what is return", "what is written")
            .replace("what is retain", "what is written")
            .replace("obstical", "obstacle")
            .replace("optics alert", "obstacle alerts")
        return repaired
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
