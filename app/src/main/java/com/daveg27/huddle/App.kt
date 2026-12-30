package com.daveg27.huddle

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import org.osmdroid.config.Configuration

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Configuration.getInstance().apply {
            userAgentValue = "Huddle/${BuildConfig.VERSION_NAME} (+https://github.com/DaveG27/huddle)"
            osmdroidBasePath = cacheDir
            osmdroidTileCache = cacheDir.resolve("tiles")
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(LocationService.CHANNEL, "Location sharing", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while Huddle is sharing your location with your family"
        })
        nm.createNotificationChannel(NotificationChannel(LocationService.ALERTS, "Family alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Arrivals, departures, low battery, check-ins and drives"
        })
        nm.createNotificationChannel(NotificationChannel(LocationService.MEET, "Meet-ups", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "When someone in the family asks to meet you, or answers you"
        })
        nm.createNotificationChannel(NotificationChannel(LocationService.SOS, "SOS and crash alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Loud alerts when someone sends an SOS or may have crashed"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 400, 800, 400, 800)
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            setBypassDnd(true)
        })
        KeepAlive.schedule(this)
    }
}
