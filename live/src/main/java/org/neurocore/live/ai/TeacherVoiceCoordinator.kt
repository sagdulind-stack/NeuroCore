package org.neurocore.live.ai

import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates the three participants without allowing the voice provider to become the teacher.
 *
 * The concrete provider transports are injected. This keeps policy and lesson flow testable
 * without embedding credentials or silently selecting a billable model.
 */
data class LearnerTurn(
    val text: String,
    val languageTag: String = "ru-RU",
    val sequence: Long,
    val isNeuroCoreResponse: Boolean = false
)

interface PrimaryTeacherGateway {
    /** Sends learner evidence to the primary teacher and returns a decision authored by the teacher. */
    fun submitLearnerTurn(turn: LearnerTurn, callback: (Result<TeacherDecision>) -> Unit)
}

interface GeminiVoiceGateway {
    interface InputListener {
        fun onTranscript(text: String, isFinal: Boolean)
        fun onFailure(reason: String, quotaExhausted: Boolean)
    }

    interface SpeechListener {
        /** Provider PCM format is explicit; consumers must not assume a sample rate. */
        fun onAudioChunk(pcm16: ByteArray, sampleRateHz: Int, channels: Int)
        fun onCompleted()
        fun onFailure(reason: String, quotaExhausted: Boolean)
    }

    /** Starts the provider speech-input session and reports interim/final transcripts. */
    fun startListening(listener: InputListener)
    /** Explicit utterance boundaries let Live API flush its input transcription deterministically. */
    fun startUserUtterance() = Unit
    fun finishUserUtterance() = Unit
    /** Captures/transcribes user speech in the real provider adapter. */
    fun sendUserAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int)
    /** Gemini may only render text that has already been authored by the primary teacher. */
    fun speak(request: VoiceExecutionRequest, listener: SpeechListener)
    fun stop()
}

interface NeuroCoreLearningGateway {
    /** Raw audio is transient and is delivered to NeuroCore's own acoustic learner. */
    fun onUserAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int)
    /** Teacher-generated speech can also be presented as an audio learning example. */
    fun onTeacherAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int)
    fun finishUserUtterance()
    fun finishTeacherUtterance() = Unit
    /** Teaches the core from the teacher-authored example, then asks its native generator to answer. */
    fun onTeacherDecision(
        learnerText: String,
        teacherText: String,
        neuroCoreTask: String,
        expectedAnswer: String?,
        callback: (Result<String>) -> Unit
    ) { callback(Result.success("")) }
}

/** UI/audio mixer callbacks; playback mute never disables capture or NeuroCore processing. */
interface TeacherVoiceOutput {
    fun onTeacherText(text: String)
    fun onNeuroCoreText(text: String) = Unit
    fun onGeminiAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int)
    fun onStatus(message: String)
}

/**
 * Main lesson orchestrator:
 * 1. User speech/audio is forwarded to Gemini and NeuroCore.
 * 2. A final transcript is sent to the primary teacher.
 * 3. Only the primary teacher's TeacherDecision is accepted.
 * 4. Gemini speaks the exact teacher-authored text.
 * 5. The same transient teacher audio can be passed to NeuroCore and the playback mixer.
 */
class TeacherVoiceCoordinator(
    private val teacher: PrimaryTeacherGateway,
    private val gemini: GeminiVoiceGateway,
    private val neuroCore: NeuroCoreLearningGateway,
    private val output: TeacherVoiceOutput
) {
    private val sequence = AtomicLong(0L)
    @Volatile private var paused = false
    @Volatile private var closed = false
    @Volatile private var teacherAvailable = true
    private val latestSubmittedSequence = AtomicLong(0L)
    private val autonomousLearnerTurns = AtomicLong(0L)
    private companion object {
        const val MAX_AUTONOMOUS_LEARNER_TURNS = 3
    }

    /** Starts Gemini input capture; only final transcripts are allowed to reach the primary teacher. */
    fun startListening() {
        if (!canProcess() || !teacherAvailable) {
            output.onStatus(TeacherAuthorityPolicy.teacherUnavailableMessage())
            return
        }
        gemini.startListening(object : GeminiVoiceGateway.InputListener {
            override fun onTranscript(text: String, isFinal: Boolean) {
                if (!canProcess() || text.isBlank()) return
                if (isFinal) onFinalUserTranscript(text)
            }

            override fun onFailure(reason: String, quotaExhausted: Boolean) {
                if (!canProcess()) return
                paused = true
                gemini.stop()
                output.onStatus(
                    when {
                        quotaExhausted && reason.contains("бесплатная квота", ignoreCase = true) -> "FREE_QUOTA_EXHAUSTED:GEMINI — бесплатная квота Gemini для распознавания речи исчерпана. Платный режим не включён.",
                        quotaExhausted -> "Квота Gemini для распознавания речи в выбранном режиме исчерпана. Урок приостановлен.",
                        else -> "Gemini временно недоступен: $reason. Это не считается исчерпанием квоты. Урок приостановлен."
                    }
                )
            }
        })
        output.onStatus("Gemini слушает; главный учитель принимает педагогические решения")
    }

    fun setTeacherAvailable(available: Boolean) {
        teacherAvailable = available
        if (!available) {
            paused = true
            gemini.stop()
            output.onStatus(TeacherAuthorityPolicy.teacherUnavailableMessage())
        }
    }

    fun setPaused(value: Boolean) {
        paused = value
        if (value) gemini.stop()
        output.onStatus(if (value) "Обучение приостановлено" else "Обучение продолжено")
    }

    fun onUserAudio(
        pcm16: ByteArray,
        sampleRateHz: Int,
        channels: Int,
        sendToGemini: Boolean = true,
        sendToNeuroCore: Boolean = true
    ) {
        if (!canProcess() || pcm16.isEmpty() || sampleRateHz <= 0 || channels <= 0) return
        // Copies prevent a provider from retaining a caller-owned mutable audio buffer.
        val transientFrame = pcm16.copyOf()
        if (sendToGemini) gemini.sendUserAudio(transientFrame, sampleRateHz, channels)
        if (sendToNeuroCore) neuroCore.onUserAudio(transientFrame, sampleRateHz, channels)
    }

    fun onUserUtteranceStarted(sendToGemini: Boolean = true) {
        if (!canProcess()) return
        if (sendToGemini) gemini.startUserUtterance()
    }

    fun onUserUtteranceFinished(
        sendToGemini: Boolean = true,
        sendToNeuroCore: Boolean = true
    ) {
        if (!canProcess()) return
        if (sendToGemini) gemini.finishUserUtterance()
        if (sendToNeuroCore) neuroCore.finishUserUtterance()
    }

    /** Call only with a final transcript; interim transcripts are UI hints, not lesson turns. */
    fun onFinalUserTranscript(text: String, languageTag: String = "ru-RU") {
        if (!canProcess() || text.isBlank()) return
        if (!teacherAvailable) {
            output.onStatus(TeacherAuthorityPolicy.teacherUnavailableMessage())
            return
        }

        autonomousLearnerTurns.set(0L)
        val turn = LearnerTurn(text.trim(), languageTag, sequence.incrementAndGet())
        latestSubmittedSequence.set(turn.sequence)
        output.onStatus("Главный учитель анализирует ответ ученика…")
        teacher.submitLearnerTurn(turn) { result ->
            if (!canProcess() || turn.sequence != latestSubmittedSequence.get()) return@submitLearnerTurn
            result.fold(
                onSuccess = { decision -> executeTeacherDecision(turn, decision) },
                onFailure = { error -> handleTeacherFailure(error) }
            )
        }
    }

    private fun handleTeacherFailure(error: Throwable) {
        teacherAvailable = false
        paused = true
        gemini.stop()
        val providerError = error as? ProviderHttpException
        val errorText = error.message ?: "ошибка соединения"
        val explicitFreeRateLimit = errorText.contains("free model", ignoreCase = true) &&
            (errorText.contains("rate limit", ignoreCase = true) || errorText.contains("rate_limit", ignoreCase = true))
        val noFreeRoute = listOf("no free models available", "no free endpoints", "no endpoints available for free model")
            .any { errorText.contains(it, ignoreCase = true) }
        val quotaSignal = explicitFreeRateLimit || noFreeRoute || listOf(
            "quota", "resource_exhausted", "free tier", "billing",
            "free-models-per-day", "daily limit", "requests per day"
        ).any { errorText.contains(it, ignoreCase = true) }
        val quotaExhausted = quotaSignal && (
            providerError?.statusCode == 429 || providerError?.statusCode == 403 ||
                (providerError?.statusCode == 404 && noFreeRoute)
            )
        val freeQuotaExhausted = quotaExhausted && providerError?.billingMode != "PAID"
        output.onStatus(
            when {
                freeQuotaExhausted -> "FREE_QUOTA_EXHAUSTED:TEACHER — бесплатная квота главного учителя исчерпана. Платный режим не включён. Выбери платный режим вручную или заверши звонок.",
                quotaExhausted -> "Квота главного учителя в выбранном платном режиме исчерпана. Урок приостановлен.",
                else -> "Главный учитель временно недоступен: $errorText. Это не считается исчерпанием бесплатной квоты. Урок приостановлен."
            }
        )
    }

    private fun executeTeacherDecision(turn: LearnerTurn, decision: TeacherDecision) {
        if (!canProcess() || !teacherAvailable) return
        if (decision.textForLearner.isBlank()) {
            output.onStatus("Главный учитель вернул пустой ответ; урок ожидает корректного решения учителя.")
            return
        }
        if (!TeacherAuthorityPolicy.canMakeTeachingDecision(AiParticipantRole.PRIMARY_TEACHER)) {
            output.onStatus("Нарушена политика полномочий учителя; ответ не выполнен.")
            return
        }

        output.onTeacherText(decision.textForLearner)
        val request = VoiceExecutionRequest(
            teacherDecisionId = "teacher-turn-${turn.sequence}",
            textToSpeak = decision.textForLearner,
            languageTag = turn.languageTag
        )
        output.onStatus("Gemini озвучивает ответ главного учителя…")
        gemini.speak(request, object : GeminiVoiceGateway.SpeechListener {
            override fun onAudioChunk(pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
                if (!canProcess() || pcm16.isEmpty()) return
                val transientAudio = pcm16.copyOf()
                neuroCore.onTeacherAudio(transientAudio, sampleRateHz, channels)
                output.onGeminiAudio(transientAudio, sampleRateHz, channels)
            }

            override fun onCompleted() {
                if (canProcess()) {
                    neuroCore.finishTeacherUtterance()
                    if (decision.type == TeacherDecisionType.END_LESSON) {
                        output.onStatus("Главный учитель завершил урок")
                        return
                    }
                    output.onStatus("Ответ учителя озвучен; NeuroCore выполняет задание…")
                    val teacherRequestsAnotherLearnerTurn =
                        decision.type != TeacherDecisionType.WAIT_FOR_LEARNER &&
                            decision.type != TeacherDecisionType.END_LESSON &&
                            decision.expectsLearnerResponse
                    val autonomousLimitReached =
                        turn.isNeuroCoreResponse &&
                            autonomousLearnerTurns.get() >= MAX_AUTONOMOUS_LEARNER_TURNS
                    if (teacherRequestsAnotherLearnerTurn && !autonomousLimitReached) {
                        neuroCore.onTeacherDecision(
                            learnerText = turn.text,
                            teacherText = decision.textForLearner,
                            neuroCoreTask = decision.neuroCoreTask,
                            expectedAnswer = decision.expectedAnswer
                        ) { learnerResult ->
                            if (!canProcess() || turn.sequence != latestSubmittedSequence.get()) return@onTeacherDecision
                            learnerResult.fold(
                                onSuccess = { brainAnswer ->
                                    if (brainAnswer.isNotBlank()) {
                                        output.onNeuroCoreText(brainAnswer)
                                        autonomousLearnerTurns.incrementAndGet()
                                        val brainTurn = LearnerTurn(
                                            text = "Ответ NeuroCore на задание «${decision.neuroCoreTask}»:\n$brainAnswer",
                                            languageTag = turn.languageTag,
                                            sequence = sequence.incrementAndGet(),
                                            isNeuroCoreResponse = true
                                        )
                                        latestSubmittedSequence.set(brainTurn.sequence)
                                        output.onStatus("Главный учитель проверяет ответ, сформированный собственным ядром NeuroCore…")
                                        teacher.submitLearnerTurn(brainTurn) { evaluation ->
                                            if (!canProcess() || brainTurn.sequence != latestSubmittedSequence.get()) return@submitLearnerTurn
                                            evaluation.fold(
                                                onSuccess = { feedback -> executeTeacherDecision(brainTurn, feedback) },
                                                onFailure = { error -> handleTeacherFailure(error) }
                                            )
                                        }
                                    } else {
                                        output.onStatus("NeuroCore пока не сформировал ответ из усвоенных связей.")
                                    }
                                },
                                onFailure = { error ->
                                    output.onStatus("Ошибка обучения NeuroCore: ${error.message}")
                                }
                            )
                        }
                    } else {
                        output.onStatus(
                            when {
                                decision.type == TeacherDecisionType.WAIT_FOR_LEARNER ->
                                    "Главный учитель ожидает нового ответа пользователя"
                                autonomousLimitReached ->
                                    "NeuroCore выполнил ${MAX_AUTONOMOUS_LEARNER_TURNS} учебных шагов. Можно продолжить разговор."
                                !decision.expectsLearnerResponse ->
                                    "Главный учитель завершил этот шаг и ожидает пользователя"
                                else -> "Ответ учителя озвучен"
                            }
                        )
                    }
                }
            }

            override fun onFailure(reason: String, quotaExhausted: Boolean) {
                if (!canProcess()) return
                // Even if speech synthesis fails, do not discard the teacher's written lesson task.
                // The native brain still receives the text example and attempts its own continuation.
                if (!turn.isNeuroCoreResponse &&
                    decision.type != TeacherDecisionType.WAIT_FOR_LEARNER &&
                    decision.type != TeacherDecisionType.END_LESSON &&
                    decision.expectsLearnerResponse
                ) {
                    neuroCore.onTeacherDecision(
                        learnerText = turn.text,
                        teacherText = decision.textForLearner,
                        neuroCoreTask = decision.neuroCoreTask,
                        expectedAnswer = decision.expectedAnswer
                    ) { result ->
                        result.fold(
                            onSuccess = { brainAnswer ->
                                if (brainAnswer.isNotBlank()) {
                                    output.onNeuroCoreText(brainAnswer)
                                    output.onStatus("NeuroCore сохранил учебный пример и сформировал ответ; голос Gemini недоступен.")
                                } else {
                                    output.onStatus("NeuroCore получил задание, но пока не сформировал ответ.")
                                }
                            },
                            onFailure = { error ->
                                output.onStatus("Не удалось сохранить учебный пример NeuroCore: ${error.message}")
                            }
                        )
                    }
                }
                paused = true
                gemini.stop()
                output.onStatus(
                    when {
                        quotaExhausted && reason.contains("бесплатная квота", ignoreCase = true) -> "FREE_QUOTA_EXHAUSTED:GEMINI — бесплатная квота Gemini для синтеза речи исчерпана. Платный режим не включён.",
                        quotaExhausted -> "Квота Gemini для синтеза речи в выбранном режиме исчерпана. Урок приостановлен.",
                        else -> "Голосовой помощник Gemini временно недоступен: $reason. Это не считается исчерпанием квоты. Урок приостановлен."
                    }
                )
            }
        })
    }

    fun close() {
        closed = true
        paused = true
        gemini.stop()
    }

    private fun canProcess(): Boolean = !closed && !paused
}
