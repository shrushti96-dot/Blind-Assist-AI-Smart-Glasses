package com.example.blindassistcompanion.data.sos

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.blindassistcompanion.domain.repository.CallDispatchStatus
import com.example.blindassistcompanion.domain.repository.SosLocation
import com.example.blindassistcompanion.domain.repository.SosPlatformGateway
import com.google.android.gms.location.LocationServices
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

class AndroidSosPlatformGateway @Inject constructor(
    @ApplicationContext private val context: Context
) : SosPlatformGateway {

    @Volatile
    var lastCarrierSentResultCode: Int? = null
        private set
    @Volatile
    var lastCarrierDeliveredConfirmed: Boolean = false
        private set

    override fun hasSendSmsPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    override fun hasCallPhonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    override fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override suspend fun getBoundedLocation(timeoutMs: Long): SosLocation? {
        if (!hasLocationPermission()) return null
        return withTimeoutOrNull(timeoutMs) {
            getLastKnownLocation()
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun getLastKnownLocation(): SosLocation? {
        if (!hasLocationPermission()) return null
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
        val cleaned = phoneNumber.trim()
        if (cleaned.isBlank()) {
            return Result.failure(IllegalArgumentException("No emergency phone number provided."))
        }
        return try {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(cleaned)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    @SuppressLint("MissingPermission")
    override fun placeEmergencyCall(phoneNumber: String, allowDirectCall: Boolean): Result<CallDispatchStatus> {
        val cleaned = phoneNumber.trim()
        if (cleaned.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid emergency phone number."))
        }
        if (isAirplaneModeEnabled()) {
            return Result.failure(IllegalStateException("Cannot place call while Airplane Mode is enabled."))
        }
        return if (allowDirectCall && hasCallPhonePermission()) {
            try {
                val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:${Uri.encode(cleaned)}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                Result.success(CallDispatchStatus.DIRECT_CALL_INITIATED)
            } catch (e: Exception) {
                openPhoneDialer(cleaned).map { CallDispatchStatus.DIALER_OPENED }
            }
        } else {
            openPhoneDialer(cleaned).map { CallDispatchStatus.DIALER_OPENED }
        }
    }

    override fun sendSms(phoneNumber: String, message: String): Result<Unit> {
        val cleaned = phoneNumber.trim()
        if (cleaned.isBlank() || cleaned.count { it.isDigit() } < 4) {
            return Result.failure(IllegalArgumentException("Invalid recipient phone number."))
        }
        if (!hasSendSmsPermission()) {
            return Result.failure(SecurityException("SEND_SMS permission is not granted."))
        }
        if (isAirplaneModeEnabled()) {
            return Result.failure(IllegalStateException("Cannot send SMS while Airplane Mode is enabled."))
        }
        if (!isCellularAvailable()) {
            return Result.failure(IllegalStateException("Cellular network or SIM card unavailable."))
        }
        return try {
            val smsManager = context.getSystemService(SmsManager::class.java)
                ?: return Result.failure(IllegalStateException("SmsManager unavailable"))
            lastCarrierSentResultCode = null
            lastCarrierDeliveredConfirmed = false

            val sentAction = "com.example.blindassistcompanion.SOS_SMS_SENT"
            val delivAction = "com.example.blindassistcompanion.SOS_SMS_DELIVERED"
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val sentPi = PendingIntent.getBroadcast(context, 1001, Intent(sentAction).setPackage(context.packageName), flags)
            val delivPi = PendingIntent.getBroadcast(context, 1002, Intent(delivAction).setPackage(context.packageName), flags)

            runCatching {
                val receiverFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Context.RECEIVER_NOT_EXPORTED
                } else {
                    0
                }
                context.registerReceiver(
                    object : BroadcastReceiver() {
                        override fun onReceive(ctx: Context?, intent: Intent?) {
                            when (intent?.action) {
                                sentAction -> lastCarrierSentResultCode = resultCode
                                delivAction -> if (resultCode == Activity.RESULT_OK) {
                                    lastCarrierDeliveredConfirmed = true
                                }
                            }
                            runCatching { context.unregisterReceiver(this) }
                        }
                    },
                    IntentFilter().apply {
                        addAction(sentAction)
                        addAction(delivAction)
                    },
                    receiverFlags
                )
            }

            smsManager.sendTextMessage(cleaned, null, message, sentPi, delivPi)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
