package org.neurocore.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ResourceSnapshot(
    val availableRamMb: Long,
    val appHeapLimitMb: Int,
    val usedStorageMb: Long,
    val freeStorageMb: Long,
    val thermalStatus: Int,
    val lowMemory: Boolean,
    val batteryPercent: Int,
    val charging: Boolean
)

/** Conservative admission control. It never attempts to reserve all RAM or bypass Android thermal limits. */
class ResourceGovernor(private val context: Context) {
    fun snapshot(): ResourceSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val root = context.filesDir
        val stat = android.os.StatFs(root.absolutePath)
        val total = stat.totalBytes
        val free = stat.availableBytes
        val thermal = if (android.os.Build.VERSION.SDK_INT >= 29) {
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
        } else 0
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val batteryStatus = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = batteryStatus == BatteryManager.BATTERY_STATUS_CHARGING || batteryStatus == BatteryManager.BATTERY_STATUS_FULL
        return ResourceSnapshot(
            mi.availMem / (1024 * 1024), am.memoryClass,
            (total - free).coerceAtLeast(0L) / (1024 * 1024), free / (1024 * 1024),
            thermal, mi.lowMemory, percent, charging
        )
    }
    private val prefs = context.getSharedPreferences("neurocore_resource_limits", Context.MODE_PRIVATE)
    var minimumFreeRamMb: Int
        get() = prefs.getInt("minimum_free_ram_mb", 256).coerceIn(128, 2048)
        set(value) { prefs.edit().putInt("minimum_free_ram_mb", value.coerceIn(128, 2048)).apply() }
    var minimumFreeStorageMb: Int
        get() = prefs.getInt("minimum_free_storage_mb", 512).coerceIn(128, 8192)
        set(value) { prefs.edit().putInt("minimum_free_storage_mb", value.coerceIn(128, 8192)).apply() }

    fun mayRunTraining(s: ResourceSnapshot): Boolean =
        !s.lowMemory && s.availableRamMb >= minimumFreeRamMb &&
            s.thermalStatus < PowerManager.THERMAL_STATUS_SEVERE &&
            s.freeStorageMb >= minimumFreeStorageMb &&
            (s.batteryPercent < 0 || s.batteryPercent >= 15 || s.charging)

    /** Qwen's RAM has already been allocated; do not require the pre-load free-RAM reserve again. */
    fun mayContinueLoadedTeacher(s: ResourceSnapshot): Boolean =
        !s.lowMemory &&
            s.availableRamMb >= minimumFreeRamMb &&
            s.thermalStatus < PowerManager.THERMAL_STATUS_SEVERE &&
            s.freeStorageMb >= minimumFreeStorageMb &&
            (s.batteryPercent < 0 || s.batteryPercent >= 15 || s.charging)
}

@Composable
fun ResourceSettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val governor = remember { ResourceGovernor(context.applicationContext) }
    val teacher = remember { OfflineTeacherModelManager.get(context.applicationContext) }
    val teacherState by teacher.state.collectAsState()
    var snapshot by remember { mutableStateOf(governor.snapshot()) }
    var refresh by remember { mutableIntStateOf(0) }
    var minRam by remember { mutableFloatStateOf(governor.minimumFreeRamMb.toFloat()) }
    var minStorage by remember { mutableFloatStateOf(governor.minimumFreeStorageMb.toFloat()) }
    var nculVersion by remember { mutableStateOf(NculPackageManager.installedVersion(context)) }
    var nculDomains by remember { mutableStateOf(NculPackageManager.installedDomains(context)) }
    var nculMessage by remember { mutableStateOf("NCUL пока не установлена. Выбери файл обучающего модуля .ncul из релизов GitHub.") }
    var nculInstalling by remember { mutableStateOf(false) }
    val nculPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            nculInstalling = true
            val result = withContext(Dispatchers.IO) { NculPackageManager.installFrom(context, uri) }
            nculInstalling = false
            nculMessage = result.message
            nculVersion = NculPackageManager.installedVersion(context)
            nculDomains = NculPackageManager.installedDomains(context)
        }
    }
    LaunchedEffect(refresh) { snapshot = governor.snapshot() }
    LaunchedEffect(Unit) { teacher.refresh() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Ресурсы NeuroCore", style = MaterialTheme.typography.headlineSmall)
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Офлайн-учитель Qwen3 1.7B", style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        teacherState.ready -> "Qwen запущен и готов обучать."
                        teacherState.loading -> "Qwen загружается в оперативную память…"
                        teacherState.downloading -> "Скачивание Qwen: ${(teacherState.progress * 100).toInt()}%"
                        teacherState.installed -> "Модель установлена, но сам Qwen ещё не запущен."
                        else -> "Модель Qwen ещё не установлена."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                if (teacherState.downloading) LinearProgressIndicator(progress = { teacherState.progress }, modifier = Modifier.fillMaxWidth())
                if (teacherState.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (teacherState.message.isNotBlank()) Text(teacherState.message, style = MaterialTheme.typography.bodySmall)
                Button(
                    onClick = {
                        if (teacherState.installed) {
                            scope.launch { teacher.loadTeacher() }
                        } else {
                            teacher.startDownload()
                        }
                    },
                    enabled = !teacherState.loading && !teacherState.downloading && !teacherState.ready,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (teacherState.installed) "Запустить Qwen" else "Скачать модель Qwen")
                }
                if (teacherState.ready) {
                    OutlinedButton(onClick = { teacher.unloadTeacher() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Остановить Qwen")
                    }
                }
                Text(
                    "Сначала скачай модель (если её ещё нет), затем отдельно нажми «Запустить Qwen». После этого переходи в «Обучение слуху» и нажимай «Обучить».",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("NeuroCore Universal Learning", style = MaterialTheme.typography.titleMedium)
                Text("Единая программа: слух, зрение, язык, память, мышление, школьные и университетские предметы.")
                Text("Установленная версия: ${nculVersion ?: "нет"}")
                Text(nculMessage, style = MaterialTheme.typography.bodySmall)
                nculDomains.forEach { domain ->
                    Text(domain.title, style = MaterialTheme.typography.titleSmall)
                    Text(domain.tracks.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = { nculPicker.launch(arrayOf("application/octet-stream", "application/x-ncul")) },
                    enabled = !nculInstalling,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (nculInstalling) "Проверяю и устанавливаю…" else "Установить / переключить версию NCUL (.ncul)") }
                if (nculInstalling) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Пакет проверяется по SHA-256 и устанавливается отдельно от нейронной памяти. Для приватного GitHub не требуется встраивать токен в APK.", style = MaterialTheme.typography.bodySmall)
            }
        }
        CloudStorageScreen()
        Text("Свободная RAM: ${snapshot.availableRamMb} МБ")
        Text("Лимит heap приложения Android: ${snapshot.appHeapLimitMb} МБ")
        Text("Занято на разделе накопителя: ${snapshot.usedStorageMb} МБ")
        Text("Свободно на разделе приложения: ${snapshot.freeStorageMb} МБ")
        Text("Тепловой статус Android: ${snapshot.thermalStatus}")
        Text("Батарея: ${if (snapshot.batteryPercent >= 0) "${snapshot.batteryPercent}%" else "н/д"} · зарядка: ${if (snapshot.charging) "да" else "нет"}")
        Text("Минимальный свободный запас RAM: ${minRam.toInt()} МБ")
        Slider(value = minRam, onValueChange = { minRam = it; governor.minimumFreeRamMb = it.toInt() }, valueRange = 128f..2048f, steps = 14)
        Text("Минимальный свободный запас накопителя: ${minStorage.toInt()} МБ")
        Slider(value = minStorage, onValueChange = { minStorage = it; governor.minimumFreeStorageMb = it.toInt() }, valueRange = 128f..8192f, steps = 30)
        Text(if (governor.mayRunTraining(snapshot)) "Тяжёлые задачи допущены по базовым ограничениям." else "Тяжёлое обучение приостановить: мало памяти, места, низкий заряд или повышенная температура.")
        Button(onClick = { refresh++ }) { Text("Обновить показатели") }
        Text("Эти значения задают неприкосновенный запас свободных ресурсов: обучение останавливается, если свободной RAM или места становится меньше порога, заряд ниже 15% без зарядки, либо Android сообщает о высокой температуре. Это не резервирование RAM — обычное приложение Android не может безопасно выделить себе произвольную долю памяти.", style = MaterialTheme.typography.bodySmall)
    }
}
