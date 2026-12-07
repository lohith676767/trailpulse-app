package com.trailpulse.tracker

import android.location.Location

data class ClusteredPlace(
    val latitude: Double,
    val longitude: Double,
    val totalMinutes: Double,
    val visitCount: Int,
    val lastSeenMs: Long,
    val bestAccuracy: Float,
    val label: String?
) {
    val avgMinutesPerVisit: Double
        get() = if (visitCount > 0) totalMinutes / visitCount else totalMinutes
}

data class UnloggedJump(
    val fromLat: Double,
    val fromLon: Double,
    val toLat: Double,
    val toLon: Double,
    val startMs: Long,
    val endMs: Long,
    val distanceKm: Double,
    val hadPowerEvent: Boolean
) {
    val gapMinutes: Double
        get() = ((endMs - startMs).coerceAtLeast(0L)) / 60000.0
}

data class TimelineEntry(
    val isStop: Boolean,
    val isGap: Boolean,
    val startMs: Long,
    val endMs: Long,
    val durationMin: Double,
    val latitude: Double,
    val longitude: Double,
    val distanceKm: Double,
    val label: String?
)

object PlaceClusterer {
    private const val CLUSTER_RADIUS_METERS = 40f
    private const val TRIP_GAP_MS = 30 * 60_000L
    private const val MIN_STOP_MINUTES = 3.0
    private const val JUMP_MIN_DISTANCE_M = 150f

    fun clusterStops(
        points: List<TrailPoint>,
        namedPlaces: List<NamedPlace>,
        db: LocationDatabase
    ): List<ClusteredPlace> {
        if (points.isEmpty()) return emptyList()

        val stopPoints = points.filter { it.dwellMinutes >= MIN_STOP_MINUTES }
            .ifEmpty { listOf(points.last()) }

        data class MutableCluster(
            var sumLat: Double,
            var sumLon: Double,
            var count: Int,
            var totalMin: Double,
            var visits: Int,
            var lastSeenMs: Long,
            var bestAcc: Float
        ) {
            fun centerLat() = sumLat / count
            fun centerLon() = sumLon / count
        }

        val clusters = mutableListOf<MutableCluster>()
        var prevClusterIndex = -1
        val dist = FloatArray(1)

        for (pt in stopPoints) {
            val ptMin = maxOf(2.0, pt.dwellMinutes)
            var matchedIdx = -1
            var bestDist = Float.MAX_VALUE
            for (i in clusters.indices) {
                val c = clusters[i]
                Location.distanceBetween(c.centerLat(), c.centerLon(), pt.latitude, pt.longitude, dist)
                if (dist[0] <= CLUSTER_RADIUS_METERS && dist[0] < bestDist) {
                    bestDist = dist[0]
                    matchedIdx = i
                }
            }

            if (matchedIdx >= 0) {
                val c = clusters[matchedIdx]
                c.sumLat += pt.latitude
                c.sumLon += pt.longitude
                c.count += 1
                c.totalMin += ptMin
                if (matchedIdx != prevClusterIndex || (pt.firstSeenMs - c.lastSeenMs) > TRIP_GAP_MS) {
                    c.visits += 1
                }
                if (pt.lastSeenMs > c.lastSeenMs) c.lastSeenMs = pt.lastSeenMs
                if (pt.accuracy < c.bestAcc) c.bestAcc = pt.accuracy
                prevClusterIndex = matchedIdx
            } else {
                clusters.add(
                    MutableCluster(
                        sumLat = pt.latitude,
                        sumLon = pt.longitude,
                        count = 1,
                        totalMin = ptMin,
                        visits = 1,
                        lastSeenMs = pt.lastSeenMs,
                        bestAcc = pt.accuracy
                    )
                )
                prevClusterIndex = clusters.lastIndex
            }
        }

        return clusters.map { c ->
            val lat = c.centerLat()
            val lon = c.centerLon()
            ClusteredPlace(
                latitude = lat,
                longitude = lon,
                totalMinutes = c.totalMin,
                visitCount = c.visits,
                lastSeenMs = c.lastSeenMs,
                bestAccuracy = c.bestAcc,
                label = db.resolvePlaceName(lat, lon, namedPlaces)
            )
        }
    }

    fun splitIntoTrips(points: List<TrailPoint>): List<List<TrailPoint>> {
        if (points.size < 2) return emptyList()
        val trips = mutableListOf<MutableList<TrailPoint>>()
        var current = mutableListOf(points.first())
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            if (curr.firstSeenMs - prev.lastSeenMs > TRIP_GAP_MS) {
                if (current.size >= 2) trips.add(current)
                current = mutableListOf(curr)
            } else {
                current.add(curr)
            }
        }
        if (current.size >= 2) trips.add(current)
        return trips
    }

    /**
     * Detects gaps > 30 mins where the phone powered off / tracking stopped at one place
     * and resumed > 150m away at another place.
     */
    fun detectUnloggedJumps(points: List<TrailPoint>, powerEvents: List<PowerEvent>): List<UnloggedJump> {
        if (points.size < 2) return emptyList()
        val jumps = mutableListOf<UnloggedJump>()
        val dist = FloatArray(1)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val gapMs = curr.firstSeenMs - prev.lastSeenMs
            if (gapMs > TRIP_GAP_MS) {
                Location.distanceBetween(prev.latitude, prev.longitude, curr.latitude, curr.longitude, dist)
                if (dist[0] >= JUMP_MIN_DISTANCE_M) {
                    val hadPower = powerEvents.any { it.timestampMs in prev.lastSeenMs..curr.firstSeenMs }
                    jumps.add(
                        UnloggedJump(
                            fromLat = prev.latitude,
                            fromLon = prev.longitude,
                            toLat = curr.latitude,
                            toLon = curr.longitude,
                            startMs = prev.lastSeenMs,
                            endMs = curr.firstSeenMs,
                            distanceKm = dist[0] / 1000.0,
                            hadPowerEvent = hadPower
                        )
                    )
                }
            }
        }
        return jumps
    }

    fun totalTrackedDistanceKm(points: List<TrailPoint>): Double {
        if (points.size < 2) return 0.0
        var meters = 0.0
        val dist = FloatArray(1)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            if (curr.firstSeenMs - prev.lastSeenMs <= TRIP_GAP_MS) {
                Location.distanceBetween(prev.latitude, prev.longitude, curr.latitude, curr.longitude, dist)
                meters += dist[0]
            }
        }
        return meters / 1000.0
    }

    fun buildTimeline(
        points: List<TrailPoint>,
        namedPlaces: List<NamedPlace>,
        powerEvents: List<PowerEvent>,
        db: LocationDatabase
    ): List<TimelineEntry> {
        if (points.isEmpty()) return emptyList()
        val entries = mutableListOf<TimelineEntry>()
        var transitStart: TrailPoint? = null
        var transitLast: TrailPoint? = null
        var transitDistM = 0.0
        val dist = FloatArray(1)

        fun flushTransit() {
            val start = transitStart
            val end = transitLast
            if (start != null && end != null) {
                val durMin = maxOf(1.0, (end.lastSeenMs - start.firstSeenMs) / 60000.0)
                entries.add(
                    TimelineEntry(
                        isStop = false,
                        isGap = false,
                        startMs = start.firstSeenMs,
                        endMs = end.lastSeenMs,
                        durationMin = durMin,
                        latitude = end.latitude,
                        longitude = end.longitude,
                        distanceKm = transitDistM / 1000.0,
                        label = "Transit"
                    )
                )
            }
            transitStart = null
            transitLast = null
            transitDistM = 0.0
        }

        var prevPoint: TrailPoint? = null
        for (pt in points) {
            if (prevPoint != null && (pt.firstSeenMs - prevPoint.lastSeenMs) > TRIP_GAP_MS) {
                flushTransit()
                Location.distanceBetween(prevPoint.latitude, prevPoint.longitude, pt.latitude, pt.longitude, dist)
                if (dist[0] >= JUMP_MIN_DISTANCE_M) {
                    val hadPower = powerEvents.any { it.timestampMs in prevPoint!!.lastSeenMs..pt.firstSeenMs }
                    entries.add(
                        TimelineEntry(
                            isStop = false,
                            isGap = true,
                            startMs = prevPoint.lastSeenMs,
                            endMs = pt.firstSeenMs,
                            durationMin = (pt.firstSeenMs - prevPoint.lastSeenMs) / 60000.0,
                            latitude = pt.latitude,
                            longitude = pt.longitude,
                            distanceKm = dist[0] / 1000.0,
                            label = if (hadPower) "Phone Off / Rebooted" else "Tracking Gap / Paused"
                        )
                    )
                }
            }

            if (pt.dwellMinutes >= MIN_STOP_MINUTES) {
                flushTransit()
                entries.add(
                    TimelineEntry(
                        isStop = true,
                        isGap = false,
                        startMs = pt.firstSeenMs,
                        endMs = pt.lastSeenMs,
                        durationMin = pt.dwellMinutes,
                        latitude = pt.latitude,
                        longitude = pt.longitude,
                        distanceKm = 0.0,
                        label = db.resolvePlaceName(pt.latitude, pt.longitude, namedPlaces)
                    )
                )
            } else {
                if (transitStart == null) {
                    transitStart = pt
                    transitLast = pt
                } else {
                    val prev = transitLast!!
                    Location.distanceBetween(prev.latitude, prev.longitude, pt.latitude, pt.longitude, dist)
                    transitDistM += dist[0]
                    transitLast = pt
                }
            }
            prevPoint = pt
        }
        flushTransit()
        return entries.reversed()
    }
}
