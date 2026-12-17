package org.neurocore.live.ai

import org.neurocore.live.NeuroCoreLinkClient
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Bridges provider PCM16 audio to NeuroCore Link's 16 kHz mono FloatArray protocol.
 *
 * Only a short sub-frame tail is retained in memory so 20 ms frames can be assembled.
 * No audio is written to disk. Both learner speech and teacher speech are presented to the
 * main NeuroCore app's acoustic learner through its existing Messenger interface.
 */
class NeuroCoreLinkAudioAdapter(
    private val link: NeuroCoreLinkClient,
    private val targetSampleRateHz: Int = 16_000,
    private val frameSamples: Int = 320
) : NeuroCoreLearningGateway {
    private val pending = ArrayList<Float>(frameSamples)

    init {
        require(targetSampleRateHz > 0)
        require(frameSamples in 1..320) {
            "NeuroCore Link accepts at most 320 samples per audio frame"
        }
    }

    @Synchronized
    override fun onUserAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
        appendPcm(pcm16, sampleRateHz, channels)
    }

    @Synchronized
    override fun onTeacherAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
        appendPcm(pcm16, sampleRateHz, channels)
    }

    @Synchronized
    override fun finishUserUtterance() {
        flushPending()
        link.finishAudioUtterance()
    }

    @Synchronized
    override fun finishTeacherUtterance() {
        flushPending()
        link.finishAudioUtterance()
    }

    @Synchronized
    private fun appendPcm(pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
        if (pcm16.isEmpty() || sampleRateHz <= 0 || channels <= 0) return
        val bytesPerFrame = channels * 2
        val inputFrames = pcm16.size / bytesPerFrame
        if (inputFrames <= 0) return

        // Convert interleaved little-endian PCM16 to temporary mono floating-point samples.
        val mono = FloatArray(inputFrames)
        for (frame in 0 until inputFrames) {
            var sum = 0f
            val base = frame * bytesPerFrame
            for (channel in 0 until channels) {
                val offset = base + channel * 2
                val low = pcm16[offset].toInt() and 0xFF
                val high = pcm16[offset + 1].toInt()
                val sample = ((high shl 8) or low).toShort().toInt()
                sum += sample / 32768f
            }
            mono[frame] = (sum / channels).coerceIn(-1f, 1f)
        }

        // Linear resampling to the acoustic learner's fixed 16 kHz mono input.
        val outputCount = floor(inputFrames.toDouble() * targetSampleRateHz / sampleRateHz).toInt()
        for (index in 0 until outputCount) {
            val sourcePosition = index.toDouble() * sampleRateHz / targetSampleRateHz
            val left = sourcePosition.toInt().coerceIn(0, inputFrames - 1)
            val right = (left + 1).coerceAtMost(inputFrames - 1)
            val fraction = (sourcePosition - left).toFloat().coerceIn(0f, 1f)
            val value = mono[left] + (mono[right] - mono[left]) * fraction
            pending.add(value)
            if (pending.size == frameSamples) sendPendingFrame(frameSamples)
        }
    }

    private fun sendPendingFrame(count: Int) {
        if (count <= 0) return
        val frame = FloatArray(count)
        for (index in 0 until count) frame[index] = pending[index]
        link.sendAudioFrame(frame, count)
        pending.subList(0, count).clear()
    }

    private fun flushPending() {
        if (pending.isNotEmpty()) sendPendingFrame(pending.size)
    }
}
