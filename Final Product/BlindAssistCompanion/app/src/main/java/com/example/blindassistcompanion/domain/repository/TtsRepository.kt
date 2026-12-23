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
    suspend fun speakQueuedAndAwait(text: String, localeTag: String? = null, flushQueue: Boolean = false) {
        speakAndAwait(text, localeTag)
    }
    fun stop()
    fun shutdown()
}
