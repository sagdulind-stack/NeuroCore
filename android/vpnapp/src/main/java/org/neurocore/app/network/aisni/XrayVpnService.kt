package org.neurocore.app.network.aisni

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class XrayVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private val starting = AtomicBoolean(false)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopXray()
            return START_NOT_STICKY
        }
        if (LibXrayBridge.isRunning()) return START_STICKY
        if (!starting.compareAndSet(false, true)) return START_STICKY
        startForegroundNotification()
        thread(name = "AI SNI VPN-Xray-start", isDaemon = true) {
            try {
                check(!AiSniProxyVpnService.isRunning) {
                    "Сначала отключи AI SNI Proxy: Android разрешает только один VPN."
                }
                val outbound = XrayProfileStore.outbound(this)
                val descriptor = Builder()
                    .setSession("AI SNI VPN Xray VPN")
                    .setMtu(1500)
                    .addAddress("10.66.0.1", 30)
                    .addAddress("fdfe:dcba:9876::1", 126)
                    .addRoute("0.0.0.0", 0)
                    .addRoute("::", 0)
                    .addDnsServer("1.1.1.1")
                    .addDnsServer("2606:4700:4700::1111")
                    .setBlocking(true)
                    .establish() ?: error("Android не создал VPN-интерфейс.")
                tun = descriptor
                LibXrayBridge.start(this, descriptor.fd, outbound)
                isRunning = true
                updateNotification("Xray подключён · ${XrayProfileStore.selectedName(this)}")
            } catch (error: Throwable) {
                LibXrayBridge.stop()
                runCatching { tun?.close() }
                tun = null
                isRunning = false
                updateNotification("Ошибка запуска Xray: ${error.message ?: "неизвестная ошибка"}")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            } finally {
                starting.set(false)
            }
        }
        return START_STICKY
    }

    private fun startForegroundNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "AI SNI VPN Xray VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopIntent = PendingIntent.getService(
            this, 83, Intent(this, XrayVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("AI SNI VPN Xray VPN")
            .setContentText("Подготовка VPN-соединения…")
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Отключить", stopIntent)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(NotificationManager::class.java)
        val stopIntent = PendingIntent.getService(
            this, 83, Intent(this, XrayVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("AI SNI VPN Xray VPN")
            .setContentText(message)
            .setOngoing(isRunning)
            .addAction(android.R.drawable.ic_media_pause, "Отключить", stopIntent)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun stopXray() {
        LibXrayBridge.stop()
        isRunning = false
        runCatching { tun?.close() }
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        stopXray()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopXray()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "org.neurocore.app.xray.START"
        const val ACTION_STOP = "org.neurocore.app.xray.STOP"
        private const val CHANNEL_ID = "neurocore_xray_vpn"
        private const val NOTIFICATION_ID = 7403
        @Volatile var isRunning: Boolean = false
            private set
    }
}
