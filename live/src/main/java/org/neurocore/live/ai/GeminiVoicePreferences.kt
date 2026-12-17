package org.neurocore.live.ai

/**
 * Initial voice preferences selected in the setup preview.
 *
 * Fenrir is a Gemini prebuilt voice name. Availability must still be checked against the
 * selected Gemini speech model at runtime. The preference must survive model fallback.
 */
object GeminiVoicePreferences {
    const val SELECTED_VOICE: String = "Fenrir"
    const val SPEAKING_STYLE: String = "Дружелюбный"
    const val FREE_ONLY: Boolean = true
    const val ALLOW_PAID_FALLBACK: Boolean = false
}
