package org.neurocore.app

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Russian ASR used only to preview utterances in auditory training. */
object RussianSpeechRecognition {
    private const val MODEL_REVISION = "a6039be7cee829a9044a69ac0ebaf1c191217c97"
    private const val MODEL_REPOSITORY =
        "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-punct-giga-am-v3-russian-2025-12-16/resolve/$MODEL_REVISION"

    private val lock = Any()
    @Volatile private var recognizer: OfflineRecognizer? = null

    suspend fun transcribe(
        context: Context,
        audio: ShortArray,
        onStatus: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        require(audio.isNotEmpty()) { "Пустая аудиозапись." }
        val modelDir = File(context.filesDir, "speech_models/gigaam_v3_ru")
        val files = ensureModelFiles(modelDir, onStatus)
        val activeRecognizer = synchronized(lock) {
            recognizer ?: createRecognizer(files).also { recognizer = it }
        }
        val samples = FloatArray(audio.size) { audio[it] / 32768.0f }
        val stream = activeRecognizer.createStream()
        try {
            stream.acceptWaveform(samples, 16000)
            activeRecognizer.decode(stream)
            activeRecognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
            samples.fill(0f)
        }
    }

    private suspend fun ensureModelFiles(
        directory: File,
        onStatus: (String) -> Unit
    ): Map<String, File> {
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Не удалось создать каталог модели.")
        }
        val specs = listOf(
            Triple("encoder.int8.onnx", 220L * 1024L * 1024L, "акустическая модель"),
            Triple("decoder.onnx", 3L * 1024L * 1024L, "декодер"),
            Triple("joiner.onnx", 1L * 1024L * 1024L, "связующий модуль"),
            Triple("tokens.txt", 8L * 1024L, "словарь токенов")
        )
        val result = linkedMapOf<String, File>()
        specs.forEachIndexed { index, (name, minimumBytes, label) ->
            val destination = File(directory, name)
            if (!destination.isFile || destination.length() < minimumBytes) {
                onStatus("Загружаю GigaAM-v3: компонент ${index + 1}/4 — $label.")
                download("$MODEL_REPOSITORY/$name", destination, minimumBytes)
            }
            result[name] = destination
        }
        onStatus("Модель GigaAM-v3 загружена. Подготавливаю распознавание…")
        return result
    }

    private fun download(url: String, destination: File, minimumBytes: Long) {
        val temporary = File(destination.parentFile, destination.name + ".part")
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "NeuroCore-Android")
        }
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("Сервер модели ответил HTTP ${connection.responseCode}.")
            }
            connection.inputStream.use { input ->
                FileOutputStream(temporary).use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    output.fd.sync()
                }
            }
            if (temporary.length() < minimumBytes) {
                throw IllegalStateException("Файл модели ${destination.name} повреждён или загружен не полностью.")
            }
            if (destination.exists() && !destination.delete()) {
                throw IllegalStateException("Не удалось заменить файл модели.")
            }
            if (!temporary.renameTo(destination)) {
                throw IllegalStateException("Не удалось сохранить файл модели.")
            }
        } finally {
            connection.disconnect()
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun createRecognizer(files: Map<String, File>): OfflineRecognizer {
        val model = OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(
                encoder = files.getValue("encoder.int8.onnx").absolutePath,
                decoder = files.getValue("decoder.onnx").absolutePath,
                joiner = files.getValue("joiner.onnx").absolutePath
            ),
            tokens = files.getValue("tokens.txt").absolutePath,
            modelType = "nemo_transducer",
            numThreads = 4,
            provider = "cpu"
        )
        return OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = model,
                decodingMethod = "greedy_search"
            )
        )
    }
}
