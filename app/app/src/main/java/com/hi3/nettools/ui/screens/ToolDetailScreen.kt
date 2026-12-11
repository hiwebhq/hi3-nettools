package com.hi3.nettools.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.data.ParamPreset
import com.hi3.nettools.model.Param
import com.hi3.nettools.model.Tool
import com.hi3.nettools.net.NetworkContext
import com.hi3.nettools.ui.NettoolsViewModel
import com.hi3.nettools.model.StreamEvent
import org.json.JSONArray
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolDetailScreen(
    vm: NettoolsViewModel,
    tool: Tool,
    prefill: Map<String, String> = emptyMap(),
    onOpen: (String, Map<String, String>) -> Unit = { _, _ -> },
) {
    // Per-tool parameter values, seeded with defaults then any handoff prefill.
    val values = remember(tool.id, prefill) {
        mutableStateMapOf<String, String>().apply {
            tool.params.forEach { put(it.name, it.default ?: "") }
            prefill.forEach { (k, v) -> if (containsKey(k)) put(k, v) }
        }
    }
    var helpOpen by remember(tool.id) { mutableStateOf(false) }
    if (helpOpen) HelpDialog(tool) { helpOpen = false }

    var exportOpen by remember(tool.id) { mutableStateOf(false) }
    if (exportOpen) ExportDialog(tool, vm) { exportOpen = false }

    // Finding explainer: a plain-English read of the current result from Claude.
    if (vm.explainText != null) ExplainDialog(vm) { vm.clearExplain() }

    // Inline validation: errors reveal as the user types an invalid value, and all
    // required-but-empty errors reveal when they first tap Run.
    var triedRun by remember(tool.id) { mutableStateOf(false) }
    val hasErrors = tool.params.any { Validate.error(it, values[it.name] ?: "") != null }

    // Saving the current field values as a named preset.
    var saveOpen by remember(tool.id) { mutableStateOf(false) }
    if (saveOpen) {
        SavePresetDialog(
            existing = vm.presetsFor(tool.id).map { it.name },
            onCancel = { saveOpen = false },
            onSave = { name -> vm.savePreset(tool.id, name, values.toMap()); saveOpen = false },
        )
    }

    // Offensive tools pass through a confirmation gate before the first run,
    // unless the user has already waved it off for this session.
    var gateOpen by remember(tool.id) { mutableStateOf(false) }
    if (gateOpen) {
        OffensiveGateDialog(
            tool = tool,
            onCancel = { gateOpen = false },
            onConfirm = { dontAskAgain ->
                gateOpen = false
                if (dontAskAgain) vm.ackOffensiveForSession()
                vm.run(tool, values.toMap())
            },
        )
    }

    // Opening a tool starts with a clean output; a prior tool's result never lingers.
    LaunchedEffect(tool.id) { vm.resetOutput(); vm.clearExplain() }

    // The output console starts collapsed on every screen so it never covers the
    // controls; the headline result is the structured ResultView above it. Tap to open.
    var consoleExpanded by remember(tool.id) { mutableStateOf(false) }

    // The latest structured result (a tool that emits a `view` envelope).
    val resultView = remember(vm.console.size) {
        vm.console.lastOrNull { it.type == "result" && it.data?.optJSONObject("view") != null }
            ?.data?.optJSONObject("view")
    }

    // "Open in …" handoff: tapping an IP in the output opens this sheet.
    var handoffIp by remember { mutableStateOf<String?>(null) }
    handoffIp?.let { ip ->
        val sheetState = rememberModalBottomSheetState()
        ModalBottomSheet(onDismissRequest = { handoffIp = null }, sheetState = sheetState) {
            HandoffSheet(ip, vm.tools.map { it.id }.toSet()) { toolId, pf ->
                handoffIp = null
                onOpen(toolId, pf)
            }
        }
    }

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
                // Explain + share the current result; only once there's output and the run ended.
                if (vm.console.isNotEmpty() && !vm.running) {
                    if (vm.aiEnabled) IconButton(
                        onClick = { vm.explainFindings(tool.name) },
                        enabled = !vm.explainBusy,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = "Explain result",
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = { exportOpen = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Share, contentDescription = "Share result",
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(2.dp))
                }
                if (tool.doc.isNotBlank()) {
                    IconButton(onClick = { helpOpen = true }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Info, contentDescription = "Help",
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                }
                RiskBadge(tool.danger)
            }
            Text(tool.summary + if (tool.needsRoot) "  (needs root)" else "",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)

            if (!tool.available) UnavailableBanner(tool, vm.standalone)

            // The outages tool gets a purpose-built input panel (time-window and
            // count chips, a scope selector, and a searchable country picker) instead
            // of the generic int/string fields. Everything below (result, console,
            // export, drill handoff) is shared and unchanged.
            if (tool.id == "outages") {
                OutagesInputs(values)
            } else {
                tool.params.forEach { p ->
                    val raw = values[p.name] ?: ""
                    // Show a field's error once it has a non-blank invalid value, or once
                    // the user has attempted a run (so required-empty fields light up then).
                    val err = Validate.error(p, raw).takeIf { raw.isNotBlank() || triedRun }
                    ParamField(p, raw, netSuggest, err) { values[p.name] = it }
                }

                if (tool.params.isNotEmpty()) {
                    PresetsBar(
                        presets = vm.presetsFor(tool.id),
                        onApply = { preset ->
                            tool.params.forEach { values[it.name] = preset.values[it.name] ?: (it.default ?: "") }
                        },
                        onSave = { saveOpen = true },
                        onDelete = { vm.deletePreset(tool.id, it.name) },
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        when {
                            hasErrors -> triedRun = true
                            tool.danger == "offensive" && !vm.offensiveAckAll -> gateOpen = true
                            else -> vm.run(tool, values.toMap())
                        }
                    },
                    enabled = tool.available && !vm.running,
                ) { Text("Run") }
                if (vm.running) {
                    Button(
                        onClick = { vm.cancel() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text("Stop") }
                }
                if (triedRun && hasErrors) {
                    Text("Fix the highlighted fields", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error)
                } else {
                    Text(vm.jobState, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (resultView != null) {
                Spacer(Modifier.height(2.dp))
                ResultView(
                    resultView,
                    onCountry = { code, _ ->
                        // Drill the outages map into one country's regions: set the
                        // country field and run again. The result comes back a table.
                        if (values.containsKey("country")) {
                            values["country"] = code
                            vm.run(tool, values.toMap())
                        }
                    },
                ) { handoffIp = it }
            } else if (vm.running) {
                // While a scan runs and before its final result lands, draw a live
                // visual parsed from the streaming console (grid fills, line extends).
                val live = remember(vm.console.size, tool.id) {
                    buildLiveView(vm.console, tool.id, values["cidr"] ?: values["target"] ?: "")
                }
                if (live != null) {
                    Spacer(Modifier.height(2.dp))
                    ResultView(live) { handoffIp = it }
                }
            } else if (vm.console.isNotEmpty()) {
                // The run finished with no structured view. Show one consistent status
                // card (success or error) instead of a blank area, with a tap to the output.
                Spacer(Modifier.height(2.dp))
                ResultStateCard(vm) { consoleExpanded = true }
            }
        }
        ConsolePanel(vm, consoleExpanded, onToggle = { consoleExpanded = !consoleExpanded }) {
            handoffIp = it
        }
    }
}

/**
 * Explains why a tool is greyed out and cannot run here, shown at the top of its
 * detail screen: usually it needs the network engine (root-level packet capture or
 * injection the phone cannot do unrooted), or a missing dependency the engine reports.
 */
@Composable
private fun UnavailableBanner(tool: Tool, standalone: Boolean) {
    val reason = when {
        tool.missing.isNotEmpty() -> "Needs: " + tool.missing.joinToString(", ") + "."
        tool.needsRoot -> "It needs root-level packet access this phone can't provide unrooted."
        else -> "It isn't available in the current engine."
    }
    val fix = if (standalone)
        "Switch to the network engine in Settings (an engine host with the right privileges)."
    else "The connected engine is missing what this tool needs."
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CloudOff, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Not available here", color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("$reason $fix", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
        }
    }
}

/**
 * A single consistent status card shown when a run finishes without a structured
 * result view: success (neutral) or error (red), with the summary line and a tap
 * target that opens the raw console. Replaces the blank area tools used to leave.
 */
@Composable
private fun ResultStateCard(vm: NettoolsViewModel, onShowOutput: () -> Unit) {
    val errorEvent = vm.console.lastOrNull { it.type == "error" }
    val isError = vm.jobState == "error" || errorEvent != null
    val container = if (isError) MaterialTheme.colorScheme.errorContainer
    else MaterialTheme.colorScheme.surfaceVariant
    val accent = if (isError) MaterialTheme.colorScheme.error
    else MaterialTheme.colorScheme.primary
    val headline = if (isError) "Run failed" else "Run complete"
    val detail = if (isError) {
        errorEvent?.text ?: "The tool reported an error."
    } else {
        val summary = vm.console.firstOrNull { it.type == "result" }?.text
            ?: vm.console.lastOrNull { it.type == "status" }?.text
        summary?.takeIf { it.isNotBlank() && it != "done" && it != "closed" }
            ?: "No structured result. Tap to view the raw output."
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier.fillMaxWidth().clickable { onShowOutput() },
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, contentDescription = null, tint = accent,
                modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(headline, color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
            Spacer(Modifier.width(8.dp))
            Text("View output", color = accent, fontSize = 12.sp)
        }
    }
}

// ---- live visuals -------------------------------------------------------------
// Parsed from the streaming console so the picture builds up during a run, before
// the engine's final structured result lands. Returns a one-block view envelope.

private val LIVE_HOST = Regex("""^(\d{1,3}(?:\.\d{1,3}){3})(?:\t(.*))?\s*$""")
private val LIVE_REPLY = Regex("""seq=(\d+)\s+time=(\d+)""")
private val LIVE_TIMEOUT = Regex("""request\s+(\d+):\s*timeout""")

private fun buildLiveView(console: List<StreamEvent>, toolId: String, arg: String): JSONObject? {
    when (toolId) {
        "discover", "inventory" -> {
            if (arg.isBlank()) return null
            val hosts = JSONArray()
            for (ev in console) {
                if (ev.type != "line") continue
                val m = LIVE_HOST.find(ev.text) ?: continue
                val ip = m.groupValues[1]
                val host = m.groupValues.getOrNull(2).orEmpty()
                val o = JSONObject().put("ip", ip)
                if (host.isNotBlank()) o.put("host", host)
                if (ip.endsWith(".1")) o.put("kind", "gateway")
                hosts.put(o)
            }
            if (hosts.length() == 0) return null
            val block = JSONObject().put("kind", "hostmap").put("cidr", arg)
                .put("hosts", hosts).put("title", "Subnet map (live)").put("live", true)
            return JSONObject().put("blocks", JSONArray().put(block))
        }
        "ping" -> {
            var maxSeq = 0
            val rtt = HashMap<Int, Double>()
            for (ev in console) {
                if (ev.type != "line") continue
                LIVE_REPLY.find(ev.text)?.let {
                    val s = it.groupValues[1].toInt()
                    rtt[s] = it.groupValues[2].toDouble(); if (s > maxSeq) maxSeq = s
                }
                LIVE_TIMEOUT.find(ev.text)?.let {
                    val s = it.groupValues[1].toInt()
                    if (!rtt.containsKey(s)) rtt[s] = -1.0; if (s > maxSeq) maxSeq = s
                }
            }
            if (maxSeq == 0) return null
            val samples = JSONArray()
            for (i in 1..maxSeq) samples.put(rtt[i] ?: -1.0)
            val block = JSONObject().put("kind", "latency")
                .put("title", "Round-trip (ms) · live").put("samples", samples).put("live", true)
            return JSONObject().put("blocks", JSONArray().put(block))
        }
    }
    return null
}

@Composable
private fun ExplainDialog(vm: NettoolsViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("What this means", fontSize = 18.sp)
            }
        },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (vm.explainBusy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Reading the result…", fontSize = 14.sp)
                    }
                } else {
                    Text(vm.explainText.orEmpty(), fontSize = 14.sp, lineHeight = 20.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("AI-generated from this run's output. Verify before acting.",
                        fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    )
}

@Composable
private fun HelpDialog(tool: Tool, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
        title = { Text(tool.name, fontSize = 18.sp) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (tool.doc.isNotBlank())
                    Text(tool.doc, fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (tool.params.isNotEmpty()) {
                    Text("Parameters", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary)
                    tool.params.forEach { p ->
                        val meta = buildList {
                            if (p.required) add("required")
                            if (p.default?.isNotBlank() == true) add("default: ${p.default}")
                        }.joinToString(", ")
                        Text(buildString {
                            append("• ${p.name}")
                            if (meta.isNotBlank()) append("  ($meta)")
                            if (p.help.isNotBlank()) append("\n   ${p.help}")
                        }, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
    )
}

@Composable
private fun ExportDialog(tool: Tool, vm: NettoolsViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    fun copy(label: String, body: String) {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("hi3-nettools", body))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
        onClose()
    }
    fun share(mime: String, body: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_SUBJECT, "Hi3-NetTools · ${tool.name}")
            putExtra(Intent.EXTRA_TEXT, body)
        }
        context.startActivity(Intent.createChooser(send, "Share result"))
        onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
        title = { Text("Share result", fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ExportRow("Copy as text") { copy("Text", buildExportText(tool, vm)) }
                ExportRow("Share as text") { share("text/plain", buildExportText(tool, vm)) }
                ExportRow("Copy as JSON") { copy("JSON", buildExportJson(tool, vm)) }
                ExportRow("Share as JSON") { share("application/json", buildExportJson(tool, vm)) }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetsBar(
    presets: List<ParamPreset>,
    onApply: (ParamPreset) -> Unit,
    onSave: () -> Unit,
    onDelete: (ParamPreset) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        presets.forEach { preset ->
            InputChip(
                selected = false,
                onClick = { onApply(preset) },
                label = { Text(preset.name, fontSize = 12.sp) },
                trailingIcon = {
                    Icon(Icons.Default.Close, contentDescription = "Delete ${preset.name}",
                        modifier = Modifier.size(16.dp).clickable { onDelete(preset) })
                },
            )
        }
        AssistChip(
            onClick = onSave,
            label = { Text("Save preset", fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp)) },
        )
    }
}

@Composable
private fun SavePresetDialog(
    existing: List<String>,
    onCancel: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    val clash = name.trim() in existing
    AlertDialog(
        onDismissRequest = onCancel,
        confirmButton = {
            TextButton(onClick = { onSave(name) }, enabled = name.isNotBlank()) {
                Text(if (clash) "Replace" else "Save")
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
        title = { Text("Save preset", fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Preset name") },
                    placeholder = { Text("e.g. Home subnet") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (clash)
                    Text("Replaces the existing \"${name.trim()}\" preset.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}

@Composable
private fun OffensiveGateDialog(
    tool: Tool,
    onCancel: () -> Unit,
    onConfirm: (dontAskAgain: Boolean) -> Unit,
) {
    var dontAsk by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        confirmButton = {
            TextButton(onClick = { onConfirm(dontAsk) }) {
                Text("Run", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
        title = { Text("Run ${tool.name}?", fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    "This is an offensive tool. It can disrupt or interfere with the " +
                        "target network. Only run it on networks and hosts you are " +
                        "authorized to test.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { dontAsk = !dontAsk },
                ) {
                    Checkbox(checked = dontAsk, onCheckedChange = { dontAsk = it })
                    Spacer(Modifier.width(4.dp))
                    Text("Don't ask again this session", fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
    )
}

@Composable
private fun ExportRow(label: String, onClick: () -> Unit) {
    Text(label, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 12.dp))
}

private fun exportHeader(tool: Tool, vm: NettoolsViewModel): String = buildString {
    append("Hi3-NetTools · ${tool.name}\n")
    append("engine: ${vm.modeLabel()}")
    if (vm.version.isNotBlank()) append(" · ${vm.version}")
    append("\napp: ${vm.installedVersion}\n")
    append("time: ${nowStamp()}\n")
}

private fun buildExportText(tool: Tool, vm: NettoolsViewModel): String = buildString {
    append(exportHeader(tool, vm))
    append("\n")
    vm.console.forEach { ev ->
        val prefix = when (ev.type) {
            "error" -> "! "; "status" -> "· "; "result" -> "= "; else -> ""
        }
        append(prefix + ev.text + "\n")
    }
}

private fun buildExportJson(tool: Tool, vm: NettoolsViewModel): String {
    val root = JSONObject()
    root.put("tool", tool.id)
    root.put("name", tool.name)
    root.put("engine", vm.modeLabel())
    root.put("app_version", vm.installedVersion)
    root.put("engine_version", vm.version)
    root.put("timestamp", nowStamp())
    val out = JSONArray()
    vm.console.forEach { ev ->
        val o = JSONObject().put("type", ev.type).put("text", ev.text)
        if (ev.data != null) o.put("data", ev.data)
        out.put(o)
    }
    root.put("output", out)
    return root.toString(2)
}

private fun nowStamp(): String =
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        .format(java.util.Date())

@Composable
private fun ParamField(
    p: Param,
    value: String,
    netSuggest: NetworkContext.Suggestions,
    error: String?,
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
                isError = error != null,
                label = { Text(p.label + if (p.required) " *" else "") },
                placeholder = { if (p.placeholder.isNotBlank()) Text(p.placeholder) },
                supportingText = {
                    if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
                    else if (p.help.isNotBlank()) Text(p.help)
                },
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

// ---- outages input panel ------------------------------------------------------

/** The ISO country name for a code, from the device locale, falling back to the code. */
private fun countryName(code: String): String =
    java.util.Locale("", code).displayCountry.ifBlank { code }

/**
 * Purpose-built inputs for the Internet Outages tool: the look-back window and
 * result count as chips, the grouping as a segmented selector, and the country as
 * a searchable picker rather than a raw ISO text box. Writes straight into the
 * shared [values] map that the Run button reads.
 */
@Composable
private fun OutagesInputs(values: MutableMap<String, String>) {
    val hours = values["hours"] ?: "24"
    val scope = values["scope"] ?: "country"
    val country = (values["country"] ?: "").trim().uppercase()
    val limit = values["limit"] ?: "15"

    var pickCountry by remember { mutableStateOf(false) }
    if (pickCountry) {
        CountryPickerDialog(
            selected = country,
            onPick = { code -> values["country"] = code; pickCountry = false },
            onClear = { values["country"] = ""; pickCountry = false },
            onDismiss = { pickCountry = false },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LabeledChips(
            label = "Time window",
            options = listOf("6h" to "6", "24h" to "24", "3 days" to "72", "7 days" to "168"),
            selected = hours,
            onSelect = { values["hours"] = it },
        )
        LabeledChips(
            label = "Group by",
            options = listOf("Countries" to "country", "Regions" to "region", "Networks" to "asn"),
            selected = scope,
            onSelect = { values["scope"] = it },
        )
        Column {
            Text("Country", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            AssistChip(
                onClick = { pickCountry = true },
                label = {
                    Text(
                        if (country.isEmpty()) "Worldwide"
                        else "${countryName(country)} ($country)",
                        fontSize = 13.sp,
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.Public, contentDescription = null, Modifier.size(18.dp))
                },
                trailingIcon = {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, Modifier.size(18.dp))
                },
            )
            Text(
                if (country.isEmpty())
                    "Worldwide, grouped by the choice above. Pick a country to drill into its regions."
                else "Showing the most disrupted regions in ${countryName(country)}.",
                color = MaterialTheme.colorScheme.outline, fontSize = 11.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        LabeledChips(
            label = "Show",
            options = listOf("10" to "10", "15" to "15", "25" to "25", "50" to "50"),
            selected = limit,
            onSelect = { values["limit"] = it },
        )
    }
}

/** A label over a horizontal row of single-select chips (label to stored value). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LabeledChips(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (lab, value) ->
                FilterChip(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    label = { Text(lab, fontSize = 13.sp) },
                )
            }
        }
    }
}

/** A searchable list of countries (name plus ISO code) for the outages drill. */
@Composable
private fun CountryPickerDialog(
    selected: String,
    onPick: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var q by remember { mutableStateOf("") }
    val all = remember {
        java.util.Locale.getISOCountries()
            .map { it to countryName(it) }
            .filter { it.second.isNotBlank() && it.second != it.first }
            .sortedBy { it.second }
    }
    val filtered = remember(q) {
        val s = q.trim().lowercase()
        if (s.isEmpty()) all
        else all.filter { it.second.lowercase().contains(s) || it.first.lowercase().contains(s) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Choose a country", fontSize = 18.sp) },
        text = {
            Column(Modifier.heightIn(max = 460.dp)) {
                OutlinedTextField(
                    value = q, onValueChange = { q = it },
                    label = { Text("Search") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Worldwide (clear)", fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().clickable { onClear() }.padding(vertical = 10.dp),
                )
                HorizontalDivider()
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(filtered, key = { it.first }) { (code, name) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(code) }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(name, fontSize = 15.sp, modifier = Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onSurface)
                            Text(code, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.outline)
                            if (code == selected) {
                                Spacer(Modifier.width(8.dp))
                                Text("✓", color = MaterialTheme.colorScheme.primary)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                    }
                }
            }
        },
    )
}

@Composable
private fun RiskBadge(danger: String) {
    Text(danger.uppercase(), color = riskColor(danger), fontSize = 11.sp)
}

@Composable
private fun ConsolePanel(
    vm: NettoolsViewModel,
    expanded: Boolean,
    onToggle: () -> Unit,
    onIp: (String) -> Unit,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(vm.console.size, expanded) {
        if (expanded) scroll.animateScrollTo(scroll.maxValue)
    }
    val linkColor = MaterialTheme.colorScheme.primary
    val anyIp = remember(vm.console.size) { vm.console.any { IP_RE.containsMatchIn(it.text) } }

    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        // Header: always one line, taps toggle the output open or shut.
        Row(
            Modifier.fillMaxWidth().clickable { onToggle() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (expanded) Icons.Default.KeyboardArrowDown
                else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = if (expanded) "Collapse output" else "Expand output",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
            Text("Output", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(8.dp))
            if (vm.console.isNotEmpty()) {
                Text("${vm.console.size} line${if (vm.console.size == 1) "" else "s"}",
                    fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.weight(1f))
            if (vm.running) {
                Text("running …", fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary)
            } else if (!expanded && vm.console.isNotEmpty()) {
                Text("tap to view", fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline)
            }
        }
        if (expanded) {
            SelectionContainer {
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 300.dp).height(240.dp)
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                        .verticalScroll(scroll),
                ) {
                    if (anyIp) {
                        Text("tap an IP to open it in another tool",
                            color = MaterialTheme.colorScheme.outline, fontSize = 10.sp,
                            modifier = Modifier.padding(bottom = 4.dp))
                    }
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
                            Text(linkifyIps(prefix + ev.text, linkColor, onIp),
                                color = color, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

private val IP_RE = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")

private fun validIp(s: String): Boolean =
    s.split(".").let { it.size == 4 && it.all { o -> (o.toIntOrNull() ?: 999) in 0..255 } }

/** Render a line, turning any valid IPv4 address into a tappable link. */
private fun linkifyIps(text: String, color: Color, onIp: (String) -> Unit): AnnotatedString =
    buildAnnotatedString {
        var last = 0
        for (m in IP_RE.findAll(text)) {
            if (!validIp(m.value)) continue
            append(text.substring(last, m.range.first))
            withLink(LinkAnnotation.Clickable(
                tag = m.value,
                styles = TextLinkStyles(SpanStyle(color = color,
                    textDecoration = TextDecoration.Underline)),
            ) { onIp(m.value) }) { append(m.value) }
            last = m.range.last + 1
        }
        if (last < text.length) append(text.substring(last))
    }

/** The tools you can hand a discovered IP to, with the param each one fills. */
data class Handoff(
    val label: String, val toolId: String, val param: String,
    val value: (String) -> String = { it }, val extra: Map<String, String> = emptyMap(),
)

val HANDOFFS = listOf(
    Handoff("Ping", "ping", "target"),
    Handoff("Port scan", "portscan", "target"),
    Handoff("Fingerprint", "fingerprint", "target"),
    Handoff("TLS certificate", "tls", "host"),
    Handoff("HTTP probe", "http", "url", value = { "http://$it" }),
    Handoff("Traceroute", "traceroute", "target"),
    Handoff("Reverse DNS", "dns", "name", extra = mapOf("record" to "PTR")),
    Handoff("Vuln scan", "vulnscan", "target"),
    Handoff("Assess with AI", "assess", "target"),
    Handoff("SSH", "ssh", "host"),
)

@Composable
fun HandoffSheet(ip: String, available: Set<String>, onPick: (String, Map<String, String>) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text("Open  $ip  in", fontSize = 16.sp, fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 6.dp))
        HorizontalDivider()
        HANDOFFS.filter { it.toolId in available }.forEach { h ->
            Text(h.label, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth()
                    .clickable { onPick(h.toolId, mapOf(h.param to h.value(ip)) + h.extra) }
                    .padding(horizontal = 20.dp, vertical = 14.dp))
        }
    }
}
