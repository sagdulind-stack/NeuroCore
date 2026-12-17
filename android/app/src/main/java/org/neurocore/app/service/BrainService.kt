package org.neurocore.app.service

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.Messenger
import android.os.Message
import android.os.HandlerThread
import android.os.RemoteException
import android.os.PowerManager
import android.os.Handler
import android.os.Looper
import org.neurocore.app.NeuroCoreBridge
import org.neurocore.app.BrainStateStore
import org.neurocore.app.NeuroCoreLinkProtocol as LinkProtocol
import kotlin.math.max

/** Visible foreground service for user-started on-device perception. */
class BrainService : Service() {
    @Volatile private var running = false
    @Volatile private var micRequested = false
    @Volatile private var selfSpeechRequested = false
    @Volatile private var brainReady = false
    private var simulationThread: Thread? = null
    @Volatile private var audioRecord: AudioRecord? = null
    private var audioThread: Thread? = null
    private var observationThread: Thread? = null
    @Volatile private var activeSpeechTrack: AudioTrack? = null
    @Volatile private var serviceDestroyed = false
    @Volatile private var brainStopRequested = false
    @Volatile private var simulationGeneration = 0L
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private val linkThread = HandlerThread("NeuroCore-Link").apply { start() }
    private val linkMessenger by lazy {
        Messenger(Handler(linkThread.looper) { message ->
            handleLinkMessage(message)
            true
        })
    }

    private fun handleLinkMessage(message: Message) {
        when (message.what) {
            LinkProtocol.MSG_GET_STATUS -> {
                val reply = Message.obtain(null, LinkProtocol.MSG_STATUS)
                reply.data = android.os.Bundle().apply {
                    putBoolean(LinkProtocol.KEY_BRAIN_RUNNING, currentBrainRunning)
                    putBoolean(LinkProtocol.KEY_NATIVE_READY, NeuroCoreBridge.isLoaded())
                    putBoolean(LinkProtocol.KEY_PAIRED, getSharedPreferences("neurocore_link", MODE_PRIVATE).getBoolean("live_paired", false))
                    putString(LinkProtocol.KEY_STATUS, when {
                        !NeuroCoreBridge.isLoaded() -> "Нативное ядро NeuroCore не загружено"
                        currentBrainRunning -> "Мозг NeuroCore работает"
                        currentBrainError.isNotBlank() -> currentBrainError
                        else -> "Мозг NeuroCore запускается или остановлен"
                    })
                }
                try { message.replyTo?.send(reply) } catch (_: RemoteException) { }
            }
            LinkProtocol.MSG_CONFIRM_PAIRING -> {
                val ready = currentBrainRunning && NeuroCoreBridge.isLoaded()
                if (ready) {
                    getSharedPreferences("neurocore_link", MODE_PRIVATE)
                        .edit().putBoolean("live_paired", true).apply()
                }
                val reply = Message.obtain(null, LinkProtocol.MSG_STATUS)
                reply.data = android.os.Bundle().apply {
                    putBoolean(LinkProtocol.KEY_PAIRING_CONFIRMED, ready)
                    putBoolean(LinkProtocol.KEY_PAIRED, ready)
                    putBoolean(LinkProtocol.KEY_BRAIN_RUNNING, currentBrainRunning)
                    putBoolean(LinkProtocol.KEY_NATIVE_READY, NeuroCoreBridge.isLoaded())
                    putString(LinkProtocol.KEY_STATUS, if (ready) "NeuroCore Live подтверждён и подключён" else "Нельзя подтвердить связь: мозг ещё не готов")
                }
                try { message.replyTo?.send(reply) } catch (_: RemoteException) { }
            }
            LinkProtocol.MSG_TEACH_TEXT -> {
                val prompt = message.data.getString(LinkProtocol.KEY_PROMPT).orEmpty()
                val text = message.data.getString(LinkProtocol.KEY_TEXT).orEmpty()
                val nativeReady = NeuroCoreBridge.isLoaded()
                val valid = prompt.isNotBlank() && text.isNotBlank() &&
                    prompt.toByteArray(Charsets.UTF_8).size <= 4096 &&
                    text.toByteArray(Charsets.UTF_8).size <= 8192
                val learnedCount = if (nativeReady && valid) NeuroCoreBridge.teachTextSequence(prompt, text) else 0
                val learned = learnedCount > 0 && BrainStateStore.save(this)
                val reply = Message.obtain(null, LinkProtocol.MSG_STATUS)
                reply.data = android.os.Bundle().apply {
                    putBoolean(LinkProtocol.KEY_ACCEPTED, valid && nativeReady)
                    putBoolean(LinkProtocol.KEY_LEARNED, learned)
                    putBoolean(LinkProtocol.KEY_BRAIN_RUNNING, currentBrainRunning)
                    putBoolean(LinkProtocol.KEY_NATIVE_READY, nativeReady)
                    putString(LinkProtocol.KEY_STATUS, when {
                        !nativeReady -> "Нативное ядро NeuroCore ещё не загружено"
                        !valid -> "Учебный пример пустой или превышает допустимый размер"
                        learned -> "Учебный текст принят: $learnedCount символьных связей сохранено"
                        else -> "Ядро не подтвердило сохранение учебного примера"
                    })
                }
                try { message.replyTo?.send(reply) } catch (_: RemoteException) { }
            }
            LinkProtocol.MSG_GENERATE_TEXT -> {
                val prompt = message.data.getString(LinkProtocol.KEY_PROMPT).orEmpty()
                val maxCharacters = message.data.getInt(LinkProtocol.KEY_MAX_CHARACTERS, 240).coerceIn(1, 2000)
                val generated = if (NeuroCoreBridge.isLoaded() && prompt.isNotBlank()) {
                    NeuroCoreBridge.generateText(prompt, maxCharacters)
                } else ""
                val reply = Message.obtain(null, LinkProtocol.MSG_STATUS)
                reply.data = android.os.Bundle().apply {
                    putString(LinkProtocol.KEY_GENERATED_TEXT, generated)
                    putBoolean(LinkProtocol.KEY_NATIVE_READY, NeuroCoreBridge.isLoaded())
                    putString(LinkProtocol.KEY_STATUS, if (generated.isNotBlank()) "NeuroCore сформировал ответ из усвоенных связей" else "Пока нет подходящих усвоенных связей для ответа")
                }
                try { message.replyTo?.send(reply) } catch (_: RemoteException) { }
            }
            LinkProtocol.MSG_AUDIO_FRAME -> {
                val samples = message.data.getFloatArray(LinkProtocol.KEY_AUDIO)
                val count = message.data.getInt(LinkProtocol.KEY_AUDIO_COUNT, samples?.size ?: 0)
                if (NeuroCoreBridge.isLoaded() && samples != null && count > 0 && count <= samples.size) {
                    NeuroCoreBridge.processAudioFrame(samples, count)
                    samples.fill(0f)
                }
            }
            LinkProtocol.MSG_AUDIO_UTTERANCE_END -> {
                val observed = if (NeuroCoreBridge.isLoaded()) NeuroCoreBridge.observeLatestUtterance() else ""
                val saved = observed.isNotBlank() && BrainStateStore.save(this)
                val reply = Message.obtain(null, LinkProtocol.MSG_STATUS)
                reply.data = android.os.Bundle().apply {
                    putBoolean(LinkProtocol.KEY_LEARNED, saved)
                    putString(LinkProtocol.KEY_STATUS, if (saved) "Акустическое наблюдение сохранено" else "Новый обученный акустический образ пока не подтверждён")
                }
                try { message.replyTo?.send(reply) } catch (_: RemoteException) { }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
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
            STOP_BRAIN -> {
                brainStopRequested = true
                micRequested = false
                selfSpeechRequested = false
                currentMicEnabled = false
                currentSelfSpeechEnabled = false
                simulationGeneration += 1
                running = false
                currentBrainRunning = false
                stopAudioCapture()
                val oldObservation = observationThread
                oldObservation?.interrupt()
                if (oldObservation != null && oldObservation !== Thread.currentThread()) {
                    try { oldObservation.join(500) } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
                observationThread = null
                try { activeSpeechTrack?.stop() } catch (_: IllegalStateException) { }
                val oldSimulation = simulationThread
                oldSimulation?.interrupt()
                if (oldSimulation != null && oldSimulation !== Thread.currentThread()) {
                    try { oldSimulation.join(1500) } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
                if (oldSimulation?.isAlive != true) {
                    simulationThread = null
                    if (brainReady) BrainStateStore.save(this)
                    releaseCpuWakeLock()
                } else {
                    currentBrainError = "Остановка мозга продолжается: завершается текущий вычислительный шаг."
                }
                if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
                else @Suppress("DEPRECATION") stopForeground(true)
                stopSelfResult(startId)
                return START_NOT_STICKY
            }
            STOP_MIC -> {
                stopAudioCapture()
                // End a push-to-talk clip only after AudioRecord has fully stopped.
                NeuroCoreBridge.setPushToTalkCapture(false)
                NeuroCoreBridge.processAudioFrame(FloatArray(8_000), 8_000)
                currentMicEnabled = false
                enterForeground()
            }
            SELF_SPEECH_ON -> {
                selfSpeechRequested = true
                currentSelfSpeechEnabled = true
                enterForeground()
                if (startLoop()) startObservationLoop()
            }
            SELF_SPEECH_OFF -> {
                selfSpeechRequested = false
                currentSelfSpeechEnabled = false
                try { activeSpeechTrack?.stop() } catch (_: IllegalStateException) { }
                enterForeground()
            }
            START_WITH_MIC -> {
                micRequested = true
                currentMicEnabled = true
                enterForeground()
                if (startLoop()) {
                    startAudioCapture()
                    startObservationLoop()
                } else {
                    micRequested = false
                    currentMicEnabled = false
                    enterForeground("Память не загружена · данные сохранены, требуется восстановление")
                }
            }
            LINK_START_BRAIN -> {
                // NeuroCore Live attaches to the already-running brain. Do not reset microphone
                // or self-speech settings owned by the main NeuroCore app.
                enterForeground()
                if (startLoop()) {
                    if (micRequested) {
                        startAudioCapture()
                        startObservationLoop()
                    }
                } else {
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
                    if (selfSpeechRequested) append(" · самостоятельная речь разрешена")
                    if (!micRequested && !selfSpeechRequested) append(" · сенсоры выключены")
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
        val previousSimulation = simulationThread
        if (previousSimulation?.isAlive == true) {
            previousSimulation.interrupt()
            try { previousSimulation.join(1500) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (previousSimulation.isAlive) {
                currentBrainError = "Предыдущий цикл мозга ещё останавливается. Повтори запуск через секунду."
                return false
            }
        }
        simulationThread = null
        running = false
        currentBrainRunning = false
        if (!NeuroCoreBridge.isLoaded()) {
            brainReady = false
            currentBrainError = "Нативное ядро NeuroCore не загружено; симуляция не запускалась."
            releaseCpuWakeLock()
            return false
        }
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
        brainStopRequested = false
        val generation = ++simulationGeneration
        running = true
        acquireCpuWakeLock()
        currentBrainRunning = false
        simulationThread = Thread {
            var last = System.nanoTime()
            var lastSave = last
            try {
                while (running && generation == simulationGeneration && !Thread.currentThread().isInterrupted) {
                    val now = System.nanoTime()
                    val dt = ((now - last) / 1_000_000_000.0).coerceIn(0.0001, 0.05)
                    last = now
                    NeuroCoreBridge.step(dt)
                    if (!currentBrainRunning) currentBrainRunning = true
                    if (now - lastSave >= 15_000_000_000L) {
                        if (!BrainStateStore.save(this, archiveSnapshots = false)) currentBrainError = "Не удалось сохранить контрольную копию мозга."
                        lastSave = now
                    }
                    try { Thread.sleep(2) } catch (_: InterruptedException) { break }
                }
            } catch (error: Exception) {
                currentBrainError = "Симуляция остановилась: " + (error.message ?: error.javaClass.simpleName)
            } catch (error: LinkageError) {
                currentBrainError = "Ошибка нативного ядра NeuroCore: " + (error.message ?: error.javaClass.simpleName)
            } finally {
                if (generation == simulationGeneration) {
                    running = false
                    currentBrainRunning = false
                    if (!serviceDestroyed && !brainStopRequested) {
                        Handler(Looper.getMainLooper()).postDelayed({
                            if (!serviceDestroyed && !brainStopRequested && !running) startLoop()
                        }, 5_000)
                    }
                } else if (brainStopRequested) {
                    if (simulationThread === Thread.currentThread()) simulationThread = null
                    if (brainReady) BrainStateStore.save(this)
                    releaseCpuWakeLock()
                }
            }
        }.apply { name = "NeuroCore-Simulation"; start() }
        return true
    }

    /**
     * Completed utterances are converted to compact acoustic prototypes without
     * requiring a text label. Only feature sequences are retained; PCM is discarded.
     */
    private fun startObservationLoop() {
        if (observationThread?.isAlive == true) return
        observationThread = Thread {
            var lastRevision = NeuroCoreBridge.latestUtteranceRevision()
            val alreadyVocalized = HashSet<Long>()
            while (running && !Thread.currentThread().isInterrupted) {
                if (micRequested) {
                    val revision = NeuroCoreBridge.latestUtteranceRevision()
                    if (revision > lastRevision) {
                        lastRevision = revision
                        val observed = NeuroCoreBridge.observeLatestUtterance()
                        if (observed.isNotBlank()) {
                            BrainStateStore.save(this)
                            val observations = observed.split(';').mapNotNull { item ->
                                val fields = item.split('|')
                                val id = fields.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
                                val repetitions = fields.getOrNull(1)?.toIntOrNull() ?: 0
                                id to repetitions
                            }
                            val readyToVocalize = selfSpeechRequested && observations.isNotEmpty() &&
                                observations.all { it.second >= 3 } &&
                                observations.any { !alreadyVocalized.contains(it.first) }
                            if (readyToVocalize) {
                                val samples = NeuroCoreBridge.generateLatestUtterance()
                                if (samples.isNotEmpty() && playSelfSpeech(samples)) {
                                    observations.forEach { alreadyVocalized.add(it.first) }
                                }
                            }
                        }
                    }
                }
                try { Thread.sleep(200) } catch (_: InterruptedException) { break }
            }
        }.apply { name = "NeuroCore-AutonomousLearning"; isDaemon = true; start() }
    }

    private fun playSelfSpeech(samples: ShortArray): Boolean {
        if (!selfSpeechRequested || samples.isEmpty()) return false
        // Stop listening while speaking so the microphone cannot learn an echo loop.
        stopAudioCapture(clearRequest = false)
        var track: AudioTrack? = null
        var completed = false
        try {
            val format = AudioFormat.Builder().setSampleRate(16000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            track = AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
            activeSpeechTrack = track
            track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            if (!selfSpeechRequested) return false
            track.play()
            while (selfSpeechRequested && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                Thread.sleep(50)
            }
            if (selfSpeechRequested) {
                track.stop()
                completed = true
            }
        } catch (_: Exception) {
            // A failed or cancelled playback must not stop perception or damage saved learning.
        } finally {
            try { track?.release() } catch (_: Exception) { }
            if (activeSpeechTrack === track) activeSpeechTrack = null
            if (running && micRequested) startAudioCapture()
        }
        return completed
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
        simulationGeneration += 1
        micRequested = false
        selfSpeechRequested = false
        try { activeSpeechTrack?.stop() } catch (_: IllegalStateException) { }
        currentMicEnabled = false
        currentSelfSpeechEnabled = false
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
        linkThread.quitSafely()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = linkMessenger.binder

    companion object {
        const val START_BRAIN = "org.neurocore.START_BRAIN"
        const val STOP_BRAIN = "org.neurocore.STOP_BRAIN"
        const val LINK_START_BRAIN = LinkProtocol.ACTION_START_BRAIN
        const val START_WITH_MIC = "org.neurocore.START_WITH_MIC"
        const val STOP_MIC = "org.neurocore.STOP_MIC"
        const val SELF_SPEECH_ON = "org.neurocore.SELF_SPEECH_ON"
        const val SELF_SPEECH_OFF = "org.neurocore.SELF_SPEECH_OFF"
        @Volatile var currentMicEnabled: Boolean = false
        @Volatile var currentSelfSpeechEnabled: Boolean = false
        @Volatile var currentBrainRunning: Boolean = false
        @Volatile var currentBrainError: String = ""
        private const val CHANNEL = "neurocore_brain"
        private const val NOTIFICATION_ID = 4101
    }
}
