package com.daveg27.huddle

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import java.security.MessageDigest

/**
 * Shares the family's latest positions with Zipvia only (checked by package AND signing key),
 * so Zipvia can show them on its map and answer "where is ..." / "take me to ...".
 * content://com.daveg27.huddle.family/members  (?fresh=1 fetches the very latest first; ?describe=1 adds "where": saved place or street)
 */
class FamilyShare : ContentProvider() {

    companion object {
        private const val ZIPVIA_PACKAGE = "com.daveg.apex"
        private const val ZIPVIA_CERT = "69222A21D53D68BFA8DBC26879C470E947DFA9B503D0FA9761B094120473D730"
        val COLUMNS = arrayOf("uid", "name", "lat", "lon", "accuracy_m", "speed_mps", "battery_pct", "charging", "updated_ms", "paused", "is_me", "colour", "emoji", "driving", "where")
    }

    override fun onCreate() = true

    private fun allowed(): Boolean {
        val ctx = context ?: return false
        val pkg = callingPackage ?: return false
        if (pkg != ZIPVIA_PACKAGE) return false
        return try {
            val pm = ctx.packageManager
            val certs = if (Build.VERSION.SDK_INT >= 28) {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return false
                if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
            } ?: return false
            certs.any { sig -> MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02X".format(it) } == ZIPVIA_CERT }
        } catch (_: Exception) { false }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        if (!allowed()) throw SecurityException("Only Zipvia can read family locations from Huddle")
        val ctx = context ?: return null
        val s = Store(ctx)
        val out = MatrixCursor(COLUMNS)
        if (!s.inFamily) return out
        val list = (if (uri.getQueryParameter("fresh") == "1") Cloud.fetchBlocking(ctx) else null) ?: Member.listFromJson(s.membersJson)
        val me = Cloud.myUid
        val describe = uri.getQueryParameter("describe") == "1"
        for (m in list) {
            val lat = if (m.paused) null else m.lat
            val lon = if (m.paused) null else m.lon
            val where = if (describe && lat != null && lon != null && m.uid != me) Geo.describe(ctx, lat, lon) else null
            out.addRow(arrayOf<Any?>(m.uid, m.name, lat, lon, m.accuracyM, m.speedMps,
                m.battery, if (m.charging) 1 else 0, m.updatedMs, if (m.paused) 1 else 0, if (m.uid == me) 1 else 0,
                m.colour, m.emoji, if (m.driving) 1 else 0, where))
        }
        return out
    }

    /**
     * Zipvia tells Huddle about the current trip: method "trip" with extras
     * to (String, null = trip over), eta (ms), remM (metres), event ("start" | "near" | "arrived" | "ended" | null).
     */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != "trip") return null
        if (!allowed()) throw SecurityException("Only Zipvia can share trips through Huddle")
        val ctx = context ?: return null
        val s = Store(ctx)
        if (!s.inFamily || !s.sharing || extras == null) return Bundle().apply { putBoolean("ok", false) }
        val to = extras.getString("to")
        val eta = extras.getLong("eta")
        val remM = extras.getDouble("remM")
        Cloud.setTrip(ctx, to, eta, remM)
        val at = java.text.SimpleDateFormat("HH:mm", java.util.Locale.UK).format(java.util.Date(eta))
        val dest = to ?: extras.getString("dest") ?: "their destination"
        when (extras.getString("event")) {
            "start" -> Cloud.sendEvent(ctx, "trip", "${s.name} is driving to $dest, arriving about $at")
            "near" -> Cloud.sendEvent(ctx, "trip", "${s.name} is about 5 minutes from $dest")
            "arrived" -> Cloud.sendEvent(ctx, "trip", "${s.name} has arrived at $dest")
        }
        return Bundle().apply { putBoolean("ok", true) }
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
