package com.hi3.nettools.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.model.Tool
import com.hi3.nettools.ui.NettoolsViewModel
import com.hi3.nettools.ui.theme.Risk

private val CATEGORY_ORDER = listOf(
    "discovery" to "Discovery",
    "mapping" to "Mapping",
    "packet" to "Packet",
    "capture" to "Capture",
    "mitm" to "MITM",
    "exploit" to "Exploit",
    "system" to "System",
)

fun riskColor(danger: String): Color = when (danger) {
    "offensive" -> Risk.offensive
    "active" -> Risk.active
    else -> Risk.safe
}

@Composable
fun ToolListScreen(vm: NettoolsViewModel, onOpen: (Tool) -> Unit) {
    when (val s = vm.load) {
        is NettoolsViewModel.Load.Loading -> Centered { CircularProgressIndicator() }
        is NettoolsViewModel.Load.Error -> ConnectionError(s.message, vm.baseUrl) { vm.refresh() }
        is NettoolsViewModel.Load.Ready -> ToolList(vm, onOpen)
    }
}

@Composable
private fun ToolList(vm: NettoolsViewModel, onOpen: (Tool) -> Unit) {
    val byCat = vm.toolsByCategory()
    LazyColumn(Modifier.fillMaxSize()) {
        item { EngineBar(vm) }
        CATEGORY_ORDER.forEach { (key, label) ->
            val tools = byCat[key].orEmpty()
            if (tools.isNotEmpty()) {
                item {
                    Text(
                        label.uppercase(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
                    )
                }
                items(tools) { tool -> ToolRow(tool, onOpen) }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun EngineBar(vm: NettoolsViewModel) {
    var expanded by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(16.dp, 8.dp),
        ) {
            // One compact line: mode dot · label · version. Tap to expand details.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(7.dp).clip(CircleShape)
                        .background(if (vm.standalone) Risk.safe else MaterialTheme.colorScheme.primary),
                )
                Spacer(Modifier.width(8.dp))
                val label = if (vm.standalone) "Standalone" else "Network"
                Text(
                    "$label · v${vm.version}",
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f),
                )
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowDown
                    else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "Hide details" else "Show details",
                    tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp),
                )
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                if (!vm.standalone)
                    Text(vm.baseUrl, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                val present = vm.engines.filterValues { it }.keys.joinToString(" · ")
                val missing = vm.engines.filterValues { !it }.keys.joinToString(" · ")
                if (present.isNotEmpty())
                    Text("available: $present", fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary)
                if (missing.isNotEmpty())
                    Text("missing: $missing", fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
private fun ToolRow(tool: Tool, onOpen: (Tool) -> Unit) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = tool.available) { onOpen(tool) }
                .padding(16.dp, 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(8.dp).clip(CircleShape)
                    .then(Modifier),
            ) { Surface(color = riskColor(tool.danger), modifier = Modifier.fillMaxSize()) {} }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tool.name,
                        color = if (tool.available) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.outline,
                        fontSize = 15.sp,
                    )
                    if (tool.needsRoot) {
                        Spacer(Modifier.width(6.dp))
                        Text("root", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
                    }
                }
                Text(
                    tool.summary,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (!tool.available) {
                    Text("needs ${tool.missing.joinToString(", ")}",
                        color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant, thickness = 0.5.dp)
    }
}

@Composable
private fun ConnectionError(message: String, baseUrl: String, onRetry: () -> Unit) {
    Centered {
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Can't reach the engine", color = MaterialTheme.colorScheme.error, fontSize = 16.sp)
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            Text("Start it on-device in Termux:  nettools serve\nor set the engine URL in Settings.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Button(onClick = onRetry) { Text("Retry") }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { content() }
}
