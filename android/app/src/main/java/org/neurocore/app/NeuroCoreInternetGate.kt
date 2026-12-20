package org.neurocore.app

import android.content.Context
import kotlin.math.max

/** Fail-closed network policy derived only from the installed NCUL package and selected tracks. */
object NeuroCoreInternetGate {
    data class Status(val unlocked: Boolean, val completedUnits: Int, val totalUnits: Int, val reason: String)

    fun status(context: Context, networkId: String, cards: List<StudyCard>): Status {
        val catalog = NculPackageManager.installedCatalog(context).flatMap { it.second }.associateBy { it.id }
        val selected = NculPackageManager.selectedTrackIds(context, networkId)
        if (selected.isEmpty()) {
            return Status(false, 0, 0, "Интернет для NeuroCore закрыт: сначала выбери хотя бы один предмет в установленной NCUL.")
        }
        var completed = 0
        var total = 0
        var allProfilesConfigured = true
        val missing = mutableListOf<String>()
        val profiles = NculPackageManager.installedLearningProfiles(context)
        for (trackId in selected) {
            val track = catalog[trackId]
            if (track == null) {
                allProfilesConfigured = false
                missing += "предмет отсутствует в текущей NCUL"
                continue
            }
            val profileId = NculPackageManager.selectedLearningProfile(context, networkId, track.id)
            val profile = profiles.firstOrNull { it.id == profileId }
            if (profile == null) {
                allProfilesConfigured = false
                missing += "не выбран уровень для «" + track.title + "»"
                continue
            }
            val perObjective = profile.examplesPerObjective + profile.practiceVariants +
                profile.independentChecks + profile.delayedRecallChecks + profile.unseenExamples
            val requiredEvidence = max(1, track.objectives.size) * perObjective +
                track.stages.size + track.topics.size
            val masteredEvidence = cards.count { it.subject == track.title && it.teacherMastered }
            total += requiredEvidence
            completed += masteredEvidence.coerceAtMost(requiredEvidence)
            if (masteredEvidence < requiredEvidence) {
                missing += "«" + track.title + "»: " + masteredEvidence + " из " + requiredEvidence + " подтверждённых заданий"
            }
        }
        val unlocked = allProfilesConfigured && total > 0 && completed >= total && missing.isEmpty()
        val reason = if (unlocked) {
            "Все выбранные предметы NCUL освоены на назначенных уровнях глубины. Доступ NeuroCore к интернету можно открыть."
        } else {
            "Интернет для NeuroCore закрыт. Нужно завершить требования выбранных предметов и их уровней глубины. " +
                "Подтверждено " + completed + " из " + total + " заданий. " + missing.take(4).joinToString("; ")
        }
        return Status(unlocked, completed, total, reason)
    }

    fun mayNeuroCoreUseInternet(context: Context, networkId: String, cards: List<StudyCard>): Boolean =
        status(context, networkId, cards).unlocked
}
