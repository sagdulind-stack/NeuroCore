package org.neurocore.app

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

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
    private const val DIALOGUE_PREFS = "neurocore_dialogue_context"
    private const val DIALOGUE_CONTEXT_KEY = "active_parent_turn"
    private const val STATE_SCHEMA = 6
    private const val BACKUP_COUNT = 3
    @Volatile private var activeStateLoaded = false

    private fun profileRoot(context: Context) = ModelProfileStore.storageRoot(context)
    private fun primary(context: Context) = File(profileRoot(context), STATE_FILE)
    private fun learning(context: Context) = File(profileRoot(context), "learning-cortex.bin")
    private fun learningBackup(context: Context, index: Int) = File(profileRoot(context), "learning-cortex.bin.bak$index")
    private fun dialoguePrefs(context: Context) = if (ModelProfileStore.activeId(context) == ModelProfileStore.DEFAULT_ID) DIALOGUE_PREFS else DIALOGUE_PREFS + "_" + ModelProfileStore.activeId(context)

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            buffer.fill(0)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private data class SnapshotPair(
        val neural: LearningShardStore.Record,
        val learning: LearningShardStore.Record
    )

    private fun latestSnapshotPair(context: Context): SnapshotPair? {
        val records = LearningShardStore.records(context)
        val pairRecords = records.filter { it.kind == "checkpoint-pair" }.asReversed()
        for (pairRecord in pairRecords) {
            if (pairRecord.size > 4096L || !LearningShardStore.verify(context, pairRecord.id)) continue
            val content = try {
                LearningShardStore.openRecord(context, pairRecord.id).bufferedReader().use { it.readText() }
            } catch (_: Exception) { continue }
            val fields = content.lineSequence().mapNotNull {
                val split = it.split("=", limit = 2)
                if (split.size == 2) split[0] to split[1] else null
            }.toMap()
            val neural = records.firstOrNull { it.id == fields["neural_id"] && it.kind == "neural-graph" }
            val learning = records.firstOrNull { it.id == fields["learning_id"] && it.kind == "learning-cortex" }
            if (neural != null && learning != null &&
                neural.sha256 == fields["neural_sha256"] && learning.sha256 == fields["learning_sha256"] &&
                LearningShardStore.verify(context, neural.id) &&
                LearningShardStore.verify(context, learning.id)) {
                return SnapshotPair(neural, learning)
            }
        }
        return null
    }

    private fun archiveSnapshotPair(context: Context): Boolean {
        return try {
            val records = LearningShardStore.records(context)
            val neural = records.lastOrNull { it.kind == "neural-graph" } ?: return false
            val learning = records.lastOrNull { it.kind == "learning-cortex" } ?: return false
            val payload = "neural_id=" + neural.id + "\nneural_sha256=" + neural.sha256 +
                "\nlearning_id=" + learning.id + "\nlearning_sha256=" + learning.sha256 + "\n"
            val latestPair = records.lastOrNull { it.kind == "checkpoint-pair" }
            if (latestPair != null && LearningShardStore.verify(context, latestPair.id)) {
                val previous = LearningShardStore.openRecord(context, latestPair.id).bufferedReader().use { it.readText() }
                if (previous == payload) return true
            }
            LearningShardStore.append(context,
                java.io.ByteArrayInputStream(payload.toByteArray(Charsets.UTF_8)), "checkpoint-pair")
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun restoreLatestLearningShard(context: Context, expectedNeuralHash: String? = null): Boolean {
        val temp = File(profileRoot(context), "learning-cortex.shard-restore.tmp")
        return try {
            val allRecords = LearningShardStore.records(context)
            val hasPairRecords = allRecords.any { it.kind == "checkpoint-pair" }
            val paired = if (hasPairRecords) latestSnapshotPair(context) ?: return false else null
            if (paired != null && expectedNeuralHash != null && paired.neural.sha256 != expectedNeuralHash) return false
            val records = if (paired != null) listOf(paired.learning) else
                allRecords.filter { it.kind == "learning-cortex" }.asReversed()
            for (record in records) {
                if (!LearningShardStore.verify(context, record.id)) continue
                LearningShardStore.openRecord(context, record.id).use { input ->
                    FileOutputStream(temp).use { output ->
                        input.copyTo(output, 1024 * 1024)
                        output.fd.sync()
                    }
                }
                if (!NeuroCoreBridge.validateLearning(temp.absolutePath)) {
                    temp.delete()
                    continue
                }
                val current = learning(context)
                if (current.exists()) {
                    val preserved = File(profileRoot(context),
                        "learning-cortex.corrupt-" + System.currentTimeMillis() + ".bin")
                    if (!copyAtomically(current, preserved)) {
                        temp.delete()
                        return false
                    }
                }
                val restored = copyAtomically(temp, current)
                temp.delete()
                if (restored) return true
            }
            false
        } catch (_: Exception) {
            temp.delete()
            false
        }
    }

    private fun restoreLatestNeuralShard(context: Context): Boolean {
        val temp = File(profileRoot(context), "neurocore-state.shard-restore.tmp")
        return try {
            val allRecords = LearningShardStore.records(context)
            val hasPairRecords = allRecords.any { it.kind == "checkpoint-pair" }
            val paired = if (hasPairRecords) latestSnapshotPair(context) ?: return false else null
            val records = if (paired != null) listOf(paired.neural) else
                allRecords.filter { it.kind == "neural-graph" }.asReversed()
            for (record in records) {
                if (!LearningShardStore.verify(context, record.id)) continue
                LearningShardStore.openRecord(context, record.id).use { input ->
                    FileOutputStream(temp).use { output -> input.copyTo(output, 1024 * 1024); output.fd.sync() }
                }
                if (!NeuroCoreBridge.validateState(temp.absolutePath)) { temp.delete(); continue }
                val current = primary(context)
                if (current.exists()) {
                    val preserved = File(profileRoot(context), "neurocore-state.corrupt-" + System.currentTimeMillis() + ".bin")
                    if (!copyAtomically(current, preserved)) { temp.delete(); return false }
                }
                val restored = copyAtomically(temp, current)
                temp.delete()
                if (restored) return true
            }
            false
        } catch (_: Exception) {
            temp.delete()
            false
        }
    }

    fun persistDialogueContext(context: Context, id: Long): Boolean {
        if (!NeuroCoreBridge.setDialogueContext(id)) return false
        return context.getSharedPreferences(dialoguePrefs(context), Context.MODE_PRIVATE)
            .edit().putLong(DIALOGUE_CONTEXT_KEY, id).commit()
    }

    private fun restoreDialogueContext(context: Context) {
        val prefs = context.getSharedPreferences(dialoguePrefs(context), Context.MODE_PRIVATE)
        if (!prefs.contains(DIALOGUE_CONTEXT_KEY)) return
        val id = prefs.getLong(DIALOGUE_CONTEXT_KEY, 0L)
        if (!NeuroCoreBridge.setDialogueContext(id)) {
            prefs.edit().remove(DIALOGUE_CONTEXT_KEY).commit()
        }
    }

    private fun backup(context: Context, index: Int) = File(profileRoot(context), "$STATE_FILE.bak$index")
    private fun learningCandidates(context: Context) =
        listOf(learning(context)) + (1..BACKUP_COUNT).map { learningBackup(context, it) }

    private fun archiveSnapshot(context: Context, file: File, kind: String): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        return try {
            val hash = sha256(file)
            val latest = LearningShardStore.latestRecord(context, kind)
            if (latest?.sha256 == hash && LearningShardStore.verify(context, latest.id)) return true
            LearningShardStore.append(context, FileInputStream(file), kind)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun primaryPairCommitted(context: Context, brain: File, learningFile: File?): Boolean {
        val metadata = File(profileRoot(context), STATE_FILE + ".meta")
        if (!metadata.isFile) return true
        return try {
            val fields = metadata.readLines().mapNotNull {
                val split = it.split("=", limit = 2)
                if (split.size == 2) split[0] to split[1] else null
            }.toMap()
            val expectedBrain = fields["brain_sha256"]
            val expectedLearning = fields["learning_sha256"]
            if (expectedBrain == null && expectedLearning == null) return true
            val actualBrain = sha256(brain)
            val actualLearning = if (learningFile?.isFile == true) sha256(learningFile) else ""
            if (actualBrain == expectedBrain && actualLearning == expectedLearning) return true
            val pair = latestSnapshotPair(context)
            pair != null && pair.neural.sha256 == actualBrain &&
                pair.learning.sha256 == actualLearning
        } catch (_: Exception) {
            false
        }
    }

    private fun metadataIndicatesLearning(context: Context): Boolean {
        return try {
            val metadata = File(profileRoot(context), STATE_FILE + ".meta")
            metadata.isFile && metadata.readLines().any { it.startsWith("learning_sha256=") && it.substringAfter('=').isNotBlank() }
        } catch (_: Exception) {
            true
        }
    }

    private fun hasLearningShardData(context: Context): Boolean {
        return try {
            LearningShardStore.records(context).any { it.kind == "learning-cortex" } ||
                LearningShardStore.hasOrphanedShardFiles(context)
        } catch (_: Exception) {
            LearningShardStore.hasAnyShardFiles(context)
        }
    }

    /** Canonical neural checkpoint shared by the school, voice and chat screens. */
    fun stateFile(context: Context): File = primary(context)

    fun hasAnyState(context: Context): Boolean =
        primary(context).exists() || (1..BACKUP_COUNT).any { backup(context, it).exists() } ||
            learningCandidates(context).any { it.exists() } || LearningShardStore.hasAnyShardFiles(context)

    fun load(context: Context): LoadResult = synchronized(NeuroCoreBridge.stateLock) {
        // Clear the previously active in-memory model before loading this profile.
        NeuroCoreBridge.resetModel()
        val main = primary(context)
        val candidates = listOf(main) + (1..BACKUP_COUNT).map { backup(context, it) }
        val sidecars = learningCandidates(context)
        var hasNeuralFiles = candidates.any { it.exists() }
        val hasLearningArchive = hasLearningShardData(context)
        if (main.isFile && NeuroCoreBridge.validateState(main.absolutePath) &&
            sidecars.none { it.isFile && NeuroCoreBridge.validateLearning(it.absolutePath) } && hasLearningArchive) {
            // Recover the latest cortex snapshot only when the primary neural
            // checkpoint is valid; otherwise use generation-matched backups.
            restoreLatestLearningShard(context, sha256(main))
        }
        if (candidates.none { it.isFile && NeuroCoreBridge.validateState(it.absolutePath) }) {
            if (restoreLatestNeuralShard(context)) hasNeuralFiles = true
        }
        if (main.isFile && NeuroCoreBridge.validateState(main.absolutePath) &&
            sidecars.none { it.isFile && NeuroCoreBridge.validateLearning(it.absolutePath) } && hasLearningArchive) {
            restoreLatestLearningShard(context, sha256(main))
        }
        val hasLearningFiles = sidecars.any { it.exists() } || hasLearningArchive || metadataIndicatesLearning(context)
        if (!hasNeuralFiles && !hasLearningFiles) {
            activeStateLoaded = true
            setStatus(context, "Создаётся новая нейронная сеть. Сохранённой памяти пока нет.")
            return@synchronized LoadResult.FRESH
        }
        if (!hasNeuralFiles) {
            activeStateLoaded = false
            setStatus(context, "Найдены обученные данные без соответствующего файла нейронной сети. Ничего не перезаписано; требуется восстановление.")
            return@synchronized LoadResult.RECOVERY_REQUIRED
        }

        for ((index, candidate) in candidates.withIndex()) {
            if (!candidate.isFile || candidate.length() == 0L) continue
            if (!NeuroCoreBridge.validateState(candidate.absolutePath)) continue
            val sidecar = sidecars[index]
            if (hasLearningFiles && (!sidecar.isFile ||
                    !NeuroCoreBridge.validateLearning(sidecar.absolutePath))) continue
            if (index == 0 && !primaryPairCommitted(context, candidate, if (hasLearningFiles) sidecar else null)) continue
            if (!NeuroCoreBridge.loadState(candidate.absolutePath)) continue
            if (hasLearningFiles && !NeuroCoreBridge.loadLearning(sidecar.absolutePath)) continue

            if (index > 0) {
                val restoredBrain = copyAtomically(candidate, main)
                val restoredLearning = !hasLearningFiles || copyAtomically(sidecar, learning(context))
                val restored = restoredBrain && restoredLearning
                if (restored) {
                    restoreDialogueContext(context)
                    try { writeMetadata(context) } catch (_: Exception) { }
                }
                activeStateLoaded = restored
                setStatus(context, if (restored)
                    "Нейронная сеть и обучение восстановлены из резервного поколения №$index. Исходные копии сохранены."
                else
                    "Данные загружены из резервного поколения №$index в оперативную память, но копирование основной пары не завершено. Исходные копии сохранены.")
                return@synchronized LoadResult.RECOVERED
            }
            restoreDialogueContext(context)
            try { writeMetadata(context) } catch (_: Exception) { }
            activeStateLoaded = true
            setStatus(context, if (hasLearningFiles)
                "Нейронная сеть и обученные звуки, фразы и диалоги успешно загружены."
            else
                "Нейронная память загружена. Это старый формат установки без отдельного LearningCortex-файла.")
            return@synchronized LoadResult.LOADED
        }

        activeStateLoaded = false
        setStatus(context, "ОШИБКА ЧТЕНИЯ ПАМЯТИ. Файлы не удалены и не перезаписаны. Не очищай данные приложения и не удаляй его.")
        LoadResult.RECOVERY_REQUIRED
    }

    fun save(context: Context, archiveSnapshots: Boolean = true): Boolean = synchronized(NeuroCoreBridge.stateLock) {
        val main = primary(context)
        if (!activeStateLoaded) {
            setStatus(context, "Сохранение остановлено: сначала нужно безопасно загрузить или восстановить память.")
            return@synchronized false
        }
        try {
            val learn = learning(context)
            val hasValidMain = main.isFile && NeuroCoreBridge.validateState(main.absolutePath)
            if (hasValidMain) {
                if (!rotateBackups(context, main)) return@synchronized false
                if (learn.exists()) {
                    if (!NeuroCoreBridge.validateLearning(learn.absolutePath)) {
                        setStatus(context, "Обучающая память не прошла проверку. Предыдущие копии не изменены.")
                        return@synchronized false
                    }
                    for (index in BACKUP_COUNT downTo 2) {
                        val previous = learningBackup(context, index - 1)
                        if (previous.exists() && !copyAtomically(previous, learningBackup(context, index))) return@synchronized false
                    }
                    if (!copyAtomically(learn, learningBackup(context, 1))) return@synchronized false
                }
            }
            if (!NeuroCoreBridge.saveState(main.absolutePath)) {
                setStatus(context, "Не удалось сохранить память. Предыдущий файл и резервные копии оставлены без удаления.")
                return@synchronized false
            }
            FileOutputStream(main, true).use { it.fd.sync() }
            if (!NeuroCoreBridge.saveLearning(learn.absolutePath)) {
                setStatus(context, "Основная сеть сохранена, но сохранение обученных звуков/фраз не удалось; резервные копии обучения оставлены.")
                return@synchronized false
            }
            FileOutputStream(learn, true).use { it.fd.sync() }
            context.getSharedPreferences(dialoguePrefs(context), Context.MODE_PRIVATE)
                .edit().putLong(DIALOGUE_CONTEXT_KEY, NeuroCoreBridge.dialogueContext()).commit()
            // The simulation autosaves frequently. Append-only archives are reserved
            // for explicit learning/checkpoint commits, not every 15-second heartbeat.
            val graphArchived = !archiveSnapshots || archiveSnapshot(context, main, "neural-graph")
            val learningArchived = !archiveSnapshots || archiveSnapshot(context, learn, "learning-cortex")
            val pairArchived = !archiveSnapshots || (graphArchived && learningArchived && archiveSnapshotPair(context))
            try {
                writeMetadata(context)
                setStatus(context, when {
                    !archiveSnapshots -> "Память и локальные резервные копии сохранены; фоновый автосейв не добавлял новый архивный снимок."
                    graphArchived && learningArchived && pairArchived ->
                        "Память сохранена и оба архива обновлены. Формат данных: $STATE_SCHEMA; резервных поколений: $BACKUP_COUNT."
                    else -> "Локальные контрольные копии сохранены, но один из архивов обучения/нейронного графа не обновлён. Проверь свободное место и манифест."
                })
            } catch (_: Exception) {
                setStatus(context, "Нейронное состояние сохранено; не удалось обновить только служебные метаданные.")
            }
            true
        } catch (_: Exception) {
            setStatus(context, "Ошибка резервного сохранения. Предыдущие копии не очищались.")
            false
        }
    }

    /** Export the neural checkpoint and LearningCortex sidecar as one backup archive. */
    fun exportTo(context: Context, uri: Uri): Boolean {
        return try {
            synchronized(NeuroCoreBridge.stateLock) {
                if (activeStateLoaded && !save(context)) return@synchronized false
                val main = primary(context)
                if (!main.isFile || !NeuroCoreBridge.validateState(main.absolutePath)) return@synchronized false
                val learn = learning(context)
                if (metadataIndicatesLearning(context) && !learn.isFile) return@synchronized false
                val archivedLearning = LearningShardStore.latestRecord(context, "learning-cortex")
                if (archivedLearning != null && (!learn.isFile || !NeuroCoreBridge.validateLearning(learn.absolutePath)))
                    return@synchronized false
                if (learn.exists() && !NeuroCoreBridge.validateLearning(learn.absolutePath)) return@synchronized false
                val uncompressedBytes = main.length() + if (learn.isFile) learn.length() else 0L
                if (uncompressedBytes > 511L * 1024L * 1024L) {
                    setStatus(context, "Резервная копия превышает текущий лимит импорта 512 МиБ. Исходные данные сохранены.")
                    return@synchronized false
                }
                val raw = context.contentResolver.openOutputStream(uri, "wt") ?: return@synchronized false
                ZipOutputStream(raw.buffered()).use { zip ->
                    zip.putNextEntry(ZipEntry("state.bin"))
                    FileInputStream(main).use { it.copyTo(zip) }
                    zip.closeEntry()
                    if (learn.isFile) {
                        zip.putNextEntry(ZipEntry("learning-cortex.bin"))
                        FileInputStream(learn).use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                    zip.putNextEntry(ZipEntry("backup-info.txt"))
                    zip.write("format=neurocore-backup-v1\nstate_schema=$STATE_SCHEMA\n".toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                    zip.finish()
                }
                setStatus(context, "Полная резервная копия NeuroCore экспортирована вместе с обученными звуками, фразами и диалогами.")
                true
            }
        } catch (_: Exception) {
            setStatus(context, "Не удалось экспортировать резервную копию. Внутренние данные не изменены.")
            false
        }
    }

    /** Import either a legacy raw neural checkpoint or a complete NeuroCore ZIP backup. */
    fun importFrom(context: Context, uri: Uri): Boolean {
        val stagingRoot = File(profileRoot(context), "$STATE_FILE.import").apply { deleteRecursively(); mkdirs() }
        val stagedBrain = File(stagingRoot, "state.bin")
        val stagedLearning = File(stagingRoot, "learning-cortex.bin")
        val source = try { context.contentResolver.openInputStream(uri) } catch (_: Exception) { null } ?: return false
        try {
            source.use { input ->
                val pushback = java.io.PushbackInputStream(input, 2)
                val signature = ByteArray(2)
                val read = pushback.read(signature)
                if (read > 0) pushback.unread(signature, 0, read)
                val isZip = read == 2 && signature[0] == 0x50.toByte() && signature[1] == 0x4b.toByte()
                if (isZip) {
                    var total = 0L
                    var sawBrain = false
                    var entryCount = 0
                    val seenEntries = mutableSetOf<String>()
                    ZipInputStream(pushback.buffered()).use { zip ->
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            entryCount++
                            if (entryCount > 4 || !seenEntries.add(entry.name))
                                throw IllegalArgumentException("Слишком много или повторяются файлы резервной копии.")
                            if (!entry.isDirectory) {
                                val target = when (entry.name) {
                                    "state.bin" -> stagedBrain.also { sawBrain = true }
                                    "learning-cortex.bin" -> stagedLearning
                                    "backup-info.txt" -> null
                                    else -> throw IllegalArgumentException("В архиве обнаружен неизвестный файл.")
                                }
                                if (target != null) {
                                    FileOutputStream(target).use { output ->
                                        val buffer = ByteArray(64 * 1024)
                                        while (true) {
                                            val count = zip.read(buffer)
                                            if (count < 0) break
                                            total += count
                                            if (total > 512L * 1024L * 1024L)
                                                throw IllegalArgumentException("Архив превышает текущий лимит импорта 512 МиБ.")
                                            output.write(buffer, 0, count)
                                        }
                                        output.fd.sync()
                                    }
                                }
                            }
                            zip.closeEntry()
                        }
                    }
                    if (!sawBrain) throw IllegalArgumentException("В архиве отсутствует нейронное состояние.")
                } else {
                    FileOutputStream(stagedBrain).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = pushback.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 257L * 1024L * 1024L)
                                throw IllegalArgumentException("Файл превышает лимит импорта старого формата 257 МиБ.")
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
            }
        } catch (_: Exception) {
            stagingRoot.deleteRecursively()
            setStatus(context, "Архив повреждён или имеет неподдерживаемый формат. Текущая память не затронута.")
            return false
        }

        return synchronized(NeuroCoreBridge.stateLock) {
            if (!NeuroCoreBridge.validateState(stagedBrain.absolutePath)) {
                stagingRoot.deleteRecursively()
                setStatus(context, "Файл не является совместимой резервной копией NeuroCore. Текущая память сохранена.")
                return false
            }
            if (stagedLearning.exists() && !NeuroCoreBridge.validateLearning(stagedLearning.absolutePath)) {
                stagingRoot.deleteRecursively()
                setStatus(context, "Обучающая часть резервной копии повреждена. Текущая память сохранена.")
                return false
            }
            val existingLearningData = learningCandidates(context).any { it.exists() } ||
                hasLearningShardData(context) || metadataIndicatesLearning(context)
            if (!stagedLearning.exists() && existingLearningData) {
                stagingRoot.deleteRecursively()
                setStatus(context, "Это старая копия без LearningCortex. Импорт отменён, чтобы не смешать разные поколения обучения.")
                return false
            }

            val main = primary(context)
            val learn = learning(context)
            if (main.exists() && NeuroCoreBridge.validateState(main.absolutePath) &&
                !rotateBackups(context, main)) {
                stagingRoot.deleteRecursively()
                setStatus(context, "Не удалось создать резервную копию текущей нейронной сети. Импорт отменён.")
                return false
            }
            if (learn.exists()) {
                for (index in BACKUP_COUNT downTo 2) {
                    val previous = learningBackup(context, index - 1)
                    if (previous.exists() && !copyAtomically(previous, learningBackup(context, index))) {
                        stagingRoot.deleteRecursively()
                        setStatus(context, "Не удалось сохранить резервную копию обучающих данных. Импорт отменён.")
                        return false
                    }
                }
                if (!copyAtomically(learn, learningBackup(context, 1))) {
                    stagingRoot.deleteRecursively()
                    setStatus(context, "Не удалось сохранить предыдущую копию обучения. Импорт отменён.")
                    return false
                }
            }
            val importedLearningIncluded = stagedLearning.exists()
            val brainCopied = copyAtomically(stagedBrain, main)
            val learningCopied = !importedLearningIncluded || copyAtomically(stagedLearning, learn)
            val loadedBrain = brainCopied && NeuroCoreBridge.loadState(main.absolutePath)
            val loadedLearning = loadedBrain && learningCopied && (!importedLearningIncluded || NeuroCoreBridge.loadLearning(learn.absolutePath))
            stagingRoot.deleteRecursively()
            if (!loadedBrain || !loadedLearning) {
                activeStateLoaded = false
                setStatus(context, "Импорт не завершён. Резервные поколения не удалены; приложение остановило дальнейшее сохранение для защиты данных.")
                return false
            }
            if (!importedLearningIncluded) {
                if (!NeuroCoreBridge.saveLearning(learn.absolutePath)) {
                    activeStateLoaded = false
                    setStatus(context, "Нейронная сеть загружена, но не удалось создать пустой обучающий профиль для согласованной пары.")
                    return false
                }
                FileOutputStream(learn, true).use { it.fd.sync() }
            }
            restoreDialogueContext(context)
            activeStateLoaded = true
            val graphArchived = archiveSnapshot(context, main, "neural-graph")
            val learningArchived = archiveSnapshot(context, learn, "learning-cortex")
            val pairArchived = graphArchived && learningArchived && archiveSnapshotPair(context)
            try { writeMetadata(context) } catch (_: Exception) { }
            setStatus(context, if (graphArchived && learningArchived && pairArchived)
                "Нейронная сеть и весь приложенный обучающий профиль успешно восстановлены и архивированы."
            else
                "Локальная пара успешно восстановлена, но архивная пара не обновилась. Проверь свободное место и манифест.")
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
        val metadata = File(profileRoot(context), STATE_FILE + ".meta")
        val temp = File(profileRoot(context), STATE_FILE + ".meta.tmp")
        val brainHash = if (primary(context).isFile) sha256(primary(context)) else ""
        val learningFile = learning(context)
        val learningHash = if (learningFile.isFile) sha256(learningFile) else ""
        FileOutputStream(temp).use { stream ->
            val content = "state_schema=" + STATE_SCHEMA + "\napp_version=0.7.0-dev\nsaved_at_ms=" +
                System.currentTimeMillis() + "\nbrain_sha256=" + brainHash + "\nlearning_sha256=" + learningHash + "\n"
            stream.write(content.toByteArray(Charsets.UTF_8))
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
