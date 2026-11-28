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

class LocationDatabase(context: Context) :
    SQLiteOpenHelper(context, "trailpulse.db", null, 1) {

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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    @Synchronized
    fun recordFix(lat: Double, lon: Double, accuracy: Float, nowMs: Long) {
        val last = getLastPoint()
        if (last != null) {
            val results = FloatArray(1)
            Location.distanceBetween(last.latitude, last.longitude, lat, lon, results)
            if (results[0] <= 25f) {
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
    fun getAllPoints(): List<TrailPoint> {
        val out = mutableListOf<TrailPoint>()
        readableDatabase.rawQuery(
            "SELECT id, latitude, longitude, accuracy, first_seen_ms, last_seen_ms FROM trail_points ORDER BY id ASC",
            null
        ).use { c ->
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
