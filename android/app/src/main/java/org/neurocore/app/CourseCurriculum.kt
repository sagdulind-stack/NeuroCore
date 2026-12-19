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

/**
 * Skill sequence only: no vocabulary, word meanings, dialogue scripts or answers are preloaded.
 * Qwen must generate the actual exercises; auditory units still require real microphone samples.
 */
object LanguageFoundationCurriculum {
    fun units(): List<CourseUnit> = listOf(
        CourseUnit(subject = "Языковая основа", title = "Слуховое внимание и акустические признаки", objectives = "Замечать наличие звука, паузы, длительность, громкость, высоту и повторяемость на реальных аудиозаписях.", order = 1, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Различение речевых звуков", objectives = "Различать похожие и непохожие речевые звуки в разных голосах и условиях записи.", order = 2, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Звуки и письменные символы", objectives = "Связывать акустические образцы с показанными буквами и проверять соответствия на новых образцах.", order = 3, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Алфавит и графемы", objectives = "Изучить начертания букв, регистр, варианты написания и порядок букв без предположения о врождённом знании.", order = 4, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Фонемы и звуковой состав слова", objectives = "Выделять последовательность звуков в незнакомых словах и сравнивать минимально различающиеся формы.", order = 5, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Слоги и ударение", objectives = "Делить услышанные и написанные формы на слоги, замечать ударение и собирать последовательности обратно.", order = 6, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Границы слов и сегментация речи", objectives = "Учиться находить границы слов в непрерывной речи и сопоставлять их с письменными пробелами.", order = 7, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Предметы и названия", objectives = "Связывать услышанные и написанные названия с конкретными показанными предметами, проверяя связь на разных примерах.", order = 8, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Действия, свойства и отношения", objectives = "Осваивать слова для действий, свойств, количества, места и отношений через наблюдаемые ситуации.", order = 9, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Формы слов и словоизменение", objectives = "Замечать, как окончания и формы слов меняются в зависимости от числа, времени, лица, рода и падежа.", order = 10, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Построение простых предложений", objectives = "Понимать порядок слов и связи между участниками, действиями и объектами в простых предложениях.", order = 11, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Смысл предложений и логические связи", objectives = "Различать утверждения, отрицания, вопросы, причины, условия, сравнения и последовательность событий.", order = 12, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Понимание устной речи", objectives = "Извлекать смысл из новых фраз и коротких рассказов, отвечать на вопросы по услышанному без готовой расшифровки.", order = 13, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Чтение слов и незнакомых сочетаний", objectives = "Читать знакомые и ранее не встречавшиеся сочетания букв, используя выученные связи звуков и символов.", order = 14, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Чтение предложений и текстов", objectives = "Читать связные тексты, находить главную мысль, детали, последовательность и выводы.", order = 15, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Письмо и орфография", objectives = "Самостоятельно составлять слова и предложения, проверять написание и исправлять ошибки на новых заданиях.", order = 16, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Диалог, намерения и контекст", objectives = "Понимать намерение собеседника, учитывать контекст, уточнять непонятное и поддерживать связный диалог.", order = 17, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Самостоятельная устная речь", objectives = "Формировать новые ответы из выученных связей и произносить их с помощью освоенных акустических единиц.", order = 18, kind = "language"),
        CourseUnit(subject = "Языковая основа", title = "Перенос знаний и итоговая языковая проверка", objectives = "Показывать понимание на новых словах, незнакомых фразах, пересказе, вопросах и самостоятельном письме.", order = 19, kind = "language")
    )
}

/**
 * Counts only distinct, user-labelled raw-audio examples for the 33 Russian letters.
 * Text-only Qwen cards cannot satisfy this acoustic prerequisite.
 */
object LanguageAudioProgress {
    private fun prefsName(context: Context) = if (ModelProfileStore.activeId(context) == ModelProfileStore.DEFAULT_ID) "neurocore_language_foundation" else "neurocore_language_foundation_" + ModelProfileStore.activeId(context)
    private const val KEY_LABELS = "trained_cyrillic_letter_labels"

    fun record(context: Context, label: String): Int {
        val normalized = label.trim().lowercase()
        if (!normalized.matches(Regex("[а-яё]"))) return count(context)
        val prefs = context.getSharedPreferences(prefsName(context), Context.MODE_PRIVATE)
        val labels = prefs.getStringSet(KEY_LABELS, emptySet()).orEmpty().toMutableSet()
        labels.add(normalized)
        prefs.edit().putStringSet(KEY_LABELS, labels).commit()
        return labels.size
    }

    fun count(context: Context): Int =
        context.getSharedPreferences(prefsName(context), Context.MODE_PRIVATE)
            .getStringSet(KEY_LABELS, emptySet()).orEmpty().size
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
