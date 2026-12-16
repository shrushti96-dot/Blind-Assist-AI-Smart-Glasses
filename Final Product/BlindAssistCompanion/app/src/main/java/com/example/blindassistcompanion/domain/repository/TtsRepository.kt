package com.example.blindassistcompanion.domain.repository

interface TtsRepository {
    fun speak(text: String)
    fun speakInLocale(text: String, localeTag: String) {
        speak(text)
    }
    fun stop()
    fun shutdown()
}
