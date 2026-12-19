package org.neurocore.app

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Verifies and stages a user-selected NCUL ZIP without executing package code. */
object NculPackageManager {
    data class InstallResult(val success: Boolean, val message: String, val version: String? = null)
    private const val MAX_PACKAGE_BYTES = 32L * 1024L * 1024L
    private const val MAX_MANIFEST_BYTES = 128L * 1024L
    private const val MAX_CURRICULUM_BYTES = 16L * 1024L * 1024L

    fun installedVersion(context: Context): String? =
        File(context.filesDir, "ncul/current-version.txt").takeIf { it.isFile }?.readText()?.trim()

    data class DomainSummary(val title: String, val tracks: List<String>)

    fun installedDomains(context: Context): List<DomainSummary> {
        return try {
            val version = installedVersion(context) ?: return emptyList()
            val file = File(context.filesDir, "ncul/versions/$version/curriculum.json")
            if (!file.isFile) return emptyList()
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val domains = root.optJSONArray("domains") ?: return emptyList()
            (0 until domains.length()).mapNotNull { index ->
                val domain = domains.optJSONObject(index) ?: return@mapNotNull null
                val tracks = domain.optJSONArray("tracks") ?: org.json.JSONArray()
                DomainSummary(domain.optString("title", "Раздел"), (0 until tracks.length()).mapNotNull { trackIndex ->
                    tracks.optJSONObject(trackIndex)?.optString("title")?.takeIf { it.isNotBlank() }
                })
            }
        } catch (_: Exception) { emptyList() }
    }

    fun installFrom(context: Context, uri: Uri): InstallResult {
        val root = File(context.filesDir, "ncul")
        val staging = File(root, "staging-${System.currentTimeMillis()}")
        if (!staging.mkdirs()) return InstallResult(false, "Не удалось создать временную папку установки.")
        return try {
            var total = 0L
            val allowed = setOf("program.json", "curriculum.json")
            val seen = mutableSetOf<String>()
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalArgumentException("Не удалось открыть выбранный файл.")
            input.use { source ->
                val buffered = source.buffered()
                val magic = ByteArray(8)
                require(buffered.read(magic) == magic.size && magic.contentEquals("NCULPKG1".toByteArray(Charsets.US_ASCII))) {
                    "Это не файл NCUL. Выбери обучающий пакет с расширением .ncul."
                }
                ZipInputStream(buffered).use { zip ->
                    var entryCount = 0
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory) { zip.closeEntry(); continue }
                        entryCount++
                        require(entryCount <= 200) { "В архиве слишком много файлов." }
                        // Accept a repository source ZIP: only the two package files are installed.
                        // All other entries are drained under a strict expanded-size limit and ignored.
                        val name = entry.name.substringAfterLast('/')
                        val keep = name in allowed
                        if (keep) require(seen.add(name)) { "В архиве повторяется файл $name." }
                        val limit = if (name == "program.json") MAX_MANIFEST_BYTES else MAX_CURRICULUM_BYTES
                        val target = if (keep) File(staging, name) else null
                        val output = target?.let { FileOutputStream(it) }
                        try {
                            val buffer = ByteArray(64 * 1024)
                            var written = 0L
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                total += count
                                written += count
                                require(total <= MAX_PACKAGE_BYTES && (!keep || written <= limit)) {
                                    "Архив превышает допустимый размер."
                                }
                                output?.write(buffer, 0, count)
                            }
                            output?.fd?.sync()
                        } finally {
                            output?.close()
                        }
                        zip.closeEntry()
                    }
                }
            }
            require(seen.containsAll(allowed)) { "В архиве должны быть program.json и curriculum.json." }
            val manifest = JSONObject(File(staging, "program.json").readText(Charsets.UTF_8))
            require(manifest.optInt("schema_version", -1) == 1) { "Неподдерживаемая схема NCUL." }
            require(manifest.optString("id") == "org.neurocore.ncul") { "Это не пакет NeuroCore Universal Learning." }
            val version = manifest.optString("version")
            require(version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+"))) { "Некорректная версия программы." }
            val appVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName
                .orEmpty().substringBefore('-')
            require(compareVersion(appVersion, manifest.optString("minimum_app_version")) >= 0) {
                "Эта версия NCUL требует более новую версию NeuroCore."
            }
            val expected = manifest.optString("curriculum_sha256")
            val actual = sha256(File(staging, "curriculum.json"))
            require(expected.matches(Regex("[a-fA-F0-9]{64}")) && expected.equals(actual, true)) {
                "Контрольная сумма учебного плана не совпадает."
            }
            val versionRoot = File(root, "versions/$version")
            if (versionRoot.exists()) {
                val existingManifest = File(versionRoot, "program.json")
                val existingCurriculum = File(versionRoot, "curriculum.json")
                require(existingManifest.isFile && existingCurriculum.isFile && sha256(existingCurriculum).equals(expected, true)) {
                    "Уже установленная версия $version повреждена."
                }
                staging.deleteRecursively()
            } else {
                versionRoot.parentFile?.mkdirs()
                check(staging.renameTo(versionRoot)) { "Не удалось сохранить пакет версии $version." }
            }
            val pointer = File(root, "current-version.txt")
            val tempPointer = File(root, "current-version.tmp")
            FileOutputStream(tempPointer).use { out ->
                out.write((version + "\n").toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (pointer.exists()) pointer.copyTo(File(root, "previous-version.txt"), overwrite = true)
            check(tempPointer.renameTo(pointer)) { "Пакет сохранён, но не удалось обновить указатель версии." }
            InstallResult(true, "NCUL $version проверена и установлена. Нейронные знания не изменялись.", version)
        } catch (error: Exception) {
            staging.deleteRecursively()
            InstallResult(false, error.message ?: "Не удалось установить обучающую программу.")
        }
    }

    private fun compareVersion(left: String, right: String): Int {
        val a = left.split('.').map { it.toIntOrNull() ?: 0 }
        val b = right.split('.').map { it.toIntOrNull() ?: 0 }
        for (index in 0 until 3) {
            val difference = (a.getOrElse(index) { 0 }).compareTo(b.getOrElse(index) { 0 })
            if (difference != 0) return difference
        }
        return 0
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
