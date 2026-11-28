package com.trailpulse.tracker

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource

class LocationTrackingService : Service() {

    companion object {
        const val CHANNEL_ID = "trailpulse_tracking"
        const val NOTIF_ID = 1001
        const val ACTION_STOP = "com.trailpulse.tracker.ACTION_STOP"
        const val ACTION_TRAIL_UPDATED = "com.trailpulse.tracker.TRAIL_UPDATED"
        const val INTERVAL_MS = 120_000L // 2 minutes
    }

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var db: LocationDatabase
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    private val sampleRunnable = object : Runnable {
        override fun run() {
            if (Prefs.isTrackingEnabled(this@LocationTrackingService)) {
                captureGpsFix()
                handler.postDelayed(this, INTERVAL_MS)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        db = LocationDatabase(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs.setTrackingEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }

        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }

        try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), fgType)
        } catch (_: SecurityException) {
            stopSelf()
            return START_NOT_STICKY
        }

        handler.removeCallbacks(sampleRunnable)
        if (Prefs.isTrackingEnabled(this)) {
            handler.post(sampleRunnable)
        } else {
            stopSelf()
        }
        return START_STICKY
    }

    private fun captureGpsFix() {
        if (Prefs.isFrozen(this)) return
        if (ActivityCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) return

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TrailPulse::GpsWake").apply {
            acquire(15_000L)
        }

        val cts = CancellationTokenSource()
        fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
            .addOnSuccessListener { loc ->
                if (loc != null && loc.accuracy <= 40f && !Prefs.isFrozen(this)) {
                    db.recordFix(loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis())
                    sendBroadcast(Intent(ACTION_TRAIL_UPDATED).setPackage(packageName))
                }
                releaseWakeLock()
            }
            .addOnFailureListener {
                releaseWakeLock()
            }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, LocationTrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val statusText = if (Prefs.isFrozen(this)) {
            "Location frozen — tap to resume"
        } else {
            "Waking every 2 mins to log GPS trail"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TrailPulse Active")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "GPS Trail Tracking",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(sampleRunnable)
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
