package org.neurocore.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
import org.json.JSONObject
import java.io.File
import java.util.Locale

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
 * Android speech adapter for the chat UI.
 * Speech recognition prefers offline operation; actual offline availability depends
 * on the speech service and language pack installed on the device.
 */
private class NeuroChatVoiceController(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val recognizer: SpeechRecognizer? = runCatching {
        if (SpeechRecognizer.isRecognitionAvailable(appContext))
            SpeechRecognizer.createSpeechRecognizer(appContext)
        else null
    }.getOrNull()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var active = false

    var onRecognized: ((String) -> Unit)? = null
    var onStatus: ((String) -> Unit)? = null

    init {
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                onStatus?.invoke("Слушаю тебя…")
            }
            override fun onBeginningOfSpeech() { onStatus?.invoke("Речь обнаружена…") }
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { onStatus?.invoke("Распознаю сказанное…") }
            override fun onError(error: Int) {
                if (!active) return
                onStatus?.invoke(
                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нет разрешения на микрофон."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Служба распознавания недоступна. Повторяю попытку…"
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Не расслышал. Скажи ещё раз…"
                        else -> "Ошибка распознавания ($error). Повторяю попытку…"
                    }
                )
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    active = false
                    return
                }
                mainHandler.postDelayed({ startListening() }, 900)
            }
            override fun onResults(results: Bundle?) {
                if (!active) return
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (text.isNotBlank()) onRecognized?.invoke(text)
                else mainHandler.postDelayed({ startListening() }, 400)
            }
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        tts = TextToSpeech(appContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                val languageResult = tts?.setLanguage(Locale("ru", "RU"))
                if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                    languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.getDefault())
                }
                onStatus?.invoke("Голосовой ответ готов.")
            } else {
                onStatus?.invoke("Системный синтез речи недоступен.")
            }
        }.also { engine ->
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    mainHandler.postDelayed({ startListening() }, 450)
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.postDelayed({ startListening() }, 450)
                }
            })
        }
    }

    fun start(): Boolean {
        if (recognizer == null) {
            onStatus?.invoke("На устройстве нет доступной службы распознавания речи.")
            return false
        }
        active = true
        startListening()
        return true
    }

    fun stop() {
        active = false
        runCatching { recognizer?.cancel() }
        runCatching { tts?.stop() }
        onStatus?.invoke("Голосовой разговор выключен.")
    }

    fun speak(text: String) {
        if (!active) return
        if (!ttsReady || text.isBlank()) {
            onStatus?.invoke("Не удалось озвучить ответ. Возвращаюсь к прослушиванию.")
            mainHandler.postDelayed({ startListening() }, 500)
            return
        }
        onStatus?.invoke("NeuroCore отвечает голосом…")
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "neurocore-chat-reply")
    }

    private fun startListening() {
        if (!active || recognizer == null) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching {
            recognizer.startListening(intent)
        }.onFailure {
            onStatus?.invoke("Не удалось включить распознавание речи: ${it.message ?: "ошибка"}")
        }
    }

    fun close() {
        active = false
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
    }
}

@Composable
fun NeuroChatScreen(
    onVoiceSessionChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val history = remember { NeuroChatHistory(context) }
    val brainStateFile = remember { File(context.filesDir, "neurocore_brain/brain_state.bin").apply { parentFile?.mkdirs() } }
    val scope = rememberCoroutineScope()
    var messages by remember { mutableStateOf(history.load()) }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var brainReady by remember { mutableStateOf(false) }
    var voiceActive by remember { mutableStateOf(false) }
    var voiceStatus by remember { mutableStateOf("Текстовый режим готов.") }
    var chatStatus by remember { mutableStateOf("") }
    val voiceController = remember { NeuroChatVoiceController(context) }
    val chatListState = rememberLazyListState()
    val latestVoiceSessionChanged by rememberUpdatedState(onVoiceSessionChanged)
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            if (brainStateFile.exists() && NeuroCoreBridge.validateState(brainStateFile.absolutePath)) {
                NeuroCoreBridge.loadState(brainStateFile.absolutePath)
            }
        }
        brainReady = true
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

    val latestVoiceMessage by rememberUpdatedState(newValue = { spoken: String -> sendMessage(spoken) })
    val latestVoiceStatus by rememberUpdatedState(newValue = { status: String -> voiceStatus = status })
    SideEffect {
        voiceController.onRecognized = { latestVoiceMessage(it) }
        voiceController.onStatus = { latestVoiceStatus(it) }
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
            "Входные данные возбуждают импульсный мозг. Обученные выходные нейроны тоже срабатывают импульсами, а декодировщик определяет победивший символ и собирает UTF-8 текст. Отдельная языковая модель для ответа не используется.",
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
                                        val statePath = brainStateFile.absolutePath
                                        val saved = withContext(Dispatchers.IO) {
                                            NeuroCoreBridge.teachTextSequence(message.question, message.text, statePath) > 0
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
        Text(
            "Голосовой ввод использует службу распознавания Android с предпочтением офлайн-режима; наличие полностью автономного распознавания зависит от установленного языкового пакета. Озвучивание ответа выполняет системный синтез речи Android.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
