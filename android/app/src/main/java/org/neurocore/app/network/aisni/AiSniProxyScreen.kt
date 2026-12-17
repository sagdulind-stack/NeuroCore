package org.neurocore.app.network.aisni

import android.content.Intent
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AiSniProxyScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var proxyIp by remember { mutableStateOf(DomainListRepository.proxyIp(context)) }
    var domainCount by remember { mutableStateOf(0) }
    var listSource by remember { mutableStateOf("Загружаю список…") }
    var updatedAt by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Прокси выключен") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    val vpnConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            ContextCompat.startForegroundService(context,
                Intent(context, AiSniProxyVpnService::class.java).setAction(AiSniProxyVpnService.ACTION_START))
        } else message = "Разрешение Android VPN не предоставлено. Подключение не запускалось."
    }

    LaunchedEffect(Unit) {
        val snapshot = withContext(Dispatchers.IO) { DomainListRepository.snapshot(context) }
        domainCount = snapshot.domains.size
        listSource = snapshot.source
        updatedAt = if (snapshot.updatedAt > 0) java.text.DateFormat.getDateTimeInstance().format(java.util.Date(snapshot.updatedAt)) else "неизвестно"
        while (true) {
            status = if (AiSniProxyVpnService.isRunning) "Подключено" else "Прокси выключен"
            delay(700)
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("AI SNI Proxy", style = MaterialTheme.typography.headlineSmall)
        HttpsSubscriptionSection()
        Text("Дополнительный сетевой модуль NeuroCore. Он меняет DNS-ответы только для доменов из списка, направляя их на SNI-прокси. Остальные DNS-запросы пересылаются обычному публичному DNS.")
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
            containerColor = if (AiSniProxyVpnService.isRunning) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
        )) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(status, style = MaterialTheme.typography.titleLarge)
                Text("$domainCount доменов в активном списке")
                Text("Источник: $listSource")
                Text("Обновлён: $updatedAt")
            }
        }
        OutlinedTextField(
            value = proxyIp, onValueChange = { proxyIp = it },
            label = { Text("IPv4-адрес SNI-прокси") },
            supportingText = { Text("По умолчанию: ${DomainListRepository.DEFAULT_PROXY_IP}") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        Button(onClick = {
            try {
                DomainListRepository.saveProxyIp(context, proxyIp.trim())
                if (AiSniProxyVpnService.isRunning) {
                    context.startService(Intent(context, AiSniProxyVpnService::class.java).setAction(AiSniProxyVpnService.ACTION_RELOAD))
                }
                message = "Адрес сохранён и применён."
            } catch (e: Exception) { message = e.message ?: "Не удалось сохранить адрес." }
        }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить адрес") }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                busy = true
                message = ""
                scope.launch {
                    try {
                        val snapshot = withContext(Dispatchers.IO) { DomainListRepository.refresh(context) }
                        domainCount = snapshot.domains.size
                        listSource = snapshot.source
                        updatedAt = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(snapshot.updatedAt))
                        if (AiSniProxyVpnService.isRunning) {
                            context.startService(Intent(context, AiSniProxyVpnService::class.java).setAction(AiSniProxyVpnService.ACTION_RELOAD))
                        }
                        message = "Список успешно обновлён и применён."
                    } catch (e: Exception) {
                        message = "Не удалось обновить список: ${e.message ?: "ошибка сети"}. Сохранён предыдущий список."
                    } finally { busy = false }
                }
            }, enabled = !busy, modifier = Modifier.weight(1f)) {
                Text(if (busy) "Обновление…" else "Обновить домены")
            }
            OutlinedButton(onClick = {
                if (AiSniProxyVpnService.isRunning) {
                    context.startService(Intent(context, AiSniProxyVpnService::class.java).setAction(AiSniProxyVpnService.ACTION_STOP))
                } else {
                    val consent = VpnService.prepare(context)
                    if (consent != null) vpnConsent.launch(consent)
                    else ContextCompat.startForegroundService(context,
                        Intent(context, AiSniProxyVpnService::class.java).setAction(AiSniProxyVpnService.ACTION_START))
                }
            }, modifier = Modifier.weight(1f)) {
                Text(if (AiSniProxyVpnService.isRunning) "Отключить" else "Подключить")
            }
        }
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
        Text("Как работает", style = MaterialTheme.typography.titleMedium)
        Text("• Android спрашивает разрешение на локальный VPN. Без согласия служба не запускается.")
        Text("• Через виртуальный интерфейс направляются только DNS-запросы к локальному DNS-адресу. Обычный интернет-трафик не туннелируется.")
        Text("• Для доменов из списка A-запрос получает IPv4 прокси-сервера. Для AAAA возвращается пустой ответ, поскольку текущий адрес прокси IPv4.")
        Text("• Остальные DNS-запросы пересылаются на 1.1.1.1 с резервом 8.8.8.8.")
        Text("• Отключение VPN-службы возвращает обычную сетевую конфигурацию Android. Обучение и память NeuroCore не затрагиваются.")
        Text("Ограничения и конфиденциальность", style = MaterialTheme.typography.titleMedium)
        Text("Приложения с собственным DNS-over-HTTPS/Private DNS, жёстко заданными IP-адресами или обходом системного DNS могут не использовать эти правила. Сама служба принимает DNS-запросы устройства по IPv4/UDP; DNS-over-TCP и IPv6 DNS-пакеты не перехватываются. Если внешний DNS возвращает усечённый UDP-ответ, служба пытается получить полный ответ по TCP и фрагментирует его для TUN. Другой активный VPN одновременно использовать нельзя.")
        Text("Соединения выбранных доменов проходят через сторонний SNI-прокси. Его оператор видит ваш IP, доменное имя из TLS SNI и сетевые метаданные. Содержимое HTTPS не расшифровывается. Используй этот сервер только если доверяешь его оператору; можно указать собственный IPv4 endpoint.")
    }
}

@Composable
private fun HttpsSubscriptionSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var subscriptions by remember { mutableStateOf(HttpsSubscriptionRepository.all(context)) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Добавь HTTPS-подписку, затем выбери сервер и подключи Xray VPN.") }
    var selectedUri by remember { mutableStateOf(XrayProfileStore.selectedUri(context).orEmpty()) }
    var connected by remember { mutableStateOf(XrayVpnService.isRunning) }
    val vpnConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            ContextCompat.startForegroundService(context, Intent(context, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_START))
        } else message = "Разрешение Android VPN не предоставлено."
    }

    LaunchedEffect(Unit) {
        while (true) {
            connected = XrayVpnService.isRunning
            delay(700)
        }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Подписки и Xray Core", style = MaterialTheme.typography.titleLarge)
            Text("Встроенный движок: официальный libXray v26.11.9. Импортируются VLESS, VMess AEAD, Trojan, Shadowsocks, SOCKS и Hysteria2.")
            OutlinedTextField(
                value = url, onValueChange = { url = it },
                label = { Text("HTTPS-ссылка подписки") },
                placeholder = { Text("https://example.com/subscription") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Button(enabled = !busy && url.trim().startsWith("https://", true), onClick = {
                busy = true
                message = "Загружаю подписку…"
                scope.launch {
                    try {
                        val imported = withContext(Dispatchers.IO) { HttpsSubscriptionRepository.import(context, url) }
                        subscriptions = HttpsSubscriptionRepository.all(context)
                        message = "Сохранено узлов: ${imported.profiles.size}."
                        url = ""
                    } catch (error: Exception) {
                        message = "Ошибка импорта: ${error.message ?: "неизвестная ошибка"}"
                    } finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Загрузка…" else "Добавить HTTPS-подписку") }

            if (subscriptions.isEmpty()) Text("Подписок пока нет.")
            subscriptions.forEach { sub ->
                HorizontalDivider()
                Text(sub.name, style = MaterialTheme.typography.titleMedium)
                Text("${sub.profiles.size} узлов · обновлено ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(sub.updatedAt))}", style = MaterialTheme.typography.bodySmall)
                sub.profiles.forEach { profile ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        RadioButton(selected = selectedUri == profile.uri, onClick = {
                            try {
                                XrayProfileStore.select(context, profile.uri, profile.name)
                                selectedUri = profile.uri
                                message = "Выбран сервер: ${profile.name}"
                            } catch (error: Exception) { message = error.message ?: "Не удалось выбрать сервер." }
                        })
                        Column(Modifier.weight(1f)) {
                            Text(profile.name, style = MaterialTheme.typography.bodyMedium)
                            Text(profile.protocol.uppercase(), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                OutlinedButton(onClick = {
                    HttpsSubscriptionRepository.remove(context, sub.id)
                    subscriptions = HttpsSubscriptionRepository.all(context)
                    if (selectedUri in sub.profiles.map { it.uri }) {
                        selectedUri = ""
                        message = "Подписка удалена. Выбери другой сервер."
                    }
                }) { Text("Удалить подписку") }
            }
            HorizontalDivider()
            Text(if (connected) "Xray VPN подключён" else "Xray VPN отключён", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(enabled = !connected && !busy && selectedUri.isNotBlank(), onClick = {
                    if (AiSniProxyVpnService.isRunning) {
                        message = "Сначала отключи AI SNI Proxy: одновременно может работать только один VPN."
                    } else {
                        val consent = VpnService.prepare(context)
                        if (consent != null) vpnConsent.launch(consent)
                        else ContextCompat.startForegroundService(context, Intent(context, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_START))
                    }
                }, modifier = Modifier.weight(1f)) { Text("Подключить Xray") }
                OutlinedButton(enabled = connected, onClick = {
                    context.startService(Intent(context, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_STOP))
                }, modifier = Modifier.weight(1f)) { Text("Отключить") }
            }
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            Text("Xray создаёт полноценный VPN-интерфейс с маршрутами IPv4 и IPv6 и передаёт файловый дескриптор в TUN движка. Приложение использует Android socket protection, чтобы соединения самого Xray не зацикливались в VPN. Проверка реальной работы требует сборки и подключения с телефона.", style = MaterialTheme.typography.bodySmall)
            Text("AI SNI Proxy и Xray VPN не могут быть активны одновременно — это ограничение Android VpnService, а не приложения.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
