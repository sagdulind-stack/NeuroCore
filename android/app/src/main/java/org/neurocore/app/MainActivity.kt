package org.neurocore.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import org.neurocore.app.service.BrainService

class MainActivity : ComponentActivity() {
    private var micEnabled by mutableStateOf(false)
    private var brainRunning by mutableStateOf(false)
    private var engineStatus by mutableStateOf("")

    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startWithMicrophone() else micEnabled = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engineStatus = NeuroCoreBridge.status()
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        Text("NeuroCore", style = MaterialTheme.typography.headlineLarge)
                        Text("Экспериментальный искусственный мозг")
                        Text(if (brainRunning) "Мозг работает" else "Мозг остановлен")
                        Text(engineStatus)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Слуховой вход — микрофон")
                            Switch(micEnabled, onCheckedChange = { if (it) requestMic() else stopMic() })
                        }
                        Button(onClick = { if (brainRunning) stopBrain() else startBrain() }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (brainRunning) "Полностью выключить мозг" else "Запустить мозг")
                        }
                        Text("Полное выключение останавливает симуляцию и сенсоры, но не должно удалять сохранённые знания.")
                        Text("Камера пока не активируется: зрительный вход будет подключён отдельным этапом.")
                    }
                }
            }
        }
    }

    private fun requestMic() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            startWithMicrophone()
        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }
    private fun startBrain() {
        brainRunning = true
        ContextCompat.startForegroundService(this, Intent(this, BrainService::class.java).setAction(BrainService.START_BRAIN))
    }
    private fun startWithMicrophone() {
        micEnabled = true; brainRunning = true
        ContextCompat.startForegroundService(this, Intent(this, BrainService::class.java).setAction(BrainService.START_WITH_MIC))
    }
    private fun stopMic() {
        micEnabled = false
        startService(Intent(this, BrainService::class.java).setAction(BrainService.STOP_MIC))
    }
    private fun stopBrain() {
        micEnabled = false; brainRunning = false
        stopService(Intent(this, BrainService::class.java))
    }
}
