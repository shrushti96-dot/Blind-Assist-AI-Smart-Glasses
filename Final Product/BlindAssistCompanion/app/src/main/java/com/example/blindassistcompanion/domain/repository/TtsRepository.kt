package com.example.blindassistcompanion.domain.repository

interface TtsRepository {
    fun speak(text: String)
    fun speakInLocale(text: String, localeTag: String) {
        speak(text)
    }
    suspend fun speakAndAwait(text: String, localeTag: String? = null) {
        if (localeTag != null) {
            speakInLocale(text, localeTag)
        } else {
            speak(text)
        }
    }
    fun stop()
    fun shutdown()
}
