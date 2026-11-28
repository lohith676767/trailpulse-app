package com.trailpulse.tracker

import android.graphics.Color
import kotlin.math.ln

object ColorScale {
    // 6-tier piecewise logarithmic breakpoints (in minutes):
    // 0m (<15m Blue) -> 15m (Teal) -> 60m (Green) -> 240m/4h (Amber) -> 720m/12h (Orange) -> 2880m/48h+ (Red)
    private val breakpointsMin = doubleArrayOf(0.0, 15.0, 60.0, 240.0, 720.0, 2880.0)
    private val stopColors = intArrayOf(
        Color.parseColor("#2196F3"), // Blue: <15m
        Color.parseColor("#00BFA5"), // Teal: 15m-1h (45m class)
        Color.parseColor("#4CAF50"), // Green: 1h-4h (movie / T. Nagar / outing)
        Color.parseColor("#FFC107"), // Amber: 4h-12h (college day)
        Color.parseColor("#FF6D00"), // Orange: 12h-48h (overnight / weekend)
        Color.parseColor("#D50000")  // Deep Red: 48h+ (home / multi-day trip)
    )

    fun colorForDwellMinutes(minutes: Double): Int {
        if (minutes <= breakpointsMin.first()) return stopColors.first()
        if (minutes >= breakpointsMin.last()) return stopColors.last()
        for (i in 0 until breakpointsMin.size - 1) {
            val lo = breakpointsMin[i]
            val hi = breakpointsMin[i + 1]
            if (minutes in lo..hi) {
                val frac = ((ln(minutes + 1.0) - ln(lo + 1.0)) /
                        (ln(hi + 1.0) - ln(lo + 1.0))).toFloat().coerceIn(0f, 1f)
                return lerpColor(stopColors[i], stopColors[i + 1], frac)
            }
        }
        return stopColors.last()
    }

    fun formatDuration(minutes: Double): String {
        val totalMin = minutes.toLong().coerceAtLeast(1L)
        val days = totalMin / 1440
        val hours = (totalMin % 1440) / 60
        val mins = totalMin % 60
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 && mins > 0 -> "${hours}h ${mins}m"
            hours > 0 -> "${hours}h"
            else -> "${mins}m"
        }
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
        return Color.rgb(r, g, bl)
    }
}
