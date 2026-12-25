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
    private const val MAX_PACKAGE_BYTES = 2L * 1024L * 1024L * 1024L
    private const val MAX_MANIFEST_BYTES = 128L * 1024L
    private const val MAX_CURRICULUM_BYTES = 16L * 1024L * 1024L

    fun installedVersion(context: Context): String? =
        File(context.filesDir, "ncul/current-version.txt").takeIf { it.isFile }?.readText()?.trim()

    data class DomainSummary(val title: String, val tracks: List<String>)
    data class TrackDetails(
        val id: String,
        val title: String,
        val description: String,
        val objectives: List<String>,
        val stages: List<String>,
        val levels: List<String>,
        val topics: List<String>,
        val raw: JSONObject
    )
    data class LearningProfile(
        val id: String,
        val title: String,
        val description: String,
        val coverage: String,
        val examplesPerObjective: Int,
        val practiceVariants: Int,
        val independentChecks: Int,
        val delayedRecallChecks: Int,
        val unseenExamples: Int
    )

    private fun installedCurriculum(context: Context): JSONObject? {
        val version = installedVersion(context) ?: return null
        val file = File(context.filesDir, "ncul/versions/$version/curriculum.json")
        if (!file.isFile) return null
        return JSONObject(file.readText(Charsets.UTF_8))
    }

    fun installedDomains(context: Context): List<DomainSummary> {
        return try {
            val root = installedCurriculum(context) ?: return emptyList()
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


    /** Reads the complete package-defined catalog; no subject names are compiled into the APK. */
    fun installedCatalog(context: Context): List<Pair<String, List<TrackDetails>>> {
        return try {
            val domains = installedCurriculum(context)?.optJSONArray("domains") ?: return emptyList()
            (0 until domains.length()).mapNotNull { domainIndex ->
                val domain = domains.optJSONObject(domainIndex) ?: return@mapNotNull null
                val tracks = domain.optJSONArray("tracks") ?: org.json.JSONArray()
                val parsedTracks = (0 until tracks.length()).mapNotNull { trackIndex ->
                    val track = tracks.optJSONObject(trackIndex) ?: return@mapNotNull null
                    fun strings(key: String): List<String> {
                        val array = track.optJSONArray(key) ?: return emptyList()
                        return (0 until array.length()).mapNotNull { array.optString(it).takeIf { value -> value.isNotBlank() } }
                    }
                    val stagesArray = track.optJSONArray("stages")
                    val stages = if (stagesArray == null) emptyList() else (0 until stagesArray.length()).mapNotNull { i ->
                        stagesArray.optJSONObject(i)?.optString("title")?.takeIf(String::isNotBlank)
                    }
                    TrackDetails(
                        id = track.optString("id"),
                        title = track.optString("title", "Без названия"),
                        description = track.optString("description"),
                        objectives = strings("objectives"),
                        stages = stages,
                        levels = strings("levels"),
                        topics = strings("topics"),
                        raw = JSONObject(track.toString())
                    )
                }
                domain.optString("title", "Раздел") to parsedTracks
            }
        } catch (_: Exception) { emptyList() }
    }

    /** Package-declared media resources available to lessons. Paths never escape the installed version. */
    fun installedTeacherModel(context: Context): JSONObject? {
        return try {
            val version = installedVersion(context) ?: return null
            val root = File(context.filesDir, "ncul/versions/$version")
            val manifest = JSONObject(File(root, "program.json").readText(Charsets.UTF_8))
            val descriptor = manifest.optJSONObject("teacher_model") ?: return null
            val relative = descriptor.optString("path")
            if (!relative.startsWith("teacher_model/") || relative.contains("..")) return null
            val file = File(root, relative)
            if (!file.isFile || !file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())) return null
            if (!sha256(file).equals(descriptor.optString("sha256"), true)) return null
            JSONObject(file.readText(Charsets.UTF_8)).takeIf {
                it.optString("model_id") == descriptor.optString("id") &&
                    it.optString("purpose") == "select_next_pedagogical_action_only"
            }
        } catch (_: Exception) { null }
    }

    /** Returns the installed package's signed-off NCIP rules as data for Qwen prompts. */
    fun installedImpulseInstructions(context: Context): String? = runCatching {
        val version = installedVersion(context) ?: return null
        val root = File(context.filesDir, "ncul/versions/$version").canonicalFile
        val file = File(root, "runtime/impulse_protocol.json").canonicalFile
        require(file.toPath().startsWith(root.toPath()) && file.isFile && file.length() in 2..65536)
        file.readText(Charsets.UTF_8)
    }.getOrNull()

    /** Trusted Python runtime files delivered by NCUL; the app must use a compatible host adapter. */
    fun installedRuntimeAssets(context: Context): List<JSONObject> {
        return try {
            val version = installedVersion(context) ?: return emptyList()
            val root = File(context.filesDir, "ncul/versions/$version")
            val manifest = JSONObject(File(root, "program.json").readText(Charsets.UTF_8))
            val items = manifest.optJSONArray("runtime_files") ?: return emptyList()
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val relative = item.optString("path")
                if (!relative.startsWith("runtime/") || relative.contains("..")) return@mapNotNull null
                val file = File(root, relative)
                if (!file.isFile || !file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())) return@mapNotNull null
                if (!sha256(file).equals(item.optString("sha256"), true) || item.optLong("size", -1L) != file.length()) return@mapNotNull null
                JSONObject(item.toString()).put("absolute_path", file.absolutePath)
            }
        } catch (_: Exception) { emptyList() }
    }

    /** Model weights are data assets; loading requires a compatible, trusted runtime adapter. */
    fun installedModelAssets(context: Context): List<JSONObject> {
        return try {
            val version = installedVersion(context) ?: return emptyList()
            val root = File(context.filesDir, "ncul/versions/$version")
            val manifest = JSONObject(File(root, "program.json").readText(Charsets.UTF_8))
            val items = manifest.optJSONArray("model_assets") ?: return emptyList()
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val relative = item.optString("path")
                if (!relative.startsWith("models/") || relative.contains("..")) return@mapNotNull null
                val file = File(root, relative)
                if (!file.isFile || !file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())) return@mapNotNull null
                if (!sha256(file).equals(item.optString("sha256"), true)) return@mapNotNull null
                JSONObject(item.toString())
                    .put("absolute_path", file.absolutePath)
                    .put("runtime_status", "requires_compatible_adapter")
            }
        } catch (_: Exception) { emptyList() }
    }

    /** Package-declared delivery mode; absent metadata defaults to text-first for compatibility. */
    fun learningMode(context: Context, trackId: String): JSONObject? {
        return try {
            val track = installedCatalog(context).flatMap { it.second }.firstOrNull { it.id == trackId } ?: return null
            track.raw.optJSONObject("learning_mode")?.let { JSONObject(it.toString()) }
                ?: JSONObject().put("strategy", "text_first").put("initial_mode", "text")
        } catch (_: Exception) { null }
    }

    fun installedMedia(context: Context): List<JSONObject> {
        return try {
            val version = installedVersion(context) ?: return emptyList()
            val root = File(context.filesDir, "ncul/versions/$version")
            val manifest = JSONObject(File(root, "program.json").readText(Charsets.UTF_8))
            val items = manifest.optJSONArray("media_files") ?: return emptyList()
            (0 until items.length()).mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val relative = item.optString("path")
                if (!relative.startsWith("media/") || relative.contains("..")) return@mapNotNull null
                val file = File(root, relative)
                if (!file.isFile || !file.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())) return@mapNotNull null
                JSONObject(item.toString()).put("absolute_path", file.absolutePath)
            }
        } catch (_: Exception) { emptyList() }
    }

    fun resolveInstalledMedia(context: Context, relativePath: String): File? {
        if (!relativePath.startsWith("media/") || relativePath.contains("..")) return null
        val version = installedVersion(context) ?: return null
        val root = File(context.filesDir, "ncul/versions/$version")
        val file = File(root, relativePath)
        return file.takeIf {
            it.isFile && it.canonicalFile.toPath().startsWith(root.canonicalFile.toPath())
        }
    }

    fun selectedTrackIds(context: Context, networkId: String): Set<String> {
        val safeNetwork = networkId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val file = File(context.filesDir, "ncul/selected-tracks/$safeNetwork.json")
        return runCatching {
            val array = org.json.JSONArray(file.readText(Charsets.UTF_8))
            (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }.toSet()
        }.getOrDefault(emptySet())
    }

    fun saveSelectedTrackIds(context: Context, networkId: String, trackIds: Set<String>): Boolean {
        val validIds = installedCatalog(context).flatMap { it.second }.map { it.id }.toSet()
        if (trackIds.any { it !in validIds }) return false
        val safeNetwork = networkId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return runCatching {
            val directory = File(context.filesDir, "ncul/selected-tracks")
            check(directory.mkdirs() || directory.isDirectory)
            val file = File(directory, "$safeNetwork.json")
            val temp = File(directory, "$safeNetwork.tmp")
            val array = org.json.JSONArray()
            trackIds.sorted().forEach(array::put)
            FileOutputStream(temp).use { output ->
                output.write((array.toString() + "\n").toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun installedLearningProfiles(context: Context): List<LearningProfile> {
        return try {
            val profiles = installedCurriculum(context)
                ?.optJSONObject("learning_profiles")?.optJSONArray("profiles") ?: return emptyList()
            (0 until profiles.length()).mapNotNull { index ->
                val item = profiles.optJSONObject(index) ?: return@mapNotNull null
                LearningProfile(
                    id = item.optString("id"),
                    title = item.optString("title"),
                    description = item.optString("description"),
                    coverage = item.optString("coverage"),
                    examplesPerObjective = item.optInt("examples_per_objective", 1),
                    practiceVariants = item.optInt("practice_variants", 1),
                    independentChecks = item.optInt("independent_checks", 1),
                    delayedRecallChecks = item.optInt("delayed_recall_checks", 1),
                    unseenExamples = item.optInt("unseen_examples", 1)
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    /** Profile choice is persistent per neural-network identity and curriculum track. */
    fun selectedLearningProfile(context: Context, networkId: String, trackId: String): String? {
        val safeNetwork = networkId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val safeTrack = trackId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val file = File(context.filesDir, "ncul/learning-profiles/$safeNetwork/$safeTrack.txt")
        return file.takeIf { it.isFile }?.readText(Charsets.UTF_8)?.trim()?.takeIf { it.isNotBlank() }
    }

    fun saveLearningProfile(context: Context, networkId: String, trackId: String, profileId: String): Boolean {
        if (installedLearningProfiles(context).none { it.id == profileId }) return false
        val safeNetwork = networkId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val safeTrack = trackId.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return runCatching {
            val directory = File(context.filesDir, "ncul/learning-profiles/$safeNetwork")
            check(directory.mkdirs() || directory.isDirectory)
            val target = File(directory, "$safeTrack.txt")
            val temp = File(directory, "$safeTrack.tmp")
            FileOutputStream(temp).use { output ->
                output.write((profileId + "\n").toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun installFrom(context: Context, uri: Uri): InstallResult {
        val root = File(context.filesDir, "ncul")
        val staging = File(root, "staging-${System.currentTimeMillis()}")
        if (!staging.mkdirs()) return InstallResult(false, "Не удалось создать временную папку установки.")
        return try {
            var total = 0L
            val seen = mutableSetOf<String>()
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalArgumentException("Не удалось открыть выбранный файл.")
            input.use { source ->
                val buffered = source.buffered()
                val magic = ByteArray(8)
                require(buffered.read(magic) == magic.size &&
                    magic.contentEquals("NCULPKG1".toByteArray(Charsets.US_ASCII))) {
                    "Это не файл NCUL. Выбери обучающий пакет с расширением .ncul."
                }
                ZipInputStream(buffered).use { zip ->
                    var entryCount = 0
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.isDirectory) { zip.closeEntry(); continue }
                        entryCount++
                        require(entryCount <= 500) { "В архиве слишком много файлов." }
                        val name = entry.name.replace('\\', '/')
                        require(!name.startsWith("/") && !name.contains(":") &&
                            name.split('/').none { it.isBlank() || it == "." || it == ".." }) {
                            "В архиве обнаружен небезопасный путь: $name"
                        }
                        val isRootFile = name == "program.json" || name == "curriculum.json"
                        val isMedia = name.startsWith("media/")
                        val isTeacher = name.startsWith("teacher_model/")
                        val isModel = name.startsWith("models/")
                        val isDataset = name.startsWith("datasets/")
                        val isResource = name.startsWith("resources/")
                        val isRuntime = name.startsWith("runtime/")
                        require(isRootFile || isMedia || isTeacher || isModel || isDataset || isResource || isRuntime) {
                            "Неизвестный тип файла в NCUL: $name"
                        }
                        require(seen.add(name)) { "В архиве повторяется файл $name." }
                        val limit = when (name) {
                            "program.json" -> MAX_MANIFEST_BYTES
                            "curriculum.json" -> MAX_CURRICULUM_BYTES
                            else -> 1536L * 1024L * 1024L
                        }
                        val target = File(staging, name)
                        val canonicalRoot = staging.canonicalFile
                        require(target.canonicalFile.toPath().startsWith(canonicalRoot.toPath())) {
                            "Недопустимый путь файла: $name"
                        }
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var written = 0L
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                total += count
                                written += count
                                require(total <= MAX_PACKAGE_BYTES && written <= limit) {
                                    "Архив превышает допустимый размер."
                                }
                                output.write(buffer, 0, count)
                            }
                            output.fd.sync()
                        }
                        zip.closeEntry()
                    }
                }
            }
            require(seen.containsAll(setOf("program.json", "curriculum.json"))) {
                "В архиве должны быть program.json и curriculum.json."
            }
            val manifest = JSONObject(File(staging, "program.json").readText(Charsets.UTF_8))
            require(manifest.optInt("schema_version", -1) == 1) { "Неподдерживаемая схема NCUL." }
            require(manifest.optString("id") == "org.neurocore.ncul") {
                "Это не пакет NeuroCore Universal Learning."
            }
            val version = manifest.optString("version")
            require(version.matches(Regex("""[0-9]+\.[0-9]+\.[0-9]+"""))) { "Некорректная версия программы." }
            val appVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName
                .orEmpty().substringBefore('-')
            require(compareVersion(appVersion, manifest.optString("minimum_app_version")) >= 0) {
                "Эта версия NCUL требует более новую версию NeuroCore."
            }
            val curriculumFile = File(staging, "curriculum.json")
            val expected = manifest.optString("curriculum_sha256")
            val actual = sha256(curriculumFile)
            require(expected.matches(Regex("[a-fA-F0-9]{64}")) && expected.equals(actual, true)) {
                "Контрольная сумма учебного плана не совпадает."
            }

            val declared = manifest.optJSONArray("media_files") ?: org.json.JSONArray()
            require(declared.length() <= 200) { "В пакете слишком много мультимедийных ресурсов." }
            val declaredPaths = mutableSetOf<String>()
            for (i in 0 until declared.length()) {
                val item = declared.optJSONObject(i) ?: throw IllegalArgumentException("Некорректное описание медиафайла.")
                val relativePath = item.optString("path")
                require(relativePath.startsWith("media/") && !relativePath.contains("..") &&
                    relativePath.split('/').none { it.isBlank() }) {
                    "Недопустимый путь медиафайла: $relativePath"
                }
                require(declaredPaths.add(relativePath)) { "Медиафайл объявлен повторно: $relativePath" }
                require(item.optString("media_type") in setOf("image/jpeg", "image/png", "image/webp", "video/mp4", "audio/mpeg", "audio/wav", "audio/ogg", "audio/mp4")) {
                    "Неподдерживаемый тип медиафайла: $relativePath"
                }
                val asset = File(staging, relativePath)
                require(asset.isFile && asset.canonicalFile.toPath().startsWith(staging.canonicalFile.toPath())) {
                    "В пакете отсутствует медиафайл $relativePath."
                }
                require(item.optString("sha256").equals(sha256(asset), true)) {
                    "Контрольная сумма медиафайла $relativePath не совпадает."
                }
                require(item.optLong("size", -1L) == asset.length()) {
                    "Размер медиафайла $relativePath не совпадает."
                }
            }
            val packedMediaPaths = seen.filter { it.startsWith("media/") }.toSet()
            require(packedMediaPaths == declaredPaths) {
                "Список медиафайлов в манифесте не совпадает с содержимым архива."
            }

            val modelAssets = manifest.optJSONArray("model_assets") ?: org.json.JSONArray()
            require(modelAssets.length() <= 100) { "В пакете слишком много моделей." }
            val declaredModelPaths = mutableSetOf<String>()
            for (i in 0 until modelAssets.length()) {
                val item = modelAssets.optJSONObject(i) ?: throw IllegalArgumentException("Некорректное описание модели.")
                val relativePath = item.optString("path")
                require(relativePath.startsWith("models/") && !relativePath.contains("..") &&
                    relativePath.split('/').none { it.isBlank() }) { "Недопустимый путь модели: $relativePath" }
                require(declaredModelPaths.add(relativePath)) { "Модель объявлена повторно: $relativePath" }
                require(item.optString("format") in setOf("gguf", "onnx", "tflite", "safetensors", "pytorch", "binary", "unknown")) {
                    "Неизвестный формат модели: $relativePath"
                }
                val asset = File(staging, relativePath)
                require(asset.isFile && asset.canonicalFile.toPath().startsWith(staging.canonicalFile.toPath())) {
                    "В пакете отсутствует модель $relativePath."
                }
                require(item.optString("sha256").equals(sha256(asset), true) && item.optLong("size", -1L) == asset.length()) {
                    "Контрольная сумма или размер модели $relativePath не совпадает."
                }
            }
            require(seen.filter { it.startsWith("models/") }.toSet() == declaredModelPaths) {
                "Список моделей в манифесте не совпадает с содержимым архива."
            }

            val resourceAssets = manifest.optJSONArray("resource_files") ?: org.json.JSONArray()
            require(resourceAssets.length() <= 500) { "В пакете слишком много дополнительных ресурсов." }
            val declaredResourcePaths = mutableSetOf<String>()
            for (i in 0 until resourceAssets.length()) {
                val item = resourceAssets.optJSONObject(i) ?: throw IllegalArgumentException("Некорректное описание ресурса.")
                val relativePath = item.optString("path")
                require((relativePath.startsWith("datasets/") || relativePath.startsWith("resources/") ||
                    relativePath.startsWith("teacher_model/")) && !relativePath.contains("..")) {
                    "Недопустимый путь ресурса: $relativePath"
                }
                require(declaredResourcePaths.add(relativePath)) { "Ресурс объявлен повторно: $relativePath" }
                val asset = File(staging, relativePath)
                require(asset.isFile && asset.canonicalFile.toPath().startsWith(staging.canonicalFile.toPath()) &&
                    item.optString("sha256").equals(sha256(asset), true) &&
                    item.optLong("size", -1L) == asset.length()) {
                    "Ресурс отсутствует или повреждён: $relativePath"
                }
            }
            require(seen.filter { it.startsWith("datasets/") || it.startsWith("resources/") }.toSet()
                .plus(seen.filter { it.startsWith("teacher_model/") }.toSet()) == declaredResourcePaths) {
                "Список дополнительных ресурсов не совпадает с содержимым архива."
            }

            val runtimeAssets = manifest.optJSONArray("runtime_files") ?: org.json.JSONArray()
            require(runtimeAssets.length() <= 100) { "В пакете слишком много файлов среды выполнения." }
            val declaredRuntimePaths = mutableSetOf<String>()
            for (i in 0 until runtimeAssets.length()) {
                val item = runtimeAssets.optJSONObject(i) ?: throw IllegalArgumentException("Некорректное описание файла среды выполнения.")
                val relativePath = item.optString("path")
                require(relativePath.startsWith("runtime/") && !relativePath.contains("..") &&
                    relativePath.split('/').none { it.isBlank() }) {
                    "Недопустимый путь файла среды выполнения: $relativePath"
                }
                require(declaredRuntimePaths.add(relativePath)) { "Файл среды выполнения объявлен повторно: $relativePath" }
                val asset = File(staging, relativePath)
                require(asset.isFile && asset.canonicalFile.toPath().startsWith(staging.canonicalFile.toPath()) &&
                    item.optString("sha256").equals(sha256(asset), true) &&
                    item.optLong("size", -1L) == asset.length()) {
                    "Файл среды выполнения отсутствует или повреждён: $relativePath"
                }
            }
            require(seen.filter { it.startsWith("runtime/") }.toSet() == declaredRuntimePaths) {
                "Список файлов среды выполнения не совпадает с содержимым архива."
            }

            val teacher = manifest.optJSONObject("teacher_model")
            if (teacher != null && teacher.has("path")) {
                val teacherPath = teacher.optString("path")
                require(teacherPath.startsWith("teacher_model/") && !teacherPath.contains("..")) {
                    "Недопустимый путь модели-учителя."
                }
                val modelFile = File(staging, teacherPath)
                if (modelFile.isFile) {
                    require(teacher.optString("sha256").equals(sha256(modelFile), true)) {
                        "Контрольная сумма модели-учителя не совпадает."
                    }
                } else require(!teacher.optBoolean("required", false)) {
                    "Обязательная модель-учитель отсутствует в пакете."
                }
            }

            val versionRoot = File(root, "versions/$version")
            if (versionRoot.exists()) {
                val existingCurriculum = File(versionRoot, "curriculum.json")
                require(existingCurriculum.isFile && sha256(existingCurriculum).equals(expected, true)) {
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
            InstallResult(true, "NCUL $version проверена и установлена вместе с медиафайлами. Нейронные знания не изменялись.", version)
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
