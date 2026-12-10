package io.github.wawsproxy.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.wawsproxy.R
import io.github.wawsproxy.WaProxyApp
import io.github.wawsproxy.data.SettingsStore
import io.github.wawsproxy.proxy.LocalProxyServer
import io.github.wawsproxy.proxy.LocalTls
import io.github.wawsproxy.proxy.ProxyLog
import io.github.wawsproxy.proxy.ProxyRuntime
import io.github.wawsproxy.proxy.ProxyStats
import io.github.wawsproxy.proxy.ProxyStatus
import io.github.wawsproxy.proxy.TunnelClient
import io.github.wawsproxy.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ProxyService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var server: LocalProxyServer? = null
    @Volatile private var stopRequested = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutdown()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification("در حال راه‌اندازی…"), type)
        startProxy()
        return START_STICKY
    }

    private fun startProxy() {
        synchronized(lock) {
            if (server != null) return
            stopRequested = false
        }
        ProxyRuntime.set(ProxyStatus.STARTING, "در حال راه‌اندازی…")
        scope.launch {
            try {
                val settings = SettingsStore(this@ProxyService).load()
                if (!settings.isConfigured()) throw IllegalStateException("ابتدا آدرس رله (Worker) را وارد کنید")
                val tunnel = TunnelClient(settings)
                val srv = LocalProxyServer(settings, tunnel, LocalTls.serverSocketFactory(this@ProxyService))
                synchronized(lock) {
                    if (stopRequested) {
                        srv.stop()
                        return@launch
                    }
                    server = srv
                }
                srv.start()
                ProxyRuntime.set(ProxyStatus.RUNNING, "پروکسی فعال است")
                ProxyLog.i("پروکسی شروع شد")
                updateNotification("پروکسی فعال است")
            } catch (e: Exception) {
                ProxyLog.e("خطا در شروع: ${e.message}")
                ProxyRuntime.set(ProxyStatus.ERROR, e.message ?: "خطای ناشناخته")
                updateNotification("خطا: ${e.message}")
                ServiceCompat.stopForeground(this@ProxyService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun shutdown() {
        val srv = synchronized(lock) {
            stopRequested = true
            server.also { server = null }
        }
        if (srv != null) {
            srv.stop()
            ProxyLog.i("پروکسی متوقف شد")
        }
        if (ProxyRuntime.status.value != ProxyStatus.ERROR) ProxyRuntime.set(ProxyStatus.STOPPED)
    }

    override fun onDestroy() {
        shutdown()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, ProxyService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, WaProxyApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_proxy)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "توقف", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        try {
            nm.notify(NOTIFICATION_ID, buildNotification(text))
        } catch (e: SecurityException) {
            // notifications not permitted; service keeps running
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val ACTION_START = "io.github.wawsproxy.START"
        private const val ACTION_STOP = "io.github.wawsproxy.STOP"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ProxyService::class.java).setAction(ACTION_START)
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ProxyService::class.java).setAction(ACTION_STOP))
        }
    }
}
