package com.trailpulse.tracker

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.trailpulse.tracker.databinding.ActivityMainBinding
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ln

class MainActivity : AppCompatActivity() {

    private enum class TimeRange { TODAY, DAYS_7, DAYS_30, ALL }

    private lateinit var binding: ActivityMainBinding
    private lateinit var db: LocationDatabase
    private var selectedRange = TimeRange.TODAY
    private var hasCenteredOnce = false

    private val trailReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            renderTrail()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val fineGranted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (fineGranted) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(
                    this, Manifest.permission.ACCESS_BACKGROUND_LOCATION
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                bgPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            } else {
                completeOnboardingAndStart()
            }
        }
    }

    private val bgPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        completeOnboardingAndStart()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue = packageName
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = LocationDatabase(this)
        setupMap()
        setupControls()

        if (!Prefs.isOnboarded(this)) {
            requestInitialPermissionsOnce()
        } else if (Prefs.isTrackingEnabled(this)) {
            startTrackingService()
        }
        updateUiState()
        renderTrail()
    }

    private fun setupMap() {
        binding.mapView.setTileSource(TileSourceFactory.MAPNIK)
        binding.mapView.setMultiTouchControls(true)
        binding.mapView.controller.setZoom(15.0)
    }

    private fun setupControls() {
        binding.rangeToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            selectedRange = when (checkedId) {
                R.id.btnRangeToday -> TimeRange.TODAY
                R.id.btnRange7d -> TimeRange.DAYS_7
                R.id.btnRange30d -> TimeRange.DAYS_30
                else -> TimeRange.ALL
            }
            renderTrail()
        }

        binding.btnFreeze.setOnClickListener {
            val nextFrozen = !Prefs.isFrozen(this)
            if (nextFrozen) {
                val last = db.getLastPoint()
                Prefs.setFrozen(this, true, last?.latitude, last?.longitude)
            } else {
                Prefs.setFrozen(this, false)
            }
            if (Prefs.isTrackingEnabled(this)) startTrackingService()
            updateUiState()
            renderTrail()
        }

        binding.btnToggleTracking.setOnClickListener {
            val nextTracking = !Prefs.isTrackingEnabled(this)
            Prefs.setTrackingEnabled(this, nextTracking)
            if (nextTracking) {
                startTrackingService()
            } else {
                stopService(Intent(this, LocationTrackingService::class.java))
            }
            updateUiState()
        }
    }

    private fun requestInitialPermissionsOnce() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun completeOnboardingAndStart() {
        Prefs.setOnboarded(this, true)
        Prefs.setTrackingEnabled(this, true)
        startTrackingService()
        updateUiState()
    }

    private fun startTrackingService() {
        ContextCompat.startForegroundService(
            this,
            Intent(this, LocationTrackingService::class.java)
        )
    }

    private fun updateUiState() {
        val tracking = Prefs.isTrackingEnabled(this)
        val frozen = Prefs.isFrozen(this)
        binding.tvStatus.text = when {
            !tracking -> "Tracking Stopped"
            frozen -> "Location Frozen (Paused)"
            else -> "Tracking Active (Every 2 min)"
        }
        binding.btnFreeze.text = if (frozen) "Unfreeze Location" else "Freeze Location"
        binding.btnToggleTracking.text = if (tracking) "Stop Tracking" else "Start Tracking"
        binding.btnToggleTracking.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (tracking) "#D32F2F" else "#2E7D32")
        )
    }

    private fun cutoffForRange(range: TimeRange): Long {
        val now = System.currentTimeMillis()
        return when (range) {
            TimeRange.TODAY -> Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            TimeRange.DAYS_7 -> now - 7L * 24 * 60 * 60_000L
            TimeRange.DAYS_30 -> now - 30L * 24 * 60 * 60_000L
            TimeRange.ALL -> 0L
        }
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    private fun renderTrail() {
        val points = db.getPointsSince(cutoffForRange(selectedRange))
        val places = PlaceClusterer.clusterPlaces(points)
        val totalMin = places.sumOf { it.totalMinutes }
        binding.tvStats.text = if (places.isEmpty()) {
            "0 places"
        } else {
            "${places.size} places • ${ColorScale.formatDuration(totalMin)}"
        }

        binding.mapView.overlays.clear()
        if (points.isEmpty()) {
            binding.mapView.invalidate()
            return
        }

        // Draw semi-transparent trip lines so frequent commute corridors stack darker
        val trips = PlaceClusterer.splitIntoTrips(points)
        for (trip in trips) {
            val line = Polyline().apply {
                outlinePaint.color = Color.argb(95, 38, 50, 56)
                outlinePaint.strokeWidth = 7f
                setPoints(trip.map { GeoPoint(it.latitude, it.longitude) })
            }
            binding.mapView.overlays.add(line)
        }

        // Draw clustered places: color = log dwell time, size = repeat visit count
        val fmt = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
        places.sortedBy { it.totalMinutes }.forEach { place ->
            val color = ColorScale.colorForDwellMinutes(place.totalMinutes)
            val diameterDp = (13f + (ln(place.visitCount.toDouble()).toFloat() * 5.5f)).coerceAtMost(30f)
            val sizePx = dp(diameterDp)
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(sizePx, sizePx)
                setColor(color)
                setStroke(dp(2f), Color.WHITE)
            }
            val visitLabel = if (place.visitCount == 1) "1 visit" else "${place.visitCount} visits"
            val marker = Marker(binding.mapView).apply {
                position = GeoPoint(place.latitude, place.longitude)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = dot
                title = "${ColorScale.formatDuration(place.totalMinutes)} • $visitLabel"
                snippet = "Avg ${ColorScale.formatDuration(place.avgMinutesPerVisit)}/visit • Last: ${fmt.format(Date(place.lastSeenMs))} (±${place.bestAccuracy.toInt()}m)"
            }
            binding.mapView.overlays.add(marker)
        }

        if (!hasCenteredOnce) {
            val focus = if (Prefs.isFrozen(this)) {
                Prefs.getFrozenCoords(this)?.let { GeoPoint(it.first, it.second) }
            } else null
            val target = focus ?: GeoPoint(points.last().latitude, points.last().longitude)
            binding.mapView.controller.animateTo(target)
            hasCenteredOnce = true
        }
        binding.mapView.invalidate()
    }

    override fun onResume() {
        super.onResume()
        binding.mapView.onResume()
        ContextCompat.registerReceiver(
            this,
            trailReceiver,
            IntentFilter(LocationTrackingService.ACTION_TRAIL_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        renderTrail()
    }

    override fun onPause() {
        super.onPause()
        binding.mapView.onPause()
        unregisterReceiver(trailReceiver)
    }
}
