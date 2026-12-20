package org.neurocore.app.service

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Handler
import android.os.Looper
import org.neurocore.app.NeuroCoreBridge
import org.neurocore.app.BrainStateStore
import kotlin.math.max

/** Visible foreground service for user-started on-device perception. */
class BrainService : Service() {
    @Volatile private var running = false
    @Volatile private var micRequested = false
    @Volatile private var brainReady = false
    private var simulationThread: Thread? = null
    @Volatile private var audioRecord: AudioRecord? = null
    private var audioThread: Thread? = null
    private var observationThread: Thread? = null
    @Volatile private var activeSpeechTrack: AudioTrack? = null
    @Volatile private var serviceDestroyed = false
    private var cpuWakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        currentServiceDestroyed = false
        serviceDestroyed = false
        createChannel()
    }

    private fun acquireCpuWakeLock() {
        if (cpuWakeLock?.isHeld == true) return
        val power = getSystemService(PowerManager::class.java) ?: return
        cpuWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NeuroCore:Brain").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseCpuWakeLock() {
        val lock = cpuWakeLock
        cpuWakeLock = null
        if (lock?.isHeld == true) runCatching { lock.release() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP_MIC -> {
                stopAudioCapture()
                // End a push-to-talk clip only after AudioRecord has fully stopped.
                NeuroCoreBridge.setPushToTalkCapture(false)
                NeuroCoreBridge.processAudioFrame(FloatArray(8_000), 8_000)
                currentMicEnabled = false
                enterForeground()
            }
            START_WITH_MIC -> {
                micRequested = true
                currentMicEnabled = true
                enterForeground()
                if (startLoop()) {
                    startAudioCapture()
                } else {
                    micRequested = false
                    currentMicEnabled = false
                    enterForeground("Память не загружена · данные сохранены, требуется восстановление")
                }
            }
            START_BRAIN, null -> {
                micRequested = false
                currentMicEnabled = false
                stopAudioCapture(clearRequest = false)
                enterForeground()
                if (!startLoop())
                    enterForeground("Память не загружена · данные сохранены, требуется восстановление")
            }
        }
        return START_STICKY
    }

    private fun enterForeground(message: String? = null) {
        val notification = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, CHANNEL).setContentTitle("NeuroCore активен")
                .setContentText(message ?: buildString {
                    append("Мозг работает")
                    if (micRequested) append(" · слух включён")
                    if (!micRequested) append(" · микрофон выключен")
                })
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
        if (running && simulationThread?.isAlive == true) return true
        running = false
        currentBrainRunning = false
        when (BrainStateStore.load(this)) {
            BrainStateStore.LoadResult.RECOVERY_REQUIRED -> {
                brainReady = false
                currentBrainRunning = false
                releaseCpuWakeLock()
                return false
            }
            else -> Unit
        }
        currentBrainError = ""
        brainReady = true
        running = true
        acquireCpuWakeLock()
        currentBrainRunning = true
        simulationThread = Thread {
            var last = System.nanoTime()
            var lastSave = last
            try {
                while (running && !Thread.currentThread().isInterrupted) {
                    val now = System.nanoTime()
                    val dt = ((now - last) / 1_000_000_000.0).coerceIn(0.0001, 0.05)
                    last = now
                    NeuroCoreBridge.step(dt)
                    if (now - lastSave >= 15_000_000_000L) {
                        if (!BrainStateStore.save(this, archiveSnapshots = false)) currentBrainError = "Не удалось сохранить контрольную копию мозга."
                        lastSave = now
                    }
                    try { Thread.sleep(2) } catch (_: InterruptedException) { break }
                }
            } catch (error: Exception) {
                currentBrainError = "Симуляция остановилась: " + (error.message ?: error.javaClass.simpleName)
            } finally {
                running = false
                currentBrainRunning = false
                if (!serviceDestroyed) {
                    Handler(Looper.getMainLooper()).postDelayed({
                        if (!serviceDestroyed && !running) startLoop()
                    }, 5_000)
                }
            }
        }.apply { name = "NeuroCore-Simulation"; start() }
        return true
    }

    /**
     * Reads transient 20 ms PCM frames, immediately converts them to sparse
     * auditory events in native code, then overwrites the buffers.
     */
    private fun startAudioCapture() {
        if (audioThread?.isAlive == true) return
        audioThread = Thread {
            val sampleRate = 16_000
            val minBytes = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBytes <= 0) { micRequested = false; currentMicEnabled = false; return@Thread }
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
                currentMicEnabled = false
                return@Thread
            } catch (_: IllegalArgumentException) {
                micRequested = false
                currentMicEnabled = false
                return@Thread
            }
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release(); micRequested = false; currentMicEnabled = false; return@Thread
            }
            audioRecord = recorder
            currentMicEnabled = true
            val pcm = ShortArray(frameSamples)
            val normalized = FloatArray(frameSamples)
            try {
                recorder.startRecording()
                while (running && micRequested && !Thread.currentThread().isInterrupted) {
                    val read = recorder.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                    if (read > 0) {
                        for (i in 0 until read) normalized[i] = pcm[i] / 32768.0f
                        NeuroCoreBridge.processAudioFrame(normalized, read)
                    } else if (read < 0) {
                        micRequested = false
                        currentMicEnabled = false
                        break
                    }
                }
            } catch (_: SecurityException) {
                micRequested = false
                currentMicEnabled = false
            } catch (_: IllegalStateException) {
                micRequested = false
                currentMicEnabled = false
            } finally {
                try { recorder.stop() } catch (_: IllegalStateException) {}
                recorder.release()
                audioRecord = null
            }
        }.apply { name = "NeuroCore-AudioInput"; start() }
    }

    private fun stopAudioCapture(clearRequest: Boolean = true) {
        if (clearRequest) {
            micRequested = false
            currentMicEnabled = false
        }
        val oldThread = audioThread
        oldThread?.interrupt()
        audioRecord?.let { recorder ->
            try { recorder.stop() } catch (_: IllegalStateException) {}
        }
        if (oldThread != null && oldThread !== Thread.currentThread()) {
            try { oldThread.join(500) } catch (_: InterruptedException) {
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
        serviceDestroyed = true
        micRequested = false
        currentMicEnabled = false
        currentBrainRunning = false
        stopAudioCapture()
        running = false
        observationThread?.interrupt()
        try { observationThread?.join(500) } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val oldSimulation = simulationThread
        oldSimulation?.interrupt()
        if (oldSimulation != null && oldSimulation !== Thread.currentThread()) {
            try { oldSimulation.join(1500) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        simulationThread = null
        if (brainReady) BrainStateStore.save(this)
        releaseCpuWakeLock()
        super.onDestroy()
        currentServiceDestroyed = true
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val START_BRAIN = "org.neurocore.START_BRAIN"
        const val START_WITH_MIC = "org.neurocore.START_WITH_MIC"
        const val STOP_MIC = "org.neurocore.STOP_MIC"
        @Volatile var currentMicEnabled: Boolean = false
        @Volatile var currentBrainRunning: Boolean = false
        @Volatile var currentBrainError: String = ""
        @Volatile var currentServiceDestroyed: Boolean = true
        private const val CHANNEL = "neurocore_brain"
        private const val NOTIFICATION_ID = 4101
    }
}
