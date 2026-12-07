package com.trailpulse.tracker

import android.content.Context

object Prefs {
    private const val FILE = "trailpulse_prefs"
    private const val KEY_ONBOARDED = "onboarded_permissions"
    private const val KEY_TRACKING = "tracking_enabled"
    private const val KEY_FROZEN = "location_frozen"
    private const val KEY_FROZEN_LAT = "frozen_lat"
    private const val KEY_FROZEN_LON = "frozen_lon"
    private const val KEY_SNAP_ROADS = "snap_roads"
    private const val KEY_HIDE_TOP = "hide_top_place"
    private const val KEY_MODE_LABEL = "mode_label"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isOnboarded(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_ONBOARDED, false)
    fun setOnboarded(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_ONBOARDED, v).apply()

    fun isTrackingEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_TRACKING, true)
    fun setTrackingEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_TRACKING, v).apply()

    fun isSnapRoadsEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_SNAP_ROADS, false)
    fun setSnapRoadsEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_SNAP_ROADS, v).apply()

    fun isHideTopEnabled(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_HIDE_TOP, false)
    fun setHideTopEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean(KEY_HIDE_TOP, v).apply()

    fun getModeLabel(ctx: Context): String = sp(ctx).getString(KEY_MODE_LABEL, "Still • 2m") ?: "Still • 2m"
    fun setModeLabel(ctx: Context, label: String) = sp(ctx).edit().putString(KEY_MODE_LABEL, label).apply()

    fun isFrozen(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_FROZEN, false)
    fun setFrozen(ctx: Context, frozen: Boolean, lat: Double? = null, lon: Double? = null) {
        val e = sp(ctx).edit().putBoolean(KEY_FROZEN, frozen)
        if (lat != null && lon != null) {
            e.putLong(KEY_FROZEN_LAT, java.lang.Double.doubleToRawLongBits(lat))
            e.putLong(KEY_FROZEN_LON, java.lang.Double.doubleToRawLongBits(lon))
        }
        e.apply()
    }

    fun getFrozenCoords(ctx: Context): Pair<Double, Double>? {
        val p = sp(ctx)
        if (!p.contains(KEY_FROZEN_LAT) || !p.contains(KEY_FROZEN_LON)) return null
        val lat = java.lang.Double.longBitsToDouble(p.getLong(KEY_FROZEN_LAT, 0L))
        val lon = java.lang.Double.longBitsToDouble(p.getLong(KEY_FROZEN_LON, 0L))
        return lat to lon
    }
}
