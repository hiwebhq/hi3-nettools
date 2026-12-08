package com.hi3.nettools.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.model.Tool
import com.hi3.nettools.ui.NettoolsViewModel

/** Category keys in reading order, with their display labels. */
private val HELP_ORDER = listOf(
    "discovery" to "Discovery",
    "mapping" to "Mapping",
    "diagnostics" to "Diagnostics",
    "analysis" to "Analysis",
    "shell" to "Shell",
    "packet" to "Packet",
    "capture" to "Capture",
    "mitm" to "MITM",
    "exploit" to "Exploit",
    "system" to "System",
)

/** A full help index: every module, grouped by category, with its description.
 *  Descriptions come from the same tool registry that drives the app and CLI,
 *  so there is one source of truth. Tap a module to open it. */
@Composable
fun HelpScreen(vm: NettoolsViewModel, onOpen: (Tool) -> Unit) {
    val byCat = vm.toolsByCategory()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column {
                Text(
                    "Help",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold, fontSize = 22.sp,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "What each module does. Tap one to open it. Modules marked with a cloud " +
                        "icon need the network engine in the current mode.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp, lineHeight = 18.sp,
                )
                Spacer(Modifier.height(6.dp))
            }
        }
        HELP_ORDER.forEach { (key, label) ->
            val tools = byCat[key].orEmpty()
            if (tools.isNotEmpty()) {
                item {
                    Text(
                        label.uppercase(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp, letterSpacing = 1.5.sp,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                    )
                }
                items(tools, key = { it.id }) { tool -> HelpRow(tool, onOpen) }
            }
        }
    }
}

@Composable
private fun HelpRow(tool: Tool, onOpen: (Tool) -> Unit) {
    val desc = cleanDoc(tool.doc.ifBlank { tool.summary })
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().clickable { onOpen(tool) },
    ) {
        Row(Modifier.padding(12.dp)) {
            val tint = if (tool.available) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outline
            Icon(
                toolIcon(tool.id), contentDescription = null, tint = tint,
                modifier = Modifier.size(26.dp).padding(top = 2.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tool.name,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                    )
                    if (!tool.available) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Filled.CloudOff, contentDescription = "needs network engine",
                            tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(14.dp),
                        )
                    }
                    if (tool.danger == "offensive") {
                        Spacer(Modifier.width(6.dp))
                        Text("OFFENSIVE", color = MaterialTheme.colorScheme.error,
                            fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    desc,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp, lineHeight = 18.sp,
                )
            }
        }
    }
}

/** Collapse the registry doc's wrapped whitespace into clean prose. */
private fun cleanDoc(s: String): String = s.split(Regex("\\s+")).joinToString(" ").trim()
