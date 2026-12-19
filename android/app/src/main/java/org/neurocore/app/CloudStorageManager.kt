package org.neurocore.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class NeuroCloudProvider(val title: String, val preferenceKey: String) {
    GOOGLE_DRIVE("Google Drive", "google_drive"),
    YANDEX_DISK("Яндекс Диск", "yandex_disk"),
    ONEDRIVE("Microsoft OneDrive", "microsoft_onedrive")
}

/**
 * Uses Android's Storage Access Framework so the provider performs its own
 * account sign-in. OAuth secrets are never stored in NeuroCore.
 */
object CloudStorageManager {
    private const val PREFS = "neurocore_cloud_storage_v1"

    fun connectedUri(context: Context, provider: NeuroCloudProvider): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("tree_${provider.preferenceKey}", null)?.let(Uri::parse)

    fun connect(context: Context, provider: NeuroCloudProvider, uri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("tree_${provider.preferenceKey}", uri.toString()).commit()
    }

    fun disconnect(context: Context, provider: NeuroCloudProvider) {
        val uri = connectedUri(context, provider)
        if (uri != null) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    uri,
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("tree_${provider.preferenceKey}").commit()
    }

    fun connectedProviders(context: Context): List<NeuroCloudProvider> =
        NeuroCloudProvider.values().filter { connectedUri(context, it) != null }

    /** Creates a complete, streamed archive of the active model profile. */
    fun backupTo(context: Context, provider: NeuroCloudProvider): String {
        val tree = connectedUri(context, provider)
            ?: return "${provider.title}: диск не подключён."
        var created: Uri? = null
        return try {
            val documentId = DocumentsContract.getTreeDocumentId(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
            val profileId = ModelProfileStore.activeId(context)
            val fileName = "NeuroCore-$profileId-${System.currentTimeMillis()}.ncbak"
            created = DocumentsContract.createDocument(
                context.contentResolver, parent, "application/octet-stream", fileName
            ) ?: return "${provider.title}: облачный провайдер не создал файл."
            exportProfile(context, created)
            "${provider.title}: резервная копия профиля «$profileId» загружена."
        } catch (error: Exception) {
            created?.let { runCatching { DocumentsContract.deleteDocument(context.contentResolver, it) } }
            "${provider.title}: ошибка синхронизации — ${error.message ?: "неизвестная ошибка"}."
        }
    }

    private fun exportProfile(context: Context, destination: Uri) {
        val root = ModelProfileStore.storageRoot(context).canonicalFile
        require(root.isDirectory) { "Папка данных модели не найдена." }
        val files = root.walkTopDown().filter { file ->
            if (!file.isFile) return@filter false
            val canonical = file.canonicalFile
            canonical.path.startsWith(root.path + File.separator) &&
                !file.name.endsWith(".tmp") && !file.name.endsWith(".part")
        }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }.toList()
        require(files.isNotEmpty()) { "В профиле пока нет файлов для резервной копии." }

        val manifest = StringBuilder()
        val raw = context.contentResolver.openOutputStream(destination, "wt")
            ?: throw IllegalStateException("Не удалось открыть облачный файл для записи.")
        ZipOutputStream(BufferedOutputStream(raw, 256 * 1024)).use { zip ->
            val buffer = ByteArray(256 * 1024)
            for (file in files) {
                val relative = file.relativeTo(root).invariantSeparatorsPath
                require(!relative.startsWith("/") && !relative.split('/').any { it == ".." }) {
                    "Недопустимый путь внутри профиля."
                }
                val digest = MessageDigest.getInstance("SHA-256")
                zip.putNextEntry(ZipEntry("profile/$relative"))
                FileInputStream(file).use { input ->
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                        zip.write(buffer, 0, count)
                    }
                }
                zip.closeEntry()
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                manifest.append(hash).append("  ").append(relative).append('\n')
            }
            val info = (
                "format=neurocore-profile-backup-v1\n" +
                    "profile_id=${ModelProfileStore.activeId(context)}\n" +
                    "created_at_ms=${System.currentTimeMillis()}\n" +
                    "file_count=${files.size}\n" +
                    "sha256_manifest_begin\n" + manifest
                ).toByteArray(Charsets.UTF_8)
            zip.putNextEntry(ZipEntry("backup-manifest.txt"))
            zip.write(info)
            zip.closeEntry()
            zip.finish()
        }
    }
}

@Composable
fun CloudStorageScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Подключи один или несколько облачных дисков. Вход выполняется через системный выбор папки Android.") }
    var syncing by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    val googlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { CloudStorageManager.connect(context, NeuroCloudProvider.GOOGLE_DRIVE, uri) }
            .onSuccess { status = "Google Drive подключён через системный поставщик файлов." }
            .onFailure { status = "Не удалось подключить Google Drive: ${it.message}" }
        refresh = !refresh
    }
    val yandexPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { CloudStorageManager.connect(context, NeuroCloudProvider.YANDEX_DISK, uri) }
            .onSuccess { status = "Яндекс Диск подключён через системный поставщик файлов." }
            .onFailure { status = "Не удалось подключить Яндекс Диск: ${it.message}" }
        refresh = !refresh
    }
    val microsoftPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { CloudStorageManager.connect(context, NeuroCloudProvider.ONEDRIVE, uri) }
            .onSuccess { status = "OneDrive подключён через системный поставщик файлов." }
            .onFailure { status = "Не удалось подключить OneDrive: ${it.message}" }
        refresh = !refresh
    }
    val connected = remember(refresh) { CloudStorageManager.connectedProviders(context) }
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Виртуальное облачное хранилище", style = MaterialTheme.typography.titleMedium)
            Text("Подключай несколько провайдеров. NeuroCore создаёт полную резервную копию активного профиля модели в каждом выбранном облаке; исходные локальные данные не удаляются.")
            NeuroCloudProvider.values().forEach { provider ->
                val isConnected = connected.contains(provider)
                Text(
                    "${provider.title}: ${if (isConnected) "подключён" else "не подключён"}",
                    style = MaterialTheme.typography.bodyMedium
                )
                when (provider) {
                    NeuroCloudProvider.GOOGLE_DRIVE -> Button(
                        onClick = { googlePicker.launch(null) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isConnected) "Изменить папку Google Drive" else "Подключить Google Drive") }
                    NeuroCloudProvider.YANDEX_DISK -> Button(
                        onClick = { yandexPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isConnected) "Изменить папку Яндекс Диска" else "Подключить Яндекс Диск") }
                    NeuroCloudProvider.ONEDRIVE -> Button(
                        onClick = { microsoftPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (isConnected) "Изменить папку OneDrive" else "Подключить OneDrive") }
                }
                if (isConnected) {
                    OutlinedButton(
                        onClick = {
                            CloudStorageManager.disconnect(context, provider)
                            refresh = !refresh
                            status = "${provider.title} отключён. Облачные файлы не удалены."
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Отключить ${provider.title}") }
                }
            }
            Button(
                onClick = {
                    if (connected.isEmpty()) {
                        status = "Сначала подключи хотя бы один облачный диск."
                    } else {
                        syncing = true
                        scope.launch {
                            val results = withContext(Dispatchers.IO) {
                                connected.map { CloudStorageManager.backupTo(context, it) }
                            }
                            status = results.joinToString("\n")
                            syncing = false
                        }
                    }
                },
                enabled = !syncing && connected.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (syncing) "Создаю и отправляю резервные копии…" else "Синхронизировать со всеми дисками") }
            if (syncing) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(status, style = MaterialTheme.typography.bodySmall)
            Text(
                "Важно: это резервное копирование полного каталога активной модели с SHA-256 для каждого файла, а не подключение облака как системного диска Android. Автоматическое чтение нейронных данных прямо из облака и восстановление из архива — отдельные функции. Скорость зависит от сети и ограничений провайдера.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
