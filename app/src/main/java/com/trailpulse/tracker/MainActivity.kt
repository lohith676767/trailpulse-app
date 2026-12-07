package com.trailpulse.tracker

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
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
    private var renderVersion = 0

    private val trailReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateUiState()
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

    private val importCsvLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val count = LogExporter.importCsv(this, uri, db)
            Toast.makeText(this, "Imported $count new trail records", Toast.LENGTH_LONG).show()
            renderTrail()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue = packageName
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        db = LocationDatabase(this)
        setupMap()
        setupLegendGradient()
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

    private fun setupLegendGradient() {
        val grad = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            ColorScale.spectrumColors
        ).apply {
            cornerRadius = dp(5f).toFloat()
        }
        binding.gradientLegendBar.background = grad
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

        binding.btnLog.setOnClickListener { showTimelineLogDialog() }

        binding.btnSnapRoads.setOnClickListener {
            val next = !Prefs.isSnapRoadsEnabled(this)
            Prefs.setSnapRoadsEnabled(this, next)
            updateUiState()
            renderTrail()
        }

        binding.btnHideTop.setOnClickListener {
            val next = !Prefs.isHideTopEnabled(this)
            Prefs.setHideTopEnabled(this, next)
            updateUiState()
            renderTrail()
        }

        binding.fabCenter.setOnClickListener {
            val last = db.getLastPoint()
            if (last != null) {
                binding.mapView.controller.animateTo(GeoPoint(last.latitude, last.longitude))
            }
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
        val snap = Prefs.isSnapRoadsEnabled(this)
        val hideTop = Prefs.isHideTopEnabled(this)

        binding.tvStatus.text = when {
            !tracking -> "Tracking Stopped"
            frozen -> "Location Frozen (Paused)"
            else -> "Active • ${Prefs.getModeLabel(this)}"
        }
        binding.btnSnapRoads.text = if (snap) "Roads: ON" else "Roads: OFF"
        binding.btnHideTop.text = if (hideTop) "Hide #1: ON" else "Hide #1: OFF"
        binding.btnFreeze.text = if (frozen) "Unfreeze" else "Freeze"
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
        val myVersion = ++renderVersion
        val sinceMs = cutoffForRange(selectedRange)
        val points = db.getPointsSince(sinceMs)
        val namedPlaces = db.getAllNamedPlaces()
        val powerEvents = db.getPowerEventsSince(sinceMs)
        var stops = PlaceClusterer.clusterStops(points, namedPlaces, db)

        if (Prefs.isHideTopEnabled(this) && stops.size > 1) {
            val topPlace = stops.maxByOrNull { it.totalMinutes }
            stops = stops.filter { it !== topPlace }
        }

        val totalMin = stops.sumOf { it.totalMinutes }
        val distKm = PlaceClusterer.totalTrackedDistanceKm(points)
        binding.tvStats.text = if (stops.isEmpty()) {
            "0 stops"
        } else {
            String.format(Locale.US, "%d stops • %s • %.1f km", stops.size, ColorScale.formatDuration(totalMin), distKm)
        }

        // Update dynamic relative legend ticks
        val minMin = stops.minOfOrNull { it.totalMinutes } ?: 3.0
        val maxMin = stops.maxOfOrNull { it.totalMinutes } ?: 60.0
        val ticks = ColorScale.tickLabels(minMin, maxMin)
        binding.tvTick0.text = ticks[0]
        binding.tvTick1.text = ticks[1]
        binding.tvTick2.text = ticks[2]
        binding.tvTick3.text = ticks[3]
        binding.tvTick4.text = ticks[4]

        val trips = PlaceClusterer.splitIntoTrips(points)
        val jumps = PlaceClusterer.detectUnloggedJumps(points, powerEvents)
        val snapRoads = Prefs.isSnapRoadsEnabled(this)

        val rawGeos = trips.map { trip -> trip.map { GeoPoint(it.latitude, it.longitude) } }
        drawMapOverlays(points, rawGeos, jumps, stops, minMin, maxMin)

        if (snapRoads && trips.isNotEmpty()) {
            Thread {
                val snappedGeos = trips.map { trip -> RoadSnapper.snapTrip(trip, db) }
                runOnUiThread {
                    if (myVersion == renderVersion) {
                        drawMapOverlays(points, snappedGeos, jumps, stops, minMin, maxMin)
                    }
                }
            }.start()
        }
    }

    private fun drawMapOverlays(
        points: List<TrailPoint>,
        tripPolylines: List<List<GeoPoint>>,
        jumps: List<UnloggedJump>,
        stops: List<ClusteredPlace>,
        minMinutes: Double,
        maxMinutes: Double
    ) {
        binding.mapView.overlays.clear()
        if (points.isEmpty()) {
            binding.mapView.invalidate()
            return
        }

        // 1. Dashed gray lines for phone-off / tracking-gap jumps
        val fmt = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
        for (jump in jumps) {
            val dashed = Polyline().apply {
                outlinePaint.color = Color.argb(145, 107, 114, 128)
                outlinePaint.strokeWidth = 5f
                outlinePaint.pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f)
                setPoints(listOf(GeoPoint(jump.fromLat, jump.fromLon), GeoPoint(jump.toLat, jump.toLon)))
                title = if (jump.hadPowerEvent) "Phone Off / Reboot Gap" else "Unlogged Jump"
                snippet = String.format(
                    Locale.US,
                    "%s (%s, %.1f km)",
                    fmt.format(Date(jump.startMs)),
                    ColorScale.formatDuration(jump.gapMinutes),
                    jump.distanceKm
                )
            }
            binding.mapView.overlays.add(dashed)
        }

        // 2. Tracked transit polylines
        for (geoPts in tripPolylines) {
            if (geoPts.size < 2) continue
            val line = Polyline().apply {
                outlinePaint.color = Color.argb(115, 30, 64, 175)
                outlinePaint.strokeWidth = 7f
                setPoints(geoPts)
            }
            binding.mapView.overlays.add(line)
        }

        // 3. Relative-scaled stop bubbles (color = relative log dwell time, size = relative repeat visits)
        val maxVisits = (stops.maxOfOrNull { it.visitCount } ?: 1).coerceAtLeast(2)
        stops.sortedBy { it.totalMinutes }.forEach { place ->
            val color = ColorScale.colorForRelativeMinutes(place.totalMinutes, minMinutes, maxMinutes)
            val visitRatio = (ln(place.visitCount.toDouble() + 1.0) / ln(maxVisits.toDouble() + 1.0)).toFloat().coerceIn(0f, 1f)
            val diameterDp = 12f + visitRatio * 20f
            val sizePx = dp(diameterDp)
            val dot = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(sizePx, sizePx)
                setColor(color)
                setStroke(dp(2f), Color.WHITE)
            }
            val visitLabel = if (place.visitCount == 1) "1 visit" else "${place.visitCount} visits"
            val namePrefix = if (!place.label.isNullOrBlank()) "${place.label} • " else ""
            val marker = Marker(binding.mapView).apply {
                position = GeoPoint(place.latitude, place.longitude)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                icon = dot
                title = "$namePrefix${ColorScale.formatDuration(place.totalMinutes)} ($visitLabel)"
                snippet = "Avg ${ColorScale.formatDuration(place.avgMinutesPerVisit)}/visit • Last: ${fmt.format(Date(place.lastSeenMs))} (±${place.bestAccuracy.toInt()}m)"
                setOnMarkerClickListener { m, _ ->
                    if (m.isInfoWindowShown) {
                        showNamePlaceDialog(place)
                    } else {
                        m.showInfoWindow()
                    }
                    true
                }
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

    private fun showNamePlaceDialog(place: ClusteredPlace) {
        val input = EditText(this).apply {
            hint = "e.g., Home, College, T. Nagar, PVR"
            setText(place.label ?: "")
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Name This Place")
            .setMessage(
                String.format(
                    Locale.US,
                    "%.5f, %.5f • %s total (%d visits)",
                    place.latitude,
                    place.longitude,
                    ColorScale.formatDuration(place.totalMinutes),
                    place.visitCount
                )
            )
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    db.savePlaceName(name, place.latitude, place.longitude)
                    renderTrail()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showTimelineLogDialog() {
        val sinceMs = cutoffForRange(selectedRange)
        val points = db.getPointsSince(sinceMs)
        val named = db.getAllNamedPlaces()
        val powerEvents = db.getPowerEventsSince(sinceMs)
        val entries = PlaceClusterer.buildTimeline(points, named, powerEvents, db)
        val stops = PlaceClusterer.clusterStops(points, named, db)
        val topPlaces = stops.sortedByDescending { it.totalMinutes }.take(3)
        val distKm = PlaceClusterer.totalTrackedDistanceKm(points)

        val dayFmt = SimpleDateFormat("MMM d", Locale.getDefault())
        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

        val headerLines = mutableListOf<String>()
        headerLines.add(String.format(Locale.US, "📊 Summary: %d stops • %.1f km tracked", stops.size, distKm))
        topPlaces.forEachIndexed { idx, p ->
            val lbl = p.label ?: String.format(Locale.US, "%.4f, %.4f", p.latitude, p.longitude)
            headerLines.add("   #${idx + 1} $lbl — ${ColorScale.formatDuration(p.totalMinutes)} (${p.visitCount}x)")
        }

        val logLines = if (entries.isEmpty()) {
            listOf("No records in this time range yet.")
        } else {
            entries.map { e ->
                val day = dayFmt.format(Date(e.startMs))
                val range = "${timeFmt.format(Date(e.startMs))}–${timeFmt.format(Date(e.endMs))}"
                val dur = ColorScale.formatDuration(e.durationMin)
                when {
                    e.isGap -> String.format(Locale.US, "🔌 %s • %s (%s)\n     %s • %.1f km jump", day, range, dur, e.label ?: "Gap", e.distanceKm)
                    e.isStop -> {
                        val where = e.label ?: String.format(Locale.US, "%.4f, %.4f", e.latitude, e.longitude)
                        "📍 $day • $range ($dur)\n     $where"
                    }
                    else -> String.format(Locale.US, "🚌 %s • %s (%s)\n     Transit • %.1f km", day, range, dur, e.distanceKm)
                }
            }
        }

        val items = (headerLines + logLines).toTypedArray()

        MaterialAlertDialogBuilder(this)
            .setTitle("Log & Insights (${entries.size})")
            .setItems(items, null)
            .setPositiveButton("Export CSV") { _, _ ->
                val file = LogExporter.exportCsv(this, db)
                Toast.makeText(this, "Saved to Downloads/$file", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Export GPX") { _, _ ->
                val file = LogExporter.exportGpx(this, db)
                Toast.makeText(this, "Saved to Downloads/$file", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Import CSV") { _, _ ->
                importCsvLauncher.launch(arrayOf("text/*", "*/*"))
            }
            .show()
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
        updateUiState()
        renderTrail()
    }

    override fun onPause() {
        super.onPause()
        binding.mapView.onPause()
        unregisterReceiver(trailReceiver)
    }
}
