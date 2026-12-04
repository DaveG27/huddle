package com.daveg27.huddle

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts sharing after the phone restarts or Huddle updates. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        LocationService.startIfNeeded(ctx)
        KeepAlive.schedule(ctx)
    }
}
