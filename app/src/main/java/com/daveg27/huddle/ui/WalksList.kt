package com.daveg27.huddle.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daveg27.huddle.Cloud
import com.daveg27.huddle.Moving
import com.daveg27.huddle.Walk
import org.osmdroid.util.GeoPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun Walk.noun() = when (kind) { "run" -> "Run"; "cycle" -> "Bike ride"; else -> "Walk" }
private fun Walk.title() = when {
    fromName.isBlank() && toName.isBlank() -> noun()
    round -> "${noun()} from $fromName and back"
    else -> "$fromName → $toName"
}
private fun mins(m: Int) = if (m >= 60) "${m / 60} hr ${m % 60} min" else "$m min"

/** One person's walks, runs and bike rides for the last 30 days. */
@Composable
fun WalksList(uid: String?, isMe: Boolean) {
    val ctx = LocalContext.current
    var walks by remember { mutableStateOf<List<Walk>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<Walk?>(null) }
    LaunchedEffect(uid) {
        walks = null; err = null
        val u = uid ?: return@LaunchedEffect
        try { walks = Cloud.loadWalks(ctx, u) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { err = e.message }
    }
    val dfmt = remember { SimpleDateFormat("EEE d MMM, HH:mm", Locale.UK) }
    val list = walks
    when {
        err != null -> Text("Couldn't load walks: $err", color = Accent, modifier = Modifier.padding(18.dp))
        list == null -> Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (isMe) item { ActivityPermission() }
            item { WalkWeek(list) }
            if (list.isEmpty()) item {
                Text("No walks yet. Walks, runs and bike rides over 300 metres are recorded automatically while location sharing is on and " +
                    "Huddle has the Physical activity permission on that phone.", color = Dim, modifier = Modifier.padding(8.dp))
            }
            items(list, key = { it.id }) { w ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).clickable { open = w }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(dfmt.format(Date(w.startMs)) + " · " + mins(w.minutes), color = Dim, fontSize = 13.sp)
                        Text(w.title(), color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2)
                        Text("%.1f mi · average %.1f mph".format(w.miles, w.avgMph), color = Dim, fontSize = 14.sp)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(movingEmoji(w.kind), fontSize = 26.sp)
                }
            }
        }
    }
    open?.let { w ->
        AlertDialog(onDismissRequest = { open = null }, title = { Text(w.title()) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (w.path.size >= 2) HuddleMap(emptyList(), Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(12.dp)),
                        line = w.path.map { GeoPoint(it[0], it[1]) }, fitKey = w.id)
                    val t = SimpleDateFormat("HH:mm", Locale.UK)
                    Text("${t.format(Date(w.startMs))} to ${t.format(Date(w.endMs))} · ${mins(w.minutes)}")
                    Text("%.1f miles · average %.1f mph".format(w.miles, w.avgMph))
                }
            },
            confirmButton = { TextButton({ open = null }) { Text("Close") } })
    }
}

@Composable
private fun WalkWeek(all: List<Walk>) {
    val week = all.filter { it.startMs > System.currentTimeMillis() - 7 * 86_400_000L }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(16.dp)) {
        Text("Last 7 days", color = Dim, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat("${week.size}", "outings")
            Stat("%.1f".format(week.sumOf { it.miles }), "miles")
            Stat("%.1f".format(week.maxOfOrNull { it.miles } ?: 0.0), "longest (mi)")
            Stat("${week.sumOf { it.minutes }}", "minutes")
        }
    }
}

/** Walks can't be spotted without this permission, so say so on your own list. */
@Composable
private fun ActivityPermission() {
    val ctx = LocalContext.current
    var ok by remember { mutableStateOf(Moving.allowed(ctx)) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { yes ->
        ok = yes
        if (yes) Moving.start(ctx)
        else try {   // refused before: Android won't ask again, so open Huddle's settings page
            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:${ctx.packageName}")))
        } catch (_: Exception) { }
    }
    if (ok) { LaunchedEffect(Unit) { Moving.start(ctx) }; return }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(16.dp)) {
        Text("Your walks aren't being recorded", color = Warn, fontWeight = FontWeight.SemiBold)
        Text("Huddle needs the Physical activity permission on this phone to tell when you're walking.", color = Dim, fontSize = 14.sp)
        Spacer(Modifier.height(8.dp))
        Button({ ask.launch(android.Manifest.permission.ACTIVITY_RECOGNITION) }, colors = ButtonDefaults.buttonColors(containerColor = Brand, contentColor = Color.White)) { Text("Allow") }
    }
}
