@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.daveg27.huddle.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import com.daveg27.huddle.BuildConfig
import com.daveg27.huddle.Cloud
import com.daveg27.huddle.LocationService
import com.daveg27.huddle.Member
import com.daveg27.huddle.Store
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale

private val Emojis = listOf("", "😀", "😎", "🚗", "🏃", "👩", "👨", "👧", "👦", "👵", "👴", "🐶", "⭐", "❤️", "⚽")

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, color = Accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        content()
    }
}

@Composable
fun ToggleRow(title: String, sub: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink, fontSize = 16.sp)
            if (sub != null) Text(sub, color = Dim, fontSize = 13.sp)
        }
        Switch(value, onChange)
    }
}

@Composable
fun SettingsTab(st: HomeState, onLeft: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()
    val me = Cloud.myUid
    val isOwner = me != null && store.owner == me
    var name by remember { mutableStateOf(store.name) }
    var colour by remember { mutableStateOf(if (store.colour != 0L) store.colour else colourFor(me ?: "")) }
    var emoji by remember { mutableStateOf(store.emoji) }
    var photo by remember { mutableStateOf(store.photo) }
    var familyName by remember(st.familyTick) { mutableStateOf(store.familyName) }
    var saved by remember { mutableStateOf<String?>(null) }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val b64 = withContext(Dispatchers.IO) { squarePhoto(ctx, uri) }
            if (b64 != null) { photo = b64; Cloud.updatePhoto(ctx, b64); saved = "Photo saved" } else saved = "Couldn't read that photo"
        }
    }
    var placeAlerts by remember { mutableStateOf(store.placeAlerts) }
    var battAlerts by remember { mutableStateOf(store.batteryAlerts) }
    var driveAlerts by remember { mutableStateOf(store.driveAlerts) }
    var crash by remember { mutableStateOf(store.crashDetection) }
    var tripAlerts by remember { mutableStateOf(store.tripAlerts) }
    var weekly by remember { mutableStateOf(store.weeklySummary) }
    var showWeek by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    var showUpdate by remember { mutableStateOf(false) }
    var showLeave by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Member?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp, top = 4.dp))

        Section("Account") {
            var guest by remember { mutableStateOf(Cloud.isGuest) }
            var acct by remember { mutableStateOf(Cloud.email) }
            var busy by remember { mutableStateOf(false) }
            var msg by remember { mutableStateOf<String?>(null) }
            if (guest) {
                Text("You're using Huddle as a guest. Sign in with Google so you keep your place in the family if you change or reset your phone.",
                    color = Dim, fontSize = 14.sp)
                Button({
                    val act = ctx as? android.app.Activity ?: return@Button
                    busy = true; msg = null
                    scope.launch {
                        val r = Cloud.googleSignIn(act)
                        busy = false
                        guest = Cloud.isGuest; acct = Cloud.email
                        msg = if (r == null) "Signed in - you're all set" else r.ifBlank { null }
                    }
                }, enabled = !busy, shape = RoundedCornerShape(12.dp)) { Text(if (busy) "Signing in…" else "Sign in with Google") }
            } else {
                Text("Signed in with Google" + (acct?.let { " as $it" } ?: ""), color = Ink, fontSize = 15.sp)
                Text("Your place in the family is safe if you change or reset your phone - just sign in again.", color = Dim, fontSize = 13.sp)
            }
            msg?.let { Text(it, color = Accent, fontSize = 13.sp) }
        }

        Section("You") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val pbmp = remember(photo) { photoBitmap(photo)?.asImageBitmap() }
                Box(Modifier.size(64.dp).clip(CircleShape).background(Color(colour)).clickable { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    contentAlignment = Alignment.Center) {
                    if (pbmp != null) Image(pbmp, "Your photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Text(emoji.ifBlank { name.take(1).uppercase() }, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                OutlinedTextField(name, { name = it.take(20) }, Modifier.weight(1f), label = { Text("Your name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text(if (photo.isBlank()) "Add a photo" else "Change photo")
                }
                if (photo.isNotBlank()) TextButton({ photo = ""; Cloud.updatePhoto(ctx, "") }) { Text("Remove") }
            }
            Text("Your photo shows on the family map. Without one, your colour and icon are used.", color = Dim, fontSize = 12.sp)
            Text("Colour", color = Dim, fontSize = 13.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (c in Palette) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(Color(c))
                        .then(if (c == colour) Modifier.border(3.dp, Ink, CircleShape) else Modifier).clickable { colour = c })
                }
            }
            Text("Map icon", color = Dim, fontSize = 13.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (e in Emojis) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(if (e == emoji) Accent.copy(alpha = 0.35f) else Bg).clickable { emoji = e },
                        contentAlignment = Alignment.Center) { Text(e.ifBlank { "Aa" }, fontSize = if (e.isBlank()) 13.sp else 20.sp, color = Ink) }
                }
            }
            Button({ Cloud.updateProfile(ctx, name.trim().ifBlank { store.name }, colour, emoji); saved = "Saved" }, enabled = name.isNotBlank()) { Text("Save") }
            saved?.let { Text(it, color = Good, fontSize = 13.sp) }
        }

        Section("Family") {
            if (isOwner) {
                OutlinedTextField(familyName, { familyName = it.take(24) }, Modifier.fillMaxWidth(), label = { Text("Family name") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
                Button({ scope.launch { try { Cloud.renameFamily(ctx, familyName.trim()); saved = "Family renamed" } catch (e: Exception) { saved = "Couldn't rename: ${e.message}" } } },
                    enabled = familyName.isNotBlank() && familyName.trim() != store.familyName) { Text("Rename family") }
            } else Text(store.familyName, color = Ink, fontSize = 17.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Family code", color = Dim, fontSize = 13.sp)
                    Text(store.code.chunked(3).joinToString(" "), color = Ink, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                }
                Button({ showInvite = true }) { Text("Invite") }
            }
            if (isOwner) {
                var approval by remember(st.familyTick) { mutableStateOf(store.approval) }
                var showNewCode by remember { mutableStateOf(false) }
                ToggleRow("Approve new members", "People using the code or an invite link wait until you accept them", approval) { on ->
                    approval = on
                    scope.launch { try { Cloud.setApproval(ctx, on) } catch (e: Exception) { approval = !on; saved = "Couldn't change that: ${e.message}" } }
                }
                OutlinedButton({ showNewCode = true }) { Text("Make a new family code") }
                if (showNewCode) AlertDialog(onDismissRequest = { showNewCode = false },
                    title = { Text("New family code?") },
                    text = { Text("The current code and any invite links you've sent will stop working. Everyone already in the family stays in.") },
                    confirmButton = { TextButton({
                        showNewCode = false
                        scope.launch { saved = try { "New code: " + Cloud.newFamilyCode(ctx) } catch (e: Exception) { "Couldn't change the code: ${e.message}" } }
                    }) { Text("New code") } },
                    dismissButton = { TextButton({ showNewCode = false }) { Text("Cancel") } })

                // People waiting to be accepted
                val requests = remember { mutableStateListOf<Cloud.JoinRequest>() }
                DisposableEffect(Unit) {
                    val reg = Cloud.listenRequests(ctx) { requests.clear(); requests.addAll(it) }
                    onDispose { reg?.remove() }
                }
                if (requests.isNotEmpty()) {
                    Text("Waiting to join", color = Dim, fontSize = 13.sp)
                    for (r in requests) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(32.dp).clip(CircleShape).background(Color(if (r.colour != 0L) r.colour else colourFor(r.uid))), contentAlignment = Alignment.Center) {
                                Text(r.emoji.ifBlank { r.name.take(1).uppercase() }, color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(r.name, color = Ink, modifier = Modifier.weight(1f))
                            TextButton({ scope.launch { try { Cloud.declineRequest(ctx, r) } catch (_: Exception) { } } }) { Text("Decline", color = Dim) }
                            Button({ scope.launch { try { Cloud.acceptRequest(ctx, r); saved = "${r.name} has joined" } catch (e: Exception) { saved = "Couldn't accept: ${e.message}" } } },
                                shape = RoundedCornerShape(10.dp)) { Text("Accept") }
                        }
                    }
                }
            }
            Text("Members", color = Dim, fontSize = 13.sp)
            for (m in st.members.sortedBy { it.uid != me }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(m.colourValue())), contentAlignment = Alignment.Center) {
                        Text(m.label(), color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(m.name + (if (m.uid == me) " (you)" else "") + (if (m.uid == store.owner) " · owner" else ""), color = Ink, modifier = Modifier.weight(1f))
                    if (isOwner && m.uid != me) TextButton({ removing = m }) { Text("Remove", color = Accent) }
                }
            }
        }

        Section("Alerts") {
            ToggleRow("Arrivals & departures", "When someone gets to or leaves a saved place", placeAlerts) { placeAlerts = it; store.placeAlerts = it }
            ToggleRow("Low battery", "When someone's phone drops to 15%", battAlerts) { battAlerts = it; store.batteryAlerts = it }
            ToggleRow("Finished drives", "Each time someone finishes a drive", driveAlerts) { driveAlerts = it; store.driveAlerts = it }
            ToggleRow("Zipvia trips", "When someone sets off with Zipvia, is 5 minutes away, and arrives", tripAlerts) { tripAlerts = it; store.tripAlerts = it }
            ToggleRow("Weekly summary", "Sunday evening: miles, driving scores and time at places", weekly) { weekly = it; store.weeklySummary = it }
            OutlinedButton({ showWeek = true }) { Text("See this week's summary") }
            Text("SOS, crash and check-in alerts always come through. Alerts arrive while your own sharing is on.", color = Dim, fontSize = 12.sp)
        }

        if (com.daveg27.huddle.Festive.inSeason()) Section("Christmas") {
            var xmas by remember { mutableStateOf(store.christmas) }
            ToggleRow("Christmas look", "Santa hats, a little snow and the countdown, until Twelfth Night. Just on this phone.", xmas) { xmas = it; store.christmas = it }
        }

        Section("Safety") {
            ToggleRow("Crash detection", "If a hard impact at 25 mph+ is followed by the car stopping within seconds, you get 60 seconds to say you're OK before the family is alerted. Dropped phones are ignored.", crash) {
                crash = it; store.crashDetection = it
            }
            OutlinedButton({ LocationService.send(ctx, LocationService.ACTION_TEST_CRASH) }, enabled = crash) { Text("Test the crash screen (doesn't alert anyone)") }
        }

        Section("TV & Home Assistant") {
            var hook by remember { mutableStateOf(store.haWebhook) }
            Text("Paste your Home Assistant link: family alerts pop up on the TV, and Home Assistant knows who's home (needs a saved place called \"Home\").",
                color = Dim, fontSize = 13.sp)
            OutlinedTextField(hook, { hook = it }, Modifier.fillMaxWidth(), label = { Text("Home Assistant link") }, singleLine = true,
                placeholder = { Text("https://…/api/webhook/…") })
            Button({
                store.haWebhook = hook
                if (isOwner) scope.launch { try { Cloud.setFamilyHaWebhook(ctx, hook) } catch (_: Exception) { } }
                saved = if (hook.isBlank()) "Home Assistant link removed" else if (isOwner) "Saved for the whole family" else "Saved"
            }, enabled = hook != store.haWebhook) { Text("Save") }
            if (isOwner) Text("As the owner, saving shares this link with everyone's Huddle, so you only set it once.", color = Dim, fontSize = 12.sp)
        }

        Section("Map") {
            var gmap by remember { mutableStateOf(store.googleMap) }
            ToggleRow("Google Maps", "The clean Google map. Turn off to use the free OpenStreetMap instead (if the map ever shows blank).", gmap) {
                gmap = it; store.googleMap = it; HuddleMapPref.value.value = it
            }
        }

        Section("App") {
            Text("Huddle ${BuildConfig.VERSION_NAME}", color = Ink)
            if (!com.daveg27.huddle.BuildConfig.PLAY) OutlinedButton({ showUpdate = true }) { Text("Check for update") }
            else Text("Updates come from Google Play", color = Dim, fontSize = 13.sp)
            OutlinedButton({ showLeave = true }) { Text("Leave family", color = Accent) }
            var showDelete by remember { mutableStateOf(false) }
            var deleting by remember { mutableStateOf(false) }
            TextButton({ showDelete = true }) { Text("Delete my account and data", color = Dim) }
            if (showDelete) AlertDialog(onDismissRequest = { if (!deleting) showDelete = false },
                title = { Text("Delete your account?") },
                text = { Text("This removes you from the family and permanently deletes your location history, drives, alerts and profile from Huddle's servers. It can't be undone." +
                    (if (isOwner) "\n\nYou're the family's owner: the family carries on for everyone else." else "")) },
                confirmButton = { TextButton({
                    deleting = true
                    scope.launch {
                        val msg = Cloud.deleteAccount(ctx)
                        deleting = false; showDelete = false
                        saved = msg ?: "Your account and data have been deleted"
                        if (msg == null) onLeft()
                    }
                }, enabled = !deleting) { Text(if (deleting) "Deleting…" else "Delete everything", color = Accent) } },
                dismissButton = { TextButton({ showDelete = false }, enabled = !deleting) { Text("Cancel") } })
        }
        Spacer(Modifier.height(20.dp))
    }

    if (showInvite) InviteDialog(store.familyName, store.code) { showInvite = false }
    if (showUpdate) UpdateDialog { showUpdate = false }
    if (showWeek) WeekDialog { showWeek = false }
    if (showLeave) AlertDialog(onDismissRequest = { showLeave = false },
        title = { Text("Leave ${store.familyName}?") },
        text = { Text("You'll stop sharing and won't see the family. You can rejoin with the code ${store.code}.") },
        confirmButton = { TextButton({
            showLeave = false
            scope.launch { LocationService.stop(ctx); Cloud.leaveFamily(ctx); onLeft() }
        }) { Text("Leave") } },
        dismissButton = { TextButton({ showLeave = false }) { Text("Cancel") } })
    removing?.let { m ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text("Remove ${m.name}?") },
            text = { Text("They'll stop seeing the family and can't rejoin with the code.") },
            confirmButton = { TextButton({
                removing = null
                scope.launch { try { Cloud.removeMember(ctx, m.uid) } catch (e: Exception) { saved = "Couldn't remove: ${e.message}" } }
            }) { Text("Remove", color = Accent) } },
            dismissButton = { TextButton({ removing = null }) { Text("Cancel") } })
    }
}

@Composable
fun WeekDialog(close: () -> Unit) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        text = try { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.daveg27.huddle.Weekly.build(ctx) } }
            catch (e: Exception) { "Couldn't build it: ${e.message}" }
    }
    AlertDialog(onDismissRequest = close, title = { Text("The last 7 days") },
        text = { val t = text; if (t == null) CircularProgressIndicator() else Text(t.ifBlank { "Nothing recorded yet. Drives and time at places build up over the week." }) },
        confirmButton = { TextButton(close) { Text("Close") } })
}

/** Reads a picked photo, crops the centre square, shrinks to 160 px and returns small base64 JPEG (~8 KB). */
fun squarePhoto(ctx: android.content.Context, uri: android.net.Uri): String? = try {
    val src: android.graphics.Bitmap = if (android.os.Build.VERSION.SDK_INT >= 28) {
        android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri)) { dec, info, _ ->
            val m = minOf(info.size.width, info.size.height)
            val sample = maxOf(1, m / 320)
            dec.setTargetSize(info.size.width / sample, info.size.height / sample)
            dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
        ctx.contentResolver.openInputStream(uri).use { android.graphics.BitmapFactory.decodeStream(it, null, o) }!!
    }
    val side = minOf(src.width, src.height)
    val sq = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
    val small = android.graphics.Bitmap.createScaledBitmap(sq, 160, 160, true)
    val out = java.io.ByteArrayOutputStream()
    small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out)
    android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
} catch (_: Exception) { null }
