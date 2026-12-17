package org.neurocore.live.call

/**
 * Output policy for the call mixer. Muting AI playback must not stop microphone capture,
 * provider input, transcription, or NeuroCore learning.
 */
data class CallAudioPolicy(
    val chatGptPlaybackEnabled: Boolean = true,
    val geminiPlaybackEnabled: Boolean = true,
    val neuroCorePlaybackEnabled: Boolean = true,
    val muteAllAiPlayback: Boolean = false
) {
    fun shouldPlayChatGpt(): Boolean = !muteAllAiPlayback && chatGptPlaybackEnabled
    fun shouldPlayGemini(): Boolean = !muteAllAiPlayback && geminiPlaybackEnabled
    fun shouldPlayNeuroCore(): Boolean = !muteAllAiPlayback && neuroCorePlaybackEnabled
}

/** Camera state is independent from microphone and speaker mute state. */
data class CallMediaPolicy(
    val cameraEnabled: Boolean = false,
    val microphoneEnabled: Boolean = false,
    val audioPolicy: CallAudioPolicy = CallAudioPolicy()
)
