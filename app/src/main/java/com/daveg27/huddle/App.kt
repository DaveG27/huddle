package com.daveg27.huddle

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import org.osmdroid.config.Configuration

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = cacheDir
            osmdroidTileCache = cacheDir.resolve("tiles")
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(LocationService.CHANNEL, "Location sharing", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while Huddle is sharing your location with your family"
        })
        KeepAlive.schedule(this)
    }
}
