package com.hi3.nettools.ui.screens

import android.Manifest
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.data.Prefs
import com.hi3.nettools.latency.HostStat
import com.hi3.nettools.latency.LatencyWatch

private val good = Color(0xFF4CAF50)
private val warn = Color(0xFFFFB300)

/** Latency tone: green under 50 ms, amber under 150 ms, red beyond (or on loss). */
@Composable
private fun tone(ms: Int): Color = when {
    ms < 0 -> MaterialTheme.colorScheme.error
    ms < 50 -> good
    ms < 150 -> warn
    else -> MaterialTheme.colorScheme.error
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LatencyWatchScreen() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scroll = rememberScrollState()

    val running = LatencyWatch.running
    val hosts = LatencyWatch.hosts
    val samples = LatencyWatch.samples

    // Editable target list and interval, seeded from the last run's settings.
    val targets = remember {
        mutableStateListOf<String>().apply {
            if (LatencyWatch.hosts.isNotEmpty()) addAll(LatencyWatch.hosts.map { it.target })
            else addAll(prefs.latencyTargets)
        }
    }
    var newTarget by remember { mutableStateOf("") }
    var intervalMs by remember { mutableStateOf(if (LatencyWatch.hosts.isNotEmpty()) LatencyWatch.intervalMs else prefs.latencyIntervalMs) }

    // Ask for notification permission (API 33+) so the background notice shows, then start.
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun begin() {
        val list = targets.toList()
        if (list.isEmpty()) return
        prefs.latencyTargets = list
        prefs.latencyIntervalMs = intervalMs
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        LatencyWatch.start(ctx, list, intervalMs)
    }

    fun addTarget() {
        val t = newTarget.trim()
        if (t.isNotEmpty() && t !in targets) targets.add(t)
        newTarget = ""
    }

    val gateway = remember { gatewayIp(ctx) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column {
            Text("Latency Watch", color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
            Text(
                "Ping a list of hosts over time and chart the latency, with the average by " +
                    "hour of day so you can see the best and worst times to a destination. Keeps " +
                    "running in the background until you stop it.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp,
            )
        }

        // ---- Setup / control card ----
        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!running) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = newTarget, onValueChange = { newTarget = it },
                            placeholder = { Text("host or IP") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            keyboardActions = KeyboardActions(onDone = { addTarget() }),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = { addTarget() }) {
                            Icon(Icons.Filled.Add, contentDescription = "add"); Text(" Add")
                        }
                    }
                    // Suggestions.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOfNotNull("1.1.1.1", "8.8.8.8", gateway).forEach { s ->
                            if (s !in targets) AssistChip(onClick = { targets.add(s) }, label = { Text(s) })
                        }
                    }
                    if (targets.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            targets.toList().forEach { t ->
                                InputChip(selected = false, onClick = { targets.remove(t) },
                                    label = { Text(t) },
                                    trailingIcon = { Icon(Icons.Filled.Close, contentDescription = "remove",
                                        modifier = Modifier.size(16.dp)) })
                            }
                        }
                    }
                    Text("Interval", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(2000L to "2s", 5000L to "5s", 10_000L to "10s",
                            30_000L to "30s", 60_000L to "1m").forEach { (ms, label) ->
                            FilterChip(selected = intervalMs == ms, onClick = { intervalMs = ms },
                                label = { Text(label) })
                        }
                    }
                    Button(onClick = { begin() }, enabled = targets.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()) { Text("Start") }
                } else {
                    Text("Monitoring ${hosts.size} ${if (hosts.size == 1) "host" else "hosts"}",
                        color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                    Text("Running ${fmtDur(System.currentTimeMillis() - LatencyWatch.startedAtMs)} · " +
                        "$samples samples · every ${fmtInterval(intervalMs)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    Button(onClick = { LatencyWatch.stop(ctx) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.fillMaxWidth()) { Text("Stop") }
                }

                if (!running && hosts.isNotEmpty()) {
                    // Stopped, with data still on screen: offer share / clear.
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { share(ctx, hosts, samples) }, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(" Share")
                        }
                        OutlinedButton(onClick = { LatencyWatch.clear(ctx) }, modifier = Modifier.weight(1f)) {
                            Text("Clear")
                        }
                    }
                }
            }
        }

        // ---- Per-host cards ----
        hosts.forEach { h -> HostCard(h) }

        if (hosts.isEmpty() && !running) {
            Text("Add one or more hosts, pick an interval, and tap Start. Leave it running; it " +
                "keeps measuring in the background and you can come back any time.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp)
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun HostCard(h: HostStat) {
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(h.target, color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    if (h.ip.isNotEmpty() && h.ip != h.target)
                        Text(h.ip, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                val lossColor = if (h.lossPct == 0) good else if (h.lossPct < 50) warn
                    else MaterialTheme.colorScheme.error
                Text("${h.lossPct}% loss", color = lossColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                StatTile("last", if (h.lastMs < 0) "-" else "${h.lastMs}", tone(h.lastMs))
                StatTile("avg", if (h.recv == 0) "-" else "${h.avgMs}", tone(h.avgMs))
                StatTile("min", if (h.recv == 0) "-" else "${h.minMs}", MaterialTheme.colorScheme.onSurface)
                StatTile("max", if (h.recv == 0) "-" else "${h.maxMs}", MaterialTheme.colorScheme.onSurface)
                StatTile("recv", "${h.recv}/${h.sent}", MaterialTheme.colorScheme.onSurface)
            }
            if (h.series.size > 1) Sparkline(h.series)
            HourStrip(h.hourAvg)
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, valueColor: Color) {
    Column {
        Text(value, color = valueColor, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
    }
}

/** A filled latency line; losses show as red ticks on the baseline. */
@Composable
private fun Sparkline(series: List<Int>) {
    val line = MaterialTheme.colorScheme.primary
    val lossColor = MaterialTheme.colorScheme.error
    val maxVal = (series.filter { it >= 0 }.maxOrNull() ?: 1).coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().height(60.dp)) {
        val n = series.size
        if (n < 2) return@Canvas
        val stepX = size.width / (n - 1)
        val h = size.height
        var prev: Offset? = null
        series.forEachIndexed { i, v ->
            val x = i * stepX
            if (v >= 0) {
                val y = h - (v.toFloat() / maxVal) * (h * 0.9f)
                val pt = Offset(x, y)
                prev?.let { drawLine(line, it, pt, strokeWidth = 2.5f, cap = StrokeCap.Round) }
                prev = pt
            } else {
                prev = null
                drawLine(lossColor, Offset(x, h), Offset(x, h - 8f), strokeWidth = 2.5f)
            }
        }
    }
}

/** 24 cells, one per hour of day, colored by that hour's average latency. */
@Composable
private fun HourStrip(hourAvg: List<Int>) {
    val known = hourAvg.withIndex().filter { it.value >= 0 }
    if (known.isEmpty()) return
    val empty = MaterialTheme.colorScheme.surface
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text("By hour of day", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
            hourAvg.forEach { v ->
                Box(Modifier.weight(1f).height(16.dp)
                    .background(if (v < 0) empty else tone(v), RoundedCornerShape(3.dp)))
            }
        }
        val best = known.minByOrNull { it.value }!!
        val worst = known.maxByOrNull { it.value }!!
        Text("Best ${"%02d".format(best.index)}:00 (${best.value} ms) · " +
            "Worst ${"%02d".format(worst.index)}:00 (${worst.value} ms)",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
    }
}

private fun fmtDur(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

private fun fmtInterval(ms: Long): String =
    if (ms >= 60_000) "${ms / 60_000}m" else "${ms / 1000}s"

/** Best-effort IPv4 default gateway from the active Wi-Fi DHCP lease, or null. */
@Suppress("DEPRECATION")
private fun gatewayIp(ctx: android.content.Context): String? {
    val wifi = ctx.applicationContext.getSystemService(android.content.Context.WIFI_SERVICE) as? WifiManager
    val g = wifi?.dhcpInfo?.gateway ?: 0
    if (g == 0) return null
    return "${g and 0xff}.${g shr 8 and 0xff}.${g shr 16 and 0xff}.${g shr 24 and 0xff}"
}

private fun share(ctx: android.content.Context, hosts: List<HostStat>, samples: Int) {
    val sb = StringBuilder()
    sb.append("Hi3-NetTools Latency Watch\n")
    sb.append("samples: $samples\n\n")
    sb.append("host,ip,sent,recv,loss%,min_ms,avg_ms,max_ms\n")
    hosts.forEach { h ->
        sb.append("${h.target},${h.ip},${h.sent},${h.recv},${h.lossPct}," +
            "${h.minMs},${h.avgMs},${h.maxMs}\n")
    }
    hosts.forEach { h ->
        val known = h.hourAvg.withIndex().filter { it.value >= 0 }
        if (known.isNotEmpty()) {
            sb.append("\n${h.target} by hour (ms):\n")
            known.forEach { sb.append("  ${"%02d".format(it.index)}:00  ${it.value}\n") }
        }
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "Latency Watch results")
        putExtra(Intent.EXTRA_TEXT, sb.toString())
    }
    ctx.startActivity(Intent.createChooser(send, "Share results").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
