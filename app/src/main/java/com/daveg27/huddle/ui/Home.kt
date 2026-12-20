@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.daveg27.huddle.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import com.daveg27.huddle.Cloud
import com.daveg27.huddle.FamilyEvent
import com.daveg27.huddle.Geo
import com.daveg27.huddle.LocationService
import com.daveg27.huddle.Member
import com.daveg27.huddle.Place
import com.daveg27.huddle.Store
import com.google.android.gms.location.LocationServices
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.osmdroid.util.GeoPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun ago(ms: Long): String {
    if (ms <= 0) return "not seen yet"
    val m = (System.currentTimeMillis() - ms) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        m < 60 * 24 -> "${m / 60} hr ago"
        else -> "${m / (60 * 24)} days ago"
    }
}

fun Member.colourValue(): Long = if (colour != 0L) colour else colourFor(uid)
fun Member.label(): String = emoji.ifBlank { name.take(1).uppercase() }
val Member.stale: Boolean get() = System.currentTimeMillis() - updatedMs > 60 * 60_000L

fun navigateTo(ctx: Context, name: String, lat: Double, lon: Double) {
    val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(${Uri.encode(name)})")
    val zipvia = Intent(Intent.ACTION_VIEW, uri).setPackage("com.daveg.apex")
    val i = if (zipvia.resolveActivity(ctx.packageManager) != null) zipvia else Intent.createChooser(Intent(Intent.ACTION_VIEW, uri), "Navigate with")
    try { ctx.startActivity(i) } catch (_: Exception) { }
}

/** Sends an alert with my current position and place name. */
@SuppressLint("MissingPermission")
suspend fun sendWithLocation(ctx: Context, type: String, text: (String) -> String) {
    val l = try { LocationServices.getFusedLocationProviderClient(ctx).lastLocation.await() } catch (_: Exception) { null }
    val where = if (l != null) withContext(Dispatchers.IO) { Geo.describe(ctx, l.latitude, l.longitude) } else "unknown location"
    Cloud.sendEvent(ctx, type, text(where), l)
}

class HomeState {
    var members by mutableStateOf<List<Member>>(emptyList())
    var places by mutableStateOf<List<Place>>(emptyList())
    var error by mutableStateOf<String?>(null)
    var familyTick by mutableStateOf(0)
    var driverUid by mutableStateOf<String?>(null)
    /** Trips tab: showing walks rather than drives. */
    var walks by mutableStateOf(false)
    /** Map tab with the sheet pulled away: hide the tab bar too for a full-screen map. */
    var fullMap by mutableStateOf(false)
    /** Measured height of the tab bar (80dp until measured). */
    var barPx by mutableStateOf((80 * android.content.res.Resources.getSystem().displayMetrics.density).toInt())
}

@Composable
fun Home(onLeft: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val st = remember { HomeState().apply { members = Member.listFromJson(store.membersJson); places = Place.listFromJson(store.placesJson) } }
    var tab by remember { mutableStateOf(0) }
    val wantTab by MainActivity.openTab.collectAsState()
    LaunchedEffect(wantTab) { wantTab?.let { tab = it; MainActivity.openTab.value = null } }
    val scope = rememberCoroutineScope()

    // walking / driving etc needs the "Physical activity" permission (once)
    val actLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) com.daveg27.huddle.Moving.start(ctx)
    }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 29 && !com.daveg27.huddle.Moving.allowed(ctx) && !store.askedActivity) {
            store.askedActivity = true
            actLauncher.launch(android.Manifest.permission.ACTIVITY_RECOGNITION)
        }
    }

    DisposableEffect(Unit) {
        val regs = mutableListOf<ListenerRegistration>()
        val job = scope.launch {
            try {
                Cloud.signIn()
                Cloud.listen(ctx, { st.members = it; st.error = null }, { st.error = it })?.let { regs += it }
                Cloud.listenPlaces(ctx) { st.places = it }?.let { regs += it }
                Cloud.listenFamily(ctx) { st.familyTick++ }?.let { regs += it }
                Cloud.listenRemoved(ctx) {
                    LocationService.stop(ctx); store.leaveFamily(); onLeft()
                }?.let { regs += it }
            } catch (e: Exception) { st.error = "Can't connect: ${e.message}" }
        }
        onDispose { job.cancel(); regs.forEach { it.remove() } }
    }
    val focus by MainActivity.focusUid.collectAsState()
    LaunchedEffect(focus) { if (focus != null) tab = 0 }

    // The tab bar floats over the screen rather than taking space from it. On the Map tab the map
    // and sheet always fill the whole screen, so hiding the bar never resizes the sheet - resizing
    // it mid-drag is what made the pulled-down sheet spring back up.
    Box(Modifier.fillMaxSize().background(Bg)) {
        val barH = with(LocalDensity.current) { st.barPx.toDp() }
        Box(Modifier.fillMaxSize().padding(bottom = if (tab == 0) 0.dp else barH)) {
            when (tab) {
                0 -> MapTab(st, onDrives = { u, walks -> st.driverUid = u; st.walks = walks; tab = 2 })
                1 -> PlacesTab(st)
                2 -> DrivingTab(st)
                3 -> SettingsTab(st, onLeft)
            }
        }
        androidx.compose.animation.AnimatedVisibility(visible = !(tab == 0 && st.fullMap),
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = androidx.compose.animation.slideInVertically { it } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutVertically { it } + androidx.compose.animation.fadeOut()) {
            NavigationBar(containerColor = Card, tonalElevation = 0.dp,
                modifier = Modifier.onSizeChanged { if (it.height > 0) st.barPx = it.height }) {
                val items = listOf("Map" to Icons.Default.Map, "Places" to Icons.Default.Place, "Trips" to Icons.Default.DirectionsCar, "Settings" to Icons.Default.Settings)
                items.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, label) }, label = { Text(label) })
                }
            }
        }
    }
}

class Stay(val lat: Double, val lon: Double, val sinceMs: Long, val checkedMs: Long)

/**
 * When did this person arrive at (lat, lon)? Walks back through today's (and if need be
 * yesterday's) history while the points stay within 250 m. One stray point is ignored;
 * two in a row away means they'd left. 0 = can't tell.
 */
suspend fun stayFromHistory(ctx: Context, uid: String, lat: Double, lon: Double): Long {
    val now = System.currentTimeMillis()
    var since = 0L
    var strays = 0
    for (day in listOf(now, now - 86_400_000L)) {
        val pts = withContext(Dispatchers.IO) { Cloud.loadHistory(ctx, uid, day) }.sortedByDescending { it.first }
        if (pts.isEmpty()) { if (day == now) continue else return since }
        for ((t, a, o) in pts) {
            if (Geo.distM(lat, lon, a, o) <= 250) { since = t; strays = 0 }
            else if (++strays >= 2) return since
        }
        if (since == 0L) return 0L
    }
    return since
}

/** "3 hrs, 21 mins" / "45 mins" */
fun stayText(ms: Long): String {
    val m = (ms / 60_000).toInt()
    val h = m / 60; val mm = m % 60
    return when {
        h >= 24 -> "${h / 24} day${if (h / 24 == 1) "" else "s"}, ${h % 24} hr${if (h % 24 == 1) "" else "s"}"
        h > 0 -> "$h hr${if (h == 1) "" else "s"}, $mm min${if (mm == 1) "" else "s"}"
        else -> "$m min${if (m == 1) "" else "s"}"
    }
}

/** The bubble beside a person's pin. */
/** walk / run / cycle / drive, or "" when still or not known. From their motion sensors, else their speed. */
fun Member.moving(): String {
    if (paused || stale || lat == null) return ""
    val mph = (speedMps ?: 0f) * 2.237f
    val fresh = System.currentTimeMillis() - updatedMs < 10 * 60_000L
    return when {
        fresh && activity.isNotBlank() && activity != com.daveg27.huddle.Moving.STILL -> activity
        driving || mph >= 15 -> com.daveg27.huddle.Moving.DRIVE
        fresh && activity == com.daveg27.huddle.Moving.STILL -> ""
        mph in 1.5f..7f -> com.daveg27.huddle.Moving.WALK
        else -> ""
    }
}

fun movingEmoji(a: String) = when (a) { "walk" -> "🚶"; "run" -> "🏃"; "cycle" -> "🚴"; "drive" -> "🚗"; else -> "" }
fun movingLabel(a: String) = when (a) { "walk" -> "Walking"; "run" -> "Running"; "cycle" -> "Cycling"; "drive" -> "Driving"; else -> "" }

fun Member.caption(): Pair<String, String>? {
    val now = System.currentTimeMillis()
    val mph = speedMps?.let { (it * 2.237f).toInt() } ?: 0
    val mv = moving()
    return when {
        paused || lat == null -> null
        stale -> "Last seen" to ago(updatedMs)
        mv.isNotBlank() -> movingLabel(mv) to "$mph mph"
        sinceMs > 0 && now - sinceMs >= 2 * 60_000L -> "Here for" to stayText(now - sinceMs)
        sinceMs > 0 -> "Here" to "just arrived"
        else -> "Updated" to ago(updatedMs)
    }
}

fun Member.badge(): String = when {
    paused || stale -> ""
    (battery ?: 100) <= 15 && !charging -> "🪫"
    else -> ""
}

/** Round avatar: photo if they've set one, otherwise their colour with initial/emoji. */
@Composable
fun Avatar(m: Member, size: androidx.compose.ui.unit.Dp, ring: Boolean = false) {
    if (ring) {
        // coloured ring in their colour, a white gap, then the photo/initial
        val c = if (m.stale) Color(0xFFA0A6B0) else Color(m.colourValue())
        Box(Modifier.size(size).clip(CircleShape).background(c).padding(2.5.dp).clip(CircleShape).background(Color.White).padding(2.dp),
            contentAlignment = Alignment.Center) { Avatar(m, size - 9.dp) }
        return
    }
    val bmp = remember(m.photo) { photoBitmap(m.photo)?.asImageBitmap() }
    Box(Modifier.size(size).clip(CircleShape).background(if (m.stale) Color(0xFFA0A6B0) else Color(m.colourValue())), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = if (m.stale) 0.6f else 1f)
        else Text(m.label(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp)
    }
}

@Composable
fun RoundButton(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, tint: Color = Brand, onClick: () -> Unit) {
    Surface(shape = CircleShape, color = Card, shadowElevation = 8.dp, modifier = Modifier.size(52.dp)) {
        IconButton(onClick) { Icon(icon, desc, tint = tint, modifier = Modifier.size(26.dp)) }
    }
}

@Composable
fun MapTab(st: HomeState, onDrives: (String, Boolean) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var sharing by remember { mutableStateOf(store.sharing) }
    var selected by remember { mutableStateOf<String?>(null) }
    var focusKey by remember { mutableStateOf(0) }
    var fitKey by remember { mutableStateOf(0) }
    var historyDay by remember { mutableStateOf<Long?>(null) }
    var history by remember { mutableStateOf<List<Triple<Long, Double, Double>>>(emptyList()) }
    var showSos by remember { mutableStateOf(false) }
    var showMsg by remember { mutableStateOf(false) }
    var showShare by remember { mutableStateOf(false) }
    var shareTick by remember { mutableStateOf(0) }
    var showInvite by remember { mutableStateOf(false) }
    var showAlerts by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    val places = remember { mutableStateMapOf<String, String>() }
    var nowTick by remember { mutableStateOf(0) }
    val xmas = remember { com.daveg27.huddle.Festive.on(store) }

    LaunchedEffect(Unit) { while (true) { delay(30_000); nowTick++ } }
    LaunchedEffect(st.members) {
        for (m in st.members) {
            val lat = m.lat ?: continue; val lon = m.lon ?: continue
            places[m.uid] = withContext(Dispatchers.IO) { Geo.describe(ctx, lat, lon) }
        }
    }
    val focusReq by MainActivity.focusUid.collectAsState()
    LaunchedEffect(focusReq, st.members) {
        val f = focusReq ?: return@LaunchedEffect
        if (st.members.any { it.uid == f }) { selected = f; focusKey++; MainActivity.focusUid.value = null }
    }
    LaunchedEffect(selected, historyDay) {
        val u = selected; val d = historyDay
        history = if (u != null && d != null) try { Cloud.loadHistory(ctx, u, d) } catch (_: Exception) { emptyList() } else emptyList()
        if (d != null) fitKey++
    }
    LaunchedEffect(toast) { if (toast != null) { delay(3000); toast = null } }

    // How long each person has been where they are, worked out from their location history.
    // Works for phones on older versions too, and isn't fooled by one jumpy GPS fix.
    val stays = remember { mutableStateMapOf<String, Stay>() }
    LaunchedEffect(st.members) {
        for (m in st.members) {
            val lat = m.lat ?: continue; val lon = m.lon ?: continue
            val old = stays[m.uid]
            val moved = old == null || Geo.distM(old.lat, old.lon, lat, lon) > 250
            if (!moved && System.currentTimeMillis() - old!!.checkedMs < 5 * 60_000L) continue
            val since = try { stayFromHistory(ctx, m.uid, lat, lon) } catch (_: Exception) { 0L }
            stays[m.uid] = Stay(lat, lon, since, System.currentTimeMillis())
        }
    }

    val me = Cloud.myUid
    val sorted = remember(st.members, nowTick, stays.toMap()) {
        st.members.map { m ->
            val h = stays[m.uid]?.sinceMs ?: 0L
            val best = listOf(m.sinceMs, h).filter { it > 0 }.minOrNull() ?: 0L
            if (best != m.sinceMs) m.copy(sinceMs = best) else m
        }.sortedWith(compareBy<Member> { it.uid != me }.thenByDescending { it.updatedMs })
    }
    val sel = sorted.firstOrNull { it.uid == selected }

    // the tab bar floats over the bottom of the map, so the sheet peeks up past it
    val barH = with(density) { st.barPx.toDp() }
    val peek = 300.dp + barH
    val peekPx = with(density) { peek.roundToPx() }
    // the sheet can be dragged up (everyone), or right down out of the way for a full map
    val sheet = rememberBottomSheetScaffoldState(bottomSheetState = rememberStandardBottomSheetState(
        initialValue = SheetValue.PartiallyExpanded, skipHiddenState = false))
    val hidden = sheet.bottomSheetState.targetValue == SheetValue.Hidden
    LaunchedEffect(hidden) { st.fullMap = hidden }
    DisposableEffect(Unit) { onDispose { st.fullMap = false } }
    val above = if (hidden) 20.dp else peek + 14.dp

    BottomSheetScaffold(
        scaffoldState = sheet,
        sheetPeekHeight = peek,
        sheetContainerColor = Bg,
        sheetShadowElevation = 16.dp,
        sheetDragHandle = null,
        sheetTonalElevation = 0.dp,
        sheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        containerColor = Bg,
        sheetContent = {
            Column(Modifier.fillMaxWidth().heightIn(max = 620.dp)) {
                // violet header: handle, family name, invite, sharing switch
                Column(Modifier.fillMaxWidth().background(if (xmas) XmasBrush else BrandBrush).padding(bottom = 14.dp)) {
                    if (xmas) FairyLights()
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(top = if (xmas) 0.dp else 10.dp, bottom = 8.dp).size(42.dp, 5.dp)
                        .clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.55f)))
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { showInvite = true }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(store.familyName.ifBlank { "Family" } + "".repeat(st.familyTick * 0), color = Color.White, fontSize = 26.sp,
                                    fontWeight = FontWeight.ExtraBold, maxLines = 1)
                                val out = sorted.count { !it.paused && it.lat != null }
                                Text("${sorted.size} member${if (sorted.size == 1) "" else "s"} · $out on the map", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                                if (xmas) Text(com.daveg27.huddle.Festive.line().also { nowTick.hashCode() }, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.PersonAdd, "Invite", tint = Color.White, modifier = Modifier.size(19.dp))
                            }
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Switch(sharing, modifier = Modifier.scale(0.85f), colors = SwitchDefaults.colors(
                                checkedThumbColor = Brand, checkedTrackColor = Color.White, checkedBorderColor = Color.White,
                                uncheckedThumbColor = Color.White, uncheckedTrackColor = Color.White.copy(alpha = 0.25f), uncheckedBorderColor = Color.White.copy(alpha = 0.6f)),
                                onCheckedChange = { on ->
                                    sharing = on; store.sharing = on
                                    if (on) LocationService.startIfNeeded(ctx) else { Cloud.upload(ctx, null, paused = true); LocationService.stop(ctx) }
                                })
                            Text(if (sharing) "Sharing" else "Paused", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TintChip("Check in", Icons.Default.CheckCircle, Good) {
                        scope.launch { sendWithLocation(ctx, "checkin") { "${store.name} checked in at $it" }; toast = "Check-in sent to the family" }
                    }
                    TintChip("Message", Icons.Default.Chat, Brand) { showMsg = true }
                    val shareOn = store.shareActive.also { shareTick.hashCode() }
                    TintChip(if (shareOn) "Link · until " + SimpleDateFormat("HH:mm", Locale.UK).format(Date(store.shareUntil)) else "Share link",
                        Icons.Default.Link, Color(0xFF1E88E5)) { showShare = true }
                    TintChip("Invite", Icons.Default.PersonAdd, Accent) { showInvite = true }
                }
                st.error?.let { Text(it, color = Accent, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp), fontSize = 13.sp) }
                if (historyDay != null && sel != null) {
                    HistoryBar(sel.name, historyDay!!, history, onDay = { historyDay = it }, onClose = { historyDay = null; fitKey++ })
                }
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp + barH)) {
                    if (sorted.size <= 1) item {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                            Text("Just you so far", color = Ink, fontWeight = FontWeight.SemiBold)
                            Text("Invite the family: they install Huddle and enter code ${store.code}.", color = Dim, fontSize = 14.sp)
                        }
                    }
                    items(sorted, key = { it.uid }) { m ->
                        MemberRow(m, m.uid == me, places[m.uid], nowTick, expanded = m.uid == selected,
                            onTap = {
                                selected = if (selected == m.uid) null else m.uid; historyDay = null; focusKey++
                                if (selected != null) scope.launch { sheet.bottomSheetState.partialExpand() }
                            },
                            onGo = { if (m.lat != null && m.lon != null) navigateTo(ctx, m.name, m.lat, m.lon) },
                            onHistory = { selected = m.uid; historyDay = System.currentTimeMillis(); scope.launch { sheet.bottomSheetState.partialExpand() } },
                            onDrives = { onDrives(m.uid, false) },
                            onWalks = { onDrives(m.uid, true) })
                    }
                }
            }
        }
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(top = inner.calculateTopPadding())) {
            val pins = sorted.filter { !it.paused && it.lat != null && it.lon != null && (historyDay == null || it.uid == selected) }
                .map {
                    val isSel = it.uid == selected
                    // caption bubbles: the selected person, or everyone when the family is small
                    val showCap = isSel || (selected == null && sorted.size <= 3) || it.moving().isNotBlank()
                    Pin(it.uid, it.lat!!, it.lon!!, it.label(), it.colourValue(), it.stale, it.photo,
                        if (showCap) it.caption() else null, it.badge(), big = isSel, moving = it.moving(), hat = xmas)
                }
            // Christmas Eve: Santa's on the map too, on his way to your house
            val santa = if (!xmas || historyDay != null) null else {
                nowTick.hashCode()
                val home = st.places.firstOrNull { it.name.equals("home", ignoreCase = true) }?.let { it.lat to it.lon }
                    ?: sorted.firstOrNull { it.uid == me }?.let { m -> if (m.lat != null && m.lon != null) m.lat to m.lon else null }
                home?.let { santaPin(it) }
            }
            HuddleMap(pins + listOfNotNull(santa), Modifier.fillMaxSize(),
                line = history.map { GeoPoint(it.second, it.third) },
                zones = st.places.map { Zone(it.lat, it.lon, it.radiusM, it.name) },
                fitKey = fitKey + (if (pins.isEmpty()) 0 else 1000),
                focus = sel?.let { m -> if (m.lat != null && m.lon != null && historyDay == null) GeoPoint(m.lat, m.lon) else null },
                focusKey = if (sel != null && historyDay == null) "${sel.uid}-$focusKey" else null,
                bottomPadPx = if (hidden) 0 else peekPx,
                edgePins = true,
                onPin = { if (it == SANTA) toast = "🎅 Santa is ${com.daveg27.huddle.Festive.santaWhere() ?: "back at the North Pole"}" else { selected = it; focusKey++ } })
            if (xmas) Snowfall(Modifier.matchParentSize())

            // top: alerts
            Box(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp)) {
                RoundButton(Icons.Default.Notifications, "Recent alerts") { showAlerts = true }
            }
            // sheet pulled right down: a pill to bring it back
            if (hidden) Surface(shape = RoundedCornerShape(26.dp), color = Brand, shadowElevation = 10.dp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp).clickable { scope.launch { sheet.bottomSheetState.partialExpand() } }) {
                Row(Modifier.background(BrandBrush).padding(horizontal = 20.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.KeyboardArrowUp, null, tint = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text("${store.familyName.ifBlank { "Family" }} · ${sorted.size}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
            // right, above the sheet: show me / show everyone
            Column(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = if (hidden) 84.dp else above), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RoundButton(Icons.Default.MyLocation, "Show me") { if (me != null) { selected = me; historyDay = null; focusKey++ } }
                RoundButton(Icons.Default.Groups, "Show everyone") { selected = null; historyDay = null; fitKey++ }
            }
            // left, above the sheet: SOS
            Surface(shape = RoundedCornerShape(26.dp), color = Danger, shadowElevation = 10.dp,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = if (hidden) 84.dp else above).clickable { showSos = true }) {
                Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("SOS", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp)
                }
            }
            toast?.let {
                Text(it, color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(14.dp).clip(RoundedCornerShape(14.dp))
                    .background(Good).padding(horizontal = 16.dp, vertical = 10.dp))
            }
        }
    }

    if (showInvite) InviteDialog(store.familyName, store.code) { showInvite = false }
    if (showAlerts) AlertsDialog { showAlerts = false }
    if (showMsg) MessageDialog(onSend = { text ->
        showMsg = false
        scope.launch { sendWithLocation(ctx, "msg") { _ -> "${store.name}: $text" }; toast = "Message sent" }
    }, onClose = { showMsg = false })
    if (showShare) ShareDialog { showShare = false; shareTick++ }
    if (showSos) SosDialog(onSend = {
        showSos = false
        scope.launch { sendWithLocation(ctx, "sos") { "${store.name} needs help near $it" }; toast = "SOS sent to the family" }
    }, onClose = { showSos = false })
}

@Composable
fun TintChip(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(50), color = Card, shadowElevation = 1.5.dp) {
        Row(Modifier.clickable { onClick() }.background(tint.copy(alpha = 0.10f)).padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(18.dp), tint = tint)
            Spacer(Modifier.width(6.dp))
            Text(text, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
        }
    }
}

@Composable
fun BatteryPill(b: Int, charging: Boolean) {
    val c = when { charging -> Good; b <= 15 -> Danger; b <= 35 -> Warn; else -> Good }
    Row(Modifier.clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.12f)).padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (charging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd, null, tint = c, modifier = Modifier.size(13.dp))
        Text("$b%", color = c, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun MemberRow(m: Member, isMe: Boolean, place: String?, tick: Int, expanded: Boolean,
              onTap: () -> Unit, onGo: () -> Unit, onHistory: () -> Unit, onDrives: () -> Unit, onWalks: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp), shape = RoundedCornerShape(20.dp),
        color = if (expanded) BrandSoft else Card, shadowElevation = if (expanded) 5.dp else 2.dp,
        border = if (expanded) androidx.compose.foundation.BorderStroke(1.5.dp, Brand.copy(alpha = 0.45f)) else null) {
    Column(Modifier.fillMaxWidth().clickable { onTap() }.padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                Avatar(m, 56.dp, ring = true)
                if (m.badge().isNotBlank()) Box(Modifier.align(Alignment.BottomEnd).size(22.dp).clip(CircleShape).background(Color.White),
                    contentAlignment = Alignment.Center) { Text(m.badge(), fontSize = 12.sp) }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (isMe) "${m.name} (you)" else m.name, color = Ink, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp,
                        maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                    m.battery?.let { b -> Spacer(Modifier.width(8.dp)); BatteryPill(b, m.charging) }
                }
                val where = when {
                    m.paused -> "Sharing paused"
                    m.lat == null -> "Waiting for location"
                    else -> place ?: "Locating…"
                }
                Text(where, color = if (m.paused) Warn else Ink, fontSize = 14.sp, maxLines = 1)
                if (m.onTrip && !m.paused) Text("→ ${m.tripTo} · arriving ${SimpleDateFormat("HH:mm", Locale.UK).format(Date(m.tripEta))}",
                    color = Brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                val now = System.currentTimeMillis().also { tick.hashCode() }
                val mph = m.speedMps?.let { (it * 2.237f).toInt() } ?: 0
                val (line, col) = when {
                    m.paused -> ago(m.updatedMs) to Dim
                    m.stale -> "Last seen ${ago(m.updatedMs)}" to Warn
                    m.moving().isNotBlank() -> "${movingEmoji(m.moving())} ${movingLabel(m.moving())}" + (if (mph >= 1) " · $mph mph" else "") to Brand
                    m.sinceMs > 0 && now - m.sinceMs >= 2 * 60_000L -> "Here for ${stayText(now - m.sinceMs)} · since " +
                        SimpleDateFormat("HH:mm", Locale.UK).format(Date(m.sinceMs)) to Dim
                    else -> "Updated ${ago(m.updatedMs)}" to Dim
                }
                Text(line, color = col, fontSize = 13.sp, maxLines = 1)
            }
            if (!isMe && !m.paused && m.lat != null) {
                Spacer(Modifier.width(8.dp))
                Surface(shape = RoundedCornerShape(50), color = Brand, shadowElevation = 3.dp) {
                    Row(Modifier.clickable { onGo() }.background(BrandBrush).padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Navigation, null, Modifier.size(17.dp), tint = Color.White)
                        Spacer(Modifier.width(4.dp)); Text("Go", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TintChip("History", Icons.Default.History, Brand, onHistory)
                TintChip("Drives", Icons.Default.DirectionsCar, Brand, onDrives)
                TintChip("Walks", Icons.Default.DirectionsWalk, Brand, onWalks)
            }
        }
    }
    }
}

@Composable
fun HistoryBar(name: String, day: Long, pts: List<Triple<Long, Double, Double>>, onDay: (Long) -> Unit, onClose: () -> Unit) {
    val fmt = remember { SimpleDateFormat("EEE d MMM", Locale.UK) }
    val tfmt = remember { SimpleDateFormat("HH:mm", Locale.UK) }
    val isToday = Cloud.dayKey(day) == Cloud.dayKey(System.currentTimeMillis())
    val oldest = System.currentTimeMillis() - 29 * 86_400_000L
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Card).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton({ onDay(day - 86_400_000L) }, enabled = day - 86_400_000L >= oldest) { Icon(Icons.Default.ChevronLeft, "Previous day", tint = Ink) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$name · ${if (isToday) "Today" else fmt.format(Date(day))}", color = Ink, fontWeight = FontWeight.SemiBold)
            Text(if (pts.isEmpty()) "No history for this day" else "${tfmt.format(Date(pts.first().first))} – ${tfmt.format(Date(pts.last().first))} · ${pts.size} points",
                color = Dim, fontSize = 12.sp)
        }
        IconButton({ onDay(day + 86_400_000L) }, enabled = !isToday) { Icon(Icons.Default.ChevronRight, "Next day", tint = Ink) }
        IconButton(onClose) { Icon(Icons.Default.Close, "Close history", tint = Ink) }
    }
}

@Composable
fun SosDialog(onSend: () -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(onDismissRequest = onClose,
        title = { Text("Send an SOS?") },
        text = { Text("Everyone in your family gets a loud alert with your location.") },
        confirmButton = {
            Button(onSend, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F), contentColor = Color.White)) { Text("Send SOS") }
        },
        dismissButton = {
            Row {
                TextButton({ onSend(); ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:999"))) }) { Text("SOS + call 999") }
                TextButton(onClose) { Text("Cancel") }
            }
        })
}

@Composable
fun AlertsDialog(close: () -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf<List<FamilyEvent>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val fmt = remember { SimpleDateFormat("EEE HH:mm", Locale.UK) }
    LaunchedEffect(Unit) { try { list = Cloud.recentEvents(ctx) } catch (e: Exception) { err = e.message } }
    AlertDialog(onDismissRequest = close, title = { Text("Recent alerts") },
        text = {
            when {
                err != null -> Text("Couldn't load: $err")
                list == null -> CircularProgressIndicator()
                list!!.isEmpty() -> Text("Nothing in the last 3 days.", color = Dim)
                else -> LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(list!!, key = { it.id }) { e ->
                        Column {
                            Text(e.text, color = if (e.type == "sos" || e.type == "crash") Accent else Color.White, fontSize = 15.sp)
                            Text(fmt.format(Date(e.timeMs)), color = Dim, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(close) { Text("Close") } })
}

@Composable
fun MessageDialog(onSend: (String) -> Unit, onClose: () -> Unit) {
    var custom by remember { mutableStateOf("") }
    val presets = listOf("On my way", "Running late", "Pick me up please", "I'm home", "Leaving now", "Call me when you can")
    AlertDialog(onDismissRequest = onClose, title = { Text("Message the family") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in presets) OutlinedButton({ onSend(p) }, Modifier.fillMaxWidth()) { Text(p) }
                OutlinedTextField(custom, { custom = it.take(120) }, Modifier.fillMaxWidth(), label = { Text("Or type a message") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                Text("Your location is sent with it.", color = Dim, fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton({ onSend(custom.trim()) }, enabled = custom.isNotBlank()) { Text("Send") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } })
}

@SuppressLint("MissingPermission")
@Composable
fun ShareDialog(close: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()
    val active = store.shareActive
    fun send(link: String) {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "See where I am live (link stops working when I end it): $link"), "Share live location"))
    }
    AlertDialog(onDismissRequest = close, title = { Text(if (active) "Sharing a live link" else "Share a live link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) {
                    Text("Anyone with the link can see where you are until ${SimpleDateFormat("HH:mm", Locale.UK).format(Date(store.shareUntil))}.")
                    OutlinedButton({ Cloud.shareLink(ctx)?.let { send(it) } }, Modifier.fillMaxWidth()) { Text("Send the link again") }
                } else {
                    Text("For someone outside the family, like a friend you're meeting or a taxi. They open a web page, no app needed. It stops by itself.", color = Dim, fontSize = 14.sp)
                    for ((label, h) in listOf("1 hour" to 1, "3 hours" to 3, "8 hours" to 8)) OutlinedButton({
                        scope.launch {
                            val l = try { LocationServices.getFusedLocationProviderClient(ctx).lastLocation.await() } catch (_: Exception) { null }
                            val link = Cloud.startShare(ctx, h, l)
                            LocationService.startIfNeeded(ctx)
                            if (link.isNotBlank()) send(link)
                            close()
                        }
                    }, Modifier.fillMaxWidth()) { Text("Share for $label") }
                }
            }
        },
        confirmButton = { if (active) TextButton({ Cloud.stopShare(ctx); close() }) { Text("Stop sharing", color = Accent) } },
        dismissButton = { TextButton(close) { Text("Close") } })
}
