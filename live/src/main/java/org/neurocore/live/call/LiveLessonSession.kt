package org.neurocore.live.call

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Process
import androidx.core.content.ContextCompat
import org.neurocore.live.NeuroCoreLinkClient
import org.neurocore.live.ai.GeminiVoiceProviderGateway
import org.neurocore.live.ai.NeuroCoreLinkAudioAdapter
import org.neurocore.live.ai.OpenAiCompatibleTeacherGateway
import org.neurocore.live.ai.TeacherVoiceCoordinator
import org.neurocore.live.ai.TeacherVoiceOutput
import org.neurocore.live.settings.ProviderCredentialsStore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the microphone -> Gemini transcript -> primary teacher -> Gemini TTS
 * -> NeuroCore/playback loop. It starts only after explicit user action and mic permission.
 */
class LiveLessonSession(
    context: Context,
    neuroCoreClient: NeuroCoreLinkClient,
    private val onStatus: (String) -> Unit,
    private val onTeacherText: (String) -> Unit,
    private val onNeuroCoreText: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val neuroCoreLink = neuroCoreClient
    private val credentials = ProviderCredentialsStore(appContext)
    private val gemini = GeminiVoiceProviderGateway(credentials)
    private val neuroCore = NeuroCoreLinkAudioAdapter(neuroCoreLink)
    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    @Volatile private var sendMicToTeacher = false
    @Volatile private var sendMicToBrain = false
    @Volatile private var hearTeacher = true
    @Volatile private var audioTrack: AudioTrack? = null
    @Volatile private var recorder: AudioRecord? = null
    @Volatile private var microphoneThread: Thread? = null

    private val coordinator = TeacherVoiceCoordinator(
        teacher = OpenAiCompatibleTeacherGateway(credentials),
        gemini = gemini,
        neuroCore = neuroCore,
        output = object : TeacherVoiceOutput {
            override fun onTeacherText(text: String) = this@LiveLessonSession.onTeacherText(text)
            override fun onNeuroCoreText(text: String) = this@LiveLessonSession.onNeuroCoreText(text)
            override fun onGeminiAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
                if (hearTeacher) playAudio(pcm16, sampleRateHz, channels)
            }
            override fun onStatus(message: String) {
                this@LiveLessonSession.onStatus(message)
                if (message.startsWith("FREE_QUOTA_EXHAUSTED:") ||
                    message.contains("урок приостановлен", ignoreCase = true) ||
                    message.contains("квота Gemini исчерпана", ignoreCase = true) ||
                    message.contains("голосовой ввод остановлен", ignoreCase = true)
                ) {
                    haltMicrophoneCapture()
                }
            }
        }
    )

    fun isRunning(): Boolean = running.get()

    fun setMicrophoneRoute(route: MicrophoneRoute) {
        val wasTeacherRoute = sendMicToTeacher
        val wasBrainRoute = sendMicToBrain
        sendMicToTeacher = route == MicrophoneRoute.TEACHER || route == MicrophoneRoute.BOTH
        sendMicToBrain = route == MicrophoneRoute.NEUROCORE || route == MicrophoneRoute.BOTH
        if (running.get() && ((wasTeacherRoute && !sendMicToTeacher) || (wasBrainRoute && !sendMicToBrain))) {
            coordinator.onUserUtteranceFinished(
                sendToGemini = wasTeacherRoute && !sendMicToTeacher,
                sendToNeuroCore = wasBrainRoute && !sendMicToBrain
            )
        }
        if (running.get() && !sendMicToTeacher && !sendMicToBrain) {
            coordinator.setPaused(true)
            haltMicrophoneCapture()
            onStatus("Микрофон отключён. Звонок приостановлен.")
        } else if (running.get() && !wasTeacherRoute && sendMicToTeacher) {
            coordinator.startListening()
        } else if (running.get() && wasTeacherRoute && !sendMicToTeacher) {
            onStatus("Микрофон больше не передаётся учителю; NeuroCore продолжает получать только выбранный маршрут.")
        }
    }

    fun setTeacherPlaybackEnabled(enabled: Boolean) {
        hearTeacher = enabled
        if (!enabled) stopPlayback()
    }

    fun testTeacherConnection(callback: (Result<String>) -> Unit) {
        OpenAiCompatibleTeacherGateway(credentials).submitLearnerTurn(
            org.neurocore.live.ai.LearnerTurn(
                text = "Это техническая проверка соединения. Ответь одной короткой фразой на русском.",
                sequence = System.nanoTime()
            )
        ) { result ->
            callback(result.map { it.textForLearner })
        }
    }

    fun testNeuroCore(callback: (Result<String>) -> Unit) {
        if (!neuroCoreLink.isConnected()) {
            callback(Result.failure(IllegalStateException("Основное приложение NeuroCore не подключено")))
            return
        }
        neuroCoreLink.generateText("Проверка собственного ядра NeuroCore", 300) { generated ->
            if (generated.isBlank()) callback(Result.failure(
                IllegalStateException("Ядро NeuroCore пока не сформировало текстовый ответ")
            )) else callback(Result.success(generated))
        }
    }

    fun start(): Boolean {
        if (running.get()) return true
        haltMicrophoneCapture()
        if (microphoneThread?.isAlive == true) {
            onStatus("Предыдущий поток микрофона ещё завершается. Повтори запуск через секунду.")
            return false
        }
        if (!neuroCoreLink.isConnected()) {
            onStatus("Сначала открой основное приложение NeuroCore и запусти мозг. Live не создаёт второй мозг.")
            return false
        }
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onStatus("Нужно разрешение на микрофон")
            return false
        }
        if (!sendMicToTeacher && !sendMicToBrain) {
            onStatus("Сначала выбери, кому передавать микрофон: главному учителю, NeuroCore или обоим.")
            return false
        }
        val minimum = AudioRecord.getMinBufferSize(INPUT_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) {
            onStatus("Устройство не поддерживает запись PCM 16 кГц")
            return false
        }
        val audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            INPUT_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimum, FRAME_BYTES * 4)
        )
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            onStatus("Не удалось инициализировать микрофон")
            return false
        }
        recorder = audioRecord
        paused.set(false)
        running.set(true)
        coordinator.setTeacherAvailable(true)
        coordinator.setPaused(false)
        try {
            audioRecord.startRecording()
        } catch (error: Exception) {
            running.set(false)
            recorder = null
            audioRecord.release()
            coordinator.setPaused(true)
            onStatus("Не удалось начать запись микрофона: ${error.message}")
            return false
        }
        val captureThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buffer = ByteArray(FRAME_BYTES)
            var silentSamples = 0
            var inUtterance = false
            try {
                while (running.get()) {
                    if (paused.get()) {
                        Thread.sleep(40)
                        continue
                    }
                    val read = audioRecord.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                    if (read > 0) {
                        var peak = 0
                        var offset = 0
                        while (offset + 1 < read) {
                            val sample = ((buffer[offset + 1].toInt() shl 8) or
                                (buffer[offset].toInt() and 0xff)).toShort().toInt()
                            peak = maxOf(peak, kotlin.math.abs(sample))
                            offset += 2
                        }
                        val frame = buffer.copyOf(read)
                        if (peak >= SILENCE_PEAK_THRESHOLD) {
                            if (!inUtterance) {
                                inUtterance = true
                                coordinator.onUserUtteranceStarted(sendToGemini = sendMicToTeacher)
                            }
                            silentSamples = 0
                            coordinator.onUserAudio(
                                frame, INPUT_RATE, 1,
                                sendToGemini = sendMicToTeacher,
                                sendToNeuroCore = sendMicToBrain
                            )
                        } else if (inUtterance) {
                            // Forward a short trailing silence so both streams close at the same utterance boundary.
                            coordinator.onUserAudio(
                                frame, INPUT_RATE, 1,
                                sendToGemini = sendMicToTeacher,
                                sendToNeuroCore = sendMicToBrain
                            )
                            silentSamples += read / 2
                            if (silentSamples >= INPUT_RATE / 2) {
                                coordinator.onUserUtteranceFinished(
                                    sendToGemini = sendMicToTeacher,
                                    sendToNeuroCore = sendMicToBrain
                                )
                                silentSamples = 0
                                inUtterance = false
                            }
                        }
                    }
                }
            } catch (error: Exception) {
                if (running.get()) onStatus("Ошибка микрофона: ${error.message}")
            } finally {
                runCatching { audioRecord.stop() }
                audioRecord.release()
                if (recorder === audioRecord) recorder = null
                if (microphoneThread === Thread.currentThread()) microphoneThread = null
            }
        }, "NeuroCoreLive-Microphone")
        microphoneThread = captureThread
        captureThread.start()
        // Start network listening only after AudioRecord is actually recording. A synchronous
        // provider failure must not race with and then be overwritten by microphone startup.
        if (sendMicToTeacher) {
            coordinator.startListening()
        } else {
            onStatus("Микрофон направлен только в NeuroCore. Транскрипция Gemini и запросы учителю отключены.")
        }
        if (!running.get()) return false
        onStatus(
            if (sendMicToTeacher) "Урок запущен. Gemini распознаёт речь, главный учитель принимает решения."
            else "Урок запущен. Микрофон направлен только в NeuroCore."
        )
        return true
    }

    fun pause() {
        if (!running.get()) return
        paused.set(true)
        coordinator.setPaused(true)
        haltMicrophoneCapture()
        stopPlayback()
        onStatus("Урок приостановлен; микрофон остановлен")
    }

    fun resume() {
        if (!running.get()) {
            start()
            return
        }
        paused.set(false)
        coordinator.setTeacherAvailable(true)
        coordinator.setPaused(false)
        if (sendMicToTeacher) coordinator.startListening()
        else onStatus("Урок продолжен: микрофон направлен только в NeuroCore.")
    }

    fun stop() {
        paused.set(true)
        coordinator.setPaused(true)
        haltMicrophoneCapture()
        stopPlayback()
        onStatus("Звонок завершён. Данные мозга остаются в основном NeuroCore.")
    }

    /** Stops the physical recorder and waits for its worker to release the device before restart. */
    private fun haltMicrophoneCapture() {
        running.set(false)
        recorder?.let { record -> runCatching { record.stop() } }
        val worker = microphoneThread
        if (worker != null && worker !== Thread.currentThread()) {
            try { worker.join(1_000) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        if (microphoneThread === worker && worker?.isAlive != true) microphoneThread = null
    }

    private fun playAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
        if (pcm16.isEmpty() || sampleRateHz <= 0) return
        val channelMask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val min = AudioTrack.getMinBufferSize(sampleRateHz, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return
        var track = audioTrack
        if (track == null || track.sampleRate != sampleRateHz || track.state != AudioTrack.STATE_INITIALIZED) {
            stopPlayback()
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                .setAudioFormat(AudioFormat.Builder()
                    .setSampleRate(sampleRateHz)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(channelMask)
                    .build())
                .setBufferSizeInBytes(maxOf(min, sampleRateHz * channels * 2 / 5))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack = track
            track.play()
        }
        try {
            var offset = 0
            while (offset < pcm16.size) {
                val written = track.write(pcm16, offset, pcm16.size - offset, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) throw IllegalStateException("AudioTrack вернул код $written")
                offset += written
            }
        } catch (error: Exception) {
            onStatus("Ошибка воспроизведения Gemini: ${error.message}")
            stopPlayback()
        }
    }

    private fun stopPlayback() {
        audioTrack?.let { track ->
            runCatching { track.pause(); track.flush(); track.stop(); track.release() }
        }
        audioTrack = null
    }

    companion object {
        private const val INPUT_RATE = 16_000
        private const val FRAME_BYTES = 640
        private const val SILENCE_PEAK_THRESHOLD = 350
    }
}

enum class MicrophoneRoute {
    BOTH,
    TEACHER,
    NEUROCORE,
    MUTED
}
