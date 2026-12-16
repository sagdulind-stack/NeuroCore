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
    private val preferences = context.applicationContext.getSharedPreferences("neurocore_chat", Context.MODE_PRIVATE)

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

    fun speak(text: String) {
        if (!active || text.isBlank()) return
        playbackThread?.interrupt()
        playbackThread = Thread {
            val spokenText = text.take(60)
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
                // Give BrainService time to release the microphone before speaker playback.
                Thread.sleep(150L)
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
    var voiceHeardText by remember { mutableStateOf("") }
    var voiceHeardFromMic by remember { mutableStateOf(false) }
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
        if (prompt.isBlank() || sending || !brainReady) return
        val userLine = NeuroChatMessage(
            id = System.currentTimeMillis() * 1000L + messages.size,
            fromUser = true,
            text = prompt
        )
        messages = (messages + userLine).takeLast(120)
        history.save(messages)
        // Keep recent dialogue turns in the impulse input, not just the newest line.
        // The native encoder then forms its longer character context from this transcript.
        val conversationPrompt = messages.takeLast(8).joinToString("\n") { line ->
            (if (line.fromUser) "Пользователь: " else "NeuroCore: ") + line.text.takeLast(64)
        } + "\nNeuroCore:"
        input = ""
        sending = true
        chatStatus = "NeuroCore формирует ответ…"
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val generated = NeuroCoreBridge.generateText(conversationPrompt, 2000).trim()
                if (generated.isNotBlank()) {
                    Triple(generated, "Символьная генерация из импульсной памяти NeuroCore · можно дообучить", false)
                } else {
                    Triple("Пока не могу продолжить эту мысль: мне не хватает выученных связей. Объясни ответ — я обучусь продолжать его по символам.",
                        "Выходной фильтр: не найден достаточно сильный следующий символ", false)
                }
            }
            val assistantLine = NeuroChatMessage(
                id = System.currentTimeMillis() * 1000L + messages.size + 1,
                fromUser = false,
                text = result.first,
                source = result.second,
                question = conversationPrompt,
                learned = result.third
            )
            messages = (messages + assistantLine).takeLast(120)
            history.save(messages)
            sending = false
            chatStatus = result.second
            if (voiceActive) voiceController.speak(result.first)
        }
    }

    // Voice recognition is shown for user confirmation before it enters the chat.
    val latestVoiceMessage by rememberUpdatedState(newValue = { spoken: String ->
        voiceHeardText = spoken
        voiceHeardFromMic = true
    })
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
            "Голос поступает как необработанный PCM: собственный слуховой энкодер NeuroCore превращает его в импульсы, а мозг сопоставляет выученные звуковые фрагменты с письменными формами. Ответ генерируется тем же импульсным мозгом; голос собирается из ранее выученных акустических образцов. Vosk, системное распознавание речи и системный TTS не используются.",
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
        if (voiceActive || voiceHeardText.isNotBlank()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Что NeuroCore услышал", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (voiceHeardText.isBlank()) "Пока нет распознанного слова. Произнеси короткую фразу — результат появится здесь."
                        else "Проверь результат. Если слово распознано неверно, исправь его перед отправкой.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = voiceHeardText,
                        onValueChange = { voiceHeardText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Распознанное слово или фраза") },
                        minLines = 1,
                        maxLines = 3,
                        enabled = !sending
                    )
                    Button(
                        onClick = {
                            val confirmed = voiceHeardText.trim()
                            if (confirmed.isNotBlank()) {
                                val shouldTeachAudio = voiceHeardFromMic
                                voiceHeardText = ""
                                voiceHeardFromMic = false
                                scope.launch {
                                    if (shouldTeachAudio) {
                                        val learned = withContext(Dispatchers.IO) {
                                            val count = NeuroCoreBridge.teachRecentSegment(confirmed, confirmed)
                                            val saved = count > 0L && BrainStateStore.save(context)
                                            count > 0L && saved
                                        }
                                        voiceStatus = if (learned) {
                                            "Исправленный/подтверждённый текст закреплён за последним звуковым фрагментом."
                                        } else {
                                            "Текст отправлен, но звуковую связь пока не удалось сохранить. Продолжай обучение слуха."
                                        }
                                    }
                                    sendMessage(confirmed)
                                }
                            }
                        },
                        enabled = voiceHeardText.isNotBlank() && !sending && brainReady,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Передать в чат NeuroCore") }
                }
            }
        }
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
            enabled = input.isNotBlank() && !sending && brainReady,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Отправить") }
        if (!brainReady) Text("Загружаю нейронную память…", style = MaterialTheme.typography.bodySmall)
        if (chatStatus.isNotBlank()) Text(chatStatus, style = MaterialTheme.typography.bodySmall)
    }
}
