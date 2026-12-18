package com.example.blindassistcompanion.data.tts

import android.content.Context
import com.example.blindassistcompanion.domain.repository.TtsPreferencesRepository
import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SharedPreferencesTtsPreferencesRepository @Inject constructor(
    @ApplicationContext context: Context
) : TtsPreferencesRepository {

    companion object {
        private const val PREFS_NAME = "neuroedge_tts_preferences"
        private const val KEY_LOCALE = "preferred_locale"
        private const val KEY_AUTO_DETECT_LANGUAGE = "auto_detect_language"
        private const val KEY_RATE = "speech_rate"
        private const val KEY_PITCH = "pitch"
        private const val KEY_INACTIVITY_TIMEOUT_SEC = "session_inactivity_timeout_sec"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _preferences = MutableStateFlow(loadFromDisk())
    override val preferences: StateFlow<TtsPreferences> = _preferences.asStateFlow()

    private fun loadFromDisk(): TtsPreferences {
        val localeTag = prefs.getString(KEY_LOCALE, SupportedTtsLocale.EN_IN.tag)
        val autoDetect = prefs.getBoolean(KEY_AUTO_DETECT_LANGUAGE, true)
        val rate = prefs.getFloat(KEY_RATE, 1.0f)
        val pitch = prefs.getFloat(KEY_PITCH, 1.0f)
        val timeoutSec = prefs.getInt(KEY_INACTIVITY_TIMEOUT_SEC, TtsPreferences.DEFAULT_INACTIVITY_TIMEOUT_SEC)
        return TtsPreferences(
            preferredLocale = SupportedTtsLocale.fromTag(localeTag),
            autoDetectLanguage = autoDetect,
            speechRate = rate,
            pitch = pitch,
            sessionInactivityTimeoutSec = timeoutSec
        ).normalized()
    }

    override fun setPreferredLocale(locale: SupportedTtsLocale) {
        prefs.edit().putString(KEY_LOCALE, locale.tag).apply()
        _preferences.value = _preferences.value.copy(preferredLocale = locale).normalized()
    }

    override fun setAutoDetectLanguage(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_DETECT_LANGUAGE, enabled).apply()
        _preferences.value = _preferences.value.copy(autoDetectLanguage = enabled).normalized()
    }

    override fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(TtsPreferences.MIN_RATE, TtsPreferences.MAX_RATE)
        prefs.edit().putFloat(KEY_RATE, clamped).apply()
        _preferences.value = _preferences.value.copy(speechRate = clamped).normalized()
    }

    override fun setPitch(pitch: Float) {
        val clamped = pitch.coerceIn(TtsPreferences.MIN_PITCH, TtsPreferences.MAX_PITCH)
        prefs.edit().putFloat(KEY_PITCH, clamped).apply()
        _preferences.value = _preferences.value.copy(pitch = clamped).normalized()
    }

    override fun setSessionInactivityTimeoutSec(seconds: Int) {
        val normalizedSec = if (seconds >= TtsPreferences.EXTENDED_INACTIVITY_TIMEOUT_SEC) {
            TtsPreferences.EXTENDED_INACTIVITY_TIMEOUT_SEC
        } else {
            TtsPreferences.DEFAULT_INACTIVITY_TIMEOUT_SEC
        }
        prefs.edit().putInt(KEY_INACTIVITY_TIMEOUT_SEC, normalizedSec).apply()
        _preferences.value = _preferences.value.copy(sessionInactivityTimeoutSec = normalizedSec).normalized()
    }
}
