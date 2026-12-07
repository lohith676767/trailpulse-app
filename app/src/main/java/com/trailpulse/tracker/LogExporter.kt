package com.trailpulse.tracker

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object LogExporter {

    private fun tsFile(): String =
        SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())

    private fun iso(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))

    fun exportCsv(context: Context, db: LocationDatabase): String {
        val points = db.getPointsSince(0L)
        val named = db.getAllNamedPlaces()
        val sb = StringBuilder()
        sb.appendLine("id,first_seen_ms,last_seen_ms,arrival_time,departure_time,dwell_min,latitude,longitude,accuracy_m,place_name")
        for (pt in points) {
            val place = db.resolvePlaceName(pt.latitude, pt.longitude, named) ?: ""
            val safePlace = place.replace(",", " ").replace("'", "")
            sb.appendLine(
                "${pt.id},${pt.firstSeenMs},${pt.lastSeenMs},${iso(pt.firstSeenMs)},${iso(pt.lastSeenMs)}," +
                        String.format(Locale.US, "%.1f,%.6f,%.6f,%.1f", pt.dwellMinutes, pt.latitude, pt.longitude, pt.accuracy) +
                        ",$safePlace"
            )
        }
        val filename = "TrailPulse_Log_${tsFile()}.csv"
        saveToDownloads(context, filename, "text/csv", sb.toString())
        return filename
    }

    fun exportGpx(context: Context, db: LocationDatabase): String {
        val points = db.getPointsSince(0L)
        val gpxFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("<?xml version='1.0' encoding='UTF-8'?>")
        sb.appendLine("<gpx version='1.1' creator='TrailPulse'>")
        sb.appendLine("  <trk><name>TrailPulse History</name><trkseg>")
        for (pt in points) {
            sb.appendLine(
                String.format(
                    Locale.US,
                    "    <trkpt lat='%.6f' lon='%.6f'><time>%s</time></trkpt>",
                    pt.latitude,
                    pt.longitude,
                    gpxFmt.format(Date(pt.firstSeenMs))
                )
            )
        }
        sb.appendLine("  </trkseg></trk>")
        sb.appendLine("</gpx>")
        val filename = "TrailPulse_Trail_${tsFile()}.gpx"
        saveToDownloads(context, filename, "application/gpx+xml", sb.toString())
        return filename
    }

    fun importCsv(context: Context, uri: Uri, db: LocationDatabase): Int {
        var imported = 0
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
            val lines = reader.readLines()
            for (line in lines.drop(1)) {
                val cols = line.split(",")
                if (cols.size >= 9) {
                    val firstMs = cols[1].toLongOrNull() ?: continue
                    val lastMs = cols[2].toLongOrNull() ?: continue
                    val lat = cols[6].toDoubleOrNull() ?: continue
                    val lon = cols[7].toDoubleOrNull() ?: continue
                    val acc = cols[8].toFloatOrNull() ?: 15f
                    if (db.insertRawPointIfMissing(lat, lon, acc, firstMs, lastMs)) {
                        imported++
                    }
                    if (cols.size >= 10 && cols[9].isNotBlank()) {
                        db.savePlaceName(cols[9].trim(), lat, lon)
                    }
                }
            }
        }
        return imported
    }

    private fun saveToDownloads(context: Context, filename: String, mime: String, content: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray()) }
            }
        } else {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
            File(dir, filename).writeText(content)
        }
    }
}
