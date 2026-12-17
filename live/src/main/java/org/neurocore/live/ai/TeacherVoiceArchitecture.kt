package org.neurocore.live.ai

/**
 * Defines the authority boundary for the three-part learning call.
 *
 * The configured primary teacher is the only pedagogical decision-maker. Gemini Live is a voice transport/renderer:
 * it may capture speech, return audio/transcription events, and speak text supplied by the
 * teacher, but it must not independently choose lessons, grade the learner, or replace the
 * teacher when the teacher is unavailable.
 *
 * This file is provider-neutral policy/contracts only. It does not contain API credentials,
 * network transport, or claim that either provider is connected.
 */
enum class AiParticipantRole {
    PRIMARY_TEACHER,
    VOICE_ASSISTANT,
    LEARNER
}

enum class TeacherDecisionType {
    EXPLAIN,
    ASK_QUESTION,
    CORRECT,
    ENCOURAGE,
    WAIT_FOR_LEARNER,
    END_LESSON
}

/** A decision authored by the primary teacher and executed by the call coordinator. */
data class TeacherDecision(
    val type: TeacherDecisionType,
    val textForLearner: String,
    val internalReason: String? = null,
    val expectsLearnerResponse: Boolean = true,
    /** A concrete task/question that the NeuroCore brain must attempt itself. */
    val neuroCoreTask: String = textForLearner,
    /** Optional verified target for supervised association learning; never fabricated by the client. */
    val expectedAnswer: String? = null
)

/** Events Gemini may return to the coordinator; they are evidence, not teaching decisions. */
sealed interface VoiceAssistantEvent {
    data class UserSpeechTranscript(val text: String, val isFinal: Boolean) : VoiceAssistantEvent
    data class AudioOutputChunk(val pcm16: ByteArray, val sampleRateHz: Int, val channels: Int) : VoiceAssistantEvent
    data class AudioInputChunk(val pcm16: ByteArray, val sampleRateHz: Int, val channels: Int) : VoiceAssistantEvent
    data class TransportFailure(val reason: String, val quotaExhausted: Boolean) : VoiceAssistantEvent
}

/**
 * The coordinator must obtain pedagogical decisions from the primary teacher. The voice
 * assistant receives only bounded execution requests and cannot be promoted to teacher.
 */
data class VoiceExecutionRequest(
    val teacherDecisionId: String,
    val textToSpeak: String,
    val languageTag: String = "ru-RU"
)

/** System instruction to apply to Gemini Live sessions. */
object GeminiVoiceRolePolicy {
    const val SYSTEM_INSTRUCTION = """
You are the voice assistant in a three-part educational call.
The configured primary teacher has sole authority over lesson goals, explanations,
questions, corrections, grading, and next teaching steps.
Your job is limited to capturing the user's speech, providing speech/transcription events,
and speaking the exact text supplied by the primary teacher.
Do not invent lessons, independently grade the learner, change the teacher's instructions,
or claim to be the primary teacher.
If the primary teacher is unavailable, tell the coordinator that the voice service is waiting.
Do not continue teaching or take over the lesson.
"""
}

/** Explicit fail-closed behavior: voice availability never changes teacher authority. */
object TeacherAuthorityPolicy {
    fun canMakeTeachingDecision(role: AiParticipantRole): Boolean =
        role == AiParticipantRole.PRIMARY_TEACHER

    fun canRenderTeacherText(role: AiParticipantRole): Boolean =
        role == AiParticipantRole.VOICE_ASSISTANT || role == AiParticipantRole.PRIMARY_TEACHER

    fun teacherUnavailableMessage(): String =
        "Главный учитель временно недоступен. Голосовой помощник не будет продолжать урок самостоятельно."
}
