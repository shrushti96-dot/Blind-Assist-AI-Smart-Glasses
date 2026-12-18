package com.example.blindassistcompanion.domain.repository

import com.example.blindassistcompanion.domain.speech.SupportedTtsLocale
import com.example.blindassistcompanion.domain.speech.TtsPreferences
import kotlinx.coroutines.flow.StateFlow

interface TtsPreferencesRepository {
    val preferences: StateFlow<TtsPreferences>

    fun setPreferredLocale(locale: SupportedTtsLocale)
    fun setAutoDetectLanguage(enabled: Boolean) {}
    fun setSpeechRate(rate: Float)
    fun setPitch(pitch: Float)
    fun setSessionInactivityTimeoutSec(seconds: Int) {}
}
