package com.trailpulse.tracker

import org.json.JSONObject
import org.osmdroid.util.GeoPoint
import java.net.HttpURLConnection
import java.net.URL

object RoadSnapper {
    private val cache = HashMap<String, List<GeoPoint>>()

    /**
     * Snaps a trip polyline to OpenStreetMap roads via public OSRM Match API.
     * Falls back seamlessly to raw GPS points when offline or if matching fails.
     */
    fun snapTrip(points: List<TrailPoint>): List<GeoPoint> {
        val raw = points.map { GeoPoint(it.latitude, it.longitude) }
        if (points.size < 2) return raw

        val key = "${points.first().id}_${points.last().id}_${points.size}"
        cache[key]?.let { return it }

        // OSRM public server accepts up to 100 coordinates per request
        val sampled = if (points.size > 80) {
            val step = (points.size - 1).toDouble() / 79.0
            (0 until 80).map { points[(it * step).toInt()] }
        } else {
            points
        }

        return try {
            val coords = sampled.joinToString(";") { "${it.longitude},${it.latitude}" }
            val url = URL("https://router.project-osrm.org/match/v1/driving/$coords?geometries=geojson&overview=full")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "TrailPulseAndroid/1.2")
            }
            if (conn.responseCode != 200) {
                conn.disconnect()
                return raw
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val json = JSONObject(body)
            val matchings = json.optJSONArray("matchings") ?: return raw
            if (matchings.length() == 0) return raw

            val snapped = mutableListOf<GeoPoint>()
            for (i in 0 until matchings.length()) {
                val geom = matchings.getJSONObject(i).optJSONObject("geometry") ?: continue
                val arr = geom.optJSONArray("coordinates") ?: continue
                for (j in 0 until arr.length()) {
                    val pair = arr.getJSONArray(j)
                    snapped.add(GeoPoint(pair.getDouble(1), pair.getDouble(0)))
                }
            }
            if (snapped.size >= 2) {
                cache[key] = snapped
                snapped
            } else raw
        } catch (_: Exception) {
            raw
        }
    }
}
