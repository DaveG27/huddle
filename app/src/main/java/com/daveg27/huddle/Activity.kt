package com.daveg27.huddle

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityRecognitionResult
import com.google.android.gms.location.DetectedActivity

/**
 * What I'm doing right now - walking, running, cycling, driving or still - from the phone's
 * motion sensors (Google's activity recognition), shared with the family like Life360.
 */
object Moving {
    const val STILL = "still"; const val WALK = "walk"; const val RUN = "run"; const val CYCLE = "cycle"; const val DRIVE = "drive"

    fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    private fun pending(ctx: Context): PendingIntent = PendingIntent.getBroadcast(ctx, 7,
        Intent(ctx, ActivityReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))

    @SuppressLint("MissingPermission")
    fun start(ctx: Context) {
        if (!allowed(ctx)) return
        runCatching { ActivityRecognition.getClient(ctx).requestActivityUpdates(30_000L, pending(ctx)) }
    }

    @SuppressLint("MissingPermission")
    fun stop(ctx: Context) {
        if (!allowed(ctx)) return
        runCatching { ActivityRecognition.getClient(ctx).removeActivityUpdates(pending(ctx)) }
    }

    /** My current activity if it's fresh (last 5 minutes), else "". */
    fun current(ctx: Context): String {
        val s = Store(ctx)
        return if (System.currentTimeMillis() - s.activityAt < 5 * 60_000L) s.activity else ""
    }
}

class ActivityReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val r = ActivityRecognitionResult.extractResult(intent) ?: return
        val a = r.probableActivities.filter { it.confidence >= 55 }.maxByOrNull { it.confidence } ?: return
        val now = when (a.type) {
            DetectedActivity.STILL -> Moving.STILL
            DetectedActivity.WALKING -> Moving.WALK
            DetectedActivity.ON_FOOT -> Moving.WALK
            DetectedActivity.RUNNING -> Moving.RUN
            DetectedActivity.ON_BICYCLE -> Moving.CYCLE
            DetectedActivity.IN_VEHICLE -> Moving.DRIVE
            else -> return   // tilting / unknown: keep what we had
        }
        val s = Store(ctx)
        val changed = now != s.activity
        s.activity = now; s.activityAt = System.currentTimeMillis()
        // tell the family straight away when it changes (no new location needed)
        if (changed && s.inFamily && s.sharing) Cloud.upload(ctx, null, driving = null)
        if (changed && now != Moving.STILL) LocationService.live?.wake()
        LocationService.live?.onMoving(now)
    }
}
