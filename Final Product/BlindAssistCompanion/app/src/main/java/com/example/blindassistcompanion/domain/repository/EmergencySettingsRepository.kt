package com.example.blindassistcompanion.domain.repository

import kotlinx.coroutines.flow.StateFlow

data class EmergencyPreferences(
    val autoEmergencyConsentGranted: Boolean = false,
    val primaryContactUuid: String? = null,
    val countdownSeconds: Int = 5
)

interface EmergencySettingsRepository {
    val preferences: StateFlow<EmergencyPreferences>

    fun setAutoEmergencyConsent(granted: Boolean)
    fun setPrimaryContactUuid(uuid: String?)
    fun setCountdownSeconds(seconds: Int)
}
