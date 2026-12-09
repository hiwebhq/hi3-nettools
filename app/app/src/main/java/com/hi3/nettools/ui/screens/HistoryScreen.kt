package com.hi3.nettools.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.data.HistoryEntry
import com.hi3.nettools.ui.NettoolsViewModel
import com.hi3.nettools.ui.theme.Risk
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The saved run history: every finished run, newest first. Tap one to reopen its
 *  output; from there re-run, export, or delete. */
@Composable
fun HistoryScreen(
    vm: NettoolsViewModel,
    onOpenEntry: (HistoryEntry) -> Unit,
) {
    val context = LocalContext.current
    val entries = vm.history()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("History", color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
                        Text("${entries.size} saved run${if (entries.size == 1) "" else "s"} " +
                            "on this device.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    }
                    if (entries.isNotEmpty()) {
                        TextButton(onClick = { shareText(context, "text/csv", historyCsv(entries)) }) {
                            Text("Export CSV")
                        }
                        TextButton(onClick = { vm.clearHistory() }) { Text("Clear") }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
        if (entries.isEmpty()) {
            item {
                Text("No runs yet. Run any tool and it is saved here automatically.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp))
            }
        }
        items(entries, key = { it.id }) { e -> HistoryRow(e, onOpen = { onOpenEntry(e) },
            onDelete = { vm.deleteHistory(e.id) }) }
    }
}

@Composable
private fun HistoryRow(e: HistoryEntry, onOpen: () -> Unit, onDelete: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.clickable { onOpen() }.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.toolName, color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(8.dp))
                    Text(e.status, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                        color = if (e.status == "error") MaterialTheme.colorScheme.error else Risk.safe)
                }
                val argline = e.params.entries.joinToString("  ") { "${it.key}=${it.value}" }
                if (argline.isNotBlank())
                    Text(argline, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                Text(e.summary, color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, maxLines = 1)
                Text(stamp(e.time), color = MaterialTheme.colorScheme.outline, fontSize = 10.sp)
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.DeleteOutline, "Delete",
                    tint = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

/** A read-only view of one saved run, with re-run / export / delete. */
@Composable
fun HistoryEntryScreen(
    vm: NettoolsViewModel,
    entry: HistoryEntry,
    onReRun: (String, Map<String, String>) -> Unit,
    onDeleted: () -> Unit,
) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text(entry.toolName, color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
        Text("${entry.mode} · ${stamp(entry.time)} · ${entry.status}",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        val argline = entry.params.entries.joinToString("  ") { "${it.key}=${it.value}" }
        if (argline.isNotBlank())
            Text(argline, color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(top = 2.dp))

        // Re-run and the two exports sit left; delete is an icon on the right so the
        // row never overflows and wraps a label onto stacked letters.
        Row(Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { onReRun(entry.tool, entry.params) }) {
                Icon(Icons.Filled.Replay, null, Modifier.height(16.dp)); Text(" Re-run")
            }
            OutlinedButton(onClick = { shareText(context, "text/plain", entryText(entry)) }) {
                Text("Text")
            }
            OutlinedButton(onClick = { shareText(context, "application/json", entryJson(entry)) }) {
                Text("JSON")
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { vm.deleteHistory(entry.id); onDeleted() }) {
                Icon(Icons.Filled.DeleteOutline, "Delete this run",
                    tint = MaterialTheme.colorScheme.error)
            }
        }

        Spacer(Modifier.height(10.dp))

        // The saved structured result (tables, stat tiles, cards), rendered just as
        // the live screen did. Tapping an IP copies it. Falls back to text when the
        // run produced no structured view or it was too large to keep.
        val view = remember(entry.id) {
            entry.viewJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        }
        if (view != null) {
            Text("Result", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            Box(Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                ResultView(view) { ip ->
                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cb.setPrimaryClip(ClipData.newPlainText("ip", ip))
                    Toast.makeText(context, "Copied $ip", Toast.LENGTH_SHORT).show()
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Output", color = MaterialTheme.colorScheme.outline, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
        }

        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(entry.lines) { l ->
                    val color = when (l.type) {
                        "error" -> MaterialTheme.colorScheme.error
                        "status", "result" -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(l.text, color = color, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

// ---- export helpers -------------------------------------------------------

private fun entryHeader(e: HistoryEntry): String = buildString {
    append("Hi3-NetTools · ${e.toolName}\n")
    append("engine: ${e.mode}\n")
    append("time: ${stamp(e.time)}  (${e.status})\n")
    val argline = e.params.entries.joinToString("  ") { "${it.key}=${it.value}" }
    if (argline.isNotBlank()) append("params: $argline\n")
}

private fun entryText(e: HistoryEntry): String = buildString {
    append(entryHeader(e)); append("\n")
    e.lines.forEach { l ->
        val prefix = when (l.type) { "error" -> "! "; "status" -> "· "; "result" -> "= "; else -> "" }
        append(prefix + l.text + "\n")
    }
}

private fun entryJson(e: HistoryEntry): String {
    val root = JSONObject()
        .put("tool", e.tool).put("name", e.toolName).put("engine", e.mode)
        .put("status", e.status).put("time", stamp(e.time))
    val po = JSONObject(); e.params.forEach { (k, v) -> po.put(k, v) }
    root.put("params", po)
    val out = JSONArray()
    e.lines.forEach { out.put(JSONObject().put("type", it.type).put("text", it.text)) }
    root.put("output", out)
    e.viewJson?.let { runCatching { root.put("view", JSONObject(it)) } }
    return root.toString(2)
}

private fun historyCsv(list: List<HistoryEntry>): String = buildString {
    append("time,tool,status,mode,params,summary\n")
    list.forEach { e ->
        val args = e.params.entries.joinToString(" ") { "${it.key}=${it.value}" }
        append(listOf(stamp(e.time), e.tool, e.status, e.mode, args, e.summary)
            .joinToString(",") { csv(it) })
        append("\n")
    }
}

private fun csv(s: String): String =
    if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

private fun shareText(context: Context, mime: String, body: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mime; putExtra(Intent.EXTRA_TEXT, body)
    }
    context.startActivity(Intent.createChooser(send, "Export"))
}

private val FMT = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
private fun stamp(t: Long): String = FMT.format(Date(t))
