package com.hi3.nettools.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.model.Param
import com.hi3.nettools.model.Tool
import com.hi3.nettools.net.NetworkContext
import com.hi3.nettools.ui.NettoolsViewModel

@Composable
fun ToolDetailScreen(vm: NettoolsViewModel, tool: Tool) {
    // Per-tool parameter values, seeded with defaults.
    val values = remember(tool.id) {
        mutableStateMapOf<String, String>().apply {
            tool.params.forEach { put(it.name, it.default ?: "") }
        }
    }
    var helpOpen by remember(tool.id) { mutableStateOf(false) }

    // The device's current network, for one-tap fills on CIDR/host fields.
    val context = LocalContext.current
    val netSuggest = remember { NetworkContext.current(context) }

    // The Wi-Fi scan tool needs location permission; ask for it when it opens.
    if (tool.id == "wifi") {
        val permLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(tool.id) {
            val granted = context.checkSelfPermission(
                android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) permLauncher.launch(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tool.name, fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f))
                RiskBadge(tool.danger)
            }
            Text(tool.summary + if (tool.needsRoot) "  (needs root)" else "",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)

            if (tool.doc.isNotBlank()) {
                TextButton(onClick = { helpOpen = !helpOpen }, contentPadding = ButtonDefaults.TextButtonContentPadding) {
                    Icon(if (helpOpen) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                    Text("Help")
                }
                if (helpOpen) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Text(tool.doc, modifier = Modifier.padding(14.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    }
                }
            }

            tool.params.forEach { p ->
                ParamField(p, values[p.name] ?: "", netSuggest) { values[p.name] = it }
            }

            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = { vm.run(tool, values.toMap()) },
                    enabled = tool.available && !vm.running,
                ) { Text("Run") }
                if (vm.running) {
                    Button(
                        onClick = { vm.cancel() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text("Stop") }
                }
                Text(vm.jobState, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Console(vm)
    }
}

@Composable
private fun ParamField(
    p: Param,
    value: String,
    netSuggest: NetworkContext.Suggestions,
    onChange: (String) -> Unit,
) {
    when (p.type) {
        "bool" -> Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = value.equals("true", true) || value == "1",
                onCheckedChange = { onChange(if (it) "true" else "false") })
            Spacer(Modifier.width(10.dp))
            Column {
                Text(p.label, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
                if (p.help.isNotBlank())
                    Text(p.help, color = MaterialTheme.colorScheme.outline, fontSize = 11.sp)
            }
        }
        "choice" -> ChoiceField(p, value, onChange)
        else -> Column {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                label = { Text(p.label + if (p.required) " *" else "") },
                placeholder = { if (p.placeholder.isNotBlank()) Text(p.placeholder) },
                supportingText = { if (p.help.isNotBlank()) Text(p.help) },
                singleLine = true,
                keyboardOptions = if (p.type == "int")
                    KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
                modifier = Modifier.fillMaxWidth(),
            )
            NetworkQuickFill(p, netSuggest, onChange)
        }
    }
}

/** One-tap fills from the device's current network, on CIDR/host fields. */
@Composable
private fun NetworkQuickFill(
    p: Param,
    s: NetworkContext.Suggestions,
    onChange: (String) -> Unit,
) {
    if (s.isEmpty) return
    val name = p.name.lowercase()
    val isRange = name in listOf("cidr", "subnet", "network", "range")
    val isHost = name in listOf("target", "host", "ip", "gateway", "address")
    if (!isRange && !isHost) return

    val chips = buildList {
        if (isRange) s.subnet?.let { add("This subnet" to it) }
        s.gateway?.let { add("Gateway" to it) }
        s.localIp?.let { add("My IP" to it) }
        // A host field can still want the whole subnet (e.g. portscan a range).
        if (isHost && !isRange) s.subnet?.let { add("Subnet" to it) }
    }
    if (chips.isEmpty()) return

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        chips.forEach { (label, v) ->
            AssistChip(
                onClick = { onChange(v) },
                label = { Text("$label  $v", fontSize = 11.sp) },
            )
        }
    }
}

@Composable
private fun ChoiceField(p: Param, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(p.label + if (p.required) " *" else "",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        TextButton(onClick = { open = true }) {
            Text(value.ifBlank { "(choose)" })
            Icon(Icons.Default.KeyboardArrowDown, null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            p.choices.forEach { c ->
                DropdownMenuItem(text = { Text(c.ifBlank { "(none)" }) },
                    onClick = { onChange(c); open = false })
            }
        }
        if (p.help.isNotBlank())
            Text(p.help, color = MaterialTheme.colorScheme.outline, fontSize = 11.sp)
    }
}

@Composable
private fun RiskBadge(danger: String) {
    Text(danger.uppercase(), color = riskColor(danger), fontSize = 11.sp)
}

@Composable
private fun Console(vm: NettoolsViewModel) {
    val scroll = rememberScrollState()
    LaunchedEffect(vm.console.size) { scroll.animateScrollTo(scroll.maxValue) }
    SelectionContainer {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 320.dp).height(260.dp)
            .padding(12.dp).verticalScroll(scroll),
    ) {
        vm.console.forEach { ev ->
            val color = when (ev.type) {
                "error" -> MaterialTheme.colorScheme.error
                "status" -> MaterialTheme.colorScheme.secondary
                "result" -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            }
            val prefix = when (ev.type) {
                "error" -> "! "; "status" -> "· "; "result" -> "= "; else -> ""
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Text(prefix + ev.text, color = color, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
    }
    }
}
