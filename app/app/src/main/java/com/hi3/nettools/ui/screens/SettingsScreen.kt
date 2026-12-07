package com.hi3.nettools.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.ui.NettoolsViewModel

@Composable
fun SettingsScreen(vm: NettoolsViewModel, onDone: () -> Unit) {
    var url by remember { mutableStateOf(vm.baseUrl) }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Engine", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Engine base URL") },
            supportingText = {
                Text("Where the nettools engine is serving. On-device Termux: " +
                    "http://127.0.0.1:8787. A host on your LAN: http://<ip>:8787")
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { vm.updateBaseUrl(url); onDone() }) { Text("Save & connect") }

        Text("Theme", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Dark" to 0, "Light" to 1, "Stealth" to 2).forEach { (label, mode) ->
                FilterChip(
                    selected = vm.themeMode == mode,
                    onClick = { vm.setTheme(mode) },
                    label = { Text(label) },
                )
            }
        }

        Text(
            "The engine is the Python package in this repo. Run `nettools serve` " +
                "on this device (Termux) or any host on the network, then point this URL at it. " +
                "All 19 modules, help, and OTA come from the engine.",
            fontSize = 12.sp, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
