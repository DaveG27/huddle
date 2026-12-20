@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.daveg27.huddle.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import com.daveg27.huddle.Trip
import org.osmdroid.util.GeoPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun scoreColour(s: Int) = when { s >= 85 -> Good; s >= 65 -> Warn; else -> Accent }

@Composable
fun DrivingTab(st: HomeState) {
    val ctx = LocalContext.current
    val me = Cloud.myUid
    var uid by remember { mutableStateOf(st.driverUid ?: me) }
    var trips by remember { mutableStateOf<List<Trip>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<Trip?>(null) }
    LaunchedEffect(uid, st.walks) {
        if (st.walks) return@LaunchedEffect
        trips = null; err = null
        val u = uid ?: return@LaunchedEffect
        try { trips = Cloud.loadTrips(ctx, u) } catch (e: Exception) { err = e.message }
    }
    val dfmt = remember { SimpleDateFormat("EEE d MMM, HH:mm", Locale.UK) }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 18.dp, end = 12.dp, top = 12.dp)) {
            Text(if (st.walks) "Walks" else "Driving", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(if (st.walks) "Walks, runs and bike rides, kept for 30 days" else "Drives over half a mile, kept for 30 days", color = Dim, fontSize = 13.sp)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in st.members.sortedBy { it.uid != me }) {
                FilterChip(selected = uid == m.uid, onClick = { uid = m.uid; st.driverUid = m.uid }, label = { Text(if (m.uid == me) "${m.name} (you)" else m.name) })
            }
        }
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = !st.walks, onClick = { st.walks = false }, label = { Text("🚗 Drives") })
            FilterChip(selected = st.walks, onClick = { st.walks = true }, label = { Text("🚶 Walks") })
        }
        val list = trips
        if (st.walks) WalksList(uid, isMe = uid == me)
        else when {
            err != null -> Text("Couldn't load drives: $err", color = Accent, modifier = Modifier.padding(18.dp))
            list == null -> Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item { WeekSummary(list) }
                if (list.isEmpty()) item {
                    Text("No drives yet. Drives are recorded automatically while location sharing is on.", color = Dim, modifier = Modifier.padding(8.dp))
                }
                items(list, key = { it.id }) { t ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).clickable { open = t }.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(dfmt.format(Date(t.startMs)) + " · ${t.minutes} min", color = Dim, fontSize = 13.sp)
                                Text("${t.fromName} → ${t.toName}", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("${t.score}", color = scoreColour(t.score), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                                Text("score", color = Dim, fontSize = 11.sp)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("%.1f mi · top %d mph".format(t.miles, t.maxMph), color = Color(0xFFD6DCE4), fontSize = 14.sp)
                        val issues = listOfNotNull(
                            if (t.hardBrakes > 0) "${t.hardBrakes} hard brake" + (if (t.hardBrakes > 1) "s" else "") else null,
                            if (t.rapidAccel > 0) "${t.rapidAccel} rapid acceleration" + (if (t.rapidAccel > 1) "s" else "") else null,
                            if (t.over70Ms >= 30_000) "${(t.over70Ms / 60_000).coerceAtLeast(1)} min over 70 mph" else null)
                        Text(if (issues.isEmpty()) "Smooth drive" else issues.joinToString(" · "), color = if (issues.isEmpty()) Good else Warn, fontSize = 13.sp)
                    }
                }
            }
        }
    }
    open?.let { t ->
        AlertDialog(onDismissRequest = { open = null }, title = { Text("${t.fromName} → ${t.toName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (t.path.size >= 2) HuddleMap(emptyList(), Modifier.fillMaxWidth().height(260.dp).clip(RoundedCornerShape(12.dp)),
                        line = t.path.map { GeoPoint(it[0], it[1]) }, fitKey = t.id)
                    Text("%.1f miles in %d min · top speed %d mph".format(t.miles, t.minutes, t.maxMph))
                    Text("Hard braking: ${t.hardBrakes} · Rapid acceleration: ${t.rapidAccel}")
                    Text("Time over 70 mph: ${t.over70Ms / 60_000} min ${(t.over70Ms / 1000) % 60} s")
                    Text("Score: ${t.score}/100", color = scoreColour(t.score), fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = { TextButton({ open = null }) { Text("Close") } })
    }
}

@Composable
fun WeekSummary(all: List<Trip>) {
    val week = all.filter { it.startMs > System.currentTimeMillis() - 7 * 86_400_000L }
    val miles = week.sumOf { it.miles }
    val score = if (week.isEmpty()) null else (week.sumOf { it.score * it.miles } / week.sumOf { it.miles }.coerceAtLeast(0.1)).toInt()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(16.dp)) {
        Text("Last 7 days", color = Dim, fontSize = 13.sp)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Stat("${week.size}", "drives")
            Stat("%.0f".format(miles), "miles")
            Stat("${week.maxOfOrNull { it.maxMph } ?: 0}", "top mph")
            Stat("${week.sumOf { it.hardBrakes }}", "hard brakes")
            Stat(score?.toString() ?: "–", "score", score?.let { scoreColour(it) } ?: Ink)
        }
    }
}

@Composable
fun Stat(value: String, label: String, colour: Color = Ink) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = colour, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Dim, fontSize = 11.sp)
    }
}
