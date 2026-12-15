package org.neurocore.app

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
fun DrawingLessonScreen() {
    val context = LocalContext.current
    val store = remember { DrawingLessonStore(context.applicationContext) }
    val stages = remember { mutableStateListOf<DrawingStage>().apply { addAll(store.loadDraft()) } }
    var title by remember { mutableStateOf("Мой рисунок") }
    var message by remember { mutableStateOf("Для каждого этапа добавь видео процесса и картинку результата.") }
    var pendingStage by remember { mutableIntStateOf(-1) }
    var pendingVideo by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var isTraining by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun persist() { store.saveDraft(stages.toList()) }
    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val index = pendingStage
        if (uri != null && index in stages.indices) {
            runCatching { store.importMedia(uri, true) }
                .onSuccess { file -> stages[index] = stages[index].copy(videoFile = file); persist(); refresh++ }
                .onFailure { message = "Не удалось сохранить видео: ${it.message}" }
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val index = pendingStage
        if (uri != null && index in stages.indices) {
            runCatching { store.importMedia(uri, false) }
                .onSuccess { file -> stages[index] = stages[index].copy(imageFile = file); persist(); refresh++ }
                .onFailure { message = "Не удалось сохранить картинку: ${it.message}" }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Обучение рисованию", style = MaterialTheme.typography.headlineSmall)
        Text("Собери последовательность: видео показывает, как рисовать, а картинка задаёт ожидаемый результат каждого этапа.")
        OutlinedTextField(
            value = title, onValueChange = { title = it },
            label = { Text("Название урока") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text("Этапы: ${stages.size}", style = MaterialTheme.typography.titleMedium)
        stages.forEachIndexed { index, stage ->
            key(stage.id) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Этап ${index + 1}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = { if (index > 0) { val item = stages.removeAt(index); stages.add(index - 1, item); persist() } }, enabled = index > 0) { Text("↑") }
                            TextButton(onClick = { if (index < stages.lastIndex) { val item = stages.removeAt(index); stages.add(index + 1, item); persist() } }, enabled = index < stages.lastIndex) { Text("↓") }
                            TextButton(onClick = { if (stages.size > 1) { stages.removeAt(index); persist() } }) { Text("Удалить") }
                        }
                        MediaCell(
                            heading = "1. Видео процесса",
                            filename = stage.videoFile,
                            isVideo = true,
                            file = store.mediaFile(stage.videoFile),
                            refreshKey = refresh,
                            onChoose = { pendingStage = index; pendingVideo = true; videoPicker.launch(arrayOf("video/*")) }
                        )
                        MediaCell(
                            heading = "2. Картинка результата",
                            filename = stage.imageFile,
                            isVideo = false,
                            file = store.mediaFile(stage.imageFile),
                            refreshKey = refresh,
                            onChoose = { pendingStage = index; pendingVideo = false; imagePicker.launch(arrayOf("image/*")) }
                        )
                    }
                }
            }
        }
        OutlinedButton(onClick = { if (stages.size < 32) { stages.add(DrawingStage()); persist() } else message = "Максимум 32 этапа в одном уроке." }, enabled = stages.size < 32, modifier = Modifier.fillMaxWidth()) {
            Text("＋ Добавить следующий этап")
        }
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            onClick = {
                if (!isTraining) {
                    isTraining = true
                    val lessonStages = stages.toList()
                    val lessonTitle = title.trim()
                    scope.launch {
                        var submittedId: String? = null
                        try {
                            val id = store.submitLesson(lessonTitle, lessonStages)
                            submittedId = id
                            val result = DrawingTrainer.trainLesson(context.applicationContext, lessonTitle, lessonStages)
                            val saved = if (result.learnedPrototypes > 0) BrainStateStore.save(context.applicationContext) else false
                            store.markTrainingResult(id, result, saved)
                            stages.clear(); stages.addAll(store.loadDraft())
                            message = "Урок $id обработан. ${result.message} Кадров: ${result.processedFrames}, пропущено: ${result.skippedFrames}. " +
                                if (saved) "Обученная зрительная память сохранена." else "Сохранение нейронной памяти не подтверждено; проверь раздел «Память»."
                        } catch (error: Exception) {
                            submittedId?.let { id -> runCatching { store.markTrainingFailure(id, error.message ?: "Ошибка обучения") } }
                            message = error.message ?: "Не удалось выполнить обучение."
                        } finally {
                            isTraining = false
                        }
                    }
                }
            },
            enabled = !isTraining && stages.isNotEmpty() && stages.all { it.videoFile.isNotBlank() && it.imageFile.isNotBlank() },
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (isTraining) "Идёт обработка примеров…" else "Обучить зрительную кору на уроке") }
        Text(
            "Приложение извлекает ограниченное число кадров из видео и целевые изображения, обучая зрительную кору распознавать визуальные образцы этапов. Это реальное обучение визуальным прототипам, но пока не генерация новых изображений и не полноценная рисовательная модель.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun MediaCell(
    heading: String,
    filename: String,
    isVideo: Boolean,
    file: java.io.File?,
    refreshKey: Int,
    onChoose: () -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(heading, style = MaterialTheme.typography.titleSmall)
        if (file != null) {
            val bitmap = remember(file.absolutePath, refreshKey) {
                if (isVideo) {
                    runCatching {
                        MediaMetadataRetriever().let { retriever ->
                            retriever.setDataSource(file.absolutePath)
                            val frame = retriever.getFrameAtTime(0)
                            retriever.release()
                            frame
                        }
                    }.getOrNull()
                } else BitmapFactory.decodeFile(file.absolutePath)
            }
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), contentDescription = heading,
                    modifier = Modifier.fillMaxWidth().height(150.dp))
            } else {
                Text(if (isVideo) "Видео добавлено" else "Изображение добавлено")
            }
            Text(file.name, style = MaterialTheme.typography.bodySmall)
        } else {
            Text("Файл ещё не выбран", style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(onClick = onChoose, modifier = Modifier.fillMaxWidth()) {
            Text(if (filename.isBlank()) "Выбрать ${if (isVideo) "видео" else "картинку"}" else "Заменить файл")
        }
    }
}
