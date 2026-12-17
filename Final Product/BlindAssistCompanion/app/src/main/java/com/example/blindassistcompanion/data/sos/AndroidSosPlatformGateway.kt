package com.example.blindassistcompanion.data.sos

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.Location
import android.net.Uri
import android.provider.Settings
import android.telephony.SmsManager
import android.telephony.TelephonyManager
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

    override fun isAirplaneModeEnabled(): Boolean {
        return runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        }.getOrDefault(false)
    }

    override fun isCellularAvailable(): Boolean {
        if (isAirplaneModeEnabled()) return false
        return runCatching {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            tm != null && tm.simState != TelephonyManager.SIM_STATE_ABSENT
        }.getOrDefault(false)
    }

    override fun openPhoneDialer(phoneNumber: String): Result<Unit> {
        if (phoneNumber.isBlank()) {
            return Result.failure(IllegalArgumentException("No emergency phone number provided."))
        }
        return try {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phoneNumber)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override fun sendSms(phoneNumber: String, message: String): Result<Unit> {
        if (isAirplaneModeEnabled()) {
            return Result.failure(IllegalStateException("Cannot send SMS while Airplane Mode is enabled."))
        }
        if (!isCellularAvailable()) {
            return Result.failure(IllegalStateException("Cellular network or SIM card unavailable."))
        }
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
