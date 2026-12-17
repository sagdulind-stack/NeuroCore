package org.neurocore.live

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException

/**
 * Authenticated local IPC client for the separately installed NeuroCore app.
 * Binding is protected by NeuroCore's signature-level ACCESS_LINK permission.
 */
class NeuroCoreLinkClient(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onGeneratedText: (String) -> Unit = {},
    private val onConnectionChanged: (Boolean) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val preferences = appContext.getSharedPreferences("neurocore_live_link", Context.MODE_PRIVATE)
    private var service: Messenger? = null
    private var bound = false
    @Volatile private var servicePaired = false
    @Volatile private var pendingGeneratedTextCallback: ((String) -> Unit)? = null
    @Volatile private var pendingTeachTextCallback: ((Result<String>) -> Unit)? = null
    private var pendingReadyCallback: ((Result<Unit>) -> Unit)? = null
    private var pendingPairingCallback: ((Result<Unit>) -> Unit)? = null
    private var readinessPoll: Runnable? = null
    private var readinessTimeout: Runnable? = null
    private var pairingTimeout: Runnable? = null

    private val replyMessenger = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.what == MSG_STATUS) {
            val data = message.data
            if (data.containsKey(KEY_ACCEPTED)) {
                pendingTeachTextCallback?.also { callback ->
                    pendingTeachTextCallback = null
                    val statusText = data.getString(KEY_STATUS).orEmpty()
                    if (data.getBoolean(KEY_ACCEPTED) && data.getBoolean(KEY_LEARNED)) {
                        callback(Result.success(statusText))
                    } else {
                        callback(Result.failure(IllegalStateException(statusText.ifBlank { "NeuroCore не подтвердил сохранение учебного примера" })))
                    }
                }
            }

            if (data.containsKey(KEY_PAIRED)) {
                servicePaired = data.getBoolean(KEY_PAIRED, false)
                preferences.edit().putBoolean(KEY_PAIRED, servicePaired).apply()
            }
            if (data.getBoolean(KEY_PAIRING_CONFIRMED, false)) {
                servicePaired = true
                preferences.edit().putBoolean(KEY_PAIRED, true).apply()
                finishPairing(Result.success(Unit))
            } else if (data.containsKey(KEY_PAIRING_CONFIRMED)) {
                servicePaired = false
                preferences.edit().putBoolean(KEY_PAIRED, false).apply()
                finishPairing(Result.failure(IllegalStateException(data.getString(KEY_STATUS) ?: "NeuroCore отклонил соединение")))
            }

            val brainRunning = data.getBoolean(KEY_BRAIN_RUNNING, false)
            val nativeReady = data.getBoolean(KEY_NATIVE_READY, false)
            if (brainRunning && nativeReady) {
                finishReadiness(Result.success(Unit))
            }

            data.getString(KEY_GENERATED_TEXT)?.let { generated ->
                onGeneratedText(generated)
                pendingGeneratedTextCallback?.also { callback ->
                    pendingGeneratedTextCallback = null
                    callback(generated)
                }
            }
            val status = data.getString(KEY_STATUS)
                ?: if (brainRunning) "NeuroCore подключён" else "NeuroCore доступен"
            onStatus(status)
        }
        true
    })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: android.os.IBinder?) {
            service = binder?.let(::Messenger)
            onConnectionChanged(service != null)
            onStatus(if (service != null) "Связь с NeuroCore установлена, проверяю состояние мозга…" else "NeuroCore не предоставил IPC-интерфейс")
            requestStatus()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            pendingGeneratedTextCallback?.also { callback ->
                pendingGeneratedTextCallback = null
                callback("")
            }
            pendingTeachTextCallback?.also { callback ->
                pendingTeachTextCallback = null
                callback(Result.failure(IllegalStateException("Связь с NeuroCore потеряна")))
            }
            finishReadiness(Result.failure(IllegalStateException("Связь с NeuroCore потеряна")))
            finishPairing(Result.failure(IllegalStateException("Связь с NeuroCore потеряна")))
            onConnectionChanged(false)
            onStatus("Связь с NeuroCore потеряна")
        }

        override fun onBindingDied(name: ComponentName?) {
            service = null
            finishReadiness(Result.failure(IllegalStateException("Служба NeuroCore перезапущена")))
            finishPairing(Result.failure(IllegalStateException("Служба NeuroCore перезапущена")))
            onConnectionChanged(false)
            onStatus("Служба NeuroCore перезапущена; требуется переподключение")
            disconnect()
        }

        override fun onNullBinding(name: ComponentName?) {
            service = null
            finishReadiness(Result.failure(IllegalStateException("NeuroCore не предоставил интерфейс подключения")))
            finishPairing(Result.failure(IllegalStateException("NeuroCore не предоставил интерфейс подключения")))
            onConnectionChanged(false)
            onStatus("NeuroCore не предоставил интерфейс подключения")
            disconnect()
        }
    }

    fun connect() {
        if (bound || service != null) return
        val packageName = "org.neurocore.app"
        try {
            appContext.packageManager.getPackageInfo(packageName, PackageManager.GET_SERVICES)
        } catch (_: PackageManager.NameNotFoundException) {
            onConnectionChanged(false)
            val error = IllegalStateException("Приложение NeuroCore не установлено")
            onStatus(error.message ?: "Приложение NeuroCore не установлено")
            finishReadiness(Result.failure(error))
            return
        }

        val intent = brainServiceIntent()
        try {
            // Called from an explicit user action while Live is visible. This starts the
            // main brain without changing its microphone or self-speech preferences.
            appContext.startForegroundService(intent)
            bound = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            if (bound) onStatus("Запускаю основной мозг NeuroCore и устанавливаю защищённую связь…")
            else {
                onConnectionChanged(false)
                val error = IllegalStateException("Не удалось привязаться к службе NeuroCore")
                onStatus(error.message ?: "Не удалось привязаться к службе NeuroCore")
                finishReadiness(Result.failure(error))
            }
        } catch (error: SecurityException) {
            onConnectionChanged(false)
            onStatus("Доступ запрещён: приложения должны иметь одну доверенную подпись и разрешение NeuroCore Link")
            finishReadiness(Result.failure(error))
        } catch (error: Exception) {
            onConnectionChanged(false)
            onStatus("Не удалось запустить NeuroCore: ${error.message ?: error.javaClass.simpleName}")
            finishReadiness(Result.failure(error))
        }
    }

    private fun brainServiceIntent(): Intent =
        Intent().setClassName("org.neurocore.app", "org.neurocore.app.service.BrainService")
            .setAction(ACTION_START_BRAIN)

    fun isConnected(): Boolean = service != null
    fun isPaired(): Boolean = preferences.getBoolean(KEY_PAIRED, false)
    fun isServicePaired(): Boolean = servicePaired

    /**
     * First side initiates discovery from NeuroCore; this explicit action is the
     * second-side consent. Pairing is recorded only after the brain is verified ready.
     */
    fun confirmPairing(callback: (Result<Unit>) -> Unit) {
        if (isPaired() && servicePaired) {
            callback(Result.success(Unit))
            return
        }
        finishPairing(Result.failure(IllegalStateException("Предыдущий запрос соединения заменён")))
        ensureBrainRunning { ready ->
            ready.fold(
                onSuccess = {
                    pendingPairingCallback = callback
                    val sent = send(MSG_CONFIRM_PAIRING, Bundle())
                    if (!sent) {
                        finishPairing(Result.failure(IllegalStateException("Не удалось отправить подтверждение в NeuroCore")))
                    } else {
                        pairingTimeout = Runnable {
                            finishPairing(Result.failure(IllegalStateException("NeuroCore не ответил на подтверждение соединения")))
                        }.also { mainHandler.postDelayed(it, 5_000) }
                    }
                },
                onFailure = { callback(Result.failure(it)) }
            )
        }
    }

    /** Starts NeuroCore if needed and waits for a positive native-engine + simulation status. */
    fun ensureBrainRunning(callback: (Result<Unit>) -> Unit) {
        finishReadiness(Result.failure(IllegalStateException("Проверка готовности заменена новым запросом")))
        pendingReadyCallback = callback
        val alreadyBound = bound || service != null
        if (!alreadyBound) {
            connect()
        } else {
            // The main app may have explicitly shut down the brain while this client stayed bound.
            // Re-send the start action; the service safely no-ops when already running.
            try {
                appContext.startForegroundService(brainServiceIntent())
            } catch (error: Exception) {
                finishReadiness(Result.failure(error))
            }
        }
        if (service != null) requestStatus()
        if (pendingReadyCallback == null) return

        readinessTimeout = Runnable {
            finishReadiness(Result.failure(IllegalStateException("NeuroCore не подтвердил запуск мозга за 20 секунд")))
        }.also { mainHandler.postDelayed(it, 20_000) }

        val poll = object : Runnable {
            override fun run() {
                if (pendingReadyCallback == null) return
                if (service == null) {
                    if (!bound) connect()
                } else {
                    requestStatus()
                }
                mainHandler.postDelayed(this, 350)
            }
        }
        readinessPoll = poll
        mainHandler.post(poll)
    }

    private fun finishReadiness(result: Result<Unit>) {
        val callback = pendingReadyCallback ?: return
        pendingReadyCallback = null
        readinessPoll?.let(mainHandler::removeCallbacks)
        readinessPoll = null
        readinessTimeout?.let(mainHandler::removeCallbacks)
        readinessTimeout = null
        callback(result)
    }

    private fun finishPairing(result: Result<Unit>) {
        val callback = pendingPairingCallback ?: return
        pendingPairingCallback = null
        pairingTimeout?.let(mainHandler::removeCallbacks)
        pairingTimeout = null
        callback(result)
    }

    fun requestStatus() {
        send(MSG_GET_STATUS, Bundle())
    }

    /** Sends a text teaching pair into NeuroCore's existing local text-sequence learner. */
    fun teachText(prompt: String, text: String) {
        teachText(prompt, text, null)
    }

    /** Sends a supervised pair and waits for the main brain to confirm durable persistence. */
    fun teachText(prompt: String, text: String, callback: ((Result<String>) -> Unit)?) {
        if (prompt.isBlank() || text.isBlank()) {
            callback?.invoke(Result.failure(IllegalArgumentException("Учебный пример пустой")))
            return
        }
        if (service == null) {
            callback?.invoke(Result.failure(IllegalStateException("NeuroCore не подключён")))
            return
        }
        pendingTeachTextCallback = callback
        val sent = send(MSG_TEACH_TEXT, Bundle().apply {
            putString(KEY_PROMPT, prompt)
            putString(KEY_TEXT, text)
        })
        if (!sent) {
            pendingTeachTextCallback = null
            callback?.invoke(Result.failure(IllegalStateException("Не удалось передать учебный пример в NeuroCore")))
        }
    }

    /** Ask the on-device neural associations to continue a prompt using learned sequences. */
    fun generateText(prompt: String, maxCharacters: Int = 240) {
        generateText(prompt, maxCharacters, null)
    }

    /** Requests a native NeuroCore continuation and delivers the result to one pending callback. */
    fun generateText(prompt: String, maxCharacters: Int = 240, callback: ((String) -> Unit)?) {
        if (prompt.isBlank()) return
        if (service == null) {
            callback?.invoke("")
            onStatus("NeuroCore не подключён: ответ мозга получить невозможно")
            return
        }
        pendingGeneratedTextCallback = callback
        val sent = send(MSG_GENERATE_TEXT, Bundle().apply {
            putString(KEY_PROMPT, prompt)
            putInt(KEY_MAX_CHARACTERS, maxCharacters.coerceIn(1, 2000))
        })
        if (!sent) {
            pendingGeneratedTextCallback = null
            callback?.invoke("")
        }
    }

    /** Sends one short PCM-normalized frame at the core's 16 kHz mono rate. */
    fun sendAudioFrame(samples: FloatArray, count: Int = samples.size) {
        if (count <= 0 || count > samples.size || count > 320) return
        send(MSG_AUDIO_FRAME, Bundle().apply {
            putFloatArray(KEY_AUDIO, samples.copyOf(count))
            putInt(KEY_AUDIO_COUNT, count)
        })
    }

    fun finishAudioUtterance() {
        send(MSG_AUDIO_UTTERANCE_END, Bundle())
    }

    private fun send(what: Int, data: Bundle): Boolean {
        val target = service
        if (target == null) {
            onStatus("NeuroCore пока не подключён")
            return false
        }
        val message = Message.obtain(null, what).apply {
            this.data = data
            replyTo = replyMessenger
        }
        return try {
            target.send(message)
            true
        } catch (_: RemoteException) {
            onStatus("Не удалось передать данные в NeuroCore")
            false
        }
    }

    fun disconnect() {
        service = null
        pendingGeneratedTextCallback?.also { callback ->
            pendingGeneratedTextCallback = null
            callback("")
        }
        pendingTeachTextCallback?.also { callback ->
            pendingTeachTextCallback = null
            callback(Result.failure(IllegalStateException("Связь с NeuroCore закрыта")))
        }
        finishReadiness(Result.failure(IllegalStateException("Связь с NeuroCore закрыта")))
        finishPairing(Result.failure(IllegalStateException("Связь с NeuroCore закрыта")))
        onConnectionChanged(false)
        if (bound) {
            try { appContext.unbindService(connection) } catch (_: IllegalArgumentException) { }
            bound = false
        }
    }

    companion object {
        private const val ACTION_START_BRAIN = "org.neurocore.app.action.LINK_START_BRAIN"
        private const val MSG_GET_STATUS = 1
        private const val MSG_STATUS = 2
        private const val MSG_TEACH_TEXT = 3
        private const val MSG_AUDIO_FRAME = 4
        private const val MSG_AUDIO_UTTERANCE_END = 5
        private const val MSG_GENERATE_TEXT = 6
        private const val MSG_CONFIRM_PAIRING = 7
        private const val KEY_BRAIN_RUNNING = "brain_running"
        private const val KEY_NATIVE_READY = "native_ready"
        private const val KEY_STATUS = "status"
        private const val KEY_PROMPT = "prompt"
        private const val KEY_TEXT = "text"
        private const val KEY_AUDIO = "audio"
        private const val KEY_AUDIO_COUNT = "audio_count"
        private const val KEY_GENERATED_TEXT = "generated_text"
        private const val KEY_ACCEPTED = "accepted"
        private const val KEY_LEARNED = "learned"
        private const val KEY_MAX_CHARACTERS = "max_characters"
        private const val KEY_PAIRED = "live_paired"
        private const val KEY_PAIRING_CONFIRMED = "pairing_confirmed"
    }
}
