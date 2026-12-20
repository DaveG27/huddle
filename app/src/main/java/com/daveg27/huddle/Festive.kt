package com.daveg27.huddle

import java.util.Calendar

/** The Christmas look: comes on by itself from 1 December to Twelfth Night (5 January). Settings can turn it off. */
object Festive {
    fun inSeason(c: Calendar = Calendar.getInstance()): Boolean {
        val m = c.get(Calendar.MONTH); val d = c.get(Calendar.DAY_OF_MONTH)
        return m == Calendar.DECEMBER || (m == Calendar.JANUARY && d <= 5)
    }

    fun on(s: Store): Boolean = s.christmas && inSeason()

    /** Festive wording on phone notifications: 1 to 26 December. */
    fun alerts(s: Store, c: Calendar = Calendar.getInstance()): Boolean =
        s.christmas && c.get(Calendar.MONTH) == Calendar.DECEMBER && c.get(Calendar.DAY_OF_MONTH) <= 26

    /** The line in the header: countdown, Santa's whereabouts, then greetings. */
    fun line(c: Calendar = Calendar.getInstance()): String {
        val m = c.get(Calendar.MONTH); val d = c.get(Calendar.DAY_OF_MONTH)
        if (m == Calendar.DECEMBER) {
            santaWhere(c)?.let { return "🎅 Santa is $it" }
            return when {
                d == 24 -> "🎄 1 sleep to go!"
                d < 24 -> "🎄 ${25 - d} sleeps to go"
                d < 31 -> "🎄 Merry Christmas!"
                else -> "🎆 Happy New Year!"
            }
        }
        return "🎆 Happy New Year!"
    }

    // ---------- Santa on Christmas Eve ----------

    private class Stop(val min: Int, val lat: Double, val lon: Double, val name: String)

    /** Minutes after midnight (UK) he leaves each place, roughly following midnight round the world. */
    private val stops = listOf(
        Stop(9 * 60, 84.0, 0.0, "the North Pole"),
        Stop(10 * 60, 1.87, 179.0, "Kiribati"),
        Stop(11 * 60, -36.85, 174.76, "Auckland"),
        Stop(13 * 60, -33.87, 151.21, "Sydney"),
        Stop(15 * 60, 35.68, 139.69, "Tokyo"),
        Stop(16 * 60, 31.23, 121.47, "Shanghai"),
        Stop(17 * 60, 13.76, 100.50, "Bangkok"),
        Stop(18 * 60 + 30, 28.61, 77.21, "Delhi"),
        Stop(20 * 60, 25.20, 55.27, "Dubai"),
        Stop(21 * 60, -1.29, 36.82, "Nairobi"),
        Stop(22 * 60, 37.98, 23.73, "Athens"),
        Stop(22 * 60 + 40, 41.90, 12.50, "Rome"),
        Stop(23 * 60 + 10, 48.86, 2.35, "Paris"))

    const val HOME_MIN = 23 * 60 + 40

    private fun minuteOfEve(c: Calendar): Double? {
        if (c.get(Calendar.MONTH) != Calendar.DECEMBER || c.get(Calendar.DAY_OF_MONTH) != 24) return null
        val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) + c.get(Calendar.SECOND) / 60.0
        return if (m < stops[0].min) null else m
    }

    /** Where he is right now (lat, lon), or null when he's not out. He reaches [home] at 23:40 and stays till midnight. */
    fun santa(homeLat: Double, homeLon: Double, c: Calendar = Calendar.getInstance()): Pair<Double, Double>? {
        val m = minuteOfEve(c) ?: return null
        val all = stops + Stop(HOME_MIN, homeLat, homeLon, "home")
        if (m >= HOME_MIN) return homeLat to homeLon
        val i = all.indexOfLast { it.min <= m }
        val a = all[i]; val b = all[i + 1]
        val f = (m - a.min) / (b.min - a.min)
        return (a.lat + (b.lat - a.lat) * f) to (a.lon + (b.lon - a.lon) * f)
    }

    /** "near Tokyo", "nearly at your house"... or null when he's not out. */
    fun santaWhere(c: Calendar = Calendar.getInstance()): String? {
        val m = minuteOfEve(c) ?: return null
        if (m >= HOME_MIN) return "at your house! Shh…"
        if (m >= 23 * 60 + 20) return "nearly at your house"
        val i = stops.indexOfLast { it.min <= m }
        if (i == 0) return if (m < 9 * 60 + 20) "leaving the North Pole" else "on his way to ${stops[1].name}"
        val next = stops.getOrNull(i + 1) ?: return "near ${stops[i].name}"
        return if (m - stops[i].min < (next.min - stops[i].min) / 2.0) "near ${stops[i].name}" else "on his way to ${next.name}"
    }
}
