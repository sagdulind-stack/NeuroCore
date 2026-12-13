package org.neurocore.app.service

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.neurocore.app.NeuroCoreBridge

/** Visible foreground service; Android/vendor policies can still stop background work. */
class BrainService : Service() {
    @Volatile private var running = false
    @Volatile private var micRequested = false
    private var simulationThread: Thread? = null

    override fun onCreate() { super.onCreate(); createChannel() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP_MIC -> micRequested = false
            START_WITH_MIC -> { micRequested = true; enterForeground(); startLoop() }
            START_BRAIN, null -> { micRequested = false; enterForeground(); startLoop() }
        }
        return START_NOT_STICKY
    }

    private fun enterForeground() {
        val notification = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, CHANNEL).setContentTitle("NeuroCore активен")
                .setContentText(if (micRequested) "Мозг работает · микрофон разрешён" else "Мозг работает · сенсоры выключены")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true).build()
        else @Suppress("DEPRECATION") Notification.Builder(this)
            .setContentTitle("NeuroCore активен").setSmallIcon(android.R.drawable.ic_dialog_info).build()

        if (Build.VERSION.SDK_INT >= 29) {
            val type = if (micRequested) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            startForeground(NOTIFICATION_ID, notification, type)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun startLoop() {
        if (running) return
        running = true
        simulationThread = Thread {
            var last = System.nanoTime()
            while (running) {
                val now = System.nanoTime()
                val dt = ((now - last) / 1_000_000_000.0).coerceIn(0.0001, 0.05)
                last = now
                NeuroCoreBridge.step(dt)
                try { Thread.sleep(2) } catch (_: InterruptedException) { break }
            }
        }.apply { name = "NeuroCore-Simulation"; start() }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "NeuroCore", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }
    override fun onDestroy() {
        running = false; simulationThread?.interrupt(); simulationThread = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val START_BRAIN = "org.neurocore.START_BRAIN"
        const val START_WITH_MIC = "org.neurocore.START_WITH_MIC"
        const val STOP_MIC = "org.neurocore.STOP_MIC"
        private const val CHANNEL = "neurocore_brain"
        private const val NOTIFICATION_ID = 4101
    }
}
