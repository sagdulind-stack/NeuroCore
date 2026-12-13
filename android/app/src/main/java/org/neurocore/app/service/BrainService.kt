package org.neurocore.app.service

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import org.neurocore.app.NeuroCoreBridge
import org.neurocore.app.BrainStateStore
import kotlin.math.max

/** Visible foreground service. Android/vendor policies can still stop background work. */
class BrainService : Service() {
    @Volatile private var running = false
    @Volatile private var micRequested = false
    @Volatile private var brainReady = false
    private var simulationThread: Thread? = null
    @Volatile private var audioRecord: AudioRecord? = null
    private var audioThread: Thread? = null

    override fun onCreate() { super.onCreate(); createChannel() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP_MIC -> { stopAudioCapture(); enterForeground() }
            START_WITH_MIC -> {
                micRequested = true
                enterForeground()
                if (startLoop()) startAudioCapture()
                else {
                    micRequested = false
                    enterForeground("Память не загружена · данные сохранены, требуется восстановление")
                }
            }
            START_BRAIN, null -> {
                micRequested = false
                enterForeground()
                if (!startLoop())
                    enterForeground("Память не загружена · данные сохранены, требуется восстановление")
            }
        }
        return START_NOT_STICKY
    }

    private fun enterForeground(message: String? = null) {
        val notification = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, CHANNEL).setContentTitle("NeuroCore активен")
                .setContentText(message ?: if (micRequested) "Мозг работает · микрофон включён" else "Мозг работает · сенсоры выключены")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setOngoing(true).build()
        else @Suppress("DEPRECATION") Notification.Builder(this)
            .setContentTitle("NeuroCore активен").setSmallIcon(android.R.drawable.ic_dialog_info).build()

        if (Build.VERSION.SDK_INT >= 34) {
            val brainType = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            val microphoneType = if (micRequested) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            startForeground(NOTIFICATION_ID, notification, brainType or microphoneType)
        } else if (Build.VERSION.SDK_INT >= 30 && micRequested) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(NOTIFICATION_ID, notification)
    }

    private fun startLoop(): Boolean {
        if (running) return true
        when (BrainStateStore.load(this)) {
            BrainStateStore.LoadResult.RECOVERY_REQUIRED -> {
                brainReady = false
                return false
            }
            else -> Unit
        }
        brainReady = true
        running = true
        simulationThread = Thread {
            var last = System.nanoTime()
            var lastSave = last
            while (running) {
                val now = System.nanoTime()
                val dt = ((now - last) / 1_000_000_000.0).coerceIn(0.0001, 0.05)
                last = now
                NeuroCoreBridge.step(dt)
                if (now - lastSave >= 15_000_000_000L) {
                    BrainStateStore.save(this)
                    lastSave = now
                }
                try { Thread.sleep(2) } catch (_: InterruptedException) { break }
            }
        }.apply { name = "NeuroCore-Simulation"; start() }
        return true
    }

    /**
     * Reads short 20 ms PCM frames, immediately converts them to sparse auditory
     * events in native code, then drops the frame. No audio file is written.
     */
    private fun startAudioCapture() {
        if (audioThread?.isAlive == true) return
        audioThread = Thread {
            val sampleRate = 16_000
            val minBytes = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBytes <= 0) { micRequested = false; return@Thread }
            val frameSamples = sampleRate / 50
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    max(minBytes, frameSamples * 2 * 4)
                )
            } catch (_: SecurityException) {
                micRequested = false
                return@Thread
            } catch (_: IllegalArgumentException) {
                micRequested = false
                return@Thread
            }
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release(); micRequested = false; return@Thread
            }
            audioRecord = recorder
            val pcm = ShortArray(frameSamples)
            val normalized = FloatArray(frameSamples)
            try {
                recorder.startRecording()
                while (running && micRequested && !Thread.currentThread().isInterrupted) {
                    val read = recorder.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                    if (read > 0) {
                        for (i in 0 until read) normalized[i] = pcm[i] / 32768.0f
                        NeuroCoreBridge.processAudioFrame(normalized, read)
                        // The next read overwrites both temporary buffers.
                    } else if (read < 0) {
                        micRequested = false
                        break
                    }
                }
            } catch (_: SecurityException) {
                micRequested = false
            } finally {
                try { recorder.stop() } catch (_: IllegalStateException) {}
                recorder.release()
                audioRecord = null
            }
        }.apply { name = "NeuroCore-AudioInput"; start() }
    }

    private fun stopAudioCapture() {
        micRequested = false
        val oldThread = audioThread
        oldThread?.interrupt()
        audioRecord?.let { recorder ->
            try { recorder.stop() } catch (_: IllegalStateException) {}
        }
        if (oldThread != null && oldThread !== Thread.currentThread()) {
            try { oldThread.join(300) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        audioThread = null
        audioRecord = null
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "NeuroCore", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        stopAudioCapture()
        running = false
        val oldSimulation = simulationThread
        oldSimulation?.interrupt()
        if (oldSimulation != null && oldSimulation !== Thread.currentThread()) {
            try { oldSimulation.join(1500) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        simulationThread = null
        if (brainReady) BrainStateStore.save(this)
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
