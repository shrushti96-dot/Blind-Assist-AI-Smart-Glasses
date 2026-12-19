package com.example.blindassistcompanion.presentation.sos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.audio.HapticCue
import com.example.blindassistcompanion.domain.model.FamilyMember
import com.example.blindassistcompanion.domain.repository.CallDispatchStatus
import com.example.blindassistcompanion.domain.repository.EmergencyPreferences
import com.example.blindassistcompanion.domain.repository.EmergencySettingsRepository
import com.example.blindassistcompanion.domain.repository.FamilyRepository
import com.example.blindassistcompanion.domain.repository.SosDeliveryState
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.UnifiedLanguageManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Emergency SOS ViewModel — operates completely independently of camera, AI pipelines, and cloud quotas.
 * Supports one-time consented 5s-cancellable automated priority dispatch (SMS all + Call #1 primary contact),
 * bounded location timeout, duplicate suppression, and honest sent/unconfirmed/failed states.
 */
@HiltViewModel
class SosViewModel private constructor(
    private val familyRepository: FamilyRepository,
    private val ttsRepository: TtsRepository,
    private val sosPlatformGateway: SosPlatformGateway,
    private val audioArbitrator: AudioArbitrator?,
    private val ttsPreferencesRepository: TtsPreferencesRepository?,
    private val emergencySettingsRepository: EmergencySettingsRepository?,
    private val unifiedLanguageManager: UnifiedLanguageManager?,
    @Suppress("UNUSED_PARAMETER") marker: Int
) : ViewModel() {

    @Inject
    constructor(
        familyRepository: FamilyRepository,
        ttsRepository: TtsRepository,
        sosPlatformGateway: SosPlatformGateway,
        audioArbitrator: AudioArbitrator,
        ttsPreferencesRepository: TtsPreferencesRepository,
        emergencySettingsRepository: EmergencySettingsRepository,
        unifiedLanguageManager: UnifiedLanguageManager
    ) : this(
        familyRepository = familyRepository,
        ttsRepository = ttsRepository,
        sosPlatformGateway = sosPlatformGateway,
        audioArbitrator = audioArbitrator,
        ttsPreferencesRepository = ttsPreferencesRepository,
        emergencySettingsRepository = emergencySettingsRepository,
        unifiedLanguageManager = unifiedLanguageManager,
        marker = 0
    )

    // Preserve 3-arg constructor signature for existing unit tests
    constructor(
        familyRepository: FamilyRepository,
        ttsRepository: TtsRepository,
        sosPlatformGateway: SosPlatformGateway
    ) : this(
        familyRepository = familyRepository,
        ttsRepository = ttsRepository,
        sosPlatformGateway = sosPlatformGateway,
        audioArbitrator = null,
        ttsPreferencesRepository = null,
        emergencySettingsRepository = null,
        unifiedLanguageManager = null,
        marker = 1
    )

    // Convenience constructor for automated priority tests with custom consent settings
    constructor(
        familyRepository: FamilyRepository,
        ttsRepository: TtsRepository,
        sosPlatformGateway: SosPlatformGateway,
        emergencySettingsRepository: EmergencySettingsRepository
    ) : this(
        familyRepository = familyRepository,
        ttsRepository = ttsRepository,
        sosPlatformGateway = sosPlatformGateway,
        audioArbitrator = null,
        ttsPreferencesRepository = null,
        emergencySettingsRepository = emergencySettingsRepository,
        unifiedLanguageManager = null,
        marker = 2
    )

    val emergencyPrefs: StateFlow<EmergencyPreferences> = emergencySettingsRepository?.preferences
        ?: MutableStateFlow(EmergencyPreferences()).asStateFlow()

    val emergencyContacts: StateFlow<List<FamilyMember>> = combine(
        familyRepository.getAllFamilyMembers().map { members -> members.filter { it.emergencyPriority } },
        emergencyPrefs
    ) { contacts, prefs ->
        val primaryUuid = prefs.primaryContactUuid
        if (primaryUuid.isNullOrBlank()) {
            contacts
        } else {
            val primary = contacts.firstOrNull { it.uuid == primaryUuid }
            if (primary != null) listOf(primary) + contacts.filterNot { it.uuid == primaryUuid } else contacts
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _isSosTriggered = MutableStateFlow(false)
    val isSosTriggered: StateFlow<Boolean> = _isSosTriggered.asStateFlow()

    private val _countdownRemainingSec = MutableStateFlow<Int?>(null)
    val countdownRemainingSec: StateFlow<Int?> = _countdownRemainingSec.asStateFlow()

    private val _statusMessage = MutableStateFlow("")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private var nextCallEscalationIdx: Int = 1

    fun resetCallEscalation() {
        nextCallEscalationIdx = 1
    }

    private val _deliveryState = MutableStateFlow(SosDeliveryState.IDLE)
    val deliveryState: StateFlow<SosDeliveryState> = _deliveryState.asStateFlow()

    private val _isDryRunMode = MutableStateFlow(emergencySettingsRepository?.preferences?.value?.dryRunMode ?: false)
    val isDryRunMode: StateFlow<Boolean> = _isDryRunMode.asStateFlow()

    private val _dryRunSummary = MutableStateFlow<String?>(null)
    val dryRunSummary: StateFlow<String?> = _dryRunSummary.asStateFlow()

    private var sosJob: Job? = null
    private var lastDispatchEpochMs: Long = 0L

    fun setAutoEmergencyConsent(granted: Boolean) {
        emergencySettingsRepository?.setAutoEmergencyConsent(granted)
    }

    fun setPrimaryEmergencyContact(uuid: String) {
        emergencySettingsRepository?.setPrimaryContactUuid(uuid)
    }

    fun setDryRunMode(enabled: Boolean) {
        _isDryRunMode.value = enabled
        emergencySettingsRepository?.setDryRunMode(enabled)
        if (!enabled) {
            _dryRunSummary.value = null
        }
    }

    fun resetSosStatus() {
        sosJob?.cancel()
        _countdownRemainingSec.value = null
        _isSosTriggered.value = false
        _statusMessage.value = ""
        _deliveryState.value = SosDeliveryState.IDLE
        _dryRunSummary.value = null
    }

    fun cancelEmergency() {
        sosJob?.cancel()
        sosJob = null
        _countdownRemainingSec.value = null
        _isSosTriggered.value = false
        _deliveryState.value = SosDeliveryState.IDLE
        _statusMessage.value = "Emergency SOS cancelled."
        speakEmergency("Emergency SOS cancelled.", HapticCue.STOPPED)
    }

    /**
     * Unified hands-free priority SOS:
     * 5-second cancellable spoken countdown -> bounded location -> SMS all contacts -> call #1 primary contact.
     */
    fun triggerAutomatedPrioritySos(skipConsentCheck: Boolean = false) {
        if (_isSosTriggered.value || _countdownRemainingSec.value != null) return
        val now = System.currentTimeMillis()
        if (now - lastDispatchEpochMs < 8_000L && lastDispatchEpochMs > 0L) {
            _statusMessage.value = "Emergency alert already dispatched moments ago."
            return
        }

        val prefs = emergencyPrefs.value
        val dryRun = _isDryRunMode.value
        if (!dryRun && !skipConsentCheck && !prefs.autoEmergencyConsentGranted) {
            _statusMessage.value = "One-time automatic emergency consent is required in SOS settings or tap Send SOS Now."
            speakEmergency("Please enable one-time emergency consent on screen or tap Send SOS Now.")
            return
        }

        _isSosTriggered.value = true
        sosJob = viewModelScope.launch {
            try {
                val ordered = loadOrderedEmergencyContacts()
                if (ordered.isEmpty()) {
                    _deliveryState.value = SosDeliveryState.FAILED
                    _statusMessage.value = "No emergency contacts configured"
                    speakEmergency("No emergency contacts configured. Please add contacts in settings.")
                    _isSosTriggered.value = false
                    return@launch
                }

                val primary = ordered.first()
                val countdownSec = prefs.countdownSeconds.coerceIn(3, 10)
                _deliveryState.value = SosDeliveryState.COUNTDOWN
                _statusMessage.value = if (dryRun) {
                    "DRY-RUN countdown: Alerting ${ordered.size} contact(s), primary call ${primary.name} in ${countdownSec}s."
                } else {
                    "Emergency alert in ${countdownSec}s: SMS to ${ordered.size} contact(s) & call ${primary.name}. Tap Cancel to abort."
                }
                speakEmergency(
                    "Emergency assistance starting in $countdownSec seconds. Primary contact ${primary.name}. Tap cancel or say cancel emergency to stop.",
                    HapticCue.URGENT_WARNING
                )

                for (sec in countdownSec downTo 1) {
                    _countdownRemainingSec.value = sec
                    delay(1_000L)
                }
                _countdownRemainingSec.value = null

                executePriorityDispatchLocked(ordered, primary, dryRun)
            } catch (_: kotlinx.coroutines.CancellationException) {
                _countdownRemainingSec.value = null
                _isSosTriggered.value = false
            }
        }
    }

    private suspend fun loadOrderedEmergencyContacts(): List<FamilyMember> {
        val raw = familyRepository.getAllFamilyMembers().first()
            .filter { it.emergencyPriority && it.phoneNumber.isNotBlank() }
            .distinctBy { it.phoneNumber.filter { ch -> ch.isDigit() || ch == '+' } }
        val primaryUuid = emergencyPrefs.value.primaryContactUuid
        if (primaryUuid.isNullOrBlank()) return raw
        val primary = raw.firstOrNull { it.uuid == primaryUuid }
        return if (primary != null) listOf(primary) + raw.filterNot { it.uuid == primaryUuid } else raw
    }

    private suspend fun executePriorityDispatchLocked(
        ordered: List<FamilyMember>,
        primary: FamilyMember,
        dryRun: Boolean
    ) {
        val location = sosPlatformGateway.getBoundedLocation(timeoutMs = 4_000L)
        val locationLine = if (location != null) {
            "https://maps.google.com/?q=${location.latitude},${location.longitude}"
        } else {
            "(Location unavailable)"
        }
        val timestamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", java.util.Locale.getDefault())
            .format(java.util.Date())
        val message = "EMERGENCY SOS ($timestamp): I need help! Location: $locationLine"

        if (dryRun) {
            lastDispatchEpochMs = System.currentTimeMillis()
            _dryRunSummary.value =
                "DRY-RUN ONLY — SMS would go to ${ordered.size} contact(s) (${ordered.joinToString { it.name }}); Call #1 primary: ${primary.name} (${primary.phoneNumber}). Msg: $message"
            _deliveryState.value = SosDeliveryState.IDLE
            _statusMessage.value = "DRY-RUN: Would SMS ${ordered.size} contact(s) and call ${primary.name}."
            speakEmergency("Dry run complete. Would message ${ordered.size} contacts and call ${primary.name}.")
            _isSosTriggered.value = false
            return
        }

        if (sosPlatformGateway.isAirplaneModeEnabled()) {
            _deliveryState.value = SosDeliveryState.FAILED
            _statusMessage.value = "Failed: Airplane Mode is active."
            speakEmergency("Emergency alert failed because Airplane Mode is enabled.")
            _isSosTriggered.value = false
            return
        }
        if (!sosPlatformGateway.isCellularAvailable()) {
            _deliveryState.value = SosDeliveryState.FAILED
            _statusMessage.value = "Failed: Cellular network or SIM unavailable."
            speakEmergency("Emergency alert failed because cellular network or SIM card is unavailable.")
            _isSosTriggered.value = false
            return
        }

        _statusMessage.value = "Dispatching SOS SMS to ${ordered.size} contact(s)..."
        var sentCount = 0
        var failedCount = 0
        ordered.forEach { contact ->
            val smsRes = sosPlatformGateway.sendSms(contact.phoneNumber, message)
            if (smsRes.isSuccess) sentCount++ else failedCount++
        }

        val callRes = sosPlatformGateway.placeEmergencyCall(primary.phoneNumber, allowDirectCall = true)
        lastDispatchEpochMs = System.currentTimeMillis()

        val callStatusText = when (callRes.getOrNull()) {
            CallDispatchStatus.DIRECT_CALL_INITIATED -> "Calling ${primary.name}"
            CallDispatchStatus.DIALER_OPENED -> "Dialer opened for ${primary.name}"
            null -> "Call launch failed"
        }

        if (sentCount > 0 || callRes.isSuccess) {
            _deliveryState.value = if (sentCount > 0) SosDeliveryState.DELIVERY_UNCONFIRMED else SosDeliveryState.CALL_INITIATED
            _statusMessage.value = "SMS submitted: $sentCount/${ordered.size} ($failedCount failed) · $callStatusText"
            val fallbackNote = if (ordered.size > 1) " Tap Call Next Contact to try ${ordered[1].name}." else ""
            speakEmergency(
                "Emergency SMS submitted for $sentCount contacts. $callStatusText. ${if (location == null) "GPS location unavailable." else ""}$fallbackNote".trim(),
                HapticCue.URGENT_WARNING
            )
            nextCallEscalationIdx = 1
        } else {
            _deliveryState.value = SosDeliveryState.FAILED
            _statusMessage.value = "Failed both emergency SMS and call dispatch."
            speakEmergency("Emergency alert failed. Check SIM signal and SMS or Phone permissions.")
            _isSosTriggered.value = false
        }
    }

    fun callNextContact() {
        viewModelScope.launch {
            val ordered = loadOrderedEmergencyContacts()
            if (ordered.size <= 1) {
                speakEmergency("No backup emergency contact configured.")
                return@launch
            }
            if (nextCallEscalationIdx >= ordered.size) {
                _statusMessage.value = "All priority emergency contacts tried."
                speakEmergency("All configured priority emergency contacts have been offered.")
                nextCallEscalationIdx = 1
                return@launch
            }
            val target = ordered[nextCallEscalationIdx]
            nextCallEscalationIdx++
            _statusMessage.value = "Calling backup contact: ${target.name}..."
            speakEmergency("Calling backup contact ${target.name}.")
            val result = sosPlatformGateway.placeEmergencyCall(target.phoneNumber, allowDirectCall = true)
            if (result.isFailure) {
                _deliveryState.value = SosDeliveryState.FAILED
                _statusMessage.value = result.exceptionOrNull()?.message ?: "Call failed."
            }
        }
    }

    fun callPrimaryContact() {
        viewModelScope.launch {
            val contacts = familyRepository.getAllFamilyMembers().first()
                .filter { it.emergencyPriority && it.phoneNumber.isNotBlank() }
            val primary = contacts.firstOrNull()
            if (primary == null) {
                _deliveryState.value = SosDeliveryState.FAILED
                _statusMessage.value = "No emergency contacts configured"
                speakEmergency("No emergency contacts have been configured. Please add contacts in settings.")
                return@launch
            }
            if (sosPlatformGateway.isAirplaneModeEnabled()) {
                _deliveryState.value = SosDeliveryState.FAILED
                _statusMessage.value = "Call failed: Airplane Mode is enabled."
                speakEmergency("Cannot place call in Airplane Mode.")
                return@launch
            }
            val res = sosPlatformGateway.openPhoneDialer(primary.phoneNumber)
            if (res.isSuccess) {
                _deliveryState.value = SosDeliveryState.CALL_INITIATED
                _statusMessage.value = "Call dialer opened for ${primary.name}"
                speakEmergency("Opening phone dialer for ${primary.name}.")
            } else {
                _deliveryState.value = SosDeliveryState.FAILED
                _statusMessage.value = res.exceptionOrNull()?.message ?: "Unable to initiate emergency call."
                speakEmergency(_statusMessage.value)
            }
        }
    }

    fun triggerSos() {
        if (_isSosTriggered.value) return
        _isSosTriggered.value = true
        val dryRun = _isDryRunMode.value
        _statusMessage.value = if (dryRun) {
            "Running SOS dry-run simulation..."
        } else {
            "Activating SOS emergency protocol..."
        }

        sosJob = viewModelScope.launch {
            if (dryRun) {
                speakEmergency("Running SOS dry run test. No real emergency messages will be sent.", HapticCue.URGENT_WARNING)
            } else {
                speakEmergency("Activating SOS emergency protocol. Requesting location.", HapticCue.URGENT_WARNING)
            }

            try {
                val location = sosPlatformGateway.getLastKnownLocation()
                val message = if (location != null) {
                    "EMERGENCY SOS: I need help! My current location is: https://maps.google.com/?q=${location.latitude},${location.longitude}"
                } else {
                    "EMERGENCY SOS: I need help! (Location unavailable)"
                }

                val contacts = familyRepository.getAllFamilyMembers().first()
                    .filter { it.emergencyPriority && it.phoneNumber.isNotBlank() }

                if (dryRun) {
                    val recipientLabel = if (contacts.isEmpty()) {
                        "0 configured contacts"
                    } else {
                        "${contacts.size} contact(s): ${contacts.joinToString { it.name }}"
                    }
                    _dryRunSummary.value = "DRY-RUN ONLY — Would target $recipientLabel. Message: $message"
                    _statusMessage.value = "DRY-RUN: Simulated SOS for ${contacts.size} contact(s). No real SMS sent."
                    _deliveryState.value = SosDeliveryState.IDLE
                    speakEmergency("Dry run SOS complete. No real emergency messages were sent.")
                    _isSosTriggered.value = false
                    return@launch
                }

                if (contacts.isEmpty()) {
                    _deliveryState.value = SosDeliveryState.FAILED
                    _statusMessage.value = "No emergency contacts configured"
                    speakEmergency("No emergency contacts have been configured. Please add contacts in the app settings.")
                    _isSosTriggered.value = false
                    return@launch
                }

                if (sosPlatformGateway.isAirplaneModeEnabled()) {
                    _deliveryState.value = SosDeliveryState.FAILED
                    _statusMessage.value = "Failed: Airplane Mode is active. Turn off Airplane Mode to send SOS SMS."
                    speakEmergency("Emergency SMS failed because Airplane Mode is turned on.")
                    _isSosTriggered.value = false
                    return@launch
                }

                if (!sosPlatformGateway.isCellularAvailable()) {
                    _deliveryState.value = SosDeliveryState.FAILED
                    _statusMessage.value = "Failed: Cellular network unavailable."
                    speakEmergency("Emergency SMS failed because cellular network is unavailable.")
                    _isSosTriggered.value = false
                    return@launch
                }

                _statusMessage.value = "Sending alerts..."

                var sentCount = 0
                var failedCount = 0
                var lastError: String? = null
                for (contact in contacts) {
                    val result = sosPlatformGateway.sendSms(contact.phoneNumber, message)
                    if (result.isSuccess) {
                        sentCount++
                    } else {
                        failedCount++
                        lastError = result.exceptionOrNull()?.message
                    }
                }

                when {
                    sentCount > 0 && failedCount == 0 -> {
                        _deliveryState.value = SosDeliveryState.DELIVERY_UNCONFIRMED
                        _statusMessage.value = "Alerts handed off for $sentCount contacts"
                        speakEmergency("Emergency SMS handed to carrier for $sentCount contacts. Carrier delivery unconfirmed.")
                    }
                    sentCount > 0 -> {
                        _deliveryState.value = SosDeliveryState.DELIVERY_UNCONFIRMED
                        _statusMessage.value = "Alerts sent to $sentCount contacts ($failedCount failed)"
                        speakEmergency("Emergency alerts handed off to $sentCount contacts, with $failedCount failures.")
                    }
                    else -> {
                        _deliveryState.value = SosDeliveryState.FAILED
                        _statusMessage.value = lastError ?: "Failed to send emergency SMS alerts"
                        speakEmergency("Failed to send emergency alerts. Please check your signal and permissions.")
                        _isSosTriggered.value = false
                    }
                }
            } catch (e: Exception) {
                _deliveryState.value = SosDeliveryState.FAILED
                _statusMessage.value = "Failed to send alerts: ${e.message}"
                speakEmergency("Failed to send emergency alerts. Please check your signal and permissions.")
                _isSosTriggered.value = false
            }
        }
    }

    private fun speakEmergency(text: String, cue: HapticCue = HapticCue.NONE) {
        val locale = unifiedLanguageManager?.resolveInteractionLocale()
            ?: ttsPreferencesRepository?.preferences?.value?.preferredLocale
            ?: SupportedTtsLocale.EN_IN
        if (audioArbitrator != null) {
            audioArbitrator.announce(AudioPriority.EMERGENCY, text, locale, cue)
        } else {
            ttsRepository.speak(text)
        }
    }
}
