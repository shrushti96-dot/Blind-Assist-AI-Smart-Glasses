package com.example.blindassistcompanion.data.sos

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.telephony.SmsManager
import com.example.blindassistcompanion.domain.repository.SosLocation
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.google.android.gms.location.LocationServices
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

class AndroidSosPlatformGateway @Inject constructor(
    @ApplicationContext private val context: Context
) : SosPlatformGateway {

    @SuppressLint("MissingPermission")
    override suspend fun getLastKnownLocation(): SosLocation? {
        return try {
            val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
            val location: Location? = fusedLocationClient.lastLocation.await()
            location?.let { SosLocation(latitude = it.latitude, longitude = it.longitude) }
        } catch (_: Exception) {
            null
        }
    }

    override fun sendSms(phoneNumber: String, message: String): Result<Unit> {
        return try {
            val smsManager = context.getSystemService(SmsManager::class.java)
                ?: return Result.failure(IllegalStateException("SmsManager unavailable"))
            smsManager.sendTextMessage(phoneNumber, null, message, null, null)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
