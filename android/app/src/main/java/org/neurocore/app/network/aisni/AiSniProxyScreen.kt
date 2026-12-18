package org.neurocore.app.network.aisni

import android.content.Intent
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val NetworkAccent = Color(0xFF63D6C5)
private val NetworkBlue = Color(0xFF548CFF)

@Composable
fun AiSniProxyScreen() {
    val context = androidx.compose.ui.platform.LocalContext.current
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
        try {
            val snapshot = withContext(Dispatchers.IO) { DomainListRepository.snapshot(context) }
            domainCount = snapshot.domains.size
            listSource = snapshot.source
            updatedAt = if (snapshot.updatedAt > 0) {
                java.text.DateFormat.getDateTimeInstance().format(java.util.Date(snapshot.updatedAt))
            } else "неизвестно"
        } catch (error: Exception) {
            domainCount = 0
            listSource = "Список временно недоступен"
            updatedAt = "неизвестно"
            message = "Не удалось загрузить список доменов: ${error.message ?: "ошибка чтения данных"}"
        }
        while (true) {
            status = if (AiSniProxyVpnService.isRunning) "Подключено" else "Прокси выключен"
            delay(700)
        }
    }

    val connected = AiSniProxyVpnService.isRunning
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("NEUROCORE  /  NETWORK", color = NetworkBlue, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            Text("Сетевое\nподключение", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, lineHeight = 38.sp)
            Text("Управляй VPN, серверами и правилами маршрутизации в одном месте.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = Color.Transparent)
        ) {
            Box(
                Modifier.fillMaxWidth().background(
                    Brush.linearGradient(listOf(Color(0xFF142A46), Color(0xFF17223B), Color(0xFF163A43))),
                    RoundedCornerShape(28.dp)
                ).padding(20.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.size(11.dp).clip(CircleShape).background(if (connected) NetworkAccent else Color(0xFFFFB86B)))
                        Text(if (connected) "VPN АКТИВЕН" else "VPN НЕ ПОДКЛЮЧЁН", color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        Spacer(Modifier.weight(1f))
                        Text("AI SNI", color = NetworkAccent, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                    Text(status, color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text("$domainCount доменов в списке маршрутизации", color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (AiSniProxyVpnService.isRunning) {
                                    context.startService(Intent(context, AiSniProxyVpnService::class.java).setAction(AiSniProxyVpnService.ACTION_STOP))
                                } else {
                                    val consent = VpnService.prepare(context)
                                    if (consent != null) vpnConsent.launch(consent)
                                    else ContextCompat.startForegroundService(context,
                                        Intent(context, AiSniProxyVpnService::class.java).setAction(AiSniProxyVpnService.ACTION_START))
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = if (connected) Color(0xFF263B55) else NetworkAccent, contentColor = if (connected) Color.White else Color(0xFF082B2B)),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.weight(1f)
                        ) { Text(if (connected) "Отключить VPN" else "Подключить VPN", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }

        HttpsSubscriptionSection()

        SectionHeading("Настройки AI SNI Proxy", "Точечная маршрутизация доменов через SNI-прокси.")
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = proxyIp, onValueChange = { proxyIp = it },
                    label = { Text("IPv4-адрес SNI-прокси") },
                    supportingText = { Text("По умолчанию: ${DomainListRepository.DEFAULT_PROXY_IP}") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp)
                )
                Button(onClick = {
                    try {
                        DomainListRepository.saveProxyIp(context, proxyIp.trim())
                        if (AiSniProxyVpnService.isRunning) {
                            context.startService(Intent(context, AiSniProxyVpnService::class.java).setAction(AiSniProxyVpnService.ACTION_RELOAD))
                        }
                        message = "Адрес сохранён и применён."
                    } catch (e: Exception) { message = e.message ?: "Не удалось сохранить адрес." }
                }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                    Text("Сохранить адрес")
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Список доменов", fontWeight = FontWeight.SemiBold)
                        Text("Источник: $listSource", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Обновлён: $updatedAt", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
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
                        },
                        shape = RoundedCornerShape(14.dp)
                    ) { Text(if (busy) "Загрузка…" else "Обновить") }
                }
                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.bodySmall)
            }
        }

        SectionHeading("Как это работает", "Прозрачные правила без скрытого перехвата содержимого.")
        InfoCard("01", "Разрешение Android", "VPN включается только после системного подтверждения пользователя.")
        InfoCard("02", "DNS-маршрутизация", "Через локальный интерфейс проходят только DNS-запросы к виртуальному DNS-адресу.")
        InfoCard("03", "Выбранные домены", "Для доменов из списка A-запрос получает IPv4 прокси-сервера. Остальные DNS-запросы пересылаются на 1.1.1.1 с резервом 8.8.8.8.")
        InfoCard("04", "Отключение", "Остановка службы возвращает обычную сетевую конфигурацию Android. Обучение и память NeuroCore не затрагиваются.")

        SectionHeading("Конфиденциальность и ограничения", "Что важно знать перед подключением.")
        Text("Приложения с собственным DNS-over-HTTPS/Private DNS, жёстко заданными IP-адресами или обходом системного DNS могут не использовать эти правила. Служба принимает DNS-запросы устройства по IPv4/UDP; DNS-over-TCP и IPv6 DNS-пакеты не перехватываются. Другой активный VPN одновременно использовать нельзя.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Text("Соединения выбранных доменов проходят через сторонний SNI-прокси. Его оператор видит ваш IP, доменное имя из TLS SNI и сетевые метаданные. Содержимое HTTPS не расшифровывается. Используй этот сервер только если доверяешь его оператору; можно указать собственный IPv4 endpoint.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun HttpsSubscriptionSection() {
    val context = androidx.compose.ui.platform.LocalContext.current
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

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Xray VPN", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("Полноценный VPN-туннель", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Surface(shape = RoundedCornerShape(50), color = if (connected) NetworkAccent.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant) {
                    Text(if (connected) "АКТИВЕН" else "ВЫКЛЮЧЕН", modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = if (connected) NetworkAccent else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("Встроенный движок libXray v26.11.9. Поддерживаются VLESS, VMess AEAD, Trojan, Shadowsocks, SOCKS и Hysteria2.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = url, onValueChange = { url = it },
                label = { Text("HTTPS-ссылка подписки") },
                placeholder = { Text("https://example.com/subscription") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)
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
            }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Text(if (busy) "Загрузка подписки…" else "＋  Добавить подписку")
            }

            if (subscriptions.isEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), shape = RoundedCornerShape(16.dp)) {
                    Text("Подписок пока нет. Добавь HTTPS-ссылку, чтобы импортировать серверы.", modifier = Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            subscriptions.forEach { sub ->
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(sub.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("${sub.profiles.size} узлов · обновлено ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(sub.updatedAt))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                sub.profiles.forEach { profile ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().border(1.dp, if (selectedUri == profile.uri) NetworkBlue.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)),
                        shape = RoundedCornerShape(16.dp),
                        color = if (selectedUri == profile.uri) NetworkBlue.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface
                    ) {
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selectedUri == profile.uri, onClick = {
                                try {
                                    XrayProfileStore.select(context, profile.uri, profile.name)
                                    selectedUri = profile.uri
                                    message = "Выбран сервер: ${profile.name}"
                                } catch (error: Exception) { message = error.message ?: "Не удалось выбрать сервер." }
                            })
                            Column(Modifier.weight(1f).padding(vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(profile.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(profile.protocol.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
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
                }, shape = RoundedCornerShape(14.dp)) { Text("Удалить подписку") }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(enabled = !connected && !busy && selectedUri.isNotBlank(), onClick = {
                    if (AiSniProxyVpnService.isRunning) {
                        message = "Сначала отключи AI SNI Proxy: одновременно может работать только один VPN."
                    } else {
                        val consent = VpnService.prepare(context)
                        if (consent != null) vpnConsent.launch(consent)
                        else ContextCompat.startForegroundService(context, Intent(context, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_START))
                    }
                }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) { Text("Подключить") }
                OutlinedButton(enabled = connected, onClick = {
                    context.startService(Intent(context, XrayVpnService::class.java).setAction(XrayVpnService.ACTION_STOP))
                }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp)) { Text("Отключить") }
            }
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
            Text("Xray создаёт VPN-интерфейс с маршрутами IPv4 и IPv6. Приложение защищает исходящие сокеты Xray от VPN-петли. Реальную работу нужно подтвердить на устройстве.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("AI SNI Proxy и Xray VPN не могут быть активны одновременно — это ограничение Android VpnService.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SectionHeading(title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InfoCard(number: String, title: String, description: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.padding(15.dp), horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.Top) {
            Surface(shape = RoundedCornerShape(11.dp), color = NetworkBlue.copy(alpha = 0.13f)) {
                Text(number, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp), color = NetworkBlue, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
