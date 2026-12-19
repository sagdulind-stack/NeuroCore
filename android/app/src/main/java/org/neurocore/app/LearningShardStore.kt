package org.neurocore.app

import android.content.Context
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/**
 * Append-only chunk store for learned material, separate from the compact live
 * neural checkpoint. It never silently evicts learning records.
 *
 * The 90 GiB ceiling is a logical maximum; actual writes are also limited by
 * available filesystem space. Records are committed only after every chunk and
 * the manifest have been fsynced and atomically renamed.
 */
object LearningShardStore {
    const val MAX_BYTES: Long = 90L * 1024L * 1024L * 1024L
    const val SHARD_BYTES: Int = 64 * 1024 * 1024
    private const val MAGIC = 0x4E435348 // NCSH
    private const val VERSION = 2

    data class Record(val id: String, val size: Long, val chunks: Int, val sha256: String, val kind: String = "blob")

    private fun root(context: Context) = File(ModelProfileStore.storageRoot(context), "learning-shards").apply { mkdirs() }
    private fun manifest(context: Context) = File(root(context), "manifest.bin")

    private fun isChunkFile(name: String): Boolean =
        name.endsWith(".shard") || (name.endsWith(".tmp") && !name.startsWith("manifest"))

    @Synchronized
    fun usedBytes(context: Context): Long = root(context).listFiles { _, name -> isChunkFile(name) }?.sumOf { it.length() } ?: 0L

    @Synchronized
    fun records(context: Context): List<Record> = readRecords(context)

    @Synchronized
    fun hasAnyShardFiles(context: Context): Boolean =
        root(context).listFiles { _, name -> isChunkFile(name) }?.isNotEmpty() == true

    @Synchronized
    fun hasOrphanedShardFiles(context: Context): Boolean {
        val records = readRecords(context)
        val known = records.mapTo(HashSet()) { it.id }
        return root(context).listFiles { _, name -> isChunkFile(name) }?.any { file ->
            !file.name.startsWith("manifest") && file.name.substringBefore('.') !in known
        } == true
    }

    @Synchronized
    fun latestRecord(context: Context, kind: String): Record? = readRecords(context).lastOrNull { it.kind == kind }

    @Synchronized
    fun append(context: Context, input: InputStream, kind: String = "blob"): Record {
        require(kind.matches(Regex("[a-z0-9._-]{1,48}"))) { "Некорректный тип записи обучения." }
        val dir = root(context)
        val current = readRecords(context)
        // Count every shard file, including orphaned chunks left by a process
        // death before manifest publication. Never undercount the quota.
        // The 90 GiB quota remains app-wide even though each model has its own archive.
        val used = ModelProfileStore.profiles(context).sumOf { profile ->
            File(ModelProfileStore.storageRoot(context, profile.id), "learning-shards")
                .listFiles { _, name -> isChunkFile(name) }?.sumOf { it.length() } ?: 0L
        }
        val id = UUID.randomUUID().toString()
        val digest = MessageDigest.getInstance("SHA-256")
        val created = mutableListOf<File>()
        var total = 0L
        var chunkIndex = 0
        // Stream 64 MiB logical shards through a 1 MiB working buffer. This
        // avoids a large transient allocation while Qwen is resident in RAM.
        val buffer = ByteArray(1024 * 1024)
        try {
            BufferedInputStream(input).use { source ->
                var eof = false
                while (!eof) {
                    val temp = File(dir, "$id.$chunkIndex.tmp")
                    var chunkBytes = 0
                    try {
                        FileOutputStream(temp).use { output ->
                            while (chunkBytes < SHARD_BYTES) {
                                val wanted = minOf(buffer.size, SHARD_BYTES - chunkBytes)
                                val count = source.read(buffer, 0, wanted)
                                if (count < 0) {
                                    eof = true
                                    break
                                }
                                if (count == 0) continue
                                if (total > MAX_BYTES - count || used > MAX_BYTES - total - count)
                                    throw IllegalStateException("Достигнут лимит обучения 90 ГБ.")
                                val free = dir.usableSpace
                                if (free < count.toLong() + 16L * 1024L * 1024L)
                                    throw IllegalStateException("Недостаточно свободного места для безопасной записи.")
                                digest.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                                total += count
                                chunkBytes += count
                            }
                            output.fd.sync()
                        }
                        if (chunkBytes == 0) {
                            temp.delete()
                            break
                        }
                        val target = File(dir, "$id.$chunkIndex.shard")
                        if (!temp.renameTo(target))
                            throw IllegalStateException("Не удалось атомарно сохранить фрагмент обучения.")
                        created += target
                        chunkIndex++
                        if (chunkBytes < SHARD_BYTES) break
                    } catch (failure: Throwable) {
                        temp.delete()
                        throw failure
                    }
                }
            }
            if (total == 0L) throw IllegalArgumentException("Пустая запись обучения.")
            val record = Record(id, total, chunkIndex, digest.digest().joinToString("") { "%02x".format(it) }, kind)
            writeRecords(context, current + record)
            return record
        } catch (failure: Throwable) {
            created.forEach { it.delete() }
            throw failure
        } finally {
            buffer.fill(0)
        }
    }

    @Synchronized
    fun openRecord(context: Context, id: String): InputStream {
        require(id.matches(Regex("[0-9a-fA-F-]{36}"))) { "Некорректный идентификатор." }
        val record = readRecords(context).firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Запись обучения не найдена.")
        return java.io.SequenceInputStream(java.util.Collections.enumeration(
            (0 until record.chunks).map { FileInputStream(File(root(context), "$id.$it.shard")) }
        ))
    }

    @Synchronized
    fun verify(context: Context, id: String): Boolean {
        return try {
            val record = readRecords(context).firstOrNull { it.id == id } ?: return false
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            val bytes = ByteArray(1024 * 1024)
            try {
                openRecord(context, id).use { stream ->
                    while (true) {
                        val n = stream.read(bytes)
                        if (n < 0) break
                        digest.update(bytes, 0, n)
                        size += n
                    }
                }
            } finally {
                bytes.fill(0)
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            size == record.size && hash == record.sha256
        } catch (_: Exception) {
            false
        }
    }

    private fun readRecords(context: Context): List<Record> {
        val primary = manifest(context)
        val previous = File(root(context), "manifest.previous")
        val candidates = listOf(primary, previous).filter { it.isFile }
        if (candidates.isEmpty()) return emptyList()
        var lastFailure: Exception? = null
        for (file in candidates) {
            try {
                return DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                    require(input.readInt() == MAGIC) { "Повреждён манифест обучения." }
                    val version = input.readInt()
                    require(version in 1..VERSION) { "Неподдерживаемая версия манифеста обучения." }
                    val count = input.readInt()
                    require(count in 0..1_000_000) { "Некорректное число записей обучения." }
                    val result = ArrayList<Record>(count)
                    repeat(count) {
                        val id = input.readUTF()
                        val size = input.readLong()
                        val chunks = input.readInt()
                        val hash = input.readUTF()
                        val kind = if (version >= 2) input.readUTF() else "blob"
                        require(id.matches(Regex("[0-9a-fA-F-]{36}")) && size in 1..MAX_BYTES &&
                            chunks in 1..2048 && size > (chunks - 1).toLong() * SHARD_BYTES &&
                            size <= chunks.toLong() * SHARD_BYTES &&
                            hash.matches(Regex("[0-9a-f]{64}")) &&
                            kind.matches(Regex("[a-z0-9._-]{1,48}"))) {
                            "Некорректная запись манифеста."
                        }
                        result += Record(id, size, chunks, hash, kind)
                    }
                    require(input.read() == -1) { "В манифесте есть лишние данные." }
                    result
                }
            } catch (failure: Exception) {
                lastFailure = failure
            }
        }
        throw IllegalStateException("Основной и резервный манифесты обучения повреждены.", lastFailure)
    }

    private fun writeManifestFile(file: File, records: List<Record>) {
        DataOutputStream(FileOutputStream(file).buffered()).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(VERSION)
            output.writeInt(records.size)
            records.forEach {
                output.writeUTF(it.id)
                output.writeLong(it.size)
                output.writeInt(it.chunks)
                output.writeUTF(it.sha256)
                output.writeUTF(it.kind)
            }
            output.flush()
        }
        FileOutputStream(file, true).use { it.fd.sync() }
    }

    private fun writeRecords(context: Context, records: List<Record>) {
        val dir = root(context)
        val temp = File(dir, "manifest.tmp")
        val backupTemp = File(dir, "manifest.previous.tmp")
        val target = manifest(context)
        val backup = File(dir, "manifest.previous")
        writeManifestFile(temp, records)
        writeManifestFile(backupTemp, records.dropLast(1))
        Files.move(backupTemp.toPath(), backup.toPath(),
            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        // The old primary remains intact until the new, fsynced manifest is
        // atomically moved into place; the previous record list is already durable.
        Files.move(temp.toPath(), target.toPath(),
            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
