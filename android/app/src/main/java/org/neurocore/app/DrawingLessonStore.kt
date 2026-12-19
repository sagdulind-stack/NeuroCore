package org.neurocore.app

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.Properties
import java.util.UUID

data class DrawingStage(
    val id: String = UUID.randomUUID().toString(),
    val videoFile: String = "",
    val imageFile: String = ""
)

data class DrawingLessonRecord(
    val id: String,
    val title: String,
    val stages: List<DrawingStage>,
    val submittedAt: Long
)

/**
 * Keeps user-provided drawing lessons separate from the neural/audio memory stores.
 * Media is copied into app-private storage so SAF temporary URI grants are not needed later.
 */
class DrawingLessonStore(private val context: Context) {
    private val maxMediaBytes = 80L * 1024L * 1024L
    private val maxLessonMediaBytes = 512L * 1024L * 1024L
    private val root = File(ModelProfileStore.storageRoot(context), "drawing_lessons").apply { mkdirs() }
    private val mediaDir = File(root, "media").apply { mkdirs() }
    private val draftFile = File(root, "draft.properties")
    private val queueDir = File(root, "training_queue").apply { mkdirs() }

    @Synchronized fun importMedia(uri: Uri, isVideo: Boolean): String {
        val extension = context.contentResolver.getType(uri)?.substringAfterLast('/')?.takeIf { it.matches(Regex("[A-Za-z0-9.+-]{1,12}")) }
            ?: if (isVideo) "mp4" else "img"
        val name = "${UUID.randomUUID()}.$extension"
        val currentMediaBytes = mediaDir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        require(currentMediaBytes < maxLessonMediaBytes) { "Достигнут общий лимит медиауроков 512 МБ. Освободи место перед импортом новых материалов." }
        val target = File(mediaDir, name)
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Не удалось открыть выбранный файл." }.use { source ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            total += count
                            require(currentMediaBytes + total <= maxLessonMediaBytes) { "Общий лимит медиауроков — 512 МБ." }
                            require(total <= maxMediaBytes) { "Файл слишком большой: предел одного видео или изображения — 80 МБ." }
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
            }
            if (!target.isFile || target.length() == 0L) error("Файл пустой или не сохранён.")
            return name
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    @Synchronized fun loadDraft(): List<DrawingStage> {
        if (!draftFile.exists()) return listOf(DrawingStage())
        return runCatching {
            val p = Properties().apply { draftFile.inputStream().use(::load) }
            val count = (p.getProperty("count") ?: "0").toInt().coerceIn(0, 100)
            (0 until count).map { i ->
                DrawingStage(
                    id = p.getProperty("stage.$i.id") ?: UUID.randomUUID().toString(),
                    videoFile = p.getProperty("stage.$i.video", ""),
                    imageFile = p.getProperty("stage.$i.image", "")
                )
            }.ifEmpty { listOf(DrawingStage()) }
        }.getOrElse { listOf(DrawingStage()) }
    }

    @Synchronized fun saveDraft(stages: List<DrawingStage>) {
        val p = Properties()
        p.setProperty("count", stages.size.toString())
        stages.forEachIndexed { i, stage ->
            p.setProperty("stage.$i.id", stage.id)
            p.setProperty("stage.$i.video", stage.videoFile)
            p.setProperty("stage.$i.image", stage.imageFile)
        }
        val temp = File(root, "draft.tmp")
        temp.outputStream().use { p.store(it, "NeuroCore drawing lesson draft"); it.fd.sync() }
        try {
            java.nio.file.Files.move(temp.toPath(), draftFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            check(java.nio.file.Files.move(temp.toPath(), draftFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) != null) { "Не удалось сохранить черновик обучения." }
        }
    }

    @Synchronized fun submitLesson(title: String, stages: List<DrawingStage>): String {
        require(stages.isNotEmpty()) { "Добавь хотя бы один этап." }
        require(stages.all { it.videoFile.isNotBlank() && it.imageFile.isNotBlank() }) {
            "В каждом этапе должны быть и видео, и итоговая картинка."
        }
        val id = "lesson-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}"
        val p = Properties()
        p.setProperty("id", id)
        p.setProperty("title", title.ifBlank { "Урок рисования" })
        p.setProperty("created_at", System.currentTimeMillis().toString())
        p.setProperty("stage_count", stages.size.toString())
        p.setProperty("pipeline_status", "queued_for_drawing_training")
        p.setProperty("pipeline_note", "Ordered video-to-target-image lesson; awaiting drawing model trainer.")
        stages.forEachIndexed { i, stage ->
            p.setProperty("stage.$i.video", stage.videoFile)
            p.setProperty("stage.$i.target_image", stage.imageFile)
        }
        val out = File(queueDir, "$id.properties")
        out.outputStream().use { p.store(it, "NeuroCore drawing training task") }
        saveDraft(listOf(DrawingStage()))
        return id
    }

    @Synchronized fun markTrainingResult(id: String, result: DrawingTrainingResult, stateSaved: Boolean) {
        require(id.matches(Regex("lesson-[A-Za-z0-9-]{8,100}"))) { "Недопустимый ID урока." }
        val record = File(queueDir, "$id.properties")
        require(record.isFile) { "Запись урока не найдена." }
        val p = Properties().apply { record.inputStream().use(::load) }
        p.setProperty("pipeline_status", when {
            result.learnedPrototypes <= 0 -> "visual_training_no_samples"
            stateSaved -> "visual_prototypes_trained_and_saved"
            else -> "visual_prototypes_trained_but_not_saved"
        })
        p.setProperty("processed_frames", result.processedFrames.toString())
        p.setProperty("learned_prototypes", result.learnedPrototypes.toString())
        p.setProperty("skipped_frames", result.skippedFrames.toString())
        p.setProperty("pipeline_note", result.message.take(500))
        val temp = File(queueDir, "$id.tmp")
        temp.outputStream().use { p.store(it, "NeuroCore drawing training result"); it.fd.sync() }
        try {
            java.nio.file.Files.move(temp.toPath(), record.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            java.nio.file.Files.move(temp.toPath(), record.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Synchronized fun markTrainingFailure(id: String, reason: String) {
        require(id.matches(Regex("lesson-[A-Za-z0-9-]{8,100}"))) { "Недопустимый ID урока." }
        val record = File(queueDir, "$id.properties")
        require(record.isFile) { "Запись урока не найдена." }
        val p = Properties().apply { record.inputStream().use(::load) }
        p.setProperty("pipeline_status", "visual_training_failed")
        p.setProperty("pipeline_note", reason.take(500))
        val temp = File(queueDir, "$id.failed.tmp")
        temp.outputStream().use { p.store(it, "NeuroCore drawing training failure"); it.fd.sync() }
        try {
            java.nio.file.Files.move(temp.toPath(), record.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            java.nio.file.Files.move(temp.toPath(), record.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun mediaFile(name: String): File? = name.takeIf { it.isNotBlank() }?.let { File(mediaDir, it) }?.takeIf { it.isFile }
}
