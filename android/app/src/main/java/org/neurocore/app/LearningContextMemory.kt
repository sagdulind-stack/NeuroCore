package org.neurocore.app

import android.content.Context
import java.io.File
import java.util.Properties

/** Compact provider-independent progress summary derived from the selected model's local stores. */
object LearningContextMemory {
    private const val MAX_SUMMARY_CHARS = 3600
    private data class CardState(val subject: String, val topic: String, val unitId: String, val mastered: Boolean, val attempts: Int)
    private data class UnitState(val id: String, val subject: String, val title: String, val stage: String, val order: Int)

    fun build(context: Context, modelId: String = ModelProfileStore.activeId(context)): String {
        val root = ModelProfileStore.storageRoot(context, modelId)
        val cards = readCards(File(root, "study_workbench/cards.properties"))
        val units = readUnits(File(root, "study_workbench/course_plan.properties"))
        val totals = cards.groupingBy { it.subject }.eachCount()
        val mastered = cards.filter { it.mastered }.groupingBy { it.subject }.eachCount()
        val active = units.firstOrNull { unit ->
            val related = cards.filter { it.unitId == unit.id }
            related.isEmpty() || related.any { !it.mastered }
        } ?: units.lastOrNull()
        val fallbackCard = cards.firstOrNull { !it.mastered } ?: cards.lastOrNull()
        val activeCards = active?.let { unit -> cards.filter { it.unitId == unit.id } }
            ?: fallbackCard?.let { card -> cards.filter { it.subject == card.subject } }.orEmpty()
        val topic = activeCards.firstOrNull { !it.mastered }?.topic?.takeIf { it.isNotBlank() } ?: active?.title.orEmpty()
        val activeSubject = active?.subject ?: fallbackCard?.subject.orEmpty()
        val activeStage = active?.stage ?: "не указан"

        return buildString {
            appendLine("КРАТКАЯ ЛОКАЛЬНАЯ ПАМЯТЬ ОБУЧЕНИЯ (модель: $modelId):")
            appendLine("Роль: ты учитель и проверяющий NeuroCore, а не импульсное ядро. Обучай мозг NeuroCore, не подменяй его готовыми ответами.")
            appendLine("Контекст берётся из локального прогресса. Не запрашивай и не воспроизводи историю переписки или старые ответы моделей.")
            appendLine("Используй только актуальные сведения и текущую задачу. Не объявляй освоение по факту объяснения или доставки импульсов.")
            appendLine("Освоение засчитывается только по независимым проверкам NeuroCore.")
            appendLine("Для текста используй teach_pattern. teach_sound допустим только с измеренными акустическими признаками и утверждённым энкодером. Соблюдай NCUL/NCIP; не выдумывай каналы, поля и операции.")
            if (activeSubject.isNotBlank()) {
                appendLine("Текущий предмет: ${activeSubject.take(100)}.")
                appendLine("Текущая ступень: ${activeStage.take(80)}.")
                appendLine("Текущий раздел: ${active?.title?.take(140) ?: "раздел не задан"}.")
                if (topic.isNotBlank()) appendLine("Текущая тема/следующая карточка: ${topic.take(140)}.")
                appendLine("Карточки текущего предмета/раздела: освоено ${activeCards.count { it.mastered }} из ${activeCards.size}; попыток: ${activeCards.sumOf { it.attempts }}.")
            } else appendLine("Предмет и раздел ещё не выбраны. Не выдумывай учебный прогресс.")
            appendLine("Прогресс по предметам:")
            if (totals.isEmpty()) appendLine("- Пока нет сохранённых учебных карточек.")
            else totals.entries.sortedBy { it.key }.take(12).forEach { (subject, total) ->
                appendLine("- ${subject.take(90)}: освоено ${mastered[subject] ?: 0} из $total.")
            }
            val completedUnits = units.filter { unit ->
                val related = cards.filter { it.unitId == unit.id }
                related.isNotEmpty() && related.all { it.mastered }
            }
            appendLine("Этапы курса: завершено разделов ${completedUnits.size} из ${units.size}.")
            units.groupBy { it.stage }.entries.take(8).forEach { (stage, stageUnits) ->
                val done = stageUnits.count { unit -> unit in completedUnits }
                appendLine("- Ступень «${stage.take(80)}»: завершено $done из ${stageUnits.size} разделов.")
            }
            if (active != null) appendLine("Следующий шаг: продолжить раздел «${active.title.take(120)}» и проверить следующий неосвоенный материал.")
            else if (fallbackCard != null) appendLine("Следующий шаг: продолжить карточки предмета «${fallbackCard.subject.take(100)}».")
            appendLine("Экономия контекста: не включай историю диалога, прежние длинные объяснения и посторонние ответы. Передавай эту сводку, инструкции NCUL/NCIP и текущую задачу.")
        }.trim().take(MAX_SUMMARY_CHARS)
    }

    private fun readCards(file: File): List<CardState> = runCatching {
        if (!file.isFile) return emptyList()
        val p = Properties().apply { file.inputStream().use(::load) }
        val count = (p.getProperty("count") ?: "0").toInt().coerceIn(0, 5000)
        (0 until count).mapNotNull { i ->
            val subject = p.getProperty("$i.subject") ?: return@mapNotNull null
            CardState(subject, p.getProperty("$i.topic").orEmpty(), p.getProperty("$i.unitId").orEmpty(),
                p.getProperty("$i.teacherMastered")?.toBooleanStrictOrNull() ?: false,
                (p.getProperty("$i.teacherAttempts") ?: "0").toIntOrNull()?.coerceAtLeast(0) ?: 0)
        }
    }.getOrDefault(emptyList())

    private fun readUnits(file: File): List<UnitState> = runCatching {
        if (!file.isFile) return emptyList()
        val p = Properties().apply { file.inputStream().use(::load) }
        val count = (p.getProperty("count") ?: "0").toInt().coerceIn(0, 1000)
        (0 until count).mapNotNull { i ->
            val subject = p.getProperty("$i.subject") ?: return@mapNotNull null
            val title = p.getProperty("$i.title") ?: return@mapNotNull null
            UnitState(p.getProperty("$i.id").orEmpty(), subject, title,
                p.getProperty("$i.stage") ?: "SCHOOL",
                (p.getProperty("$i.order") ?: i.toString()).toIntOrNull() ?: i)
        }.sortedBy { it.order }
    }.getOrDefault(emptyList())
}
