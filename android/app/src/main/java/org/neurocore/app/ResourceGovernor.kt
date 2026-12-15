package org.neurocore.app

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File

data class ResourceSnapshot(
    val availableRamMb: Long,
    val appHeapLimitMb: Int,
    val usedStorageMb: Long,
    val freeStorageMb: Long,
    val thermalStatus: Int,
    val lowMemory: Boolean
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
        val usedByApp = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val thermal = if (android.os.Build.VERSION.SDK_INT >= 29) {
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
        } else 0
        return ResourceSnapshot(
            mi.availMem / (1024 * 1024), am.memoryClass,
            usedByApp / (1024 * 1024), free / (1024 * 1024),
            thermal, mi.lowMemory
        )
    }
    fun mayRunTraining(s: ResourceSnapshot): Boolean =
        !s.lowMemory && s.availableRamMb >= 256 && s.thermalStatus < PowerManager.THERMAL_STATUS_SEVERE &&
            s.freeStorageMb >= 256
}

@Composable
fun ResourceSettingsScreen() {
    val context = LocalContext.current
    val governor = remember { ResourceGovernor(context.applicationContext) }
    var snapshot by remember { mutableStateOf(governor.snapshot()) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) { snapshot = governor.snapshot() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Ресурсы NeuroCore", style = MaterialTheme.typography.headlineSmall)
        Text("Свободная RAM: ${snapshot.availableRamMb} МБ")
        Text("Лимит heap приложения Android: ${snapshot.appHeapLimitMb} МБ")
        Text("Занято файлами приложения: ${snapshot.usedStorageMb} МБ")
        Text("Свободно на разделе приложения: ${snapshot.freeStorageMb} МБ")
        Text("Тепловой статус Android: ${snapshot.thermalStatus}")
        Text(if (governor.mayRunTraining(snapshot)) "Тяжёлые задачи допущены по базовым ограничениям." else "Тяжёлое обучение приостановить: мало памяти, места или повышенная температура.")
        Button(onClick = { refresh++ }) { Text("Обновить показатели") }
        Text("Это мониторинг и предохранитель, а не ручное резервирование RAM: Android не позволяет обычному приложению безопасно выделить себе произвольную долю оперативной памяти. Настройка лимита обучения должна применяться к каждому тренеру отдельно.", style = MaterialTheme.typography.bodySmall)
    }
}
