package com.daveg27.huddle

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A finished walk, run or bike ride ([kind] = walk / run / cycle). */
data class Walk(
    val id: String, val uid: String, val kind: String, val startMs: Long, val endMs: Long, val distanceM: Double,
    val fromName: String, val toName: String, val path: List<DoubleArray>
) {
    val miles get() = distanceM / 1609.34
    val minutes get() = ((endMs - startMs) / 60_000).toInt()
    val avgMph get() = if (endMs > startMs) miles / ((endMs - startMs) / 3_600_000.0) else 0.0
    /** Back where they started. */
    val round get() = fromName == toName
}

/**
 * Measures a walk from GPS fixes. GPS drifts about when you stand still and sometimes jumps, so only good fixes that
 * have clearly moved, at a speed that's possible on foot (or a bike), count. No Android in here, so it can be tested.
 */
class WalkMeter(val startMs: Long) {
    var distM = 0.0; private set
    /** Furthest they've been from where the walk started. */
    var farM = 0.0; private set
    /** When they last got properly somewhere new (over 50 m on), so drifting GPS at home can't keep a walk going. */
    var lastMoveMs = startMs; private set
    private var restLat = 0.0; private var restLon = 0.0; private var restDist = 0.0; private var restPts = 1
    val path = ArrayList<DoubleArray>()
    private val seen = HashMap<String, Int>()
    private var lat = 0.0; private var lon = 0.0; private var at = 0L
    private var rejected = 0

    /** A motion sensor reading: the most common one decides whether it's called a walk, run or ride. */
    fun saw(kind: String) { seen[kind] = (seen[kind] ?: 0) + 1 }
    val kind: String get() = seen.maxByOrNull { it.value }?.key ?: "walk"

    private fun topSpeed() = when (kind) { "cycle" -> 18.0; "run" -> 8.0; else -> 3.5 }

    fun add(la: Double, lo: Double, accM: Float, tMs: Long) {
        if (accM > 35f) return
        if (path.isEmpty()) { path += doubleArrayOf(la, lo); lat = la; lon = lo; at = tMs; restLat = la; restLon = lo; return }
        val d = metres(lat, lon, la, lo)
        if (d < max(20.0, accM.toDouble())) return          // standing still: just GPS drift
        val secs = (tMs - at) / 1000.0
        if (secs <= 0) return
        if (d / secs > topSpeed()) {
            // a jump (or they've got in a car): don't count it, but start again from there if it sticks
            if (++rejected >= 5) { rejected = 0; lat = la; lon = lo; at = tMs }
            return
        }
        rejected = 0
        distM += d; lat = la; lon = lo; at = tMs
        farM = max(farM, metres(path[0][0], path[0][1], la, lo))
        val p = path.last()
        if (metres(p[0], p[1], la, lo) >= 15) path += doubleArrayOf(la, lo)
        if (metres(restLat, restLon, la, lo) >= 50) { restLat = la; restLon = lo; restDist = distM; restPts = path.size; lastMoveMs = tMs }
    }

    /** Finished: forget any drifting about since they last got somewhere. */
    fun finish() {
        if (distM - restDist < 50) return   // the last few steps to the door
        distM = restDist
        while (path.size > restPts) path.removeAt(path.size - 1)
    }

    /** Long enough to keep: 300 m and 2 minutes, and actually went somewhere. */
    val worthKeeping get() = distM >= 300 && farM >= 100 && lastMoveMs - startMs >= 2 * 60_000L

    /** The route, thinned out if it's a very long one. */
    fun route(maxPoints: Int = 1500): List<DoubleArray> {
        if (path.size <= maxPoints) return ArrayList(path)
        val step = (path.size - 1).toDouble() / (maxPoints - 1)
        return (0 until maxPoints).map { path[min(path.size - 1, (it * step).toInt())] }
    }

    companion object {
        fun metres(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
            val r = Math.PI / 180
            val h = sin((la2 - la1) * r / 2).pow(2) + cos(la1 * r) * cos(la2 * r) * sin((lo2 - lo1) * r / 2).pow(2)
            return 2 * 6_371_000.0 * asin(sqrt(min(1.0, h)))
        }
    }
}
