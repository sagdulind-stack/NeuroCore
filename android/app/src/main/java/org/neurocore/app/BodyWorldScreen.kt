package org.neurocore.app

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.neurocore.app.service.BrainService
import java.io.File
import java.util.Properties
import java.util.UUID

private class BodyWorldStore(context: Context) {
    private val file = File(ModelProfileStore.storageRoot(context), "body_world/world.properties")
        .apply { parentFile?.mkdirs() }

    fun load(): List<BodyWorldObject> = runCatching {
        val p = Properties().apply { file.inputStream().use(::load) }
        val count = (p.getProperty("count") ?: "0").toInt().coerceIn(0, 64)
        (0 until count).map { i ->
            BodyWorldObject(
                id = p.getProperty("$i.id") ?: UUID.randomUUID().toString(),
                kind = p.getProperty("$i.kind") ?: "cube",
                x = (p.getProperty("$i.x") ?: "0").toFloat().coerceIn(-6f, 6f),
                z = (p.getProperty("$i.z") ?: "2").toFloat().coerceIn(-6f, 6f),
                scale = (p.getProperty("$i.scale") ?: "1").toFloat().coerceIn(0.35f, 2f)
            )
        }
    }.getOrDefault(emptyList())

    fun loadBodyX(): Float = runCatching {
        Properties().apply { file.inputStream().use(::load) }
            .getProperty("body_x", "0").toFloat().coerceIn(-4f, 4f)
    }.getOrDefault(0f)

    fun save(items: List<BodyWorldObject>, bodyX: Float) {
        val safe = items.take(64)
        val p = Properties().apply {
            setProperty("count", safe.size.toString())
            setProperty("body_x", bodyX.coerceIn(-4f, 4f).toString())
            safe.forEachIndexed { i, item ->
                setProperty("$i.id", item.id)
                setProperty("$i.kind", item.kind)
                setProperty("$i.x", item.x.toString())
                setProperty("$i.z", item.z.toString())
                setProperty("$i.scale", item.scale.toString())
            }
        }
        val temp = File(file.parentFile, "world.tmp")
        temp.outputStream().use { output ->
            p.store(output, "NeuroCore 3D world")
            output.fd.sync()
        }
        try {
            java.nio.file.Files.move(
                temp.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            java.nio.file.Files.move(
                temp.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
        }
    }
}

@Composable
fun BodyWorldScreen() {
    val context = LocalContext.current.applicationContext
    val store = remember { BodyWorldStore(context) }
    val objects = remember { mutableStateListOf<BodyWorldObject>().apply { addAll(store.load()) } }
    val worldView = remember { BodyWorld3DView(context) }
    val governor = remember { ResourceGovernor(context) }

    var bodyX by remember { mutableFloatStateOf(store.loadBodyX()) }
    var running by remember { mutableStateOf(false) }
    var brainReady by remember { mutableStateOf(false) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("3D-мир загружен. Состояние хранится отдельно для выбранной модели.") }

    fun persist() {
        runCatching { store.save(objects.toList(), bodyX) }
            .onFailure { message = it.message ?: "Не удалось сохранить 3D-мир." }
    }

    DisposableEffect(worldView) {
        worldView.onResume()
        onDispose {
            worldView.onPause()
        }
    }

    LaunchedEffect(Unit) {
        if (NeuroCoreBridge.isLoaded()) {
            if (!BrainService.currentBrainRunning) {
                runCatching {
                    ContextCompat.startForegroundService(
                        context,
                        Intent(context, BrainService::class.java).setAction(BrainService.START_BRAIN)
                    )
                }
            }
            var waitAttempts = 0
            while (!BrainService.currentBrainRunning && waitAttempts < 40) {
                delay(100)
                waitAttempts++
            }
        }
        brainReady = NeuroCoreBridge.isLoaded() && BrainService.currentBrainRunning
        if (!brainReady) {
            message = "Импульсное ядро не запущено. Проверь загрузку нативного ядра и службу NeuroCore."
        } else {
            message = "Импульсное ядро подключено. Мир использует его выученные команды без случайных действий-заглушек."
        }
    }

    LaunchedEffect(bodyX, running, objects.toList()) {
        worldView.updateScene(bodyX, running, objects.toList())
    }

    LaunchedEffect(running) {
        while (running) {
            delay(1500)
            val resources = withContext(Dispatchers.IO) { governor.snapshot() }
            if (!governor.mayRunTraining(resources)) {
                running = false
                message = "Симуляция приостановлена: ограничение ресурсов или температуры устройства."
                break
            }
            val learnedPlan = withContext(Dispatchers.IO) {
                NeuroCoreBridge.generateText("План действий NeuroCore в мире", 160).trim().lowercase()
            }
            val actionApplied = when {
                learnedPlan.contains("влево") -> {
                    bodyX = (bodyX - 0.35f).coerceAtLeast(-4f)
                    message = "Ядро выбрало действие: движение влево."
                    true
                }
                learnedPlan.contains("вправо") -> {
                    bodyX = (bodyX + 0.35f).coerceAtMost(4f)
                    message = "Ядро выбрало действие: движение вправо."
                    true
                }
                learnedPlan.contains("вперёд") || learnedPlan.contains("вперед") -> {
                    message = "Ядро выбрало движение вперёд. Положение по глубине пока не изменяется."
                    true
                }
                learnedPlan.contains("создай куб") || learnedPlan.trim() == "куб" -> {
                    if (objects.size >= 64) {
                        message = "Достигнут лимит 64 предмета."
                        false
                    } else {
                        objects.add(BodyWorldObject(UUID.randomUUID().toString(), "cube", bodyX, 1.8f))
                        message = "Ядро выбрало создание куба."
                        true
                    }
                }
                learnedPlan.contains("создай шар") || learnedPlan.trim() == "шар" -> {
                    if (objects.size >= 64) {
                        message = "Достигнут лимит 64 предмета."
                        false
                    } else {
                        objects.add(BodyWorldObject(UUID.randomUUID().toString(), "sphere", bodyX, 1.8f))
                        message = "Ядро выбрало создание шара."
                        true
                    }
                }
                learnedPlan.contains("создай дерево") || learnedPlan.trim() == "дерево" -> {
                    if (objects.size >= 64) {
                        message = "Достигнут лимит 64 предмета."
                        false
                    } else {
                        objects.add(BodyWorldObject(UUID.randomUUID().toString(), "tree", bodyX, 1.8f))
                        message = "Ядро выбрало создание дерева."
                        true
                    }
                }
                else -> false
            }
            if (actionApplied) {
                persist()
            } else {
                running = false
                message = if (learnedPlan.isBlank()) {
                    "Ядро пока не сформировало выученную команду для мира. Случайные движения отключены."
                } else {
                    "Ответ ядра не содержит допустимой команды мира: «${learnedPlan.take(100)}». Симуляция остановлена."
                }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Тело и мир", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Единая интерактивная 3D-сцена на OpenGL ES: человекоподобное тело, пол, перспектива и предметы в общих мировых координатах."
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AndroidView(
                    factory = { worldView },
                    modifier = Modifier.fillMaxWidth().height(390.dp)
                )
                Text(
                    "Проводи пальцем по сцене, чтобы вращать камеру. Перемещение тела и предметы отображаются в одной 3D-системе координат.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Объектов: ${objects.size}/64 · Положение тела: ${"%.2f".format(bodyX)}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = brainReady,
                onClick = {
                    running = !running
                    message = if (running) "Ожидаю следующую выученную команду ядра…" else "Симуляция остановлена."
                },
                modifier = Modifier.weight(1f)
            ) { Text(if (running) "Остановить" else "Запустить действия ядра") }
            OutlinedButton(
                enabled = objects.size < 64,
                onClick = { showCreateDialog = true },
                modifier = Modifier.weight(1f)
            ) { Text("Создать предмет") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                bodyX = (bodyX - 0.5f).coerceAtLeast(-4f)
                persist()
                message = "Тело перемещено влево."
            }, modifier = Modifier.weight(1f)) { Text("Влево") }
            OutlinedButton(onClick = {
                bodyX = (bodyX + 0.5f).coerceAtMost(4f)
                persist()
                message = "Тело перемещено вправо."
            }, modifier = Modifier.weight(1f)) { Text("Вправо") }
        }
        OutlinedButton(
            onClick = {
                objects.clear()
                persist()
                message = "Предметы удалены. Положение тела и состояние мозга сохранены."
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Очистить предметы") }

        if (showCreateDialog) {
            AlertDialog(
                onDismissRequest = { showCreateDialog = false },
                title = { Text("Создать 3D-предмет") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("cube" to "Куб", "sphere" to "Шар", "tree" to "Дерево", "drawing" to "Площадка").forEach { (kind, label) ->
                            OutlinedButton(
                                onClick = {
                                    if (objects.size < 64) {
                                        objects.add(BodyWorldObject(UUID.randomUUID().toString(), kind, bodyX, 1.8f))
                                        persist()
                                    }
                                    showCreateDialog = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(label) }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showCreateDialog = false }) { Text("Закрыть") }
                }
            )
        }

        Text(message, style = MaterialTheme.typography.bodySmall)
        Text(
            "Автоматические действия выполняются только по командам, которые смогло воспроизвести импульсное ядро. Если выученной команды нет, симуляция останавливается, а не подменяет работу мозга случайным сценарием.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
