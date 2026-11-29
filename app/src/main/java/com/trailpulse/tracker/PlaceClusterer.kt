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

data class TimelineEntry(
    val isStop: Boolean,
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

    /**
     * Clusters only genuine stops (>= 3 min dwell) into place bubbles,
     * so high-frequency moving points draw smooth trails without cluttering roads.
     * Falls back to showing the latest point if no 3-min stop exists yet.
     */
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

    /**
     * Splits chronological points into separate trip polylines whenever there is a >30 min gap.
     */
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
     * Builds a human-readable chronological timeline of stops and transit legs for the Log view.
     */
    fun buildTimeline(
        points: List<TrailPoint>,
        namedPlaces: List<NamedPlace>,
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

        for (pt in points) {
            if (pt.dwellMinutes >= MIN_STOP_MINUTES) {
                flushTransit()
                entries.add(
                    TimelineEntry(
                        isStop = true,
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
                    if (pt.firstSeenMs - prev.lastSeenMs > TRIP_GAP_MS) {
                        flushTransit()
                        transitStart = pt
                        transitLast = pt
                    } else {
                        Location.distanceBetween(prev.latitude, prev.longitude, pt.latitude, pt.longitude, dist)
                        transitDistM += dist[0]
                        transitLast = pt
                    }
                }
            }
        }
        flushTransit()
        return entries.reversed() // Most recent first
    }
}
