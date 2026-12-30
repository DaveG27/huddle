package com.daveg27.huddle

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.os.BatteryManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A family member's latest shared position. */
data class Member(
    val uid: String,
    val name: String,
    val lat: Double?,
    val lon: Double?,
    val accuracyM: Float?,
    val speedMps: Float?,
    val battery: Int?,
    val charging: Boolean,
    val updatedMs: Long,
    val paused: Boolean,
    val colour: Long = 0L,
    val emoji: String = "",
    val driving: Boolean = false,
    val tripTo: String = "",
    val tripEta: Long = 0L,
    val tripUpdated: Long = 0L,
    /** At this spot since (ms); 0 = unknown. */
    val sinceMs: Long = 0L,
    /** Profile photo, base64 JPEG ("" = none). */
    val photo: String = "",
    /** walk / run / cycle / drive / still from their phone's motion sensors ("" = not known). */
    val activity: String = "",
    /** Where their Zipvia trip ends, so your Zipvia can tell when you're heading to the same place. */
    val tripLat: Double? = null,
    val tripLon: Double? = null
) {
    /** On a Zipvia trip right now (updated in the last 10 minutes). */
    val onTrip: Boolean get() = tripTo.isNotBlank() && tripEta > 0 && System.currentTimeMillis() - tripUpdated < 10 * 60_000L

    fun toJson(): JSONObject = JSONObject().put("uid", uid).put("name", name).put("lat", lat ?: JSONObject.NULL).put("lon", lon ?: JSONObject.NULL)
        .put("acc", accuracyM ?: JSONObject.NULL).put("speed", speedMps ?: JSONObject.NULL).put("battery", battery ?: JSONObject.NULL)
        .put("charging", charging).put("updated", updatedMs).put("paused", paused).put("colour", colour).put("emoji", emoji).put("driving", driving)
        .put("tripTo", tripTo).put("tripEta", tripEta).put("tripUpd", tripUpdated).put("since", sinceMs).put("photo", photo).put("activity", activity)
        .put("tripLat", tripLat ?: JSONObject.NULL).put("tripLon", tripLon ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject) = Member(
            o.optString("uid"), o.optString("name"),
            if (o.isNull("lat")) null else o.optDouble("lat"), if (o.isNull("lon")) null else o.optDouble("lon"),
            if (o.isNull("acc")) null else o.optDouble("acc").toFloat(), if (o.isNull("speed")) null else o.optDouble("speed").toFloat(),
            if (o.isNull("battery")) null else o.optInt("battery"), o.optBoolean("charging"), o.optLong("updated"), o.optBoolean("paused"),
            o.optLong("colour"), o.optString("emoji"), o.optBoolean("driving"),
            o.optString("tripTo"), o.optLong("tripEta"), o.optLong("tripUpd"), o.optLong("since"), o.optString("photo"), o.optString("activity"),
            if (o.isNull("tripLat")) null else o.optDouble("tripLat"), if (o.isNull("tripLon")) null else o.optDouble("tripLon")
        )

        fun fromDoc(d: DocumentSnapshot): Member {
            val ts = d.getTimestamp("updated")?.toDate()?.time ?: d.getLong("clientTime") ?: 0L
            return Member(d.id, d.getString("name") ?: "?", d.getDouble("lat"), d.getDouble("lon"),
                d.getDouble("acc")?.toFloat(), d.getDouble("speed")?.toFloat(), d.getLong("battery")?.toInt(),
                d.getBoolean("charging") ?: false, ts, d.getBoolean("paused") ?: false,
                d.getLong("colour") ?: 0L, d.getString("emoji") ?: "", d.getBoolean("driving") ?: false,
                (d.get("trip") as? Map<*, *>)?.get("to") as? String ?: "",
                ((d.get("trip") as? Map<*, *>)?.get("eta") as? Number)?.toLong() ?: 0L,
                ((d.get("trip") as? Map<*, *>)?.get("updated") as? Number)?.toLong() ?: 0L,
                d.getLong("since") ?: 0L, d.getString("photo") ?: "", d.getString("activity") ?: "",
                ((d.get("trip") as? Map<*, *>)?.get("lat") as? Number)?.toDouble(),
                ((d.get("trip") as? Map<*, *>)?.get("lon") as? Number)?.toDouble())
        }

        fun listFromJson(s: String): List<Member> = try {
            val a = JSONArray(s); (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
        } catch (_: Exception) { emptyList() }

        fun listToJson(l: List<Member>): String = JSONArray().apply { l.forEach { put(it.toJson()) } }.toString()
    }
}

/** A saved place (Home, Work, School...) with arrive/leave alerts. */
data class Place(val id: String, val name: String, val lat: Double, val lon: Double, val radiusM: Int, val alerts: Boolean) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("lat", lat).put("lon", lon).put("r", radiusM).put("alerts", alerts)
    companion object {
        fun fromDoc(d: DocumentSnapshot) = Place(d.id, d.getString("name") ?: "Place", d.getDouble("lat") ?: 0.0, d.getDouble("lon") ?: 0.0,
            (d.getLong("radius") ?: 150L).toInt(), d.getBoolean("alerts") ?: true)
        fun listFromJson(s: String): List<Place> = try {
            val a = JSONArray(s); (0 until a.length()).map { a.getJSONObject(it).let { o ->
                Place(o.optString("id"), o.optString("name"), o.optDouble("lat"), o.optDouble("lon"), o.optInt("r", 150), o.optBoolean("alerts", true)) } }
        } catch (_: Exception) { emptyList() }
        fun listToJson(l: List<Place>): String = JSONArray().apply { l.forEach { put(it.toJson()) } }.toString()
    }
}

/** "Expect [person] at [place] by [time]" - checked by the phone of whoever set it. */
data class Check(val id: String, val uid: String, val name: String, val placeId: String, val placeName: String,
                 val minutes: Int, val days: List<Int>, val by: String) {
    val timeText: String get() = "%02d:%02d".format(minutes / 60, minutes % 60)
    companion object {
        /** Calendar day numbers: 1 = Sunday ... 7 = Saturday. */
        val DAY_NAMES = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        fun fromDoc(d: DocumentSnapshot) = Check(d.id, d.getString("uid") ?: "", d.getString("name") ?: "", d.getString("placeId") ?: "",
            d.getString("placeName") ?: "", (d.getLong("minutes") ?: 540L).toInt(),
            (d.get("days") as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: listOf(2, 3, 4, 5, 6), d.getString("by") ?: "")
    }
}

/** A completed drive. */
data class Trip(
    val id: String, val uid: String, val startMs: Long, val endMs: Long, val distanceM: Double, val maxMps: Float,
    val hardBrakes: Int, val rapidAccel: Int, val over70Ms: Long, val fromName: String, val toName: String, val path: List<DoubleArray>
) {
    val miles get() = distanceM / 1609.34
    val maxMph get() = (maxMps * 2.237f).toInt()
    val minutes get() = ((endMs - startMs) / 60_000).toInt()
    /** 0-100, like a driving score: knocks points off for harsh braking/acceleration and time over 70. */
    val score: Int get() {
        val per10 = 10.0 / miles.coerceAtLeast(1.0)
        val p = 100 - hardBrakes * 6 * per10 - rapidAccel * 3 * per10 - (over70Ms / 60_000.0) * 2 * per10
        return p.toInt().coerceIn(0, 100)
    }
}

/** Something that happened (arrived, left, SOS...). */
data class FamilyEvent(val id: String, val type: String, val uid: String, val name: String, val text: String, val lat: Double?, val lon: Double?, val timeMs: Long,
    /** Meet-ups are for one person only: their uid ("" = for everyone), and the place's name. */
    val to: String = "", val place: String = "")

/**
 * Firebase: each phone signs in anonymously; a family is a document with members, places, events, trips and history.
 * Joining needs the 6-character family code. Security rules make sure only members can see each other.
 */
object Cloud {
    private val auth get() = FirebaseAuth.getInstance()
    private val db get() = FirebaseFirestore.getInstance()

    val myUid: String? get() = auth.currentUser?.uid

    suspend fun signIn(): String = auth.currentUser?.uid ?: auth.signInAnonymously().await().user!!.uid

    // ---------- Google account ----------
    /** True while this phone is only a "guest" (anonymous) account: lose the phone, lose your place. */
    val isGuest: Boolean get() = auth.currentUser?.isAnonymous != false
    val email: String? get() = auth.currentUser?.email

    /** The web client ID that google-services.json carries once Google sign-in is switched on in Firebase. */
    private fun webClientId(ctx: Context): String? {
        val id = ctx.resources.getIdentifier("default_web_client_id", "string", ctx.packageName)
        return if (id != 0) ctx.getString(id) else null
    }

    /**
     * Sign in with Google. A guest on this phone is upgraded in place (same account, nothing moves).
     * If that Google account was already used with Huddle (new or reset phone), we switch to it and
     * bring back its family. Returns null when done, "" if cancelled, or a message.
     */
    suspend fun googleSignIn(act: android.app.Activity): String? {
        val cid = webClientId(act) ?: return "Google sign-in isn't switched on yet. (Firebase setup needed.)"
        val opt = com.google.android.libraries.identity.googleid.GetGoogleIdOption.Builder()
            .setServerClientId(cid).setFilterByAuthorizedAccounts(false).setAutoSelectEnabled(false).build()
        val req = androidx.credentials.GetCredentialRequest.Builder().addCredentialOption(opt).build()
        val res = try {
            androidx.credentials.CredentialManager.create(act).getCredential(act, req)
        } catch (e: androidx.credentials.exceptions.GetCredentialCancellationException) {
            return ""
        } catch (e: androidx.credentials.exceptions.NoCredentialException) {
            return "No Google account found on this phone. Add one in Android Settings › Accounts."
        } catch (e: Exception) {
            return "Couldn't sign in: ${e.message}"
        }
        val cr = res.credential
        if (cr !is androidx.credentials.CustomCredential ||
            cr.type != com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
            return "That type of account isn't supported."
        val token = com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.createFrom(cr.data).idToken
        val cred = com.google.firebase.auth.GoogleAuthProvider.getCredential(token, null)
        return try {
            val cur = auth.currentUser
            if (cur != null && cur.isAnonymous) {
                try {
                    cur.linkWithCredential(cred).await()
                    saveAccount(act)
                    return null
                } catch (e: com.google.firebase.auth.FirebaseAuthUserCollisionException) {
                    // this Google account already has Huddle: switch to it below
                }
            }
            val s = Store(act)
            val oldUid = auth.currentUser?.uid
            if (s.inFamily && oldUid != null) runCatching { fam(act).collection("members").document(oldUid).delete().await() }
            auth.signInWithCredential(cred).await()
            restoreAccount(act)
            null
        } catch (e: Exception) {
            "Couldn't sign in: ${e.message}"
        }
    }

    /** Remember which family this account is in, so a new phone can find it again. */
    suspend fun saveAccount(ctx: Context) {
        val uid = myUid ?: return
        val s = Store(ctx)
        runCatching {
            db.collection("users").document(uid).set(mapOf("familyId" to s.familyId, "name" to s.name,
                "email" to (email ?: ""), "updated" to FieldValue.serverTimestamp()), SetOptions.merge()).await()
        }
    }

    /** After signing in on a new phone: put you back in your family (or re-join this phone's family with its code). */
    private suspend fun restoreAccount(ctx: Context) {
        val uid = myUid ?: return
        val s = Store(ctx)
        val fid = runCatching { db.collection("users").document(uid).get().await().getString("familyId") }.getOrNull()
        if (!fid.isNullOrBlank()) {
            val ok = runCatching {
                val m = db.collection("families").document(fid).collection("members").document(uid).get().await()
                if (!m.exists()) return@runCatching false
                val f = db.collection("families").document(fid).get().await()
                s.leaveFamily()
                s.familyId = fid
                s.familyName = f.getString("name") ?: "Family"
                s.owner = f.getString("owner") ?: ""
                s.code = f.getString("code") ?: ""
                m.getString("name")?.takeIf { it.isNotBlank() }?.let { s.name = it }
                s.sharing = true
                true
            }.getOrDefault(false)
            if (ok) return
        }
        if (s.inFamily && s.code.isNotBlank()) {
            val code = s.code
            s.leaveFamily()
            joinFamily(ctx, code, s.name)
        } else saveAccount(ctx)
    }

    private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private fun newCode() = (1..6).map { CODE_CHARS.random() }.joinToString("")

    private fun fam(ctx: Context) = db.collection("families").document(Store(ctx).familyId)

    suspend fun createFamily(ctx: Context, familyName: String, myName: String) {
        val uid = signIn()
        val fam = db.collection("families").document()
        // New members wait for the owner's OK by default, so a leaked or guessed code can't see the family
        fam.set(mapOf("name" to familyName, "owner" to uid, "approval" to true, "created" to FieldValue.serverTimestamp())).await()
        fam.collection("members").document(uid).set(memberBase(ctx, myName)).await()
        var code = newCode()
        for (i in 0 until 5) {
            if (!db.collection("codes").document(code).get().await().exists()) break
            code = newCode()
        }
        db.collection("codes").document(code).set(mapOf("family" to fam.id)).await()
        fam.update("code", code).await()
        Store(ctx).apply { familyId = fam.id; this.familyName = familyName; this.code = code; name = myName; owner = uid; sharing = true }
        saveAccount(ctx)
    }

    /** joinFamily's answer when the family's owner has to accept you first. */
    const val PENDING = "PENDING"

    /** Returns null when joined, [PENDING] when waiting for the owner, or a message explaining what went wrong. */
    suspend fun joinFamily(ctx: Context, codeIn: String, myName: String): String? {
        val uid = signIn()
        val code = codeIn.trim().uppercase().replace(" ", "")
        val c = db.collection("codes").document(code).get().await()
        val fid = c.getString("family") ?: return "That code wasn't found. It may have been changed - ask the person who invited you for a new one."
        val fam = db.collection("families").document(fid)
        val already = runCatching { fam.collection("members").document(uid).get().await().exists() }.getOrDefault(false)
        if (!already) {
            try {
                fam.collection("members").document(uid).set(memberBase(ctx, myName) + ("code" to code)).await()
            } catch (e: Exception) {
                // This family may want to approve new members: ask to join instead
                val s = Store(ctx)
                return try {
                    fam.collection("requests").document(uid).set(mapOf("name" to myName, "code" to code,
                        "colour" to s.colour, "emoji" to s.emoji, "at" to FieldValue.serverTimestamp())).await()
                    s.pendingFamily = fid; s.pendingCode = code; s.name = myName
                    PENDING
                } catch (e2: Exception) {
                    "You can't join this family. The code may have been changed, or the owner removed you."
                }
            }
        }
        finishJoin(ctx, fid, code, myName)
        if (!already) sendEvent(ctx, "join", "$myName joined the family")
        return null
    }

    private suspend fun finishJoin(ctx: Context, fid: String, code: String, myName: String) {
        val f = db.collection("families").document(fid).get().await()
        Store(ctx).apply {
            familyId = fid; familyName = f.getString("name") ?: "Family"; owner = f.getString("owner") ?: ""
            this.code = f.getString("code") ?: code; name = myName; sharing = true
            approval = f.getBoolean("approval") ?: false
            pendingFamily = ""; pendingCode = ""
        }
        saveAccount(ctx)
    }

    /** While waiting to be accepted: "joined", "waiting" or "declined". */
    suspend fun checkJoin(ctx: Context): String {
        val s = Store(ctx); val uid = myUid ?: return "waiting"
        val fid = s.pendingFamily; if (fid.isBlank()) return "declined"
        val fam = db.collection("families").document(fid)
        suspend fun member() = runCatching { fam.collection("members").document(uid).get().await().exists() }.getOrDefault(false)
        if (member()) { finishJoin(ctx, fid, s.pendingCode, s.name); return "joined" }
        val req = runCatching { fam.collection("requests").document(uid).get().await() }.getOrNull() ?: return "waiting"
        if (req.exists()) return "waiting"
        if (member()) { finishJoin(ctx, fid, s.pendingCode, s.name); return "joined" }  // accepted just now
        s.pendingFamily = ""; s.pendingCode = ""
        return "declined"
    }

    suspend fun cancelJoin(ctx: Context) {
        val s = Store(ctx); val uid = myUid
        if (s.pendingFamily.isNotBlank() && uid != null)
            runCatching { db.collection("families").document(s.pendingFamily).collection("requests").document(uid).delete().await() }
        s.pendingFamily = ""; s.pendingCode = ""
    }

    // ---------- Owner: approvals and the family code ----------
    data class JoinRequest(val uid: String, val name: String, val colour: Long, val emoji: String)

    fun listenRequests(ctx: Context, onChange: (List<JoinRequest>) -> Unit): ListenerRegistration? {
        val s = Store(ctx); if (!s.inFamily || s.owner != myUid) return null
        return fam(ctx).collection("requests").addSnapshotListener { snap, _ ->
            onChange(snap?.documents?.map { d ->
                JoinRequest(d.id, d.getString("name") ?: "Someone", d.getLong("colour") ?: 0L, d.getString("emoji") ?: "")
            } ?: emptyList())
        }
    }

    suspend fun acceptRequest(ctx: Context, r: JoinRequest) {
        fam(ctx).collection("members").document(r.uid).set(mapOf("name" to r.name, "paused" to false,
            "joined" to FieldValue.serverTimestamp(), "colour" to r.colour, "emoji" to r.emoji, "code" to Store(ctx).code)).await()
        fam(ctx).collection("requests").document(r.uid).delete().await()
        sendEvent(ctx, "join", "${r.name} joined the family")
    }

    suspend fun declineRequest(ctx: Context, r: JoinRequest) {
        fam(ctx).collection("requests").document(r.uid).delete().await()
    }

    /** Owner: share the Home Assistant link with every phone in the family. */
    suspend fun setFamilyHaWebhook(ctx: Context, url: String) {
        fam(ctx).update("haHook", url.trim()).await(); Store(ctx).familyHaWebhook = url
    }

    suspend fun setApproval(ctx: Context, on: Boolean) {
        fam(ctx).update("approval", on).await(); Store(ctx).approval = on
    }

    /** New family code: old codes and invite links stop working. Existing members aren't affected. */
    suspend fun newFamilyCode(ctx: Context): String {
        val s = Store(ctx)
        val f = fam(ctx)
        var code = newCode()
        for (i in 0 until 5) {
            if (!db.collection("codes").document(code).get().await().exists()) break
            code = newCode()
        }
        db.collection("codes").document(code).set(mapOf("family" to s.familyId)).await()
        f.update("code", code).await()
        val old = s.code
        if (old.isNotBlank() && old != code) runCatching { db.collection("codes").document(old).delete().await() }
        s.code = code
        return code
    }

    /**
     * Deletes everything this person has put on the server (Play requires this), then the account itself.
     * Returns null when done, or a message.
     */
    suspend fun deleteAccount(ctx: Context): String? {
        val s = Store(ctx)
        val uid = myUid ?: return "You're not signed in."
        return try {
            LocationService.stop(ctx)
            if (s.inFamily) {
                val f = fam(ctx)
                for (col in listOf("events", "trips", "history")) runCatching {
                    f.collection(col).whereEqualTo("uid", uid).get().await().documents.forEach { it.reference.delete().await() }
                }
                runCatching { f.collection("members").document(uid).delete().await() }
            }
            if (s.shareToken.isNotBlank()) runCatching { db.collection("shares").document(s.shareToken).delete().await() }
            runCatching { db.collection("users").document(uid).delete().await() }
            s.leaveFamily(); s.sharing = false
            // removing the sign-in itself; if Google wants a fresh sign-in first, just sign out (the data is already gone)
            try { auth.currentUser?.delete()?.await() } catch (e: Exception) { auth.signOut() }
            null
        } catch (e: Exception) {
            "Couldn't finish deleting: ${e.message}. Try again, or email davegatrell@gmail.com."
        }
    }

    suspend fun leaveFamily(ctx: Context) {
        val s = Store(ctx)
        val uid = myUid
        if (s.inFamily && uid != null) runCatching { fam(ctx).collection("members").document(uid).delete().await() }
        s.leaveFamily()
        saveAccount(ctx)
    }

    private fun memberBase(ctx: Context, name: String): Map<String, Any?> {
        val s = Store(ctx)
        return mapOf("name" to name, "paused" to false, "joined" to FieldValue.serverTimestamp(), "battery" to battery(ctx).first,
            "colour" to s.colour, "emoji" to s.emoji)
    }

    fun battery(ctx: Context): Pair<Int?, Boolean> {
        val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else null
        return pct to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
    }

    /** Sends my position (Firestore queues it if there's no signal and sends it later). */
    fun upload(ctx: Context, loc: Location?, paused: Boolean = false, driving: Boolean? = false): com.google.android.gms.tasks.Task<Void>? {
        val s = Store(ctx)
        val uid = myUid ?: return null
        if (!s.inFamily) return null
        val (batt, charging) = battery(ctx)
        val data = HashMap<String, Any?>()
        data["name"] = s.name
        data["colour"] = s.colour
        data["emoji"] = s.emoji
        data["paused"] = paused
        if (driving != null || paused) data["driving"] = (driving ?: false) && !paused
        data["battery"] = batt
        data["charging"] = charging
        data["updated"] = FieldValue.serverTimestamp()
        data["clientTime"] = System.currentTimeMillis()
        data["activity"] = if (paused) "" else Moving.current(ctx)
        if (loc != null && !paused) {
            // "Here for ..." - reset the stay when I've moved more than 200 m
            val d = Geo.distM(s.stayLat.toDouble(), s.stayLon.toDouble(), loc.latitude, loc.longitude)
            // a rough fix (wifi/cell, often hundreds of metres out) shouldn't count as leaving
            val rough = loc.hasAccuracy() && loc.accuracy > 100f
            if (s.staySince == 0L || (d > 200 && !rough)) { s.stayLat = loc.latitude.toFloat(); s.stayLon = loc.longitude.toFloat(); s.staySince = loc.time.takeIf { it > 0 } ?: System.currentTimeMillis() }
            data["since"] = s.staySince
            data["lat"] = loc.latitude; data["lon"] = loc.longitude
            data["acc"] = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null
            data["speed"] = if (loc.hasSpeed()) loc.speed.toDouble() else null
        }
        // lastUpload is only set once it has really got through (see CheckIn)
        return fam(ctx).collection("members").document(uid).set(data, SetOptions.merge())
            .addOnSuccessListener { s.lastUpload = System.currentTimeMillis() }
    }

    // ---------- Profile & family settings ----------

    fun updateProfile(ctx: Context, name: String, colour: Long, emoji: String) {
        val s = Store(ctx); s.name = name; s.colour = colour; s.emoji = emoji
        val uid = myUid ?: return
        if (s.inFamily) fam(ctx).collection("members").document(uid).set(mapOf("name" to name, "colour" to colour, "emoji" to emoji), SetOptions.merge())
    }

    fun updatePhoto(ctx: Context, b64: String) {
        val s = Store(ctx); s.photo = b64
        val uid = myUid ?: return
        if (s.inFamily) fam(ctx).collection("members").document(uid).set(mapOf("photo" to b64), SetOptions.merge())
    }

    suspend fun renameFamily(ctx: Context, name: String) {
        fam(ctx).update("name", name).await(); Store(ctx).familyName = name
    }

    suspend fun removeMember(ctx: Context, uid: String) {
        fam(ctx).collection("removed").document(uid).set(mapOf("at" to FieldValue.serverTimestamp())).await()
        fam(ctx).collection("members").document(uid).delete().await()
    }

    /** Family name / owner / code changes. */
    fun listenFamily(ctx: Context, onChange: () -> Unit): ListenerRegistration? {
        val s = Store(ctx); if (!s.inFamily) return null
        return fam(ctx).addSnapshotListener { d, _ ->
            if (d == null || !d.exists()) return@addSnapshotListener
            d.getString("name")?.let { s.familyName = it }
            d.getString("owner")?.let { s.owner = it }
            d.getString("code")?.let { s.code = it }
            s.approval = d.getBoolean("approval") ?: false
            s.familyHaWebhook = d.getString("haHook") ?: ""
            onChange()
        }
    }

    /** Calls back if the owner removes me from the family. */
    fun listenRemoved(ctx: Context, onRemoved: () -> Unit): ListenerRegistration? {
        val s = Store(ctx); val uid = myUid ?: return null; if (!s.inFamily) return null
        return fam(ctx).collection("removed").document(uid).addSnapshotListener { d, _ -> if (d != null && d.exists()) onRemoved() }
    }

    /** Live updates of everyone in the family. */
    fun listen(ctx: Context, onChange: (List<Member>) -> Unit, onError: (String) -> Unit): ListenerRegistration? {
        val s = Store(ctx)
        if (!s.inFamily) return null
        return fam(ctx).collection("members").addSnapshotListener { snap, err ->
            if (err != null) { onError(err.message ?: "Couldn't load the family"); return@addSnapshotListener }
            val list = snap?.documents?.map { Member.fromDoc(it) }.orEmpty()
            s.membersJson = Member.listToJson(list)
            onChange(list)
        }
    }

    /**
     * Like [listen], but also says whether the list is live. It isn't when it came from this phone's saved copy,
     * or while our own update is still on its way: a phone that has just woken up may hold old news about everyone else.
     * changed = false means only that status changed.
     */
    fun listenLive(ctx: Context, onChange: (list: List<Member>, live: Boolean, changed: Boolean) -> Unit): ListenerRegistration? {
        val s = Store(ctx)
        if (!s.inFamily) return null
        return fam(ctx).collection("members").addSnapshotListener(com.google.firebase.firestore.MetadataChanges.INCLUDE) { snap, err ->
            if (err != null || snap == null) return@addSnapshotListener
            val list = snap.documents.map { Member.fromDoc(it) }
            val changed = snap.documentChanges.isNotEmpty()
            if (changed) s.membersJson = Member.listToJson(list)
            onChange(list, !snap.metadata.isFromCache && !snap.metadata.hasPendingWrites(), changed)
        }
    }

    /** One-off fetch (for Zipvia). Blocking; call off the main thread. */
    fun fetchBlocking(ctx: Context, timeoutS: Long = 8): List<Member>? {
        val s = Store(ctx)
        if (!s.inFamily || myUid == null) return null
        return try {
            val snap = com.google.android.gms.tasks.Tasks.await(fam(ctx).collection("members").get(), timeoutS, java.util.concurrent.TimeUnit.SECONDS)
            val list = snap.documents.map { Member.fromDoc(it) }
            s.membersJson = Member.listToJson(list)
            list
        } catch (_: Exception) { null }
    }

    // ---------- Places ----------

    fun listenPlaces(ctx: Context, onChange: (List<Place>) -> Unit): ListenerRegistration? {
        val s = Store(ctx); if (!s.inFamily) return null
        return fam(ctx).collection("places").addSnapshotListener { snap, _ ->
            val list = snap?.documents?.map { Place.fromDoc(it) }?.sortedBy { it.name.lowercase() } ?: return@addSnapshotListener
            s.placesJson = Place.listToJson(list)
            onChange(list)
        }
    }

    fun savePlace(ctx: Context, p: Place) {
        val col = fam(ctx).collection("places")
        val doc = if (p.id.isBlank()) col.document() else col.document(p.id)
        doc.set(mapOf("name" to p.name, "lat" to p.lat, "lon" to p.lon, "radius" to p.radiusM, "alerts" to p.alerts, "by" to myUid))
    }

    fun deletePlace(ctx: Context, id: String) { fam(ctx).collection("places").document(id).delete() }

    // ---------- Events (alerts to the family) ----------

    fun sendEvent(ctx: Context, type: String, text: String, loc: Location? = null, extra: Map<String, Any?> = emptyMap()) {
        val s = Store(ctx); val uid = myUid ?: return; if (!s.inFamily) return
        val data = HashMap<String, Any?>(extra)
        data["type"] = type; data["uid"] = uid; data["name"] = s.name; data["text"] = text
        data["clientTime"] = System.currentTimeMillis(); data["time"] = FieldValue.serverTimestamp()
        if (loc != null) { data["lat"] = loc.latitude; data["lon"] = loc.longitude }
        fam(ctx).collection("events").add(data)
    }

    fun listenEvents(ctx: Context, sinceMs: Long, onNew: (FamilyEvent) -> Unit): ListenerRegistration? {
        val s = Store(ctx); if (!s.inFamily) return null
        return fam(ctx).collection("events").whereGreaterThan("clientTime", sinceMs).addSnapshotListener { snap, _ ->
            snap?.documentChanges?.forEach { ch ->
                if (ch.type != DocumentChange.Type.ADDED) return@forEach
                val d = ch.document
                onNew(FamilyEvent(d.id, d.getString("type") ?: "", d.getString("uid") ?: "", d.getString("name") ?: "", d.getString("text") ?: "",
                    d.getDouble("lat"), d.getDouble("lon"), d.getLong("clientTime") ?: 0L, d.getString("to") ?: "", d.getString("place") ?: ""))
            }
        }
    }

    suspend fun recentEvents(ctx: Context, days: Int = 3): List<FamilyEvent> {
        val since = System.currentTimeMillis() - days * 86_400_000L
        val snap = fam(ctx).collection("events").whereGreaterThan("clientTime", since).get().await()
        return snap.documents.map { d ->
            FamilyEvent(d.id, d.getString("type") ?: "", d.getString("uid") ?: "", d.getString("name") ?: "", d.getString("text") ?: "",
                d.getDouble("lat"), d.getDouble("lon"), d.getLong("clientTime") ?: 0L, d.getString("to") ?: "", d.getString("place") ?: "")
        }.filter { it.to.isBlank() || it.to == myUid || it.uid == myUid }.sortedByDescending { it.timeMs }
    }

    // ---------- Drives ----------

    fun saveTrip(ctx: Context, t: Trip) {
        val s = Store(ctx); val uid = myUid ?: return; if (!s.inFamily) return
        val pts = t.path.map { mapOf("a" to it[0], "o" to it[1]) }
        fam(ctx).collection("trips").add(mapOf("uid" to uid, "start" to t.startMs, "end" to t.endMs, "dist" to t.distanceM, "max" to t.maxMps.toDouble(),
            "hard" to t.hardBrakes, "rapid" to t.rapidAccel, "over70" to t.over70Ms, "from" to t.fromName, "to" to t.toName, "path" to pts))
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun loadTrips(ctx: Context, uid: String): List<Trip> {
        val snap = fam(ctx).collection("trips").whereEqualTo("uid", uid).get().await()
        val cutoff = System.currentTimeMillis() - 30 * 86_400_000L
        return snap.documents.mapNotNull { d ->
            val start = d.getLong("start") ?: return@mapNotNull null
            if (start < cutoff) return@mapNotNull null
            val path = (d.get("path") as? List<Map<String, Any?>>).orEmpty().mapNotNull { m ->
                val a = (m["a"] as? Number)?.toDouble(); val o = (m["o"] as? Number)?.toDouble(); if (a != null && o != null) doubleArrayOf(a, o) else null }
            Trip(d.id, uid, start, d.getLong("end") ?: start, d.getDouble("dist") ?: 0.0, (d.getDouble("max") ?: 0.0).toFloat(),
                (d.getLong("hard") ?: 0).toInt(), (d.getLong("rapid") ?: 0).toInt(), d.getLong("over70") ?: 0L,
                d.getString("from") ?: "", d.getString("to") ?: "", path)
        }.sortedByDescending { it.startMs }
    }

    // ---------- Walks ----------
    // Kept in "history" (same privacy rules, and the 30-day clean-up and account deletion already cover it by uid + day).

    fun saveWalk(ctx: Context, w: Walk) {
        val s = Store(ctx); val uid = myUid ?: return; if (!s.inFamily) return
        fam(ctx).collection("history").document("walk_${uid}_${w.startMs}").set(mapOf("uid" to uid, "walkUid" to uid, "day" to dayKey(w.startMs),
            "kind" to w.kind, "start" to w.startMs, "end" to w.endMs, "dist" to w.distanceM, "from" to w.fromName, "to" to w.toName,
            "path" to w.path.map { mapOf("a" to it[0], "o" to it[1]) }))
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun loadWalks(ctx: Context, uid: String): List<Walk> {
        val snap = fam(ctx).collection("history").whereEqualTo("walkUid", uid).get().await()
        val cutoff = System.currentTimeMillis() - 30 * 86_400_000L
        return snap.documents.mapNotNull { d ->
            val start = d.getLong("start") ?: return@mapNotNull null
            if (start < cutoff) return@mapNotNull null
            val path = (d.get("path") as? List<Map<String, Any?>>).orEmpty().mapNotNull { m ->
                val a = (m["a"] as? Number)?.toDouble(); val o = (m["o"] as? Number)?.toDouble(); if (a != null && o != null) doubleArrayOf(a, o) else null }
            Walk(d.id, uid, d.getString("kind") ?: "walk", start, d.getLong("end") ?: start, d.getDouble("dist") ?: 0.0,
                d.getString("from") ?: "", d.getString("to") ?: "", path)
        }.sortedByDescending { it.startMs }
    }

    // ---------- Expected arrivals ----------

    fun listenChecks(ctx: Context, onChange: (List<Check>) -> Unit): ListenerRegistration? {
        val s = Store(ctx); if (!s.inFamily) return null
        return fam(ctx).collection("checks").addSnapshotListener { snap, _ ->
            onChange(snap?.documents?.map { Check.fromDoc(it) }?.sortedBy { it.minutes } ?: return@addSnapshotListener)
        }
    }

    fun saveCheck(ctx: Context, c: Check) {
        val col = fam(ctx).collection("checks")
        (if (c.id.isBlank()) col.document() else col.document(c.id)).set(mapOf("uid" to c.uid, "name" to c.name, "placeId" to c.placeId,
            "placeName" to c.placeName, "minutes" to c.minutes, "days" to c.days, "by" to (myUid ?: "")))
    }

    fun deleteCheck(ctx: Context, id: String) { fam(ctx).collection("checks").document(id).delete() }

    // ---------- Trip from Zipvia ----------

    fun setTrip(ctx: Context, to: String?, eta: Long, remainingM: Double, lat: Double? = null, lon: Double? = null) {
        val s = Store(ctx); val uid = myUid ?: return; if (!s.inFamily) return
        val v: Any = if (to == null) FieldValue.delete() else mapOf("to" to to, "eta" to eta, "remM" to remainingM, "lat" to lat, "lon" to lon, "updated" to System.currentTimeMillis())
        fam(ctx).collection("members").document(uid).set(mapOf("trip" to v), SetOptions.merge())
    }

    // ---------- Temporary share link (for people outside the family) ----------

    const val SHARE_PAGE = "https://daveg27.github.io/huddle/s.html"

    fun startShare(ctx: Context, hours: Int, l: Location?): String {
        val s = Store(ctx); val uid = myUid ?: return ""
        val token = (1..24).map { "abcdefghjkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789".random() }.joinToString("")
        s.shareToken = token; s.shareUntil = System.currentTimeMillis() + hours * 3_600_000L
        val data = hashMapOf<String, Any?>("uid" to uid, "name" to s.name, "until" to s.shareUntil, "updated" to System.currentTimeMillis())
        if (l != null) { data["lat"] = l.latitude; data["lon"] = l.longitude; data["acc"] = l.accuracy.toDouble() }
        db.collection("shares").document(token).set(data)
        return "$SHARE_PAGE#$token"
    }

    fun shareLink(ctx: Context): String? = Store(ctx).let { if (it.shareActive) "$SHARE_PAGE#${it.shareToken}" else null }

    fun updateShare(ctx: Context, l: Location) {
        val s = Store(ctx)
        if (s.shareToken.isBlank()) return
        if (!s.shareActive) { stopShare(ctx); return }
        db.collection("shares").document(s.shareToken).set(mapOf("lat" to l.latitude, "lon" to l.longitude, "acc" to l.accuracy.toDouble(),
            "updated" to System.currentTimeMillis(), "name" to s.name), SetOptions.merge())
    }

    fun stopShare(ctx: Context) {
        val s = Store(ctx)
        if (s.shareToken.isNotBlank()) db.collection("shares").document(s.shareToken).delete()
        s.shareToken = ""; s.shareUntil = 0L
    }

    // ---------- Location history (30 days) ----------

    private val dayFmt get() = SimpleDateFormat("yyyyMMdd", Locale.UK)
    fun dayKey(ms: Long): String = dayFmt.format(Date(ms))

    fun appendHistory(ctx: Context, l: Location) {
        val s = Store(ctx); val uid = myUid ?: return; if (!s.inFamily) return
        val day = dayKey(System.currentTimeMillis())
        fam(ctx).collection("history").document("${uid}_$day").set(mapOf("uid" to uid, "day" to day,
            "pts" to FieldValue.arrayUnion(mapOf("t" to System.currentTimeMillis(), "a" to l.latitude, "o" to l.longitude))), SetOptions.merge())
    }

    /** Points for one person on one day: (time, lat, lon). */
    @Suppress("UNCHECKED_CAST")
    suspend fun loadHistory(ctx: Context, uid: String, dayMs: Long): List<Triple<Long, Double, Double>> {
        val d = fam(ctx).collection("history").document("${uid}_${dayKey(dayMs)}").get().await()
        return (d.get("pts") as? List<Map<String, Any?>>).orEmpty().mapNotNull { m ->
            val t = (m["t"] as? Number)?.toLong(); val a = (m["a"] as? Number)?.toDouble(); val o = (m["o"] as? Number)?.toDouble()
            if (t != null && a != null && o != null) Triple(t, a, o) else null
        }.sortedBy { it.first }
    }

    /** Once a day: delete my own history/trips older than 30 days and events older than 7. */
    suspend fun prune(ctx: Context) {
        val s = Store(ctx); val uid = myUid ?: return; if (!s.inFamily) return
        if (System.currentTimeMillis() - s.lastPrune < 86_400_000L) return
        s.lastPrune = System.currentTimeMillis()
        val cutDay = dayKey(System.currentTimeMillis() - 30 * 86_400_000L)
        val cutMs = System.currentTimeMillis() - 30 * 86_400_000L
        runCatching { fam(ctx).collection("history").whereEqualTo("uid", uid).get().await().documents.forEach { if ((it.getString("day") ?: "") < cutDay) it.reference.delete() } }
        runCatching { fam(ctx).collection("trips").whereEqualTo("uid", uid).get().await().documents.forEach { if ((it.getLong("start") ?: 0) < cutMs) it.reference.delete() } }
        runCatching { fam(ctx).collection("events").whereEqualTo("uid", uid).get().await().documents.forEach {
            if ((it.getLong("clientTime") ?: 0) < System.currentTimeMillis() - 7 * 86_400_000L) it.reference.delete() } }
    }
}
