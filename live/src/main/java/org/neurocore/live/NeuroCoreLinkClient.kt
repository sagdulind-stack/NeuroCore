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
 * Client for the locally installed NeuroCore app. The service is explicitly addressed;
 * Android's signature permission ensures only a matching trusted signing identity can bind.
 */
class NeuroCoreLinkClient(
    context: Context,
    private val onStatus: (String) -> Unit,
    private val onGeneratedText: (String) -> Unit = {},
    private val onConnectionChanged: (Boolean) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private var service: Messenger? = null
    private var bound = false
    @Volatile private var pendingGeneratedTextCallback: ((String) -> Unit)? = null
    @Volatile private var pendingTeachTextCallback: ((Result<String>) -> Unit)? = null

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
            data.getString(KEY_GENERATED_TEXT)?.let { generated ->
                onGeneratedText(generated)
                pendingGeneratedTextCallback?.also { callback ->
                    pendingGeneratedTextCallback = null
                    callback(generated)
                }
            }
            val status = data.getString(KEY_STATUS)
                ?: if (data.getBoolean(KEY_BRAIN_RUNNING)) "NeuroCore подключён" else "NeuroCore доступен"
            onStatus(status)
        }
        true
    })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: android.os.IBinder?) {
            service = Messenger(binder)
            onConnectionChanged(true)
            onStatus("Соединение с NeuroCore установлено")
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
            onConnectionChanged(false)
            onStatus("Связь с NeuroCore потеряна")
        }

        override fun onBindingDied(name: ComponentName?) {
            service = null
            pendingGeneratedTextCallback?.also { callback ->
                pendingGeneratedTextCallback = null
                callback("")
            }
            onConnectionChanged(false)
            onStatus("Служба NeuroCore перезапущена; требуется переподключение")
            disconnect()
        }

        override fun onNullBinding(name: ComponentName?) {
            service = null
            pendingGeneratedTextCallback?.also { callback ->
                pendingGeneratedTextCallback = null
                callback("")
            }
            onConnectionChanged(false)
            onStatus("NeuroCore не предоставил интерфейс подключения")
            disconnect()
        }
    }

    fun connect() {
        if (bound) return
        val packageName = "org.neurocore.app"
        try {
            appContext.packageManager.getPackageInfo(packageName, PackageManager.GET_SERVICES)
        } catch (_: PackageManager.NameNotFoundException) {
            onConnectionChanged(false)
            onStatus("Приложение NeuroCore не установлено")
            return
        }

        val intent = Intent().setClassName(
            packageName,
            "org.neurocore.app.service.BrainService"
        )
        intent.action = "org.neurocore.app.action.LINK_START_BRAIN"

        try {
            appContext.startForegroundService(intent)
            bound = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            if (bound) onStatus("Запускаю NeuroCore и устанавливаю связь…")
            else {
                onConnectionChanged(false)
                onStatus("Не удалось подключиться к службе NeuroCore")
            }
        } catch (error: SecurityException) {
            onConnectionChanged(false)
            onStatus("Доступ запрещён: проверьте подписи и разрешение NeuroCore Link")
        } catch (error: Exception) {
            onConnectionChanged(false)
            onStatus("Не удалось запустить NeuroCore: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    fun isConnected(): Boolean = service != null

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
        try {
            target.send(message)
            return true
        } catch (_: RemoteException) {
            onStatus("Не удалось передать данные в NeuroCore")
            return false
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
        onConnectionChanged(false)
        if (bound) {
            try { appContext.unbindService(connection) } catch (_: IllegalArgumentException) { }
            bound = false
        }
    }

    companion object {
        private const val MSG_GET_STATUS = 1
        private const val MSG_STATUS = 2
        private const val MSG_TEACH_TEXT = 3
        private const val MSG_AUDIO_FRAME = 4
        private const val MSG_AUDIO_UTTERANCE_END = 5
        private const val MSG_GENERATE_TEXT = 6
        private const val KEY_BRAIN_RUNNING = "brain_running"
        private const val KEY_STATUS = "status"
        private const val KEY_PROMPT = "prompt"
        private const val KEY_TEXT = "text"
        private const val KEY_AUDIO = "audio"
        private const val KEY_AUDIO_COUNT = "audio_count"
        private const val KEY_GENERATED_TEXT = "generated_text"
        private const val KEY_ACCEPTED = "accepted"
        private const val KEY_LEARNED = "learned"
        private const val KEY_MAX_CHARACTERS = "max_characters"
    }
}
