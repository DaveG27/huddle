package com.daveg27.huddle.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.daveg27.huddle.Festive
import kotlinx.coroutines.delay
import kotlin.math.sin
import kotlin.random.Random

/** Key of Santa's pin on Christmas Eve (he's only on the screen: never saved, shared or used for alerts). */
const val SANTA = "santa"

/** Red to green, for the family header at Christmas. */
val XmasBrush: Brush get() = Brush.linearGradient(listOf(Color(0xFFC62828), Color(0xFF8E1B2E), Color(0xFF1B5E20)))

fun santaPin(home: Pair<Double, Double>): Pin? {
    val (la, lo) = Festive.santa(home.first, home.second) ?: return null
    return Pin(SANTA, la, lo, "🎅", 0xFFC62828, stale = false, caption = "Santa" to (Festive.santaWhere() ?: ""), extra = true)
}

/** A string of fairy lights that twinkle gently (one change a second, so it costs next to nothing). */
@Composable
fun FairyLights(modifier: Modifier = Modifier) {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    val colours = listOf(Color(0xFFFFD54F), Color(0xFFFF5252), Color(0xFF69F0AE), Color(0xFF40C4FF))
    Canvas(modifier.fillMaxWidth().height(20.dp)) {
        val n = 12
        val step = size.width / n
        val wire = Path().apply {
            moveTo(0f, 0f)
            for (i in 0 until n) quadraticBezierTo(step * (i + 0.5f), 14.dp.toPx(), step * (i + 1), 0f)
        }
        drawPath(wire, Color.White.copy(alpha = 0.45f), style = Stroke(1.2.dp.toPx()))
        for (i in 0 until n) {
            val c = colours[i % colours.size]
            val lit = (i + tick) % 3 != 0
            val at = Offset(step * (i + 0.5f), 10.dp.toPx())
            if (lit) drawCircle(c.copy(alpha = 0.35f), 7.dp.toPx(), at)
            drawCircle(if (lit) c else c.copy(alpha = 0.45f), 3.5.dp.toPx(), at)
        }
    }
}

private class Flake(val x: Float, val delay: Float, val speed: Float, val r: Float, val sway: Float)

/** Once each time the app is opened: snow falls over the map for about ten seconds, then stops completely. */
private var snowed = false

@Composable
fun Snowfall(modifier: Modifier = Modifier) {
    var on by remember { mutableStateOf(!snowed) }
    if (!on) return
    val flakes = remember { List(60) { Flake(Random.nextFloat(), Random.nextFloat() * 5f, 0.16f + Random.nextFloat() * 0.14f, 2f + Random.nextFloat() * 3.5f, Random.nextFloat() * 6f) } }
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        snowed = true
        val start = withFrameNanos { it }
        while (t < 11f) withFrameNanos { t = (it - start) / 1_000_000_000f }
        on = false
    }
    Canvas(modifier) {
        val fade = ((11f - t) / 2f).coerceIn(0f, 1f)
        for (f in flakes) {
            val y = (t - f.delay) * f.speed
            if (y < 0f || y > 1.05f) continue
            val at = Offset(f.x * size.width + sin(t * 1.4f + f.sway) * 14.dp.toPx(), y * size.height)
            // a faint blue edge so white flakes show up on a pale map
            drawCircle(Color(0xFF6F8FB5).copy(alpha = 0.45f * fade), (f.r + 1f).dp.toPx(), at)
            drawCircle(Color.White.copy(alpha = 0.95f * fade), f.r.dp.toPx(), at)
        }
    }
}
