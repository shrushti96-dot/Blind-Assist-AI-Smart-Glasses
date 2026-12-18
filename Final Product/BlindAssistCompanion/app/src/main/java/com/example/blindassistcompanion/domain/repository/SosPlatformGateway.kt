package com.example.blindassistcompanion.domain.repository

data class SosLocation(
    val latitude: Double,
    val longitude: Double
)

enum class SosDeliveryState(val label: String) {
    IDLE("Ready"),
    COUNTDOWN("Initiating (cancel available)"),
    CALL_INITIATED("Call dialer/initiated"),
    SMS_SUBMITTED("SMS submitted to modem"),
    SMS_SENT("SMS handed to carrier"),
    SMS_DELIVERED("SMS confirmed delivered"),
    DELIVERY_UNCONFIRMED("SMS sent (carrier delivery unconfirmed)"),
    FAILED("Emergency dispatch failed")
}

enum class CallDispatchStatus {
    DIRECT_CALL_INITIATED,
    DIALER_OPENED
}

enum class SmsCarrierOutcome {
    SUBMITTED,
    SENT_OK,
    DELIVERED_OK,
    FAILED
}

interface SosPlatformGateway {
    suspend fun getLastKnownLocation(): SosLocation?
    suspend fun getBoundedLocation(timeoutMs: Long = 4_000L): SosLocation? = getLastKnownLocation()
    fun sendSms(phoneNumber: String, message: String): Result<Unit>
    fun hasSendSmsPermission(): Boolean = true
    fun hasCallPhonePermission(): Boolean = false
    fun hasLocationPermission(): Boolean = true
    fun isAirplaneModeEnabled(): Boolean = false
    fun isCellularAvailable(): Boolean = true
    fun openPhoneDialer(phoneNumber: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Phone dialer unavailable in this environment."))
    fun placeEmergencyCall(phoneNumber: String, allowDirectCall: Boolean = true): Result<CallDispatchStatus> =
        openPhoneDialer(phoneNumber).map { CallDispatchStatus.DIALER_OPENED }
}
