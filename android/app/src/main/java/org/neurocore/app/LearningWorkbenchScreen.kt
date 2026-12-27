package org.neurocore.app

import android.content.Context
import android.net.Uri
import android.graphics.BitmapFactory
import android.widget.ImageView
import android.widget.VideoView
import android.widget.MediaController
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
    var brainReady by remember { mutableStateOf(NeuroCoreBridge.isLoaded() && BrainService.currentBrainRunning) }
    var brainStatus by remember {
        mutableStateOf(
            if (BrainService.currentBrainRunning) "Выбранная модель запущена."
            else "Мозг остановлен. Запусти именно эту модель на главном экране, когда будешь готов обучать её."
        )
    }
    LaunchedEffect(Unit) {
        // Opening the learning tab must never start a neural model implicitly.
        brainReady = NeuroCoreBridge.isLoaded() && BrainService.currentBrainRunning
        brainStatus = if (brainReady) "Выбранная модель запущена и готова к обучению."
            else "Модель остановлена. Обучение не запустит её автоматически."
        teacherManager.refresh()
    }
    val activeNetworkId = ModelProfileStore.activeId(appContext)
    LaunchedEffect(activeNetworkId) {
        teacherManager.activateProfile(activeNetworkId)
    }
    val cards = remember { mutableStateListOf<StudyCard>().apply { addAll(store.load()) } }
    val nculCatalog = remember { NculPackageManager.installedCatalog(appContext) }
    val nculProfiles = remember { NculPackageManager.installedLearningProfiles(appContext) }
    val nculVersion = remember { NculPackageManager.installedVersion(appContext) }
    val nculMedia = remember(nculVersion) { NculPackageManager.installedMedia(appContext) }
    val nculModels = remember(nculVersion) { NculPackageManager.installedModelAssets(appContext) }
    // The installed NCUL package is the source of truth for subjects; the APK has no fixed subject list.
    val availableSubjects = nculCatalog.flatMap { (_, tracks) -> tracks.map { it.title } }.distinct()
    val persistedSelectedTrackIds = remember(activeNetworkId, nculVersion, nculCatalog) {
        NculPackageManager.selectedTrackIds(appContext, activeNetworkId)
    }
    var selectedSubjects by remember(availableSubjects, persistedSelectedTrackIds) {
        mutableStateOf(
            if (persistedSelectedTrackIds.isEmpty()) availableSubjects.toSet()
            else nculCatalog.flatMap { it.second }
                .filter { it.id in persistedSelectedTrackIds }.map { it.title }.toSet()
        )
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
    var teacherStatus by remember { mutableStateOf("") }
    val current = cards.firstOrNull { it.id == currentId }
    val internetGate = NeuroCoreInternetGate.status(appContext, activeNetworkId, cards.toList())
    val preparedUnitCount = courseUnits.count { unit -> cards.any { it.unitId == unit.id } }
    val attemptedCardCount = cards.count { it.teacherAttempts > 0 }
    val masteredCardCount = cards.count { it.teacherMastered }
    LaunchedEffect(teacherState.trainingActive) {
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

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Самостоятельное обучение", style = MaterialTheme.typography.headlineSmall)
        CloudTeacherSettingsSection()
        if (nculCatalog.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Предметы для автоматического обучения", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "После выбора предметов облачный учитель самостоятельно проходит их темы. Ничего вводить или запускать вручную не нужно.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    nculCatalog.flatMap { it.second }.forEach { track ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = track.title in selectedSubjects,
                                onCheckedChange = { checked ->
                                    val next = when {
                                        checked -> selectedSubjects + track.title
                                        selectedSubjects.size > 1 -> selectedSubjects - track.title
                                        else -> selectedSubjects
                                    }
                                    selectedSubjects = next
                                    val selectedIds = nculCatalog.flatMap { it.second }
                                        .filter { it.title in next }.map { it.id }.toSet()
                                    val saved = NculPackageManager.saveSelectedTrackIds(
                                        appContext, activeNetworkId, selectedIds
                                    )
                                    teacherStatus = if (saved) {
                                        "Список предметов автоматического обучения сохранён."
                                    } else {
                                        "Не удалось сохранить выбор предметов."
                                    }
                                }
                            )
                            Text(track.title, modifier = Modifier.weight(1f))
                        }
                    }
                    Text(
                        "Выбрано предметов: ${selectedSubjects.size}. Обучение идёт в фоне, даже если ты откроешь другую вкладку.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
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

        if (nculModels.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Модели и расширения NCUL", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Файлы моделей проверены по размеру и SHA-256. NeuroCore показывает их каталог; запуск каждой модели требует совместимого адаптера и проверки ресурсов устройства.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    nculModels.forEach { model ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(model.optString("name").ifBlank { model.optString("id") }, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Формат: ${model.optString("format", "unknown")} · Назначение: ${model.optString("role", "не указано")}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                "Состояние: файл установлен; проверка совместимого runtime ещё требуется.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        selectedTrackDetails?.let { track ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Учебный план NCUL", style = MaterialTheme.typography.titleMedium)
                    Text(track.title, style = MaterialTheme.typography.titleSmall)
                    if (track.description.isNotBlank()) Text(track.description, style = MaterialTheme.typography.bodySmall)
                    val learningMode = track.raw.optJSONObject("learning_mode")
                    val modeStrategy = learningMode?.optString("strategy").orEmpty().ifBlank { "text_first" }
                    val modeLabel = when (modeStrategy) {
                        "voice_first" -> "Голосовое обучение сначала"
                        "multimodal" -> "Комбинированное обучение"
                        "adaptive" -> "Адаптивное обучение"
                        else -> "Письменное обучение сначала"
                    }
                    Text("Режим предмета: $modeLabel", style = MaterialTheme.typography.labelLarge)
                    val unlock = learningMode?.optJSONObject("text_unlock")
                    if (unlock?.optString("policy") == "mastery_gated") {
                        Text(
                            "Переход к письменному режиму — только после проверок слуха, связи звуков с буквами, новых примеров и отложенного воспроизведения.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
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

        if (selectedTrackDetails != null) {
            Text(
                when {
                    teacherState.trainingActive -> "Автоматическое обучение уже выполняется в фоне. Ручной запуск не требуется."
                    brainReady && (teacherState.ready || CloudTeacher.isConfigured(appContext)) ->
                        "Выбранный предмет будет обрабатываться автоматически. NeuroCore сам получает уроки, выполняет NCIP и отправляет результаты облачному учителю."
                    else -> "Автообучение ожидает запуска основного мозга и доступного облачного учителя или локального Qwen."
                },
                style = MaterialTheme.typography.bodySmall
            )
            if (!teacherState.ready && !CloudTeacher.isConfigured(appContext)) {
                Text(
                    "Для автоматического урока настрой облачного учителя или запусти Qwen во вкладке «Ресурсы».",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (nculTrainingStatus.isNotBlank() || teacherState.trainingProgress.isNotBlank()) {
                Text(nculTrainingStatus.ifBlank { teacherState.trainingProgress }, style = MaterialTheme.typography.bodySmall)
            }
            if (teacherState.trainingProgress.isNotBlank()) {
                Text(teacherState.trainingProgress, style = MaterialTheme.typography.bodySmall)
            }
            val trackCards = cards.filter { it.subject == selectedStrengthSubject }
            Text(
                "Материал выбранного предмета: ${trackCards.size} · освоено: ${trackCards.count { it.teacherMastered }}",
                style = MaterialTheme.typography.bodySmall
            )
            trackCards.takeLast(20).forEach { card ->
                ListItem(
                    headlineContent = { Text(card.topic.ifBlank { card.question }, maxLines = 2) },
                    supportingContent = {
                        Text(if (card.teacherMastered) "Освоено" else "В процессе · проверок: ${card.teacherAttempts}")
                    }
                )
            }
        } else if (nculVersion == null) {
            Text("Сначала установи обучающую программу NCUL во вкладке «Ресурсы». После установки здесь появятся её предметы и темы.")
        } else {
            Text("В установленной программе не найдено учебных предметов. Проверь файл curriculum.json.")
        }
    }
}
