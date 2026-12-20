package com.example.blindassistcompanion.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.blindassistcompanion.MainActivity
import com.example.blindassistcompanion.R

/**
 * Lightweight foreground companion service keeping active voice/camera assistance alive
 * across screen lock, Google Maps navigation, and temporary backgrounding.
 */
class NeuroEdgeAssistiveService : Service() {

    companion object {
        private const val TAG = "NeuroEdgeService"
        private const val CHANNEL_ID = "neuroedge_assistive_channel"
        private const val NOTIFICATION_ID = 1042

        fun startSafely(context: Context) {
            runCatching {
                val intent = Intent(context, NeuroEdgeAssistiveService::class.java)
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { t ->
                Log.w(TAG, "Unable to elevate assistive foreground service: ${t.localizedMessage}")
            }
        }

        fun stopSafely(context: Context) {
            runCatching {
                context.stopService(Intent(context, NeuroEdgeAssistiveService::class.java))
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureNotificationChannel()
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NeuroEdge Companion Active")
            .setContentText("Voice and camera assistance running")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            startForeground(NOTIFICATION_ID, notification)
        }.onFailure { t ->
            Log.w(TAG, "startForeground rejected: ${t.localizedMessage}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "NeuroEdge Assistive Session",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        }
    }
}
