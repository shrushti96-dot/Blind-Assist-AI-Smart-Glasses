package com.example.blindassistcompanion.presentation.sos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.audio.HapticCue
import com.example.blindassistcompanion.domain.model.FamilyMember
import com.example.blindassistcompanion.domain.repository.FamilyRepository
import com.example.blindassistcompanion.domain.repository.SosDeliveryState
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.repository.TtsRepository
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Emergency SOS ViewModel — operates completely independently of camera availability and AI pipelines.
 * Differentiates call initiated, SMS sent / carrier delivery unconfirmed, and failed dispatch states.
 */
@HiltViewModel
class SosViewModel private constructor(
    private val familyRepository: FamilyRepository,
    private val ttsRepository: TtsRepository,
    private val sosPlatformGateway: SosPlatformGateway,
    private val audioArbitrator: AudioArbitrator?,
    private val ttsPreferencesRepository: TtsPreferencesRepository?,
    @Suppress("UNUSED_PARAMETER") marker: Int
) : ViewModel() {

    @Inject
    constructor(
        familyRepository: FamilyRepository,
        ttsRepository: TtsRepository,
        sosPlatformGateway: SosPlatformGateway,
        audioArbitrator: AudioArbitrator,
        ttsPreferencesRepository: TtsPreferencesRepository
    ) : this(
        familyRepository = familyRepository,
        ttsRepository = ttsRepository,
        sosPlatformGateway = sosPlatformGateway,
        audioArbitrator = audioArbitrator,
        ttsPreferencesRepository = ttsPreferencesRepository,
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
        marker = 1
    )

    val emergencyContacts: StateFlow<List<FamilyMember>> = familyRepository.getAllFamilyMembers()
        .map { members -> members.filter { it.emergencyPriority } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _isSosTriggered = MutableStateFlow(false)
    val isSosTriggered: StateFlow<Boolean> = _isSosTriggered.asStateFlow()

    private val _statusMessage = MutableStateFlow("")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _deliveryState = MutableStateFlow(SosDeliveryState.IDLE)
    val deliveryState: StateFlow<SosDeliveryState> = _deliveryState.asStateFlow()

    private val _isDryRunMode = MutableStateFlow(false)
    val isDryRunMode: StateFlow<Boolean> = _isDryRunMode.asStateFlow()

    private val _dryRunSummary = MutableStateFlow<String?>(null)
    val dryRunSummary: StateFlow<String?> = _dryRunSummary.asStateFlow()

    private var sosJob: Job? = null

    fun setDryRunMode(enabled: Boolean) {
        _isDryRunMode.value = enabled
        if (!enabled) {
            _dryRunSummary.value = null
        }
    }

    fun resetSosStatus() {
        sosJob?.cancel()
        _isSosTriggered.value = false
        _statusMessage.value = ""
        _deliveryState.value = SosDeliveryState.IDLE
        _dryRunSummary.value = null
    }

    fun cancelEmergency() {
        sosJob?.cancel()
        sosJob = null
        _isSosTriggered.value = false
        _deliveryState.value = SosDeliveryState.IDLE
        _statusMessage.value = "Emergency SOS cancelled."
        speakEmergency("Emergency SOS cancelled.", HapticCue.STOPPED)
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
        val locale = ttsPreferencesRepository?.preferences?.value?.preferredLocale ?: SupportedTtsLocale.EN_IN
        if (audioArbitrator != null) {
            audioArbitrator.announce(AudioPriority.EMERGENCY, text, locale, cue)
        } else {
            ttsRepository.speak(text)
        }
    }
}
