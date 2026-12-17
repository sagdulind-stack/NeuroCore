package org.neurocore.live.call

/**
 * A transient JPEG frame produced from the local camera.
 *
 * Frame bytes are memory-only by default. A room transport may forward them to remote
 * participants, and the Gemini adapter may forward sampled frames to Gemini Live.
 */
data class CallVideoFrame(
    val jpegBytes: ByteArray,
    val capturedAtEpochMillis: Long,
    val rotationDegrees: Int,
    val width: Int,
    val height: Int
) {
    init {
        require(jpegBytes.isNotEmpty()) { "JPEG frame must not be empty" }
        require(width > 0 && height > 0) { "Frame dimensions must be positive" }
        require(rotationDegrees in setOf(0, 90, 180, 270)) { "Unsupported frame rotation" }
    }
}

/**
 * Video destinations are independent. Gemini Live consumes discrete JPEG frames (documented
 * cadence: about 1 FPS); human participants require a real-time room transport such as WebRTC.
 */
data class CallVideoPolicy(
    val cameraEnabled: Boolean = false,
    val shareWithRoomParticipants: Boolean = true,
    val shareVisualContextWithGemini: Boolean = true
) {
    fun maySendToRoom(): Boolean = cameraEnabled && shareWithRoomParticipants
    fun maySendToGemini(): Boolean = cameraEnabled && shareVisualContextWithGemini

    companion object {
        const val GEMINI_LIVE_FRAME_INTERVAL_MILLIS = 1_000L
    }
}

/** Receivers must consume frames immediately and must not persist them by default. */
fun interface CallVideoFrameSink {
    fun onFrame(frame: CallVideoFrame)
}
