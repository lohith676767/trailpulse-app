package com.trailpulse.tracker

import android.graphics.Color
import kotlin.math.exp
import kotlin.math.ln

object ColorScale {
    val spectrumColors = intArrayOf(
        Color.parseColor("#2196F3"), // Blue (lowest relative dwell)
        Color.parseColor("#00BFA5"), // Teal
        Color.parseColor("#4CAF50"), // Green
        Color.parseColor("#FFC107"), // Amber
        Color.parseColor("#FF6D00"), // Orange
        Color.parseColor("#D50000")  // Deep Red (highest relative dwell)
    )

    /**
     * Continuous relative logarithmic color mapping across [minMinutes, maxMinutes].
     * Adapts automatically whether maxMinutes is 45m (Today) or 500h (All-Time).
     */
    fun colorForRelativeMinutes(minutes: Double, minMinutes: Double, maxMinutes: Double): Int {
        val lo = ln(minMinutes.coerceAtLeast(1.0) + 1.0)
        val hi = ln(maxMinutes.coerceAtLeast(minMinutes + 1.0) + 1.0)
        val cur = ln(minutes.coerceAtLeast(1.0) + 1.0)
        val frac = ((cur - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f)

        val scaled = frac * (spectrumColors.size - 1)
        val idx = scaled.toInt().coerceAtMost(spectrumColors.size - 2)
        val localT = (scaled - idx).coerceIn(0f, 1f)
        return lerpColor(spectrumColors[idx], spectrumColors[idx + 1], localT)
    }

    /**
     * Returns 5 evenly spaced logarithmic tick labels for the legend bar.
     */
    fun tickLabels(minMinutes: Double, maxMinutes: Double): List<String> {
        val lo = ln(minMinutes.coerceAtLeast(1.0) + 1.0)
        val hi = ln(maxMinutes.coerceAtLeast(minMinutes + 1.0) + 1.0)
        return listOf(0.0, 0.25, 0.50, 0.75, 1.0).map { p ->
            val v = exp(lo + (hi - lo) * p) - 1.0
            formatDuration(v)
        }
    }

    fun formatDuration(minutes: Double): String {
        val totalMin = minutes.toLong().coerceAtLeast(1L)
        val days = totalMin / 1440
        val hours = (totalMin % 1440) / 60
        val mins = totalMin % 60
        return when {
            days >= 7 -> "${days}d"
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
