package com.daveg27.huddle

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.Location
import androidx.core.app.NotificationCompat
import com.daveg27.huddle.ui.MainActivity
import java.util.Calendar

/** Sunday evening: a summary of the family's week (drives, miles, driving score, time at places). */
object Weekly {

    private fun weekKey(): String {
        val c = Calendar.getInstance()
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.WEEK_OF_YEAR)}"
    }

    suspend fun maybeSend(ctx: Context) {
        val s = Store(ctx)
        if (!s.inFamily || !s.weeklySummary) return
        val c = Calendar.getInstance()
        if (c.get(Calendar.DAY_OF_WEEK) != Calendar.SUNDAY || c.get(Calendar.HOUR_OF_DAY) < 18) return
        if (s.lastWeekly == weekKey()) return
        val text = build(ctx)
        s.lastWeekly = weekKey()
        if (text.isBlank()) return
        val open = PendingIntent.getActivity(ctx, 77, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, LocationService.ALERTS).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("${s.familyName.ifBlank { "Family" }}: your week").setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(open).build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(7777, n) } catch (_: Exception) { }
    }

    /** One line per person, e.g. "Dave: 132 mi in 9 drives (score 91) · Home 98 h, Work 41 h". */
    suspend fun build(ctx: Context): String {
        val members = Cloud.fetchBlocking(ctx) ?: Member.listFromJson(Store(ctx).membersJson)
        val places = Place.listFromJson(Store(ctx).placesJson)
        val since = System.currentTimeMillis() - 7 * 86_400_000L
        val lines = ArrayList<String>()
        var famMiles = 0.0
        for (m in members) {
            val parts = ArrayList<String>()
            val trips = try { Cloud.loadTrips(ctx, m.uid).filter { it.startMs >= since } } catch (_: Exception) { emptyList() }
            if (trips.isNotEmpty()) {
                val miles = trips.sumOf { it.miles }; famMiles += miles
                val score = (trips.sumOf { it.score * it.miles } / miles.coerceAtLeast(0.1)).toInt()
                parts += "%.0f mi in %d drive%s (score %d)".format(miles, trips.size, if (trips.size == 1) "" else "s", score)
            }
            if (places.isNotEmpty()) {
                val hours = HashMap<String, Double>()
                for (d in 0 until 7) {
                    val pts = try { Cloud.loadHistory(ctx, m.uid, System.currentTimeMillis() - d * 86_400_000L) } catch (_: Exception) { emptyList() }
                    for (i in 0 until pts.size - 1) {
                        val gap = (pts[i + 1].first - pts[i].first).coerceAtMost(30 * 60_000L) / 3_600_000.0
                        val r = FloatArray(1)
                        val p = places.firstOrNull { pl -> Location.distanceBetween(pts[i].second, pts[i].third, pl.lat, pl.lon, r); r[0] <= pl.radiusM } ?: continue
                        hours[p.name] = (hours[p.name] ?: 0.0) + gap
                    }
                }
                hours.entries.filter { it.value >= 1 }.sortedByDescending { it.value }.take(3)
                    .takeIf { it.isNotEmpty() }?.let { top -> parts += top.joinToString(", ") { "%s %.0f h".format(it.key, it.value) } }
            }
            if (parts.isNotEmpty()) lines += "${m.name}: " + parts.joinToString(" · ")
        }
        if (lines.isEmpty()) return ""
        if (famMiles > 0) lines += "Family total: %.0f miles".format(famMiles)
        return lines.joinToString("\n")
    }
}
