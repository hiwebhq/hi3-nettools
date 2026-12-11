package com.hi3.nettools.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.data.Prefs
import com.hi3.nettools.ui.NettoolsViewModel

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: NettoolsViewModel, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var url by remember { mutableStateOf(vm.baseUrl) }
    var apiKey by remember { mutableStateOf(vm.assessApiKey) }
    var sshAutoConnect by remember { mutableStateOf(prefs.sshAutoConnect) }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // --- Engine mode ---
        SectionHeader("Engine mode", "Engine mode",
            "Standalone runs the tools natively on this device, with no server and no " +
                "internet, so it works on an isolated network. These run natively, no root: " +
                "netinfo, ping, dns, portscan, discover, traceroute, fingerprint, inventory, " +
                "services, http, tls, whois, wol, speed test, internet checks, Wi-Fi, SSH, and " +
                "AI assess (needs a key).\n\nNetwork engine drives the Python engine over its " +
                "API and adds the raw-packet and heavy-engine modules (forge, capture, mitm, " +
                "dnsspoof, creds, vulnscan, msf, bruteforce). Run `nettools serve` on this " +
                "device in Termux, or on a host, then set its URL below.")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (vm.standalone) "Standalone (on-device)" else "Network engine",
                    Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
                Switch(checked = vm.standalone, onCheckedChange = { vm.switchStandalone(it) })
            }
        }

        // --- Network engine URL (only in network mode) ---
        if (!vm.standalone) {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("Engine base URL") },
                supportingText = { Text("Termux: http://127.0.0.1:8787 · LAN host: http://<ip>:8787") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = { vm.updateBaseUrl(url); onDone() }) { Text("Save & connect") }
        }

        // --- Theme ---
        SectionHeader("Theme")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Auto follows the device's system light/dark setting.
            listOf("Dark" to 0, "Light" to 1, "Auto" to 3, "Stealth" to 2).forEach { (label, mode) ->
                FilterChip(
                    selected = vm.themeMode == mode,
                    onClick = { vm.setTheme(mode) },
                    label = { Text(label) },
                )
            }
        }

        // --- SSH terminal ---
        SectionHeader("SSH terminal", "SSH terminal",
            "When auto-open is on, the SSH Terminal reconnects your last session as soon " +
                "as the screen opens, so you land straight in the shell. Turn it off here, " +
                "or on the terminal's own form after you disconnect, to go back to the " +
                "connect form and the saved-session list first.")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (sshAutoConnect) "Auto-open last session" else "Show connect form first",
                    Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
                Switch(checked = sshAutoConnect, onCheckedChange = {
                    sshAutoConnect = it; prefs.sshAutoConnect = it
                })
            }
        }

        // --- AI features (master switch + the assess key/model) ---
        SectionHeader("AI features", "AI features",
            "The AI features (the Ask NetTools command bar, the Explain action on results, " +
                "and the AI Assess tool) send text to Claude. Turn them all off here to hide " +
                "them. When on, each call goes only to api.anthropic.com with the key below, " +
                "which is stored only on this device. Faster, cheaper models are to the left; " +
                "Haiku handles scan summaries well.")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (vm.aiEnabled) "AI features on" else "AI features off",
                    Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurface, fontSize = 15.sp)
                Switch(checked = vm.aiEnabled, onCheckedChange = { vm.switchAi(it) })
            }
        }
        if (vm.aiEnabled) {
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("Anthropic API key") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.updateAssessKey(apiKey) }) { Text("Save key") }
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
        }

        // --- App updates (over the air from GitHub) ---
        SectionHeader("App updates", "App updates",
            "Pulls the latest build straight from the GitHub repo. Android will ask you to " +
                "allow installs from this app the first time you accept one.")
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
            }
        }
    }
}

/** A section title with an optional ⓘ that opens a dialog, so long explanations
 *  live behind a tap instead of filling the screen. */
@Composable
private fun SectionHeader(title: String, infoTitle: String? = null, infoText: String? = null) {
    var open by remember { mutableStateOf(false) }
    if (open && infoText != null) {
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
            title = { Text(infoTitle ?: title, fontSize = 18.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(infoText, fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, fontSize = 17.sp, color = MaterialTheme.colorScheme.onSurface)
        if (infoText != null) {
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = { open = true }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Outlined.Info, contentDescription = "About $title",
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(17.dp))
            }
        }
    }
}
