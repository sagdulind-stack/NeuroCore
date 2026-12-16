package org.neurocore.app

import android.content.Context

/** Fail-closed student web-access policy. Missing or incomplete curriculum stays locked. */
object NeuroCoreInternetGate {
    data class Status(val unlocked: Boolean, val completedUnits: Int, val totalUnits: Int, val reason: String)

    fun status(context: Context, units: List<CourseUnit>, cards: List<StudyCard>): Status {
        val requiredSubjects = listOf("Математика", "Русский язык", "Литература", "Английский язык", "История", "Обществознание", "География", "Биология", "Физика", "Химия", "Информатика", "Тело и мир", "Искусство и изображения")
        val subjectUnits = units.filterNot { it.kind == "language" }
        val required = LanguageFoundationCurriculum.units() + subjectUnits
        if (required.isEmpty()) return Status(false, 0, 0, "Учебная программа ещё не создана.")
        val allSubjectPlansExist = requiredSubjects.all { subject -> subjectUnits.any { it.subject == subject } }
        val completed = required.count { unit ->
            val unitCards = cards.filter { it.unitId == unit.id }
            val audioReady = unit.kind != "language" || unit.order > 3 || LanguageAudioProgress.count(context) >= 33
            audioReady && unitCards.isNotEmpty() && unitCards.all { it.teacherMastered }
        }
        val unlocked = allSubjectPlansExist && completed == required.size
        return Status(unlocked, completed, required.size,
            if (unlocked) "Все темы языковой основы и всех обязательных предметов освоены."
            else "Интернет для NeuroCore закрыт: нужно создать программы всех 13 обязательных предметов и освоить все разделы. Сейчас освоено " + completed + " из " + required.size + " разделов.")
    }

    fun mayNeuroCoreUseInternet(context: Context, units: List<CourseUnit>, cards: List<StudyCard>): Boolean =
        status(context, units, cards).unlocked
}
