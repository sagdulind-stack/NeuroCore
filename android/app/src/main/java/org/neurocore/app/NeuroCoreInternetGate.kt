package org.neurocore.app

import android.content.Context

/** Fail-closed student web-access policy. Missing or incomplete curriculum stays locked. */
object NeuroCoreInternetGate {
    data class Status(val unlocked: Boolean, val completedUnits: Int, val totalUnits: Int, val reason: String)

    private val requiredSubjects = listOf(
        "Математика", "Русский язык", "Литература", "Английский язык", "История",
        "Обществознание", "География", "Биология", "Физика", "Химия", "Информатика",
        "Программирование", "Тело и мир", "Искусство и изображения"
    )

    fun status(context: Context, units: List<CourseUnit>, cards: List<StudyCard>): Status {
        // Use the persisted CourseUnit IDs; LanguageFoundationCurriculum.units() creates fresh IDs.
        val expectedLanguageTitles = LanguageFoundationCurriculum.units().map { it.title }.toSet()
        val languageUnits = units.filter { it.kind == "language" }
        val subjectUnits = units.filterNot { it.kind == "language" }
        val languagePlanComplete = expectedLanguageTitles.all { title -> languageUnits.any { it.title == title } }
        val required = languageUnits + subjectUnits
        val allSubjectPlansExist = requiredSubjects.all { subject ->
            CourseLearningStages.all.all { stage -> subjectUnits.any { it.subject == subject && it.stage == stage.id } }
        }
        val completed = required.count { unit ->
            val unitCards = cards.filter { it.unitId == unit.id }
            val audioReady = unit.kind != "language" || unit.order > 3 ||
                LanguageAudioProgress.count(context) >= 33
            audioReady && unitCards.isNotEmpty() && unitCards.all { it.teacherMastered }
        }
        val total = expectedLanguageTitles.size + subjectUnits.size
        val unlocked = languagePlanComplete && allSubjectPlansExist && completed == total
        val reason = if (unlocked) {
            "Все темы языковой основы и всех 13 обязательных предметов освоены."
        } else {
            "Интернет для NeuroCore закрыт: нужно добавить полную языковую программу, программы всех 13 предметов и подтвердить каждый раздел. Сейчас освоено $completed из $total разделов."
        }
        return Status(unlocked, completed, total, reason)
    }

    fun mayNeuroCoreUseInternet(context: Context, units: List<CourseUnit>, cards: List<StudyCard>): Boolean =
        status(context, units, cards).unlocked
}
