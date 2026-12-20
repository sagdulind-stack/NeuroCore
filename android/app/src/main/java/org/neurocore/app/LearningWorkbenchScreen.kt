package org.neurocore.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.BitmapFactory
import android.widget.ImageView
import android.widget.VideoView
import android.widget.MediaController
import androidx.core.content.ContextCompat
import org.neurocore.app.service.BrainService
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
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
    val teacherAttempts: Int = 0,
    val unitId: String = "",
    val topic: String = "",
    val lesson: String = ""
) {
    val mastered: Boolean get() = attempts >= 3 && correct.toFloat() / max(1, attempts) >= 0.8f
}

/** User-authored curriculum only: no preloaded textbook facts are presented as learned knowledge. */
class StudyStore(context: Context) {
    private val file = File(ModelProfileStore.storageRoot(context), "study_workbench/cards.properties")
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
                teacherAttempts = (p.getProperty("$i.teacherAttempts") ?: "0").toInt().coerceAtLeast(0),
                unitId = p.getProperty("$i.unitId") ?: "",
                topic = p.getProperty("$i.topic") ?: "",
                lesson = p.getProperty("$i.lesson") ?: ""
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
                setProperty("$i.unitId", c.unitId)
                setProperty("$i.topic", c.topic)
                setProperty("$i.lesson", c.lesson)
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
    val coursePlanStore = remember { CoursePlanStore(appContext) }
    var courseUnits by remember { mutableStateOf(coursePlanStore.load()) }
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
    val nculCatalog = remember { NculPackageManager.installedCatalog(appContext) }
    val nculProfiles = remember { NculPackageManager.installedLearningProfiles(appContext) }
    val nculVersion = remember { NculPackageManager.installedVersion(appContext) }
    val nculMedia = remember(nculVersion) { NculPackageManager.installedMedia(appContext) }
    val activeNetworkId = ModelProfileStore.activeId(appContext)
    // The installed NCUL package is the source of truth for subjects; the APK has no fixed subject list.
    val availableSubjects = nculCatalog.flatMap { (_, tracks) -> tracks.map { it.title } }.distinct()
    val persistedSelectedTrackIds = remember(activeNetworkId, nculVersion, nculCatalog) {
        NculPackageManager.selectedTrackIds(appContext, activeNetworkId)
    }
    var selectedSubjects by remember(availableSubjects, persistedSelectedTrackIds) {
        mutableStateOf(nculCatalog.flatMap { it.second }
            .filter { it.id in persistedSelectedTrackIds }.map { it.title }.toSet())
    }
    var selectedStrengthSubject by remember(availableSubjects) {
        mutableStateOf(availableSubjects.firstOrNull().orEmpty())
    }
    val selectedTrackDetails = nculCatalog.flatMap { it.second }
        .firstOrNull { it.title == selectedStrengthSubject }
    val selectedNculTrackId = selectedTrackDetails?.id.orEmpty()
    var selectedNculLevel by remember(selectedNculTrackId, nculVersion) { mutableStateOf(selectedTrackDetails?.levels?.firstOrNull().orEmpty()) }
    var selectedNculTopic by remember(selectedNculTrackId, nculVersion) { mutableStateOf(selectedTrackDetails?.topics?.firstOrNull().orEmpty()) }
    var nculTrainingStatus by remember { mutableStateOf("") }
    var selectedNculProfileId by remember(activeNetworkId, selectedStrengthSubject, nculVersion, nculProfiles) {
        mutableStateOf(
            selectedNculTrackId.takeIf { it.isNotBlank() }?.let {
                NculPackageManager.selectedLearningProfile(appContext, activeNetworkId, it)
            }?.takeIf { id -> nculProfiles.any { it.id == id } }
                ?: nculProfiles.firstOrNull()?.id.orEmpty()
        )
    }
    LaunchedEffect(activeNetworkId, selectedNculTrackId, selectedNculProfileId) {
        if (selectedNculTrackId.isNotBlank() && selectedNculProfileId.isNotBlank()) {
            NculPackageManager.saveLearningProfile(appContext, activeNetworkId, selectedNculTrackId, selectedNculProfileId)
        }
    }
    var strengthMenuExpanded by remember { mutableStateOf(false) }
    var nculProfileMenuExpanded by remember { mutableStateOf(false) }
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
    val internetGate = NeuroCoreInternetGate.status(appContext, activeNetworkId, cards.toList())
    val preparedUnitCount = courseUnits.count { unit -> cards.any { it.unitId == unit.id } }
    val attemptedCardCount = cards.count { it.teacherAttempts > 0 }
    val masteredCardCount = cards.count { it.teacherMastered }
    LaunchedEffect(teacherState.trainingActive) {
        teacherBusy = teacherState.trainingActive
        if (!teacherState.trainingActive) {
            val refreshedCards = withContext(Dispatchers.IO) { store.load() }
            cards.clear()
            cards.addAll(refreshedCards)
        }
    }

    fun persist() { store.save(cards.toList()) }
    fun persistCoursePlan() { coursePlanStore.save(courseUnits) }
    fun unitIsMastered(unit: CourseUnit): Boolean {
        val unitCards = cards.filter { it.unitId == unit.id }
        return unitCards.isNotEmpty() && unitCards.all { it.teacherMastered }
    }

    suspend fun teachSequence(prompt: String, response: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!NeuroCoreBridge.isLoaded() || !BrainService.currentBrainRunning) return@withContext false
            val trained = NeuroCoreBridge.teachTextSequence(prompt, response) > 0
            trained && BrainStateStore.save(appContext)
        }

    suspend fun runTeacherCycle(card: StudyCard): Boolean {
        val learningStrength = LearningStrengthStore.get(appContext, card.subject)
        suspend fun teachAtStrength(prompt: String, response: String): Boolean {
            repeat(learningStrength) {
                if (!teachSequence(prompt, response)) return false
            }
            return true
        }
        val startingIndex = cards.indexOfFirst { it.id == card.id }
        if (startingIndex >= 0) {
            cards[startingIndex] = cards[startingIndex].copy(teacherMastered = false)
            persist()
        }
        var attempt = card.teacherAttempts
        while (!teacherStopRequested && !teacherManager.trainingStopRequested) {
            if (!NeuroCoreBridge.isLoaded() || !BrainService.currentBrainRunning) {
                teacherProgress = "Основной NeuroCore остановился. Карточка не засчитана; запусти основной мозг и повтори."; teacherManager.setTrainingProgress(teacherProgress)
                teacherStopRequested = true
                return false
            }
            if (!teacherManager.state.value.ready) {
                teacherProgress = "Офлайн-учитель Qwen не готов. Карточка не засчитана."; teacherManager.setTrainingProgress(teacherProgress)
                teacherStopRequested = true
                return false
            }
            val snapshot = withContext(Dispatchers.IO) { resourceGovernor.snapshot() }
            if (!resourceGovernor.mayContinueLoadedTeacher(snapshot)) {
                teacherProgress = "Обучение «" + card.subject + "» приостановлено: телефон бережёт память, заряд и температуру. Продолжение автоматически через 15 секунд."; teacherManager.setTrainingProgress(teacherProgress)
                delay(15_000)
                continue
            }
            if (card.lesson.isNotBlank()) {
                teacherProgress = "Qwen объясняет раздел «" + card.topic.ifBlank { card.subject } + "»…"; teacherManager.setTrainingProgress(teacherProgress)
                if (!teachAtStrength("Урок по теме: " + card.topic + "\\nВопрос: " + card.question, card.lesson)) {
                    teacherProgress = "Не удалось записать объяснение в общий мозг. Карточка не засчитана."; teacherManager.setTrainingProgress(teacherProgress)
                    delay(15_000)
                    continue
                }
            }
            if (!teachAtStrength(card.question, card.answer)) {
                teacherProgress = "Не удалось записать карточку в общий мозг. Она не засчитана; повторная попытка через 15 секунд."; teacherManager.setTrainingProgress(teacherProgress)
                delay(15_000)
                continue
            }
            attempt++
            val updatedIndex = cards.indexOfFirst { it.id == card.id }
            if (updatedIndex >= 0) {
                cards[updatedIndex] = cards[updatedIndex].copy(teacherAttempts = attempt)
                persist()
            }
            teacherProgress = "Карточка «" + card.subject + "»: попытка " + attempt + " — NeuroCore отвечает самостоятельно…"; teacherManager.setTrainingProgress(teacherProgress)
            val studentAnswer = withContext(Dispatchers.IO) {
                NeuroCoreBridge.generateText(card.question, 240).trim()
            }
            teacherProgress = "Карточка «" + card.subject + "»: Qwen проверяет ответ…"; teacherManager.setTrainingProgress(teacherProgress)
            val evaluation = teacherManager.evaluateStudentAnswer(card.question, card.answer, studentAnswer)
            if (evaluation.runtimeError || !teacherManager.state.value.ready) {
                teacherProgress = evaluation.explanation.ifBlank { "Qwen перестал отвечать. Обучение остановлено, карточка не засчитана." }; teacherManager.setTrainingProgress(teacherProgress)
                teacherStopRequested = true
                return false
            }
            var passed = studentAnswer.isNotBlank() && evaluation.correct
            var explanation = evaluation.explanation
            var corrected = evaluation.improvedAnswer.ifBlank { card.answer }

            if (passed && evaluation.followUpQuestion.isNotBlank() && evaluation.followUpAnswer.isNotBlank()) {
                // Do NOT teach the follow-up answer before asking it: that would leak the answer.
                teacherProgress = "Qwen проверяет понимание новым вопросом, без подсказки…"; teacherManager.setTrainingProgress(teacherProgress)
                val followUpResponse = withContext(Dispatchers.IO) {
                    NeuroCoreBridge.generateText(evaluation.followUpQuestion, 200).trim()
                }
                val followUpCheck = teacherManager.evaluateStudentAnswer(
                    evaluation.followUpQuestion, evaluation.followUpAnswer, followUpResponse
                )
                if (followUpCheck.runtimeError || !teacherManager.state.value.ready) {
                    teacherProgress = followUpCheck.explanation.ifBlank { "Qwen перестал отвечать при дополнительной проверке." }; teacherManager.setTrainingProgress(teacherProgress)
                    teacherStopRequested = true
                    return false
                }
                passed = followUpResponse.isNotBlank() && followUpCheck.correct
                if (!passed) {
                    explanation = followUpCheck.explanation
                    corrected = followUpCheck.improvedAnswer.ifBlank { evaluation.followUpAnswer }
                    teachAtStrength(
                        evaluation.followUpQuestion + "\nОбъяснение учителя: " +
                            explanation.ifBlank { "Разберём эту тему ещё раз на примере." },
                        corrected
                    )
                    teachAtStrength(evaluation.followUpQuestion, evaluation.followUpAnswer)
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
                teacherProgress = "Карточка «" + card.subject + "» выучена: NeuroCore самостоятельно ответил и прошёл дополнительную проверку."; teacherManager.setTrainingProgress(teacherProgress)
                return true
            }

            teacherProgress = "Карточка «" + card.subject + "»: Qwen объясняет ошибку после попытки " + attempt + " и обучает снова…"; teacherManager.setTrainingProgress(teacherProgress)
            val trackId = nculCatalog.flatMap { it.second }.firstOrNull { it.title == card.subject }?.id.orEmpty()
            val profileId = trackId.takeIf { it.isNotBlank() }?.let {
                NculPackageManager.selectedLearningProfile(appContext, activeNetworkId, it)
            }
            val depthIndex = nculProfiles.indexOfFirst { it.id == profileId }.coerceAtLeast(0)
            val policyAction = NculTeacherPolicy.choose(
                appContext,
                NculTeacherPolicy.Signals(
                    mastery = if (card.attempts > 0) card.correct.toFloat() / card.attempts else 0f,
                    recentAccuracy = if (passed) 1f else 0f,
                    delayedAccuracy = 0f,
                    confidence = if (studentAnswer.isNotBlank()) 0.5f else 0f,
                    errorRate = if (passed) 0f else 1f,
                    novelty = (1f - (attempt / 10f)).coerceIn(0f, 1f),
                    complexity = (card.lesson.length / 3000f).coerceIn(0f, 1f),
                    profileDepth = depthIndex / 6f
                )
            )
            val strategyInstruction = when (policyAction) {
                "worked_example" -> "Сначала приведи один полностью разобранный пошаговый пример, затем объясни общий принцип."
                "guided_practice" -> "Объясни решение через короткие последовательные подсказки, не пропуская шаги."
                "independent_test" -> "Сформулируй новый независимый проверочный пример без подсказки ответа."
                "spaced_review" -> "Подготовь короткое задание для последующего повторения и укажи, что материал пока требует закрепления."
                "simplify" -> "Объясни ту же идею проще, используя бытовое сравнение и короткие предложения."
                else -> "Дай ясное объяснение причины ошибки и правильного принципа."
            }
            if (policyAction != null) {
                teacherProgress = "NCUL выбрала педагогическую стратегию «$policyAction». Qwen готовит объяснение…"
                teacherManager.setTrainingProgress(teacherProgress)
            }
            val adaptiveExplanation = if (policyAction != null) withContext(Dispatchers.IO) {
                teacherManager.generateChat(
                    "Ты учитель NeuroCore. " + strategyInstruction +
                        " Предмет: " + card.subject + ". Вопрос: " + card.question +
                        ". Эталонный ответ: " + card.answer +
                        ". Ответ ученика: " + studentAnswer +
                        ". Предыдущая оценка: " + explanation +
                        ". Дай только объяснение и учебный пример, не объявляй тему освоенной."
                )
            } else ""
            val teachingExplanation = adaptiveExplanation.ifBlank {
                explanation.ifBlank { "Разберём проще. Правильный ответ: " + card.answer }
            }
            val reinforced = teachAtStrength(
                card.question + "\nОбъяснение учителя: " + teachingExplanation,
                corrected
            )
            val directReinforcement = teachAtStrength(card.question, card.answer)
            if (!reinforced || !directReinforcement) {
                teacherProgress = "Не удалось записать материал в общую память. Карточка не засчитана; повторная попытка через 15 секунд."; teacherManager.setTrainingProgress(teacherProgress)
                delay(15_000)
                continue
            }
        }
        teacherProgress = "Обучение остановлено пользователем. Карточка осталась невыученной и не засчитана."; teacherManager.setTrainingProgress(teacherProgress)
        return false
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Самостоятельное обучение", style = MaterialTheme.typography.headlineSmall)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Профиль глубины обучения", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Выбор сохраняется отдельно для текущей нейросети и предмета. Он не переключается автоматически и меняется только по твоему действию.",
                    style = MaterialTheme.typography.bodySmall
                )
                val profileSubjects = availableSubjects
                Box {
                    OutlinedButton(onClick = { strengthMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("Предмет: $selectedStrengthSubject")
                    }
                    DropdownMenu(expanded = strengthMenuExpanded, onDismissRequest = { strengthMenuExpanded = false }) {
                        profileSubjects.forEach { subjectName ->
                            DropdownMenuItem(
                                text = { Text(subjectName) },
                                onClick = {
                                    selectedStrengthSubject = subjectName
                                    strengthMenuExpanded = false
                                }
                            )
                        }
                    }
                }
                val selectedProfile = nculProfiles.firstOrNull { it.id == selectedNculProfileId }
                if (selectedNculTrackId.isBlank() || nculProfiles.isEmpty()) {
                    Text(
                        "Для этого предмета в установленной NCUL пока нет доступного профиля глубины. Загрузи пакет, содержащий профили обучения и этот учебный трек.",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Box {
                        OutlinedButton(onClick = { nculProfileMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                            Text("Режим: " + (selectedProfile?.title ?: "Выбрать режим"))
                        }
                        DropdownMenu(expanded = nculProfileMenuExpanded, onDismissRequest = { nculProfileMenuExpanded = false }) {
                            nculProfiles.forEach { profile ->
                                DropdownMenuItem(
                                    text = { Text(profile.title) },
                                    onClick = {
                                        selectedNculProfileId = profile.id
                                        val saved = NculPackageManager.saveLearningProfile(
                                            appContext, activeNetworkId, selectedNculTrackId, profile.id
                                        )
                                        teacherStatus = if (saved) {
                                            "Профиль «${profile.title}» сохранён для предмета «$selectedStrengthSubject»."
                                        } else {
                                            "Не удалось сохранить профиль обучения."
                                        }
                                        nculProfileMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    selectedProfile?.let { profile ->
                        Text(profile.description, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Охват: ${profile.coverage.replace('_', ' ')} · примеров на цель: ${profile.examplesPerObjective} · вариантов практики: ${profile.practiceVariants}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "Независимых проверок: ${profile.independentChecks} · отложенных проверок: ${profile.delayedRecallChecks} · новых примеров: ${profile.unseenExamples}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Text(
                        "Выбранная глубина будет передана учителю при подготовке урока и учитываться при выборе следующего учебного действия.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        if (nculMedia.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Визуальные материалы NCUL", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Изображения и видео загружаются из установленного обучающего пакета. Файлы проверены по SHA-256 и остаются внутри папки версии NCUL.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    nculMedia.forEach { media ->
                        val mediaPath = media.optString("absolute_path")
                        val mediaType = media.optString("media_type")
                        val label = media.optString("title").ifBlank {
                            media.optString("path").substringAfterLast('/')
                        }
                        Text(label, style = MaterialTheme.typography.labelLarge)
                        if (mediaType.startsWith("image/")) {
                            AndroidView(
                                factory = { viewContext ->
                                    ImageView(viewContext).apply {
                                        adjustViewBounds = true
                                        scaleType = ImageView.ScaleType.FIT_CENTER
                                        setImageBitmap(BitmapFactory.decodeFile(mediaPath))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)
                            )
                        } else if (mediaType == "video/mp4") {
                            AndroidView(
                                factory = { viewContext ->
                                    VideoView(viewContext).apply {
                                        setVideoURI(Uri.fromFile(java.io.File(mediaPath)))
                                        setMediaController(MediaController(viewContext).also { it.setAnchorView(this) })
                                        setOnPreparedListener { player -> player.isLooping = true; start() }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(220.dp)
                            )
                        } else {
                            Text("Формат пока не поддерживается этим просмотрщиком: $mediaType")
                        }
                        var processingMedia by remember(mediaPath) { mutableStateOf(false) }
                        var mediaTrainingStatus by remember(mediaPath) { mutableStateOf("") }
                        var mediaLabel by remember(mediaPath) { mutableStateOf("") }
                        var lastVisualTrackId by remember(mediaPath) { mutableLongStateOf(0L) }
                        Button(
                            onClick = {
                                scope.launch {
                                    processingMedia = true
                                    mediaTrainingStatus = "Передаю визуальные кадры в импульсное ядро…"
                                    try {
                                        val result = NculVisualMediaTrainer.process(java.io.File(mediaPath), mediaType)
                                        lastVisualTrackId = result.lastVisualTrackId
                                        val persisted = withContext(Dispatchers.IO) { BrainStateStore.save(appContext) }
                                        mediaTrainingStatus = "NeuroCore обработал кадров: " + result.frameCount + ". " +
                                            (if (persisted) "Визуальное состояние сохранено." else "Не удалось подтвердить сохранение визуального состояния.") +
                                            " Это обучение низкоуровневым визуальным признакам и движению, а не готовая подпись объекта."
                                    } catch (error: Exception) {
                                        mediaTrainingStatus = "Не удалось обработать материал: " + (error.message ?: "ошибка декодирования")
                                    } finally {
                                        processingMedia = false
                                    }
                                }
                            },
                            enabled = !processingMedia,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (processingMedia) "Обработка…" else "Показать материал NeuroCore и обучить зрение")
                        }
                        if (mediaTrainingStatus.isNotBlank()) {
                            Text(mediaTrainingStatus, style = MaterialTheme.typography.bodySmall)
                        }
                        OutlinedTextField(
                            value = mediaLabel,
                            onValueChange = { mediaLabel = it },
                            label = { Text("Подпись для последнего визуального образца") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = {
                                val id = NeuroCoreBridge.teachVisualRegion(mediaLabel.trim(), lastVisualTrackId)
                                scope.launch {
                                    val saved = id > 0L && withContext(Dispatchers.IO) { BrainStateStore.save(appContext) }
                                    mediaTrainingStatus = if (saved) {
                                        "Визуальный образец сохранён с подписью «" + mediaLabel.trim() + "»."
                                    } else {
                                        "Не удалось связать подпись с последним визуальным образом. Сначала обработай изображение или видео и проверь, что образец был зафиксирован."
                                    }
                                }
                            },
                            enabled = mediaLabel.isNotBlank() && lastVisualTrackId > 0L && !processingMedia,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Сохранить подпись визуального образца") }
                    }
                }
            }
        } else if (nculVersion != null) {
            Text("В установленной версии NCUL пока нет мультимедийных примеров. Они появятся после установки пакета с файлами media/.", style = MaterialTheme.typography.bodySmall)
        }

        selectedTrackDetails?.let { track ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Учебный план NCUL", style = MaterialTheme.typography.titleMedium)
                    Text(track.title, style = MaterialTheme.typography.titleSmall)
                    if (track.description.isNotBlank()) Text(track.description, style = MaterialTheme.typography.bodySmall)
                    if (track.levels.isNotEmpty()) {
                        var levelMenuExpanded by remember(selectedNculTrackId) { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { levelMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Уровень: " + selectedNculLevel.ifBlank { track.levels.first() })
                            }
                            DropdownMenu(expanded = levelMenuExpanded, onDismissRequest = { levelMenuExpanded = false }) {
                                track.levels.forEach { level ->
                                    DropdownMenuItem(text = { Text(level) }, onClick = {
                                        selectedNculLevel = level
                                        levelMenuExpanded = false
                                    })
                                }
                            }
                        }
                    }
                    if (track.topics.isNotEmpty()) {
                        var topicMenuExpanded by remember(selectedNculTrackId) { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { topicMenuExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Тема: " + selectedNculTopic.ifBlank { track.topics.first() })
                            }
                            DropdownMenu(expanded = topicMenuExpanded, onDismissRequest = { topicMenuExpanded = false }) {
                                track.topics.forEach { topic ->
                                    DropdownMenuItem(text = { Text(topic) }, onClick = {
                                        selectedNculTopic = topic
                                        topicMenuExpanded = false
                                    })
                                }
                            }
                        }
                    }
                    val objectives = track.raw.optJSONArray("objectives")
                    if (objectives != null && objectives.length() > 0) {
                        Text("Цели обучения", style = MaterialTheme.typography.labelLarge)
                        for (index in 0 until objectives.length()) {
                            val value = objectives.optString(index)
                            if (value.isNotBlank()) Text("• $value", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    val activities = track.raw.optJSONArray("activities")
                    if (activities != null && activities.length() > 0) {
                        Text("Практические действия", style = MaterialTheme.typography.labelLarge)
                        for (index in 0 until activities.length()) {
                            val value = activities.optString(index)
                            if (value.isNotBlank()) Text("• $value", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    val topics = track.raw.optJSONArray("topics")
                    if (topics != null && topics.length() > 0) {
                        Text("Темы", style = MaterialTheme.typography.labelLarge)
                        for (index in 0 until topics.length()) {
                            val value = topics.optString(index)
                            if (value.isNotBlank()) Text("• $value", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    val evaluations = track.raw.optJSONArray("evaluation")
                    if (evaluations != null && evaluations.length() > 0) {
                        Text("Критерии проверки", style = MaterialTheme.typography.labelLarge)
                        for (index in 0 until evaluations.length()) {
                            val value = evaluations.optString(index)
                            if (value.isNotBlank()) Text("• $value", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (track.stages.isNotEmpty()) {
                        Text("Этапы", style = MaterialTheme.typography.labelLarge)
                        track.stages.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
                    }
                    val mediaExamples = track.raw.optJSONArray("media_examples")
                    if (mediaExamples != null && mediaExamples.length() > 0) {
                        Text("Мультимедийные уроки", style = MaterialTheme.typography.labelLarge)
                        for (index in 0 until mediaExamples.length()) {
                            val item = mediaExamples.optJSONObject(index) ?: continue
                            Text(
                                "• " + item.optString("title") + " — " + item.optString("task"),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        Text("Выбери несколько предметов для параллельного обучения:")
        availableSubjects.chunked(3).forEach { group ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                group.forEach { name ->
                    FilterChip(selected = name in selectedSubjects, onClick = {
                        val updated = if (name in selectedSubjects) selectedSubjects - name else selectedSubjects + name
                        selectedSubjects = updated
                        val ids = nculCatalog.flatMap { it.second }.filter { it.title in updated }.map { it.id }.toSet()
                        NculPackageManager.saveSelectedTrackIds(appContext, activeNetworkId, ids)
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
                        val learned = subjects.all { subjectName ->
                            var reinforced = true
                            repeat(LearningStrengthStore.get(appContext, subjectName)) {
                                if (reinforced && !teachSequence(q, a)) reinforced = false
                            }
                            reinforced
                        }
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
        Text("Порог из трёх проверок относится только к ручному пользовательскому тренажёру. Цикл обучения NeuroCore с Qwen не имеет лимита в три попытки: ошибка не засчитывается, обучение повторяется до успешной проверки или остановки пользователем.", style = MaterialTheme.typography.bodySmall)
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
