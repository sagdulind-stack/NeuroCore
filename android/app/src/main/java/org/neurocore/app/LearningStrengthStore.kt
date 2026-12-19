package org.neurocore.app

import android.content.Context
import android.util.Base64

/**
 * Per-model, per-subject training intensity.
 * This controls how many reinforcement passes the learning engine performs;
 * it does not claim a subject is mastered without independent checks.
 */
object LearningStrengthStore {
    private fun preferences(context: Context) =
        context.getSharedPreferences(
            "neurocore_learning_strength_${ModelProfileStore.activeId(context)}",
            Context.MODE_PRIVATE
        )

    fun get(context: Context, subject: String): Int {
        val key = key(subject)
        return preferences(context).getInt(key, 3).coerceIn(1, 5)
    }

    fun set(context: Context, subject: String, level: Int): Boolean {
        if (subject.isBlank()) return false
        return preferences(context).edit().putInt(key(subject), level.coerceIn(1, 5)).commit()
    }

    fun label(level: Int): String = when (level.coerceIn(1, 5)) {
        1 -> "Очень слабая"
        2 -> "Начальная"
        3 -> "Средняя"
        4 -> "Сильная"
        else -> "Максимальная"
    }

    private fun key(subject: String): String {
        val encoded = Base64.encodeToString(
            subject.trim().toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "subject_$encoded"
    }
}
