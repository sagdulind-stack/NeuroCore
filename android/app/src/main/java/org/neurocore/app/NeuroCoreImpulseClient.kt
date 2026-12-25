package org.neurocore.app

import android.content.Context
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.util.TreeSet

/**
 * Executes Qwen-authored NCIP-1 frames against the shared native Brain.
 * The protocol rules are loaded from the installed NCUL package, not hardcoded here.
 */
internal object NeuroCoreImpulseClient {
    data class Result(
        val success: Boolean,
        val message: String,
        val frames: Int = 0,
        val impulses: Int = 0,
        val associationId: Long = 0L,
        val nativeSpikeDelta: Long = 0L,
        val neuronCount: Int = 0,
        val synapseCount: Int = 0,
        val recognizedLabel: String = "",
        val recallConfidence: Float = 0f
    )

    suspend fun execute(context: Context, encoded: String): Result {
        if (!NeuroCoreBridge.isLoaded() || !org.neurocore.app.service.BrainService.currentBrainRunning)
            return Result(false, "Основной мозг NeuroCore не запущен.")
        val rules = NculPackageManager.installedImpulseInstructions(context)
            ?: return Result(false, "Не найдены правила NCIP в установленной обучающей программе.")
        if (rules.length > 65_536) return Result(false, "Файл правил NCIP слишком большой.")

        return try {
            val protocolRules = JSONObject(rules)
            val limits = protocolRules.getJSONObject("limits")
            val allowedTasksJson = limits.getJSONArray("allowed_tasks")
            val allowedTasks = (0 until allowedTasksJson.length()).map { allowedTasksJson.getString(it) }.toSet()
            val maxFrames = limits.getInt("max_frames")
            val maxPerFrame = limits.getInt("max_impulses_per_frame")
            val maxTotal = limits.getInt("max_total_impulses")
            val maxDuration = limits.getInt("max_duration_ms")
            val minChannel = limits.getInt("min_channel")
            val maxChannel = limits.getInt("max_channel")
            val minStrength = limits.getDouble("min_strength_exclusive")
            val maxStrength = limits.getDouble("max_strength_inclusive")
            val maxLabel = limits.getInt("max_label_characters")
            val minInterval = limits.getInt("min_frame_interval_ms")
            val maxInterval = limits.getInt("max_frame_interval_ms")
            val firstFrameDuration = limits.getInt("first_frame_duration_ms")
            val cleanJson = encoded.trim()
                .removePrefix("```json").removePrefix("```")
                .removeSuffix("```").trim()
            val root = JSONObject(cleanJson)
            require(root.optString("protocol") == "NCIP-1") { "Неизвестная версия протокола." }
            val task = root.optString("task")
            require(task in allowedTasks) { "Недопустимый тип задания." }
            val label = root.optString("label").trim()
            require(label.isNotEmpty() && label.length <= maxLabel) { "Не указана корректная метка." }
            val frames = root.optJSONArray("frames") ?: error("Нет массива frames.")
            require(frames.length() in 1..maxFrames) { "Число кадров превышает лимит NCUL." }

            val cue = TreeSet<Int>()
            var impulseCount = 0
            var nativeSpikeDelta = 0L
            var neuronCount = 0
            var synapseCount = 0
            var previousTime = -1
            for (index in 0 until frames.length()) {
                val frame = frames.getJSONObject(index)
                val time = frame.getInt("time_ms")
                require(time >= 0 && (index == 0 || time > previousTime)) { "Время кадров должно строго возрастать." }
                require(time <= maxDuration) { "Превышена длительность последовательности NCUL." }
                val deltaMs = if (index == 0) firstFrameDuration else time - previousTime
                require(deltaMs in minInterval..maxInterval) { "Интервал между кадрами вне лимитов NCUL." }
                val impulses = frame.getJSONArray("impulses")
                require(impulses.length() in 1..maxPerFrame) { "Число импульсов в кадре превышает лимит NCUL." }
                val channels = IntArray(impulses.length())
                val strengths = FloatArray(impulses.length())
                for (i in 0 until impulses.length()) {
                    val impulse = impulses.getJSONObject(i)
                    val channel = impulse.getInt("channel")
                    val strength = impulse.getDouble("strength").toFloat()
                    require(channel in minChannel..maxChannel && strength.isFinite() && strength > minStrength && strength <= maxStrength) {
                        "Канал или сила импульса вне допустимого диапазона."
                    }
                    channels[i] = channel
                    strengths[i] = strength
                    cue.add(channel)
                }
                impulseCount += impulses.length()
                require(impulseCount <= maxTotal && cue.size <= (maxChannel - minChannel + 1)) { "Превышен лимит импульсов." }
                if (task != "test_recall") {
                    val native = JSONObject(NeuroCoreBridge.injectImpulseFrame(channels, strengths, deltaMs / 1000.0))
                    require(native.optBoolean("accepted")) { "Нативное ядро отклонило кадр: " + native.optString("error") }
                    nativeSpikeDelta += native.optLong("spikes_delta")
                    neuronCount = native.optInt("neurons")
                    synapseCount = native.optInt("synapses")
                }
                if (index > 0) delay(deltaMs.toLong())
                previousTime = time
            }
            if (task == "test_recall") {
                val match = NeuroCoreBridge.recallImpulseAssociation(cue.toIntArray()).split("|", limit = 3)
                val matchId = match.getOrNull(0)?.toLongOrNull() ?: 0L
                val confidence = match.getOrNull(1)?.toFloatOrNull() ?: 0f
                val recognized = match.getOrNull(2).orEmpty()
                val passed = matchId > 0L && confidence >= 0.85f && recognized == label
                return Result(
                    passed,
                    if (passed) "Новая последовательность узнана без передачи метки мозгу."
                    else "Независимая последовательность пока не распознана.",
                    frames.length(), impulseCount, matchId, 0L, 0, 0, recognized, confidence
                )
            }
            val associationId = NeuroCoreBridge.teachImpulseAssociation(label, cue.toIntArray())
            require(associationId > 0L) { "Не удалось сформировать ассоциацию в мозге." }
            require(BrainStateStore.save(context)) { "Не удалось сохранить состояние мозга." }
            Result(
                true,
                "Последовательность импульсов воспроизведена и ассоциация сохранена.",
                frames.length(), impulseCount, associationId, nativeSpikeDelta, neuronCount, synapseCount
            )
        } catch (error: Exception) {
            Result(false, error.message ?: "Ошибка выполнения NCIP.")
        }
    }

    fun recall(cue: IntArray): String = NeuroCoreBridge.recallImpulseAssociation(cue)
}
