package com.daveg27.huddle

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.os.PowerManager
import android.os.SystemClock
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Says "still here" while the phone is asleep.
 *
 * The sharing service's own 10-minute timer stops when Android goes into deep sleep, so a phone
 * lying still (overnight especially) could go quiet for an hour or more and show as "unknown".
 * This is a real alarm, which Android still delivers while the phone sleeps. It only sends
 * something if nothing has got through recently, so an awake phone does no extra work.
 */
class CheckIn : BroadcastReceiver() {

    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        if (!wanted(app)) return   // paused or left the family: starts again with the sharing service
        set(app)
        val lock = try {
            app.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "huddle:checkin").apply { acquire(40_000L) }
        } catch (_: Exception) { null }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (!LocationService.running) LocationService.startIfNeeded(app)
                sendIfQuiet(app)
            } catch (_: Exception) {
            } finally {
                try { if (lock?.isHeld == true) lock.release() } catch (_: Exception) { }
                pending.finish()
            }
        }
    }

    companion object {
        private const val EVERY = 15 * 60_000L
        /** Nothing has reached the family for this long: send a check-in. */
        private const val QUIET = 9 * 60_000L

        private fun wanted(ctx: Context): Boolean {
            val s = Store(ctx)
            return s.inFamily && s.sharing && LocationService.hasLocation(ctx)
        }

        private fun intent(ctx: Context, flags: Int): PendingIntent? =
            PendingIntent.getBroadcast(ctx, 41, Intent(ctx, CheckIn::class.java), flags or PendingIntent.FLAG_IMMUTABLE)

        /** (Re)starts the countdown to the next check-in. */
        fun set(ctx: Context) {
            val pi = intent(ctx, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
            try {
                ctx.getSystemService(AlarmManager::class.java)
                    .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + EVERY, pi)
            } catch (_: Exception) { }
        }

        /** Sets it only if it isn't already set, so regular callers don't keep pushing it back. */
        fun ensure(ctx: Context) {
            if (wanted(ctx) && intent(ctx, PendingIntent.FLAG_NO_CREATE) == null) set(ctx)
        }

        fun quiet(ctx: Context): Boolean {
            val ago = System.currentTimeMillis() - Store(ctx).lastUpload
            return ago > QUIET || ago < 0   // < 0: the clock was changed
        }

        /** Sends where we are if the family hasn't heard from this phone lately. Waits for it to get through. */
        @SuppressLint("MissingPermission")
        suspend fun sendIfQuiet(ctx: Context) {
            if (!wanted(ctx) || !quiet(ctx)) return
            withTimeoutOrNull(5_000L) { runCatching { Cloud.signIn() } }
            val fused = LocationServices.getFusedLocationProviderClient(ctx)
            val l: Location? =
                withTimeoutOrNull(8_000L) { runCatching { fused.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null).await() }.getOrNull() }
                    ?: withTimeoutOrNull(2_000L) { runCatching { fused.lastLocation.await() }.getOrNull() }
            if (!wanted(ctx) || !quiet(ctx)) return   // paused, or the service sent one meanwhile
            // driving = null: leave the drive status as it is
            val sent = Cloud.upload(ctx, l, driving = null) ?: return
            withTimeoutOrNull(18_000L) { runCatching { sent.await() } }
        }
    }
}
