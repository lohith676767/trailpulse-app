package com.trailpulse.tracker

import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.net.HttpURLConnection
import java.net.URL

object RoadSnapper {
    private const val CHUNK_SIZE = 75
    private const val CHUNK_OVERLAP = 5

    /**
     * High-accuracy OSRM Map Matching:
     * - Passes per-point GPS accuracy radiuses (15-50m) and Unix timestamps
     * - Splits long trips into overlapping 75-point chunks so zero corners are lost
     * - Persists snapped geometry in SQLite so snapped roads remain available offline
     */
    fun snapTrip(points: List<TrailPoint>, db: LocationDatabase): List<GeoPoint> {
        val raw = points.map { GeoPoint(it.latitude, it.longitude) }
        if (points.size < 2) return raw

        val key = "v3_${points.first().id}_${points.last().id}_${points.size}"
        db.getSnappedTrip(key)?.let { return it }

        val fullSnapped = mutableListOf<GeoPoint>()
        var startIdx = 0
        while (startIdx < points.size) {
            val endIdx = (startIdx + CHUNK_SIZE).coerceAtMost(points.size)
            val chunk = points.subList(startIdx, endIdx)
            val snappedChunk = snapChunk(chunk) ?: chunk.map { GeoPoint(it.latitude, it.longitude) }
            if (fullSnapped.isEmpty()) {
                fullSnapped.addAll(snappedChunk)
            } else {
                // Drop first point to avoid duplicate seam
                fullSnapped.addAll(snappedChunk.drop(1))
            }
            if (endIdx >= points.size) break
            startIdx = endIdx - CHUNK_OVERLAP
        }

        if (fullSnapped.size >= 2) {
            db.saveSnappedTrip(key, fullSnapped)
            return fullSnapped
        }
        return raw
    }

    private fun snapChunk(chunk: List<TrailPoint>): List<GeoPoint>? {
        if (chunk.size < 2) return null
        return try {
            val coords = chunk.joinToString(";") { "${it.longitude},${it.latitude}" }
            val radiuses = chunk.joinToString(";") {
                it.accuracy.coerceIn(15f, 50f).toInt().toString()
            }
            val timestamps = chunk.joinToString(";") {
                (it.firstSeenMs / 1000L).toString()
            }
            val url = URL(
                "https://router.project-osrm.org/match/v1/driving/$coords" +
                        "?geometries=geojson&overview=full&tidy=true&gaps=split" +
                        "&radiuses=$radiuses&timestamps=$timestamps"
            )
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "TrailPulseAndroid/1.3")
            }
            if (conn.responseCode != 200) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val json = JSONObject(body)
            val matchings = json.optJSONArray("matchings") ?: return null
            if (matchings.length() == 0) return null

            val snapped = mutableListOf<GeoPoint>()
            for (i in 0 until matchings.length()) {
                val geom = matchings.getJSONObject(i).optJSONObject("geometry") ?: continue
                val arr = geom.optJSONArray("coordinates") ?: continue
                for (j in 0 until arr.length()) {
                    val pair = arr.getJSONArray(j)
                    snapped.add(GeoPoint(pair.getDouble(1), pair.getDouble(0)))
                }
            }
            if (snapped.size >= 2) snapped else null
        } catch (_: Exception) {
            null
        }
    }
}
