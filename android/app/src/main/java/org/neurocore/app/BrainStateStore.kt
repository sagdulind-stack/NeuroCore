package org.neurocore.app

import android.content.Context
import android.net.Uri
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
    private const val STATE_SCHEMA = 6
    private const val BACKUP_COUNT = 3
    @Volatile private var activeStateLoaded = false

    private fun primary(context: Context) = File(context.filesDir, STATE_FILE)
    private fun learning(context: Context) = File(context.filesDir, "learning-cortex.bin")
    private fun learningBackup(context: Context, index: Int) = File(context.filesDir, "learning-cortex.bin.bak$index")

    private fun loadLearning(context: Context): Boolean {
        val main = learning(context)
        val candidates = listOf(main) + (1..BACKUP_COUNT).map { learningBackup(context, it) }
        if (candidates.none { it.exists() }) return true
        for ((index, candidate) in candidates.withIndex()) {
            if (candidate.isFile && NeuroCoreBridge.loadLearning(candidate.absolutePath)) {
                if (index > 0) copyAtomically(candidate, main)
                return true
            }
        }
        return false
    }
    private fun backup(context: Context, index: Int) = File(context.filesDir, "$STATE_FILE.bak$index")

    fun hasAnyState(context: Context): Boolean =
        primary(context).exists() || (1..BACKUP_COUNT).any { backup(context, it).exists() }

    fun load(context: Context): LoadResult = synchronized(NeuroCoreBridge.stateLock) {
        val main = primary(context)
        val candidates = listOf(main) + (1..BACKUP_COUNT).map { backup(context, it) }
        val hasFiles = candidates.any { it.exists() }
        if (!hasFiles) {
            activeStateLoaded = true
            setStatus(context, "Создаётся новая нейронная сеть. Сохранённой памяти пока нет.")
            return@synchronized LoadResult.FRESH
        }

        for ((index, candidate) in candidates.withIndex()) {
            if (!candidate.isFile || candidate.length() == 0L) continue
            if (NeuroCoreBridge.loadState(candidate.absolutePath)) {
                if (index > 0) {
                    // Restore the verified backup to the primary path without deleting the backup.
                    copyAtomically(candidate, main)
                    activeStateLoaded = true
                    val primaryRestored = main.isFile && NeuroCoreBridge.validateState(main.absolutePath)
                    setStatus(context, if (primaryRestored)
                        "Память восстановлена из резервной копии №$index. Исходная копия сохранена."
                    else
                        "Память загружена из резервной копии №$index в оперативную память; основной файл пока не восстановлен. Исходная копия сохранена.")
                    return@synchronized LoadResult.RECOVERED
                }
                activeStateLoaded = true
                setStatus(context, "Долговременная нейронная память успешно загружена.")
                return@synchronized LoadResult.LOADED
            }
        }

        activeStateLoaded = false
        setStatus(context, "ОШИБКА ЧТЕНИЯ ПАМЯТИ. Файлы не удалены и не перезаписаны. Не очищай данные приложения и не удаляй его.")
        LoadResult.RECOVERY_REQUIRED
    }

    fun save(context: Context): Boolean = synchronized(NeuroCoreBridge.stateLock) {
        val main = primary(context)
        if (!activeStateLoaded) {
            setStatus(context, "Сохранение остановлено: сначала нужно безопасно загрузить или восстановить память.")
            return@synchronized false
        }
        try {
            if (main.exists() && NeuroCoreBridge.validateState(main.absolutePath)) {
                if (!rotateBackups(context, main)) return@synchronized false
            }
            val learn = learning(context)\n            if (learn.exists()) {\n                for (index in BACKUP_COUNT downTo 2) {\n                    val previous = learningBackup(context, index - 1)\n                    if (previous.exists() && !copyAtomically(previous, learningBackup(context, index))) return@synchronized false\n                }\n                if (!copyAtomically(learn, learningBackup(context, 1))) return@synchronized false\n            }\n            if (!NeuroCoreBridge.saveState(main.absolutePath)) {
                setStatus(context, "Не удалось сохранить память. Предыдущий файл и резервные копии оставлены без удаления.")
                return@synchronized false
            }
            FileOutputStream(main, true).use { it.fd.sync() }\n            if (!NeuroCoreBridge.saveLearning(learn.absolutePath)) {\n                setStatus(context, "Основная сеть сохранена, но сохранение обученных звуков/фраз не удалось; резервные копии обучения оставлены.")\n                return@synchronized false\n            }\n            FileOutputStream(learn, true).use { it.fd.sync() }
            try {
                writeMetadata(context)
                setStatus(context, "Память сохранена. Формат данных: $STATE_SCHEMA; резервных поколений: $BACKUP_COUNT.")
            } catch (_: Exception) {
                setStatus(context, "Нейронное состояние сохранено; не удалось обновить только служебные метаданные.")
            }
            true
        } catch (_: Exception) {
            setStatus(context, "Ошибка резервного сохранения. Предыдущие копии не очищались.")
            false
        }
    }

    /** Export a verified checkpoint to a user-selected document outside app storage. */
    fun exportTo(context: Context, uri: Uri): Boolean {
        return try {
            synchronized(NeuroCoreBridge.stateLock) {
                val main = primary(context)
                val source: File? = if (activeStateLoaded) {
                    if (!save(context)) null
                    else main.takeIf { it.isFile && NeuroCoreBridge.validateState(it.absolutePath) }
                } else {
                    (listOf(main) + (1..BACKUP_COUNT).map { backup(context, it) })
                        .firstOrNull { it.isFile && NeuroCoreBridge.validateState(it.absolutePath) }
                }
                if (source == null) return@synchronized false
                val output = context.contentResolver.openOutputStream(uri, "wt") ?: return@synchronized false
                output.use { stream ->
                    FileInputStream(source).use { input -> input.copyTo(stream) }
                    stream.flush()
                }
                setStatus(context, "Резервная копия NeuroCore экспортирована.")
                true
            }
        } catch (_: Exception) {
            setStatus(context, "Не удалось экспортировать резервную копию. Внутренние данные не изменены.")
            false
        }
    }

    /** Validate an imported file before replacing the current checkpoint or active brain. */
    fun importFrom(context: Context, uri: Uri): Boolean {
        val staging = File(context.filesDir, "$STATE_FILE.import.tmp")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: return false
            input.use { source ->
                FileOutputStream(staging).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 257L * 1024L * 1024L) {
                            staging.delete()
                            setStatus(context, "Файл слишком большой или повреждён; текущая память не затронута.")
                            return false
                        }
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
        } catch (_: Exception) {
            staging.delete()
            setStatus(context, "Не удалось прочитать файл резервной копии. Текущая память не затронута.")
            return false
        }

        synchronized(NeuroCoreBridge.stateLock) {
            if (!NeuroCoreBridge.validateState(staging.absolutePath)) {
                staging.delete()
                setStatus(context, "Файл не является совместимой резервной копией NeuroCore. Текущая память сохранена.")
                return false
            }
            val main = primary(context)
            if (main.exists() && NeuroCoreBridge.validateState(main.absolutePath)) {
                if (!rotateBackups(context, main)) {
                    staging.delete()
                    setStatus(context, "Не удалось создать резервную копию текущей памяти. Импорт отменён.")
                    return false
                }
            }
            if (!copyAtomically(staging, main) || !NeuroCoreBridge.loadState(main.absolutePath)) {
                staging.delete()
                for (index in 1..BACKUP_COUNT) {
                    val candidate = backup(context, index)
                    if (candidate.exists() && NeuroCoreBridge.loadState(candidate.absolutePath)) {
                        copyAtomically(candidate, main)
                        activeStateLoaded = true
                        break
                    }
                }
                setStatus(context, "Импорт не завершён. Предыдущая память и резервные копии сохранены.")
                return false
            }
            staging.delete()
            activeStateLoaded = true
            try { writeMetadata(context) } catch (_: Exception) { }
            setStatus(context, "Резервная копия успешно проверена и восстановлена.")
            true
        }
    }

    private fun rotateBackups(context: Context, main: File): Boolean {
        for (index in BACKUP_COUNT downTo 2) {
            val previous = backup(context, index - 1)
            if (previous.exists() && !copyAtomically(previous, backup(context, index))) return false
        }
        return !main.exists() || copyAtomically(main, backup(context, 1))
    }

    fun status(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(STATUS_KEY, "").orEmpty()

    private fun writeMetadata(context: Context) {
        val metadata = File(context.filesDir, "$STATE_FILE.meta")
        val temp = File(context.filesDir, "$STATE_FILE.meta.tmp")
        FileOutputStream(temp).use { stream ->
            stream.write("state_schema=$STATE_SCHEMA\napp_version=0.7.0-dev\nsaved_at_ms=${System.currentTimeMillis()}\n".toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        Files.move(temp.toPath(), metadata.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun copyAtomically(source: File, destination: File): Boolean {
        if (!source.isFile) return false
        val parent = destination.parentFile ?: return false
        val temp = File(parent, destination.name + ".tmp")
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
