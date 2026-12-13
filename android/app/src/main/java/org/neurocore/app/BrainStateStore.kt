package org.neurocore.app

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Durable storage for learned neural state.
 *
 * Updates must be installed over the existing package with the same applicationId
 * and signing certificate. Never clear this directory as part of an app upgrade.
 */
object BrainStateStore {
    enum class LoadResult { FRESH, LOADED, RECOVERED, RECOVERY_REQUIRED }

    private const val STATE_FILE = "neurocore-state.bin"
    private const val PREFS = "neurocore_storage_status"
    private const val STATUS_KEY = "last_status"
    private const val STATE_SCHEMA = 3
    private const val BACKUP_COUNT = 3

    private fun primary(context: Context) = File(context.filesDir, STATE_FILE)
    private fun backup(context: Context, index: Int) = File(context.filesDir, "$STATE_FILE.bak$index")

    fun hasAnyState(context: Context): Boolean =
        primary(context).exists() || (1..BACKUP_COUNT).any { backup(context, it).exists() }

    fun load(context: Context): LoadResult = synchronized(NeuroCoreBridge.stateLock) {
        val main = primary(context)
        val candidates = listOf(main) + (1..BACKUP_COUNT).map { backup(context, it) }
        val hasFiles = candidates.any { it.exists() }
        if (!hasFiles) {
            setStatus(context, "Создаётся новая нейронная сеть. Сохранённой памяти пока нет.")
            return@synchronized LoadResult.FRESH
        }

        for ((index, candidate) in candidates.withIndex()) {
            if (!candidate.isFile || candidate.length() == 0L) continue
            if (NeuroCoreBridge.loadState(candidate.absolutePath)) {
                if (index > 0) {
                    // Restore the verified backup to the primary path without deleting the backup.
                    copyAtomically(candidate, main)
                    setStatus(context, "Память восстановлена из резервной копии №$index. Исходная копия сохранена.")
                    return@synchronized LoadResult.RECOVERED
                }
                setStatus(context, "Долговременная нейронная память успешно загружена.")
                return@synchronized LoadResult.LOADED
            }
        }

        setStatus(context, "ОШИБКА ЧТЕНИЯ ПАМЯТИ. Файлы не удалены и не перезаписаны. Не очищай данные приложения и не удаляй его.")
        LoadResult.RECOVERY_REQUIRED
    }

    fun save(context: Context): Boolean = synchronized(NeuroCoreBridge.stateLock) {
        val main = primary(context)
        try {
            // Rotate only before a successful new checkpoint; keep three generations.
            for (index in BACKUP_COUNT downTo 2) {
                val previous = backup(context, index - 1)
                if (previous.exists() && !copyAtomically(previous, backup(context, index))) return@synchronized false
            }
            if (main.exists() && !copyAtomically(main, backup(context, 1))) return@synchronized false

            if (!NeuroCoreBridge.saveState(main.absolutePath)) {
                setStatus(context, "Не удалось сохранить память. Предыдущий файл и резервные копии оставлены без удаления.")
                return@synchronized false
            }
            writeMetadata(context)
            setStatus(context, "Память сохранена. Формат данных: $STATE_SCHEMA; резервных поколений: $BACKUP_COUNT.")
            true
        } catch (_: Exception) {
            setStatus(context, "Ошибка резервного сохранения. Предыдущие копии не очищались.")
            false
        }
    }

    fun status(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(STATUS_KEY, "").orEmpty()

    private fun writeMetadata(context: Context) {
        val metadata = File(context.filesDir, "$STATE_FILE.meta")
        val temp = File(context.filesDir, "$STATE_FILE.meta.tmp")
        FileOutputStream(temp).use { stream ->
            stream.write("state_schema=$STATE_SCHEMA\napp_version=0.2.0-dev\nsaved_at_ms=${System.currentTimeMillis()}\n".toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        Files.move(temp.toPath(), metadata.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun copyAtomically(source: File, destination: File): Boolean {
        if (!source.isFile) return false
        val temp = File(destination.parentFile, destination.name + ".tmp")
        return try {
            FileInputStream(source).use { input ->
                FileOutputStream(temp).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: Exception) {
            temp.delete()
            false
        }
    }

    private fun setStatus(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(STATUS_KEY, value).apply()
    }
}
