package org.neurocore.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.neurocore.app.service.BrainService
import org.json.JSONObject
import java.io.File

private data class NeuroChatMessage(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val source: String = "",
    val question: String = "",
    val learned: Boolean = false
)

private class NeuroChatHistory(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(if (ModelProfileStore.activeId(context) == ModelProfileStore.DEFAULT_ID) "neurocore_chat" else "neurocore_chat_" + ModelProfileStore.activeId(context), Context.MODE_PRIVATE)

    fun load(): List<NeuroChatMessage> = runCatching {
        val array = JSONArray(preferences.getString("messages", "[]"))
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(
                    NeuroChatMessage(
                        id = item.optLong("id", index.toLong()),
                        fromUser = item.optBoolean("user", false),
                        text = item.optString("text"),
                        source = item.optString("source"),
                        question = item.optString("question"),
                        learned = item.optBoolean("learned", false)
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    fun save(messages: List<NeuroChatMessage>) {
        val array = JSONArray()
        messages.takeLast(120).forEach { message ->
            array.put(
                JSONObject()
                    .put("id", message.id)
                    .put("user", message.fromUser)
                    .put("text", message.text)
                    .put("source", message.source)
                    .put("question", message.question)
                    .put("learned", message.learned)
            )
        }
        preferences.edit().putString("messages", array.toString()).apply()
    }
}

/**
 * Raw-audio conversation adapter. Android only captures PCM and plays PCM;
 * no Android speech recognizer or text-to-speech service is used.
 * Acoustic decoding and learned-sound synthesis are performed by NeuroCore.
 */
private class NeuroChatVoiceController {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var active = false
    @Volatile private var playback: AudioTrack? = null
    @Volatile private var playbackThread: Thread? = null
    private var lastRevision = 0L

    var onRecognized: ((String) -> Unit)? = null
    var onStatus: ((String) -> Unit)? = null
    var onPlaybackChanged: ((Boolean) -> Unit)? = null

    fun start(): Boolean {
        active = true
        lastRevision = NeuroCoreBridge.latestUtteranceRevision()
        onStatus?.invoke("Слушаю напрямую через импульсный слуховой тракт NeuroCore…")
        pollForUtterances()
        return true
    }

    private fun pollForUtterances() {
        if (!active) return
        val revision = NeuroCoreBridge.latestUtteranceRevision()
        if (revision > lastRevision) {
            lastRevision = revision
            val decoded = NeuroCoreBridge.decodeLatestUtterance().trim()
            if (decoded.isNotBlank()) {
                onStatus?.invoke("Мозг распознал выученную звуковую последовательность.")
                onRecognized?.invoke(decoded)
            } else {
                onStatus?.invoke("Звуки поступили в нейроны, но их письменные соответствия ещё не выучены. Обучи звуки во вкладке «Обучение слуху».")
            }
        }
        mainHandler.postDelayed({ pollForUtterances() }, 100L)
    }

    fun stop() {
        active = false
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { playback?.pause() }
        runCatching { playback?.flush() }
        runCatching { playback?.stop() }
        runCatching { playback?.release() }
        playback = null
        onStatus?.invoke("Голосовой разговор выключен.")
    }

    fun speak(text: String, onTranscript: (String) -> Unit = {}) {
        if (!active || text.isBlank()) return
        playbackThread?.interrupt()
        playbackThread = Thread {
            val spokenText = text.take(180)
            val samples = NeuroCoreBridge.generateWrittenForm(spokenText)
            if (!active) return@Thread
            if (samples.isEmpty()) {
                mainHandler.post {
                    onStatus?.invoke("Ответ сформирован мозгом, но для его произнесения ещё не обучены все нужные звуковые фрагменты.")
                }
                return@Thread
            }
            mainHandler.post { onPlaybackChanged?.invoke(true) }
            var track: AudioTrack? = null
            try {
                val format = AudioFormat.Builder()
                    .setSampleRate(16000)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(samples.size * 2)
                    .build()
                playback = track
                val written = track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                if (written <= 0 || !active) return@Thread
                // Pause microphone capture, then send the exact generated PCM through
                // NeuroCore's own auditory encoder before playing it to the speaker.
                // This is a digital hearing loopback, not text-to-speech or external ASR.
                Thread.sleep(150L)
                if (!active) return@Thread
                val recognized = decodeGeneratedSpeech(samples)
                if (recognized.isNotBlank()) {
                    mainHandler.post { onTranscript(recognized) }
                } else {
                    mainHandler.post {
                        onStatus?.invoke("Голос воспроизведён, но слуховой тракт пока не смог распознать его текст. Нужно дообучить звуковые соответствия.")
                    }
                }
                if (!active) return@Thread
                track.play()
                while (active && !Thread.currentThread().isInterrupted &&
                    track.playbackHeadPosition < written &&
                    track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    Thread.sleep(20L)
                }
            } catch (_: Exception) {
                mainHandler.post { onStatus?.invoke("Не удалось воспроизвести обученную звуковую последовательность.") }
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
                if (playback === track) playback = null
                mainHandler.post { if (active) onPlaybackChanged?.invoke(false) }
            }
        }.apply { name = "NeuroCore-LearnedVoice"; isDaemon = true; start() }
    }

    /**
     * Replays the generated PCM through the same native auditory path used for
     * microphone input. A short silence tail lets the native segmenter finalize
     * the utterance; the learned auditory associations provide the transcript.
     */
    private fun decodeGeneratedSpeech(samples: ShortArray): String {
        if (samples.isEmpty() || !NeuroCoreBridge.isLoaded()) return ""
        val revisionBefore = NeuroCoreBridge.latestUtteranceRevision()
        val frameSize = 320 // 20 ms at 16 kHz
        var offset = 0
        while (offset < samples.size && active) {
            val count = minOf(frameSize, samples.size - offset)
            val frame = FloatArray(count)
            for (i in 0 until count) frame[i] = samples[offset + i] / 32768.0f
            NeuroCoreBridge.processAudioFrame(frame, count)
            offset += count
        }
        // Native speech segmentation needs about 450 ms of silence to close a phrase.
        repeat(25) {
            if (active) NeuroCoreBridge.processAudioFrame(FloatArray(frameSize), frameSize)
        }
        val deadline = System.currentTimeMillis() + 1_000L
        while (active && System.currentTimeMillis() < deadline &&
            NeuroCoreBridge.latestUtteranceRevision() <= revisionBefore) {
            Thread.sleep(20L)
        }
        if (!active || NeuroCoreBridge.latestUtteranceRevision() <= revisionBefore) return ""
        return NeuroCoreBridge.decodeLatestUtterance().trim().take(180)
    }

    fun close() = stop()
}

@Composable
fun NeuroChatScreen(
    onVoiceSessionChanged: (Boolean) -> Unit = {},
    onVoicePlaybackChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val history = remember { NeuroChatHistory(context) }
    val scope = rememberCoroutineScope()
    var messages by remember { mutableStateOf(history.load()) }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var brainReady by remember { mutableStateOf(false) }
    var voiceActive by remember { mutableStateOf(false) }
    var voiceStatus by remember { mutableStateOf("Текстовый режим готов.") }
    var chatStatus by remember { mutableStateOf("") }
    val voiceController = remember { NeuroChatVoiceController() }
    val chatListState = rememberLazyListState()
    val latestVoiceSessionChanged by rememberUpdatedState(onVoiceSessionChanged)
    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            if (BrainService.currentBrainRunning) true
            else BrainStateStore.load(context) != BrainStateStore.LoadResult.RECOVERY_REQUIRED
        }
        brainReady = loaded
        chatStatus = if (loaded) BrainStateStore.status(context)
            else "Память требует восстановления; чат не будет изменять сохранённые данные."
    }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) chatListState.animateScrollToItem(messages.lastIndex)
    }

    fun sendMessage(rawText: String) {
        val prompt = rawText.trim().take(1800)
        if (prompt.isBlank() || sending || (!brainReady && !CloudTeacher.isConfigured(context))) return
        val userLine = NeuroChatMessage(
            id = System.currentTimeMillis() * 1000L + messages.size,
            fromUser = true,
            text = prompt
        )
        messages = (messages + userLine).takeLast(120)
        history.save(messages)
        // Keep only a short rolling excerpt. The complete chat history stays on-device.
        val recentContext = messages.dropLast(1).takeLast(4).joinToString("\n") { line ->
            (if (line.fromUser) "Пользователь: " else "NeuroCore: ") + line.text.take(220)
        }.take(900)
        val conversationPrompt = buildString {
            if (recentContext.isNotBlank()) append("Краткий контекст последних реплик:\n")
                .append(recentContext).append("\n\n")
            append("Новое сообщение пользователя:\n").append(prompt)
        }
        input = ""
        sending = true
        chatStatus = "Отправляю сообщение облачному учителю…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    val generated = CloudTeacher.generate(
                        context,
                        conversationPrompt,
                        1400,
                        "Ты — собеседник NeuroCore. Отвечай естественно и по-русски, если пользователь не попросил другой язык. " +
                            "Отвечай обычным текстом, а не JSON и не NCIP-кодом. Не выдавай себя за импульсное ядро: ты облачный учитель, " +
                            "а NeuroCore остаётся локальным обучаемым мозгом. Не утверждай, что текст или звук уже выучен."
                    ).trim()
                    if (generated.isBlank()) throw IllegalStateException("Провайдер вернул пустой текст.")
                    Triple(generated, "Ответ получен от облачного учителя и сохранён в истории чата.", false)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    val local = runCatching {
                        NeuroCoreBridge.generateText(prompt, 1200).trim()
                    }.getOrDefault("")
                    if (local.isNotBlank()) {
                        Triple(local, "Облачный ответ не получен: ${error.message ?: "ошибка провайдера"}. Ответил локальный мозг.", false)
                    } else {
                        Triple(
                            "Не удалось получить ответ. ${error.message ?: "Облачный учитель и локальное ядро не вернули текст."}",
                            "Ошибка получения ответа. Сообщение сохранено; отправь его повторно после проверки подключения.",
                            false
                        )
                    }
                }
            }
            val assistantLine = NeuroChatMessage(
                id = System.currentTimeMillis() * 1000L + messages.size + 1,
                fromUser = false,
                text = result.first,
                source = result.second,
                question = prompt,
                learned = false
            )
            messages = (messages + assistantLine).takeLast(120)
            history.save(messages)
            sending = false
            chatStatus = result.second
            if (voiceActive) voiceController.speak(result.first) { transcript ->
                messages = messages.map { line ->
                    if (line.id == assistantLine.id) {
                        line.copy(source = line.source + "\nГолос распознан слуховым трактом: " + transcript)
                    } else line
                }
                history.save(messages)
                chatStatus = "Голос NeuroCore повторно обработан слуховым трактом и распознан в текст."
            }

            // Text typed by the user and text decoded by the native hearing path both
            // enter the same NCIP teach_pattern route. Raw PCM remains on the native
            // auditory path; teach_sound is never fabricated from a transcript.
            if (!result.second.startsWith("Ошибка получения ответа") && NeuroCoreBridge.isLoaded() && BrainService.currentBrainRunning) {
                scope.launch {
                    val ncipStatus = withContext(Dispatchers.IO) {
                        runCatching {
                            val rules = NculPackageManager.installedImpulseInstructions(context)
                                ?: return@runCatching "Текстовый ответ сохранён; правила NCIP в обучающей программе не найдены."
                            val label = ("dialogue:" + prompt).take(128)
                            val code = CloudTeacher.generateImpulseCode(
                                context, rules, "teach_pattern",
                                "Полный текстовый диалоговый образец. Сообщение пользователя: " + prompt.take(900) + "\nОтвет NeuroCore: " + result.first.take(900),
                                label
                            )
                            if (code.isBlank()) return@runCatching "Ответ сохранён, но учитель не создал NCIP-код для текстового сообщения."
                            val executed = NeuroCoreImpulseClient.execute(context, code)
                            if (executed.success) {
                                "Текстовая пара «сообщение и ответ» принята мозгом и сохранена (${executed.impulses} импульсов)."
                            } else {
                                "Ответ сохранён. NCIP-код не выполнен: ${executed.message}"
                            }
                        }.getOrElse { "Ответ сохранён. Не удалось подготовить NCIP-код: ${it.message ?: "ошибка"}" }
                    }
                    chatStatus = ncipStatus
                }
            }
        }
    }

    val latestVoiceMessage by rememberUpdatedState(newValue = { spoken: String -> sendMessage(spoken) })
    val latestVoiceStatus by rememberUpdatedState(newValue = { status: String -> voiceStatus = status })
    val latestPlaybackChanged by rememberUpdatedState(newValue = onVoicePlaybackChanged)
    SideEffect {
        voiceController.onRecognized = { latestVoiceMessage(it) }
        voiceController.onStatus = { latestVoiceStatus(it) }
        voiceController.onPlaybackChanged = { latestPlaybackChanged(it) }
    }
    DisposableEffect(voiceController) {
        onDispose {
            voiceController.close()
            latestVoiceSessionChanged(false)
        }
    }

    val microphonePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            latestVoiceSessionChanged(true)
            voiceActive = voiceController.start()
            if (!voiceActive) {
                latestVoiceSessionChanged(false)
                voiceStatus = "Голосовой ввод недоступен на устройстве."
            }
        } else {
            voiceActive = false
            voiceStatus = "Доступ к микрофону не предоставлен."
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Чат NeuroCore", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Голос поступает как необработанный PCM в собственный слуховой тракт NeuroCore. Распознанный мозгом текст отправляется облачному учителю для ответа; текстовые сообщения идут тем же путём. Ответ сохраняется в истории, а голос собирается самим NeuroCore из ранее выученных звуковых образцов. Vosk, системное распознавание речи и системный TTS не используются.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            "Характер: дружелюбный, любознательный и спокойный. NeuroCore честно говорит, если ещё не выучил ответ.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    if (voiceActive) {
                        voiceController.stop()
                        voiceActive = false
                        latestVoiceSessionChanged(false)
                    } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        latestVoiceSessionChanged(true)
                        voiceActive = voiceController.start()
                        if (!voiceActive) latestVoiceSessionChanged(false)
                    } else {
                        microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                Text(if (voiceActive) "Завершить голосовой разговор" else "Начать голосовой разговор")
            }
        }
        if (voiceActive) {
            Text("● Голосовой режим включён", color = Color(0xFF16A36A), style = MaterialTheme.typography.labelLarge)
        }
        Text(voiceStatus, style = MaterialTheme.typography.bodySmall)
        Card(Modifier.fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxWidth().heightIn(min = 190.dp, max = 430.dp).padding(10.dp),
                state = chatListState,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (messages.isEmpty()) {
                    item {
                        Text(
                            "Обучай NeuroCore примерами: он запоминает переходы от короткого контекста к следующему символу.",
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            textAlign = TextAlign.Center,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                items(messages, key = { it.id }) { message ->
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = if (message.fromUser) Alignment.End else Alignment.Start
                    ) {
                        Surface(
                            color = if (message.fromUser) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(Modifier.widthIn(max = 300.dp).padding(12.dp)) {
                                Text(if (message.fromUser) "Ты" else "NeuroCore", style = MaterialTheme.typography.labelMedium)
                                Text(message.text, style = MaterialTheme.typography.bodyLarge)
                                if (!message.fromUser && message.source.isNotBlank()) {
                                    Text(message.source, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (!message.fromUser && message.question.isNotBlank()) {
                            if (message.learned) {
                                Text("Ответ использован для обучения последовательности", style = MaterialTheme.typography.labelSmall)
                            } else {
                                TextButton(onClick = {
                                    scope.launch {
                                        val saved = withContext(Dispatchers.IO) {
                                            val learned = NeuroCoreBridge.teachTextSequence(message.question, message.text)
                                            val saved = learned > 0 && BrainStateStore.save(context)
                                            learned == message.text.codePointCount(0, message.text.length) && saved
                                        }
                                        messages = messages.map {
                                            if (it.id == message.id) it.copy(learned = saved,
                                                source = if (saved) "Последовательность символов выучена мозгом" else it.source) else it
                                        }
                                        history.save(messages)
                                        chatStatus = if (saved) "Импульсный мозг обучил последовательность символов и сохранил состояние."
                                            else "Не удалось закрепить ответ. Проверь, загружено ли состояние мозга."
                                    }
                                }) { Text("Обучить мозг продолжению этой фразы") }
                            }
                        }
                    }
                }
            }
        }
        if (sending) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            label = { Text("Напиши сообщение NeuroCore") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 1,
            maxLines = 4,
            enabled = !sending
        )
        Button(
            onClick = { sendMessage(input) },
            enabled = input.isNotBlank() && !sending && (brainReady || CloudTeacher.isConfigured(context)),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Отправить") }
        if (!brainReady) Text("Загружаю нейронную память…", style = MaterialTheme.typography.bodySmall)
        if (chatStatus.isNotBlank()) Text(chatStatus, style = MaterialTheme.typography.bodySmall)
    }
}
