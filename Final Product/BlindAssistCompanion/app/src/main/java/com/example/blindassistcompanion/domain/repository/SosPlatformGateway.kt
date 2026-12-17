package com.example.blindassistcompanion.domain.repository

data class SosLocation(
    val latitude: Double,
    val longitude: Double
)

enum class SosDeliveryState(val label: String) {
    IDLE("Ready"),
    CALL_INITIATED("Call dialer opened"),
    SMS_SENT("SMS handed to carrier"),
    DELIVERY_UNCONFIRMED("SMS sent (carrier delivery unconfirmed)"),
    FAILED("Emergency dispatch failed")
}

interface SosPlatformGateway {
    suspend fun getLastKnownLocation(): SosLocation?
    fun sendSms(phoneNumber: String, message: String): Result<Unit>
    fun isAirplaneModeEnabled(): Boolean = false
    fun isCellularAvailable(): Boolean = true
    fun openPhoneDialer(phoneNumber: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Phone dialer unavailable in this environment."))
}
