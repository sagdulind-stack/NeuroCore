package org.neurocore.app

import android.content.Context
import java.io.File
import java.util.Properties
import java.util.UUID

/**
 * A course unit is a bounded, named part of a curriculum.
 * Completion is derived from independently mastered NeuroCore cards, never from time spent.
 */
data class CourseUnit(
    val id: String = UUID.randomUUID().toString(),
    val subject: String,
    val title: String,
    val objectives: String,
    val order: Int,
    val kind: String = "subject"
)

class CoursePlanStore(context: Context) {
    private val file = File(context.filesDir, "study_workbench/course_plan.properties")

    @Synchronized
    fun load(): List<CourseUnit> = runCatching {
        if (!file.isFile) {
            emptyList()
        } else {
            val p = Properties().apply { file.inputStream().use(::load) }
            val count = (p.getProperty("count") ?: "0").toInt().coerceIn(0, 1000)
            (0 until count).mapNotNull { i ->
                val subject = p.getProperty("$i.subject") ?: return@mapNotNull null
                val title = p.getProperty("$i.title") ?: return@mapNotNull null
                CourseUnit(
                    id = p.getProperty("$i.id") ?: UUID.randomUUID().toString(),
                    subject = subject,
                    title = title,
                    objectives = p.getProperty("$i.objectives") ?: "",
                    order = (p.getProperty("$i.order") ?: i.toString()).toIntOrNull() ?: i,
                    kind = p.getProperty("$i.kind") ?: "subject"
                )
            }
        }
    }.getOrDefault(emptyList())

    @Synchronized
    fun save(units: List<CourseUnit>) {
        require(units.size <= 1000) { "Слишком много разделов учебной программы." }
        file.parentFile?.mkdirs()
        val p = Properties().apply {
            setProperty("count", units.size.toString())
            units.forEachIndexed { i, unit ->
                setProperty("$i.id", unit.id)
                setProperty("$i.subject", unit.subject)
                setProperty("$i.title", unit.title)
                setProperty("$i.objectives", unit.objectives)
                setProperty("$i.order", unit.order.toString())
                setProperty("$i.kind", unit.kind)
            }
        }
        val tmp = File(file.parentFile, "course_plan.tmp")
        tmp.outputStream().use { p.store(it, "NeuroCore course curriculum"); it.fd.sync() }
        try {
            java.nio.file.Files.move(
                tmp.toPath(), file.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

/**
 * Skill sequence only: no vocabulary, word meanings, dialogue scripts or answers are preloaded.
 * Qwen must generate the actual exercises; auditory units still require real microphone samples.
 */
object LanguageFoundationCurriculum {
    fun units(): List<CourseUnit> = listOf(
        CourseUnit(subject = "Языковая основа", title = "Слуховое различение", objectives = "Учиться замечать повторяемые акустические признаки, длительность, высоту и различия звуков на реальных аудиозаписях.", order = 1, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Звуки речи", objectives = "Различать речевые звуки на слух и связывать их с акустическими образцами, не используя готовый словарь.", order = 2, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Звук и буква", objectives = "Постепенно обучаться соответствиям между услышанными звуками и показанными символами.", order = 3, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Слоги и последовательности", objectives = "Разбирать последовательности звуков и букв на более мелкие повторяемые части, затем собирать их обратно.", order = 4, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Формы слов и значения", objectives = "Связывать произнесённые и написанные формы с показанными предметами, действиями и ситуациями.", order = 5, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Понимание фраз", objectives = "Учиться выделять отношения между словами и понимать простые фразы на примерах и действиях.", order = 6, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Чтение", objectives = "Переходить от букв и слогов к словам, предложениям и пониманию нового текста.", order = 7, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Письмо", objectives = "Самостоятельно формировать последовательности букв, слова и предложения, проверяя их на новых заданиях.", order = 8, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Диалог и речь", objectives = "Понимать новые вопросы, строить ответы и связывать текстовую форму с воспроизведением голоса.", order = 9, kind = "language")
    )
}

/**
 * Counts only distinct, user-labelled raw-audio examples for the 33 Russian letters.
 * Text-only Qwen cards cannot satisfy this acoustic prerequisite.
 */
object LanguageAudioProgress {
    private const val PREFS = "neurocore_language_foundation"
    private const val KEY_LABELS = "trained_cyrillic_letter_labels"

    fun record(context: Context, label: String): Int {
        val normalized = label.trim().lowercase()
        if (!normalized.matches(Regex("[а-яё]"))) return count(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val labels = prefs.getStringSet(KEY_LABELS, emptySet()).orEmpty().toMutableSet()
        labels.add(normalized)
        prefs.edit().putStringSet(KEY_LABELS, labels).commit()
        return labels.size
    }

    fun count(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_LABELS, emptySet()).orEmpty().size
}
