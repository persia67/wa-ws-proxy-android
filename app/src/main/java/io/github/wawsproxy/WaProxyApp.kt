package io.github.wawsproxy

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class WaProxyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            CHANNEL_ID,
            "وضعیت پروکسی",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "اعلان دائمی هنگام فعال بودن پروکسی" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "proxy_status"
    }
}
