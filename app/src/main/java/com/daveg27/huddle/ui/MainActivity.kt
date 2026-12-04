package com.daveg27.huddle.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.core.content.ContextCompat
import com.daveg27.huddle.Cloud
import com.daveg27.huddle.LocationService
import com.daveg27.huddle.Member
import com.daveg27.huddle.Store
import com.daveg27.huddle.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.util.Locale

private val Bg = Color(0xFF0E1116)
private val Card = Color(0xFF1A1F27)
private val Accent = Color(0xFFFF7A59)
private val Dim = Color(0xFF9AA4B2)
private val Good = Color(0xFF7CE08A)
private val Warn = Color(0xFFFFC857)
private val Palette = listOf(0xFFFF7A59, 0xFF4FC3F7, 0xFF7CE08A, 0xFFFFC857, 0xFFB39DDB, 0xFFF06292, 0xFF4DB6AC, 0xFFFF8A65)

fun colourFor(uid: String) = Palette[(uid.hashCode() and 0x7fffffff) % Palette.size]

class MainActivity : ComponentActivity() {
    companion object { val resumes = MutableStateFlow(0) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Card, onPrimary = Color.Black)) {
                Surface(Modifier.fillMaxSize(), color = Bg) { Root() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumes.value++
        LocationService.startIfNeeded(this)
    }
}

private fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
private fun hasBackground(ctx: Context) = Build.VERSION.SDK_INT < 29 || has(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
private fun batteryFree(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

@Composable
fun Root() {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val tick by MainActivity.resumes.collectAsState()
    var inFamily by remember { mutableStateOf(store.inFamily) }
    var skipSetup by remember { mutableStateOf(false) }
    val perms = remember(tick, inFamily) { LocationService.hasLocation(ctx) && hasBackground(ctx) && (batteryFree(ctx) || store.askedBattery) }

    when {
        !inFamily -> Onboarding { inFamily = true; LocationService.startIfNeeded(ctx) }
        !perms && !skipSetup -> PermissionSetup(tick) { skipSetup = true; LocationService.startIfNeeded(ctx) }
        else -> FamilyScreen(onLeft = { inFamily = false })
    }
}

@Composable
fun Title(text: String, sub: String? = null) {
    Text(text, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
    if (sub != null) { Spacer(Modifier.height(6.dp)); Text(sub, color = Dim, fontSize = 15.sp) }
}

@Composable
fun BigButton(text: String, enabled: Boolean = true, outline: Boolean = false, onClick: () -> Unit) {
    if (outline) OutlinedButton(onClick, Modifier.fillMaxWidth().height(54.dp), enabled = enabled, shape = RoundedCornerShape(14.dp)) { Text(text, fontSize = 17.sp) }
    else Button(onClick, Modifier.fillMaxWidth().height(54.dp), enabled = enabled, shape = RoundedCornerShape(14.dp)) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
}

// ---------------- Create / join ----------------

@Composable
fun Onboarding(done: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(Store(ctx).name) }
    var mode by remember { mutableStateOf(0) } // 0 choose, 1 create, 2 join
    var family by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Spacer(Modifier.height(24.dp))
        Title("Huddle", "See where your family are, and get there with Zipvia.")
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(name, { name = it.take(20) }, Modifier.fillMaxWidth(), label = { Text("Your name") }, singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
        when (mode) {
            0 -> {
                BigButton("Start a new family", enabled = name.isNotBlank()) { mode = 1 }
                BigButton("Join with a code", enabled = name.isNotBlank(), outline = true) { mode = 2 }
            }
            1 -> {
                OutlinedTextField(family, { family = it.take(24) }, Modifier.fillMaxWidth(), label = { Text("Family name (e.g. The Gs)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
                BigButton(if (busy) "Creating…" else "Create family", enabled = !busy && family.isNotBlank()) {
                    busy = true; error = null
                    scope.launch {
                        try { Cloud.createFamily(ctx, family.trim(), name.trim()); done() }
                        catch (e: Exception) { error = "Couldn't create the family: ${e.message}" }
                        busy = false
                    }
                }
                TextButton({ mode = 0 }) { Text("Back") }
            }
            2 -> {
                OutlinedTextField(code, { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(6) }, Modifier.fillMaxWidth(),
                    label = { Text("6-character family code") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
                BigButton(if (busy) "Joining…" else "Join family", enabled = !busy && code.length == 6) {
                    busy = true; error = null
                    scope.launch {
                        try { val msg = Cloud.joinFamily(ctx, code, name.trim()); if (msg == null) done() else error = msg }
                        catch (e: Exception) { error = "Couldn't join: ${e.message}" }
                        busy = false
                    }
                }
                TextButton({ mode = 0 }) { Text("Back") }
            }
        }
        error?.let { Text(it, color = Accent) }
        Spacer(Modifier.weight(1f))
        Text("Your location is only ever shared with people in your family. You can pause sharing any time, and a notification always shows while it's on.",
            color = Dim, fontSize = 13.sp)
    }
}

// ---------------- Permissions ----------------

@Composable
fun PermissionSetup(tick: Int, skip: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    var refresh by remember { mutableStateOf(0) }
    val fg = remember(tick, refresh) { LocationService.hasLocation(ctx) }
    val bg = remember(tick, refresh) { hasBackground(ctx) }
    val batt = remember(tick, refresh) { batteryFree(ctx) }

    val fgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Spacer(Modifier.height(16.dp))
        Title("Three quick settings", "So your family can see you even when Huddle is closed.")
        Spacer(Modifier.height(4.dp))
        Step(1, "Location", "Lets Huddle find this phone.", fg) {
            val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= 33) list += Manifest.permission.POST_NOTIFICATIONS
            fgLauncher.launch(list.toTypedArray())
        }
        Step(2, "Allow all the time", "On the next screen pick \"Allow all the time\", so sharing carries on after a restart.", bg, enabled = fg) {
            if (Build.VERSION.SDK_INT >= 29) bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        Step(3, "Don't let battery saver stop it", "Samsung phones otherwise put Huddle to sleep. Tap Allow.", batt, enabled = fg) {
            store.askedBattery = true
            try {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
            } catch (_: Exception) {
                ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
        Spacer(Modifier.weight(1f))
        if (fg) TextButton(skip, Modifier.align(Alignment.CenterHorizontally)) { Text("Skip for now", color = Dim) }
    }
}

@Composable
fun Step(n: Int, title: String, body: String, done: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(if (done) Good else Accent), contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.Default.Check, null, tint = Color.Black) else Text("$n", color = Color.Black, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(body, color = Dim, fontSize = 14.sp)
        }
        if (!done) { Spacer(Modifier.width(8.dp)); Button(onClick, enabled = enabled) { Text("Allow") } }
    }
}

// ---------------- Family ----------------

fun ago(ms: Long): String {
    if (ms <= 0) return "not seen yet"
    val m = (System.currentTimeMillis() - ms) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "${m} min ago"
        m < 60 * 24 -> "${m / 60} hr ago"
        else -> "${m / (60 * 24)} days ago"
    }
}

@Suppress("DEPRECATION")
suspend fun placeName(ctx: Context, lat: Double, lon: Double): String? = withContext(Dispatchers.IO) {
    try {
        val a = Geocoder(ctx, Locale.UK).getFromLocation(lat, lon, 1)?.firstOrNull() ?: return@withContext null
        listOfNotNull(a.thoroughfare ?: a.featureName, a.locality ?: a.subAdminArea).distinct().joinToString(", ").ifBlank { null }
    } catch (_: Exception) { null }
}

fun navigateTo(ctx: Context, m: Member) {
    val lat = m.lat ?: return; val lon = m.lon ?: return
    val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(${Uri.encode(m.name)})")
    val zipvia = Intent(Intent.ACTION_VIEW, uri).setPackage("com.daveg.apex")
    val i = if (zipvia.resolveActivity(ctx.packageManager) != null) zipvia else Intent.createChooser(Intent(Intent.ACTION_VIEW, uri), "Navigate with")
    try { ctx.startActivity(i) } catch (_: Exception) { }
}

fun markerIcon(ctx: Context, m: Member): BitmapDrawable {
    val d = ctx.resources.displayMetrics.density
    val size = (44 * d).toInt()
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val stale = System.currentTimeMillis() - m.updatedMs > 60 * 60_000L
    p.color = android.graphics.Color.WHITE; c.drawCircle(size / 2f, size / 2f, size / 2f, p)
    p.color = if (stale) 0xFF7A828E.toInt() else colourFor(m.uid).toInt(); c.drawCircle(size / 2f, size / 2f, size / 2f - 3 * d, p)
    p.color = android.graphics.Color.BLACK; p.textSize = 20 * d; p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true
    c.drawText(m.name.take(1).uppercase(), size / 2f, size / 2f - (p.descent() + p.ascent()) / 2, p)
    return BitmapDrawable(ctx.resources, bmp)
}

@Composable
fun FamilyScreen(onLeft: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()
    var members by remember { mutableStateOf(Member.listFromJson(store.membersJson)) }
    var error by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(store.sharing) }
    var menu by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    var showLeave by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf<GeoPoint?>(null) }
    var fitted by remember { mutableStateOf(false) }
    val places = remember { mutableStateMapOf<String, String>() }
    var nowTick by remember { mutableStateOf(0) }

    DisposableEffect(Unit) {
        var reg: com.google.firebase.firestore.ListenerRegistration? = null
        val job = scope.launch {
            try { Cloud.signIn(); reg = Cloud.listen(ctx, { members = it; error = null }, { error = it }) }
            catch (e: Exception) { error = "Can't connect: ${e.message}" }
        }
        onDispose { job.cancel(); reg?.remove() }
    }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000); nowTick++ } }
    LaunchedEffect(members) {
        for (m in members) {
            val lat = m.lat ?: continue; val lon = m.lon ?: continue
            placeName(ctx, lat, lon)?.let { places[m.uid] = it }
        }
    }

    val me = Cloud.myUid
    val sorted = remember(members, nowTick) { members.sortedWith(compareBy<Member> { it.uid != me }.thenByDescending { it.updatedMs }) }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        // Top bar
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(store.familyName.ifBlank { "Family" }, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(if (sharing) "Sharing your location" else "Sharing paused", color = if (sharing) Good else Warn, fontSize = 13.sp)
            }
            Switch(sharing, { on ->
                sharing = on; store.sharing = on
                if (on) LocationService.startIfNeeded(ctx) else { Cloud.upload(ctx, null, paused = true); LocationService.stop(ctx) }
            })
            Box {
                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Menu", tint = Color.White) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Invite someone") }, { menu = false; showInvite = true }, leadingIcon = { Icon(Icons.Default.PersonAdd, null) })
                    DropdownMenuItem({ Text("Check for update") }, { menu = false; showUpdate = true }, leadingIcon = { Icon(Icons.Default.SystemUpdate, null) })
                    DropdownMenuItem({ Text("Leave family") }, { menu = false; showLeave = true }, leadingIcon = { Icon(Icons.Default.Logout, null) })
                }
            }
        }

        // Map
        Box(Modifier.fillMaxWidth().weight(1.1f).padding(horizontal = 12.dp).clip(RoundedCornerShape(18.dp))) {
            AndroidView(factory = { c ->
                MapView(c).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
                    controller.setZoom(6.0); controller.setCenter(GeoPoint(54.0, -2.5))
                }
            }, update = { map ->
                map.overlays.removeAll { it is Marker }
                val pts = mutableListOf<GeoPoint>()
                for (m in sorted) {
                    if (m.paused) continue
                    val lat = m.lat ?: continue; val lon = m.lon ?: continue
                    val gp = GeoPoint(lat, lon); pts += gp
                    map.overlays.add(Marker(map).apply {
                        position = gp; icon = markerIcon(ctx, m); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        title = m.name; snippet = ago(m.updatedMs)
                    })
                }
                focus?.let { f -> map.controller.animateTo(f, 16.0, 600L); focus = null }
                if (!fitted && pts.isNotEmpty()) {
                    fitted = true
                    map.post {
                        if (pts.size == 1) { map.controller.setZoom(15.0); map.controller.setCenter(pts[0]) }
                        else map.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.5f), false, 60)
                    }
                }
                map.invalidate()
            }, modifier = Modifier.fillMaxSize())
            SmallFloatingActionButton({ fitted = false }, Modifier.align(Alignment.BottomEnd).padding(10.dp), containerColor = Card) {
                Icon(Icons.Default.ZoomOutMap, "Show everyone", tint = Color.White)
            }
        }

        error?.let { Text(it, color = Accent, modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp), fontSize = 13.sp) }

        // List
        LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (sorted.size <= 1) item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(16.dp)) {
                    Text("Just you so far", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("Invite the family: they install Huddle and enter code ${store.code}.", color = Dim, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Button({ showInvite = true }) { Text("Invite") }
                }
            }
            items(sorted, key = { it.uid }) { m ->
                MemberRow(m, m.uid == me, places[m.uid], nowTick,
                    onShow = { if (m.lat != null && m.lon != null) focus = GeoPoint(m.lat, m.lon) },
                    onGo = { navigateTo(ctx, m) })
            }
        }
    }

    if (showInvite) InviteDialog(store.familyName, store.code) { showInvite = false }
    if (showUpdate) UpdateDialog { showUpdate = false }
    if (showLeave) AlertDialog(onDismissRequest = { showLeave = false },
        title = { Text("Leave ${store.familyName}?") },
        text = { Text("You'll stop sharing and won't see the family. You can rejoin with the code ${store.code}.") },
        confirmButton = { TextButton({
            showLeave = false
            scope.launch { LocationService.stop(ctx); Cloud.leaveFamily(ctx); onLeft() }
        }) { Text("Leave") } },
        dismissButton = { TextButton({ showLeave = false }) { Text("Cancel") } })
}

@Composable
fun MemberRow(m: Member, isMe: Boolean, place: String?, tick: Int, onShow: () -> Unit, onGo: () -> Unit) {
    val stale = System.currentTimeMillis() - m.updatedMs > 60 * 60_000L
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).clickable { onShow() }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(if (stale) Color(0xFF7A828E) else Color(colourFor(m.uid))), contentAlignment = Alignment.Center) {
            Text(m.name.take(1).uppercase(), color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(if (isMe) "${m.name} (you)" else m.name, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            val where = when {
                m.paused -> "Sharing paused"
                m.lat == null -> "Waiting for location"
                else -> place ?: "Locating…"
            }
            Text(where, color = if (m.paused) Warn else Color(0xFFD6DCE4), fontSize = 14.sp, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ago(m.updatedMs).also { tick.hashCode() }, color = if (stale) Warn else Dim, fontSize = 13.sp)
                val mph = m.speedMps?.let { (it * 2.237f).toInt() } ?: 0
                if (!m.paused && mph >= 5) Text("  ·  $mph mph", color = Dim, fontSize = 13.sp)
                m.battery?.let { b ->
                    Text("  ·  ", color = Dim, fontSize = 13.sp)
                    Icon(if (m.charging) Icons.Default.BatteryChargingFull else Icons.Default.BatteryStd, null,
                        tint = if (b <= 15 && !m.charging) Accent else Dim, modifier = Modifier.size(14.dp))
                    Text("$b%", color = if (b <= 15 && !m.charging) Accent else Dim, fontSize = 13.sp)
                }
            }
        }
        if (!isMe && !m.paused && m.lat != null) {
            FilledTonalButton(onGo, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Icon(Icons.Default.Navigation, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Go")
            }
        }
    }
}

@Composable
fun InviteDialog(family: String, code: String, close: () -> Unit) {
    val ctx = LocalContext.current
    val msg = "Join $family on Huddle so we can see each other on the map.\n\n1. Install Huddle: https://github.com/DaveG27/huddle/releases/latest\n2. Choose \"Join with a code\" and enter: $code"
    AlertDialog(onDismissRequest = close,
        title = { Text("Invite to $family") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text("Family code", color = Dim)
                Text(code.chunked(3).joinToString(" "), fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Accent, letterSpacing = 4.sp)
                Spacer(Modifier.height(8.dp))
                Text("They install Huddle, tap \"Join with a code\" and type this in.", color = Dim, fontSize = 14.sp)
            }
        },
        confirmButton = { TextButton({
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, msg), "Send invite"))
            close()
        }) { Text("Send invite") } },
        dismissButton = { TextButton(close) { Text("Close") } })
}

@Composable
fun UpdateDialog(close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf("Checking…") }
    var update by remember { mutableStateOf<Updater.Update?>(null) }
    var progress by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        try {
            update = withContext(Dispatchers.IO) { Updater.check() }
            state = if (update == null) "You're on the latest version (${Updater.currentName})." else "Version ${update!!.name} is ready.\n${update!!.notes}"
        } catch (e: Exception) { state = e.message ?: "Couldn't check" }
    }
    AlertDialog(onDismissRequest = close, title = { Text("Updates") },
        text = {
            Column {
                Text(state)
                progress?.let { p -> Spacer(Modifier.height(12.dp)); if (p >= 0) LinearProgressIndicator(progress = { p / 100f }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
        },
        confirmButton = {
            val u = update
            if (u != null && progress == null) TextButton({
                if (Updater.needsPermission(ctx)) { ctx.startActivity(Updater.permissionIntent(ctx)); return@TextButton }
                progress = -1
                scope.launch {
                    try {
                        val f = withContext(Dispatchers.IO) { Updater.download(ctx, u) { p -> progress = p } }
                        Updater.install(ctx, f); close()
                    } catch (e: Exception) { state = e.message ?: "Download failed"; progress = null }
                }
            }) { Text("Install") }
        },
        dismissButton = { TextButton(close) { Text("Close") } })
}
