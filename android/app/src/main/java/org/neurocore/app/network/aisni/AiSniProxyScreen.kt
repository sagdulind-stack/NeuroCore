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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
