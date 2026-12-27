package org.neurocore.app

import android.content.Context
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.neurocore.app.service.BrainService
import java.util.UUID

/**
 * Runs the NCUL curriculum without user-authored prompts or manual lesson buttons.
 * The application-owned teacher job survives Compose screen changes and is started
 * by BrainService whenever the selected native brain is running.
 */

private fun extractAutonomousTeacherJson(raw: String): JSONObject? {
    var start = -1
    var depth = 0
    var inString = false
    var escaped = false
    for (index in raw.indices) {
        val ch = raw[index]
        if (inString) {
            when {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }
            continue
        }
        when (ch) {
            '"' -> inString = true
            '{' -> {
                if (depth == 0) start = index
                depth++
            }
            '}' -> if (depth > 0) {
                depth--
                if (depth == 0 && start >= 0) {
                    return runCatching { JSONObject(raw.substring(start, index + 1)) }.getOrNull()
                }
            }
        }
    }
    return null
}

object AutonomousLearningCoordinator {
    private const val IDLE_RETRY_MS = 30_000L
    private const val FAILURE_RETRY_MS = 15_000L

    fun ensureStarted(context: Context) {
        val app = context.applicationContext
        val profileId = ModelProfileStore.activeId(app)
        val manager = OfflineTeacherModelManager.get(app)
        manager.activateProfile(profileId)
        manager.refresh()
        if (manager.state.value.trainingActive) return
        manager.launchPersistentTraining {
            runCurriculum(app)
        }
    }

    private suspend fun CoroutineScope.runCurriculum(context: Context) {
        val manager = OfflineTeacherModelManager.get(context)
        val store = StudyStore(context)
        val governor = ResourceGovernor(context)
        manager.setTrainingProgress("Автономный учитель запущен. Ожидаю NCUL, подключение и готовность NeuroCore.")
        var lastCloudCheckAt = 0L

        while (!manager.trainingStopRequested) {
            if (!NeuroCoreBridge.isLoaded() || !BrainService.currentBrainRunning) {
                manager.setTrainingProgress("Автообучение ожидает работающего импульсного ядра NeuroCore.")
                delay(IDLE_RETRY_MS)
                continue
            }
            val now = System.currentTimeMillis()
            if (CloudTeacher.isConfigured(context) && now - lastCloudCheckAt >= 5 * 60_000L) {
                lastCloudCheckAt = now
                try {
                    val connected = CloudTeacher.testActiveConnection(context)
                    manager.setTrainingProgress("Облачный учитель подключён и отвечает: $connected. Начинаю автоматическое обучение NCUL.")
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    val localReady = if (manager.state.value.installed && !manager.state.value.ready) {
                        runCatching { manager.loadTeacher() }.getOrDefault(false)
                    } else manager.state.value.ready
                    manager.setTrainingProgress(
                        if (localReady) "Облачный учитель недоступен: ${error.message ?: "ошибка API"}. Переключаюсь на локальный Qwen."
                        else "Облачный учитель не отвечает: ${error.message ?: "ошибка API"}. Локальный Qwen не готов; повторю подключение автоматически."
                    )
                    if (!localReady) {
                        delay(IDLE_RETRY_MS)
                        continue
                    }
                }
            }

            if (!CloudTeacher.isConfigured(context) && !manager.state.value.ready) {
                if (manager.state.value.installed) {
                    manager.setTrainingProgress("Облачный учитель не настроен. Загружаю установленный Qwen как автономный резерв.")
                    val loaded = runCatching { manager.loadTeacher() }.getOrDefault(false)
                    if (loaded) continue
                }
                manager.setTrainingProgress("Автообучение ожидает настройки облачного учителя или установки локального Qwen.")
                delay(IDLE_RETRY_MS)
                continue
            }

            val (catalog, rules) = withContext(Dispatchers.IO) {
                NculPackageManager.installedCatalog(context) to
                    NculPackageManager.installedImpulseInstructions(context)
            }
            if (catalog.isEmpty() || rules.isNullOrBlank()) {
                manager.setTrainingProgress("Автообучение ожидает установленную обучающую программу NCUL с правилами NCIP.")
                delay(IDLE_RETRY_MS)
                continue
            }

            var didWork = false
            val activeModelId = ModelProfileStore.activeId(context)
            val selectedTrackIds = NculPackageManager.selectedTrackIds(context, activeModelId)
            val tracks = catalog.flatMap { it.second }
                .filter { selectedTrackIds.isEmpty() || it.id in selectedTrackIds }
            val learningProfiles = NculPackageManager.installedLearningProfiles(context)
            for ((trackIndex, track) in tracks.withIndex()) {
                if (manager.trainingStopRequested) break
                // These tracks require measured sensory samples and a validated acoustic/visual
                // encoder. Never fake them with text-only impulse patterns.
                if (track.id in setOf("hearing", "vision", "speech_from_zero", "language")) {
                    manager.setTrainingProgress(
                        "Трек «${track.title}» приостановлен: для него нужны реальные сенсорные образцы и утверждённый энкодер. Текстовые импульсы не выдаются за слух или зрение."
                    )
                    continue
                }
                val topics = (track.topics.ifEmpty { track.objectives }).ifEmpty { listOf(track.title) }
                val levels = track.levels.ifEmpty { listOf("NCUL") }
                val learningUnits = levels.flatMap { level -> topics.map { level to it } }
                val selectedProfileId = NculPackageManager.selectedLearningProfile(context, activeModelId, track.id)
                val selectedProfile = learningProfiles.firstOrNull { it.id == selectedProfileId }
                for ((topicIndex, learningUnit) in learningUnits.withIndex()) {
                    if (manager.trainingStopRequested) break
                    if (!BrainService.currentBrainRunning) break
                    val level = learningUnit.first
                    val topic = learningUnit.second
                    val stableId = UUID.nameUUIDFromBytes(
                        (track.id + "|" + topic + "|" + level).toByteArray(Charsets.UTF_8)
                    ).toString()
                    val unit = CourseUnit(
                        id = stableId,
                        subject = track.title,
                        title = topic,
                        objectives = buildString {
                            append(track.description.take(600))
                            append(" Уровень: ").append(level).append(". ")
                            if (track.objectives.isNotEmpty()) append(" Цели: ").append(track.objectives.joinToString("; ").take(900))
                            append(" Полные данные учебного трека NCUL (цели, действия, критерии проверки, этапы и режим): ")
                                .append(track.raw.toString().take(3500))
                            selectedProfile?.let { profile ->
                                append(" Профиль глубины: ").append(profile.title).append("; охват: ").append(profile.coverage)
                                append("; примеров на цель: ").append(profile.examplesPerObjective)
                                append("; вариантов практики: ").append(profile.practiceVariants)
                                append("; независимых проверок: ").append(profile.independentChecks)
                                append("; отложенных проверок: ").append(profile.delayedRecallChecks)
                                append("; новых примеров: ").append(profile.unseenExamples).append(".")
                            }
                        },
                        order = trackIndex * 10000 + topicIndex,
                        kind = "ncul_autonomous",
                        stage = level
                    )

                    var cards = withContext(Dispatchers.IO) { store.load() }
                    var unitCards = cards.filter { it.unitId == unit.id }
                    if (unitCards.isEmpty()) {
                        manager.setTrainingProgress("Облачный учитель самостоятельно готовит материал: «${track.title} / $topic».")
                        val raw = try {
                            manager.generateUnitLesson(unit)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            manager.setTrainingProgress("Не удалось подготовить урок «$topic»: ${error.message ?: "ошибка учителя"}. Повторю автоматически.")
                            delay(FAILURE_RETRY_MS)
                            continue
                        }
                        val lessons = runCatching {
                            val parsed = extractAutonomousTeacherJson(raw)
                                ?: error("Учитель не вернул корректный JSON-урок.")
                            parsed.getJSONArray("lessons")
                        }.getOrNull()
                        val generated = if (lessons == null) emptyList() else (0 until lessons.length()).mapNotNull { i ->
                            val item = lessons.optJSONObject(i) ?: return@mapNotNull null
                            val question = item.optString("question").trim()
                            val answer = item.optString("answer").trim()
                            if (question.isBlank() || answer.isBlank()) return@mapNotNull null
                            StudyCard(
                                subject = track.title,
                                question = question,
                                answer = answer,
                                unitId = unit.id,
                                topic = item.optString("topic").ifBlank { topic },
                                lesson = item.optString("lesson").trim()
                            )
                        }
                        if (generated.isEmpty()) {
                            manager.setTrainingProgress("Учитель вернул неполный урок «$topic». Повторная подготовка будет автоматической.")
                            delay(FAILURE_RETRY_MS)
                            continue
                        }
                        cards = (cards + generated).take(5000)
                        withContext(Dispatchers.IO) { store.save(cards) }
                        unitCards = generated
                    }

                    for (card in unitCards.filterNot { it.teacherMastered }) {
                        if (manager.trainingStopRequested || !BrainService.currentBrainRunning) break
                        val snapshot = withContext(Dispatchers.IO) { governor.snapshot() }
                        if (!governor.mayContinueLoadedTeacher(snapshot)) {
                            manager.setTrainingProgress("Автообучение приостановлено из-за нагрузки, температуры или заряда. Продолжу автоматически.")
                            delay(IDLE_RETRY_MS)
                            continue
                        }

                        var mastered = false
                        var answerTrainingCode: String? = null
                        for (attempt in 1..3) {
                            if (manager.trainingStopRequested || !BrainService.currentBrainRunning) break
                            manager.setTrainingProgress("Автообучение: «${card.subject} / ${card.topic}», попытка $attempt. Учитель обучает ядро и проверяет самостоятельный ответ.")
                            val lessonCue = card.topic.ifBlank { card.subject }
                            val lessonText = card.lesson.ifBlank { card.answer }
                            val acceptedLesson = teachPattern(context, rules, lessonCue, lessonText, manager)
                            if (acceptedLesson == null) {
                                delay(FAILURE_RETRY_MS)
                                continue
                            }

                            val studentAnswer = withContext(Dispatchers.IO) {
                                NeuroCoreBridge.generateText(card.question, 600).trim()
                            }
                            manager.setTrainingProgress("Облачный учитель проверяет самостоятельный ответ NeuroCore по теме «${card.topic}».")
                            val evaluation = manager.evaluateStudentAnswer(card.question, card.answer, studentAnswer)
                            if (evaluation.runtimeError) {
                                manager.setTrainingProgress("Учитель временно недоступен: ${evaluation.explanation}. Повторю автоматически.")
                                delay(FAILURE_RETRY_MS)
                                continue
                            }

                            var passed = studentAnswer.isNotBlank() && evaluation.correct
                            var correctionPrompt = card.question
                            var correction = evaluation.improvedAnswer.ifBlank { card.answer }
                            var explanation = evaluation.explanation.ifBlank { "Разберём тему проще и повторим на новом примере." }
                            val followUpQuestion = evaluation.followUpQuestion
                            val followUpAnswer = evaluation.followUpAnswer
                            if (passed && followUpQuestion.isNotBlank() && followUpAnswer.isNotBlank()) {
                                val followUpResponse = withContext(Dispatchers.IO) {
                                    NeuroCoreBridge.generateText(followUpQuestion, 500).trim()
                                }
                                val followUp = manager.evaluateStudentAnswer(
                                    followUpQuestion, followUpAnswer, followUpResponse
                                )
                                if (followUp.runtimeError) {
                                    manager.setTrainingProgress("Облачный учитель не смог проверить дополнительный вопрос: ${followUp.explanation}. Повторю без изменения ответа NeuroCore.")
                                    delay(FAILURE_RETRY_MS)
                                    continue
                                }
                                passed = followUpResponse.isNotBlank() && followUp.correct
                                if (!passed) {
                                    correctionPrompt = followUpQuestion
                                    correction = followUp.improvedAnswer.ifBlank { followUpAnswer }
                                    explanation = followUp.explanation.ifBlank { "Повторим дополнительный вопрос на новом примере." }
                                }
                            } else {
                                passed = false
                            }

                            // The answer association is taught only after the independent text
                            // evaluation, never before it. NCUL then requires three blind recalls.
                            if (passed) {
                                if (answerTrainingCode == null) {
                                    answerTrainingCode = teachPattern(
                                        context, rules, card.question, card.answer, manager
                                    )
                                }
                                val acceptedAnswer = answerTrainingCode
                                passed = acceptedAnswer != null && verifyImpulseRecall(
                                    context, rules, card.question, card.answer, acceptedAnswer, manager
                                )
                            }

                            cards = withContext(Dispatchers.IO) { store.load() }
                            val index = cards.indexOfFirst { it.id == card.id }
                            if (index >= 0) {
                                cards = cards.toMutableList().also { list ->
                                    list[index] = list[index].copy(
                                        teacherAttempts = list[index].teacherAttempts + 1,
                                        teacherMastered = passed
                                    )
                                }
                                withContext(Dispatchers.IO) { store.save(cards) }
                            }
                            if (passed) {
                                manager.setTrainingProgress("Тема «${card.subject} / ${card.topic}» пройдена по самостоятельному ответу и дополнительной проверке.")
                                mastered = true
                                didWork = true
                                break
                            }

                            teachPattern(
                                context, rules,
                                correctionPrompt + "\nОбъяснение учителя: " + explanation,
                                correction, manager
                            )
                            teachPattern(context, rules, correctionPrompt, correction, manager)
                            answerTrainingCode = teachPattern(context, rules, card.question, card.answer, manager)
                            manager.setTrainingProgress("NeuroCore пока ошибается в теме «${card.topic}». Учитель скорректировал материал; проверка повторится автоматически.")
                        }
                        if (!mastered && !manager.trainingStopRequested) {
                            manager.setTrainingProgress("Тема «${card.topic}» пока не освоена. Сохранил прогресс и вернусь к ней в следующем цикле.")
                            delay(FAILURE_RETRY_MS)
                        }
                    }
                }
            }

            if (manager.trainingStopRequested) break
            if (didWork) {
                manager.setTrainingProgress("Текущий цикл NCUL завершён. Прогресс сохранён; следующий цикл проверит новые и отложенные материалы.")
                delay(60_000L)
            } else {
                manager.setTrainingProgress("Нет новых карточек для обучения. Автоучитель проверит обновления NCUL позже.")
                delay(60_000L)
            }
        }
        manager.setTrainingProgress("Автономный цикл обучения приостановлен.")
    }

    private suspend fun teachPattern(
        context: Context,
        rules: String,
        cue: String,
        text: String,
        manager: OfflineTeacherModelManager
    ): String? {
        val safeCue = cue.trim().take(1200)
        val safeText = text.trim().take(128)
        if (safeCue.isBlank() || safeText.isBlank()) return null

        var encoded = CloudTeacher.generateImpulseCode(
            context, rules, "teach_pattern", safeCue, safeText
        )
        if (encoded.isBlank()) return null

        var result = withContext(Dispatchers.IO) { NeuroCoreImpulseClient.execute(context, encoded) }
        if (!result.success && !result.validationPassed) {
            encoded = CloudTeacher.generateImpulseCode(
                context, rules, "teach_pattern", safeCue, safeText,
                referenceJson = encoded,
                validationError = result.message
            )
            if (encoded.isBlank()) return null
            result = withContext(Dispatchers.IO) { NeuroCoreImpulseClient.execute(context, encoded) }
        }
        if (!result.success) {
            manager.setTrainingProgress(
                "Импульсный пакет не принят ядром: ${result.message}. Материал не засчитывается."
            )
            return null
        }

        // Every accepted NCIP lesson must also teach the native text-association pathway.
        // Previously the success path returned early here, so most lessons never reached
        // nativeTeachTextSequence and NeuroCore could not recall the lesson text.
        val expectedCodePoints = safeText.codePointCount(0, safeText.length)
        val learnedCodePoints = withContext(Dispatchers.IO) {
            NeuroCoreBridge.teachTextSequence(safeCue, safeText)
        }
        val persisted = withContext(Dispatchers.IO) { BrainStateStore.save(context) }
        if (learnedCodePoints != expectedCodePoints || !persisted) {
            manager.setTrainingProgress(
                "NCIP принят, но текстовая ассоциация не сохранена полностью " +
                    "($learnedCodePoints/$expectedCodePoints). Материал не засчитывается."
            )
            return null
        }
        return encoded
    }

    private suspend fun verifyImpulseRecall(
        context: Context,
        rules: String,
        topic: String,
        taughtText: String,
        acceptedCode: String,
        manager: OfflineTeacherModelManager
    ): Boolean {
        // NCUL requires three independent successful reviews. Each is a newly generated
        // blind NCIP variation tied to the accepted sample, not a replay of the same payload.
        repeat(3) { reviewIndex ->
            val reviewNumber = reviewIndex + 1
            var blindCode = CloudTeacher.generateImpulseCode(
                context, rules, "test_recall",
                "Создай слепую независимую проверку №$reviewNumber для темы «$topic». " +
                    "Сохрани точно тот же набор channel, что в принятом образце. Не раскрывай ответ " +
                    "и измени распределение импульсов по кадрам, временные интервалы и strength.",
                taughtText.take(128),
                referenceJson = acceptedCode
            )
            if (blindCode.isBlank()) {
                manager.setTrainingProgress("Учитель не подготовил NCIP-проверку №$reviewNumber.")
                return false
            }

            var result = withContext(Dispatchers.IO) {
                NeuroCoreImpulseClient.execute(context, blindCode)
            }
            if (!result.validationPassed) {
                val corrected = CloudTeacher.generateImpulseCode(
                    context, rules, "test_recall",
                    "Исправь проверочную вариацию №$reviewNumber. Используй тот же точный набор channel, что в принятом образце.",
                    taughtText.take(128),
                    referenceJson = acceptedCode,
                    validationError = result.message
                )
                if (corrected.isNotBlank()) {
                    blindCode = corrected
                    result = withContext(Dispatchers.IO) {
                        NeuroCoreImpulseClient.execute(context, blindCode)
                    }
                }
            }

            val report = JSONObject()
                .put("review", reviewNumber)
                .put("topic", topic)
                .put("accepted_training_payload", true)
                .put("blind_payload_validated", result.validationPassed)
                .put("blind_recall_passed", result.success)
                .put("recognized_label", result.recognizedLabel)
                .put("recall_confidence", result.recallConfidence)
                .put("message", result.message)
                .put("frames", result.frames)
                .put("impulses", result.impulses)
                .put("unique_channels", result.uniqueChannels)
                .put("duration_ms", result.durationMs)
                .put("association_id", result.associationId)
                .put("native_spike_delta", result.nativeSpikeDelta)
                .put("neurons", result.neuronCount)
                .put("synapses", result.synapseCount)
                .toString()

            val teacherFeedback = try {
                manager.generateChat(
                    "Получен отчёт слепой NCIP-проверки NeuroCore: $report. " +
                        "Оцени результат и укажи следующий шаг обучения по теме «$topic». " +
                        "Не объявляй тему освоенной по одной доставке импульсов."
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ""
            }
            manager.setTrainingProgress(
                "Слепая проверка $reviewNumber/3: " +
                    (if (result.success) "пройдена" else "не пройдена") +
                    ", уверенность ${result.recallConfidence}. Ответ учителя: ${teacherFeedback.take(180)}"
            )
            if (!result.success || teacherFeedback.isBlank()) return false
        }
        return true
    }
}
