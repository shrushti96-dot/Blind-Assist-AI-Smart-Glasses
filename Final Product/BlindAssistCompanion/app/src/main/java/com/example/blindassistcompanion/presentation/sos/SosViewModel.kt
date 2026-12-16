package com.example.blindassistcompanion.presentation.sos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.blindassistcompanion.domain.model.FamilyMember
import com.example.blindassistcompanion.domain.repository.FamilyRepository
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.example.blindassistcompanion.domain.repository.TtsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Emergency SOS ViewModel — operates completely independently of camera availability and AI pipelines.
 */
@HiltViewModel
class SosViewModel @Inject constructor(
    private val familyRepository: FamilyRepository,
    private val ttsRepository: TtsRepository,
    private val sosPlatformGateway: SosPlatformGateway
) : ViewModel() {

    val emergencyContacts: StateFlow<List<FamilyMember>> = familyRepository.getAllFamilyMembers()
        .map { members -> members.filter { it.emergencyPriority } }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val _isSosTriggered = MutableStateFlow(false)
    val isSosTriggered: StateFlow<Boolean> = _isSosTriggered

    private val _statusMessage = MutableStateFlow("")
    val statusMessage: StateFlow<String> = _statusMessage

    fun triggerSos() {
        if (_isSosTriggered.value) return
        _isSosTriggered.value = true
        _statusMessage.value = "Activating SOS emergency protocol..."

        viewModelScope.launch {
            ttsRepository.speak("Activating SOS emergency protocol. Requesting location.")
            try {
                val location = sosPlatformGateway.getLastKnownLocation()
                val message = if (location != null) {
                    "EMERGENCY SOS: I need help! My current location is: https://maps.google.com/?q=${location.latitude},${location.longitude}"
                } else {
                    "EMERGENCY SOS: I need help! (Location unavailable)"
                }

                _statusMessage.value = "Sending alerts..."

                val contacts = familyRepository.getAllFamilyMembers().first()
                    .filter { it.emergencyPriority && it.phoneNumber.isNotBlank() }

                var sentCount = 0
                var failedCount = 0
                for (contact in contacts) {
                    val result = sosPlatformGateway.sendSms(contact.phoneNumber, message)
                    if (result.isSuccess) {
                        sentCount++
                    } else {
                        failedCount++
                    }
                }

                when {
                    contacts.isEmpty() -> {
                        _statusMessage.value = "No emergency contacts configured"
                        ttsRepository.speak("No emergency contacts have been configured. Please add contacts in the app settings.")
                        _isSosTriggered.value = false
                    }
                    sentCount > 0 && failedCount == 0 -> {
                        _statusMessage.value = "Alerts handed off for $sentCount contacts"
                        ttsRepository.speak("Emergency alerts have been sent to $sentCount contacts with your location.")
                    }
                    sentCount > 0 -> {
                        _statusMessage.value = "Alerts sent to $sentCount contacts ($failedCount failed)"
                        ttsRepository.speak("Emergency alerts sent to $sentCount contacts, with $failedCount failures.")
                    }
                    else -> {
                        _statusMessage.value = "Failed to send emergency SMS alerts"
                        ttsRepository.speak("Failed to send emergency alerts. Please check your signal and permissions.")
                        _isSosTriggered.value = false
                    }
                }
            } catch (e: Exception) {
                _statusMessage.value = "Failed to send alerts: ${e.message}"
                ttsRepository.speak("Failed to send emergency alerts. Please check your signal and permissions.")
                _isSosTriggered.value = false
            }
        }
    }
}
