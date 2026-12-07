package com.trailpulse.tracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val db = LocationDatabase(context)
        val now = System.currentTimeMillis()
        when (intent.action) {
            Intent.ACTION_SHUTDOWN -> {
                db.recordPowerEvent("SHUTDOWN", now)
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                db.recordPowerEvent("BOOT", now)
                if (Prefs.isOnboarded(context) && Prefs.isTrackingEnabled(context)) {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, LocationTrackingService::class.java)
                    )
                }
            }
        }
    }
}
