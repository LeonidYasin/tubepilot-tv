package com.tubepilot.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Lightweight foreground keep-alive service so Android's Cached App Freezer does not suspend
 * the embedded :8778 telemetry/debug server while switching between TubePilot TV and Antigravity.
 */
class TelemetryKeepAliveService : Service() {

    companion object {
        private const val CHANNEL_ID = "tubepilot_telemetry"
        private const val NOTIF_ID = 8778
        const val ACTION_STOP = "com.tubepilot.tv.ACTION_STOP_TELEMETRY"

        @Volatile
        var backendRef: DebugTelemetryServer.Backend? = null

        @Volatile
        private var server: DebugTelemetryServer? = null

        @Volatile
        private var beacon: LanDiscoveryBeacon? = null

        private val proxyBackend = object : DebugTelemetryServer.Backend {
            private fun active(): DebugTelemetryServer.Backend =
                backendRef ?: error("No active UI backend attached")
            override fun getStatusJson() = active().getStatusJson()
            override fun getTabsJson() = active().getTabsJson()
            override fun getSnapshotJson(tabId: String?) = active().getSnapshotJson(tabId)
            override fun getUiAuditJson() = active().getUiAuditJson()
            override fun evalJs(js: String, tabId: String?) = active().evalJs(js, tabId)
            override fun dispatchRemoteKey(keyCode: Int) = active().dispatchRemoteKey(keyCode)
            override fun typeTextInActive(text: String, submit: Boolean) = active().typeTextInActive(text, submit)
            override fun applyRemoteCredentials(email: String, password: String, saveToVault: Boolean, submit: Boolean) =
                active().applyRemoteCredentials(email, password, saveToVault, submit)
            override fun performAction(req: org.json.JSONObject) = active().performAction(req)
            override fun jsOverrideAction(req: org.json.JSONObject) = active().jsOverrideAction(req)
            override fun importCookies(url: String, cookies: List<String>) = active().importCookies(url, cookies)
            override fun captureScreenshotPng() = active().captureScreenshotPng()
            override fun handleMcp(rawBody: String) = active().handleMcp(rawBody)
        }

        fun attachBackend(context: Context, prefs: AppPrefs, backend: DebugTelemetryServer.Backend) {
            backendRef = backend
            if (server == null) {
                start(context, prefs, backend)
            }
        }

        fun start(context: Context, prefs: AppPrefs, backend: DebugTelemetryServer.Backend) {
            backendRef = backend
            restartServer(context.applicationContext, prefs)
            val intent = Intent(context, TelemetryKeepAliveService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            stopServer()
            backendRef = null
            runCatching {
                context.stopService(Intent(context, TelemetryKeepAliveService::class.java))
            }
        }

        fun restartServer(context: Context, prefs: AppPrefs) {
            stopServer()
            val backend = backendRef ?: return
            val appCtx = context.applicationContext
            val bindHost = if (prefs.debugAllowLan) "0.0.0.0" else "127.0.0.1"
            val port = prefs.debugServerPort
            prefs.ensureDebugToken()
            runCatching {
                val srv = DebugTelemetryServer(appCtx, bindHost, port, { prefs.debugToken }, proxyBackend)
                srv.start()
                server = srv
                TelemetryLogBuffer.record("APP", "Telemetry server active on $bindHost:$port")
                if (prefs.debugAllowLan) {
                    val b = LanDiscoveryBeacon(appCtx, srv.listeningPort)
                    b.start()
                    beacon = b
                    TelemetryLogBuffer.record("APP", "LAN discovery beacon active on UDP ${LanDiscoveryBeacon.DISCOVERY_PORT}")
                }
            }.onFailure { err ->
                TelemetryLogBuffer.record("APP", "Telemetry server start failed: ${err.message}", isError = true)
            }
        }

        private fun stopServer() {
            runCatching { beacon?.stop() }
            beacon = null
            runCatching { server?.stop() }
            server = null
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stop(this)
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
        return START_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "TubePilot TV Telemetry",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Локальный отладочный сервер телеметрии (:8778)"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TelemetryKeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val prefs = AppPrefs(this)
        val addr = if (prefs.debugAllowLan) "0.0.0.0:${prefs.debugServerPort}" else "127.0.0.1:${prefs.debugServerPort}"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_play_arrow)
            .setContentTitle("TubePilot TV Телеметрия")
            .setContentText("Отладочный сервер активен на $addr")
            .setContentIntent(openIntent)
            .addAction(0, "Остановить", stopIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
