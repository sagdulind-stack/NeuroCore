package org.neurocore.live.ai

import org.neurocore.live.NeuroCoreLinkClient
import kotlin.math.floor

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
    private enum class AudioSource { USER, TEACHER }

    private val pending = ArrayList<Float>(frameSamples)
    private var activeSource: AudioSource? = null

    init {
        require(targetSampleRateHz > 0)
        require(frameSamples in 1..320) {
            "NeuroCore Link accepts at most 320 samples per audio frame"
        }
    }

    @Synchronized
    override fun onUserAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
        appendPcm(AudioSource.USER, pcm16, sampleRateHz, channels)
    }

    @Synchronized
    override fun onTeacherAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
        appendPcm(AudioSource.TEACHER, pcm16, sampleRateHz, channels)
    }

    @Synchronized
    override fun finishUserUtterance() {
        finishUtterance(AudioSource.USER)
    }

    @Synchronized
    override fun finishTeacherUtterance() {
        finishUtterance(AudioSource.TEACHER)
    }

    override fun onTeacherDecision(
        learnerText: String,
        teacherText: String,
        neuroCoreTask: String,
        expectedAnswer: String?,
        callback: (Result<String>) -> Unit
    ) {
        if (learnerText.isBlank() || teacherText.isBlank() || neuroCoreTask.isBlank()) {
            callback(Result.failure(IllegalArgumentException("Учебное задание NeuroCore не должно быть пустым")))
            return
        }
        if (!link.isConnected()) {
            callback(Result.failure(IllegalStateException("Основное приложение NeuroCore не подключено")))
            return
        }
        // Wait for BrainService to confirm that every supervised pair was saved before querying the native generator.
        fun generateNativeResponse() {
            link.generateText(neuroCoreTask, 2000) { generated ->
                if (generated.isBlank()) callback(Result.failure(
                    IllegalStateException("Нативное ядро NeuroCore не сформировало ответ из сохранённых связей")
                )) else callback(Result.success(generated))
            }
        }

        link.teachText(learnerText, teacherText) { firstPair ->
            firstPair.fold(
                onSuccess = {
                    if (expectedAnswer.isNullOrBlank()) {
                        generateNativeResponse()
                    } else {
                        link.teachText(neuroCoreTask, expectedAnswer) { targetPair ->
                            targetPair.fold(
                                onSuccess = { generateNativeResponse() },
                                onFailure = { error -> callback(Result.failure(error)) }
                            )
                        }
                    }
                },
                onFailure = { error -> callback(Result.failure(error)) }
            )
        }
    }

    /**
     * NeuroCore currently exposes one acoustic stream, not two concurrent speaker tracks.
     * End the previous speaker's utterance before appending samples from the other speaker.
     * This keeps teacher and learner samples from being silently concatenated into one clip.
     */
    private fun finishUtterance(source: AudioSource) {
        if (activeSource != source) return
        flushPending()
        link.finishAudioUtterance()
        activeSource = null
    }

    private fun finishActiveUtterance() {
        val source = activeSource ?: return
        finishUtterance(source)
    }

    @Synchronized
    private fun appendPcm(source: AudioSource, pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
        if (pcm16.isEmpty() || sampleRateHz <= 0 || channels <= 0) return
        if (activeSource != null && activeSource != source) finishActiveUtterance()
        activeSource = source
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
