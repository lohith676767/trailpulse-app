package com.trailpulse.tracker

import android.graphics.Color

object ColorScale {
    fun colorForDwellMinutes(minutes: Double): Int {
        val stops = intArrayOf(
            Color.parseColor("#2196F3"),
            Color.parseColor("#00BFA5"),
            Color.parseColor("#FFC107"),
            Color.parseColor("#FF5722"),
            Color.parseColor("#D50000")
        )
        val clamped = (minutes / 60.0).coerceIn(0.0, 1.0)
        val scaled = clamped * (stops.size - 1)
        val idx = scaled.toInt().coerceAtMost(stops.size - 2)
        val frac = (scaled - idx).toFloat()
        return lerpColor(stops[idx], stops[idx + 1], frac)
    }

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt()
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt()
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
        return Color.rgb(r, g, bl)
    }
}
