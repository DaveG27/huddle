package com.daveg27.huddle

import android.annotation.SuppressLint
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

/**
 * Every 15 minutes: if the service is running but nothing has got through lately, send a check-in;
 * if the phone has stopped the sharing service (some phones do), restart it;
 * if it can't be restarted, at least send one position so the family isn't left with an old one.
 */
class KeepAlive(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("keepalive", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<KeepAlive>(15, TimeUnit.MINUTES).build())
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun doWork(): Result {
        val s = Store(applicationContext)
        if (s.inFamily) runCatching { Cloud.signIn(); Cloud.prune(applicationContext) }
        if (s.inFamily) runCatching { Weekly.maybeSend(applicationContext) }
        HuddleWidget.update(applicationContext)
        if (!s.inFamily || !s.sharing || !LocationService.hasLocation(applicationContext)) return Result.success()
        CheckIn.ensure(applicationContext)
        if (LocationService.running) {
            runCatching { CheckIn.sendIfQuiet(applicationContext) }
            return Result.success()
        }
        LocationService.startIfNeeded(applicationContext)
        try {
            val l = LocationServices.getFusedLocationProviderClient(applicationContext)
                .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null).await()
            Cloud.signIn()
            Cloud.upload(applicationContext, l)
        } catch (_: Exception) { }
        return Result.success()
    }
}
