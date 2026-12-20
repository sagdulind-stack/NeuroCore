package org.neurocore.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.neurocore.app.service.BrainService
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Receives synthesized PCM from the Python teacher and injects it directly into
 * the existing native auditory path. No AudioRecord, speaker, or microphone is used.
 */
internal object NeuroCoreTeacherAudioClient {
    private const val HOST = "127.0.0.1"
    private const val PORT = 38765
    private const val SAMPLE_RATE = 16_000
    private const val FRAME_SAMPLES = 320
    private const val MAX_AUDIO_SAMPLES = SAMPLE_RATE * 30

    suspend fun speakAndTeach(context: Context, text: String, writtenLabel: String): Boolean =
        withContext(Dispatchers.IO) {
            if (!NeuroCoreBridge.isLoaded() || !BrainService.currentBrainRunning) return@withContext false
            require(text.isNotBlank() && writtenLabel.isNotBlank())
            val request = JSONObject().put("text", text).put("voice", "ru").toString().toByteArray(Charsets.UTF_8)
            if (request.size > 8192) return@withContext false

            val pcmBytes = try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(HOST, PORT), 2500)
                    socket.soTimeout = 60_000
                    val output = DataOutputStream(socket.getOutputStream())
                    output.writeInt(request.size)
                    output.write(request)
                    output.flush()

                    val input = DataInputStream(socket.getInputStream())
                    val rate = input.readInt()
                    val count = input.readInt()
                    require(rate == SAMPLE_RATE && count in 1..MAX_AUDIO_SAMPLES) {
                        "Python TTS вернул неподдерживаемый PCM-поток."
                    }
                    ByteArray(count * 2).also(input::readFully)
                }
            } catch (_: Exception) {
                return@withContext false
            }

            val sampleCount = pcmBytes.size / 2
            var offset = 0
            while (offset < sampleCount) {
                val count = minOf(FRAME_SAMPLES, sampleCount - offset)
                val frame = FloatArray(count)
                for (i in 0 until count) {
                    val byteIndex = (offset + i) * 2
                    val sample = ((pcmBytes[byteIndex + 1].toInt() shl 8) or
                        (pcmBytes[byteIndex].toInt() and 0xff)).toShort()
                    frame[i] = sample / 32768.0f
                }
                NeuroCoreBridge.processAudioFrame(frame, count)
                offset += count
            }

            // Silence closes the utterance in the same segmenter used by live hearing.
            val silence = FloatArray(FRAME_SAMPLES)
            repeat(25) { NeuroCoreBridge.processAudioFrame(silence, silence.size) }

            val learnedId = NeuroCoreBridge.teachRecentAudioLabel(writtenLabel)
            learnedId > 0L && BrainStateStore.save(context)
        }
}
