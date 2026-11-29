package com.trailpulse.tracker

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location

data class TrailPoint(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float,
    val firstSeenMs: Long,
    val lastSeenMs: Long
) {
    val dwellMinutes: Double
        get() = ((lastSeenMs - firstSeenMs).coerceAtLeast(0L)) / 60000.0
}

data class NamedPlace(
    val id: Long,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float
)

class LocationDatabase(context: Context) :
    SQLiteOpenHelper(context, "trailpulse.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE trail_points (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                accuracy REAL NOT NULL,
                first_seen_ms INTEGER NOT NULL,
                last_seen_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        createNamedPlacesTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createNamedPlacesTable(db)
        }
    }

    private fun createNamedPlacesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS named_places (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                latitude REAL NOT NULL,
                longitude REAL NOT NULL,
                radius_m REAL NOT NULL DEFAULT 60.0
            )
            """.trimIndent()
        )
    }

    @Synchronized
    fun recordFix(lat: Double, lon: Double, accuracy: Float, nowMs: Long) {
        val last = getLastPoint()
        if (last != null) {
            val results = FloatArray(1)
            Location.distanceBetween(last.latitude, last.longitude, lat, lon, results)
            val gapMs = nowMs - last.lastSeenMs
            // Merge consecutive stationary fixes within 25m and within 20 mins
            if (results[0] <= 25f && gapMs <= 20 * 60_000L) {
                val cv = ContentValues().apply {
                    put("last_seen_ms", nowMs)
                }
                writableDatabase.update(
                    "trail_points",
                    cv,
                    "id = ?",
                    arrayOf(last.id.toString())
                )
                return
            }
        }
        val cv = ContentValues().apply {
            put("latitude", lat)
            put("longitude", lon)
            put("accuracy", accuracy)
            put("first_seen_ms", nowMs)
            put("last_seen_ms", nowMs)
        }
        writableDatabase.insert("trail_points", null, cv)
    }

    @Synchronized
    fun insertRawPoint(lat: Double, lon: Double, accuracy: Float, firstSeenMs: Long, lastSeenMs: Long) {
        val cv = ContentValues().apply {
            put("latitude", lat)
            put("longitude", lon)
            put("accuracy", accuracy)
            put("first_seen_ms", firstSeenMs)
            put("last_seen_ms", lastSeenMs)
        }
        writableDatabase.insert("trail_points", null, cv)
    }

    @Synchronized
    fun savePlaceName(name: String, lat: Double, lon: Double, radiusMeters: Float = 60f) {
        val existing = getAllNamedPlaces()
        val dist = FloatArray(1)
        for (p in existing) {
            Location.distanceBetween(p.latitude, p.longitude, lat, lon, dist)
            if (dist[0] <= 50f) {
                val cv = ContentValues().apply { put("name", name) }
                writableDatabase.update("named_places", cv, "id = ?", arrayOf(p.id.toString()))
                return
            }
        }
        val cv = ContentValues().apply {
            put("name", name)
            put("latitude", lat)
            put("longitude", lon)
            put("radius_m", radiusMeters)
        }
        writableDatabase.insert("named_places", null, cv)
    }

    @Synchronized
    fun getAllNamedPlaces(): List<NamedPlace> {
        val out = mutableListOf<NamedPlace>()
        readableDatabase.rawQuery(
            "SELECT id, name, latitude, longitude, radius_m FROM named_places",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    NamedPlace(
                        id = c.getLong(0),
                        name = c.getString(1),
                        latitude = c.getDouble(2),
                        longitude = c.getDouble(3),
                        radiusMeters = c.getFloat(4)
                    )
                )
            }
        }
        return out
    }

    fun resolvePlaceName(lat: Double, lon: Double, namedPlaces: List<NamedPlace>): String? {
        val dist = FloatArray(1)
        var bestName: String? = null
        var bestDist = Float.MAX_VALUE
        for (p in namedPlaces) {
            Location.distanceBetween(p.latitude, p.longitude, lat, lon, dist)
            if (dist[0] <= p.radiusMeters && dist[0] < bestDist) {
                bestDist = dist[0]
                bestName = p.name
            }
        }
        return bestName
    }

    @Synchronized
    fun getLastPoint(): TrailPoint? {
        readableDatabase.rawQuery(
            "SELECT id, latitude, longitude, accuracy, first_seen_ms, last_seen_ms FROM trail_points ORDER BY id DESC LIMIT 1",
            null
        ).use { c ->
            if (c.moveToFirst()) {
                return TrailPoint(
                    id = c.getLong(0),
                    latitude = c.getDouble(1),
                    longitude = c.getDouble(2),
                    accuracy = c.getFloat(3),
                    firstSeenMs = c.getLong(4),
                    lastSeenMs = c.getLong(5)
                )
            }
        }
        return null
    }

    @Synchronized
    fun getPointsSince(sinceMs: Long): List<TrailPoint> {
        val out = mutableListOf<TrailPoint>()
        val cursor = if (sinceMs <= 0L) {
            readableDatabase.rawQuery(
                "SELECT id, latitude, longitude, accuracy, first_seen_ms, last_seen_ms FROM trail_points ORDER BY first_seen_ms ASC, id ASC",
                null
            )
        } else {
            readableDatabase.rawQuery(
                "SELECT id, latitude, longitude, accuracy, first_seen_ms, last_seen_ms FROM trail_points WHERE last_seen_ms >= ? ORDER BY first_seen_ms ASC, id ASC",
                arrayOf(sinceMs.toString())
            )
        }
        cursor.use { c ->
            while (c.moveToNext()) {
                out.add(
                    TrailPoint(
                        id = c.getLong(0),
                        latitude = c.getDouble(1),
                        longitude = c.getDouble(2),
                        accuracy = c.getFloat(3),
                        firstSeenMs = c.getLong(4),
                        lastSeenMs = c.getLong(5)
                    )
                )
            }
        }
        return out
    }
}
