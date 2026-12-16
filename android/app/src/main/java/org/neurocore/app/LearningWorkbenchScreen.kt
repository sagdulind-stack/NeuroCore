package org.neurocore.app

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import org.neurocore.app.service.BrainService
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Properties
import java.util.UUID
import org.json.JSONObject
import kotlin.math.max

data class StudyCard(
    val id: String = UUID.randomUUID().toString(),
    val subject: String,
    val question: String,
    val answer: String,
    val attempts: Int = 0,
    val correct: Int = 0,
    val teacherMastered: Boolean = false,
    val teacherAttempts: Int = 0
) {
    val mastered: Boolean get() = attempts >= 3 && correct.toFloat() / max(1, attempts) >= 0.8f
}

/** User-authored curriculum only: no preloaded textbook facts are presented as learned knowledge. */
class StudyStore(context: Context) {
    private val file = File(context.filesDir, "study_workbench/cards.properties")
    @Synchronized fun load(): List<StudyCard> = runCatching {
        val p = Properties().apply { file.inputStream().use(::load) }
        val count = (p.getProperty("count") ?: "0").toInt().coerceIn(0, 5000)
        (0 until count).mapNotNull { i ->
            val q = p.getProperty("$i.question") ?: return@mapNotNull null
            val a = p.getProperty("$i.answer") ?: return@mapNotNull null
            StudyCard(
                id = p.getProperty("$i.id") ?: UUID.randomUUID().toString(),
                subject = p.getProperty("$i.subject") ?: "Без предмета",
                question = q, answer = a,
                attempts = (p.getProperty("$i.attempts") ?: "0").toInt().coerceAtLeast(0),
                correct = (p.getProperty("$i.correct") ?: "0").toInt().coerceAtLeast(0),
                teacherMastered = p.getProperty("$i.teacherMastered")?.toBooleanStrictOrNull() ?: false,
                teacherAttempts = (p.getProperty("$i.teacherAttempts") ?: "0").toInt().coerceAtLeast(0)
            )
        }
    }.getOrDefault(emptyList())
    @Synchronized fun save(cards: List<StudyCard>) {
        require(cards.size <= 5000) { "Достигнут предел карточек обучения." }
        file.parentFile?.mkdirs()
        val p = Properties().apply {
            setProperty("count", cards.size.toString())
            cards.forEachIndexed { i, c ->
                setProperty("$i.id", c.id); setProperty("$i.subject", c.subject)
                setProperty("$i.question", c.question); setProperty("$i.answer", c.answer)
                setProperty("$i.attempts", c.attempts.toString()); setProperty("$i.correct", c.correct.toString())
                setProperty("$i.teacherMastered", c.teacherMastered.toString())
                setProperty("$i.teacherAttempts", c.teacherAttempts.toString())
            }
        }
        val tmp = File(file.parentFile, "cards.tmp")
        tmp.outputStream().use { p.store(it, "NeuroCore user-authored study material"); it.fd.sync() }
        try {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

@Composable
fun LearningWorkbenchScreen() {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val store = remember { StudyStore(appContext) }
    val teacherManager = remember { OfflineTeacherModelManager.get(appContext) }
    val teacherState by teacherManager.state.collectAsState()
    var brainReady by remember { mutableStateOf(false) }
    var brainStatus by remember { mutableStateOf("Запускаю основной импульсный мозг…") }
    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            if (!NeuroCoreBridge.isLoaded()) return@withContext false
            if (!BrainService.currentBrainRunning) {
                val started = runCatching {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, BrainService::class.java).setAction(BrainService.START_BRAIN)
                    )
                }.isSuccess
                if (!started) return@withContext false
                var waitCount = 0
                while (!BrainService.currentBrainRunning && waitCount < 100) {
                    Thread.sleep(100)
                    waitCount++
                }
            }
            BrainService.currentBrainRunning
        }
        brainReady = loaded
        brainStatus = if (loaded) "Основной импульсный мозг запущен и подключён к общей памяти."
            else "Основной NeuroCore не запустился. Обучение недоступно; проверь запуск мозга и состояние его памяти."
        teacherManager.refresh()
    }
    val cards = remember { mutableStateListOf<StudyCard>().apply { addAll(store.load()) } }
    val availableSubjects = listOf("Математика", "Русский язык", "Литература", "Английский язык", "История", "Обществознание", "География", "Биология", "Физика", "Химия", "Информатика", "Тело и мир", "Искусство и изображения")
    var selectedSubjects by remember { mutableStateOf(setOf("Математика")) }
    var customSubject by remember { mutableStateOf("") }
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    var currentId by remember { mutableStateOf<String?>(null) }
    var lastStudiedSubject by remember { mutableStateOf("") }
    var userAnswer by remember { mutableStateOf("") }
    var modelPrompt by remember { mutableStateOf("") }
    var modelResponse by remember { mutableStateOf("") }
    var chatPrompt by remember { mutableStateOf("") }
    var generatedResponse by remember { mutableStateOf("") }
    var modelStatus by remember { mutableStateOf("Модель начинает без словаря и учится только на твоих примерах.") }
    var modelTraining by remember { mutableStateOf(false) }
    var bodySkillType by remember { mutableStateOf("Ходьба и движения") }
    var bodySkillPrompt by remember { mutableStateOf("") }
    var bodySkillResponse by remember { mutableStateOf("") }
    var bodySkillStatus by remember { mutableStateOf("Здесь можно обучать действиям и примерам общения.") }
    var bodySkillTraining by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Добавь собственные материалы: вопрос и правильный ответ. NeuroCore не получает готовый школьный словарь.") }
    var teacherBusy by remember { mutableStateOf(false) }
    var teacherStatus by remember { mutableStateOf("") }
    var teacherProgress by remember { mutableStateOf("") }
    var teacherStopRequested by remember { mutableStateOf(false) }
    val resourceGovernor = remember { ResourceGovernor(appContext) }
    val current = cards.firstOrNull { it.id == currentId }
    LaunchedEffect(teacherState.trainingActive) {
        teacherBusy = teacherState.trainingActive
        if (!teacherState.trainingActive) {
            val refreshedCards = withContext(Dispatchers.IO) { store.load() }
            cards.clear()
            cards.addAll(refreshedCards)
        }
    }

    fun persist() { store.save(cards.toList()) }

    suspend fun teachSequence(prompt: String, response: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!NeuroCoreBridge.isLoaded() || !BrainService.currentBrainRunning) return@withContext false
            val trained = NeuroCoreBridge.teachTextSequence(prompt, response) > 0
            trained && BrainStateStore.save(appContext)
        }

    suspend fun runTeacherCycle(card: StudyCard): Boolean {
        val startingIndex = cards.indexOfFirst { it.id == card.id }
        if (startingIndex >= 0) {
            cards[startingIndex] = cards[startingIndex].copy(teacherMastered = false)
            persist()
        }
        var attempt = card.teacherAttempts
        while (!teacherStopRequested && !teacherManager.trainingStopRequested) {
            if (!NeuroCoreBridge.isLoaded() || !BrainService.currentBrainRunning) {
                teacherProgress = "Основной NeuroCore остановился. Карточка не засчитана; запусти основной мозг и повтори."
                teacherStopRequested = true
                return false
            }
            if (!teacherManager.state.value.ready) {
                teacherProgress = "Офлайн-учитель Qwen не готов. Карточка не засчитана."
                teacherStopRequested = true
                return false
            }
            val snapshot = withContext(Dispatchers.IO) { resourceGovernor.snapshot() }
            if (!resourceGovernor.mayContinueLoadedTeacher(snapshot)) {
                teacherProgress = "Обучение «" + card.subject + "» приостановлено: телефон бережёт память, заряд и температуру. Продолжение автоматически через 15 секунд."
                delay(15_000)
                continue
            }
            if (!teachSequence(card.question, card.answer)) {
                teacherProgress = "Не удалось записать карточку в общий мозг. Она не засчитана; повторная попытка через 15 секунд."
                delay(15_000)
                continue
            }
            attempt++
            val updatedIndex = cards.indexOfFirst { it.id == card.id }
            if (updatedIndex >= 0) {
                cards[updatedIndex] = cards[updatedIndex].copy(teacherAttempts = attempt)
                persist()
            }
            teacherProgress = "Карточка «" + card.subject + "»: попытка " + attempt + " — NeuroCore отвечает самостоятельно…"
            val studentAnswer = withContext(Dispatchers.IO) {
                NeuroCoreBridge.generateText(card.question, 240).trim()
            }
            teacherProgress = "Карточка «" + card.subject + "»: Qwen проверяет ответ…"
            val evaluation = teacherManager.evaluateStudentAnswer(card.question, card.answer, studentAnswer)
            if (evaluation.runtimeError || !teacherManager.state.value.ready) {
                teacherProgress = evaluation.explanation.ifBlank { "Qwen перестал отвечать. Обучение остановлено, карточка не засчитана." }
                teacherStopRequested = true
                return false
            }
            var passed = studentAnswer.isNotBlank() && evaluation.correct
            var explanation = evaluation.explanation
            var corrected = evaluation.improvedAnswer.ifBlank { card.answer }

            if (passed && evaluation.followUpQuestion.isNotBlank() && evaluation.followUpAnswer.isNotBlank()) {
                // Do NOT teach the follow-up answer before asking it: that would leak the answer.
                teacherProgress = "Qwen проверяет понимание новым вопросом, без подсказки…"
                val followUpResponse = withContext(Dispatchers.IO) {
                    NeuroCoreBridge.generateText(evaluation.followUpQuestion, 200).trim()
                }
                val followUpCheck = teacherManager.evaluateStudentAnswer(
                    evaluation.followUpQuestion, evaluation.followUpAnswer, followUpResponse
                )
                if (followUpCheck.runtimeError || !teacherManager.state.value.ready) {
                    teacherProgress = followUpCheck.explanation.ifBlank { "Qwen перестал отвечать при дополнительной проверке." }
                    teacherStopRequested = true
                    return false
                }
                passed = followUpResponse.isNotBlank() && followUpCheck.correct
                if (!passed) {
                    explanation = followUpCheck.explanation
                    corrected = followUpCheck.improvedAnswer.ifBlank { evaluation.followUpAnswer }
                    teachSequence(
                        evaluation.followUpQuestion + "\nОбъяснение учителя: " +
                            explanation.ifBlank { "Разберём эту тему ещё раз на примере." },
                        corrected
                    )
                    teachSequence(evaluation.followUpQuestion, evaluation.followUpAnswer)
                }
            } else if (passed) {
                passed = false
                explanation = "Нужен новый проверочный вопрос, чтобы убедиться в понимании, а не в запоминании фразы."
            }

            if (passed) {
                val index = cards.indexOfFirst { it.id == card.id }
                if (index >= 0) {
                    cards[index] = cards[index].copy(teacherMastered = true, teacherAttempts = attempt)
                    persist()
                }
                teacherProgress = "Карточка «" + card.subject + "» выучена: NeuroCore самостоятельно ответил и прошёл дополнительную проверку."
                return true
            }

            teacherProgress = "Карточка «" + card.subject + "»: Qwen объясняет ошибку после попытки " + attempt + " и обучает снова…"
            val teachingExplanation = explanation.ifBlank { "Разберём проще. Правильный ответ: " + card.answer }
            val reinforced = teachSequence(
                card.question + "\nОбъяснение учителя: " + teachingExplanation,
                corrected
            )
            val directReinforcement = teachSequence(card.question, card.answer)
            if (!reinforced || !directReinforcement) {
                teacherProgress = "Не удалось записать материал в общую память. Карточка не засчитана; повторная попытка через 15 секунд."
                delay(15_000)
                continue
            }
        }
        teacherProgress = "Обучение остановлено пользователем. Карточка осталась невыученной и не засчитана."
        return false
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Самостоятельное обучение", style = MaterialTheme.typography.headlineSmall)
        if (teacherState.installed) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Офлайн-учитель Qwen3 1.7B", style = MaterialTheme.typography.titleMedium)
                    Text("Файл модели скачан и проверен. Размер около 1,28 ГБ.")
                    LinearProgressIndicator(progress = 1f, modifier = Modifier.fillMaxWidth())
                    Text("100% · загрузка завершена")
                    Button(
                        enabled = !teacherState.loading && !teacherState.trainingActive,
                        onClick = {
                            teacherManager.launchPersistentTraining {
                                val ready = teacherManager.loadTeacher()
                                teacherStatus = if (ready) "Qwen3 1.7B запущен офлайн." else "Не удалось запустить Qwen. Проверь свободную память."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (teacherState.loading) "Запуск Qwen…" else "Запустить офлайн-учителя") }
                    if (teacherState.ready) {
                        Button(
                            enabled = brainReady && !teacherBusy && !teacherState.trainingActive && selectedSubjects.isNotEmpty(),
                            onClick = {
                                teacherBusy = true
                                val started = teacherManager.launchPersistentTraining {
                                    teacherBusy = true
                                    try {
                                    val subjects = selectedSubjects.toList() + customSubject.split(",").map { it.trim() }.filter { it.isNotBlank() }
                                    val raw = teacherManager.generateLesson(subjects)
                                    val count = runCatching {
                                        val first = raw.indexOf('{')
                                        val last = raw.lastIndexOf('}')
                                        require(first >= 0 && last > first) { "Учитель не вернул JSON." }
                                        val lessons = JSONObject(raw.substring(first, last + 1)).getJSONArray("lessons")
                                        var added = 0
                                        val createdCards = mutableListOf<StudyCard>()
                                        for (i in 0 until lessons.length()) {
                                            val item = lessons.optJSONObject(i) ?: continue
                                            val q = item.optString("question").trim()
                                            val a = item.optString("answer").trim()
                                            val subject = item.optString("subject").ifBlank { subjects.firstOrNull() ?: "Без предмета" }
                                            if (q.isNotBlank() && a.isNotBlank() && cards.size < 5000) {
                                                val card = StudyCard(subject = subject, question = q, answer = a)
                                                cards.add(card)
                                                createdCards.add(card)
                                                added++
                                            }
                                        }
                                        require(added > 0) { "В ответе нет карточек." }
                                        persist()
                                        var passed = 0
                                        createdCards.forEachIndexed { index, card ->
                                            if (teacherStopRequested || teacherManager.trainingStopRequested) return@forEachIndexed
                                            teacherProgress = "Qwen обучает по новым карточкам: " + (index + 1) + "/" + createdCards.size
                                            if (runTeacherCycle(card)) passed++
                                        }
                                        teacherStatus = "Qwen создал $added карточек. NeuroCore самостоятельно прошёл проверку на " + passed + " карточках; остальные не засчитаны. " + teacherProgress
                                        added
                                    }.getOrElse { error ->
                                        teacherStatus = "Ошибка подготовки урока: " + error.message
                                        0
                                    }
                                    // Detailed result is set by the teacher cycle above; do not overwrite it here.
                                    } catch (error: Exception) {
                                        teacherStatus = "Подготовка/обучение остановлено: " + (error.message ?: error.javaClass.simpleName)
                                    } finally {
                                        teacherBusy = false
                                        teacherStopRequested = false
                                    }
                                }
                                if (!started) { teacherBusy = teacherState.trainingActive; teacherStatus = "Другая задача Qwen уже выполняется." }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (teacherBusy) "Qwen готовит урок…" else "Обучить NeuroCore выбранным предметам") }
                        OutlinedButton(
                            enabled = !teacherBusy && !teacherState.trainingActive,
                            onClick = { teacherManager.unloadTeacher(); teacherStatus = "Учитель выгружен из оперативной памяти." },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Выгрузить учителя из памяти") }
                    }
                    Text(teacherStatus, style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Офлайн-учитель Qwen3 1.7B", style = MaterialTheme.typography.titleMedium)
                    Text("Одна основная модель · GGUF · Q4_K_M · загрузка примерно 1,28 ГБ.")
                    Button(
                        enabled = !teacherState.downloading,
                        onClick = { teacherManager.startDownload() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (teacherState.downloading) "Загрузка модели…" else "Скачать офлайн-учителя") }
                    if (teacherState.downloading) {
                        LinearProgressIndicator(
                            progress = teacherState.progress,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("${(teacherState.progress * 100).toInt()}% загружено · осталось ${(100 - teacherState.progress * 100).toInt()}% · ${teacherState.receivedMb} / ${teacherState.totalMb} МБ")
                    }
                    if (teacherState.message.isNotBlank()) {
                        Text(teacherState.message, style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Скачивание можно продолжить после повторного открытия раздела. Модель хранится в приватной памяти приложения.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (teacherState.trainingActive) Text("Фоновое обучение продолжается. Можно перейти в другие разделы; вернись сюда, чтобы увидеть обновлённый результат.")
        Text("Карточек: ${cards.size} · освоено пользователем: ${cards.count { it.mastered }} · выучено NeuroCore: ${cards.count { it.teacherMastered }}")

        val subjectProgress = cards.groupBy { it.subject }.toSortedMap()
        if (subjectProgress.isNotEmpty()) {
            Divider()
            Text("Прогресс обучения по предметам", style = MaterialTheme.typography.titleMedium)
            Text(
                "Полоса показывает долю карточек этого предмета, которые NeuroCore прошёл и подтвердил в проверке Qwen. Это прогресс по уже добавленным материалам, а не процент всего предмета.",
                style = MaterialTheme.typography.bodySmall
            )
            subjectProgress.forEach { (subject, subjectCards) ->
                val total = subjectCards.size
                val completed = subjectCards.count { it.teacherMastered }
                val progress = if (total == 0) 0f else completed.toFloat() / total.toFloat()
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(subject, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${(progress * 100).toInt()}% · $completed из $total",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    LinearProgressIndicator(
                        progress = progress,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
        Text(BrainService.currentBrainError.ifBlank { brainStatus }, style = MaterialTheme.typography.bodySmall)
        if (teacherState.ready) {
            Button(
                enabled = teacherState.trainingActive || (brainReady && cards.isNotEmpty()),
                onClick = {
                    if (teacherBusy || teacherState.trainingActive) {
                        teacherStopRequested = true
                        teacherManager.requestTrainingStop()
                        teacherProgress = "Запрошена остановка. Карточка останется незасчитанной, если проверка не завершена."
                    } else {
                    teacherStopRequested = false
                    teacherBusy = true
                    val started = teacherManager.launchPersistentTraining {
                        teacherBusy = true
                        var passed = 0
                        var failed = 0
                        try {
                            val snapshot = cards.filter { !it.teacherMastered }
                            if (snapshot.isEmpty()) {
                                teacherStatus = "Все карточки уже освоены NeuroCore. Новое обучение не требуется."
                            } else {
                                snapshot.forEachIndexed { index, card ->
                                    if (teacherStopRequested || teacherManager.trainingStopRequested) return@forEachIndexed
                                    if (!teacherManager.state.value.ready) {
                                        teacherStopRequested = true
                                        teacherProgress = "Qwen больше не отвечает. Остановил очередь; незавершённые карточки не засчитаны."
                                        return@forEachIndexed
                                    }
                                    teacherProgress = "Qwen обучает по карточкам: " + (index + 1) + "/" + snapshot.size
                                    if (runTeacherCycle(card)) passed++ else failed++
                                }
                                persist()
                                teacherStatus = "Выучено самим NeuroCore: " + cards.count { it.teacherMastered } +
                                    " из " + cards.size + ". Осталось в очереди: " + cards.count { !it.teacherMastered } +
                                    ". Ошибочные карточки не засчитываются. Подтверждено в этом запуске: " + passed +
                                    "; не завершено: " + failed + "."
                            }
                        } catch (error: Exception) {
                            teacherStatus = "Обучение аварийно остановлено: " + (error.message ?: error.javaClass.simpleName) +
                                ". Карточки не засчитаны без проверки."
                        } finally {
                            if (!teacherStopRequested) teacherProgress = ""
                            teacherBusy = false
                            teacherStopRequested = false
                        }
                    }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (teacherBusy || teacherState.trainingActive) "Остановить обучение" else "Обучить всеми карточками") }
            if (teacherProgress.isNotBlank()) Text(teacherProgress, style = MaterialTheme.typography.bodySmall)
        }
        Text("Выбери несколько предметов для параллельного обучения:")
        availableSubjects.chunked(3).forEach { group ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                group.forEach { name ->
                    FilterChip(selected = name in selectedSubjects, onClick = {
                        selectedSubjects = if (name in selectedSubjects) selectedSubjects - name else selectedSubjects + name
                    }, label = { Text(name, maxLines = 1) })
                }
            }
        }
        OutlinedTextField(customSubject, { customSubject = it }, label = { Text("Другой предмет (необязательно)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(question, { question = it }, label = { Text("Вопрос / задание") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(answer, { answer = it }, label = { Text("Правильный ответ / объяснение") }, modifier = Modifier.fillMaxWidth())
        Button(
            enabled = brainReady && !modelTraining,
            onClick = {
                val subjects = (selectedSubjects + customSubject.split(",").map { it.trim() }.filter { it.isNotBlank() }).distinct()
                val q = question.trim()
                val a = answer.trim()
                if (q.isNotBlank() && a.isNotBlank() && subjects.isNotEmpty()) {
                    modelTraining = true
                    scope.launch {
                        val learned = teachSequence(q, a)
                        if (learned) {
                            subjects.forEach { name ->
                                if (cards.size < 5000) cards.add(StudyCard(subject = name, question = q, answer = a))
                            }
                            question = ""; answer = ""; persist()
                            status = "Материал преобразован в импульсы и передан общему мозгу по предметам: " + subjects.joinToString()
                        } else {
                            status = "Мозг не принял материал. Проверь, что нативное ядро загружено и лимит памяти не достигнут."
                        }
                        modelTraining = false
                    }
                } else status = "Выбери хотя бы один предмет и заполни вопрос с правильным ответом."
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (modelTraining) "Передача импульсов…" else "Обучить мозг и добавить материал") }
        Divider()
        Text("Обучение импульсного мозга", style = MaterialTheme.typography.titleMedium)
        Text("Школьных материалов: ${cards.size} · мозг: " + if (brainReady) "подключён" else "загружается")
        Text("Каждый урок кодируется в импульсы и обучает тот же мозг, который отвечает в чате.")
        OutlinedTextField(value = modelPrompt, onValueChange = { modelPrompt = it }, label = { Text("Фраза / вопрос для обучения") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = modelResponse, onValueChange = { modelResponse = it }, label = { Text("Как NeuroCore должен ответить") }, modifier = Modifier.fillMaxWidth())
        Button(enabled = brainReady && !modelTraining && modelPrompt.isNotBlank() && modelResponse.isNotBlank(), onClick = {
            modelTraining = true
            val promptSnapshot = modelPrompt
            val responseSnapshot = modelResponse
            scope.launch {
                val ok = teachSequence(promptSnapshot, responseSnapshot)
                modelStatus = if (ok) "Пример изучен и сохранён локально." else "Не удалось сохранить последовательность: проверь загрузку нативного ядра и лимит памяти."
                if (ok) { modelPrompt = ""; modelResponse = "" }
                modelTraining = false
            }
        }, modifier = Modifier.fillMaxWidth()) { Text(if (modelTraining) "Обучение…" else "Обучить импульсный мозг на примере") }
        OutlinedTextField(value = chatPrompt, onValueChange = { chatPrompt = it }, label = { Text("Проверить NeuroCore: введи фразу") }, modifier = Modifier.fillMaxWidth())
        Button(enabled = brainReady && chatPrompt.isNotBlank(), onClick = { generatedResponse = NeuroCoreBridge.generateText(chatPrompt, 160).ifBlank { "Пока не хватает выученных импульсных связей. Сначала обучи меня этому в школе." } }, modifier = Modifier.fillMaxWidth()) { Text("Проверить генерацию импульсного мозга") }
        if (generatedResponse.isNotBlank()) Text("Ответ импульсного мозга: $generatedResponse")
        Text(modelStatus, style = MaterialTheme.typography.bodySmall)
        Text("Школа передаёт вопрос и правильный ответ в общий импульсный мозг. Символы кодируются в импульсные сигналы; мозг обучает переходы и сохраняет их в общей памяти. Это ранний механизм последовательного обучения, а не готовая система человеческого понимания.", style = MaterialTheme.typography.bodySmall)
        Text("Чтобы научить тело действовать: введи вопрос «План действий NeuroCore в мире», а в ответ — последовательность команд через точку с запятой, например: «иди вправо; создай куб; иди влево; создай дерево». Вкладка «Тело» будет выполнять только распознанные команды.", style = MaterialTheme.typography.bodySmall)
        Divider()
        Text("Практика: тело, мир и общение", style = MaterialTheme.typography.titleMedium)
        Text("Выбери навык и дай NeuroCore пример. Знания сохраняются в локальной языковой модели и могут использоваться в сцене.", style = MaterialTheme.typography.bodySmall)
        listOf("Ходьба и движения", "Создание предметов", "Общение").chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { skill ->
                    FilterChip(selected = bodySkillType == skill, onClick = { bodySkillType = skill }, label = { Text(skill) })
                }
            }
        }
        OutlinedTextField(
            value = bodySkillPrompt,
            onValueChange = { bodySkillPrompt = it },
            label = { Text(if (bodySkillType == "Общение") "Фраза, которую NeuroCore должен понять" else "Название ситуации (необязательно)") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = bodySkillResponse,
            onValueChange = { bodySkillResponse = it },
            label = { Text(if (bodySkillType == "Общение") "Ответ NeuroCore" else "Последовательность действий через ;") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            enabled = !bodySkillTraining && bodySkillResponse.isNotBlank() &&
                (bodySkillType != "Общение" || bodySkillPrompt.isNotBlank()),
            onClick = {
                bodySkillTraining = true
                val q = if (bodySkillType == "Общение") bodySkillPrompt.trim() else "План действий NeuroCore в мире"
                val a = bodySkillResponse.trim()
                scope.launch {
                    val ok = teachSequence(q, a)
                    bodySkillStatus = when {
                        ok && bodySkillType == "Общение" -> "Пример общения изучен и сохранён."
                        ok -> "План действий сохранён. Запусти NeuroCore во вкладке «Тело», чтобы он выполнял изученную последовательность."
                        else -> "Не удалось сохранить навык: проверь ресурсные ограничения устройства."
                    }
                    if (ok) { bodySkillPrompt = ""; bodySkillResponse = "" }
                    bodySkillTraining = false
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (bodySkillTraining) "Обучение…" else "Обучить выбранному навыку") }
        Text(bodySkillStatus, style = MaterialTheme.typography.bodySmall)
        Text("Команды мира: «иди вправо», «иди влево», «создай куб», «создай шар», «создай дерево», «создай рисунок». Общение обучается отдельными парами «фраза → ответ».", style = MaterialTheme.typography.bodySmall)
        Text("Рисование: добавляй видео процесса и целевые изображения во вкладке «Рисование». Сейчас тренер обучает визуальные прототипы по кадрам, но ещё не создаёт произвольные новые картинки. Генератор изображений и видеогенерация — отдельные будущие нейросетевые модули.", style = MaterialTheme.typography.bodySmall)
        Divider()
        Text("Проверка знаний", style = MaterialTheme.typography.titleMedium)
        Button(onClick = {
            val next = cards.firstOrNull { !it.mastered && it.subject != lastStudiedSubject }
                ?: cards.firstOrNull { !it.mastered }
            currentId = next?.id; userAnswer = ""
            status = if (next == null) "Все карточки прошли критерий освоения. Добавь новые задания для дальнейшего обучения."
                else "Ответь самостоятельно. Следующее задание будет взято по возможности из другого предмета."
        }, enabled = cards.any { !it.mastered }, modifier = Modifier.fillMaxWidth()) { Text("Начать параллельную проверку предметов") }
        if (current != null) {
            Text("${current.subject}: ${current.question}", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = userAnswer,
                onValueChange = { userAnswer = it },
                label = { Text("Твой ответ") },
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                enabled = userAnswer.isNotBlank(),
                onClick = {
                    fun normalize(value: String) = value.trim().lowercase()
                        .replace(Regex("\\s+"), " ")
                        .replace(Regex("[.!?,;:]+$"), "")
                    val isCorrect = normalize(userAnswer) == normalize(current.answer)
                    val i = cards.indexOfFirst { it.id == current.id }
                    if (i >= 0) cards[i] = current.copy(
                        attempts = current.attempts + 1,
                        correct = current.correct + if (isCorrect) 1 else 0
                    )
                    persist()
                    lastStudiedSubject = current.subject
                    status = if (isCorrect) "Ответ совпал с эталоном. Проверка засчитана."
                        else "Ответ не совпал с эталоном. Правильный ответ: ${current.answer}"
                    currentId = null
                    userAnswer = ""
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Проверить ответ") }
        }
        Text(status, style = MaterialTheme.typography.bodySmall)
        Text("Освоение не засчитывается по таймеру: нужно минимум три проверки и точность не ниже 80%. Это учебный тренажёр пользовательских материалов, а не встроенная школьная база знаний.", style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.heightIn(max = 220.dp)) {
            items(cards, key = { it.id }) { card ->
                ListItem(
                    headlineContent = { Text(card.subject + " · " + card.question, maxLines = 1) },
                    supportingContent = { Text("Проверок: ${card.attempts} · верно: ${card.correct} · " + if (card.mastered) "освоено" else "в обучении") }
                )
            }
        }
    }
}
