package org.neurocore.live

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                NeuroCoreLiveScreen()
            }
        }
    }
}

private enum class MicRoute(val title: String) {
    BOTH("Обоим"),
    CHATGPT("ChatGPT"),
    NEUROCORE("NeuroCore"),
    MUTED("Выкл.")
}

@Composable
private fun NeuroCoreLiveScreen() {
    var micRoute by remember { mutableStateOf(MicRoute.MUTED) }
    var chatGptPlayback by remember { mutableStateOf(true) }
    var neuroCorePlayback by remember { mutableStateOf(true) }
    var callPaused by remember { mutableStateOf(false) }
    var activeSpeaker by remember { mutableStateOf("Никто не говорит") }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF090D16)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "NeuroCore Live",
                color = Color.White,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = if (callPaused) "Звонок приостановлен" else "Комната совместного обучения",
                color = Color(0xFF9CAAC0),
                fontSize = 13.sp
            )

            Spacer(Modifier.height(38.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SpeakerOrb(
                    title = "ChatGPT",
                    subtitle = "Голосовой учитель",
                    color = Color(0xFF3988F5),
                    speaking = !callPaused && activeSpeaker == "ChatGPT"
                )
                SpeakerOrb(
                    title = "NeuroCore",
                    subtitle = "Своя нейросеть",
                    color = Color(0xFF16A477),
                    speaking = !callPaused && activeSpeaker == "NeuroCore"
                )
            }

            Spacer(Modifier.height(22.dp))
            Text(
                text = "Демонстрация состояний — голосовое соединение ещё не подключено",
                color = Color(0xFFFFC56D),
                fontSize = 11.sp
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { activeSpeaker = "ChatGPT" }) {
                    Text("Тест: ChatGPT")
                }
                OutlinedButton(onClick = { activeSpeaker = "NeuroCore" }) {
                    Text("Тест: NeuroCore")
                }
            }
            TextButtonLike(
                text = "Сбросить активного говорящего",
                onClick = { activeSpeaker = "Никто не говорит" }
            )

            Spacer(Modifier.weight(1f))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151D2B))
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Панель звонка",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text("Кому передавать звук микрофона", color = Color(0xFFB8C4D6), fontSize = 13.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        MicRoute.entries.forEach { route ->
                            FilterChip(
                                selected = micRoute == route,
                                onClick = { micRoute = route },
                                label = { Text(route.title, fontSize = 11.sp) }
                            )
                        }
                    }
                    PlaybackSwitch(
                        title = "Слышать ChatGPT",
                        checked = chatGptPlayback,
                        onCheckedChange = { chatGptPlayback = it }
                    )
                    PlaybackSwitch(
                        title = "Слышать NeuroCore",
                        checked = neuroCorePlayback,
                        onCheckedChange = { neuroCorePlayback = it }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            modifier = Modifier.weight(1f),
                            onClick = { callPaused = !callPaused }
                        ) {
                            Text(if (callPaused) "Вернуться в звонок" else "Пауза")
                        }
                        OutlinedButton(
                            modifier = Modifier.weight(1f),
                            onClick = {
                                callPaused = true
                                micRoute = MicRoute.MUTED
                                activeSpeaker = "Никто не говорит"
                            }
                        ) {
                            Text("Отключиться")
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Пока работает только макет управления. Реальные микрофоны, API и фоновый звонок будут подключены отдельными этапами.",
                color = Color(0xFF8290A5),
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun SpeakerOrb(
    title: String,
    subtitle: String,
    color: Color,
    speaking: Boolean
) {
    val infinite = rememberInfiniteTransition(label = "orb")
    val pulse by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val scale by animateFloatAsState(
        targetValue = if (speaking) pulse else 1f,
        animationSpec = tween(220),
        label = "orbScale"
    )

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = color, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(3.dp))
        Text(subtitle, color = Color(0xFF8998AD), fontSize = 11.sp)
        Spacer(Modifier.height(17.dp))
        Box(
            modifier = Modifier
                .size(118.dp)
                .scale(scale)
                .background(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            color.copy(alpha = 0.95f),
                            color.copy(alpha = 0.58f),
                            color.copy(alpha = 0.16f)
                        )
                    ),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(78.dp)
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.White.copy(alpha = 0.42f), color, color.copy(alpha = 0.72f))
                        ),
                        shape = CircleShape
                    )
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (speaking) "Говорит" else "Ожидает",
            color = if (speaking) color else Color(0xFF9CAAC0),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun PlaybackSwitch(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = Color.White, fontSize = 14.sp)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun TextButtonLike(text: String, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick) {
        Text(text, color = Color(0xFF9CAAC0), fontSize = 12.sp)
    }
}
