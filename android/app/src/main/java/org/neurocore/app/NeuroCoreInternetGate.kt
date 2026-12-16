package org.neurocore.app

import android.content.Context

/** Fail-closed student web-access policy. Missing or incomplete curriculum stays locked. */
object NeuroCoreInternetGate {
    data class Status(val unlocked: Boolean, val completedUnits: Int, val totalUnits: Int, val reason: String)

    fun status(context: Context, units: List<CourseUnit>, cards: List<StudyCard>): Status {
        val required = LanguageFoundationCurriculum.units() + units.filterNot { it.kind == "language" }
        if (required.isEmpty()) return Status(false, 0, 0, "Учебная программа ещё не создана.")
        val completed = required.count { unit ->
            val unitCards = cards.filter { it.unitId == unit.id }
            val audioReady = unit.kind != "language" || unit.order > 3 || LanguageAudioProgress.count(context) >= 33
            audioReady && unitCards.isNotEmpty() && unitCards.all { it.teacherMastered }
        }
        val unlocked = completed == required.size
        return Status(unlocked, completed, required.size,
            if (unlocked) "Все темы языковой основы и добавленных предметов освоены."
            else "Интернет для NeuroCore закрыт: осталось освоить " + (required.size - completed) + " из " + required.size + " разделов.")
    }

    fun mayNeuroCoreUseInternet(context: Context, units: List<CourseUnit>, cards: List<StudyCard>): Boolean =
        status(context, units, cards).unlocked
}
