package com.daveg27.huddle

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.os.BatteryManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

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
    val paused: Boolean
) {
    fun toJson(): JSONObject = JSONObject().put("uid", uid).put("name", name).put("lat", lat ?: JSONObject.NULL).put("lon", lon ?: JSONObject.NULL)
        .put("acc", accuracyM ?: JSONObject.NULL).put("speed", speedMps ?: JSONObject.NULL).put("battery", battery ?: JSONObject.NULL)
        .put("charging", charging).put("updated", updatedMs).put("paused", paused)

    companion object {
        fun fromJson(o: JSONObject) = Member(
            o.optString("uid"), o.optString("name"),
            if (o.isNull("lat")) null else o.optDouble("lat"), if (o.isNull("lon")) null else o.optDouble("lon"),
            if (o.isNull("acc")) null else o.optDouble("acc").toFloat(), if (o.isNull("speed")) null else o.optDouble("speed").toFloat(),
            if (o.isNull("battery")) null else o.optInt("battery"), o.optBoolean("charging"), o.optLong("updated"), o.optBoolean("paused")
        )

        fun listFromJson(s: String): List<Member> = try {
            val a = JSONArray(s); (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
        } catch (_: Exception) { emptyList() }

        fun listToJson(l: List<Member>): String = JSONArray().apply { l.forEach { put(it.toJson()) } }.toString()
    }
}

/**
 * Firebase: each phone signs in anonymously; a family is a document with a members sub-collection.
 * Joining needs the 6-character family code. Security rules make sure only members can see each other.
 */
object Cloud {
    private val auth get() = FirebaseAuth.getInstance()
    private val db get() = FirebaseFirestore.getInstance()

    val myUid: String? get() = auth.currentUser?.uid

    suspend fun signIn(): String = auth.currentUser?.uid ?: auth.signInAnonymously().await().user!!.uid

    private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    private fun newCode() = (1..6).map { CODE_CHARS.random() }.joinToString("")

    suspend fun createFamily(ctx: Context, familyName: String, myName: String) {
        val uid = signIn()
        val fam = db.collection("families").document()
        fam.set(mapOf("name" to familyName, "owner" to uid, "created" to FieldValue.serverTimestamp())).await()
        fam.collection("members").document(uid).set(memberBase(ctx, myName)).await()
        var code = newCode()
        for (i in 0 until 5) {
            if (!db.collection("codes").document(code).get().await().exists()) break
            code = newCode()
        }
        db.collection("codes").document(code).set(mapOf("family" to fam.id)).await()
        fam.update("code", code).await()
        Store(ctx).apply { familyId = fam.id; this.familyName = familyName; this.code = code; name = myName; sharing = true }
    }

    /** Returns null when joined, or a message explaining what went wrong. */
    suspend fun joinFamily(ctx: Context, codeIn: String, myName: String): String? {
        val uid = signIn()
        val code = codeIn.trim().uppercase().replace(" ", "")
        val c = db.collection("codes").document(code).get().await()
        val fid = c.getString("family") ?: return "That code wasn't found. Check it with the person who invited you."
        val fam = db.collection("families").document(fid)
        fam.collection("members").document(uid).set(memberBase(ctx, myName)).await()
        val fname = fam.get().await().getString("name") ?: "Family"
        Store(ctx).apply { familyId = fid; familyName = fname; this.code = code; name = myName; sharing = true }
        return null
    }

    suspend fun leaveFamily(ctx: Context) {
        val s = Store(ctx)
        val uid = myUid
        if (s.inFamily && uid != null) runCatching { db.collection("families").document(s.familyId).collection("members").document(uid).delete().await() }
        s.leaveFamily()
    }

    private fun memberBase(ctx: Context, name: String) = mapOf(
        "name" to name, "paused" to false, "joined" to FieldValue.serverTimestamp(), "battery" to battery(ctx).first
    )

    fun battery(ctx: Context): Pair<Int?, Boolean> {
        val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else null
        return pct to (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL)
    }

    /** Sends my position (Firestore queues it if there's no signal and sends it later). */
    fun upload(ctx: Context, loc: Location?, paused: Boolean = false) {
        val s = Store(ctx)
        val uid = myUid ?: return
        if (!s.inFamily) return
        val (batt, charging) = battery(ctx)
        val data = HashMap<String, Any?>()
        data["name"] = s.name
        data["paused"] = paused
        data["battery"] = batt
        data["charging"] = charging
        data["updated"] = FieldValue.serverTimestamp()
        data["clientTime"] = System.currentTimeMillis()
        if (loc != null && !paused) {
            data["lat"] = loc.latitude; data["lon"] = loc.longitude
            data["acc"] = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null
            data["speed"] = if (loc.hasSpeed()) loc.speed.toDouble() else null
        }
        db.collection("families").document(s.familyId).collection("members").document(uid).set(data, SetOptions.merge())
    }

    /** Live updates of everyone in the family. */
    fun listen(ctx: Context, onChange: (List<Member>) -> Unit, onError: (String) -> Unit): ListenerRegistration? {
        val s = Store(ctx)
        if (!s.inFamily) return null
        return db.collection("families").document(s.familyId).collection("members").addSnapshotListener { snap, err ->
            if (err != null) { onError(err.message ?: "Couldn't load the family"); return@addSnapshotListener }
            val list = snap?.documents?.map { d ->
                val ts = d.getTimestamp("updated")?.toDate()?.time ?: d.getLong("clientTime") ?: 0L
                Member(d.id, d.getString("name") ?: "?", d.getDouble("lat"), d.getDouble("lon"),
                    d.getDouble("acc")?.toFloat(), d.getDouble("speed")?.toFloat(), d.getLong("battery")?.toInt(),
                    d.getBoolean("charging") ?: false, ts, d.getBoolean("paused") ?: false)
            }.orEmpty()
            s.membersJson = Member.listToJson(list)
            onChange(list)
        }
    }

    /** One-off fetch (for Zipvia). Blocking; call off the main thread. */
    fun fetchBlocking(ctx: Context, timeoutS: Long = 8): List<Member>? {
        val s = Store(ctx)
        if (!s.inFamily || myUid == null) return null
        return try {
            val snap = com.google.android.gms.tasks.Tasks.await(
                db.collection("families").document(s.familyId).collection("members").get(), timeoutS, java.util.concurrent.TimeUnit.SECONDS)
            val list = snap.documents.map { d ->
                val ts = d.getTimestamp("updated")?.toDate()?.time ?: d.getLong("clientTime") ?: 0L
                Member(d.id, d.getString("name") ?: "?", d.getDouble("lat"), d.getDouble("lon"),
                    d.getDouble("acc")?.toFloat(), d.getDouble("speed")?.toFloat(), d.getLong("battery")?.toInt(),
                    d.getBoolean("charging") ?: false, ts, d.getBoolean("paused") ?: false)
            }
            s.membersJson = Member.listToJson(list)
            list
        } catch (_: Exception) { null }
    }
}
