package org.neurocore.app

/** Stable local IPC contract shared with NeuroCore Live. */
object NeuroCoreLinkProtocol {
    const val ACTION_START_BRAIN = "org.neurocore.app.action.LINK_START_BRAIN"
    const val PERMISSION_ACCESS = "org.neurocore.app.permission.ACCESS_LINK"

    const val MSG_GET_STATUS = 1
    const val MSG_STATUS = 2
    const val MSG_TEACH_TEXT = 3
    const val MSG_AUDIO_FRAME = 4
    const val MSG_AUDIO_UTTERANCE_END = 5
    const val MSG_GENERATE_TEXT = 6
    const val MSG_CONFIRM_PAIRING = 7

    const val KEY_BRAIN_RUNNING = "brain_running"
    const val KEY_NATIVE_READY = "native_ready"
    const val KEY_STATUS = "status"
    const val KEY_PROMPT = "prompt"
    const val KEY_TEXT = "text"
    const val KEY_AUDIO = "audio"
    const val KEY_AUDIO_COUNT = "audio_count"
    const val KEY_ACCEPTED = "accepted"
    const val KEY_LEARNED = "learned"
    const val KEY_GENERATED_TEXT = "generated_text"
    const val KEY_MAX_CHARACTERS = "max_characters"
    const val KEY_PAIRED = "live_paired"
    const val KEY_PAIRING_CONFIRMED = "pairing_confirmed"
}
