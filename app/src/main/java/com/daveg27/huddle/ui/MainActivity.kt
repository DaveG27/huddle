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

// Light theme (clean, map-first), Huddle's own coral accent
val Bg = Color(0xFFF3F4F7)
val Card = Color(0xFFFFFFFF)
val Ink = Color(0xFF15171C)
val Accent = Color(0xFFFF6A45)
val Dim = Color(0xFF6B7280)
val Good = Color(0xFF16A061)
val Warn = Color(0xFFC27C0E)
val Danger = Color(0xFFE5484D)
/** Huddle's brand: a violet gradient for headers, buttons and highlights. */
val Brand = Color(0xFF6D4AFF)
val Brand2 = Color(0xFFA35CFF)
val BrandSoft = Color(0xFFF0EBFF)
val BrandBrush get() = androidx.compose.ui.graphics.Brush.linearGradient(listOf(Brand, Brand2))
val Palette = listOf(0xFFFF7A59, 0xFF4FC3F7, 0xFF7CE08A, 0xFFFFC857, 0xFFB39DDB, 0xFFF06292, 0xFF4DB6AC, 0xFFFF8A65)

fun colourFor(uid: String) = Palette[(uid.hashCode() and 0x7fffffff) % Palette.size]

class MainActivity : ComponentActivity() {
    companion object {
        val resumes = MutableStateFlow(0)
        /** Member to show when opened from an alert. */
        val focusUid = MutableStateFlow<String?>(null)
        /** Tab to open (e.g. Settings from a join request alert). */
        val openTab = MutableStateFlow<Int?>(null)
        /** Family code from an invite link, waiting to be used. */
        val inviteCode = MutableStateFlow<String?>(null)

        fun readInvite(i: Intent?) {
            val u = i?.data ?: return
            if (u.scheme == "huddle" && u.host == "join") {
                u.getQueryParameter("c")?.uppercase()?.filter { it.isLetterOrDigit() }?.take(6)
                    ?.takeIf { it.length == 6 }?.let { inviteCode.value = it }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.getStringExtra("focus")?.let { focusUid.value = it }
        intent?.getIntExtra("tab", -1)?.takeIf { it >= 0 }?.let { openTab.value = it }
        readInvite(intent)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Brand, background = Bg, surface = Card, onPrimary = Color.White, onSurface = Ink, onBackground = Ink, surfaceVariant = Color(0xFFE9EBF0), secondaryContainer = BrandSoft, onSecondaryContainer = Color(0xFF3A22B8))) {
                Surface(Modifier.fillMaxSize(), color = Bg) { Root() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("focus")?.let { focusUid.value = it }
        intent.getIntExtra("tab", -1).takeIf { it >= 0 }?.let { openTab.value = it }
        readInvite(intent)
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

    val invite by MainActivity.inviteCode.collectAsState()
    if (inFamily && invite != null) {
        val same = invite == store.code
        AlertDialog(onDismissRequest = { MainActivity.inviteCode.value = null },
            title = { Text(if (same) "You're already in" else "Already in a family") },
            text = { Text(if (same) "You're already a member of ${store.familyName}." else
                "You're in ${store.familyName}. To join a different family, leave this one first (Settings › Leave family), then open the invite link again.") },
            confirmButton = { TextButton({ MainActivity.inviteCode.value = null }) { Text("OK") } })
    }
    when {
        !inFamily -> Onboarding { inFamily = true; LocationService.startIfNeeded(ctx) }
        !perms && !skipSetup -> PermissionSetup(tick) { skipSetup = true; LocationService.startIfNeeded(ctx) }
        else -> Home(onLeft = { inFamily = false })
    }
}

@Composable
fun Title(text: String, sub: String? = null) {
    Text(text, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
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
    // 0 choose, 1 create, 2 join, 3 waiting for the owner to accept
    var mode by remember { mutableStateOf(if (Store(ctx).pendingFamily.isNotBlank()) 3 else 0) }
    var family by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val invite by MainActivity.inviteCode.collectAsState()
    LaunchedEffect(invite) {
        invite?.let { code = it; mode = 2; MainActivity.inviteCode.value = null }
    }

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
                // New or reset phone: get your family back with your Google account
                TextButton({
                    val act = ctx as? android.app.Activity ?: return@TextButton
                    busy = true; error = null
                    scope.launch {
                        val msg = Cloud.googleSignIn(act)
                        busy = false
                        when {
                            msg == null && Store(ctx).inFamily -> done()
                            msg == null -> error = "Signed in. No family on this account yet - start or join one above."
                            !msg.isNullOrBlank() -> error = msg
                        }
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(if (busy) "Signing in…" else "Used Huddle before? Sign in with Google", fontSize = 15.sp)
                }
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
                        try {
                            val msg = Cloud.joinFamily(ctx, code, name.trim())
                            when (msg) { null -> done(); Cloud.PENDING -> mode = 3; else -> error = msg }
                        }
                        catch (e: Exception) { error = "Couldn't join: ${e.message}" }
                        busy = false
                    }
                }
                TextButton({ mode = 0 }) { Text("Back") }
            }
            3 -> {
                // Waiting for the family's owner to tap Accept
                LaunchedEffect(Unit) {
                    while (true) {
                        val r = try { Cloud.checkJoin(ctx) } catch (e: Exception) { "waiting" }
                        if (r == "joined") { done(); break }
                        if (r == "declined") { mode = 0; error = "Your request wasn't accepted. Check with the person who invited you."; break }
                        kotlinx.coroutines.delay(5_000)
                    }
                }
                Card(colors = CardDefaults.cardColors(containerColor = BrandSoft), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Waiting to be accepted", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
                        Text("The family's owner has been told you'd like to join. You'll go straight in as soon as they accept - you can leave this screen open or come back later.",
                            color = Dim, fontSize = 14.sp)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                TextButton({ scope.launch { Cloud.cancelJoin(ctx); mode = 0 } }) { Text("Cancel request") }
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
                if (com.daveg27.huddle.BuildConfig.PLAY) ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                else ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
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
            Text(title, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(body, color = Dim, fontSize = 14.sp)
        }
        if (!done) { Spacer(Modifier.width(8.dp)); Button(onClick, enabled = enabled) { Text("Allow") } }
    }
}

@Composable
fun InviteDialog(family: String, code: String, close: () -> Unit) {
    val ctx = LocalContext.current
    val link = "https://daveg27.github.io/huddle/join.html?c=$code&f=" + Uri.encode(family)
    val msg = "Join $family on Huddle so we can see each other on the map.\n\nTap to join: $link\n\n(Or install Huddle, choose \"Join with a code\" and enter $code)"
    AlertDialog(onDismissRequest = close,
        title = { Text("Invite to $family") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text("Family code", color = Dim)
                Text(code.chunked(3).joinToString(" "), fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Accent, letterSpacing = 4.sp)
                Spacer(Modifier.height(8.dp))
                Text("Send them the invite link: one tap installs Huddle (if needed) and fills in the code.", color = Dim, fontSize = 14.sp)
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
