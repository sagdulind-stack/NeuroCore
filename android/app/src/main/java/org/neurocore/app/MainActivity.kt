package org.neurocore.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.BatteryManager
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.view.PreviewView
import androidx.camera.lifecycle.ProcessCameraProvider
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.neurocore.app.service.BrainService
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private var micEnabled by mutableStateOf(false)
    private var brainRunning by mutableStateOf(false)
    private var engineStatus by mutableStateOf("")
    private var backupStatus by mutableStateOf("")
    private var cameraEnabled by mutableStateOf(false)
    private var selfSpeechEnabled by mutableStateOf(false)
    private var cameraStatus by mutableStateOf("Камера выключена; изображения не сохраняются.")
    private var cameraProvider: ProcessCameraProvider? = null
    private var cameraPreview: Preview? = null
    private var cameraPreviewView: PreviewView? = null
    private var cameraExecutor: ExecutorService? = null
    private var permissionRequestedForTraining = false

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val wasTrainingRequest = permissionRequestedForTraining
        permissionRequestedForTraining = false
        if (granted && !wasTrainingRequest) {
            startWithMicrophone()
        } else if (!granted) {
            micEnabled = false
        }
    }

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else {
            cameraEnabled = false
            cameraStatus = "Доступ к камере не предоставлен."
        }
    }

    private val exportBrainBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            BrainStateStore.exportTo(this, uri)
            backupStatus = BrainStateStore.status(this)
        }
    }

    private val importBrainBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val restored = BrainStateStore.importFrom(this, uri)
            backupStatus = BrainStateStore.status(this)
            if (restored) engineStatus = NeuroCoreBridge.status()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        micEnabled = BrainService.currentMicEnabled
        selfSpeechEnabled = BrainService.currentSelfSpeechEnabled
        brainRunning = BrainService.currentBrainRunning
        engineStatus = NeuroCoreBridge.status()
        setContent {
            var activeModel by remember { mutableStateOf(ModelProfileStore.active(this@MainActivity)) }
            var teachingLabel by remember { mutableStateOf("") }
            var writtenForm by remember { mutableStateOf("") }
            var phraseMeaning by remember { mutableStateOf("") }
            var writtenSpeechInput by remember { mutableStateOf("") }
            var visualTrackInput by remember { mutableStateOf("") }
            var visualRegionLabel by remember { mutableStateOf("") }
            var visualRegionText by remember { mutableStateOf("Объекты пока не выделены.") }
            var dialogueUserText by remember { mutableStateOf("") }
            var dialogueResponse by remember { mutableStateOf("") }
            var dialogueContextInput by remember(activeModel.id) { mutableStateOf(NeuroCoreBridge.dialogueContext().toString()) }
            var dialogueContextTouched by remember(activeModel.id) { mutableStateOf(false) }
            var dialogueContextDisplay by remember(activeModel.id) { mutableLongStateOf(NeuroCoreBridge.dialogueContext()) }
            var teachingResponseMode by remember { mutableStateOf(false) }
            var cue by remember { mutableStateOf(intArrayOf()) }
            val initialAudioArchive = remember(activeModel.id) { TrainingAudioArchive.list(this@MainActivity) }
            var trainingAudioPreview by remember(activeModel.id) {
                mutableStateOf(initialAudioArchive.firstOrNull()?.let {
                    runCatching { TrainingAudioArchive.read(this@MainActivity, it) }.getOrNull()
                } ?: shortArrayOf())
            }
            var trainingClipReviewVisible by remember { mutableStateOf(false) }
            var trainingAudioRevision by remember(activeModel.id) { mutableLongStateOf(0L) }
            var trainingCapturePending by remember { mutableStateOf(false) }
            var trainingRecordingHeld by remember { mutableStateOf(false) }
            var recognizedSpeechText by remember { mutableStateOf(initialAudioArchive.firstOrNull()?.transcript?.ifBlank { "Последняя запись загружена из архива. Расшифровка ещё не сохранена." } ?: "Ожидаю новую аудиозапись.") }
            var recognitionStatus by remember { mutableStateOf("Распознавание используется только во вкладке обучения слуху.") }
            var trainingAudioPlaying by remember { mutableStateOf(false) }
            var audioArchiveRecords by remember(activeModel.id) { mutableStateOf(initialAudioArchive) }
            var currentAudioRecordId by remember(activeModel.id) { mutableStateOf(initialAudioArchive.firstOrNull()?.id.orEmpty()) }
            var qwenTrainingStatus by remember { mutableStateOf("Qwen подключается только как отдельный офлайн-учитель.") }
            var qwenTrainingBusy by remember { mutableStateOf(false) }
            var teachingMessage by remember { mutableStateOf("Включи микрофон, произнеси одно слово или короткую фразу отдельно, подожди около полсекунды тишины, введи её написание и обучи мозг.") }
            var memorySummary by remember { mutableStateOf("") }
            var memorySearch by remember { mutableStateOf("") }
            var memoryPage by remember { mutableIntStateOf(0) }
            var memoryEditId by remember { mutableStateOf("") }
            var memoryEditLabel by remember { mutableStateOf("") }
            var showForgetMemoryConfirm by remember { mutableStateOf(false) }
            var memoryEditMessage by remember { mutableStateOf("") }
            var liveRecognition by remember { mutableStateOf("Ожидаю включения микрофона.") }
            var liveSequence by remember { mutableStateOf("") }
            var liveSpelling by remember { mutableStateOf("") }
            var liveCueCount by remember { mutableIntStateOf(0) }
            var voiceMessage by remember { mutableStateOf("NeuroCore синтезирует речь из обученных акустических фрагментов; качество зависит от того, какие звуки ты ему показал.") }
            var storageMessage by remember { mutableStateOf(BrainStateStore.status(this@MainActivity)) }
            var performanceText by remember { mutableStateOf("Собираю показатели устройства…") }
            var graphSnapshot by remember { mutableStateOf(floatArrayOf()) }
            var graphScale by remember { mutableFloatStateOf(1f) }
            var graphPanX by remember { mutableFloatStateOf(0f) }
            var graphPanY by remember { mutableFloatStateOf(0f) }
            val characterModel = remember(activeModel.id) { CharacterLanguageModelProvider.get(applicationContext) }
            val uiScope = rememberCoroutineScope()
            var dialogueLearning by remember { mutableStateOf(false) }
// Compose coroutine scope and dialogue-learning state are declared above.
            var resumeMicAfterChatVoice by remember { mutableStateOf(false) }
            var chatVoiceActive by remember { mutableStateOf(false) }
            var selectedTab by remember { mutableIntStateOf(0) }
            val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
            var modelProfiles by remember { mutableStateOf(ModelProfileStore.profiles(this@MainActivity)) }
            var modelGroups by remember { mutableStateOf(ModelProfileStore.groups(this@MainActivity)) }
            var otherToolsExpanded by remember { mutableStateOf(false) }
            val navItems = listOf(
                Triple("⌂", "Обзор", 0),
                Triple("⚙", "Настройки", 1),
                Triple("♫", "Обучение слуху", 2),
                Triple("▤", "Память", 3),
                Triple("⌘", "Сеть и производительность", 4),
                Triple("〰", "Голос", 5),
                Triple("✎", "Обучение рисованию", 6),
                Triple("◉", "Тело и мир", 7),
                Triple("▣", "Школьное обучение", 8),
                Triple("◌", "Ресурсы", 9),
                Triple("💬", "Чат", 10)
            )
            var showCameraWindow by remember { mutableStateOf(false) }
            var darkTheme by remember { mutableStateOf(getSharedPreferences("neurocore_ui", android.content.Context.MODE_PRIVATE).getBoolean("dark_theme", false)) }
            val tabTitles = listOf("Обзор", "Настройки", "Обучение слуху", "Память", "Сеть и производительность", "Голос", "Обучение рисованию", "Тело и мир", "Школьное обучение", "Ресурсы", "Чат")
            val switchModel: (ModelProfileStore.Profile) -> Unit = { profile ->
                if (profile.id == activeModel.id) {
                    uiScope.launch { drawerState.close() }
                } else {
                    uiScope.launch {
                        val wasRunning = brainRunning
                        val wasMic = micEnabled
                        val wasSelfSpeech = selfSpeechEnabled
                        val saved = if (wasRunning) withContext(Dispatchers.IO) {
                            BrainStateStore.save(this@MainActivity, archiveSnapshots = true)
                        } else true
                        if (!saved) {
                            engineStatus = "Не удалось безопасно сохранить текущую модель. Переключение отменено."
                        } else {
                            selectedTab = 0
                            stopCamera()
                            stopService(Intent(this@MainActivity, BrainService::class.java))
                            brainRunning = false
                            micEnabled = false
                            selfSpeechEnabled = false
                            val loaded = withContext(Dispatchers.IO) {
                                var waitedMs = 0
                                while (!BrainService.currentServiceDestroyed && waitedMs < 4000) {
                                    Thread.sleep(20)
                                    waitedMs += 20
                                }
                                if (!BrainService.currentServiceDestroyed) {
                                    BrainStateStore.LoadResult.RECOVERY_REQUIRED
                                } else if (!ModelProfileStore.setActive(this@MainActivity, profile.id)) {
                                    BrainStateStore.LoadResult.RECOVERY_REQUIRED
                                } else {
                                    BrainStateStore.load(this@MainActivity)
                                }
                            }
                            activeModel = ModelProfileStore.active(this@MainActivity)
                            modelProfiles = ModelProfileStore.profiles(this@MainActivity)
                            modelGroups = ModelProfileStore.groups(this@MainActivity)
                            storageMessage = BrainStateStore.status(this@MainActivity)
                            selectedTab = 0
                            if (loaded == BrainStateStore.LoadResult.RECOVERY_REQUIRED) {
                                engineStatus = "Память модели «${profile.name}» требует восстановления. Её данные не перезаписаны."
                            } else {
                                engineStatus = NeuroCoreBridge.status()
                                if (wasRunning) {
                                    if (wasMic && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                                        startWithMicrophone()
                                    else startBrain()
                                    if (wasSelfSpeech) startService(Intent(this@MainActivity, BrainService::class.java).setAction(BrainService.SELF_SPEECH_ON))
                                }
                            }
                        }
                        drawerState.close()
                    }
                }
            }

            MaterialTheme(
                colorScheme = if (darkTheme) darkColorScheme(
                    primary = Color(0xFF58BFFF),
                    secondary = Color(0xFFB56CFF),
                    tertiary = Color(0xFF18D7E8),
                    background = Color(0xFF070B1B),
                    surface = Color(0xFF10172B),
                    surfaceVariant = Color(0xFF1B2540)
                ) else lightColorScheme(
                    primary = Color(0xFF176BDB),
                    secondary = Color(0xFF7546D8),
                    tertiary = Color(0xFF079DBB),
                    background = Color(0xFFF3F6FF),
                    surface = Color(0xFFFFFFFF),
                    surfaceVariant = Color(0xFFE8EEFF)
                )
            ) {
                LaunchedEffect(Unit) {
                    var previousWall = SystemClock.elapsedRealtime()
                    var previousCpu = Process.getElapsedCpuTime()
                    var previousPowerMw = Double.NaN
                    var previousPowerAt = previousWall
                    var estimatedEnergyMwh = 0.0
                    while (true) {
                        delay(1000)
                        dialogueContextDisplay = NeuroCoreBridge.dialogueContext()
                        if (!dialogueContextTouched) dialogueContextInput = dialogueContextDisplay.toString()
                        if (cameraEnabled) {
                            NeuroCoreBridge.observeVisualFrame()
                            visualRegionText = listOf(NeuroCoreBridge.visualRegionSummary(), NeuroCoreBridge.recognizeVisualRegions()).filter { it.isNotBlank() }.joinToString("\nВыученные совпадения: ").ifBlank { "Выделенных регионов пока нет." }
                        }
                        if (brainRunning) graphSnapshot = NeuroCoreBridge.graphSnapshot()
                        val wall = SystemClock.elapsedRealtime()
                        val cpu = Process.getElapsedCpuTime()
                        val cpuPercent = if (wall > previousWall)
                            ((cpu - previousCpu).coerceAtLeast(0L) * 100.0 / (wall - previousWall)).toInt()
                        else 0
                        previousWall = wall
                        previousCpu = cpu
                        val memory = Debug.MemoryInfo()
                        Debug.getMemoryInfo(memory)
                        val pssMb = memory.totalPss / 1024.0
                        val nativeMb = Debug.getNativeHeapAllocatedSize() / (1024.0 * 1024.0)
                        val batteryManager = getSystemService(BATTERY_SERVICE) as BatteryManager
                        val battery = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                        val currentMicroAmp = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                        val batteryIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                        val voltageMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
                        val powerMw = if (currentMicroAmp != Int.MIN_VALUE && voltageMv > 0)
                            kotlin.math.abs(currentMicroAmp.toDouble()) * voltageMv / 1_000_000.0 else Double.NaN
                        if (powerMw.isFinite()) {
                            if (previousPowerMw.isFinite()) {
                                val elapsed = (wall - previousPowerAt).coerceAtLeast(0L)
                                estimatedEnergyMwh += ((previousPowerMw + powerMw) * 0.5) * elapsed / 3_600_000.0
                            }
                            previousPowerMw = powerMw
                            previousPowerAt = wall
                        }
                        val rawTemperature = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
                        val temperature = if (rawTemperature >= 0) String.format("%.1f°C", rawTemperature / 10.0) else "н/д"
                        val thermal = if (android.os.Build.VERSION.SDK_INT >= 29) {
                            val power = getSystemService(POWER_SERVICE) as PowerManager
                            when (power.currentThermalStatus) {
                                PowerManager.THERMAL_STATUS_NONE -> "норма"
                                PowerManager.THERMAL_STATUS_LIGHT -> "лёгкая"
                                PowerManager.THERMAL_STATUS_MODERATE -> "умеренная"
                                PowerManager.THERMAL_STATUS_SEVERE -> "высокая"
                                PowerManager.THERMAL_STATUS_CRITICAL -> "критическая"
                                PowerManager.THERMAL_STATUS_EMERGENCY -> "аварийная"
                                else -> "неизвестна"
                            }
                        } else "н/д"
                        performanceText = "CPU процесса: $cpuPercent% · RAM PSS: " +
                            String.format("%.1f", pssMb) + " МБ · native heap: " +
                            String.format("%.1f", nativeMb) + " МБ · батарея: " +
                            (if (battery >= 0) "$battery%" else "н/д") +
                            " · ток батареи: " + (if (currentMicroAmp != Int.MIN_VALUE) String.format("%.0f мА", currentMicroAmp / 1000.0) else "н/д") +
                            " · мощность всего устройства: " + (if (powerMw.isFinite()) String.format("%.0f мВт", powerMw) else "н/д") +
                            " · оценка энергии за сеанс: " + String.format("%.3f мВт·ч", estimatedEnergyMwh) +
                            " · температура батареи: $temperature · тепловой статус: $thermal" +
                            " · задержки ядра: " + NeuroCoreBridge.timingSummary()
                    }
                }
                LaunchedEffect(micEnabled, brainRunning, teachingResponseMode, cameraEnabled) {
                    if (!micEnabled || !brainRunning) {
                        liveRecognition = "Микрофон выключен. Для обучения слуху удерживай кнопку записи."
                        liveCueCount = 0
                    } else {
                        liveRecognition = "Микрофон активен только в текущем режиме захвата."
                        while (micEnabled && brainRunning) {
                            val currentCue = NeuroCoreBridge.recentCue()
                            liveSequence = NeuroCoreBridge.recentSequence()
                            liveSpelling = NeuroCoreBridge.recentSpelling()
                            liveCueCount = currentCue.size
                            if (currentCue.isNotEmpty()) {
                                val parts = (if (teachingResponseMode)
                                    NeuroCoreBridge.recallTemporalAssociation(currentCue)
                                else
                                    NeuroCoreBridge.recallTemporalMemory(currentCue)).split("|", limit = 3)
                                val found = parts.getOrNull(0)?.toLongOrNull() ?: 0L
                                val score = parts.getOrNull(1)?.toFloatOrNull() ?: 0f
                                val label = parts.getOrNull(2).orEmpty()
                                val visualParts = if (cameraEnabled)
                                    NeuroCoreBridge.recognizeVisual(currentCue).split("|", limit = 3)
                                else emptyList()
                                val visualId = visualParts.getOrNull(0)?.toLongOrNull() ?: 0L
                                val visualLabel = visualParts.getOrNull(2).orEmpty()
                                val visualText = if (visualId > 0L) " · зрительный образ: «$visualLabel»" else ""
                                val segmentParts = NeuroCoreBridge.recognizeRecentSegment().split("|", limit = 4)
                                val segmentId = segmentParts.getOrNull(0)?.toLongOrNull() ?: 0L
                                val segmentScore = ((segmentParts.getOrNull(1)?.toFloatOrNull() ?: 0f) * 100).toInt()
                                val segmentLabel = segmentParts.getOrNull(2).orEmpty()
                                val segmentText = if (segmentId > 0L) " · акустический фрагмент: «$segmentLabel» ($segmentScore%)" else ""
                                liveRecognition = (if (found > 0L) {
                                    if (teachingResponseMode)
                                        "Выученный ответ: «$label» · сходство временной последовательности \${(score * 100).toInt()}%"
                                    else
                                        "Похоже на «$label» · сходство признаков \${(score * 100).toInt()}%"
                                } else {
                                    if (teachingResponseMode)
                                        "Для этой фразы ещё не обучен ответ · сходство \${(score * 100).toInt()}%"
                                    else
                                        "Новый или пока неизвестный звуковой образ · сходство \${(score * 100).toInt()}%"
                                }) + visualText + segmentText
                            } else {
                                liveRecognition = "Слушаю. Пока не обнаружено достаточно выраженных звуковых признаков."
                            }
                            delay(450)
                        }
                    }
                }
                LaunchedEffect(trainingCapturePending, selectedTab, brainRunning) {
                    if (!trainingCapturePending || selectedTab != 2 || !brainRunning) return@LaunchedEffect
                    while (trainingCapturePending && selectedTab == 2 && brainRunning) {
                        val sampleRevision = NeuroCoreBridge.latestUtteranceRevision()
                        if (sampleRevision > trainingAudioRevision) {
                            trainingAudioPreview = NeuroCoreBridge.latestUtteranceAudio()
                            trainingAudioRevision = sampleRevision
                            cue = NeuroCoreBridge.latestUtteranceCue()
                            val archived = if (trainingAudioPreview.isNotEmpty())
                                runCatching { TrainingAudioArchive.save(this@MainActivity, trainingAudioPreview) }.getOrNull()
                            else null
                            if (trainingAudioPreview.isNotEmpty()) {
                                currentAudioRecordId = archived?.id.orEmpty()
                                audioArchiveRecords = TrainingAudioArchive.list(this@MainActivity)
                                if (archived == null) teachingMessage = "Запись получена, но не удалось записать её в постоянный архив. Проверь свободное место."
                            }
                            teachingMessage = if (trainingAudioPreview.isNotEmpty() && archived != null) "Аудиозапись сохранена в архив. Сейчас покажу распознанный текст." else if (trainingAudioPreview.isNotEmpty()) "Звук получен, но архив не подтвердил сохранение. Повтори запись после проверки хранилища." else "Не удалось получить звуковой фрагмент. Проверь разрешение микрофона и повтори запись."
                            if (trainingAudioPreview.isNotEmpty()) {
                                recognizedSpeechText = "Распознаю произнесённое слово…"
                                recognitionStatus = "Локальная модель GigaAM-v3 обрабатывает сохранённую запись."
                                val audioForRecognition = trainingAudioPreview.copyOf()
                                try {
                                    val recognized = RussianSpeechRecognition.transcribe(applicationContext, audioForRecognition) { status ->
                                        runOnUiThread { recognitionStatus = status }
                                    }
                                    recognizedSpeechText = recognized.ifBlank { "Не удалось уверенно распознать слово." }
                                    currentAudioRecordId.takeIf { it.isNotBlank() }?.let {
                                        TrainingAudioArchive.setTranscript(this@MainActivity, it, recognizedSpeechText)
                                        audioArchiveRecords = TrainingAudioArchive.list(this@MainActivity)
                                    }
                                    recognitionStatus = if (recognized.isBlank()) "Распознавание завершено без результата. Введи письменную форму вручную."
                                        else "Распознано локально моделью GigaAM-v3. Проверь результат и введи правильную форму во втором поле."
                                } catch (error: Exception) {
                                    recognizedSpeechText = "Распознавание недоступно."
                                    recognitionStatus = "Ошибка модели: ${error.message ?: "неизвестная ошибка"}. Можно продолжить ручное обучение."
                                }
                            }
                            trainingCapturePending = false
                            break
                        }
                        if (!trainingRecordingHeld) {
                            delay(900)
                            if (!trainingRecordingHeld && NeuroCoreBridge.latestUtteranceRevision() <= trainingAudioRevision) {
                                trainingCapturePending = false
                                recognizedSpeechText = "Звук не обнаружен."
                                recognitionStatus = "Нажми и удерживай кнопку, произнеси слово, затем отпусти."
                                teachingMessage = "Запись не получена. Попробуй ещё раз."
                                break
                            }
                        } else delay(100)
                    }
                }
                LaunchedEffect(selectedTab) {
                    if (selectedTab != 2 && trainingRecordingHeld) {
                        trainingRecordingHeld = false
                        trainingCapturePending = false
                        NeuroCoreBridge.setPushToTalkCapture(false)
                        stopMic()
                    }
                }
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet(modifier = Modifier.fillMaxHeight().width(320.dp)) {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                ModelProfileDrawerContent(
                                    profiles = modelProfiles,
                                    groups = modelGroups,
                                    activeId = activeModel.id,
                                    modifier = Modifier.weight(1f),
                                    onSelect = switchModel,
                                    onProfilesChanged = {
                                        modelProfiles = ModelProfileStore.profiles(this@MainActivity)
                                        modelGroups = ModelProfileStore.groups(this@MainActivity)
                                    }
                                )
                                HorizontalDivider()
                                TextButton(
                                    onClick = { otherToolsExpanded = !otherToolsExpanded },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (otherToolsExpanded) "▾ Остальные инструменты" else "▸ Остальные инструменты")
                                }
                                if (otherToolsExpanded) {
                                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                        navItems.forEach { item ->
                                            NavigationDrawerItem(
                                                icon = { Text(item.first) },
                                                label = { Text(item.second) },
                                                selected = selectedTab == item.third,
                                                onClick = {
                                                    selectedTab = item.third
                                                    uiScope.launch { drawerState.close() }
                                                },
                                                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                ) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(24.dp)) {
                        if (activeModel.id != ModelProfileStore.DEFAULT_ID) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                IconButton(onClick = {
                                    ModelProfileStore.profiles(this@MainActivity)
                                        .firstOrNull { it.id == ModelProfileStore.DEFAULT_ID }?.let(switchModel)
                                }) { Text("←", style = MaterialTheme.typography.headlineSmall) }
                                Column {
                                    Text(activeModel.name, style = MaterialTheme.typography.titleLarge)
                                    Text("Рабочее пространство модели", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Card(
                                onClick = { uiScope.launch { drawerState.open() } },
                                modifier = Modifier.size(46.dp),
                                shape = androidx.compose.foundation.shape.CircleShape
                            ) {
                                Box(
                                    Modifier.fillMaxSize(),
                                    contentAlignment = androidx.compose.ui.Alignment.Center
                                ) {
                                    Text("☰", style = MaterialTheme.typography.titleLarge)
                                }
                            }
                            Image(
                                painter = painterResource(id = org.neurocore.app.R.drawable.ic_neurocore_brain),
                                contentDescription = "Логотип NeuroCore — светящийся нейронный мозг",
                                modifier = Modifier.size(54.dp),
                                contentScale = ContentScale.Fit
                            )
                            Column(Modifier.weight(1f)) {
                                Text(if (activeModel.id == ModelProfileStore.DEFAULT_ID) "NeuroCore" else activeModel.name, style = MaterialTheme.typography.headlineMedium,
                                    color = MaterialTheme.colorScheme.onBackground)
                                Text("Твой виртуальный мозг", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                                Text(if (darkTheme) "Тёмная" else "Светлая",
                                    style = MaterialTheme.typography.labelSmall)
                                Switch(checked = darkTheme, onCheckedChange = { enabled ->
                                    darkTheme = enabled
                                    getSharedPreferences("neurocore_ui", android.content.Context.MODE_PRIVATE)
                                        .edit().putBoolean("dark_theme", enabled).apply()
                                })
                            }
                        }
                        if (selectedTab == 0) {
                            Card(
                                Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = if (darkTheme) Color(0xFF101A3A) else Color(0xFFEAF1FF)),
                                shape = MaterialTheme.shapes.extraLarge
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Image(
                                        painter = painterResource(id = org.neurocore.app.R.drawable.ic_neurocore_brain),
                                        contentDescription = "Нейронный мозг NeuroCore",
                                        modifier = Modifier.size(118.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                        Text(if (brainRunning) "● Мозг активен" else "○ Мозг остановлен",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (brainRunning) Color(0xFF08B86A) else MaterialTheme.colorScheme.onSurface)
                                        Text("Твой виртуальный мозг", style = MaterialTheme.typography.bodySmall)
                                        Text(if (micEnabled) "Слуховой вход включён" else "Ожидает обучения",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary)
                                    }
                                }
                            }
                            Card(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.fillMaxWidth().padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text("Состояние мозга", style = MaterialTheme.typography.titleLarge)
                                    Text("Экспериментальный искусственный мозг")
                                    Text(if (brainRunning) "Мозг работает" else "Мозг остановлен")
                                    Text(engineStatus)
                                    Text("Первое обучение не требует текста: включи слух и оставь NeuroCore воспринимать звуки. После каждой завершённой фразы он автоматически сохраняет компактные акустические последовательности. Подпись, букву или слово можно добавить позже — это необязательная подсказка.")
                                    OutlinedButton(
                                        onClick = { requestMic() },
                                        enabled = !micEnabled,
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(if (micEnabled) "Микрофон уже включён" else "Начать обучение — включить микрофон") }
                                }
                            }
                            Text("Возможности NeuroCore", style = MaterialTheme.typography.titleLarge)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Card(onClick = { selectedTab = 2 }, modifier = Modifier.weight(1f)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text("🎓", style = MaterialTheme.typography.headlineSmall)
                                        Text("Обучение", style = MaterialTheme.typography.titleSmall)
                                        Text("Учись с нуля", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Card(onClick = { selectedTab = 2 }, modifier = Modifier.weight(1f)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text("♫", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                                        Text("Слух", style = MaterialTheme.typography.titleSmall)
                                        Text("Распознавание звука", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Card(onClick = { selectedTab = 3 }, modifier = Modifier.weight(1f)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text("▤", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                                        Text("Память", style = MaterialTheme.typography.titleSmall)
                                        Text("Выученные знания", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Card(onClick = { selectedTab = 4 }, modifier = Modifier.weight(1f)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text("⌘", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.secondary)
                                        Text("Сеть", style = MaterialTheme.typography.titleSmall)
                                        Text("Нейронные связи", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Card(onClick = { selectedTab = 5 }, modifier = Modifier.weight(1f)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text("〰", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                                        Text("Голос", style = MaterialTheme.typography.titleSmall)
                                        Text("Синтез звука", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Card(onClick = { selectedTab = 1 }, modifier = Modifier.weight(1f)) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text("⚙", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.secondary)
                                        Text("Настройки", style = MaterialTheme.typography.titleSmall)
                                        Text("Параметры и защита", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        if (selectedTab == 1) {
                            Card(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.fillMaxWidth().padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                            if (storageMessage.isNotBlank()) Text(storageMessage, style = MaterialTheme.typography.bodySmall)
                            Text("Защита обученной памяти", style = MaterialTheme.typography.titleMedium)
                            Text("Обновление поверх установленного приложения сохраняет внутренние данные. На случай переустановки периодически экспортируй копию обучения в выбранное место.")
                            OutlinedButton(
                                onClick = { exportBrainBackup.launch("NeuroCore-backup.ncr") },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Экспортировать резервную копию") }
                            OutlinedButton(
                                onClick = { importBrainBackup.launch(arrayOf("*/*")) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Восстановить резервную копию") }
                            if (backupStatus.isNotBlank()) Text(backupStatus, style = MaterialTheme.typography.bodySmall)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Зрительный вход — камера")
                                Switch(cameraEnabled, onCheckedChange = { if (it) { showCameraWindow = true; requestCamera() } else { showCameraWindow = false; stopCamera() } })
                            }
                            Text(cameraStatus, style = MaterialTheme.typography.bodySmall)
                            if (cameraEnabled) {
                                OutlinedButton(onClick = { showCameraWindow = true }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Открыть живое изображение камеры")
                                }
                            }
                            Text("При включённой камере NeuroCore автоматически запоминает редкие низкоуровневые зрительные образцы без названий. Позже можно подписать выбранную область вручную. Камера не записывает фото или видео.", style = MaterialTheme.typography.bodySmall)
                            Text("Выделенные визуальные области и треки", style = MaterialTheme.typography.titleMedium)
                            Text(visualRegionText, style = MaterialTheme.typography.bodySmall)
                            OutlinedTextField(value = visualTrackInput, onValueChange = { visualTrackInput = it.filter(Char::isDigit) },
                                label = { Text("ID визуального трека") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = visualRegionLabel, onValueChange = { visualRegionLabel = it },
                                label = { Text("Название выделенной области") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedButton(onClick = {
                                val track = visualTrackInput.toLongOrNull() ?: 0L
                                val id = if (visualRegionLabel.isNotBlank()) NeuroCoreBridge.teachVisualRegion(visualRegionLabel.trim(), track) else 0L
                                val saved = id > 0L && BrainStateStore.save(this@MainActivity)
                                storageMessage = BrainStateStore.status(this@MainActivity)
                                teachingMessage = if (saved) "Визуальная область обучена как «" + visualRegionLabel.trim() + "» (№" + id + ")."
                                    else "Не удалось обучить область: проверь ID активного трека и подпись."
                            }, enabled = cameraEnabled && visualTrackInput.isNotBlank() && visualRegionLabel.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()) { Text("Обучить выделенную визуальную область") }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Слуховой вход — микрофон")
                                Switch(micEnabled, onCheckedChange = { if (it) requestMic() else stopMic() })
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Самостоятельное произнесение")
                                Switch(selfSpeechEnabled, onCheckedChange = { enabled ->
                                    selfSpeechEnabled = enabled
                                    val action = if (enabled) BrainService.SELF_SPEECH_ON else BrainService.SELF_SPEECH_OFF
                                    ContextCompat.startForegroundService(this@MainActivity,
                                        Intent(this@MainActivity, BrainService::class.java).setAction(action))
                                })
                            }
                            Text("Когда самостоятельная речь включена, NeuroCore может впервые попробовать воспроизвести акустическую единицу после трёх похожих наблюдений. Во время воспроизведения микрофон кратко приостанавливается, чтобы не заучивать собственное эхо.", style = MaterialTheme.typography.bodySmall)
                            Button(onClick = { if (brainRunning) stopBrain() else startBrain() }, modifier = Modifier.fillMaxWidth()) {
                                Text(if (brainRunning) "Полностью выключить мозг" else "Запустить мозг")
                            }
                            HorizontalDivider()
    
                                }
                            }
                        }
                        if (selectedTab == 2) {
                            Card(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.fillMaxWidth().padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                            Text("Запись и обучение слуха", style = MaterialTheme.typography.titleLarge)
                            Text("Запись работает только пока ты удерживаешь кнопку. Как только отпускаешь её, микрофон останавливается, фрагмент сохраняется и распознаётся. Без нового нажатия запись не возобновляется.")
                            Text(
                                when {
                                    trainingRecordingHeld -> "Идёт запись… удерживай кнопку и говори."
                                    trainingCapturePending -> "Останавливаю микрофон и сохраняю запись…"
                                    trainingAudioPreview.isNotEmpty() -> "Запись сохранена. Микрофон выключен."
                                    else -> "Ожидаю нажатия и удерживания кнопки."
                                },
                                style = MaterialTheme.typography.labelMedium
                            )
                            Box(
                                contentAlignment = androidx.compose.ui.Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(ButtonDefaults.shape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .pointerInput(selectedTab) {
                                        detectTapGestures(onPress = {
                                            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                                permissionRequestedForTraining = true
                                                micPermission.launch(Manifest.permission.RECORD_AUDIO)
                                                recognitionStatus = "Разреши доступ к микрофону, затем снова нажми и удерживай кнопку."
                                                return@detectTapGestures
                                            }
                                            trainingAudioRevision = NeuroCoreBridge.latestUtteranceRevision()
                                            trainingCapturePending = true
                                            trainingRecordingHeld = true
                                            recognizedSpeechText = "Запись ещё не завершена."
                                            recognitionStatus = "Запускаю микрофон…"
                                            teachingMessage = "Удерживай кнопку и произнеси звук или букву."
                                            NeuroCoreBridge.setPushToTalkCapture(true)
                                            startWithMicrophone()
                                            try {
                                                tryAwaitRelease()
                                            } finally {
                                                trainingRecordingHeld = false
                                                NeuroCoreBridge.setPushToTalkCapture(false)
                                                stopMic()
                                                recognitionStatus = "Кнопка отпущена. Проверяю и сохраняю полученный звук…"
                                            }
                                        })
                                    }
                                    .padding(vertical = 16.dp, horizontal = 12.dp)
                            ) {
                                Text(
                                    if (trainingRecordingHeld) "Отпусти кнопку, чтобы сохранить" else "Удерживай, чтобы записать",
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                            val hasTrainingRecording = trainingAudioPreview.isNotEmpty()
                            val recordingDurationMs = trainingAudioPreview.size * 1000L / 16000L

                            // Отдельное меню №1: оригинальная аудиозапись и её прослушивание.
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("1. Моя аудиозапись", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        if (hasTrainingRecording) "Запись сохранена · ${"%.2f".format(recordingDurationMs / 1000.0)} сек. · моно · 16 кГц"
                                        else "Здесь появится оригинальная запись после того, как ты произнесёшь звук и отпустишь кнопку записи.",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    OutlinedButton(
                                        enabled = hasTrainingRecording && !trainingAudioPlaying,
                                        onClick = {
                                            val sampleCopy = trainingAudioPreview.copyOf()
                                            uiScope.launch {
                                                trainingAudioPlaying = true
                                                try {
                                                    withContext(Dispatchers.IO) {
                                                        val track = AudioTrack.Builder()
                                                            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                                                            .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                                                            .setBufferSizeInBytes(sampleCopy.size * 2)
                                                            .setTransferMode(AudioTrack.MODE_STATIC)
                                                            .build()
                                                        try {
                                                            track.write(sampleCopy, 0, sampleCopy.size, AudioTrack.WRITE_BLOCKING)
                                                            track.play()
                                                            delay(sampleCopy.size * 1000L / 16000L + 120L)
                                                            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
                                                        } finally { track.release() }
                                                    }
                                                } finally { trainingAudioPlaying = false }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(if (trainingAudioPlaying) "Воспроизведение…" else "Прослушать мою запись") }
                                    if (hasTrainingRecording) {
                                        Text("Запись №$trainingAudioRevision · ${trainingAudioPreview.size} отсчётов", style = MaterialTheme.typography.bodySmall)
                                        Text("NeuroCore получает исходный звуковой сигнал и ${cue.size} импульсных признаков.", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }

                            // Отдельное меню №2: текстовое представление той же записи от GigaAM-v3.
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("2. Что я произнёс (распознавание буквами)", style = MaterialTheme.typography.titleMedium)
                                    OutlinedTextField(
                                        value = if (hasTrainingRecording || trainingCapturePending || trainingRecordingHeld) recognizedSpeechText else "После записи модель преобразует произнесённую речь в текст, и он появится здесь.",
                                        onValueChange = {},
                                        readOnly = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("Распознанный текст — только просмотр") },
                                        supportingText = { Text(recognitionStatus) }
                                    )
                                    Text("Текст выводится моделью GigaAM-v3 из этой записи. Он не подменяет звуковой образ, на котором учится NeuroCore.", style = MaterialTheme.typography.bodySmall)
                                }
                            }

                            // Поле и кнопка всегда остаются на экране. Кнопка активируется
                            // только когда получен новый звуковой образ текущей записи.
                            OutlinedTextField(
                                value = writtenForm,
                                onValueChange = { writtenForm = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Введи правильную письменную форму произнесённого звука") }
                            )
                            Button(
                                onClick = {
                                    val correctForm = writtenForm.trim()
                                    val latestCue = NeuroCoreBridge.latestUtteranceCue()
                                    cue = latestCue
                                    if (trainingAudioPreview.isEmpty()) {
                                        teachingMessage = "Сначала произнеси звук и дождись результата записи."
                                    } else if (correctForm.isBlank()) {
                                        teachingMessage = "Впиши правильное написание."
                                    } else if (latestCue.isEmpty()) {
                                        teachingMessage = "Для последней записи пока нет импульсного образа. Повтори запись."
                                    } else if (qwenTrainingBusy) {
                                        teachingMessage = "Qwen уже готовит план обучения."
                                    } else if (!OfflineTeacherModelManager.get(applicationContext).state.value.ready) {
                                        qwenTrainingStatus = "Qwen сейчас не запущен. Открой «Ресурсы» и нажми «Запустить Qwen»."
                                        teachingMessage = "Запусти Qwen отдельно в меню «Ресурсы», затем вернись сюда и нажми «Обучить». Запись сохранена."
                                    } else {
                                        qwenTrainingBusy = true
                                        qwenTrainingStatus = "Qwen готовит учебное объяснение…"
                                        uiScope.launch {
                                            try {
                                                val teacher = OfflineTeacherModelManager.get(applicationContext)
                                                val planText = teacher.generateAuditoryTrainingPlan(
                                                        correctForm,
                                                        recognizedSpeechText,
                                                        latestCue.size,
                                                        trainingAudioPreview.size * 1000L / 16000L
                                                    )
                                                    val plan = org.json.JSONObject(planText.substring(planText.indexOf('{').coerceAtLeast(0), planText.lastIndexOf('}') + 1))
                                                    if (!plan.optBoolean("ready", false)) {
                                                        throw IllegalStateException("Qwen не подтвердил готовность плана обучения.")
                                                    }
                                                    val repetitions = plan.optInt("recommended_repetitions", 2).coerceIn(1, 5)
                                                    qwenTrainingStatus = "План готов. NeuroCore самостоятельно закрепляет исходный акустический образ ($repetitions повторения)…"
                                                    teacher.setTrainingProgress("Передаю план в импульсное ядро NeuroCore.")
                                                    var soundId = 0L
                                                    var memoryId = 0L
                                                    repeat(repetitions) {
                                                        soundId = NeuroCoreBridge.teachRecentSegment(correctForm, correctForm)
                                                        memoryId = NeuroCoreBridge.teachTemporalMemory(correctForm, latestCue)
                                                    }
                                                    val saved = (soundId > 0L || memoryId > 0L) && BrainStateStore.save(this@MainActivity)
                                                    storageMessage = BrainStateStore.status(this@MainActivity)
                                                    if (saved) {
                                                        currentAudioRecordId.takeIf { it.isNotBlank() }?.let {
                                                            TrainingAudioArchive.setLabel(this@MainActivity, it, correctForm)
                                                        }
                                                        audioArchiveRecords = TrainingAudioArchive.list(this@MainActivity)
                                                        LanguageAudioProgress.record(this@MainActivity, correctForm)
                                                        val note = plan.optString("teacher_note").take(180)
                                                        val letterSteps = plan.optString("letter_sound_steps").take(500)
                                                        val pronunciation = plan.optString("pronunciation_guide").take(350)
                                                        qwenTrainingStatus = listOf(note, letterSteps, pronunciation).filter { it.isNotBlank() }.joinToString("\n")
                                                        teachingMessage = "Обучение завершено. NeuroCore сохранил «$correctForm» вместе с акустическим образцом в собственной долговременной памяти. Qwen подготовил разбор написания и произношения. Акустическая память №$soundId."
                                                        qwenTrainingStatus = listOf(
                                                            "Qwen подготовил разбор; NeuroCore сохранил обучение независимо.",
                                                            note,
                                                            letterSteps,
                                                            pronunciation
                                                        ).filter { it.isNotBlank() }.joinToString("\n")
                                                        teacher.setTrainingProgress("Пример «$correctForm» закреплён в NeuroCore.")
                                                    } else {
                                                        teachingMessage = "Не удалось подтвердить сохранение обучения. Запись и правильная форма оставлены для повторной попытки."
                                                    }
                                            } catch (error: Exception) {
                                                qwenTrainingStatus = "Ошибка Qwen: ${error.message ?: "неизвестная ошибка"}"
                                                teachingMessage = "Qwen не завершил подготовку. NeuroCore не получил ложное подтверждение обучения; аудиозапись осталась в архиве."
                                            } finally {
                                                qwenTrainingBusy = false
                                            }
                                        }
                                    }
                                },
                                enabled = trainingAudioPreview.isNotEmpty() && cue.isNotEmpty() && writtenForm.isNotBlank() && !trainingAudioPlaying && !trainingCapturePending && !trainingRecordingHeld && !qwenTrainingBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (qwenTrainingBusy) "Qwen обучает…" else "Обучить NeuroCore этому звуку") }
                            Text("Модель распознавания лишь показывает свою версию. NeuroCore обучается только после твоего нажатия «Обучить» и получает исходный звуковой образ вместе с введённой тобой письменной формой.", style = MaterialTheme.typography.bodyMedium)
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("3. Отдельный учитель Qwen", style = MaterialTheme.typography.titleMedium)
                                    Text(qwenTrainingStatus, style = MaterialTheme.typography.bodySmall)
                                    if (qwenTrainingBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    Text("Qwen готовит учебный план и число закреплений. Сам звуковой образ обрабатывает NeuroCore; распознанный текст не подменяет аудио.", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Text("Удерживай кнопку на протяжении всего произнесения. Паузы внутри удерживания не завершают запись; её завершает только отпускание кнопки.")
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Хранилище аудиозаписей", style = MaterialTheme.typography.titleMedium)
                                    Text("Все оригинальные записи хранятся отдельно от памяти NeuroCore бессрочно. Они удаляются только вручную.", style = MaterialTheme.typography.bodySmall)
                                    Text("Записей в архиве: ${audioArchiveRecords.size}")
                                    OutlinedButton(
                                        enabled = audioArchiveRecords.any { it.label.isNotBlank() } && !qwenTrainingBusy,
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = {
                                            uiScope.launch {
                                                qwenTrainingBusy = true
                                                try {
                                                    val labeled = audioArchiveRecords.filter { it.label.isNotBlank() }
                                                    var restored = 0
                                                    labeled.forEachIndexed { index, record ->
                                                        qwenTrainingStatus = "Восстановление обучения без Qwen: ${index + 1}/${labeled.size} — ${record.label}"
                                                        val samples = withContext(Dispatchers.IO) { TrainingAudioArchive.read(this@MainActivity, record) }
                                                        NeuroCoreBridge.setPushToTalkCapture(true)
                                                        samples.indices.step(320).forEach { offset ->
                                                            val end = minOf(offset + 320, samples.size)
                                                            val frame = FloatArray(end - offset) { samples[offset + it] / 32768.0f }
                                                            NeuroCoreBridge.processAudioFrame(frame, frame.size)
                                                        }
                                                        NeuroCoreBridge.setPushToTalkCapture(false)
                                                        val replayCue = NeuroCoreBridge.latestUtteranceCue()
                                                        if (replayCue.isNotEmpty()) {
                                                            val sound = NeuroCoreBridge.teachRecentSegment(record.label, record.label)
                                                            val temporal = NeuroCoreBridge.teachTemporalMemory(record.label, replayCue)
                                                            if (sound > 0L || temporal > 0L) restored++
                                                        }
                                                    }
                                                    val saved = restored > 0 && BrainStateStore.save(this@MainActivity)
                                                    storageMessage = BrainStateStore.status(this@MainActivity)
                                                    teachingMessage = if (saved) "Восстановление завершено без Qwen: NeuroCore повторно обработал $restored из ${labeled.size} подписанных записей и сохранил память."
                                                        else "Не удалось восстановить обучающие данные. Исходные аудиозаписи остались в архиве."
                                                    qwenTrainingStatus = "Повторное обучение по архиву выполняется самим NeuroCore, без вызова Qwen."
                                                } catch (error: Exception) {
                                                    teachingMessage = "Ошибка восстановления: ${error.message ?: "неизвестная ошибка"}"
                                                } finally {
                                                    qwenTrainingBusy = false
                                                }
                                            }
                                        }
                                    ) { Text("Восстановить обучение по архиву без Qwen") }
                                    audioArchiveRecords.forEach { record ->
                                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                (record.label.ifBlank { "Без подписи" }) + " · " +
                                                    String.format("%.2f", record.durationMs / 1000.0) + " сек. · " +
                                                    java.text.DateFormat.getDateTimeInstance().format(java.util.Date(record.createdAt)),
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    modifier = Modifier.weight(1f),
                                                    enabled = !trainingAudioPlaying,
                                                    onClick = {
                                                        uiScope.launch {
                                                            trainingAudioPlaying = true
                                                            try {
                                                                val samples = withContext(Dispatchers.IO) { TrainingAudioArchive.read(this@MainActivity, record) }
                                                                withContext(Dispatchers.IO) {
                                                                    val track = AudioTrack.Builder()
                                                                        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                                                                        .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                                                                        .setBufferSizeInBytes(samples.size * 2)
                                                                        .setTransferMode(AudioTrack.MODE_STATIC).build()
                                                                    try {
                                                                        track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                                                                        track.play()
                                                                        delay(samples.size * 1000L / 16000L + 120L)
                                                                        if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
                                                                    } finally { track.release() }
                                                                }
                                                            } finally { trainingAudioPlaying = false }
                                                        }
                                                    }
                                                ) { Text("Прослушать") }
                                                OutlinedButton(
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        if (TrainingAudioArchive.delete(this@MainActivity, record.id)) {
                                                            audioArchiveRecords = TrainingAudioArchive.list(this@MainActivity)
                                                            if (currentAudioRecordId == record.id) currentAudioRecordId = ""
                                                        }
                                                    }
                                                ) { Text("Удалить") }
                                            }
                                        }
                                    }
                                }
                            }
                            Text("Активных слуховых и зрительных признаков: $liveCueCount (до 512)",
                                style = MaterialTheme.typography.bodySmall)
                            HorizontalDivider()
                            Text("Обучение слуховой памяти", style = MaterialTheme.typography.titleLarge)
                            Text("Произнеси один звук, букву или слово и дождись появления записи. Прослушай именно тот фрагмент, который будет передан в обучение. Затем впиши его письменную форму и сам нажми «Обучить». До нажатия кнопки звуковой образ не связывается с этим словом.")
                            OutlinedButton(
                                onClick = {
                                    cue = NeuroCoreBridge.recentCue()
                                    teachingMessage = if (cue.isEmpty()) "Пока нет выраженного слухового образа. Проверь микрофон и произнеси слово ещё раз."
                                        else "Собрано признаков отдельного произнесения: ${cue.size}. Если слово было произнесено вместе с другими, повтори его отдельно."
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Обновить слуховой образ") }
                            Text("Признаков в образе: ${cue.size}")
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { teachingResponseMode = false }) {
                                    Text(if (!teachingResponseMode) "✓ Учить слово" else "Учить слово")
                                }
                                OutlinedButton(onClick = { teachingResponseMode = true }) {
                                    Text(if (teachingResponseMode) "✓ Учить ответ" else "Учить ответ")
                                }
                            }
                            Text(
                                if (teachingResponseMode)
                                    "Режим ассоциации: произнеси фразу-вопрос или сигнал, а в поле ниже введи ответ, которому ты обучаешь мозг. Ответ сохраняется как пользовательское знание, а не берётся из готового словаря. Если камера включена, к звуковой последовательности добавляется текущий зрительный образ."
                                else
                                    "Режим обучения с нуля: произнеси отдельный звук, слог или слово и введи его подпись. Никаких заранее загруженных слов нет. Временной порядок звуковых кадров сохраняется. Автоматического деления непрерывной речи на фонемы пока нет. При включённой камере к образу добавляются визуальные признаки."
                            )
                            if (teachingResponseMode) {
                                OutlinedTextField(value = teachingLabel, onValueChange = { teachingLabel = it }, label = { Text("Как NeuroCore должен ответить?") }, singleLine = false, maxLines = 3, modifier = Modifier.fillMaxWidth())
                            }
                            if (teachingResponseMode) Button(
                                onClick = {
                                    val label = teachingLabel.trim()
                                    if (teachingResponseMode && label.isEmpty()) {
                                        teachingMessage = "Для обучения ответа введи сам ответ. Обычное слуховое обучение текста не требует."
                                    } else if (teachingResponseMode && cue.isEmpty()) {
                                        teachingMessage = "Для ассоциации ответа сначала произнеси сигнал или фразу."
                                    } else if (!teachingResponseMode && writtenForm.isBlank()) {
                                        teachingMessage = "Сначала впиши письменную форму произнесённого звука или слова."
                                    } else if (!teachingResponseMode && trainingAudioPreview.isEmpty()) {
                                        teachingMessage = "Сначала произнеси звук или слово и дождись появления записи для проверки."
                                    } else if (cue.isEmpty()) {
                                        teachingMessage = "Сначала обнови слуховой образ после произнесения звука."
                                    } else {
                                        val effectiveLabel = if (teachingResponseMode) label else writtenForm.trim()
                                        // The user explicitly pairs the reviewed recording with its written form.
                                        val soundId = if (teachingResponseMode) 0L else
                                            NeuroCoreBridge.teachRecentSegment(effectiveLabel, writtenForm.trim())
                                        val id = if (teachingResponseMode) NeuroCoreBridge.teachTemporalAssociation(effectiveLabel, cue)
                                            else NeuroCoreBridge.teachTemporalMemory(effectiveLabel, cue)
                                        teachingMessage = if (id > 0L || soundId > 0L) {
                                            cue = intArrayOf()
                                            memorySummary = NeuroCoreBridge.memorySummary()
                                            val persisted = BrainStateStore.save(this@MainActivity)
                                            if (persisted && !teachingResponseMode) {
                                                trainingAudioPreview = shortArrayOf()
                                                                    recognizedSpeechText = "Ожидаю новую аудиозапись."
                                                recognitionStatus = "Предыдущая запись обучена и очищена."
                                                NeuroCoreBridge.clearLatestUtteranceAudio()
                                                NeuroCoreBridge.clearCue()
                                            }
                                            if (persisted && soundId > 0L) {
                                                LanguageAudioProgress.record(this@MainActivity, effectiveLabel)
                                            }
                                            storageMessage = BrainStateStore.status(this@MainActivity)
                                            if (!persisted) {
                                                "Обучение принято в памяти процесса, но резервное сохранение не подтвердилось. Не закрывай приложение; проверь хранилище."
                                            } else if (teachingResponseMode) {
                                                "Последовательность звуковых признаков → ответ сохранена в темпоральной памяти №" + id + ". Повтори исходную фразу для проверки."
                                            } else if (id > 0L && soundId > 0L) {
                                                "Сохранены нейронный энграм №" + id + ", акустическая последовательность №" + soundId +
                                                    " и письменная форма «" + writtenForm.trim().ifBlank { "не задана" } + "». Повтори звук для укрепления."
                                            } else if (id > 0L) {
                                                "Нейронный образ №" + id + " сохранён. Акустический фрагмент не выделился — повтори произнесение и обучи последний фрагмент отдельно."
                                            } else {
                                                "Акустический образ №" + soundId + " сохранён; письменная форма " + (if (writtenForm.isBlank()) "не задавалась" else "сохранена") + ", но нейронный энграм не создался."
                                            }
                                        } else "Не удалось создать память. Убедись, что нативное ядро доступно и образ не пуст."
                                    }
                                },
                                enabled = teachingResponseMode,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (teachingResponseMode) "Запомнить фразу и ответ" else "Обучить") }
                            OutlinedButton(
                                onClick = {
                                    val parts = (if (teachingResponseMode) NeuroCoreBridge.recallTemporalAssociation(cue) else NeuroCoreBridge.recallTemporalMemory(cue)).split("|", limit = 3)
                                    val found = parts.getOrNull(0)?.toLongOrNull() ?: 0L
                                    val confidence = ((parts.getOrNull(1)?.toFloatOrNull() ?: 0f) * 100).toInt()
                                    val label = parts.getOrNull(2).orEmpty()
                                    teachingMessage = if (found > 0L) "Возможное совпадение: «$label» (память №$found), сходство ${if (teachingResponseMode) "временной последовательности" else "признаков"} $confidence%. Это экспериментальная оценка, а не понимание слова."
                                        else "Уверенного совпадения нет. Лучшее сходство: $confidence%. NeuroCore пока не знает этот образ — можно обучить его."
                                },
                                enabled = cue.isNotEmpty(),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Проверить знакомую память") }
                            OutlinedButton(
                                onClick = {
                                    NeuroCoreBridge.clearCue()
                                    cue = intArrayOf()
                                    teachingMessage = "Окно слухового образа очищено. Произнеси новый пример."
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Очистить слуховой образ") }
                            Text("Автоматически выделенных акустических фрагментов: ${NeuroCoreBridge.recentSegmentStatus()}")
                            OutlinedButton(onClick = {
                                val label = teachingLabel.trim()
                                val id = if (label.isNotEmpty()) NeuroCoreBridge.teachRecentSegment(label, writtenForm.trim().ifBlank { label }) else 0L
                                val saved = id > 0L && BrainStateStore.save(this@MainActivity)
                                if (saved) LanguageAudioProgress.record(this@MainActivity, label)
                                storageMessage = BrainStateStore.status(this@MainActivity)
                                teachingMessage = if (saved) "Акустический образ и импульсная связь со словом «${writtenForm.trim().ifBlank { label }}» обучены (№$id). Граница найдена по изменению акустических признаков, а не гарантированно по фонеме."
                                    else "Нет готового фрагмента. Включи микрофон, произнеси звук и сделай паузу."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Обучить последний выделенный фрагмент") }
                            HorizontalDivider()
                            if (cameraEnabled) {
                                OutlinedButton(onClick = {
                                    val label = teachingLabel.trim()
                                    val id = if (label.isNotEmpty() && cue.isNotEmpty()) NeuroCoreBridge.teachVisual(label, cue) else 0L
                                    val saved = id > 0L && BrainStateStore.save(this@MainActivity)
                                    storageMessage = BrainStateStore.status(this@MainActivity)
                                    teachingMessage = if (saved) "Текущий визуальный дескриптор сохранён как «$label» (№$id). Это низкоуровневый образ, не распознавание объекта."
                                        else "Не удалось обучить визуальный образ: включи камеру, обнови слуховой образ и введи подпись."
                                }, enabled = cue.isNotEmpty() && teachingLabel.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                                    Text("Обучить текущий визуальный образ")
                                }
                            }
                            Text("Обучение последовательностям знакомых слов", style = MaterialTheme.typography.titleLarge)
                            Text("Произнеси минимум два уже обученных звука/слова по очереди с паузами, затем задай смысл всей последовательности.")
                            OutlinedTextField(value = phraseMeaning, onValueChange = { phraseMeaning = it },
                                label = { Text("Значение последовательности") }, modifier = Modifier.fillMaxWidth())
                            OutlinedButton(onClick = {
                                val id = if (phraseMeaning.isNotBlank()) NeuroCoreBridge.teachRecentPhrase(phraseMeaning.trim()) else 0L
                                val saved = id > 0L && BrainStateStore.save(this@MainActivity)
                                storageMessage = BrainStateStore.status(this@MainActivity)
                                teachingMessage = if (saved) "Последовательность сохранена как пользовательская фраза №$id."
                                    else "Не удалось обучить фразу: нужны минимум два уже знакомых слова и их отдельные произнесения."
                            }, enabled = phraseMeaning.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                                Text("Обучить последовательность последних слов")
                            }
                            OutlinedButton(onClick = {
                                val parts = NeuroCoreBridge.recognizeRecentPhrase().split("|", limit = 3)
                                val id = parts.getOrNull(0)?.toLongOrNull() ?: 0L
                                val score = ((parts.getOrNull(1)?.toFloatOrNull() ?: 0f) * 100).toInt()
                                val meaning = parts.getOrNull(2).orEmpty()
                                teachingMessage = if (id > 0L) "Выученная последовательность: «$meaning» (№$id), сходство $score%."
                                    else "Текущая последовательность ещё не совпадает с обученной фразой."
                            }, modifier = Modifier.fillMaxWidth()) {
                                Text("Проверить последние слова как фразу")
                            }
                            HorizontalDivider()
    
                                }
                            }
                        }
                        if (selectedTab == 3) {
                            Card(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.fillMaxWidth().padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                            Text("Обучение многоходовому диалогу", style = MaterialTheme.typography.titleLarge)
                            Text("Каждый ход связан с выбранным родительским ходом. Можно продолжать разные ветви или вернуться к корню (0). Это память контекста, а не свободное рассуждение.")
                            Text("Текущий родительский ход: ${dialogueContextDisplay}")
                            OutlinedTextField(value = dialogueContextInput, onValueChange = { dialogueContextTouched = true; dialogueContextInput = it.filter(Char::isDigit) },
                                label = { Text("ID родительского хода (0 — корень)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    val id = dialogueContextInput.toLongOrNull()
                                    val changed = id != null && BrainStateStore.persistDialogueContext(this@MainActivity, id)
                                    if (changed) {
                                        dialogueContextDisplay = id!!
                                        dialogueContextTouched = false
                                        teachingMessage = "Контекст переключён на ход №$id."
                                    } else teachingMessage = "Такого хода нет. Введи существующий ID или 0."
                                }, modifier = Modifier.weight(1f)) { Text("Выбрать ветку") }
                                OutlinedButton(onClick = {
                                    BrainStateStore.persistDialogueContext(this@MainActivity, 0L)
                                    dialogueContextDisplay = 0L
                                    dialogueContextInput = "0"
                                    dialogueContextTouched = false
                                    teachingMessage = "Контекст сброшен к корню диалога."
                                }, modifier = Modifier.weight(1f)) { Text("Сбросить") }
                            }
                            Text("Текущий звук ищется только среди ответов, привязанных к выбранному родительскому ходу. Для нового ответвления выбери другой ID.")
                            OutlinedTextField(value = dialogueUserText, onValueChange = { dialogueUserText = it },
                                label = { Text("Текст текущего хода пользователя") }, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = dialogueResponse, onValueChange = { dialogueResponse = it },
                                label = { Text("Ответ, которому нужно обучить") }, modifier = Modifier.fillMaxWidth())
                            OutlinedButton(enabled = !dialogueLearning, onClick = {
                                if (!dialogueLearning && dialogueUserText.isNotBlank() && dialogueResponse.isNotBlank()) {
                                    dialogueLearning = true
                                    val promptSnapshot = dialogueUserText.trim()
                                    val responseSnapshot = dialogueResponse.trim()
                                    uiScope.launch {
                                        val textLearned = withContext(Dispatchers.IO) { characterModel.teach(promptSnapshot, responseSnapshot) }
                                        val id = withContext(Dispatchers.IO) { NeuroCoreBridge.teachRecentDialogue(promptSnapshot, responseSnapshot) }
                                        val neuralSaved = id > 0L && withContext(Dispatchers.IO) { BrainStateStore.save(this@MainActivity) }
                                        storageMessage = BrainStateStore.status(this@MainActivity)
                                        if (id > 0L) {
                                            dialogueContextDisplay = NeuroCoreBridge.dialogueContext()
                                            dialogueContextInput = dialogueContextDisplay.toString()
                                        }
                                        teachingMessage = when {
                                            textLearned && id > 0L && neuralSaved -> "Пример записан в языковую модель и нейронную память; ход №$id."
                                            textLearned && id > 0L -> "Языковая модель обучена, но сохранение нейронной памяти не подтвердилось: ${BrainStateStore.status(this@MainActivity)}"
                                            textLearned -> "Пример записан в символьную языковую модель. Для отдельной звуковой ветви нужно обучить соответствующий звук."
                                            else -> "Не удалось сохранить языковой пример. Проверь заполнение и лимит модели."
                                        }
                                        dialogueLearning = false
                                    }
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text(if (dialogueLearning) "Обучение…" else "Запомнить ход диалога") }
                            OutlinedButton(onClick = {
                                val textMatch = if (dialogueUserText.isNotBlank())
                                    NeuroCoreBridge.recallDialogueText(dialogueUserText.trim()) else "0|0|"
                                val parts = (if (textMatch.substringBefore("|") != "0") textMatch
                                    else NeuroCoreBridge.recallRecentDialogue()).split("|", limit = 3)
                                val id = parts.getOrNull(0)?.toLongOrNull() ?: 0L
                                val learnedResponse = parts.getOrNull(2).orEmpty()
                                val response = if (id > 0L) learnedResponse else characterModel.generate(dialogueUserText.trim())
                                teachingMessage = if (response.isNotBlank()) "Ответ NeuroCore: $response"
                                    else "Пока нет подходящего обученного ответа. Добавь пример в языковую модель."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Вспомнить следующий ответ") }
                            Text(teachingMessage, style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(
                                onClick = { memorySummary = NeuroCoreBridge.memorySummary() },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Показать выученные воспоминания") }
                            if (memorySummary.isNotBlank()) {
                                Text("Браузер памяти", style = MaterialTheme.typography.titleMedium)
                                OutlinedTextField(
                                    value = memorySearch,
                                    onValueChange = { memorySearch = it; memoryPage = 0 },
                                    label = { Text("Поиск по ID, подписи или типу записи") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                val filteredEntries = memorySummary.lineSequence()
                                    .filter { memorySearch.isBlank() || it.contains(memorySearch, ignoreCase = true) }
                                    .toList()
                                val pageSize = 50
                                val pageCount = ((filteredEntries.size + pageSize - 1) / pageSize).coerceAtLeast(1)
                                val safeMemoryPage = memoryPage.coerceIn(0, pageCount - 1)
                                Text("Записей: ${filteredEntries.size} · страница ${safeMemoryPage + 1} из $pageCount")
                                filteredEntries.drop(safeMemoryPage * pageSize).take(pageSize).forEach { entry ->
                                    Text(entry, style = MaterialTheme.typography.bodySmall)
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { memoryPage = (safeMemoryPage - 1).coerceAtLeast(0) },
                                        enabled = safeMemoryPage > 0,
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Назад") }
                                    OutlinedButton(
                                        onClick = { memoryPage = (safeMemoryPage + 1).coerceAtMost(pageCount - 1) },
                                        enabled = safeMemoryPage + 1 < pageCount,
                                        modifier = Modifier.weight(1f)
                                    ) { Text("Далее") }
                                }
                            }
                            Text("Редактирование отдельного энграма", style = MaterialTheme.typography.titleMedium)
                            OutlinedTextField(value = memoryEditId, onValueChange = { memoryEditId = it.filter(Char::isDigit) },
                                label = { Text("ID нейронного воспоминания") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = memoryEditLabel, onValueChange = { memoryEditLabel = it },
                                label = { Text("Новая подпись") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    val id = memoryEditId.toLongOrNull() ?: 0L
                                    val changed = id > 0L && NeuroCoreBridge.relabelMemory(id, memoryEditLabel.trim())
                                    if (changed) {
                                        val saved = BrainStateStore.save(this@MainActivity)
                                        memorySummary = NeuroCoreBridge.memorySummary()
                                        memoryEditMessage = if (saved) "Подпись воспоминания обновлена и сохранена."
                                            else "Подпись изменилась в памяти процесса, но контрольное сохранение не подтвердилось. Не закрывай приложение."
                                    } else memoryEditMessage = "Не удалось изменить воспоминание: проверь ID и подпись."
                                }, enabled = memoryEditId.isNotBlank() && memoryEditLabel.isNotBlank(),
                                    modifier = Modifier.weight(1f)) { Text("Переименовать") }
                                OutlinedButton(onClick = { showForgetMemoryConfirm = true },
                                    enabled = memoryEditId.isNotBlank(), modifier = Modifier.weight(1f)) { Text("Удалить") }
                            }
                            if (memoryEditMessage.isNotBlank()) Text(memoryEditMessage, style = MaterialTheme.typography.bodySmall)
                            if (showForgetMemoryConfirm) {
                                AlertDialog(
                                    onDismissRequest = { showForgetMemoryConfirm = false },
                                    title = { Text("Удалить нейронное воспоминание?") },
                                    text = { Text("Будет удалён выбранный энграм и его связанные синапсы. Отменить это действие можно только восстановлением резервной копии.") },
                                    confirmButton = {
                                        TextButton(onClick = {
                                            showForgetMemoryConfirm = false
                                            val id = memoryEditId.toLongOrNull() ?: 0L
                                            val removed = id > 0L && NeuroCoreBridge.forgetMemory(id)
                                            if (removed) {
                                                val saved = BrainStateStore.save(this@MainActivity)
                                                memorySummary = NeuroCoreBridge.memorySummary()
                                                memoryEditMessage = if (saved) "Энграм удалён и новое состояние сохранено."
                                                    else "Энграм удалён в памяти процесса, но сохранение не подтвердилось. Не закрывай приложение."
                                            } else memoryEditMessage = "Воспоминание с таким ID не найдено."
                                        }) { Text("Удалить окончательно") }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { showForgetMemoryConfirm = false }) { Text("Отмена") }
                                    }
                                )
                            }
                            HorizontalDivider()
    
                                }
                            }
                        }
                        if (selectedTab == 4) {
                            Card(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.fillMaxWidth().padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                            Text("Визуализатор нейронной сети", style = MaterialTheme.typography.titleLarge)
                            Text("Точки — нейроны; линии — синапсы. Цвет показывает мембранный потенциал, размер — относительную историю импульсов. Это снимок текущего состояния, не биологическая реконструкция.")
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    graphScale = (graphScale * 1.25f).coerceIn(0.5f, 4f)
                                }, modifier = Modifier.weight(1f)) { Text("Приблизить") }
                                OutlinedButton(onClick = {
                                    graphScale = (graphScale / 1.25f).coerceIn(0.5f, 4f)
                                }, modifier = Modifier.weight(1f)) { Text("Отдалить") }
                                OutlinedButton(onClick = {
                                    graphScale = 1f; graphPanX = 0f; graphPanY = 0f
                                }, modifier = Modifier.weight(1f)) { Text("Сброс") }
                            }
                            Canvas(
                                modifier = Modifier.fillMaxWidth().height(300.dp)
                                    .pointerInput(Unit) {
                                        detectTransformGestures { _, pan, zoom, _ ->
                                            graphScale = (graphScale * zoom).coerceIn(0.5f, 4f)
                                            graphPanX += pan.x
                                            graphPanY += pan.y
                                        }
                                    }
                                    .graphicsLayer {
                                        scaleX = graphScale; scaleY = graphScale
                                        translationX = graphPanX; translationY = graphPanY
                                    }
                            ) {
                                val data = graphSnapshot
                                if (data.size >= 2) {
                                    val nodes = data[0].toInt().coerceIn(0, 2048)
                                    val edges = data[1].toInt().coerceIn(0, 4096)
                                    val edgeStart = 2 + nodes * 2
                                    val cols = 32
                                    fun point(index: Int): Offset {
                                        val x = ((index % cols) + 0.5f) * size.width / cols
                                        val rows = ((nodes + cols - 1) / cols).coerceAtLeast(1)
                                        val y = ((index / cols) + 0.5f) * size.height / rows
                                        return Offset(x, y)
                                    }
                                    for (i in 0 until edges) {
                                        val base = edgeStart + i * 3
                                        if (base + 2 >= data.size) break
                                        val source = data[base].toInt()
                                        val target = data[base + 1].toInt()
                                        if (source in 0 until nodes && target in 0 until nodes) {
                                            val weight = data[base + 2]
                                            drawLine(
                                                color = if (weight < 0f) Color(0.85f, 0.35f, 0.35f, 0.22f) else Color(0.35f, 0.65f, 0.9f, 0.18f),
                                                start = point(source), end = point(target),
                                                strokeWidth = (0.4f + kotlin.math.abs(weight) * 0.7f).coerceAtMost(2f)
                                            )
                                        }
                                    }
                                    for (i in 0 until nodes) {
                                        val potential = data[2 + i].coerceIn(0f, 1f)
                                        val spike = data[2 + nodes + i].coerceIn(0f, 1f)
                                        drawCircle(
                                            color = Color(1f - potential, 0.25f + potential * 0.65f, 0.35f, 0.9f),
                                            radius = 2.0f + spike * 4.0f,
                                            center = point(i)
                                        )
                                    }
                                }
                            }
                            Text("Нейронов и синапсов в снимке: " +
                                (if (graphSnapshot.size >= 2) graphSnapshot[0].toInt().toString() + " / " + graphSnapshot[1].toInt() else "ожидание ядра"),
                                style = MaterialTheme.typography.bodySmall)
                            HorizontalDivider()
                            Text("Производительность", style = MaterialTheme.typography.titleLarge)
                            Text(performanceText, style = MaterialTheme.typography.bodySmall)
                            Text("CPU и RAM относятся к процессу NeuroCore. Ток, мощность и накопленная энергия оценивают всё устройство по датчику батареи, а не только мозг. Задержки ядра — средние времена нативного шага, обработки аудиоблока и кадра камеры; это измерения текущей нагрузки, не контролируемый бенчмарк.", style = MaterialTheme.typography.bodySmall)
                            HorizontalDivider()
    
                                }
                            }
                        }
                        if (selectedTab == 5) {
                            Card(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.fillMaxWidth().padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                            Text("Собственный голос", style = MaterialTheme.typography.titleLarge)
                            Text("Голос собирает последовательность из выученных временных акустических кадров, сохраняя изменения спектра и высоты тона и сглаживая стыки. Это позволяет пробовать произносить выученные звуки и их последовательности без готового TTS, но пока не даёт естественной артикуляции или произвольного чтения любого текста.")
                            Button(
                                onClick = {
                                    val samples = NeuroCoreBridge.generateVoice(700)
                                    if (samples.isEmpty()) {
                                        voiceMessage = "Голосовое ядро станет доступно после разрешённой сборки приложения."
                                    } else {
                                        voiceMessage = "Генерирую первый собственный гласный звук…"
                                        thread(name = "NeuroCore-Voice") {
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
                                                val track = AudioTrack.Builder()
                                                    .setAudioAttributes(attributes)
                                                    .setAudioFormat(format)
                                                    .setTransferMode(AudioTrack.MODE_STATIC)
                                                    .setBufferSizeInBytes(samples.size * 2)
                                                    .build()
                                                track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                                                track.play()
                                                Thread.sleep(800)
                                                track.stop()
                                                track.release()
                                                runOnUiThread {
                                                    voiceMessage = "Процедурный демонстрационный гласный воспроизведён. Для собственного произношения обучай акустические единицы и повторяй их последовательности."
                                                }
                                            } catch (error: Exception) {
                                                runOnUiThread {
                                                    voiceMessage = "Не удалось воспроизвести звук: ${error.message ?: "ошибка AudioTrack"}"
                                                }
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Произнести первый звук «А»") }
                            Text(voiceMessage, style = MaterialTheme.typography.bodyMedium)
                            OutlinedButton(onClick = {
                                val samples = NeuroCoreBridge.generateRecentSegment()
                                playGeneratedAudio(samples) { voiceMessage = it }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Произнести последний обученный звук или слог") }
                            OutlinedButton(onClick = {
                                val samples = NeuroCoreBridge.generateRecentPhrase()
                                playGeneratedAudio(samples) { voiceMessage = it }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Произнести последнюю выученную последовательность") }
                            OutlinedTextField(
                                value = writtenSpeechInput,
                                onValueChange = { writtenSpeechInput = it },
                                label = { Text("Слово из выученных письменных форм (необязательно)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedButton(
                                onClick = {
                                    val samples = NeuroCoreBridge.generateWrittenForm(writtenSpeechInput.trim())
                                    playGeneratedAudio(samples) { voiceMessage = it }
                                },
                                enabled = writtenSpeechInput.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Произнести слово из выученных звуков") }
                            HorizontalDivider()
                            Text("Полное выключение останавливает симуляцию и сенсоры, но не должно удалять сохранённые знания.")
                            Text("Камера обрабатывает уменьшенные серые кадры и отслеживает до 16 визуальных областей между кадрами. Восьмикадровые временные образцы сохраняют изменения сцены и траектории областей; при одновременно включённых камере и микрофоне образцы связываются с совпавшими звуковыми единицами. Это низкоуровневое обучение движениям и совместным событиям, а не готовое семантическое распознавание объектов. Фото и видеофайлы не создаются. Камера работает только пока приложение открыто на экране.")
                                }
                            }
                        }
                        if (selectedTab == 6) {
                            DrawingLessonScreen()
                        }
                        if (selectedTab == 7) {
                            BodyWorldScreen()
                        }
                        if (selectedTab == 8) {
                            LearningWorkbenchScreen()
                        }
                        if (selectedTab == 9) {
                            ResourceSettingsScreen()
                        }
                        if (selectedTab == 10) {
                            NeuroChatScreen(
                                onVoiceSessionChanged = { voiceActive ->
                                    if (voiceActive) {
                                        chatVoiceActive = true
                                        resumeMicAfterChatVoice = micEnabled
                                        if (micEnabled) stopMic()
                                        startWithMicrophone()
                                    } else if (chatVoiceActive) {
                                        chatVoiceActive = false
                                        stopMic()
                                        if (resumeMicAfterChatVoice) {
                                            resumeMicAfterChatVoice = false
                                            requestMic()
                                        }
                                    }
                                },
                                onVoicePlaybackChanged = { speaking ->
                                    if (chatVoiceActive) {
                                        if (speaking) stopMic() else startWithMicrophone()
                                    }
                                }
                            )
                        }
                        if (showCameraWindow) {
                            Dialog(
                                onDismissRequest = { showCameraWindow = false },
                                properties = DialogProperties(usePlatformDefaultWidth = false)
                            ) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    shape = MaterialTheme.shapes.extraLarge,
                                    tonalElevation = 8.dp
                                ) {
                                    Column(
                                        Modifier.fillMaxWidth().padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                                        ) {
                                            Text("Что видит NeuroCore", style = MaterialTheme.typography.titleLarge)
                                            TextButton(onClick = { showCameraWindow = false }) { Text("Закрыть") }
                                        }
                                        if (cameraEnabled) {
                                            AndroidView(
                                                factory = { context ->
                                                    PreviewView(context).also { view ->
                                                        view.scaleType = PreviewView.ScaleType.FILL_CENTER
                                                        cameraPreviewView = view
                                                        cameraPreview?.setSurfaceProvider(view.surfaceProvider)
                                                    }
                                                },
                                                update = { view ->
                                                    cameraPreviewView = view
                                                    cameraPreview?.setSurfaceProvider(view.surfaceProvider)
                                                },
                                                modifier = Modifier.fillMaxWidth().height(420.dp)
                                            )
                                            Text("Это живое изображение с камеры. Параллельно NeuroCore анализирует уменьшенные кадры 96×96; фото и видео не записываются.", style = MaterialTheme.typography.bodySmall)
                                        } else {
                                            Text(cameraStatus)
                                        }
                                    }
                                }
                            }
                        }

                        }
                    }
                }
                }
            }
        }
    }


    private fun playGeneratedAudio(samples: ShortArray, onResult: (String) -> Unit) {
        if (samples.isEmpty()) {
            onResult("Нет подходящего обученного звука. Сначала обучи звуковой фрагмент или отдельные слова.")
            return
        }
        thread(name = "NeuroCore-LearnedVoice") {
            var track: AudioTrack? = null
            try {
                val format = AudioFormat.Builder().setSampleRate(16000)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
                val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                track = AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(format)
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
                track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
                track.play()
                Thread.sleep((samples.size * 1000L / 16000L) + 100L)
                track.stop()
                runOnUiThread { onResult("Звук сформирован из пользовательского акустического образца. Это приблизительный синтез, не естественная речь.") }
            } catch (error: Exception) {
                runOnUiThread { onResult("Не удалось воспроизвести обученный звук: " + (error.message ?: "ошибка AudioTrack")) }
            } finally {
                try { track?.release() } catch (_: Exception) { }
            }
        }
    }

    private fun requestCamera() {
        if (!brainRunning) startBrain()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        if (cameraEnabled && cameraProvider != null) return
        cameraEnabled = true
        cameraStatus = "Запрашиваю камеру…"
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                if (!cameraEnabled || isFinishing || isDestroyed) return@addListener
                cameraProvider = provider
                val executor = cameraExecutor ?: Executors.newSingleThreadExecutor().also { cameraExecutor = it }
                val preview = Preview.Builder().build()
                cameraPreview = preview
                cameraPreviewView?.let { preview.setSurfaceProvider(it.surfaceProvider) }
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(96, 96))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()
                analysis.setAnalyzer(executor) { image ->
                    try {
                        val plane = image.planes[0]
                        val buffer = plane.buffer
                        val base = buffer.position()
                        val crop = image.cropRect
                        val outputSize = 96
                        val pixels = ByteArray(outputSize * outputSize)
                        for (y in 0 until outputSize) {
                            val sourceY = crop.top + (y * crop.height()) / outputSize
                            for (x in 0 until outputSize) {
                                val sourceX = crop.left + (x * crop.width()) / outputSize
                                val index = base + sourceY * plane.rowStride + sourceX * plane.pixelStride
                                if (index >= 0 && index < buffer.limit()) {
                                    pixels[y * outputSize + x] = buffer.get(index)
                                }
                            }
                        }
                        NeuroCoreBridge.processVisualFrame(pixels, outputSize, outputSize)
                    } catch (_: Exception) {
                        // A malformed frame is discarded; no image is persisted.
                    } finally {
                        image.close()
                    }
                }
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                cameraStatus = "Камера активна: изображение показывается в отдельном окне; анализирую кадры 96×96. Фото и видео не сохраняются."
            } catch (error: Exception) {
                stopCamera()
                cameraStatus = "Не удалось запустить камеру: ${error.message ?: "ошибка CameraX"}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun stopCamera() {
        cameraEnabled = false
        try { cameraProvider?.unbindAll() } catch (_: Exception) { }
        cameraProvider = null
        cameraPreview = null
        cameraPreviewView = null
        cameraExecutor?.shutdownNow()
        cameraExecutor = null
        NeuroCoreBridge.resetVisual()
        cameraStatus = "Камера выключена; временный кадр удалён из визуального энкодера."
    }

    override fun onDestroy() {
        stopCamera()
        super.onDestroy()
    }

    private fun requestMic() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            startWithMicrophone()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    private fun startBrain() {
        brainRunning = true
        ContextCompat.startForegroundService(this, Intent(this, BrainService::class.java).setAction(BrainService.START_BRAIN))
    }
    private fun startWithMicrophone() {
        micEnabled = true; brainRunning = true
        ContextCompat.startForegroundService(this, Intent(this, BrainService::class.java).setAction(BrainService.START_WITH_MIC))
    }
    private fun stopMic() {
        micEnabled = false
        startService(Intent(this, BrainService::class.java).setAction(BrainService.STOP_MIC))
    }
    private fun stopBrain() {
        stopCamera()
        micEnabled = false
        selfSpeechEnabled = false
        brainRunning = false
        stopService(Intent(this, BrainService::class.java))
    }
}
