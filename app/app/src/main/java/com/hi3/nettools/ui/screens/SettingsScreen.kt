package com.hi3.nettools.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.ui.NettoolsViewModel

@Composable
fun SettingsScreen(vm: NettoolsViewModel, onDone: () -> Unit) {
    var url by remember { mutableStateOf(vm.baseUrl) }
    var apiKey by remember { mutableStateOf(vm.assessApiKey) }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // --- Engine mode ---
        Text("Engine mode", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (vm.standalone) "Standalone (on-device)" else "Network engine",
                            color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
                        Text(
                            if (vm.standalone)
                                "Tools run natively on this device. No server, works fully offline."
                            else
                                "Drives the Python engine over its API (all 25 modules).",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                        )
                    }
                    Switch(checked = vm.standalone, onCheckedChange = { vm.switchStandalone(it) })
                }
                Text(
                    "Standalone runs these natively, no root: netinfo, ping, dns, portscan, " +
                        "discover, traceroute*, fingerprint (banners), inventory*, http, tls, " +
                        "whois, wol, SSH terminal, and AI assess (needs an API key). Raw-packet and " +
                        "heavy-engine modules (forge, capture, mitm, dnsspoof, creds, vulnscan, " +
                        "msf, bruteforce) require Network engine mode.",
                    color = MaterialTheme.colorScheme.outline, fontSize = 11.sp,
                )
            }
        }

        // --- Network engine URL (only relevant in network mode) ---
        Text("Network engine", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Engine base URL") },
            supportingText = {
                Text("On-device Termux: http://127.0.0.1:8787 · a host on your LAN: http://<ip>:8787")
            },
            singleLine = true,
            enabled = !vm.standalone,
            modifier = Modifier.fillMaxWidth(),
        )
        Button(onClick = { vm.updateBaseUrl(url); onDone() }, enabled = !vm.standalone) {
            Text("Save & connect")
        }

        // --- Theme ---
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

        // --- AI assessment (the `assess` tool) ---
        Text("AI assessment", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("Anthropic API key") },
                    supportingText = {
                        Text("Used by the AI Assess tool. Stored only on this device, " +
                            "sent only to api.anthropic.com.")
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { vm.updateAssessKey(apiKey) }) { Text("Save key") }
                Text("Model", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "Haiku" to "claude-haiku-5-5",
                        "Sonnet" to "claude-sonnet-5-5",
                        "Opus" to "claude-opus-5-5",
                    ).forEach { (label, model) ->
                        FilterChip(
                            selected = vm.assessModel == model,
                            onClick = { vm.chooseAssessModel(model) },
                            label = { Text(label) },
                        )
                    }
                }
                Text("Faster and cheaper to the left. Haiku handles scan summaries well.",
                    color = MaterialTheme.colorScheme.outline, fontSize = 11.sp)
            }
        }

        // --- App updates (over the air from GitHub) ---
        Text("App updates", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurface)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Installed: v${vm.installedVersion}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace)
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { vm.checkForUpdate() },
                        enabled = vm.updateProgress < 0,
                    ) { Text("Check for updates") }
                    if (vm.updateStatus.isNotBlank())
                        Text(vm.updateStatus, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp)
                }
                if (vm.updateProgress >= 0) {
                    LinearProgressIndicator(
                        progress = { vm.updateProgress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val info = vm.updateInfo
                if (info != null && vm.updateProgress < 0) {
                    if (!info.notes.isNullOrBlank())
                        Text(info.notes, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp)
                    Button(onClick = { vm.downloadAndInstall() }) {
                        Text("Download & install v${info.versionName}")
                    }
                }
                Text("Pulls the latest build from the GitHub repo. Android will ask you to " +
                    "allow installs from this app the first time.",
                    color = MaterialTheme.colorScheme.outline, fontSize = 11.sp)
            }
        }

        Text(
            "Standalone needs no internet and no server — ideal for an isolated private " +
                "network. For the full offensive/root toolkit, run `nettools serve` (on this " +
                "device in Termux, or a host) and use Network engine mode.",
            fontSize = 12.sp, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
