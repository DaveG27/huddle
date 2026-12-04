package com.daveg27.huddle

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.daveg27.huddle.ui.MainActivity
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Shares this phone's location with the family. Always shows a notification while running
 * (Android requires it, and it means nobody is ever tracked without knowing).
 * Battery-friendly: frequent updates only while moving, a heartbeat every 10 minutes when still.
 */
class LocationService : Service() {

    companion object {
        const val CHANNEL = "sharing"
        private const val NOTE_ID = 7
        private const val ACTION_PAUSE = "pause"
        @Volatile var running = false

        fun hasLocation(ctx: Context) =
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        /** Starts sharing if it should be on. Safe to call any time. */
        fun startIfNeeded(ctx: Context) {
            val s = Store(ctx)
            if (!s.inFamily || !s.sharing || !hasLocation(ctx)) return
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, LocationService::class.java)) } catch (_: Exception) { }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, LocationService::class.java)) }
    }

    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val main = Handler(Looper.getMainLooper())
    private var lastSent: Location? = null
    private var lastSentAt = 0L
    private var moving = false

    private val callback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { onLocation(it) } }
    }

    private val heartbeat = object : Runnable {
        @SuppressLint("MissingPermission")
        override fun run() {
            try { fused.lastLocation.addOnSuccessListener { l -> if (l != null) send(l) else Cloud.upload(this@LocationService, null) } } catch (_: Exception) { }
            main.postDelayed(this, 10 * 60_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val s = Store(this)
        if (intent?.action == ACTION_PAUSE) {
            s.sharing = false
            Cloud.upload(this, null, paused = true)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!s.inFamily || !s.sharing || !hasLocation(this)) { stopSelf(); return START_NOT_STICKY }
        try {
            ServiceCompat.startForeground(this, NOTE_ID, notification(s), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: Exception) {
            stopSelf(); return START_NOT_STICKY
        }
        if (!running) {
            running = true
            request(fast = false)
            main.removeCallbacks(heartbeat)
            main.post(heartbeat)
        }
        return START_STICKY
    }

    private fun notification(s: Store): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val pause = PendingIntent.getService(this, 1, Intent(this, LocationService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Sharing your location")
            .setContentText("with ${s.familyName.ifBlank { "your family" }}")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Pause sharing", pause)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun request(fast: Boolean) {
        try { fused.removeLocationUpdates(callback) } catch (_: Exception) { }
        val req = if (fast)
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 20_000L).setMinUpdateIntervalMillis(10_000L).setMinUpdateDistanceMeters(50f).build()
        else
            LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 120_000L).setMinUpdateIntervalMillis(30_000L).setMinUpdateDistanceMeters(40f).build()
        try { fused.requestLocationUpdates(req, callback, Looper.getMainLooper()) } catch (_: Exception) { }
    }

    private fun onLocation(l: Location) {
        // Faster updates while travelling (over ~11 mph), slower when walking or still
        val nowMoving = l.hasSpeed() && l.speed > 5f
        if (nowMoving != moving) { moving = nowMoving; request(fast = moving) }
        val prev = lastSent
        val far = prev == null || prev.distanceTo(l) >= 40f
        val stale = System.currentTimeMillis() - lastSentAt > 4 * 60_000L
        if (far || stale) send(l)
    }

    private fun send(l: Location) {
        lastSent = l; lastSentAt = System.currentTimeMillis()
        Cloud.upload(this, l)
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacks(heartbeat)
        try { fused.removeLocationUpdates(callback) } catch (_: Exception) { }
        super.onDestroy()
    }
}
