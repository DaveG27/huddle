package com.daveg27.huddle

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.daveg27.huddle.BuildConfig
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks the public Huddle releases page for a newer Huddle and installs it. */
object Updater {
    const val REPO = "DaveG27/huddle"

    data class Update(val code: Int, val name: String, val notes: String, val apkUrl: String)

    val currentName: String get() = BuildConfig.VERSION_NAME

    /** Background thread. Null = up to date (or couldn't check). */
    fun check(): Update? {
        val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 10000; c.readTimeout = 10000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) throw IllegalStateException("Couldn't reach the updates page (HTTP ${c.responseCode})")
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val tag = j.optString("tag_name")
            val code = tag.substringAfterLast('.').toIntOrNull() ?: return null
            if (code <= BuildConfig.VERSION_CODE) return null
            val assets = j.optJSONArray("assets") ?: return null
            var url: String? = null
            for (i in 0 until assets.length()) assets.getJSONObject(i).let { if (it.optString("name").endsWith(".apk")) url = it.optString("browser_download_url") }
            Update(code, tag.removePrefix("v"), j.optString("body").lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(200), url ?: return null)
        } finally { c.disconnect() }
    }

    /** Background thread. progress 0..100 (-1 unknown). */
    fun download(ctx: Context, u: Update, progress: (Int) -> Unit): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "Huddle-${u.name}.apk")
        var url = URL(u.apkUrl); var hops = 0
        var c: HttpURLConnection
        while (true) {
            c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false; c.connectTimeout = 15000; c.readTimeout = 30000
            val code = c.responseCode; val loc = c.getHeaderField("Location")
            if (code in 300..399 && loc != null && hops++ < 8) { c.disconnect(); url = URL(url, loc); continue }
            if (code != 200) { c.disconnect(); throw IllegalStateException("Download failed (HTTP $code)") }
            break
        }
        try {
            val total = c.contentLength.toLong(); var done = 0L; var last = -2
            c.inputStream.use { i -> out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n); done += n
                    val p = if (total > 0) (done * 100 / total).toInt() else -1; if (p != last) { last = p; progress(p) } }
            } }
        } finally { c.disconnect() }
        return out
    }

    /** True if Android needs the "install unknown apps" permission first. */
    fun needsPermission(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()

    fun permissionIntent(ctx: Context) = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:${ctx.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
