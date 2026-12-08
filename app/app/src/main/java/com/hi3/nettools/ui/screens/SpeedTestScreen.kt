package com.hi3.nettools.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.model.StreamEvent
import com.hi3.nettools.model.Tool
import com.hi3.nettools.ui.NettoolsViewModel

/**
 * A focused screen for the speed test: two live gauges (download / upload) that
 * sweep as the measurement streams in, a latency readout, and a prominent Run
 * button. Replaces the generic param-form/console view for this one tool.
 */
@Composable
fun SpeedTestScreen(vm: NettoolsViewModel, tool: Tool) {
    val values = remember(tool.id) {
        mutableStateMapOf<String, String>().apply {
            tool.params.forEach { put(it.name, it.default ?: "") }
        }
    }
    var showOptions by remember { mutableStateOf(false) }

    // The gauges read the latest numbers the stream has produced so far.
    val down = lastValue(vm.console, DOWN_RE)
    val up = lastValue(vm.console, UP_RE)
    val latency = lastValue(vm.console, LAT_RE)
    val phase = currentPhase(vm.console)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Speed Test", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth())
        Text("Latency, download, and upload over your internet link (Cloudflare).",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth())

        // Latency pill.
        Text(
            "latency  " + (latency?.let { "${it.toInt()} ms" } ?: "—"),
            fontFamily = FontFamily.Monospace, fontSize = 14.sp,
            color = MaterialTheme.colorScheme.secondary,
        )

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SpeedGauge("Download", down ?: 0f,
                MaterialTheme.colorScheme.primary, active = phase == "download" && vm.running)
            SpeedGauge("Upload", up ?: 0f,
                MaterialTheme.colorScheme.tertiary, active = phase == "upload" && vm.running)
        }

        // Status line.
        Text(
            when {
                vm.running && phase == "latency" -> "measuring latency …"
                vm.running && phase == "download" -> "measuring download …"
                vm.running && phase == "upload" -> "measuring upload …"
                vm.running -> "starting …"
                down != null || up != null -> "done"
                else -> "ready"
            },
            fontFamily = FontFamily.Monospace, fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Big, obvious Run / Stop.
        if (vm.running) {
            Button(
                onClick = { vm.cancel() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Stop") }
        } else {
            Button(
                onClick = { vm.run(tool, values.toMap()) },
                enabled = tool.available,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (down != null || up != null) "Run again" else "Run speed test") }
        }
        if (!tool.available) {
            Text("Needs the network engine in this mode.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
        }

        // Collapsible sample-size options.
        TextButton(onClick = { showOptions = !showOptions }) {
            Icon(if (showOptions) Icons.Default.KeyboardArrowDown
                else Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
            Text("Options")
        }
        if (showOptions) {
            tool.params.forEach { p ->
                OutlinedTextField(
                    value = values[p.name] ?: "",
                    onValueChange = { values[p.name] = it },
                    label = { Text(p.label) },
                    supportingText = { if (p.help.isNotBlank()) Text(p.help) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** A speedometer-style arc gauge that animates toward [mbps]. */
@Composable
private fun SpeedGauge(label: String, mbps: Float, color: Color, active: Boolean) {
    val value = mbps.coerceAtLeast(0f)
    val max = niceMax(value)
    val frac by animateFloatAsState(
        targetValue = if (max > 0f) (value / max).coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 450), label = "gaugeFrac",
    )
    val track = MaterialTheme.colorScheme.surfaceVariant
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 13.dp.toPx()
                val startAngle = 150f
                val sweepAngle = 240f
                val topLeft = Offset(stroke / 2f, stroke / 2f)
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(track, startAngle, sweepAngle, false, topLeft, arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round))
                drawArc(color, startAngle, sweepAngle * frac, false, topLeft, arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(formatMbps(value), fontSize = 24.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface)
                Text("Mbps", fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(label + if (active) "  ●" else "", fontSize = 13.sp,
            color = if (active) color else MaterialTheme.colorScheme.onSurfaceVariant)
        Text("max ${max.toInt()}", fontSize = 10.sp, color = MaterialTheme.colorScheme.outline)
    }
}

private val DOWN_RE = Regex("""download:\s*([\d.]+)""")
private val UP_RE = Regex("""upload:\s*([\d.]+)""")
private val LAT_RE = Regex("""latency:\s*([\d.]+)\s*ms""")

private fun lastValue(console: List<StreamEvent>, re: Regex): Float? {
    for (i in console.indices.reversed()) {
        re.find(console[i].text)?.let { return it.groupValues[1].toFloatOrNull() }
    }
    return null
}

/** Which phase the stream is in, from the most recent "measuring …" marker. */
private fun currentPhase(console: List<StreamEvent>): String {
    for (i in console.indices.reversed()) {
        val t = console[i].text
        when {
            t.contains("measuring upload") -> return "upload"
            t.contains("measuring download") -> return "download"
            t.contains("measuring latency") -> return "latency"
        }
    }
    return ""
}

private fun niceMax(v: Float): Float = when {
    v <= 50f -> 50f
    v <= 100f -> 100f
    v <= 250f -> 250f
    v <= 500f -> 500f
    v <= 1000f -> 1000f
    else -> 2500f
}

private fun formatMbps(v: Float): String =
    if (v >= 100f) v.toInt().toString() else "%.1f".format(v)
