package org.neurocore.app

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/**
 * Permanent archive of original user recordings.
 * This directory is deliberately separate from BrainStateStore and LearningCortex.
 * Audio is never deleted automatically; only an explicit delete action removes it.
 */
data class TrainingAudioRecord(
    val id: String,
    val file: File,
    val sampleCount: Int,
    val createdAt: Long,
    val label: String,
    val transcript: String
) {
    val durationMs: Long get() = sampleCount * 1000L / SAMPLE_RATE
    companion object { const val SAMPLE_RATE = 16000 }
}

object TrainingAudioArchive {
    private fun directory(context: Context) =
        File(ModelProfileStore.storageRoot(context), "training_audio_archive").apply { mkdirs() }

    @Synchronized
    fun save(context: Context, samples: ShortArray): TrainingAudioRecord {
        require(samples.isNotEmpty()) { "Нельзя сохранить пустую аудиозапись." }
        val now = System.currentTimeMillis()
        val id = "${now}-${UUID.randomUUID().toString().take(8)}"
        val wav = File(directory(context), "$id.wav")
        val temp = File(directory(context), "$id.wav.part")
        RandomAccessFile(temp, "rw").use { out ->
            val dataBytes = samples.size * 2
            out.writeBytes("RIFF")
            writeIntLE(out, 36 + dataBytes)
            out.writeBytes("WAVE")
            out.writeBytes("fmt ")
            writeIntLE(out, 16)
            writeShortLE(out, 1)
            writeShortLE(out, 1)
            writeIntLE(out, TrainingAudioRecord.SAMPLE_RATE)
            writeIntLE(out, TrainingAudioRecord.SAMPLE_RATE * 2)
            writeShortLE(out, 2)
            writeShortLE(out, 16)
            out.writeBytes("data")
            writeIntLE(out, dataBytes)
            samples.forEach { writeShortLE(out, it.toInt()) }
            out.fd.sync()
        }
        check(temp.renameTo(wav)) { "Не удалось сохранить аудиофайл в архив." }
        writeMetadata(context, id, now, samples.size, "")
        return TrainingAudioRecord(id, wav, samples.size, now, "", "")
    }

    @Synchronized
    fun list(context: Context): List<TrainingAudioRecord> =
        directory(context).listFiles { file -> file.isFile && file.extension == "wav" }
            .orEmpty().mapNotNull { file ->
                runCatching {
                    val id = file.nameWithoutExtension
                    val values = readMetadata(context, id)
                    val count = ((file.length() - 44L).coerceAtLeast(0L) / 2L).toInt()
                    TrainingAudioRecord(id, file, count, values.first ?: file.lastModified(), values.second, values.third)
                }.getOrNull()
            }.sortedByDescending { it.createdAt }

    fun read(context: Context, record: TrainingAudioRecord): ShortArray {
        val bytes = record.file.readBytes()
        require(bytes.size >= 44 && String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WAVE") {
            "Аудиофайл повреждён."
        }
        val count = (bytes.size - 44) / 2
        return ShortArray(count) { index ->
            val lo = bytes[44 + index * 2].toInt() and 0xff
            val hi = bytes[45 + index * 2].toInt()
            ((hi shl 8) or lo).toShort()
        }
    }

    @Synchronized
    fun setLabel(context: Context, id: String, label: String): Boolean {
        val record = list(context).firstOrNull { it.id == id } ?: return false
        writeMetadata(context, id, record.createdAt, record.sampleCount, label.trim(), record.transcript)
        return true
    }

    @Synchronized
    fun setTranscript(context: Context, id: String, transcript: String): Boolean {
        val record = list(context).firstOrNull { it.id == id } ?: return false
        writeMetadata(context, id, record.createdAt, record.sampleCount, record.label, transcript.trim())
        return true
    }

    @Synchronized
    fun delete(context: Context, id: String): Boolean {
        val record = list(context).firstOrNull { it.id == id } ?: return false
        val audioDeleted = record.file.delete()
        val metadata = File(directory(context), "$id.meta")
        if (metadata.exists()) metadata.delete()
        return audioDeleted
    }

    private fun writeMetadata(context: Context, id: String, createdAt: Long, samples: Int, label: String, transcript: String = "") {
        val target = File(directory(context), "$id.meta")
        val temp = File(directory(context), "$id.meta.tmp")
        temp.writeText("$createdAt\n$samples\n" + label.replace("\\n", " ") + "\n" + transcript.replace("\\n", " "))
        if (target.exists()) target.delete()
        check(temp.renameTo(target)) { "Не удалось сохранить подпись записи." }
    }

    private fun readMetadata(context: Context, id: String): Triple<Long?, String, String> {
        val file = File(directory(context), "$id.meta")
        if (!file.isFile) return Triple(null, "", "")
        val lines = file.readLines()
        return Triple(lines.getOrNull(0)?.toLongOrNull(), lines.getOrNull(2).orEmpty(), lines.drop(3).joinToString("\n"))
    }

    private fun writeIntLE(out: RandomAccessFile, value: Int) {
        out.write(value and 0xff); out.write((value ushr 8) and 0xff)
        out.write((value ushr 16) and 0xff); out.write((value ushr 24) and 0xff)
    }

    private fun writeShortLE(out: RandomAccessFile, value: Int) {
        out.write(value and 0xff); out.write((value ushr 8) and 0xff)
    }
}
