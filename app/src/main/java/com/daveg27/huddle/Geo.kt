package com.daveg27.huddle

import android.content.Context
import android.location.Geocoder
import android.location.Location
import java.util.Locale

object Geo {
    fun distM(la1: Double, lo1: Double, la2: Double, lo2: Double): Float { val r = FloatArray(1); Location.distanceBetween(la1, lo1, la2, lo2, r); return r[0] }

    /** Street + town for a position. Blocking: call off the main thread. */
    @Suppress("DEPRECATION")
    fun name(ctx: Context, lat: Double, lon: Double): String? = try {
        val a = Geocoder(ctx, Locale.UK).getFromLocation(lat, lon, 1)?.firstOrNull()
        if (a == null) null else listOfNotNull(a.thoroughfare ?: a.featureName, a.locality ?: a.subAdminArea).distinct().joinToString(", ").ifBlank { null }
    } catch (_: Exception) { null }

    /** A saved place's name if inside one, otherwise the street name. Blocking. */
    fun describe(ctx: Context, lat: Double, lon: Double): String {
        val r = FloatArray(1)
        for (p in Place.listFromJson(Store(ctx).placesJson)) {
            Location.distanceBetween(lat, lon, p.lat, p.lon, r)
            if (r[0] <= p.radiusM) return p.name
        }
        return name(ctx, lat, lon) ?: "%.4f, %.4f".format(lat, lon)
    }
}
