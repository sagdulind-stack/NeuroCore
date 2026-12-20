package org.neurocore.app

import org.neurocore.app.service.BrainService

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Properties
import java.util.UUID
import kotlin.math.min

private data class WorldObject(
    val id: String = UUID.randomUUID().toString(),
    val kind: String,
    val x: Float,
    val z: Float,
    val scale: Float = 1f
)

private class BodyWorldStore(context: Context) {
    private val file = File(ModelProfileStore.storageRoot(context), "body_world/world.properties").apply { parentFile?.mkdirs() }

    fun load(): List<WorldObject> = runCatching {
        val p = Properties().apply { file.inputStream().use(::load) }
        val count = (p.getProperty("count") ?: "0").toInt().coerceIn(0, 64)
        (0 until count).map { i ->
            WorldObject(
                id = p.getProperty("$i.id") ?: UUID.randomUUID().toString(),
                kind = p.getProperty("$i.kind") ?: "cube",
                x = (p.getProperty("$i.x") ?: "0").toFloat().coerceIn(-4f, 4f),
                z = (p.getProperty("$i.z") ?: "2").toFloat().coerceIn(0f, 8f),
                scale = (p.getProperty("$i.scale") ?: "1").toFloat().coerceIn(0.5f, 1.5f)
            )
        }
    }.getOrDefault(emptyList())

    fun loadBodyX(): Float = runCatching { Properties().apply { file.inputStream().use(::load) }.getProperty("body_x", "0").toFloat().coerceIn(-4f, 4f) }.getOrDefault(0f)

    fun save(items: List<WorldObject>, bodyX: Float) {
        val safe = items.take(64)
        val p = Properties().apply {
            setProperty("count", safe.size.toString())
            setProperty("body_x", bodyX.coerceIn(-4f, 4f).toString())
            safe.forEachIndexed { i, o ->
                setProperty("$i.id", o.id)
                setProperty("$i.kind", o.kind)
                setProperty("$i.x", o.x.toString())
                setProperty("$i.z", o.z.toString())
                setProperty("$i.scale", o.scale.toString())
            }
        }
        val tmp = File(file.parentFile, "world.tmp")
        tmp.outputStream().use { p.store(it, "NeuroCore bounded local world"); it.fd.sync() }
        try {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

@Composable
fun BodyWorldScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember { BodyWorldStore(context.applicationContext) }
    val objects = remember { mutableStateListOf<WorldObject>().apply { addAll(store.load()) } }
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Мир загружен. Сцена локальная и ограничена 64 предметами.") }
    var bodyX by remember { mutableFloatStateOf(store.loadBodyX()) }
    var autoStep by remember { mutableIntStateOf(0) }
    var showManualCreate by remember { mutableStateOf(false) }
    var agentActions by remember { mutableIntStateOf(0) }
    val governor = remember { ResourceGovernor(context.applicationContext) }
    val brainStateFile = remember { File(ModelProfileStore.storageRoot(context), "neurocore_brain/brain_state.bin").apply { parentFile?.mkdirs() } }
    var brainReady by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val ready = withContext(Dispatchers.IO) {
            if (!NeuroCoreBridge.isLoaded()) {
                false
            } else if (BrainService.currentBrainRunning) {
                // The foreground service already owns the live brain. Never replace its state
                // merely because the user opened the world screen.
                true
            } else if (brainStateFile.isFile && NeuroCoreBridge.validateState(brainStateFile.absolutePath)) {
                runCatching { NeuroCoreBridge.loadState(brainStateFile.absolutePath) }.getOrDefault(false)
            } else {
                true
            }
        }
        brainReady = ready
        if (!ready) message = "Импульсное ядро недоступно. Мир можно просматривать, но запуск агента отключён."
    }

    fun persist() {
        runCatching { store.save(objects.toList(), bodyX) }
            .onFailure { message = it.message ?: "Ошибка сохранения мира." }
    }

    LaunchedEffect(running) {
        while (running) {
            delay(1500)
            val resources = governor.snapshot()
            if (governor.mayRunTraining(resources) && objects.size < 64) {
                // A user-taught action sequence can control the agent; otherwise use a bounded exploration policy.
                val learnedPlan = NeuroCoreBridge.generateText("План действий NeuroCore в мире", 240)
                val actions = learnedPlan.split(";").map { it.trim().lowercase() }.filter { it.isNotBlank() }
                val command = actions.getOrNull(autoStep % actions.size.coerceAtLeast(1)).orEmpty()
                val learnedAction = when {
                    command.contains("создай куб") || command == "куб" -> if (objects.size < 64) { objects.add(WorldObject(kind = "cube", x = bodyX, z = 2f)); message = "NeuroCore выполнил выученную команду: создал куб."; true } else false
                    command.contains("создай шар") || command == "шар" -> if (objects.size < 64) { objects.add(WorldObject(kind = "sphere", x = bodyX, z = 2f)); message = "NeuroCore выполнил выученную команду: создал шар."; true } else false
                    command.contains("создай дерево") || command == "дерево" -> if (objects.size < 64) { objects.add(WorldObject(kind = "tree", x = bodyX, z = 2f)); message = "NeuroCore выполнил выученную команду: создал дерево."; true } else false
                    command.contains("создай рисунок") || command == "рисунок" -> if (objects.size < 64) { objects.add(WorldObject(kind = "drawing", x = bodyX, z = 2f)); message = "NeuroCore выполнил выученную команду: создал рисунок."; true } else false
                    command.contains("влево") -> { bodyX = (bodyX - 0.5f).coerceAtLeast(-4f); message = "NeuroCore выполнил выученную команду: движение влево."; true }
                    command.contains("вправо") -> { bodyX = (bodyX + 0.5f).coerceAtMost(4f); message = "NeuroCore выполнил выученную команду: движение вправо."; true }
                    else -> false
                }
                if (learnedAction) { persist(); autoStep = (autoStep + 1) % actions.size.coerceAtLeast(1) }
                else {
                    when (autoStep % 4) {
                        0 -> { bodyX = (bodyX + 0.35f).coerceAtMost(4f); persist(); message = "NeuroCore перемещает своё тело вправо." }
                        1 -> { bodyX = (bodyX - 0.2f).coerceAtLeast(-4f); persist(); message = "NeuroCore исследует пространство." }
                        2 -> {
                            val kind = listOf("cube", "sphere", "tree", "drawing")[(agentActions % 4)]
                            objects.add(WorldObject(kind = kind, x = bodyX, z = 2f + (agentActions % 4)))
                            persist(); agentActions++; message = "NeuroCore самостоятельно создал предмет: $kind."
                        }
                        else -> { bodyX = (bodyX + 0.15f).coerceIn(-4f, 4f); persist(); message = "NeuroCore выполняет следующий шаг в общем мире." }
                    }
                    autoStep = (autoStep + 1) % 4
                }
            } else {
                running = false
                message = "Автономные действия приостановлены: ограничения RAM, свободного места или температуры устройства."
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Тело и общий мир", style = MaterialTheme.typography.headlineSmall)
        Text("Одна сцена: человекоподобный аватар, пол и свободное пространство. Предметы остаются в этом же мире.")
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("3D-скелет NeuroCore", style = MaterialTheme.typography.titleMedium)
                AndroidView(
                    factory = { viewContext -> HumanBody3DView(viewContext) },
                    update = { view -> view.setAgentPose(bodyX, running) },
                    modifier = Modifier.fillMaxWidth().height(270.dp)
                )
                Text("Прототип 3D-скелета: суставы, сегменты рук и ног, пять пальцев на каждой кисти и пять пальцев на каждой стопе. Это пока скелетный манекен, не детализированная анатомическая модель.", style = MaterialTheme.typography.bodySmall)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Сцена NeuroCore", style = MaterialTheme.typography.titleMedium)
                    Text(if (running) "Симуляция включена" else "Пауза")
                }
                Canvas(Modifier.fillMaxWidth().height(300.dp).background(Color(0xFF090F1D))) {
                    val w = size.width
                    val h = size.height
                    val horizon = h * 0.57f
                    // Ground plane and perspective grid.
                    drawRect(Color(0xFF111C2D), topLeft = Offset(0f, horizon), size = Size(w, h - horizon))
                    val floor = Path().apply {
                        moveTo(0f, horizon); lineTo(w, horizon); lineTo(w, h); lineTo(0f, h); close()
                    }
                    drawPath(floor, Color(0xFF14243A), style = Stroke(width = 2f))
                    for (i in -5..5) {
                        val x = w * (0.5f + i * 0.11f)
                        drawLine(Color(0xFF28415D), Offset(w * 0.5f, horizon), Offset(x, h), 1f)
                    }
                    for (i in 1..5) {
                        val y = horizon + (h - horizon) * i / 6f
                        drawLine(Color(0xFF28415D), Offset(0f, y), Offset(w, y), 1f)
                    }
                    // Human-like placeholder avatar: head, torso, arms and legs.
                    val cx = w * (0.34f + bodyX * 0.035f)
                    val headY = h * 0.25f
                    drawCircle(Color(0xFFE7C6A8), radius = min(w, h) * 0.055f, center = Offset(cx, headY))
                    drawRoundRect(Color(0xFF4F9BDB), Offset(cx - w * 0.075f, h * 0.32f),
                        Size(w * 0.15f, h * 0.20f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(18f))
                    drawLine(Color(0xFFE7C6A8), Offset(cx - w * 0.07f, h * 0.35f), Offset(cx - w * 0.13f, h * 0.49f), w * 0.035f)
                    drawLine(Color(0xFFE7C6A8), Offset(cx + w * 0.07f, h * 0.35f), Offset(cx + w * 0.13f, h * 0.49f), w * 0.035f)
                    drawLine(Color(0xFF344A68), Offset(cx - w * 0.035f, h * 0.52f), Offset(cx - w * 0.06f, h * 0.69f), w * 0.045f)
                    drawLine(Color(0xFF344A68), Offset(cx + w * 0.035f, h * 0.52f), Offset(cx + w * 0.06f, h * 0.69f), w * 0.045f)
                    // Objects share the same floor coordinate system.
                    objects.forEach { obj ->
                        val ox = w * (0.68f + obj.x * 0.055f)
                        val oy = horizon + (h - horizon) * (0.18f + obj.z / 12f)
                        val r = min(w, h) * 0.045f * obj.scale
                        when (obj.kind) {
                            "sphere" -> drawCircle(Color(0xFFFFB74D), r, Offset(ox, oy - r))
                            "tree" -> {
                                drawRect(Color(0xFF8D5A36), Offset(ox-r*0.18f, oy-r*1.6f), Size(r*0.36f,r*1.6f))
                                drawCircle(Color(0xFF55B879), r*1.1f, Offset(ox,oy-r*2.1f))
                            }
                            "drawing" -> {
                                val p = Path().apply {
                                    moveTo(ox-r,oy); cubicTo(ox-r,oy-r*2,ox+r,oy-r*2,ox+r,oy)
                                }
                                drawPath(p, Color(0xFFE879C8), style = Stroke(width = 4f))
                            }
                            else -> drawRect(Color(0xFF8D9DB5), Offset(ox-r,oy-r*1.5f), Size(r*2,r*1.5f))
                        }
                    }
                    drawLine(Color(0xFF7DA7D8), Offset(0f,horizon), Offset(w,horizon), 2f)
                }
                Text("Аватар: условная человекоподобная модель · предметов: ${objects.size}/64", style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = brainReady, onClick = { running = !running }) { Text(if (running) "Пауза" else "Запустить") }
            OutlinedButton(onClick = { bodyX = (bodyX + 1f).coerceAtMost(4f); persist(); message = "Положение аватара изменено." }) { Text("Шаг вправо") }
            OutlinedButton(onClick = { bodyX = (bodyX - 1f).coerceAtLeast(-4f); persist(); message = "Положение аватара изменено." }) { Text("Шаг влево") }
        }
        Text("Ручное создание — отдельный инструмент пользователя", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { showManualCreate = true }, enabled = objects.size < 64, modifier = Modifier.fillMaxWidth()) { Text("Открыть окно создания предметов") }
        if (showManualCreate) {
            AlertDialog(
                onDismissRequest = { showManualCreate = false },
                title = { Text("Создать предмет вручную") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Предмет появится в том же мире. Основное создание предметов выполняет NeuroCore.")
                        listOf("cube" to "Куб", "sphere" to "Шар", "tree" to "Дерево", "drawing" to "Рисунок").forEach { (kind, label) ->
                            OutlinedButton(enabled = objects.size < 64, onClick = { objects.add(WorldObject(kind = kind, x = 0f, z = 2f)); persist(); showManualCreate = false }, modifier = Modifier.fillMaxWidth()) { Text(label) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showManualCreate = false }) { Text("Закрыть") } }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { objects.clear(); persist(); message = "Предметы очищены; аватар и мир сохранены." }) { Text("Очистить предметы") }
            OutlinedButton(onClick = { persist(); message = "Мир сохранён." }) { Text("Сохранить мир") }
        }
        Text(message, style = MaterialTheme.typography.bodySmall)
        Text(
            "Технический статус: NeuroCore уже выполняет ограниченную автономную политику мира — перемещает аватар и создаёт простые объекты по одному действию за интервал. Это ещё не LLM-планирование, не физический симулятор и не генеративная модель 3D-объектов. Ручное создание вынесено в отдельное окно.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
