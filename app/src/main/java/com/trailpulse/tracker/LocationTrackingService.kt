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
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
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
import kotlin.math.abs

class LocationTrackingService : Service() {

    companion object {
        const val CHANNEL_ID = "trailpulse_tracking"
        const val NOTIF_ID = 1001
        const val ACTION_STOP = "com.trailpulse.tracker.ACTION_STOP"
        const val ACTION_TRAIL_UPDATED = "com.trailpulse.tracker.TRAIL_UPDATED"

        const val INTERVAL_STILL_MS = 120_000L  // 2 min when stationary
        const val INTERVAL_WALK_MS = 25_000L    // 25s when walking
        const val INTERVAL_VEHICLE_MS = 12_000L // 12s in vehicle/transit
    }

    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var db: LocationDatabase
    private var sensorManager: SensorManager? = null
    private var motionSensor: Sensor? = null
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    private var currentIntervalMs = INTERVAL_STILL_MS
    private var lastRawLoc: Location? = null
    private var lastSavedBearing: Float = -1f

    private val motionListener = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent?) {
            // Instant wakeup the moment the user starts moving from a stop
            if (Prefs.isTrackingEnabled(this@LocationTrackingService) &&
                !Prefs.isFrozen(this@LocationTrackingService) &&
                currentIntervalMs == INTERVAL_STILL_MS
            ) {
                handler.removeCallbacks(sampleRunnable)
                handler.post(sampleRunnable)
            }
        }
    }

    private val sampleRunnable = object : Runnable {
        override fun run() {
            if (Prefs.isTrackingEnabled(this@LocationTrackingService)) {
                captureGpsFix()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        db = LocationDatabase(this)
        sensorManager = getSystemService(SENSOR_SERVICE) as? SensorManager
        motionSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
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

    private fun scheduleNext() {
        handler.removeCallbacks(sampleRunnable)
        if (!Prefs.isTrackingEnabled(this)) return
        handler.postDelayed(sampleRunnable, currentIntervalMs)
        if (currentIntervalMs == INTERVAL_STILL_MS) {
            motionSensor?.let { sensorManager?.requestTriggerSensor(motionListener, it) }
        }
    }

    private fun captureGpsFix() {
        if (Prefs.isFrozen(this)) {
            currentIntervalMs = INTERVAL_STILL_MS
            scheduleNext()
            return
        }
        if (ActivityCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            scheduleNext()
            return
        }

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TrailPulse::GpsWake").apply {
            acquire(15_000L)
        }

        val cts = CancellationTokenSource()
        fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
            .addOnSuccessListener { loc ->
                if (loc != null && loc.accuracy <= 40f && !Prefs.isFrozen(this)) {
                    processLocation(loc)
                }
                releaseWakeLock()
                scheduleNext()
            }
            .addOnFailureListener {
                releaseWakeLock()
                scheduleNext()
            }
    }

    private fun processLocation(loc: Location) {
        val nowMs = System.currentTimeMillis()
        val prev = lastRawLoc

        // Outlier / teleport spike filter (> 55 m/s ~ 200 km/h)
        if (prev != null) {
            val dtSec = ((nowMs - prev.time).coerceAtLeast(1000L)) / 1000.0
            val distM = prev.distanceTo(loc)
            if (distM / dtSec > 55.0 && loc.accuracy > 20f) {
                return
            }
        }

        val speedMps = when {
            loc.hasSpeed() && loc.speed > 0f -> loc.speed
            prev != null -> {
                val dt = ((nowMs - prev.time).coerceAtLeast(1000L)) / 1000f
                prev.distanceTo(loc) / dt
            }
            else -> 0f
        }

        val distFromPrev = prev?.distanceTo(loc) ?: 999f

        // Adaptive interval selection
        val nextInterval: Long
        val modeLabel: String
        when {
            speedMps >= 5.0f || distFromPrev >= 90f -> {
                nextInterval = INTERVAL_VEHICLE_MS
                modeLabel = "Transit • 12s"
            }
            speedMps >= 1.0f || distFromPrev >= 25f -> {
                nextInterval = INTERVAL_WALK_MS
                modeLabel = "Walking • 25s"
            }
            else -> {
                nextInterval = INTERVAL_STILL_MS
                modeLabel = "Still • 2m"
            }
        }

        // Bearing / corner detection: while moving fast, save immediately on >= 20 deg turn or >= 75m
        val turnedCorner = if (loc.hasBearing() && lastSavedBearing >= 0f && speedMps >= 1.5f) {
            val diff = abs(loc.bearing - lastSavedBearing)
            val angle = if (diff > 180f) 360f - diff else diff
            angle >= 20f
        } else false

        val shouldRecord = (nextInterval == INTERVAL_STILL_MS) ||
                (prev == null) ||
                turnedCorner ||
                distFromPrev >= 75f ||
                (nextInterval == INTERVAL_WALK_MS && distFromPrev >= 25f)

        if (shouldRecord) {
            db.recordFix(loc.latitude, loc.longitude, loc.accuracy, nowMs)
            if (loc.hasBearing()) lastSavedBearing = loc.bearing
            sendBroadcast(Intent(ACTION_TRAIL_UPDATED).setPackage(packageName))
        }

        lastRawLoc = loc.apply { time = nowMs }
        if (nextInterval != currentIntervalMs || Prefs.getModeLabel(this) != modeLabel) {
            currentIntervalMs = nextInterval
            Prefs.setModeLabel(this, modeLabel)
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIF_ID, buildNotification())
            sendBroadcast(Intent(ACTION_TRAIL_UPDATED).setPackage(packageName))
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
            "Adaptive GPS active (${Prefs.getModeLabel(this)})"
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
        motionSensor?.let { sensorManager?.cancelTriggerSensor(motionListener, it) }
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
