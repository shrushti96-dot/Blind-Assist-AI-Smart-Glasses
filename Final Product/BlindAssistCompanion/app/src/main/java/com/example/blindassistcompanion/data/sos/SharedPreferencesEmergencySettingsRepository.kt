package com.example.blindassistcompanion.data.sos

import android.content.Context
import com.example.blindassistcompanion.domain.repository.EmergencyPreferences
import com.example.blindassistcompanion.domain.repository.EmergencySettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SharedPreferencesEmergencySettingsRepository @Inject constructor(
    @ApplicationContext context: Context
) : EmergencySettingsRepository {

    companion object {
        private const val PREFS_NAME = "neuroedge_emergency_prefs"
        private const val K_AUTO_CONSENT = "auto_sos_consent"
        private const val K_PRIMARY_UUID = "primary_contact_uuid"
        private const val K_COUNTDOWN_SEC = "sos_countdown_sec"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _preferences = MutableStateFlow(load())
    override val preferences: StateFlow<EmergencyPreferences> = _preferences.asStateFlow()

    override fun setAutoEmergencyConsent(granted: Boolean) {
        prefs.edit().putBoolean(K_AUTO_CONSENT, granted).apply()
        _preferences.value = _preferences.value.copy(autoEmergencyConsentGranted = granted)
    }

    override fun setPrimaryContactUuid(uuid: String?) {
        prefs.edit().putString(K_PRIMARY_UUID, uuid.orEmpty()).apply()
        _preferences.value = _preferences.value.copy(primaryContactUuid = uuid?.takeIf { it.isNotBlank() })
    }

    override fun setCountdownSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(3, 10)
        prefs.edit().putInt(K_COUNTDOWN_SEC, clamped).apply()
        _preferences.value = _preferences.value.copy(countdownSeconds = clamped)
    }

    private fun load(): EmergencyPreferences {
        return EmergencyPreferences(
            autoEmergencyConsentGranted = prefs.getBoolean(K_AUTO_CONSENT, false),
            primaryContactUuid = prefs.getString(K_PRIMARY_UUID, null)?.takeIf { it.isNotBlank() },
            countdownSeconds = prefs.getInt(K_COUNTDOWN_SEC, 5).coerceIn(3, 10)
        )
    }
}
