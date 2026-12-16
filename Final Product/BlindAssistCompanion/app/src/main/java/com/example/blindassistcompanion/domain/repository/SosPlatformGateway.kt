package com.example.blindassistcompanion.domain.repository

data class SosLocation(
    val latitude: Double,
    val longitude: Double
)

interface SosPlatformGateway {
    suspend fun getLastKnownLocation(): SosLocation?
    fun sendSms(phoneNumber: String, message: String): Result<Unit>
}
