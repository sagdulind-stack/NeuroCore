package org.neurocore.live

import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button

import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val PageBackground = Color(0xFF090D16)
private val PanelBackground = Color(0xFF151D2B)
private val MutedText = Color(0xFF9CAAC0)
private val AccentBlue = Color(0xFF3988F5)
private val AccentGreen = Color(0xFF16A477)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pairingRequested = intent?.action == ACTION_PAIR_REQUEST
        setContent {
            MaterialTheme {
                NeuroCoreLiveApp(pairingRequested)
            }
        }
    }

    companion object {
        const val ACTION_PAIR_REQUEST = "org.neurocore.live.action.PAIR_REQUEST"
    }
}

private enum class AppPage(val title: String, val shortTitle: String) {
    HOME("Главная", "Домой"),
    CALLS("Звонки", "Звонки"),
    HISTORY("История", "История"),
    LEARNING("Обучение", "Учёба"),
    SETTINGS("Настройки", "Ещё"),
    REQUESTS("Заявки", "Заявки")
}

private enum class MicRoute(val title: String) {
    BOTH("Обоим"),
    CHATGPT("Учителю"),
    NEUROCORE("NeuroCore"),
    MUTED("Выкл.")
}

@Composable
private fun NeuroCoreLiveApp(pairingRequested: Boolean) {
    var selectedPage by remember { mutableStateOf(AppPage.HOME) }
    val context = LocalContext.current
    var neuroLinkStatus by remember {
        mutableStateOf(if (pairingRequested) "NeuroCore запросил соединение. Подтверди его ниже." else "Ожидаю подключения основного NeuroCore.")
    }
    var neuroConnected by remember { mutableStateOf(false) }
    var neuroPaired by remember { mutableStateOf(false) }
    var generatedAnswer by remember { mutableStateOf("") }
    val neuroCoreClient = remember(context) {
        NeuroCoreLinkClient(
            context,
            onStatus = { neuroLinkStatus = it },
            onGeneratedText = { generatedAnswer = it },
            onConnectionChanged = { neuroConnected = it }
        )
    }

    // Do not start the brain merely by opening Live. The user confirms pairing explicitly.
    LaunchedEffect(neuroCoreClient) { neuroPaired = neuroCoreClient.isPaired() }
    DisposableEffect(neuroCoreClient) {
        onDispose { neuroCoreClient.disconnect() }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = PageBackground) {
        Scaffold(
            containerColor = PageBackground,
            bottomBar = {
                NavigationBar(containerColor = Color(0xFF111927)) {
                    AppPage.entries.forEach { page ->
                        NavigationBarItem(
                            selected = selectedPage == page,
                            onClick = { selectedPage = page },
                            icon = { Text(page.shortTitle.take(1), fontWeight = FontWeight.Bold) },
                            label = { Text(page.shortTitle, fontSize = 10.sp) }
                        )
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
            ) {
                // Keep the live call composable mounted while navigating between tabs.
                // CallsPage owns AudioRecord, Gemini sockets and playback; disposing it on a
                // tab switch used to terminate an active lesson unexpectedly.
                CallsPage(
                    neuroCoreClient = neuroCoreClient,
                    neuroLinkStatus = neuroLinkStatus,
                    onPairingInvalidated = {
                        neuroPaired = false
                        neuroLinkStatus = "Основной NeuroCore не подтвердил сохранённое соединение. Подтверди его повторно."
                    },
                    onConfirmPairing = {
                        neuroLinkStatus = "Проверяю запуск мозга и подтверждаю защищённое соединение…"
                        neuroCoreClient.confirmPairing { result ->
                            result.fold(
                                onSuccess = { neuroPaired = true; neuroConnected = true; neuroLinkStatus = "NeuroCore Live подтверждён и подключён" },
                                onFailure = { neuroLinkStatus = "Соединение не подтверждено: ${it.message}" }
                            )
                        }
                    },
                    onOpenSettings = { selectedPage = AppPage.SETTINGS },
                    visible = selectedPage == AppPage.CALLS
                )
                when (selectedPage) {
                    AppPage.HOME -> HomePage(
                        neuroLinkStatus = neuroLinkStatus,
                        neuroConnected = neuroConnected,
                        neuroPaired = neuroPaired,
                        pairingRequested = pairingRequested,
                        onConfirmPairing = {
                            neuroLinkStatus = "Проверяю запуск мозга и подтверждаю защищённое соединение…"
                            neuroCoreClient.confirmPairing { result ->
                                result.fold(
                                    onSuccess = { neuroPaired = true; neuroConnected = true; neuroLinkStatus = "NeuroCore Live подтверждён и подключён" },
                                    onFailure = { neuroLinkStatus = "Соединение не подтверждено: ${it.message}" }
                                )
                            }
                        },
                        onOpenCalls = { selectedPage = AppPage.CALLS },
                        onOpenHistory = { selectedPage = AppPage.HISTORY },
                        onOpenLearning = { selectedPage = AppPage.LEARNING },
                        onOpenSettings = { selectedPage = AppPage.SETTINGS }
                    )
                    AppPage.CALLS -> Unit
                    AppPage.HISTORY -> HistoryPage()
                    AppPage.LEARNING -> LearningPage(
                        neuroCoreClient,
                        neuroLinkStatus,
                        neuroConnected,
                        generatedAnswer,
                        onGeneratedAnswerChange = { generatedAnswer = it }
                    )
                    AppPage.SETTINGS -> SettingsPage(onOpenRequests = { selectedPage = AppPage.REQUESTS })
                    AppPage.REQUESTS -> RegistrationRequestsPage()
                }
            }
        }
    }
}

@Composable
private fun PageHeader(title: String, subtitle: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = MutedText, fontSize = 13.sp)
    }
}

@Composable
private fun HomePage(
    neuroLinkStatus: String,
    neuroConnected: Boolean,
    neuroPaired: Boolean,
    pairingRequested: Boolean,
    onConfirmPairing: () -> Unit,
    onOpenCalls: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenLearning: () -> Unit,
    onOpenSettings: () -> Unit
) {
    PageHeader("NeuroCore Live", "Общение и совместное обучение в реальном времени")

    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF17283D))
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Комната совместного обучения", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Главный учитель помогает NeuroCore учиться, а ты можешь слушать разговор и вмешиваться в любой момент.",
                    color = Color(0xFFB8C8DD),
                    fontSize = 13.sp
                )
                Button(onClick = onOpenCalls, modifier = Modifier.fillMaxWidth()) {
                    Text("Открыть звонки")
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = PanelBackground)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Основной мозг NeuroCore", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(
                        when {
                            neuroPaired -> "Пара подтверждена"
                            neuroConnected -> "Связь есть"
                            else -> "Нет связи"
                        },
                        color = if (neuroPaired || neuroConnected) AccentGreen else Color(0xFFFFC56D),
                        fontSize = 11.sp
                    )
                }
                Text(neuroLinkStatus, color = MutedText, fontSize = 12.sp)
                if (pairingRequested) {
                    Text("Запрос получен из NeuroCore. Для разрешения соединения нажми кнопку подтверждения.", color = Color(0xFF9BC5FF), fontSize = 11.sp)
                }
                Button(onClick = onConfirmPairing, modifier = Modifier.fillMaxWidth(), enabled = !neuroPaired) {
                    Text(if (neuroPaired) "Соединение подтверждено" else "Подтвердить соединение с NeuroCore")
                }
                Text(
                    "После подтверждения Live запускает основной мозг, проверяет его готовность и только затем разрешает звонок.",
                    color = MutedText,
                    fontSize = 11.sp
                )
            }
        }

        Text("Быстрый доступ", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        MenuTile("История разговоров", "Продолжай прошлые беседы и уроки", "И", onOpenHistory)
        MenuTile("Обучение NeuroCore", "Учебные сессии, темы и прогресс", "О", onOpenLearning)
        MenuTile("Аккаунт и подключения", "Профиль, провайдеры и настройки", "А", onOpenSettings)

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = PanelBackground)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Роль в платформе", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    "Пользователи смогут регистрироваться и присоединяться по приглашению. Создавать звонки и приглашать участников сможет только подтверждённый владелец.",
                    color = MutedText,
                    fontSize = 12.sp
                )
                Text("Проверка роли будет выполняться сервером после подключения аккаунтов.", color = Color(0xFFFFC56D), fontSize = 11.sp)
            }
        }
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun MenuTile(title: String, description: String, symbol: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = PanelBackground)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(Color(0xFF263B55), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(symbol, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(description, color = MutedText, fontSize = 11.sp)
            }
            Text("›", color = MutedText, fontSize = 24.sp)
        }
    }
}

@Composable
private fun CallsPage(
    neuroCoreClient: NeuroCoreLinkClient,
    neuroLinkStatus: String,
    onPairingInvalidated: () -> Unit,
    onConfirmPairing: () -> Unit,
    onOpenSettings: () -> Unit,
    visible: Boolean
) {
    var micRoute by remember { mutableStateOf(MicRoute.MUTED) }
    var chatPlayback by remember { mutableStateOf(true) }
    var geminiPlayback by remember { mutableStateOf(true) }
    var neuroPlayback by remember { mutableStateOf(true) }
    var geminiAudioMuted by remember { mutableStateOf(false) }
    var cameraEnabled by remember { mutableStateOf(false) }
    var cameraPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                LocalContext.current,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var cameraMessage by remember { mutableStateOf("Камера выключена") }
    var paused by remember { mutableStateOf(false) }
    var startingCall by remember { mutableStateOf(false) }
    var activeSpeaker by remember { mutableStateOf("Никто не говорит") }
    val context = LocalContext.current
    var lessonStatus by remember { mutableStateOf("Голосовой урок не запущен") }
    var quotaPrompt by remember { mutableStateOf(false) }
    var quotaPromptMessage by remember { mutableStateOf("") }
    var teacherText by remember { mutableStateOf("") }
    var neuroCoreText by remember { mutableStateOf("") }
    var microphonePermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val lessonSession = remember(context, neuroCoreClient) {
        org.neurocore.live.call.LiveLessonSession(
            context,
            neuroCoreClient,
            onStatus = {
                lessonStatus = it
                if (it.startsWith("FREE_QUOTA_EXHAUSTED:")) {
                    quotaPromptMessage = it.substringAfter("—").trim().ifBlank { it }
                    quotaPrompt = true
                    paused = true
                }
                if (it.contains("приостановлен", ignoreCase = true) ||
                    it.contains("квота Gemini исчерпана", ignoreCase = true) ||
                    it.contains("голосовой ввод остановлен", ignoreCase = true)
                ) paused = true
            },
            onTeacherText = { teacherText = it; activeSpeaker = "Главный учитель" },
            onNeuroCoreText = { neuroCoreText = it; activeSpeaker = "NeuroCore" }
        )
    }
    DisposableEffect(lessonSession) {
        onDispose { lessonSession.stop() }
    }
    fun startLessonAfterBrainReady(resume: Boolean) {
        if (startingCall) return
        if (!neuroCoreClient.isPaired()) {
            lessonStatus = "Сначала подтверди соединение с NeuroCore в этом приложении."
            paused = true
            return
        }
        startingCall = true
        lessonStatus = "Проверяю, что основной мозг NeuroCore запущен…"
        neuroCoreClient.ensureBrainRunning { result ->
            startingCall = false
            result.fold(
                onSuccess = {
                    if (!neuroCoreClient.isServicePaired()) {
                        onPairingInvalidated()
                        lessonStatus = "Основной NeuroCore не подтвердил сохранённое соединение. Подтверди его повторно."
                        paused = true
                        return@fold
                    }
                    val started = if (resume) {
                        lessonSession.resume()
                        lessonSession.isRunning()
                    } else {
                        lessonSession.start()
                    }
                    if (started) {
                        paused = false
                        lessonStatus = "Мозг NeuroCore готов. Звонок запущен."
                    } else {
                        paused = true
                        if (!lessonStatus.contains("Gemini", ignoreCase = true) &&
                            !lessonStatus.contains("учитель", ignoreCase = true)
                        ) {
                            lessonStatus = "Мозг готов, но звонок не запущен. Проверь маршрут микрофона и разрешение на запись."
                        }
                    }
                },
                onFailure = {
                    paused = true
                    lessonStatus = "Звонок не начат: мозг NeuroCore не готов. ${it.message}"
                }
            )
        }
    }
    val microphonePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        microphonePermissionGranted = granted
        if (granted) startLessonAfterBrainReady(resume = false)
        else lessonStatus = "Для голосового урока необходимо разрешение на микрофон."
    }
    LaunchedEffect(micRoute, lessonSession) {
        lessonSession.setMicrophoneRoute(
            when (micRoute) {
                MicRoute.BOTH -> org.neurocore.live.call.MicrophoneRoute.BOTH
                MicRoute.CHATGPT -> org.neurocore.live.call.MicrophoneRoute.TEACHER
                MicRoute.NEUROCORE -> org.neurocore.live.call.MicrophoneRoute.NEUROCORE
                MicRoute.MUTED -> org.neurocore.live.call.MicrophoneRoute.MUTED
            }
        )
    }
    LaunchedEffect(geminiPlayback, geminiAudioMuted, lessonSession) {
        lessonSession.setTeacherPlaybackEnabled(geminiPlayback && !geminiAudioMuted)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraPermissionGranted = granted
        cameraEnabled = granted
        cameraMessage = if (granted) "Камера включена — локальный предпросмотр" else "Нет разрешения на камеру"
    }

    if (quotaPrompt) {
        AlertDialog(
            onDismissRequest = { quotaPrompt = false },
            title = { Text("Бесплатная квота исчерпана") },
            text = { Text("$quotaPromptMessage\n\nПлатный режим не включён. Ты можешь отдельно настроить и подтвердить платный доступ либо завершить звонок. Если ничего не выбирать, звонок останется приостановленным.") },
            confirmButton = {
                TextButton(onClick = { quotaPrompt = false; onOpenSettings() }) { Text("Настроить платный режим") }
            },
            dismissButton = {
                TextButton(onClick = { lessonSession.stop(); paused = false; cameraEnabled = false; micRoute = MicRoute.MUTED; geminiAudioMuted = true; activeSpeaker = "Никто не говорит"; quotaPrompt = false }) { Text("Завершить звонок") }
            }
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (visible) Modifier else Modifier.height(0.dp))
            .clipToBounds()
    ) {
        PageHeader("Звонки", "Голос, видео и совместное обучение")
        Column(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = PanelBackground)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Текущая комната", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    "Главный учитель принимает учебные решения; Gemini — голосовой помощник; NeuroCore — самостоятельный ученик.",
                    color = MutedText,
                    fontSize = 11.sp
                )
                Text(
                    "Голосовой учебный цикл: микрофон → Gemini (транскрипция) → главный учитель → Gemini (голос) → NeuroCore.",
                    color = MutedText,
                    fontSize = 11.sp
                )
                Text("Связь с основным мозгом: $neuroLinkStatus", color = if (neuroLinkStatus.contains("установлено", true) || neuroLinkStatus.contains("подключён", true)) Color(0xFF9BD8B0) else Color(0xFFFFC56D), fontSize = 11.sp)
                Text(lessonStatus, color = Color(0xFF9BD8B0), fontSize = 12.sp)
                if (teacherText.isNotBlank()) {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF202C3D))) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("Ответ главного учителя", color = Color(0xFF9BC5FF), fontWeight = FontWeight.SemiBold)
                            Text(teacherText, color = Color.White, fontSize = 13.sp)
                        }
                    }
                }
                if (neuroCoreText.isNotBlank()) {
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1E332D))) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("Ответ собственного ядра NeuroCore", color = Color(0xFF9BD8B0), fontWeight = FontWeight.SemiBold)
                            Text(neuroCoreText, color = Color.White, fontSize = 13.sp)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SpeakerOrb("Главный учитель", "Педагог", AccentBlue, !paused && activeSpeaker == "Главный учитель")
                    SpeakerOrb("NeuroCore", "Ученик", AccentGreen, !paused && activeSpeaker == "NeuroCore")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !lessonSession.isRunning(),
                        onClick = {
                            lessonStatus = "Проверяем подключение главного учителя…"
                            lessonSession.testTeacherConnection { result ->
                                result.fold(
                                    onSuccess = {
                                        teacherText = it
                                        activeSpeaker = "Главный учитель"
                                        lessonStatus = "Главный учитель ответил. Проверка успешна."
                                    },
                                    onFailure = {
                                        lessonStatus = "Ошибка учителя: ${it.message}"
                                    }
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Проверить учителя") }
                    OutlinedButton(
                        enabled = !lessonSession.isRunning(),
                        onClick = {
                            lessonStatus = "Проверяем собственное ядро NeuroCore…"
                            lessonSession.testNeuroCore { result ->
                                result.fold(
                                    onSuccess = {
                                        neuroCoreText = it
                                        activeSpeaker = "NeuroCore"
                                        lessonStatus = "Ядро NeuroCore ответило. Проверка успешна."
                                    },
                                    onFailure = {
                                        lessonStatus = "Ошибка NeuroCore: ${it.message}"
                                    }
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Проверить NeuroCore") }
                }

                Text("Видеокамера", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    "Включи камеру, чтобы показать изображение. Пока доступен предпросмотр на этом устройстве; отправка видео другим участникам подключается через транспорт комнаты.",
                    color = MutedText,
                    fontSize = 11.sp
                )
                if (cameraEnabled && cameraPermissionGranted) {
                    CameraPreview(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(230.dp)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .background(Color(0xFF0D1420), RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Видео выключено", color = MutedText)
                    }
                }
                Text(cameraMessage, color = MutedText, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (cameraEnabled) {
                                cameraEnabled = false
                                cameraMessage = "Камера выключена"
                            } else if (cameraPermissionGranted) {
                                cameraEnabled = true
                                cameraMessage = "Камера включена — локальный предпросмотр"
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (cameraEnabled) "Выключить видео" else "Включить видео") }
                    OutlinedButton(
                        onClick = {
                            cameraEnabled = false
                            cameraMessage = "Камера выключена"
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Стоп камеры") }
                }

                Text("Кому передавать микрофон", color = MutedText, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MicRoute.entries.forEach { route ->
                        FilterChip(
                            selected = micRoute == route,
                            onClick = { micRoute = route },
                            label = { Text(route.title, fontSize = 10.sp) }
                        )
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF202C3D)),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        PlaybackSwitch(
                            "Заглушить голос Gemini",
                            geminiAudioMuted,
                            enabled = true
                        ) { geminiAudioMuted = it }
                        Text(
                            if (geminiAudioMuted) "Голос Gemini заглушён. Микрофон, транскрипция и обучение продолжают работать."
                            else "Голос Gemini включён. Отдельные голосовые выходы главного учителя и NeuroCore пока не подключены.",
                            color = MutedText,
                            fontSize = 10.sp
                        )
                    }
                }
                PlaybackSwitch("Голос главного учителя (аудиовыход не подключён)", chatPlayback, enabled = false) { chatPlayback = it }
                PlaybackSwitch("Слышать Gemini", geminiPlayback, enabled = !geminiAudioMuted) { geminiPlayback = it }
                PlaybackSwitch("Голос NeuroCore (аудиовыход не подключён)", neuroPlayback, enabled = false) { neuroPlayback = it }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !startingCall,
                        onClick = {
                            if (paused) {
                                if (microphonePermissionGranted) startLessonAfterBrainReady(resume = true)
                                else microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else if (!lessonSession.isRunning()) {
                                if (microphonePermissionGranted) {
                                    startLessonAfterBrainReady(resume = false)
                                } else {
                                    microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            } else {
                                paused = true
                                lessonSession.pause()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            when {
                                startingCall -> "Проверяю мозг…"
                                paused -> "Продолжить"
                                !lessonSession.isRunning() -> "Начать урок"
                                else -> "Пауза"
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            lessonSession.stop()
                            paused = false
                            micRoute = MicRoute.MUTED
                            cameraEnabled = false
                            geminiAudioMuted = true
                            activeSpeaker = "Никто не говорит"
                            teacherText = ""
                            neuroCoreText = ""
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Завершить") }
                }
            }
        }
        NeuroCoreLinkPanel(neuroCoreClient, neuroLinkStatus, onConfirmPairing)
        InfoCard(
            "Приглашения в звонок",
            "Добавлять участников и создавать комнаты сможет только владелец платформы. Остальные пользователи смогут входить только по приглашению."
        )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CameraPreview(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraProviderFuture = remember(context) {
        ProcessCameraProvider.getInstance(context)
    }
    val previewView = remember(context) {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val preview = remember {
        Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }
    }

    DisposableEffect(cameraProviderFuture, lifecycleOwner, preview) {
        var boundProvider: ProcessCameraProvider? = null
        val mainExecutor = ContextCompat.getMainExecutor(context)
        cameraProviderFuture.addListener({
            try {
                val provider = cameraProviderFuture.get()
                val selector = if (provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                provider.bindToLifecycle(lifecycleOwner, selector, preview)
                boundProvider = provider
            } catch (_: Exception) {
                // A failed camera bind must not be presented as an active remote video call.
            }
        }, mainExecutor)

        onDispose {
            boundProvider?.unbind(preview)
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { previewView }
    )
}

@Composable
private fun NeuroCoreLinkPanel(client: NeuroCoreLinkClient, linkStatus: String, onConfirmPairing: () -> Unit) {

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = PanelBackground)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Связь с основным NeuroCore", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(
                "После подтверждения Live запускает и проверяет службу основного NeuroCore. Память и обучение остаются в главном приложении; вторую копию мозга Live не создаёт.",
                color = MutedText,
                fontSize = 12.sp
            )
            Text(
                linkStatus,
                color = if (linkStatus.contains("установлено", true) || linkStatus.contains("подтверждён", true) || linkStatus.contains("работает", true)) AccentGreen else Color(0xFFFFC56D),
                fontSize = 12.sp
            )
            Button(
                onClick = onConfirmPairing,
                modifier = Modifier.fillMaxWidth(),
                enabled = !client.isPaired()
            ) {
                Text(if (client.isPaired()) "Соединение подтверждено" else "Подтвердить соединение")
            }
        }
    }
}


@Composable
private fun HistoryPage() {
    PageHeader("История", "Твои разговоры и сохранённые занятия")
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        InfoCard("История появится после подключения аккаунта", "Разговоры будут сохраняться в профиле и синхронизироваться между устройствами. Незавершённые уроки можно будет продолжить.")
        InfoCard("Память NeuroCore", "Сохраняются учебные результаты, исправления и согласованные заметки. Сырые аудиозаписи не сохраняются по умолчанию.")
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun LearningPage(
    client: NeuroCoreLinkClient,
    status: String,
    connected: Boolean,
    generatedAnswer: String,
    onGeneratedAnswerChange: (String) -> Unit
) {
    PageHeader("Обучение", "Практическое обучение основного NeuroCore")
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NeuroCoreTrainingPanel(client, status, connected, generatedAnswer, onGeneratedAnswerChange)
        InfoCard("Как происходит обучение", "Ты задаёшь контекст или вопрос и вводишь правильное продолжение. Основное ядро NeuroCore обучает собственные ассоциативные связи и сохраняет их в своей памяти. Предварительно обученная языковая модель не используется для генерации этих ответов.")
        InfoCard("Аудиообучение", "Основное ядро умеет принимать акустические фрагменты и формировать акустические образы. Это пока не равнозначно распознаванию смысла речи: для понимания слов нужно отдельно связать звук с текстовыми метками.")
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun NeuroCoreTrainingPanel(
    client: NeuroCoreLinkClient,
    status: String,
    connected: Boolean,
    generatedAnswer: String,
    onGeneratedAnswerChange: (String) -> Unit
) {
    var teacherContext by remember { mutableStateOf("") }
    var expectedContinuation by remember { mutableStateOf("") }
    var testPrompt by remember { mutableStateOf("") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = PanelBackground)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Живое обучение NeuroCore", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(status, color = MutedText, fontSize = 11.sp)
            if (!connected) {
                Text("Дождись подключения NeuroCore, чтобы отправлять примеры.", color = Color(0xFFFFC56D), fontSize = 11.sp)
            }
            OutlinedTextField(
                value = teacherContext,
                onValueChange = { teacherContext = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Контекст или вопрос учителя") },
                placeholder = { Text("Например: Что такое фотосинтез?") },
                minLines = 2
            )
            OutlinedTextField(
                value = expectedContinuation,
                onValueChange = { expectedContinuation = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Правильный ответ / продолжение") },
                placeholder = { Text("Растения используют энергию света…") },
                minLines = 3
            )
            Button(
                onClick = {
                    client.teachText(teacherContext.trim(), expectedContinuation.trim())
                    // The shared service reports whether the main brain accepted and saved the example.
                },
                enabled = connected && teacherContext.isNotBlank() && expectedContinuation.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Обучить NeuroCore") }
            Text("Проверка усвоенного", color = Color.White, fontWeight = FontWeight.Medium)
            OutlinedTextField(
                value = testPrompt,
                onValueChange = { testPrompt = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Введи похожий вопрос") },
                minLines = 2
            )
            OutlinedButton(
                onClick = {
                    onGeneratedAnswerChange("")
                    client.generateText(testPrompt.trim())
                },
                enabled = connected && testPrompt.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Спросить NeuroCore") }
            if (generatedAnswer.isNotBlank()) {
                Text("Ответ NeuroCore", color = AccentGreen, fontWeight = FontWeight.SemiBold)
                Text(generatedAnswer, color = Color.White)
            } else {
                Text("Ответ появится здесь, если ядро найдёт подходящие усвоенные связи.", color = MutedText, fontSize = 11.sp)
            }
        }
    }
}


@Composable
private fun ProviderCredentialsCard() {
    val context = LocalContext.current
    val store = remember(context) { org.neurocore.live.settings.ProviderCredentialsStore(context) }
    val profileStore = remember(store) { org.neurocore.live.settings.TeacherProviderProfileStore(store).also { it.migrateLegacyProfileIfNeeded() } }
    var profiles by remember(profileStore) { mutableStateOf(profileStore.list()) }
    var activeProfileId by remember(profileStore) { mutableStateOf(profileStore.activeId().orEmpty()) }
    var profileName by remember { mutableStateOf(profileStore.list().firstOrNull { it.id == profileStore.activeId() }?.name ?: "Главный учитель") }
    var teacherUrl by remember { mutableStateOf(store.get("teacher_url").orEmpty()) }
    var teacherKey by remember { mutableStateOf(store.get("teacher_key").orEmpty()) }
    var teacherModel by remember { mutableStateOf(store.get("teacher_model").orEmpty()) }
    var modelOptions by remember { mutableStateOf(emptyList<org.neurocore.live.ai.ProviderModelOption>()) }
    var catalogStatus by remember { mutableStateOf("Каталог моделей ещё не загружен.") }
    var teacherFreeConfirmed by remember { mutableStateOf(store.get("teacher_free_confirmed") == "true") }
    var teacherPaidMode by remember { mutableStateOf(store.get("teacher_billing_mode") == "PAID") }
    var teacherPaidBudget by remember { mutableStateOf(store.get("teacher_paid_budget").orEmpty()) }
    var geminiUrl by remember { mutableStateOf(store.get("gemini_url") ?: "https://generativelanguage.googleapis.com") }
    var geminiKey by remember { mutableStateOf(store.get("gemini_key").orEmpty()) }
    var geminiFreeConfirmed by remember { mutableStateOf(store.get("gemini_free_confirmed") == "true") }
    var geminiPaidMode by remember { mutableStateOf(store.get("gemini_billing_mode") == "PAID") }
    var geminiPaidBudget by remember { mutableStateOf(store.get("gemini_paid_budget").orEmpty()) }
    var saveMessage by remember { mutableStateOf("Ключи будут храниться в Android Keystore.") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = PanelBackground)
    ) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Подключения главного учителя", color = Color.White, fontWeight = FontWeight.SemiBold)
            if (profiles.isNotEmpty()) {
                Text("Сохранённые профили", color = MutedText, fontSize = 11.sp)
                profiles.forEach { profile ->
                    FilterChip(
                        selected = activeProfileId == profile.id,
                        onClick = {
                            runCatching { profileStore.activate(profile.id) }.onSuccess {
                                activeProfileId = profile.id
                                profileName = profile.name
                                teacherUrl = profile.url
                                teacherKey = store.get("teacher_key").orEmpty()
                                teacherModel = profile.model
                                teacherFreeConfirmed = profile.freeConfirmed
                                teacherPaidMode = profile.billingMode == "PAID" && profile.paidConfirmed
                                teacherPaidBudget = profile.paidBudget
                                modelOptions = emptyList()
                                catalogStatus = "Загрузи каталог, чтобы проверить модели этого подключения."
                            }.onFailure { saveMessage = "Не удалось переключить профиль: ${it.message}" }
                        },
                        label = { Text(profile.name) }
                    )
                }
            }
            OutlinedTextField(profileName, { profileName = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Название этого подключения") }, singleLine = true)
            Text("Подключение учителя", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("Укажи совместимый API URL, ключ и модель. Для строгого бесплатного режима адрес должен вести к подтверждённо бесплатному доступу. Официальный api.openai.com заблокирован в строгом бесплатном режиме; бесплатный совместимый endpoint не является официальным ChatGPT.", color = MutedText, fontSize = 11.sp)
            OutlinedTextField(teacherUrl, { value -> if (value != teacherUrl) { teacherFreeConfirmed = false; teacherPaidMode = false; modelOptions = emptyList(); catalogStatus = "URL изменён — загрузи каталог повторно." }; teacherUrl = value }, modifier = Modifier.fillMaxWidth(), label = { Text("API URL учителя (совместимый endpoint)") }, singleLine = true)
            OutlinedTextField(teacherKey, { value -> if (value != teacherKey) { teacherFreeConfirmed = false; teacherPaidMode = false; modelOptions = emptyList(); catalogStatus = "API-ключ изменён — загрузи каталог повторно." }; teacherKey = value }, modifier = Modifier.fillMaxWidth(), label = { Text("API-ключ учителя") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            OutlinedTextField(teacherModel, { value -> if (value != teacherModel) { teacherFreeConfirmed = false; teacherPaidMode = false }; teacherModel = value }, modifier = Modifier.fillMaxWidth(), label = { Text("Модель учителя (обязательно)") }, singleLine = true)
            OutlinedButton(
                onClick = { teacherModel = "openrouter/free"; teacherFreeConfirmed = true; teacherPaidMode = false },
                enabled = teacherKey.isNotBlank() && runCatching { val host = java.net.URI(teacherUrl).host.orEmpty().lowercase(); host == "openrouter.ai" || host.endsWith(".openrouter.ai") }.getOrDefault(false),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Автоматически выбирать бесплатную модель OpenRouter") }
            Button(
                onClick = {
                    catalogStatus = "Загружаю каталог моделей…"
                    org.neurocore.live.ai.ProviderModelCatalogClient().fetch(teacherUrl, teacherKey) { result ->
                        result.fold(
                            onSuccess = { models -> modelOptions = models; catalogStatus = "Найдено моделей: ${models.size}. Выбери модель ниже или оставь ручной ID." },
                            onFailure = { error -> catalogStatus = "Не удалось получить каталог: ${error.message}" }
                        )
                    }
                },
                enabled = teacherUrl.isNotBlank() && teacherKey.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Получить список моделей") }
            Text(catalogStatus, color = MutedText, fontSize = 10.sp)
            if (modelOptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    modelOptions.take(12).forEach { model ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF202C3D))) {
                            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilterChip(
                                    selected = teacherModel == model.id,
                                    onClick = { teacherModel = model.id; teacherFreeConfirmed = model.isTrustedZeroPrice; teacherPaidMode = false },
                                    label = { Text(model.id, maxLines = 1) }
                                )
                                Text(model.priceLabel(), color = if (model.isTrustedZeroPrice) AccentGreen else MutedText, fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Подтверждаю: endpoint учителя бесплатный, без платного fallback", color = MutedText, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Switch(checked = teacherFreeConfirmed, onCheckedChange = { teacherFreeConfirmed = it }, enabled = !teacherPaidMode)
            }
            PlaybackSwitch("Разрешить платный режим главного учителя", teacherPaidMode) { enabled -> teacherPaidMode = enabled; if (enabled) teacherFreeConfirmed = false }
            if (teacherPaidMode) {
                OutlinedTextField(teacherPaidBudget, { teacherPaidBudget = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Дневной лимит у провайдера (число, например 2.00)") }, singleLine = true)
                Text("Платный режим будет разрешён только после сохранения этого переключателя и лимита. Для реальной защиты от перерасхода такой же жёсткий лимит нужно включить в панели самого провайдера: произвольный API не гарантирует, что приложение сможет остановить уже выполняющийся запрос.", color = Color(0xFFFFC56D), fontSize = 10.sp)
            }

            Text("Голосовой помощник Gemini", color = Color.White, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(geminiUrl, { value -> if (value != geminiUrl) { geminiFreeConfirmed = false; geminiPaidMode = false }; geminiUrl = value }, modifier = Modifier.fillMaxWidth(), label = { Text("Gemini API URL") }, singleLine = true)
            OutlinedTextField(geminiKey, { value -> if (value != geminiKey) { geminiFreeConfirmed = false; geminiPaidMode = false }; geminiKey = value }, modifier = Modifier.fillMaxWidth(), label = { Text("Gemini API-ключ") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Подтверждаю: Gemini API project имеет Free tier, Cloud Billing не включён", color = MutedText, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Switch(checked = geminiFreeConfirmed, onCheckedChange = { geminiFreeConfirmed = it }, enabled = !geminiPaidMode)
            }
            PlaybackSwitch("Разрешить платный режим Gemini", geminiPaidMode) { enabled -> geminiPaidMode = enabled; if (enabled) geminiFreeConfirmed = false }
            if (geminiPaidMode) {
                OutlinedTextField(geminiPaidBudget, { geminiPaidBudget = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Дневной лимит Gemini в Google Cloud (число, например 2.00)") }, singleLine = true)
                Text("Для платного Gemini Cloud Billing должен быть включён владельцем проекта. Перед продолжением приложение потребует явного подтверждения. Жёсткий бюджет нужно отдельно установить в Google Cloud; локальное поле само по себе не является биллинговым ограничителем.", color = Color(0xFFFFC56D), fontSize = 10.sp)
            }
            Text("Голос Fenrir выбирается автоматически. Модели транскрипции и TTS подбираются из разрешённого списка.", color = MutedText, fontSize = 11.sp)
            Button(
                onClick = {
                    try {
                        val teacherConfigured = teacherUrl.isNotBlank() && teacherKey.isNotBlank() && teacherModel.isNotBlank()
                        val teacherPartiallyConfigured = teacherUrl.isNotBlank() || teacherKey.isNotBlank() || teacherModel.isNotBlank()
                        if (teacherPartiallyConfigured && !teacherConfigured) {
                            throw IllegalStateException("Для профиля учителя заполни URL, API-ключ и ID модели.")
                        }
                        if (teacherConfigured && teacherPaidMode && (teacherPaidBudget.toDoubleOrNull() ?: 0.0) <= 0.0) {
                            throw IllegalStateException("Для платного учителя укажи положительный дневной лимит расходов у провайдера.")
                        }
                        if (geminiPaidMode && (geminiPaidBudget.toDoubleOrNull() ?: 0.0) <= 0.0) {
                            throw IllegalStateException("Для платного Gemini укажи положительный дневной лимит расходов в Google Cloud.")
                        }
                        if (geminiKey.isNotBlank() && !geminiUrl.trim().startsWith("https://")) {
                            throw IllegalStateException("Gemini API URL должен использовать HTTPS.")
                        }
                        store.put("gemini_url", geminiUrl.trim())
                        store.put("gemini_key", geminiKey.trim())
                        store.put("gemini_free_confirmed", geminiFreeConfirmed.toString())
                        store.put("gemini_billing_mode", if (geminiPaidMode) "PAID" else "FREE")
                        store.put("gemini_paid_confirmed", geminiPaidMode.toString())
                        store.put("gemini_paid_budget", geminiPaidBudget.trim())
                        if (teacherConfigured) {
                            val savedProfile = profileStore.save(
                                name = profileName.trim().ifBlank { "Главный учитель" },
                                url = teacherUrl.trim(),
                                apiKey = teacherKey.trim(),
                                model = teacherModel.trim(),
                                billingMode = if (teacherPaidMode) "PAID" else "FREE",
                                freeConfirmed = teacherFreeConfirmed,
                                paidConfirmed = teacherPaidMode,
                                paidBudget = teacherPaidBudget.trim(),
                                id = activeProfileId.takeIf { it.isNotBlank() }
                            )
                            activeProfileId = savedProfile.id
                            profiles = profileStore.list()
                        }
                        saveMessage = "Настройки сохранены в зашифрованном локальном хранилище."
                    } catch (error: Exception) {
                        saveMessage = "Не удалось сохранить настройки: ${error.message ?: "ошибка Android Keystore"}"
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Сохранить профиль и подключения") }
            Text(saveMessage, color = MutedText, fontSize = 10.sp)
            Text("Сетевые адаптеры подключены к учебному циклу в исходном коде. API-запросы начнутся только после запуска урока. Бесплатность endpoint и Free-tier проекта подтверждается пользователем: API не раскрывает приложению надёжный признак тарифа.", color = Color(0xFFFFC56D), fontSize = 10.sp)
        }
    }
}

@Composable
private fun SettingsPage(onOpenRequests: () -> Unit) {
    PageHeader("Ещё", "Аккаунт, подключения и параметры приложения")
    ProviderCredentialsCard()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        InfoCard("Аккаунт NeuroCore Live", "Регистрация и вход будут доступны всем пользователям. Аккаунт хранит историю и настройки.")
        InfoCard("Модели и бесплатный режим", "Каталог учителя загружается через совместимый /models API; для OpenRouter доступен автоматический free-router. Gemini использует отдельные модели транскрипции и синтеза. Переход на платный режим всегда требует ручного подтверждения.")
        InfoCard("Голос Gemini", "Выбран голос ${org.neurocore.live.ai.GeminiVoicePreferences.SELECTED_VOICE}, манера речи — ${org.neurocore.live.ai.GeminiVoicePreferences.SPEAKING_STYLE}. Настройка сохраняется при переключении совместимой голосовой модели.")
        InfoCard("Безопасность", "Ключи и профили провайдеров хранятся в зашифрованном локальном хранилище с Android Keystore. Секреты не встраиваются в APK и не коммитятся в GitHub.")
        InfoCard("Владелец платформы", "Почта для заявок: ${org.neurocore.live.auth.OwnerBootstrapConfig.APPROVAL_EMAIL}. Только сервер может подтвердить OWNER и ADMIN; обычный пользователь не сможет назначить себя владельцем.")
        Card(
            onClick = onOpenRequests,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = PanelBackground)
        ) {
            Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Заявки на регистрацию", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text("Просмотр заявок, одобрение или отклонение, назначение FRIEND либо защищённая передача OWNER.", color = MutedText, fontSize = 12.sp)
                Text("Открыть управление заявками  ›", color = Color(0xFF80B7FF), fontSize = 12.sp)
            }
        }
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun RegistrationRequestsPage() {
    PageHeader("Заявки", "Одна очередь заявок в приложении и по электронной почте")
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = PanelBackground)
        ) {
            Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Панель владельца", color = Color.White, fontWeight = FontWeight.SemiBold)
                Text(
                    "Каждая новая регистрация появится в этой очереди и одновременно отправит письмо на почту владельца. Список в приложении и письмо относятся к одной и той же заявке и показывают её актуальный статус.",
                    color = MutedText,
                    fontSize = 12.sp
                )
                Text(
                    "Почта владельца для уведомлений: ${org.neurocore.live.auth.OwnerBootstrapConfig.APPROVAL_EMAIL}. Сервер регистрации и отправка писем ещё не подключены, поэтому реальные письма и заявки пока не работают.",
                    color = Color(0xFFFFC56D),
                    fontSize = 11.sp
                )
            }
        }
        InfoCard(
            "Как рассматривается заявка",
            "Для каждой заявки владелец увидит подтверждённое имя, адрес электронной почты, провайдера входа и дату регистрации. И в приложении, и через ссылку из письма можно будет одобрить или отклонить одну и ту же заявку."
        )
        InfoCard(
            "Выбор роли",
            "Владелец может одобрить FRIEND, назначить ADMIN с ограниченными полномочиями либо выполнить отдельную защищённую передачу OWNER. Обычное одобрение не может создать второго владельца. ADMIN не получает право менять владельца или назначать других администраторов."
        )
        RegistrationRolePreview()
        InfoCard(
            "Защита",
            "Письмо содержит безопасную ссылку на страницу рассмотрения, где владелец после повторной проверки входа выбирает роль и подтверждает решение. Нельзя одобрить заявку простым открытием письма. Решение сохраняется на сервере; ожидающие заявки не получают доступ к звонкам."
        )
        InfoCard(
            "Состояние очереди",
            "Подключение backend API и защищённой веб-страницы необходимо, чтобы синхронизировать очередь, письма и решения. До этого экран является подготовленной частью интерфейса."
        )
    }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun RegistrationRolePreview() {
    var selectedRole by remember { mutableStateOf("FRIEND") }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = PanelBackground)
    ) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Предпросмотр выбора роли", color = Color.White, fontWeight = FontWeight.SemiBold)
            Text("Для заявки после подключения серверной очереди:", color = MutedText, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = selectedRole == "FRIEND",
                    onClick = { selectedRole = "FRIEND" },
                    label = { Text("FRIEND") }
                )
                FilterChip(
                    selected = selectedRole == "ADMIN",
                    onClick = { selectedRole = "ADMIN" },
                    label = { Text("ADMIN") }
                )
                FilterChip(
                    selected = selectedRole == "OWNER",
                    onClick = { selectedRole = "OWNER" },
                    label = { Text("OWNER · передача") }
                )
            }
            Text(
                when (selectedRole) {
                    "FRIEND" -> "Обычное одобрение: пользователь станет другом и сможет входить только по приглашению."
                    "ADMIN" -> "Администратор получает только ограниченные права, явно выданные владельцем. Он не может менять OWNER, назначать администраторов или управлять памятью мозга."
                    else -> "Передача владения: отдельное повторное подтверждение текущего владельца. Второй OWNER создан не будет."
                },
                color = MutedText,
                fontSize = 11.sp
            )
            Text(
                "Это пока макет выбора роли. Серверная проверка полномочий, сохранение решения и отправка уведомлений ещё не подключены.",
                color = Color(0xFFFFC56D),
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun InfoCard(title: String, description: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = PanelBackground)
    ) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
            Text(description, color = MutedText, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SpeakerOrb(title: String, subtitle: String, color: Color, speaking: Boolean) {
    val infinite = rememberInfiniteTransition(label = "speaker-orb")
    val pulse by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val scale by animateFloatAsState(
        targetValue = if (speaking) pulse else 1f,
        animationSpec = tween(220),
        label = "orb-scale"
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = color, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(subtitle, color = MutedText, fontSize = 10.sp)
        Spacer(Modifier.height(12.dp))
        Box(
            modifier = Modifier
                .size(104.dp)
                .scale(scale)
                .background(
                    Brush.radialGradient(
                        listOf(color.copy(alpha = 0.95f), color.copy(alpha = 0.55f), color.copy(alpha = 0.14f))
                    ),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                Modifier
                    .size(68.dp)
                    .background(
                        Brush.linearGradient(listOf(Color.White.copy(alpha = 0.42f), color, color.copy(alpha = 0.72f))),
                        CircleShape
                    )
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(if (speaking) "Говорит" else "Ожидает", color = if (speaking) color else MutedText, fontSize = 11.sp)
    }
}

@Composable
private fun PlaybackSwitch(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = Color.White, fontSize = 13.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
