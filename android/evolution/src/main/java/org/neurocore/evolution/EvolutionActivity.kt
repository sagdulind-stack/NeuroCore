package org.neurocore.evolution

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.lazy.LazyColumn

class EvolutionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { EvolutionApp() }
    }
}

private enum class LabTab(val title: String, val symbol: String, val hint: String) {
    WORLD("Мир", "◉", "3D-среда и управление симуляцией"),
    ORGANISMS("Организмы", "♙", "Список организмов и их состояние"),
    EXPERIMENTS("Эксперименты", "⌘", "Создание и настройка экспериментов"),
    ARCHIVE("Архив", "▤", "История экспериментов и умерших организмов"),
    SETTINGS("Настройки", "⚙", "Графика, управление и хранилище")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EvolutionApp() {
    var selectedTab by rememberSaveable { mutableStateOf(LabTab.WORLD) }
    var showSearch by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }

    BackHandler(enabled = selectedTab != LabTab.WORLD) {
        selectedTab = LabTab.WORLD
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFF75D5C2),
            secondary = Color(0xFF9AB7FF),
            background = Color(0xFF0A111B),
            surface = Color(0xFF121D2A),
            surfaceVariant = Color(0xFF1C2A3A)
        )
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("NeuroCore Evolution", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                            Text(selectedTab.hint, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                        }
                    },
                    navigationIcon = {
                        TextButton(onClick = { showAbout = true }) { Text("NC", fontWeight = FontWeight.Bold) }
                    },
                    actions = {
                        TextButton(onClick = { showSearch = true }) { Text("Поиск") }
                    }
                )
            },
            bottomBar = {
                NavigationBar(containerColor = Color(0xFF101A27)) {
                    LabTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            icon = { Text(tab.symbol, fontSize = 18.sp) },
                            label = { Text(tab.title, fontSize = 10.sp, maxLines = 1) }
                        )
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (selectedTab) {
                    LabTab.WORLD -> WorldScreen()
                    LabTab.ORGANISMS -> OrganismsScreen()
                    LabTab.EXPERIMENTS -> ExperimentsScreen()
                    LabTab.ARCHIVE -> ArchiveScreen()
                    LabTab.SETTINGS -> SettingsScreen()
                }
            }
        }

        if (showSearch) {
            val matches = LabTab.entries.filter {
                it.title.contains(searchText, ignoreCase = true) ||
                    it.hint.contains(searchText, ignoreCase = true)
            }
            AlertDialog(
                onDismissRequest = { showSearch = false; searchText = "" },
                title = { Text("Найти раздел") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Название или описание") }
                        )
                        matches.forEach { tab ->
                            OutlinedButton(
                                onClick = {
                                    selectedTab = tab
                                    showSearch = false
                                    searchText = ""
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("${tab.symbol}   ${tab.title}") }
                        }
                        if (matches.isEmpty()) Text("Раздел не найден. Попробуй другое слово.")
                    }
                },
                confirmButton = { TextButton(onClick = { showSearch = false; searchText = "" }) { Text("Закрыть") } }
            )
        }

        if (showAbout) {
            AlertDialog(
                onDismissRequest = { showAbout = false },
                title = { Text("NeuroCore Evolution") },
                text = {
                    Text("Отдельная экспериментальная 3D-лаборатория. Она устанавливается рядом с основным NeuroCore и не изменяет его данные. Текущая версия — ранняя основа 3D-сцены и навигации.")
                },
                confirmButton = { TextButton(onClick = { showAbout = false }) { Text("Понятно") } }
            )
        }
    }
}

@Composable
private fun WorldScreen() {
    var running by rememberSaveable { mutableStateOf(false) }
    var speed by rememberSaveable { mutableFloatStateOf(1f) }
    var showSkeleton by rememberSaveable { mutableStateOf(false) }
    var glView by remember { mutableStateOf<EvolutionGLView?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(running, speed, showSkeleton, glView) {
        glView?.setSimulationState(running, speed, showSkeleton)
    }
    DisposableEffect(glView, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glView?.onResume()
                Lifecycle.Event.ON_PAUSE -> glView?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glView?.onPause()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Лаборатория", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text("Локальная 3D-сцена на этом телефоне", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(color = Color(0xFF173B39), shape = RoundedCornerShape(50)) {
                    Text("3D · OpenGL ES", Modifier.padding(horizontal = 12.dp, vertical = 7.dp), color = Color(0xFF8FE5D2), fontSize = 11.sp)
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().height(390.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF07111D)),
                shape = RoundedCornerShape(24.dp)
            ) {
                AndroidView(
                    factory = { context ->
                        EvolutionGLView(context).also {
                            glView = it
                            it.setSimulationState(running, speed, showSkeleton)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    update = {
                        glView = it
                        it.setSimulationState(running, speed, showSkeleton)
                    }
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { running = !running }, modifier = Modifier.weight(1f)) {
                    Text(if (running) "Пауза" else "Запустить")
                }
                OutlinedButton(
                    onClick = { running = false; speed = 1f },
                    modifier = Modifier.weight(1f)
                ) { Text("Сбросить темп") }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Скорость движения")
                        Text("${"%.1f".format(speed)}×", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    }
                    Slider(value = speed, onValueChange = { speed = it }, valueRange = 0.25f..4f)
                    Text(
                        "Потяни по 3D-модели, чтобы повернуть камеру. Сведи или разведи пальцы, чтобы приблизить или отдалить.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
            }
        }
        item {
            OutlinedButton(onClick = { showSkeleton = !showSkeleton }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showSkeleton) "Показать внешнюю форму" else "Показать скелет")
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF18283A))) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Что сейчас работает", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Настоящая 3D-отрисовка через OpenGL ES на Android. Это пока демонстрация 3D-тела и управления камерой, а не готовая физическая симуляция организма или подключённый нейронный мозг.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun OrganismsScreen() {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Организмы", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Здесь будут отдельные NeuroCore: каждый со своим мозгом, телом, памятью и историей.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Организмы ещё не созданы", fontWeight = FontWeight.SemiBold)
                Text(
                    "Список появится после подключения независимых экземпляров нейронного ядра. Сейчас экран не показывает выдуманные показатели или ложный прогресс.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ExperimentsScreen() {
    var experimentName by rememberSaveable { mutableStateOf("Новый эксперимент") }
    var created by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Эксперименты", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Каждый эксперимент должен иметь собственный мир, seed и независимую популяцию.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = experimentName,
            onValueChange = { experimentName = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Название") },
            singleLine = true
        )
        Button(
            onClick = { if (experimentName.isNotBlank()) created += 1 },
            enabled = experimentName.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Добавить в список планов") }
        if (created > 0) {
            Text("Черновиков создано: $created", color = MaterialTheme.colorScheme.primary)
            Text(
                "Это пока локальный счётчик интерфейса. Запуск и сохранение настоящего эксперимента будут подключены к движку отдельно.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp
            )
        }
    }
}

@Composable
private fun ArchiveScreen() {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Архив", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("Здесь будут храниться завершённые эксперименты и записи об умерших организмах.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Text("Архив пока пуст. Данные не создаются искусственно и не удаляются автоматически.", Modifier.padding(18.dp))
        }
    }
}

@Composable
private fun SettingsScreen() {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Настройки", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        SettingInfo("Графика", "3D-рендерер OpenGL ES 2.0. Настройки качества и частоты кадров будут добавлены после измерений на HONOR ELI-NX9.")
        SettingInfo("Хранилище", "Планируемый лимит локальных данных — 10 ГБ. Подключение Google Диска через OAuth и Drive API ещё не реализовано.")
        SettingInfo("Приватность", "Агенты должны работать без доступа к интернету и внешним ИИ. Сетевой доступ для облачного резервирования будет изолирован от симуляции.")
        SettingInfo("Совместимость", "Evolution устанавливается отдельно от основного NeuroCore и использует отдельный идентификатор приложения.")
    }
}

@Composable
private fun SettingInfo(title: String, body: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
    }
}
