package org.neurocore.app.network.aisni

import android.net.VpnService
import java.lang.reflect.Proxy
import org.json.JSONObject

/**
 * Runtime adapter for the official gomobile libXray AAR.
 * Reflection keeps the app source compilable while the pinned AAR is fetched
 * and verified by the Gradle task.
 */
internal object LibXrayBridge {
    private const val BINDING_CLASS = "libXray.LibXray"
    private const val API_VERSION = 3
    @Volatile private var binding: Class<*>? = null
    @Volatile private var controller: Any? = null

    private fun api(): Class<*> = binding ?: Class.forName(BINDING_CLASS).also { binding = it }

    private fun invoke(request: JSONObject): JSONObject {
        val method = api().methods.firstOrNull {
            it.name.equals("invoke", true) && it.parameterTypes.contentEquals(arrayOf(String::class.java))
        } ?: error("В libXray не найден метод Invoke(String). Проверь версию Android AAR.")
        val raw = method.invoke(null, request.toString()) as? String
            ?: error("libXray вернула пустой ответ.")
        val response = JSONObject(raw)
        check(response.optBoolean("success")) {
            response.optString("error").ifBlank { "Xray Core вернул неизвестную ошибку." }
        }
        return response.optJSONObject("data") ?: JSONObject()
    }

    fun convertShareLinks(uri: String): JSONObject = invoke(
        JSONObject().put("apiVersion", API_VERSION)
            .put("method", "convertShareLinksToXrayJson")
            .put("payload", JSONObject().put("text", uri))
    )

    fun start(service: VpnService, tunFd: Int, outbound: JSONObject) {
        registerSocketProtection(service)
        val outbounds = org.json.JSONArray()
            .put(outbound.put("tag", "proxy"))
            .put(JSONObject().put("protocol", "freedom").put("tag", "direct"))
            .put(JSONObject().put("protocol", "blackhole").put("tag", "block"))
        val config = JSONObject()
            .put("log", JSONObject().put("loglevel", "warning"))
            .put("inbounds", org.json.JSONArray().put(
                JSONObject().put("tag", "tun-in").put("protocol", "tun")
                    .put("settings", JSONObject().put("mtu", 1500))
            ))
            .put("outbounds", outbounds)
            .put("routing", JSONObject().put("domainStrategy", "AsIs")
                .put("rules", org.json.JSONArray().put(
                    JSONObject().put("type", "field").put("inboundTag", org.json.JSONArray().put("tun-in"))
                        .put("outboundTag", "proxy")
                )))
            .put("env", JSONObject().put("xray.tun.fd", tunFd.toString()))

        val controllerObject = controller ?: createController(service).also { controller = it }
        callController("registerDialerController", controllerObject)
        callController("registerListenerController", controllerObject)
        callSetDns(controllerObject, "1.1.1.1:53")
        try {
            invoke(JSONObject().put("apiVersion", API_VERSION).put("method", "runXray")
                .put("payload", JSONObject().put("xrayJson", config.toString())))
        } catch (error: Throwable) {
            runCatching { callStatic("resetDNS") }
            throw error
        }
        val state = invoke(JSONObject().put("apiVersion", API_VERSION).put("method", "getXrayState"))
        check(state.optBoolean("running")) { "Xray не подтвердил запуск." }
    }

    fun stop() {
        runCatching {
            invoke(JSONObject().put("apiVersion", API_VERSION).put("method", "stopXray"))
        }.also {
            runCatching { callStatic("resetDNS") }
        }
    }

    fun isRunning(): Boolean = runCatching {
        invoke(JSONObject().put("apiVersion", API_VERSION).put("method", "getXrayState"))
            .optBoolean("running")
    }.getOrDefault(false)

    private fun registerSocketProtection(service: VpnService) {
        val api = api()
        val iface = api.classLoader?.loadClass("libXray.DialerController")
            ?: Class.forName("libXray.DialerController")
        val proxy = Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { _, method, args ->
            if (method.name.equals("protectFd", true) || method.name.equals("protect", true)) {
                val fd = (args?.firstOrNull() as? Number)?.toInt() ?: return@newProxyInstance false
                service.protect(fd)
            } else null
        }
        controller = proxy
    }

    private fun createController(service: VpnService): Any {
        registerSocketProtection(service)
        return controller ?: error("Не удалось создать VPN socket controller.")
    }

    private fun callController(name: String, value: Any) {
        val method = api().methods.firstOrNull {
            it.name.equals(name, true) && it.parameterTypes.size == 1
        } ?: error("В libXray не найден $name.")
        method.invoke(null, value)
    }

    private fun callSetDns(value: Any, address: String) {
        val method = api().methods.firstOrNull {
            it.name.equals("setDNS", true) && it.parameterTypes.size == 2
        } ?: error("В libXray не найден Android SetDNS.")
        method.invoke(null, value, address)
    }

    private fun callStatic(name: String) {
        api().methods.firstOrNull { it.name.equals(name, true) && it.parameterTypes.isEmpty() }
            ?.invoke(null)
    }
}
