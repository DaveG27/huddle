@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.daveg27.huddle.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.daveg27.huddle.Check
import com.daveg27.huddle.Cloud
import com.daveg27.huddle.Member
import com.daveg27.huddle.Place
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.tasks.await
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Polygon

@Composable
fun PlacesTab(st: HomeState) {
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf<Place?>(null) }
    var deleting by remember { mutableStateOf<Place?>(null) }
    var checks by remember { mutableStateOf<List<Check>>(emptyList()) }
    var expectAt by remember { mutableStateOf<Place?>(null) }
    DisposableEffect(Unit) {
        val reg = Cloud.listenChecks(ctx) { checks = it }
        onDispose { reg?.remove() }
    }

    val e = editing
    if (e != null) { PlaceEditor(e) { editing = null }; return }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Places", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text("Get told when anyone arrives or leaves", color = Dim, fontSize = 13.sp)
            }
            Button({ editing = Place("", "", 0.0, 0.0, 150, true) }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(4.dp)); Text("Add") }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (st.places.isEmpty()) item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(16.dp)) {
                    Text("No places yet", color = Ink, fontWeight = FontWeight.SemiBold)
                    Text("Add Home, Work, School… and Huddle tells the family when someone arrives or leaves.", color = Dim, fontSize = 14.sp)
                }
            }
            items(st.places, key = { it.id }) { p ->
                val here = st.members.filter { m ->
                    val lat = m.lat; val lon = m.lon
                    if (lat == null || lon == null || m.paused || m.stale) false else {
                        val r = FloatArray(1); android.location.Location.distanceBetween(lat, lon, p.lat, p.lon, r); r[0] <= p.radiusM
                    }
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card)) {
                Row(Modifier.fillMaxWidth().clickable { editing = p }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(Accent.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
                        Icon(placeIcon(p.name), null, tint = Accent)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                        Text(if (here.isEmpty()) "Nobody here" else "Here now: " + here.joinToString { it.name }, color = if (here.isEmpty()) Dim else Good, fontSize = 13.sp)
                        Text("${p.radiusM} m area · " + if (p.alerts) "alerts on" else "alerts off", color = Dim, fontSize = 12.sp)
                    }
                    Switch(p.alerts, { Cloud.savePlace(ctx, p.copy(alerts = it)) })
                    IconButton({ deleting = p }) { Icon(Icons.Default.Delete, "Delete", tint = Dim) }
                }
                for (c in checks.filter { it.placeId == p.id }) {
                    Row(Modifier.fillMaxWidth().padding(start = 68.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Alarm, null, tint = Warn, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("${c.name} by ${c.timeText} · " + dayText(c.days), color = Color(0xFFD6DCE4), fontSize = 13.sp, modifier = Modifier.weight(1f))
                        IconButton({ Cloud.deleteCheck(ctx, c.id) }, Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Remove", tint = Dim, modifier = Modifier.size(16.dp)) }
                    }
                }
                TextButton({ expectAt = p }, Modifier.padding(start = 60.dp)) { Text("+ Tell me if someone isn't here by a time", fontSize = 13.sp) }
                }
            }
        }
    }
    expectAt?.let { p -> ExpectDialog(p, st.members) { expectAt = null } }
    deleting?.let { p ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete ${p.name}?") },
            confirmButton = { TextButton({ Cloud.deletePlace(ctx, p.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } })
    }
}

fun placeIcon(name: String) = when {
    name.contains("home", true) -> Icons.Default.Home
    name.contains("work", true) || name.contains("office", true) -> Icons.Default.Work
    name.contains("school", true) || name.contains("college", true) || name.contains("uni", true) -> Icons.Default.School
    name.contains("gym", true) -> Icons.Default.FitnessCenter
    name.contains("shop", true) || name.contains("tesco", true) || name.contains("asda", true) -> Icons.Default.ShoppingCart
    else -> Icons.Default.Place
}

@SuppressLint("MissingPermission")
@Composable
fun PlaceEditor(start: Place, close: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(start.name) }
    var radius by remember { mutableStateOf(start.radiusM.toFloat()) }
    var alerts by remember { mutableStateOf(start.alerts) }
    var center by remember { mutableStateOf(if (start.id.isBlank()) null else GeoPoint(start.lat, start.lon)) }
    var mapRef by remember { mutableStateOf<MapView?>(null) }
    var target by remember { mutableStateOf<Pair<GeoPoint, Double>?>(null) }
    val pref by HuddleMapPref.value.collectAsState()
    val google = pref ?: com.daveg27.huddle.Store(ctx).googleMap

    LaunchedEffect(Unit) {
        if (start.id.isBlank()) {
            val l = try { LocationServices.getFusedLocationProviderClient(ctx).lastLocation.await() } catch (_: Exception) { null }
            val gp = if (l != null) GeoPoint(l.latitude, l.longitude) else GeoPoint(54.0, -2.5)
            mapRef?.controller?.setZoom(if (l != null) 17.0 else 6.0); mapRef?.controller?.setCenter(gp); center = gp
            target = gp to (if (l != null) 17.0 else 6.0)
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(close) { Icon(Icons.Default.ArrowBack, "Back", tint = Ink) }
            Text(if (start.id.isBlank()) "Add a place" else "Edit place", color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text("Move the map so the pin is on the place", color = Dim, fontSize = 13.sp)
        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(18.dp))) {
            if (google) GPlacePicker(
                start = if (start.id.isNotBlank()) GeoPoint(start.lat, start.lon) else GeoPoint(54.0, -2.5),
                startZoom = if (start.id.isNotBlank()) 17f else 5.5f,
                center = center, radiusM = radius.toDouble(), target = target, modifier = Modifier.fillMaxSize(),
                onCenter = { center = it })
            else AndroidView(factory = { c ->
                MapView(c).apply {
                    setTileSource(LightMap); isTilesScaledToDpi = true; softMap(this)
                    setMultiTouchControls(true)
                    zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                    if (start.id.isNotBlank()) { controller.setZoom(17.0); controller.setCenter(GeoPoint(start.lat, start.lon)) }
                    else { controller.setZoom(6.0); controller.setCenter(GeoPoint(54.0, -2.5)) }
                    addMapListener(object : MapListener {
                        override fun onScroll(event: ScrollEvent?): Boolean { center = (mapCenter as? GeoPoint) ?: center; return false }
                        override fun onZoom(event: ZoomEvent?): Boolean { center = (mapCenter as? GeoPoint) ?: center; return false }
                    })
                    mapRef = this
                }
            }, update = { map ->
                map.overlays.removeAll { it is Polygon }
                center?.let { c ->
                    map.overlays.add(Polygon(map).apply {
                        points = Polygon.pointsAsCircle(c, radius.toDouble())
                        fillPaint.color = 0x33FF7A59; outlinePaint.color = 0xFFFF7A59.toInt(); outlinePaint.strokeWidth = 4f
                    })
                }
                map.invalidate()
            }, modifier = Modifier.fillMaxSize())
            Icon(Icons.Default.Place, null, tint = Brand, modifier = Modifier.align(Alignment.Center).offset(y = (-18).dp).size(40.dp))
        }
        OutlinedTextField(name, { name = it.take(30) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (q in listOf("Home", "Work", "School", "Gym", "Nan's")) AssistChip({ name = q }, label = { Text(q) })
        }
        Text("Area: ${radius.toInt()} m", color = Ink)
        Slider(radius, { radius = it }, valueRange = 75f..500f, steps = 16)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Arrive / leave alerts", color = Ink, modifier = Modifier.weight(1f))
            Switch(alerts, { alerts = it })
        }
        Button({
            val c = (mapRef?.mapCenter as? GeoPoint) ?: center ?: return@Button
            Cloud.savePlace(ctx, Place(start.id, name.trim(), c.latitude, c.longitude, radius.toInt(), alerts)); close()
        }, Modifier.fillMaxWidth().height(52.dp), enabled = name.isNotBlank() && center != null) { Text("Save place", fontSize = 17.sp) }
    }
}

fun dayText(days: List<Int>): String = when (days.sorted()) {
    listOf(1, 2, 3, 4, 5, 6, 7) -> "every day"
    listOf(2, 3, 4, 5, 6) -> "Mon–Fri"
    listOf(1, 7) -> "weekends"
    else -> days.sorted().joinToString(" ") { Check.DAY_NAMES[it - 1] }
}

@Composable
fun ExpectDialog(place: Place, members: List<Member>, close: () -> Unit) {
    val ctx = LocalContext.current
    var who by remember { mutableStateOf(members.firstOrNull { it.uid != Cloud.myUid }?.uid ?: members.firstOrNull()?.uid) }
    var hour by remember { mutableStateOf(9) }
    var minute by remember { mutableStateOf(0) }
    var days by remember { mutableStateOf(setOf(2, 3, 4, 5, 6)) }
    AlertDialog(onDismissRequest = close, title = { Text("Expect someone at ${place.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Who", color = Dim, fontSize = 13.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (m in members) FilterChip(who == m.uid, { who = m.uid }, label = { Text(m.name) })
                }
                Text("Tell me if they're not there by", color = Dim, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ hour = (hour + 23) % 24 }) { Icon(Icons.Default.Remove, "Earlier hour") }
                    Text("%02d".format(hour), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    IconButton({ hour = (hour + 1) % 24 }) { Icon(Icons.Default.Add, "Later hour") }
                    Text(":", fontSize = 28.sp)
                    IconButton({ minute = (minute + 45) % 60 }) { Icon(Icons.Default.Remove, "Earlier") }
                    Text("%02d".format(minute), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    IconButton({ minute = (minute + 15) % 60 }) { Icon(Icons.Default.Add, "Later") }
                }
                Text("On", color = Dim, fontSize = 13.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (d in listOf(2, 3, 4, 5, 6, 7, 1)) FilterChip(d in days, { days = if (d in days) days - d else days + d },
                        label = { Text(Check.DAY_NAMES[d - 1]) })
                }
                Text("Your phone checks at that time and only you get the alert.", color = Dim, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton({
                val m = members.firstOrNull { it.uid == who } ?: return@TextButton
                Cloud.saveCheck(ctx, Check("", m.uid, m.name, place.id, place.name, hour * 60 + minute, days.sorted(), ""))
                close()
            }, enabled = who != null && days.isNotEmpty()) { Text("Save") }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}
