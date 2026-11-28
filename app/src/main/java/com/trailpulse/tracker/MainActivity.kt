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
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var db: LocationDatabase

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
        binding.mapView.controller.setZoom(16.0)
    }

    private fun setupControls() {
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

    private fun renderTrail() {
        val points = db.getAllPoints()
        binding.tvStats.text = "${points.size} stops"
        binding.mapView.overlays.clear()
        if (points.isEmpty()) {
            binding.mapView.invalidate()
            return
        }

        val line = Polyline().apply {
            outlinePaint.color = Color.parseColor("#455A64")
            outlinePaint.strokeWidth = 8f
            setPoints(points.map { GeoPoint(it.latitude, it.longitude) })
        }
        binding.mapView.overlays.add(line)

        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        points.forEach { pt ->
            val color = ColorScale.colorForDwellMinutes(pt.dwellMinutes)
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(34, 34)
                setColor(color)
                setStroke(4, Color.WHITE)
            }
            val marker = Marker(binding.mapView).apply {
                position = GeoPoint(pt.latitude, pt.longitude)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = dot
                title = String.format(Locale.US, "Spent %.1f min", pt.dwellMinutes)
                snippet = "${fmt.format(Date(pt.firstSeenMs))} - ${fmt.format(Date(pt.lastSeenMs))} (±${pt.accuracy.toInt()}m)"
            }
            binding.mapView.overlays.add(marker)
        }

        val focus = if (Prefs.isFrozen(this)) {
            Prefs.getFrozenCoords(this)?.let { GeoPoint(it.first, it.second) }
        } else null
        val target = focus ?: GeoPoint(points.last().latitude, points.last().longitude)
        binding.mapView.controller.animateTo(target)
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
