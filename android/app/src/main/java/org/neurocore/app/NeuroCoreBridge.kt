package org.neurocore.app

/** JNI boundary: the UI never manipulates individual neurons directly. */
object NeuroCoreBridge {
    internal val stateLock = Any()
    private val loaded = try { System.loadLibrary("neurocore"); true }
        catch (_: UnsatisfiedLinkError) { false }

    fun isLoaded(): Boolean = loaded

    external fun nativeTeachRecentSegment(label: String, written: String): Long
    external fun nativeRecentSegmentStatus(): String
    external fun nativeRecognizeRecentSegment(): String
    external fun nativeTeachSound(label: String, written: String, cue: IntArray): Long
    external fun nativeRecognizeSound(cue: IntArray): String
    external fun nativeTeachRecentDialogue(userText: String, response: String): Long
    external fun nativeRecallRecentDialogue(): String
    external fun nativeRecallDialogueText(userText: String): String
    external fun nativeGetDialogueContext(): Long
    external fun nativeSetDialogueContext(id: Long): Boolean
    external fun nativeResetDialogueContext()
    external fun nativeResetModel()
    external fun nativeTeachRecentPhrase(meaning: String): Long
    external fun nativeRecognizeRecentPhrase(): String
    external fun nativeTeachPhrase(soundIds: LongArray, meaning: String): Long
    external fun nativeRecognizePhrase(soundIds: LongArray): String
    external fun nativeTeachVisual(label: String, cue: IntArray): Long
    external fun nativeRecognizeVisual(cue: IntArray): String
    external fun nativeObserveVisualFrame(): Long
    external fun nativeTeachVoiceSample(measuredPitch: Float, targetPitch: Float, measuredTilt: Float, targetTilt: Float)
    external fun nativeSaveLearning(path: String): Boolean
    external fun nativeLoadLearning(path: String): Boolean
    external fun nativeValidateLearning(path: String): Boolean
    external fun nativeStatus(): String
    external fun nativeTimingSnapshot(): String
    external fun nativeGraphSnapshot(): FloatArray
    external fun nativeGenerateVoice(durationMs: Int): ShortArray
    external fun nativeGenerateRecentSegment(): ShortArray
    external fun nativeGenerateRecentPhrase(): ShortArray
    external fun nativeGenerateLatestUtterance(): ShortArray
    external fun nativeGenerateWrittenForm(text: String): ShortArray
    external fun nativeLatestUtteranceRevision(): Long
    external fun nativeSetPushToTalkCapture(enabled: Boolean)
    external fun nativeLatestUtteranceAudio(): ShortArray
    external fun nativeLatestUtteranceCue(): IntArray
    external fun nativeClearLatestUtteranceAudio()
    external fun nativeDecodeLatestUtterance(): String
    external fun nativeObserveLatestUtterance(): String
    external fun nativeStep(deltaSeconds: Double)
    external fun nativeProcessAudioFrame(samples: FloatArray, count: Int)
    external fun nativeProcessVisualFrame(pixels: ByteArray, width: Int, height: Int)
    external fun nativeResetVisual()
    external fun nativeVisualRegionSummary(): String
    external fun nativeTeachVisualRegion(label: String, trackId: Long): Long
    external fun nativeRecognizeVisualRegions(): String
    external fun nativeRecentCue(): IntArray
    external fun nativeRecentSequence(): String
    external fun nativeRecentSpelling(): String
    external fun nativeClearCue()
    external fun nativeTeachMemory(label: String, cue: IntArray): Long
    external fun nativeTeachAssociation(response: String, cue: IntArray): Long
    external fun nativeRecallAssociation(cue: IntArray): String
    external fun nativeTeachTextAssociation(input: String, response: String, statePath: String): Long
    external fun nativeRecallTextAssociation(input: String): String
    external fun nativeTeachTextSequence(prompt: String, text: String, statePath: String): Int
    external fun nativeGenerateText(prompt: String, maxCharacters: Int): String
    external fun nativeTeachTemporalMemory(label: String, cue: IntArray): Long
    external fun nativeRecallTemporalMemory(cue: IntArray): String
    external fun nativeTeachTemporalAssociation(response: String, cue: IntArray): Long
    external fun nativeRecallTemporalAssociation(cue: IntArray): String
    external fun nativeFindMemory(cue: IntArray): Long
    external fun nativeRecallMemory(cue: IntArray): String
    external fun nativeMemorySummary(): String
    external fun nativeRelabelMemory(id: Long, label: String): Boolean
    external fun nativeForgetMemory(id: Long): Boolean
    external fun nativeValidateState(path: String): Boolean
    external fun nativeSaveState(path: String): Boolean
    external fun nativeLoadState(path: String): Boolean

    fun teachRecentSegment(label: String, written: String): Long = if (loaded) synchronized(stateLock) { nativeTeachRecentSegment(label, written) } else 0L
    fun recentSegmentStatus(): String = if (loaded) synchronized(stateLock) { nativeRecentSegmentStatus() } else "0"
    fun recognizeRecentSegment(): String = if (loaded) synchronized(stateLock) { nativeRecognizeRecentSegment() } else "0|0||"
    fun teachSound(label: String, written: String, cue: IntArray): Long = if (loaded) synchronized(stateLock) { nativeTeachSound(label, written, cue) } else 0L
    fun recognizeSound(cue: IntArray): String = if (loaded) synchronized(stateLock) { nativeRecognizeSound(cue) } else "0|0||"
    fun teachRecentDialogue(userText: String, response: String): Long = if (loaded) synchronized(stateLock) { nativeTeachRecentDialogue(userText, response) } else 0L
    fun recallRecentDialogue(): String = if (loaded) synchronized(stateLock) { nativeRecallRecentDialogue() } else "0|0|"
    fun recallDialogueText(userText: String): String = if (loaded) synchronized(stateLock) { nativeRecallDialogueText(userText) } else "0|0|"
    fun dialogueContext(): Long = if (loaded) synchronized(stateLock) { nativeGetDialogueContext() } else 0L
    fun setDialogueContext(id: Long): Boolean = loaded && synchronized(stateLock) { nativeSetDialogueContext(id) }
    fun resetDialogueContext() { if (loaded) synchronized(stateLock) { nativeResetDialogueContext() } }
    fun resetModel() { if (loaded) synchronized(stateLock) { nativeResetModel() } }
    fun teachRecentPhrase(meaning: String): Long = if (loaded) synchronized(stateLock) { nativeTeachRecentPhrase(meaning) } else 0L
    fun recognizeRecentPhrase(): String = if (loaded) synchronized(stateLock) { nativeRecognizeRecentPhrase() } else "0|0|"
    fun teachPhrase(ids: LongArray, meaning: String): Long = if (loaded) synchronized(stateLock) { nativeTeachPhrase(ids, meaning) } else 0L
    fun recognizePhrase(ids: LongArray): String = if (loaded) synchronized(stateLock) { nativeRecognizePhrase(ids) } else "0|0|"
    fun teachVisual(label: String, cue: IntArray): Long = if (loaded) synchronized(stateLock) { nativeTeachVisual(label, cue) } else 0L
    fun recognizeVisual(cue: IntArray): String = if (loaded) synchronized(stateLock) { nativeRecognizeVisual(cue) } else "0|0|"
    fun observeVisualFrame(): Long = if (loaded) synchronized(stateLock) { nativeObserveVisualFrame() } else 0L
    fun teachVoiceSample(measuredPitch: Float, targetPitch: Float, measuredTilt: Float, targetTilt: Float) { if (loaded) synchronized(stateLock) { nativeTeachVoiceSample(measuredPitch, targetPitch, measuredTilt, targetTilt) } }
    fun saveLearning(path: String): Boolean = loaded && synchronized(stateLock) { nativeSaveLearning(path) }
    fun loadLearning(path: String): Boolean = loaded && synchronized(stateLock) { nativeLoadLearning(path) }
    fun validateLearning(path: String): Boolean = loaded && synchronized(stateLock) { nativeValidateLearning(path) }
    fun generateVoice(durationMs: Int = 650): ShortArray =
        if (loaded) synchronized(stateLock) { nativeGenerateVoice(durationMs.coerceIn(150, 1500)) } else shortArrayOf()
    fun generateRecentSegment(): ShortArray = if (loaded) synchronized(stateLock) { nativeGenerateRecentSegment() } else shortArrayOf()
    fun generateRecentPhrase(): ShortArray = if (loaded) synchronized(stateLock) { nativeGenerateRecentPhrase() } else shortArrayOf()
    fun generateLatestUtterance(): ShortArray = if (loaded) synchronized(stateLock) { nativeGenerateLatestUtterance() } else shortArrayOf()
    fun generateWrittenForm(text: String): ShortArray = if (loaded && text.isNotBlank()) synchronized(stateLock) { nativeGenerateWrittenForm(text) } else shortArrayOf()
    fun latestUtteranceRevision(): Long = if (loaded) synchronized(stateLock) { nativeLatestUtteranceRevision() } else 0L
    fun setPushToTalkCapture(enabled: Boolean) { if (loaded) synchronized(stateLock) { nativeSetPushToTalkCapture(enabled) } }
    fun latestUtteranceAudio(): ShortArray = if (loaded) synchronized(stateLock) { nativeLatestUtteranceAudio() } else shortArrayOf()
    fun latestUtteranceCue(): IntArray = if (loaded) synchronized(stateLock) { nativeLatestUtteranceCue() } else intArrayOf()
    fun clearLatestUtteranceAudio() { if (loaded) synchronized(stateLock) { nativeClearLatestUtteranceAudio() } }
    fun decodeLatestUtterance(): String = if (loaded) synchronized(stateLock) { nativeDecodeLatestUtterance() } else ""
    fun observeLatestUtterance(): String = if (loaded) synchronized(stateLock) { nativeObserveLatestUtterance() } else ""
    fun graphSnapshot(): FloatArray = if (loaded) synchronized(stateLock) { nativeGraphSnapshot() } else floatArrayOf()
    fun timingSummary(): String = if (loaded) synchronized(stateLock) { nativeTimingSnapshot() } else "native timings unavailable"
    fun status(): String = if (loaded) synchronized(stateLock) { nativeStatus() }
        else "Исходники ядра добавлены; нативная библиотека появится после разрешённой сборки."
    fun step(dt: Double) { if (loaded) synchronized(stateLock) { nativeStep(dt) } }
    fun processAudioFrame(samples: FloatArray, count: Int) {
        if (loaded && count > 0) synchronized(stateLock) { nativeProcessAudioFrame(samples, count.coerceAtMost(samples.size)) }
    }
    fun processVisualFrame(pixels: ByteArray, width: Int, height: Int) {
        if (loaded && width > 0 && height > 0 && pixels.size >= width * height)
            synchronized(stateLock) { nativeProcessVisualFrame(pixels, width, height) }
    }
    fun resetVisual() { if (loaded) synchronized(stateLock) { nativeResetVisual() } }
    fun visualRegionSummary(): String = if (loaded) synchronized(stateLock) { nativeVisualRegionSummary() } else ""
    fun teachVisualRegion(label: String, trackId: Long): Long = if (loaded) synchronized(stateLock) { nativeTeachVisualRegion(label, trackId) } else 0L
    fun recognizeVisualRegions(): String = if (loaded) synchronized(stateLock) { nativeRecognizeVisualRegions() } else ""
    fun recentCue(): IntArray = if (loaded) synchronized(stateLock) { nativeRecentCue() } else intArrayOf()
    fun recentSequence(): String = if (loaded) synchronized(stateLock) { nativeRecentSequence() } else ""
    fun recentSpelling(): String = if (loaded) synchronized(stateLock) { nativeRecentSpelling() } else ""
    fun clearCue() { if (loaded) synchronized(stateLock) { nativeClearCue() } }
    fun teachMemory(label: String, cue: IntArray): Long =
        if (loaded) synchronized(stateLock) { nativeTeachMemory(label, cue) } else 0L
    fun teachAssociation(response: String, cue: IntArray): Long =
        if (loaded) synchronized(stateLock) { nativeTeachAssociation(response, cue) } else 0L
    fun recallAssociation(cue: IntArray): String =
        if (loaded) synchronized(stateLock) { nativeRecallAssociation(cue) } else "0|0|"
    fun teachTextAssociation(input: String, response: String, statePath: String): Long =
        if (loaded && input.isNotBlank() && response.isNotBlank()) synchronized(stateLock) {
            nativeTeachTextAssociation(input, response, statePath)
        } else 0L
    fun recallTextAssociation(input: String): String =
        if (loaded && input.isNotBlank()) synchronized(stateLock) { nativeRecallTextAssociation(input) } else "0|0|"
    fun teachTextSequence(prompt: String, text: String, statePath: String = ""): Int =
        if (loaded && prompt.isNotBlank() && text.isNotBlank()) synchronized(stateLock) { nativeTeachTextSequence(prompt, text, statePath) } else 0
    fun generateText(prompt: String, maxCharacters: Int = 160): String =
        if (loaded && prompt.isNotBlank()) synchronized(stateLock) { nativeGenerateText(prompt, maxCharacters.coerceIn(1, 2000)) } else ""
    fun teachTemporalMemory(label: String, cue: IntArray): Long =
        if (loaded) synchronized(stateLock) { nativeTeachTemporalMemory(label, cue) } else 0L
    fun recallTemporalMemory(cue: IntArray): String =
        if (loaded) synchronized(stateLock) { nativeRecallTemporalMemory(cue) } else "0|0|"
    fun teachTemporalAssociation(response: String, cue: IntArray): Long =
        if (loaded) synchronized(stateLock) { nativeTeachTemporalAssociation(response, cue) } else 0L
    fun recallTemporalAssociation(cue: IntArray): String =
        if (loaded) synchronized(stateLock) { nativeRecallTemporalAssociation(cue) } else "0|0|"
    fun findMemory(cue: IntArray): Long = if (loaded) synchronized(stateLock) { nativeFindMemory(cue) } else 0L
    fun recallMemory(cue: IntArray): String = if (loaded) synchronized(stateLock) { nativeRecallMemory(cue) } else "0|0|"
    fun memorySummary(): String = if (loaded) synchronized(stateLock) { nativeMemorySummary() } else "Нативное ядро ещё не собрано."
    fun relabelMemory(id: Long, label: String): Boolean = loaded && synchronized(stateLock) { nativeRelabelMemory(id, label) }
    fun forgetMemory(id: Long): Boolean = loaded && synchronized(stateLock) { nativeForgetMemory(id) }
    fun validateState(path: String): Boolean = loaded && synchronized(stateLock) { nativeValidateState(path) }
    fun saveState(path: String): Boolean = loaded && synchronized(stateLock) { nativeSaveState(path) }
    fun loadState(path: String): Boolean = loaded && synchronized(stateLock) { nativeLoadState(path) }
}
