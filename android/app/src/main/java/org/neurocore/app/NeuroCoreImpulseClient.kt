package org.neurocore.app

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.TreeSet

/**
 * Validates the complete NCIP-1 document before sending any frame to the shared native Brain.
 * The installed NCUL package remains the source of truth for protocol limits.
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
        val recallConfidence: Float = 0f,
        val uniqueChannels: Int = 0,
        val durationMs: Int = 0,
        val validationPassed: Boolean = false
    )

    private data class ValidatedFrame(
        val timeMs: Int,
        val deltaMs: Int,
        val channels: IntArray,
        val strengths: FloatArray
    )

    private fun requireOnlyKeys(value: JSONObject, allowed: Set<String>, where: String) {
        val keys = value.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            require(key in allowed) { "Неизвестное поле «$key» в $where." }
        }
    }

    private fun stringSet(array: JSONArray): Set<String> =
        (0 until array.length()).map { array.getString(it) }.toSet()

    private fun strictInt(value: JSONObject, key: String): Int {
        val raw = value.opt(key)
        require(raw is Number) { "Поле $key должно быть целым числом." }
        val number = raw.toDouble()
        require(number.isFinite() && number >= Int.MIN_VALUE.toDouble() &&
            number <= Int.MAX_VALUE.toDouble() && number % 1.0 == 0.0) {
            "Поле $key должно быть целым числом."
        }
        return number.toInt()
    }

    private fun strictNumber(value: JSONObject, key: String): Double {
        val raw = value.opt(key)
        require(raw is Number) { "Поле $key должно быть числом." }
        return raw.toDouble().also {
            require(it.isFinite()) { "Поле $key должно быть конечным числом." }
        }
    }

    suspend fun execute(context: Context, encoded: String): Result {
        if (!NeuroCoreBridge.isLoaded() || !org.neurocore.app.service.BrainService.currentBrainRunning) {
            return Result(false, "Основной мозг NeuroCore не запущен.")
        }
        val rules = NculPackageManager.installedImpulseInstructions(context)
            ?: return Result(false, "Не найдены правила NCIP в установленной обучающей программе.")
        if (rules.length > 65_536) return Result(false, "Файл правил NCIP слишком большой.")

        var payloadValidated = false
        return try {
            val protocolRules = JSONObject(rules)
            require(protocolRules.optString("protocol") == "NCIP-1") { "Файл правил NCUL описывает неизвестный протокол." }
            val limits = protocolRules.getJSONObject("limits")
            val allowedTasks = stringSet(limits.getJSONArray("allowed_tasks"))
            val rootFields = stringSet(protocolRules.getJSONArray("required_fields"))
            val frameFields = stringSet(protocolRules.getJSONArray("frame_fields"))
            val impulseFields = stringSet(protocolRules.getJSONArray("impulse_fields"))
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
            requireOnlyKeys(root, rootFields, "NCIP")
            rootFields.forEach { key -> require(root.has(key)) { "В NCIP отсутствует обязательное поле $key." } }
            require(root.opt("protocol") is String && root.optString("protocol") == "NCIP-1") {
                "Неизвестная версия протокола."
            }
            require(root.opt("task") is String) { "Поле task должно быть текстом." }
            val task = root.optString("task")
            require(task in allowedTasks) { "Недопустимый тип задания." }
            require(root.opt("label") is String) { "Метка должна быть текстом." }
            val label = root.optString("label").trim()
            require(label.isNotEmpty() && label.length <= maxLabel) { "Не указана корректная метка." }
            val frames = root.optJSONArray("frames") ?: error("Нет массива frames.")
            require(frames.length() in 1..maxFrames) { "Число кадров превышает лимит NCUL." }

            // Pass 1: parse and validate every frame. No JNI call is allowed in this pass.
            val cue = TreeSet<Int>()
            val validatedFrames = ArrayList<ValidatedFrame>(frames.length())
            var impulseCount = 0
            var previousTime = -1
            for (index in 0 until frames.length()) {
                val frame = frames.optJSONObject(index) ?: error("Кадр $index должен быть объектом.")
                requireOnlyKeys(frame, frameFields, "кадр $index")
                frameFields.forEach { key -> require(frame.has(key)) { "В кадре $index отсутствует поле $key." } }
                val time = strictInt(frame, "time_ms")
                require(time >= 0 && (index == 0 || time > previousTime)) {
                    "Время кадров должно строго возрастать."
                }
                require(time <= maxDuration) { "Превышена длительность последовательности NCUL." }
                val deltaMs = if (index == 0) firstFrameDuration else time - previousTime
                require(deltaMs in minInterval..maxInterval) { "Интервал между кадрами вне лимитов NCUL." }

                val impulses = frame.optJSONArray("impulses") ?: error("В кадре $index нет массива impulses.")
                require(impulses.length() in 1..maxPerFrame) {
                    "Число импульсов в кадре превышает лимит NCUL."
                }
                val channels = IntArray(impulses.length())
                val strengths = FloatArray(impulses.length())
                for (i in 0 until impulses.length()) {
                    val impulse = impulses.optJSONObject(i) ?: error("Импульс $i в кадре $index должен быть объектом.")
                    requireOnlyKeys(impulse, impulseFields, "импульс $i")
                    impulseFields.forEach { key -> require(impulse.has(key)) { "В импульсе $i отсутствует поле $key." } }
                    val channel = strictInt(impulse, "channel")
                    val strength = strictNumber(impulse, "strength")
                    require(channel in minChannel..maxChannel &&
                        strength > minStrength && strength <= maxStrength &&
                        strength.toFloat().isFinite()) {
                        "Канал или сила импульса вне допустимого диапазона."
                    }
                    channels[i] = channel
                    strengths[i] = strength.toFloat()
                    cue.add(channel)
                }
                impulseCount += impulses.length()
                require(impulseCount <= maxTotal &&
                    cue.size <= (maxChannel - minChannel + 1)) {
                    "Превышен лимит импульсов."
                }
                validatedFrames += ValidatedFrame(time, deltaMs, channels, strengths)
                previousTime = time
            }

            val durationMs = validatedFrames.last().timeMs
            payloadValidated = true
            if (task == "test_recall") {
                // Recall is intentionally not injected and the evaluator label never reaches JNI.
                val match = NeuroCoreBridge.recallImpulseAssociation(cue.toIntArray()).split("|", limit = 3)
                val matchId = match.getOrNull(0)?.toLongOrNull() ?: 0L
                val confidence = match.getOrNull(1)?.toFloatOrNull() ?: 0f
                val recognized = match.getOrNull(2).orEmpty()
                val passed = matchId > 0L && confidence >= 0.85f && recognized == label
                return Result(
                    passed,
                    if (passed) "Нативная ассоциация совпала с меткой проверяющего."
                    else "Нативная ассоциация пока не совпала с меткой проверяющего.",
                    frames.length(), impulseCount, matchId, 0L, 0, 0,
                    recognized, confidence, cue.size, durationMs, validationPassed = true
                )
            }

            // Pass 2: the entire payload is valid. Only now may frames be sent to JNI.
            var nativeSpikeDelta = 0L
            var neuronCount = 0
            var synapseCount = 0
            validatedFrames.forEachIndexed { index, frame ->
                val native = JSONObject(
                    NeuroCoreBridge.injectImpulseFrame(
                        frame.channels, frame.strengths, frame.deltaMs / 1000.0
                    )
                )
                require(native.optBoolean("accepted")) {
                    "Нативное ядро отклонило кадр $index: " + native.optString("error")
                }
                nativeSpikeDelta += native.optLong("spikes_delta")
                neuronCount = native.optInt("neurons")
                synapseCount = native.optInt("synapses")
                if (index > 0) delay(frame.deltaMs.toLong())
            }

            val associationId = NeuroCoreBridge.teachImpulseAssociation(label, cue.toIntArray())
            require(associationId > 0L) { "Не удалось сформировать ассоциацию в мозге." }
            require(BrainStateStore.save(context)) { "Не удалось сохранить состояние мозга." }
            Result(
                true,
                "Весь NCIP-1 прошёл предварительную проверку; кадры приняты нативным ядром и ассоциация сохранена.",
                frames.length(), impulseCount, associationId, nativeSpikeDelta,
                neuronCount, synapseCount, uniqueChannels = cue.size, durationMs = durationMs,
                validationPassed = true
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result(false, error.message ?: "Ошибка выполнения NCIP.", validationPassed = payloadValidated)
        }
    }

    fun recall(cue: IntArray): String = NeuroCoreBridge.recallImpulseAssociation(cue)
}
