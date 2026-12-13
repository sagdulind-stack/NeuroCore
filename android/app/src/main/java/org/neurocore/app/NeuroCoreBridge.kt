package org.neurocore.app

/** JNI boundary: the UI never manipulates individual neurons directly. */
object NeuroCoreBridge {
    private val loaded = try { System.loadLibrary("neurocore"); true }
        catch (_: UnsatisfiedLinkError) { false }

    external fun nativeStatus(): String
    external fun nativeStep(deltaSeconds: Double)
    external fun nativeProcessAudioFrame(samples: FloatArray, count: Int)
    external fun nativeSaveState(path: String): Boolean
    external fun nativeLoadState(path: String): Boolean

    fun status(): String = if (loaded) nativeStatus()
        else "Исходники ядра добавлены; нативная библиотека появится после разрешённой сборки."
    fun step(dt: Double) { if (loaded) nativeStep(dt) }
    fun processAudioFrame(samples: FloatArray, count: Int) {
        if (loaded && count > 0) nativeProcessAudioFrame(samples, count.coerceAtMost(samples.size))
    }
    fun saveState(path: String): Boolean = loaded && nativeSaveState(path)
    fun loadState(path: String): Boolean = loaded && nativeLoadState(path)
}
