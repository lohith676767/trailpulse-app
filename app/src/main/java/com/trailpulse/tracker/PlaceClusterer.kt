package com.trailpulse.tracker

import android.location.Location

data class ClusteredPlace(
    val latitude: Double,
    val longitude: Double,
    val totalMinutes: Double,
    val visitCount: Int,
    val lastSeenMs: Long,
    val bestAccuracy: Float
) {
    val avgMinutesPerVisit: Double
        get() = if (visitCount > 0) totalMinutes / visitCount else totalMinutes
}

object PlaceClusterer {
    private const val CLUSTER_RADIUS_METERS = 40f
    private const val TRIP_GAP_MS = 30 * 60_000L

    /**
     * Groups repeat visits within 40m into unified places with cumulative dwell time
     * and repeat visit counts.
     */
    fun clusterPlaces(points: List<TrailPoint>): List<ClusteredPlace> {
        if (points.isEmpty()) return emptyList()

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

        for (pt in points) {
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
                c.totalMin += pt.dwellMinutes
                // Count a new visit if user left and returned, or gap > 30 mins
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
                        totalMin = pt.dwellMinutes,
                        visits = 1,
                        lastSeenMs = pt.lastSeenMs,
                        bestAcc = pt.accuracy
                    )
                )
                prevClusterIndex = clusters.lastIndex
            }
        }

        return clusters.map { c ->
            ClusteredPlace(
                latitude = c.centerLat(),
                longitude = c.centerLon(),
                totalMinutes = c.totalMin,
                visitCount = c.visits,
                lastSeenMs = c.lastSeenMs,
                bestAccuracy = c.bestAcc
            )
        }
    }

    /**
     * Splits chronological points into separate trip polylines whenever there is a >30 min gap,
     * so repeated routes visually stack darker via alpha blending without jumping across days.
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
}
