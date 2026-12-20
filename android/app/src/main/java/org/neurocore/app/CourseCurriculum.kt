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
    val kind: String = "subject",
    val stage: String = "SCHOOL"
)

class CoursePlanStore(context: Context) {
    private val file = File(ModelProfileStore.storageRoot(context), "study_workbench/course_plan.properties")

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
                    kind = p.getProperty("$i.kind") ?: "subject",
                    stage = p.getProperty("$i.stage") ?: "SCHOOL"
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
                setProperty("$i.stage", unit.stage)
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

/** Full learning path from school foundations through professional practice. */
object CourseLearningStages {
    data class Stage(val id: String, val title: String, val instruction: String)
    val all = listOf(
        Stage("SCHOOL", "Школа", "Полный школьный курс: от начальных понятий до выпускного и углублённого уровня."),
        Stage("COLLEGE", "Колледж / техникум", "Профессиональное среднее образование: профильные дисциплины, лабораторные и практические навыки."),
        Stage("UNIVERSITY", "Институт / университет", "Высшее образование: фундаментальная теория, профильные дисциплины, доказательства, проекты и исследовательские методы."),
        Stage("PROFESSION", "Работа и практика", "Профессиональная практика: реальные рабочие задачи, стандарты, инструменты, безопасность, проекты, диагностика ошибок и повышение квалификации.")
    )
}
