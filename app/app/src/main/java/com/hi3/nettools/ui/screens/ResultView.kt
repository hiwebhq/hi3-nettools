package com.hi3.nettools.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/**
 * Renders a tool's structured `view` envelope (see engine/hi3_nettools/view.py):
 * stat tiles, tables, and key/value cards. Tables with an `ip_col` make the IPs
 * in that column tappable, routing to the "Open in …" handoff via [onIp].
 *
 * This is the headline for a result; the raw streamed lines stay in the console
 * below, so nothing structured is ever the only copy of the data.
 */
@Composable
fun ResultView(
    view: JSONObject,
    onCountry: ((String, String) -> Unit)? = null,
    onIp: (String) -> Unit,
) {
    val blocks = view.optJSONArray("blocks") ?: return
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (i in 0 until blocks.length()) {
            val b = blocks.optJSONObject(i) ?: continue
            when (b.optString("kind")) {
                "stats" -> StatRow(b.optJSONArray("items"))
                "table" -> TableBlock(b, onIp)
                "card" -> CardBlock(b)
                "spark" -> SparkBlock(b)
                "graph" -> GraphBlock(b, onIp)
                "hostmap" -> HostMapBlock(b, onIp)
                "donut" -> DonutBlock(b)
                "gauge" -> GaugeBlock(b)
                "latency" -> LatencyBlock(b)
                "chips" -> ChipsBlock(b, onIp)
                "ladder" -> LadderBlock(b, onIp)
                "timeline" -> TimelineBlock(b, onIp)
                "geomap" -> GeoMapBlock(b, onIp, onCountry)
            }
        }
    }
}

@Composable
private fun StatRow(items: JSONArray?) {
    if (items == null || items.length() == 0) return
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (i in 0 until items.length()) {
            val it = items.optJSONObject(i) ?: continue
            val tone = toneColor(it.optString("tone"))
            Card(
                Modifier.weight(1f),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(Modifier.padding(vertical = 10.dp, horizontal = 12.dp)) {
                    Text(
                        it.optString("value"),
                        color = tone ?: MaterialTheme.colorScheme.onSurface,
                        fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        it.optString("label").uppercase(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun TableBlock(b: JSONObject, onIp: (String) -> Unit) {
    val columns = b.optJSONArray("columns").toStrList()
    val rowsArr = b.optJSONArray("rows") ?: JSONArray()
    val ipCol = if (b.has("ip_col")) b.optInt("ip_col", -1) else -1
    val title = b.optString("title")
    val rows = (0 until rowsArr.length()).map { rowsArr.optJSONArray(it).toStrList() }
    val tones = b.optJSONArray("tones").toStrList()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotBlank())
            Text(title, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp,
                fontWeight = FontWeight.Medium)
        if (rows.isEmpty()) {
            Text("(no rows)", color = MaterialTheme.colorScheme.outline, fontSize = 12.sp)
            return@Column
        }
        // Wide tables read better as one card per row; narrow ones as a grid.
        if (columns.size > 4) {
            rows.forEachIndexed { i, r -> RecordCard(columns, r, ipCol, onIp, tones.getOrNull(i)) }
        } else {
            GridTable(columns, rows, ipCol, onIp, tones)
        }
    }
}

/** The leading number in a cell, if any, so columns of ports/latency/scores sort numerically. */
private fun leadingNum(s: String): Double? =
    Regex("""-?\d+(?:\.\d+)?""").find(s.trim())?.value?.toDoubleOrNull()

/** A compact aligned grid for tables up to 4 columns. Tap a header to sort by that column. */
@Composable
private fun GridTable(
    columns: List<String>,
    rows: List<List<String>>,
    ipCol: Int,
    onIp: (String) -> Unit,
    tones: List<String> = emptyList(),
) {
    var sortCol by remember { mutableStateOf(-1) }
    var asc by remember { mutableStateOf(true) }

    // Row order after sorting. We sort original indices so each row keeps its tone.
    val order = remember(rows, sortCol, asc) {
        val idx = rows.indices.toMutableList()
        if (sortCol in columns.indices) {
            idx.sortWith(Comparator { a, b ->
                val ca = rows[a].getOrElse(sortCol) { "" }
                val cb = rows[b].getOrElse(sortCol) { "" }
                val na = leadingNum(ca); val nb = leadingNum(cb)
                val c = if (na != null && nb != null) na.compareTo(nb)
                else ca.compareTo(cb, ignoreCase = true)
                if (asc) c else -c
            })
        }
        idx
    }

    Card(colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                columns.forEachIndexed { c, name ->
                    val arrow = if (sortCol == c) (if (asc) " ↑" else " ↓") else ""
                    Text(
                        name.uppercase() + arrow,
                        Modifier.weight(1f).clickable {
                            if (sortCol == c) asc = !asc else { sortCol = c; asc = true }
                        },
                        color = if (sortCol == c) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            HorizontalDivider()
            order.forEachIndexed { pos, orig ->
                val row = rows[orig]
                val rowTone = toneColor(tones.getOrNull(orig) ?: "")
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    columns.indices.forEach { c ->
                        val cell = row.getOrElse(c) { "" }
                        Cell(cell, Modifier.weight(1f), tappable = (c == ipCol),
                            onIp = onIp, overrideColor = rowTone)
                    }
                }
                if (pos < order.size - 1) HorizontalDivider(
                    color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
}

/** One record rendered as a card (for tables with many columns). */
@Composable
private fun RecordCard(
    columns: List<String>,
    row: List<String>,
    ipCol: Int,
    onIp: (String) -> Unit,
    tone: String? = null,
) {
    val rowTone = toneColor(tone ?: "")
    Card(colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            columns.indices.forEach { c ->
                val cell = row.getOrElse(c) { "" }
                if (cell.isBlank()) return@forEach
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(columns[c].uppercase() + "  ",
                        Modifier.widthIn(min = 72.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                    Cell(cell, Modifier.weight(1f), tappable = (c == ipCol), onIp = onIp,
                        emphasize = (c == 0), overrideColor = rowTone)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Cell(
    text: String,
    modifier: Modifier = Modifier,
    tappable: Boolean = false,
    emphasize: Boolean = false,
    onIp: (String) -> Unit = {},
    overrideColor: Color? = null,
) {
    val isIp = tappable && validIpv4(text)
    val color = when {
        isIp -> MaterialTheme.colorScheme.primary
        overrideColor != null -> overrideColor
        else -> MaterialTheme.colorScheme.onSurface
    }
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // Tap an IP cell to hand it off; long-press any non-blank cell to copy its value.
    val cellMod = if (text.isBlank()) modifier else modifier.combinedClickable(
        onClick = { if (isIp) onIp(text) },
        onLongClick = {
            clip.setText(androidx.compose.ui.text.AnnotatedString(text))
            Toast.makeText(ctx, "Copied \"$text\"", Toast.LENGTH_SHORT).show()
        },
    )
    Text(
        text.ifBlank { "·" },
        modifier = cellMod,
        color = color,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        fontWeight = if (emphasize) FontWeight.Medium else FontWeight.Normal,
        textDecoration = if (isIp) TextDecoration.Underline else null,
    )
}

@Composable
private fun SparkBlock(b: JSONObject) {
    val arr = b.optJSONArray("values") ?: return
    val values = (0 until arr.length()).map { arr.optDouble(it, 0.0) }
    if (values.isEmpty()) return
    val title = b.optString("title")
    val caption = b.optString("caption")
    val barColor = MaterialTheme.colorScheme.primary
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotBlank())
            Text(title, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp,
                fontWeight = FontWeight.Medium)
        Card(colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val max = (values.maxOrNull() ?: 1.0).coerceAtLeast(0.001)
                Canvas(Modifier.fillMaxWidth().height(56.dp)) {
                    val n = values.size
                    val gap = 2.dp.toPx()
                    val barW = ((size.width - gap * (n - 1)) / n).coerceAtLeast(1f)
                    values.forEachIndexed { i, v ->
                        val h = (v / max * size.height).toFloat().coerceAtLeast(2f)
                        val x = i * (barW + gap)
                        drawRect(
                            color = barColor,
                            topLeft = Offset(x, size.height - h),
                            size = Size(barW, h),
                        )
                    }
                }
                if (caption.isNotBlank())
                    Text(caption, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

/**
 * A radial topology map: the center node (the subnet) with a spoke to each host.
 * Host nodes are tappable, routing their IP to the "Open in …" handoff. A node
 * marked kind="gateway" is drawn in amber.
 */
@Composable
private fun GraphBlock(b: JSONObject, onIp: (String) -> Unit) {
    val title = b.optString("title")
    val center = b.optJSONObject("center") ?: JSONObject()
    val nodesArr = b.optJSONArray("nodes") ?: JSONArray()
    val nodes = (0 until nodesArr.length()).mapNotNull { nodesArr.optJSONObject(it) }
    if (nodes.isEmpty()) return

    val primary = MaterialTheme.colorScheme.primary
    val gwColor = Color(0xFFFFB300)
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurface

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotBlank())
            Text(title, color = primary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Card(colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface)) {
            val boxH = if (nodes.size > 12) 340.dp else 260.dp
            BoxWithConstraints(Modifier.fillMaxWidth().height(boxH)) {
                val cxDp = maxWidth.value / 2f
                val cyDp = maxHeight.value / 2f
                val rDp = min(maxWidth.value, maxHeight.value) / 2f - 46f
                fun angle(i: Int) = 2.0 * PI * i / nodes.size - PI / 2

                // Spokes and dots.
                Canvas(Modifier.fillMaxSize()) {
                    val cxp = size.width / 2f
                    val cyp = size.height / 2f
                    val rp = min(size.width, size.height) / 2f - 46.dp.toPx()
                    nodes.forEachIndexed { i, _ ->
                        val a = angle(i)
                        val nx = cxp + rp * cos(a).toFloat()
                        val ny = cyp + rp * sin(a).toFloat()
                        drawLine(lineColor, Offset(cxp, cyp), Offset(nx, ny), strokeWidth = 2f)
                    }
                    nodes.forEachIndexed { i, node ->
                        val a = angle(i)
                        val nx = cxp + rp * cos(a).toFloat()
                        val ny = cyp + rp * sin(a).toFloat()
                        val gw = node.optString("kind") == "gateway"
                        drawCircle(if (gw) gwColor else primary, 7.dp.toPx(), Offset(nx, ny))
                    }
                    drawCircle(primary, 12.dp.toPx(), Offset(cxp, cyp))
                }

                // Center label.
                Box(Modifier.offset(x = (cxDp - 44).dp, y = (cyDp + 10).dp)
                    .width(88.dp)) {
                    Text(center.optString("label"), color = labelColor, fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }

                // Node labels, each tappable to open its IP elsewhere.
                nodes.forEachIndexed { i, node ->
                    val a = angle(i)
                    val nx = cxDp + rDp * cos(a).toFloat()
                    val ny = cyDp + rDp * sin(a).toFloat()
                    val ip = node.optString("ip")
                    val gw = node.optString("kind") == "gateway"
                    Box(Modifier.offset(x = (nx - 34).dp, y = (ny + 9).dp).width(68.dp)) {
                        Text(
                            node.optString("label").ifBlank { "·" },
                            color = if (gw) gwColor else primary,
                            fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                            textAlign = TextAlign.Center,
                            textDecoration = if (ip.isNotBlank()) TextDecoration.Underline else null,
                            modifier = Modifier.fillMaxWidth()
                                .then(if (ip.isNotBlank()) Modifier.clickable { onIp(ip) } else Modifier),
                        )
                    }
                }
            }
        }
        if (nodes.any { it.optString("kind") == "gateway" })
            Text("Amber marks the likely gateway (.1). Tap a node to open it elsewhere.",
                color = MaterialTheme.colorScheme.outline, fontSize = 10.sp)
    }
}

/**
 * A subnet map: every address slot in the range as a cell, lit by what the scan
 * found. A /24 (and smaller) shows all 254 slots so density reads at a glance;
 * larger ranges pack only the hosts found. Cells reveal with a brief sweep-in.
 * Colors: blue = alive, cyan = has open ports, amber = likely gateway, dim = quiet.
 * Tap a lit cell to open its IP elsewhere.
 */
@Composable
private fun HostMapBlock(b: JSONObject, onIp: (String) -> Unit) {
    val title = b.optString("title").ifBlank { "Subnet map" }
    val cidr = b.optString("cidr")
    val hostsArr = b.optJSONArray("hosts") ?: JSONArray()
    val hosts = (0 until hostsArr.length()).mapNotNull { hostsArr.optJSONObject(it) }
    if (hosts.isEmpty()) return

    val aliveColor = MaterialTheme.colorScheme.primary
    val portColor = Color(0xFF26C6DA)
    val gwColor = Color(0xFFFFB300)
    val emptyColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val labelColor = MaterialTheme.colorScheme.onSurface

    // Build the cell list. Full-slot mode draws the whole usable range (empty slots
    // included); dense mode (big or unparsable range) draws only the hosts found.
    val cidrNet = remember(cidr) { parseCidr(cidr) }
    val byIp = remember(hostsArr.toString()) { hosts.associateBy { ipToInt(it.optString("ip")) } }
    data class Cell(val host: JSONObject?)
    val fullMode = cidrNet != null && cidrNet.prefix in 23..30
    val cells: List<Cell> = remember(hostsArr.toString(), cidr) {
        if (fullMode && cidrNet != null) {
            val usable = (1 shl (32 - cidrNet.prefix)) - 2
            (0 until usable).map { i -> Cell(byIp[cidrNet.network + 1 + i]) }
        } else {
            hosts.sortedBy { ipToInt(it.optString("ip")) }.map { Cell(it) }
        }
    }
    val liveCount = hosts.size
    val cols = when {
        cells.size <= 36 -> 6
        cells.size <= 100 -> 10
        cells.size <= 256 -> 16
        else -> 22
    }
    val rows = ceil(cells.size / cols.toFloat()).toInt()

    // One sweep-in reveal on first show, cell by cell. In live mode the grid updates
    // as hosts stream in, so the per-cell sweep is skipped (new cells just appear).
    val live = b.optBoolean("live")
    val reveal = remember(hostsArr.toString()) { Animatable(if (live) 1f else 0f) }
    LaunchedEffect(hostsArr.toString()) {
        if (!live) reveal.animateTo(1f, tween(durationMillis = 650))
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = aliveColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(10.dp)) {
                val gap = 4.dp
                val cellSize = (maxWidth - gap * (cols - 1)) / cols
                val gridH = cellSize * rows + gap * (rows - 1)
                Canvas(
                    Modifier.fillMaxWidth().height(gridH).pointerInput(cols, cellSize, cells.size) {
                        detectTapGestures { pos ->
                            val stepX = (cellSize + gap).toPx()
                            val col = (pos.x / stepX).toInt()
                            val row = (pos.y / stepX).toInt()
                            val idx = row * cols + col
                            if (col in 0 until cols && idx in cells.indices) {
                                val ip = cells[idx].host?.optString("ip").orEmpty()
                                if (ip.isNotBlank()) onIp(ip)
                            }
                        }
                    }
                ) {
                    val stepPx = (cellSize + gap).toPx()
                    val sidePx = cellSize.toPx()
                    val radius = CornerRadius(sidePx * 0.28f, sidePx * 0.28f)
                    cells.forEachIndexed { i, c ->
                        // Sweep reveal: each cell fades in slightly after the one before.
                        val local = ((reveal.value * cells.size) - i).coerceIn(0f, 1f)
                        if (local <= 0f) return@forEachIndexed
                        val col = i % cols
                        val row = i / cols
                        val x = col * stepPx
                        val y = row * stepPx
                        val host = c.host
                        val base = when {
                            host == null -> emptyColor
                            host.optString("kind") == "gateway" -> gwColor
                            host.optInt("ports", 0) > 0 -> portColor
                            else -> aliveColor
                        }
                        if (host == null) {
                            drawRoundRect(base.copy(alpha = 0.35f * local), Offset(x, y),
                                Size(sidePx, sidePx), radius,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f))
                        } else {
                            drawRoundRect(base.copy(alpha = local), Offset(x, y),
                                Size(sidePx, sidePx), radius)
                        }
                    }
                }
            }
        }
        // Legend + caption.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LegendDot(aliveColor, "alive"); LegendDot(portColor, "open ports")
            LegendDot(gwColor, "gateway")
        }
        val scope = if (fullMode && cidrNet != null) "$cidr · $liveCount of ${cells.size} up"
            else "$liveCount host${if (liveCount == 1) "" else "s"}"
        Text("$scope. Tap a lit cell to open it elsewhere.",
            color = MaterialTheme.colorScheme.outline, fontSize = 10.sp)
    }
}

/**
 * A severity donut: one ring arc per segment, sized by its share, colored by tone.
 * The center shows the total. A legend lists each segment's label and count.
 */
@Composable
private fun DonutBlock(b: JSONObject) {
    val title = b.optString("title")
    val segArr = b.optJSONArray("segments") ?: JSONArray()
    data class Seg(val label: String, val value: Int, val color: Color)
    val neutral = MaterialTheme.colorScheme.outline
    val segs = (0 until segArr.length()).mapNotNull { segArr.optJSONObject(it) }.map {
        Seg(it.optString("label"), it.optInt("value", 0),
            toneColor(it.optString("tone")) ?: neutral)
    }
    val total = segs.sumOf { it.value }
    val onSurface = MaterialTheme.colorScheme.onSurface
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotBlank())
            Text(title, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp,
                fontWeight = FontWeight.Medium)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(Modifier.fillMaxWidth().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val stroke = 20.dp.toPx()
                        val inset = stroke / 2
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        val topLeft = Offset(inset, inset)
                        if (total == 0) {
                            drawArc(trackColor, 0f, 360f, false, topLeft, arcSize,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                        } else {
                            var start = -90f
                            segs.forEach { s ->
                                if (s.value == 0) return@forEach
                                val sweep = 360f * s.value / total
                                drawArc(s.color, start, sweep - 2f, false, topLeft, arcSize,
                                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                                        stroke, cap = androidx.compose.ui.graphics.StrokeCap.Butt))
                                start += sweep
                            }
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$total", color = onSurface, fontSize = 26.sp,
                            fontWeight = FontWeight.SemiBold)
                        Text(if (total == 1) "finding" else "findings",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                    }
                }
                Spacer(Modifier.width(18.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    segs.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Canvas(Modifier.size(11.dp)) {
                                drawRoundRect(s.color, cornerRadius = CornerRadius(3f, 3f))
                            }
                            Text("${s.value}  ${s.label}", color = onSurface, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * A horizontal gauge: a track painted in tone zones, with a marker at the value.
 * Used for things like TLS days-to-expiry (red/amber/green zones) or a risk score.
 */
@Composable
private fun GaugeBlock(b: JSONObject) {
    val title = b.optString("title")
    val label = b.optString("label")
    val value = b.optDouble("value", 0.0)
    val max = b.optDouble("max", 100.0).coerceAtLeast(0.0001)
    val caption = b.optString("caption")
    val zonesArr = b.optJSONArray("zones") ?: JSONArray()
    data class Zone(val upto: Double, val color: Color)
    val neutral = MaterialTheme.colorScheme.primary
    val zones = (0 until zonesArr.length()).mapNotNull { zonesArr.optJSONObject(it) }.map {
        Zone(it.optDouble("upto", max), toneColor(it.optString("tone")) ?: neutral)
    }.sortedBy { it.upto }
    val frac = (value / max).coerceIn(0.0, 1.0).toFloat()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotBlank())
            Text(title, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp,
                fontWeight = FontWeight.Medium)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (label.isNotBlank())
                    Text(label, color = onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                    val h = size.height
                    val r = CornerRadius(h / 2, h / 2)
                    drawRoundRect(trackColor, Offset(0f, 0f), Size(size.width, h), r)
                    // Zone bands left to right.
                    var prev = 0f
                    zones.forEach { z ->
                        val end = (z.upto / max).coerceIn(0.0, 1.0).toFloat()
                        if (end > prev) {
                            drawRoundRect(z.color.copy(alpha = 0.45f),
                                Offset(prev * size.width, 0f),
                                Size((end - prev) * size.width, h), r)
                            prev = end
                        }
                    }
                    // Filled value + marker.
                    val fillColor = zones.firstOrNull { frac * max <= it.upto }?.color ?: neutral
                    drawRoundRect(fillColor, Offset(0f, 0f), Size(frac * size.width, h), r)
                    val mx = (frac * size.width).coerceIn(2f, size.width - 2f)
                    drawRoundRect(onSurface, Offset(mx - 2f, -2f), Size(4f, h + 4f),
                        CornerRadius(2f, 2f))
                }
                if (caption.isNotBlank())
                    Text(caption, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
            }
        }
    }
}

/**
 * A latency chart: round-trip time per probe as a filled line, an average guide,
 * and dropped probes as red ticks along the baseline. Samples of -1 mean a loss.
 * The line draws in left to right on first show.
 */
@Composable
private fun LatencyBlock(b: JSONObject) {
    val title = b.optString("title").ifBlank { "Round-trip (ms)" }
    val caption = b.optString("caption")
    val arr = b.optJSONArray("samples") ?: JSONArray()
    val samples = (0 until arr.length()).map { arr.optDouble(it, -1.0) }
    val valid = samples.filter { it >= 0 }
    if (valid.isEmpty()) return

    val maxV = (valid.max() * 1.15).coerceAtLeast(1.0)
    val avg = valid.average()
    val lineColor = MaterialTheme.colorScheme.primary
    val fillColor = lineColor.copy(alpha = 0.18f)
    val lossColor = MaterialTheme.colorScheme.error
    val guideColor = MaterialTheme.colorScheme.outline

    // In live mode the series grows with each reply, so draw the full line each time
    // (no left-to-right sweep that would restart on every new sample).
    val live = b.optBoolean("live")
    val reveal = remember(arr.toString()) { Animatable(if (live) 1f else 0f) }
    LaunchedEffect(arr.toString()) { if (!live) reveal.animateTo(1f, tween(700)) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = lineColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Canvas(Modifier.fillMaxWidth().height(130.dp).padding(14.dp)) {
                val w = size.width
                val h = size.height
                val n = samples.size
                fun xAt(i: Int) = if (n <= 1) 0f else w * i / (n - 1)
                fun yAt(v: Double) = (h - (v / maxV).toFloat() * h).coerceIn(0f, h)

                // Average guide line (dashed).
                val avgY = yAt(avg)
                drawLine(guideColor, Offset(0f, avgY), Offset(w, avgY), strokeWidth = 1.5f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))

                // Reveal cutoff for the draw-in.
                val shown = (reveal.value * n).toInt().coerceIn(0, n)

                // Area + line through the valid points, broken at losses.
                val area = Path()
                val line = Path()
                var started = false
                var firstX = 0f; var lastX = 0f
                for (i in 0 until shown) {
                    val v = samples[i]
                    if (v < 0) { started = false; continue }
                    val x = xAt(i); val y = yAt(v)
                    if (!started) {
                        line.moveTo(x, y); area.moveTo(x, h); area.lineTo(x, y)
                        started = true; firstX = x
                    } else {
                        line.lineTo(x, y); area.lineTo(x, y)
                    }
                    lastX = x
                }
                if (lastX > firstX) {
                    area.lineTo(lastX, h); area.close()
                    drawPath(area, fillColor)
                }
                drawPath(line, lineColor, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f))

                // Points and loss ticks.
                for (i in 0 until shown) {
                    val v = samples[i]
                    val x = xAt(i)
                    if (v < 0) {
                        drawLine(lossColor, Offset(x, h), Offset(x, h * 0.72f), strokeWidth = 3f)
                    } else {
                        drawCircle(lineColor, 3.5f, Offset(x, yAt(v)))
                    }
                }
            }
        }
        if (caption.isNotBlank())
            Text(caption, color = MaterialTheme.colorScheme.outline, fontSize = 10.sp)
    }
}

/**
 * A wrap of service chips, each colored by exposure risk: red for risky or plaintext
 * services (Telnet, SMB, RDP, unauthenticated stores), amber for remote admin (SSH),
 * blue for ordinary services. Reads as a one-glance exposure board.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ChipsBlock(b: JSONObject, onIp: (String) -> Unit) {
    val title = b.optString("title")
    val subtitle = b.optString("subtitle")
    val arr = b.optJSONArray("chips") ?: JSONArray()
    val chips = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    if (chips.isEmpty()) return
    val blue = MaterialTheme.colorScheme.primary

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotBlank())
            Text(title, color = blue, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        if (subtitle.isNotBlank())
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            chips.forEach { c ->
                val tone = toneColor(c.optString("tone")) ?: blue
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(tone.copy(alpha = 0.16f))
                        .border(1.dp, tone.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(c.optString("label"), color = tone, fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
                }
            }
        }
        if (chips.any { it.optString("tone") == "bad" })
            Text("Red marks risky or plaintext services. Only expose what you must.",
                color = MaterialTheme.colorScheme.outline, fontSize = 10.sp)
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.size(9.dp)) { drawRoundRect(color, cornerRadius = CornerRadius(3f, 3f)) }
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
    }
}

/** IPv4 CIDR broken into its network address and prefix, as unsigned ints. */
private data class CidrNet(val network: Int, val prefix: Int)

private fun ipToInt(ip: String): Int? {
    val parts = ip.trim().split(".")
    if (parts.size != 4) return null
    var v = 0
    for (p in parts) {
        val o = p.toIntOrNull() ?: return null
        if (o !in 0..255) return null
        v = (v shl 8) or o
    }
    return v
}

private fun parseCidr(cidr: String): CidrNet? {
    val slash = cidr.indexOf('/')
    if (slash < 0) return null
    val ip = ipToInt(cidr.substring(0, slash)) ?: return null
    val prefix = cidr.substring(slash + 1).toIntOrNull() ?: return null
    if (prefix !in 0..32) return null
    val mask = if (prefix == 0) 0 else (-1 shl (32 - prefix))
    return CidrNet(ip and mask, prefix)
}

@Composable
private fun CardBlock(b: JSONObject) {
    val fields = b.optJSONArray("fields") ?: JSONArray()
    val title = b.optString("title")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title.isNotBlank())
            Text(title, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp,
                fontWeight = FontWeight.Medium)
        Card(colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (i in 0 until fields.length()) {
                    val f = fields.optJSONObject(i) ?: continue
                    val tone = toneColor(f.optString("tone"))
                    Row(Modifier.fillMaxWidth()) {
                        Text(f.optString("label"), Modifier.width(96.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(f.optString("value"), Modifier.weight(1f),
                            color = tone ?: MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}

@Composable
private fun toneColor(tone: String): Color? = when (tone) {
    "good" -> Color(0xFF4CAF50)
    "warn" -> Color(0xFFFFB300)
    "bad" -> MaterialTheme.colorScheme.error
    else -> null
}

private fun JSONArray?.toStrList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).map { optString(it) }
}

private fun validIpv4(s: String): Boolean {
    val parts = s.split(".")
    return parts.size == 4 && parts.all { (it.toIntOrNull() ?: 999) in 0..255 }
}

/** A traceroute hop ladder: one rung per hop, top (you) to bottom (target). Each
 *  rung shows the hop number, the IP and rDNS name, and a latency bar sized by the
 *  round-trip time and colored by it. Timeouts show greyed with no bar. A divider
 *  marks where the path leaves the local network. */
@Composable
private fun LadderBlock(b: JSONObject, onIp: (String) -> Unit) {
    val title = b.optString("title")
    val arr = b.optJSONArray("hops") ?: JSONArray()
    val hops = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    if (hops.isEmpty()) return
    val blue = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val good = Color(0xFF4CAF50); val warn = Color(0xFFFFB300); val bad = Color(0xFFE5534B)
    val maxRtt = hops.mapNotNull { if (it.has("rtt")) it.optDouble("rtt") else null }
        .maxOrNull()?.coerceAtLeast(1.0) ?: 1.0

    fun rttColor(ms: Double) = when {
        ms < 20 -> good
        ms < 80 -> warn
        else -> bad
    }

    // The first non-LAN hop: a "leaves your network" marker goes just before it.
    val firstWan = hops.indexOfFirst { it.optString("ip") != "*" && !it.optBoolean("lan") }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (title.isNotBlank())
            Text(title, color = blue, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        hops.forEachIndexed { i, h ->
            if (i == firstWan && firstWan > 0) {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.width(34.dp))
                    Box(Modifier.height(1.dp).width(16.dp).background(muted.copy(alpha = 0.4f)))
                    Spacer(Modifier.width(6.dp))
                    Text("leaves your network", color = muted, fontSize = 9.5.sp)
                }
            }
            val ip = h.optString("ip")
            val host = h.optString("host")
            val hasRtt = h.has("rtt")
            val rtt = h.optDouble("rtt", -1.0)
            val lan = h.optBoolean("lan")
            val dot = when {
                ip == "*" -> muted.copy(alpha = 0.4f)
                lan -> warn
                else -> blue
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).clip(CircleShape).background(dot.copy(alpha = 0.18f))
                    .border(1.dp, dot.copy(alpha = 0.7f), CircleShape),
                    contentAlignment = Alignment.Center) {
                    Text("${h.optInt("n", i + 1)}", color = dot, fontSize = 10.sp,
                        fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    if (ip == "*") {
                        Text("no reply", color = muted, fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace)
                    } else {
                        Text(ip, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.clickable { onIp(ip) })
                        if (host.isNotBlank())
                            Text(host, color = muted, fontSize = 10.5.sp, maxLines = 1)
                    }
                }
                // latency bar + value
                if (hasRtt) {
                    val c = rttColor(rtt)
                    Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(120.dp)) {
                        Text("${"%.1f".format(rtt)} ms", color = c, fontSize = 11.sp)
                        Spacer(Modifier.height(3.dp))
                        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                            .background(muted.copy(alpha = 0.15f))) {
                            Box(Modifier.fillMaxWidth((rtt / maxRtt).toFloat().coerceIn(0.03f, 1f))
                                .height(5.dp).clip(RoundedCornerShape(3.dp)).background(c))
                        }
                    }
                } else if (ip != "*") {
                    Text("·", color = muted, fontSize = 11.sp)
                }
            }
        }
    }
}

/** A presence timeline for Network Watch: one row per host, a strip of cells across
 *  the recent sweeps (green = answered, dim = silent), newest on the right. A small
 *  dot shows the host's current state. Lets you see who comes and goes over time. */
@Composable
private fun TimelineBlock(b: JSONObject, onIp: (String) -> Unit) {
    val title = b.optString("title")
    val sweeps = b.optInt("sweeps", 0)
    val arr = b.optJSONArray("rows") ?: JSONArray()
    val rows = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    if (rows.isEmpty()) return
    val blue = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val up = Color(0xFF4CAF50)
    val down = muted.copy(alpha = 0.18f)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (title.isNotBlank())
            Text(title, color = blue, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        if (sweeps > 0)
            Text("last $sweeps sweep${if (sweeps == 1) "" else "s"} · newest at right",
                color = muted, fontSize = 10.sp)
        rows.forEach { r ->
            val ip = r.optString("ip")
            val cellsArr = r.optJSONArray("cells") ?: JSONArray()
            val cells = (0 until cellsArr.length()).map { cellsArr.optInt(it) == 1 }
            val isUp = r.optBoolean("up")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape)
                    .background(if (isUp) up else muted.copy(alpha = 0.4f)))
                Spacer(Modifier.width(7.dp))
                Text(ip, color = MaterialTheme.colorScheme.onSurface, fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.width(104.dp).clickable { onIp(ip) })
                Spacer(Modifier.width(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    cells.takeLast(34).forEach { on ->
                        Box(Modifier.size(width = 7.dp, height = 14.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (on) up else down))
                    }
                }
            }
        }
    }
}

/** A world map of outages (or any located points) with a Map/Table toggle, Map first.
 *  Markers sit at country centroids on an equirectangular projection, sized and colored
 *  by severity. Tap a marker to read its label and value. Table mode shows the same rows
 *  (including entries with no known location). */
@Composable
private fun GeoMapBlock(
    b: JSONObject,
    onIp: (String) -> Unit,
    onCountry: ((String, String) -> Unit)? = null,
) {
    data class Mark(val lat: Double, val lon: Double, val label: String,
                    val value: Double, val tone: String, val code: String)
    val title = b.optString("title")
    val headline = b.optString("headline")
    val arr = b.optJSONArray("markers") ?: JSONArray()
    val marks = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map {
        Mark(it.optDouble("lat"), it.optDouble("lon"), it.optString("label"),
            it.optDouble("value"), it.optString("tone"), it.optString("code"))
    }
    val blue = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val onSurface = MaterialTheme.colorScheme.onSurface
    val red = Color(0xFFE5534B); val amber = Color(0xFFFFB300)
    fun toneColorOf(t: String) = when (t) { "bad" -> red; "warn" -> amber; else -> blue }
    val top = marks.maxOfOrNull { it.value } ?: 0.0
    val context = androidx.compose.ui.platform.LocalContext.current

    var mode by remember(title) { mutableStateOf(if (marks.isEmpty()) "table" else "map") }
    var selected by remember(title) { mutableStateOf(-1) }

    val ocean = Color(0xFF0F1E2B)
    val grat = muted.copy(alpha = 0.13f)
    val labelArgb = muted.copy(alpha = 0.32f)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (title.isNotBlank())
                Text(title, color = blue, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f))
            else Spacer(Modifier.weight(1f))
            // Map | Table segmented toggle.
            Row(Modifier.clip(RoundedCornerShape(8.dp))
                .background(muted.copy(alpha = 0.12f))) {
                listOf("map" to "Map", "table" to "Table").forEach { (key, lbl) ->
                    val on = mode == key
                    Text(lbl, fontSize = 12.sp,
                        color = if (on) MaterialTheme.colorScheme.onPrimary else muted,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp))
                            .background(if (on) blue else Color.Transparent)
                            .clickable { mode = key }
                            .padding(horizontal = 14.dp, vertical = 5.dp))
                }
            }
        }

        // One-line summary of the worst disruption and how many were affected.
        if (headline.isNotBlank())
            Text(headline, color = onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)

        if (mode == "table") {
            val tableBlock = JSONObject()
                .put("kind", "table")
                .put("columns", b.optJSONArray("columns") ?: JSONArray())
                .put("rows", b.optJSONArray("rows") ?: JSONArray())
                .put("tones", b.optJSONArray("tones") ?: JSONArray())
            TableBlock(tableBlock, onIp)
            return@Column
        }

        Canvas(
            Modifier.fillMaxWidth().aspectRatio(2f)
                .clip(RoundedCornerShape(10.dp))
                .pointerInput(marks.size) {
                    detectTapGestures { pos ->
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        var best = -1; var bestD = Float.MAX_VALUE
                        marks.forEachIndexed { i, m ->
                            val x = ((m.lon + 180.0) / 360.0 * w).toFloat()
                            val y = ((90.0 - m.lat) / 180.0 * h).toFloat()
                            val d = kotlin.math.hypot(pos.x - x, pos.y - y)
                            if (d < bestD) { bestD = d; best = i }
                        }
                        selected = if (bestD <= 44f) best else -1
                    }
                },
        ) {
            val w = size.width; val h = size.height
            drawRect(ocean)
            // graticule: meridians every 30 degrees, parallels every 30 degrees.
            for (lon in -150..150 step 30) {
                val x = ((lon + 180f) / 360f) * w
                drawLine(grat, Offset(x, 0f), Offset(x, h), 1f)
            }
            for (lat in -60..60 step 30) {
                val y = ((90f - lat) / 180f) * h
                drawLine(if (lat == 0) grat.copy(alpha = 0.22f) else grat,
                    Offset(0f, y), Offset(w, y), 1f)
            }
            // faint continent labels for orientation
            drawIntoCanvas { canvas ->
                val paint = android.graphics.Paint().apply {
                    color = labelArgb.toArgbInt(); isAntiAlias = true
                    textSize = h * 0.045f; textAlign = android.graphics.Paint.Align.CENTER
                }
                fun lbl(t: String, lat: Double, lon: Double) {
                    val x = ((lon + 180.0) / 360.0 * w).toFloat()
                    val y = ((90.0 - lat) / 180.0 * h).toFloat()
                    canvas.nativeCanvas.drawText(t, x, y, paint)
                }
                lbl("N. AMERICA", 46.0, -100.0); lbl("S. AMERICA", -20.0, -60.0)
                lbl("EUROPE", 54.0, 18.0); lbl("AFRICA", 2.0, 22.0)
                lbl("ASIA", 50.0, 95.0); lbl("OCEANIA", -27.0, 140.0)
            }
            // markers, worst drawn last so they sit on top
            marks.sortedBy { it.value }.forEach { m ->
                val x = ((m.lon + 180.0) / 360.0 * w).toFloat()
                val y = ((90.0 - m.lat) / 180.0 * h).toFloat()
                val frac = if (top > 0) (m.value / top) else 0.0
                val r = (4f + kotlin.math.sqrt(frac).toFloat() * (h * 0.04f)).coerceIn(3f, h * 0.09f)
                val c = toneColorOf(m.tone)
                drawCircle(c.copy(alpha = 0.30f), r, Offset(x, y))
                drawCircle(c, r, Offset(x, y), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6f))
            }
            // highlight the selected marker
            if (selected in marks.indices) {
                val m = marks[selected]
                val x = ((m.lon + 180.0) / 360.0 * w).toFloat()
                val y = ((90.0 - m.lat) / 180.0 * h).toFloat()
                drawCircle(onSurface, h * 0.055f, Offset(x, y), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f))
            }
        }

        if (selected in marks.indices) {
            val m = marks[selected]
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(toneColorOf(m.tone)))
                Text(m.label, color = onSurface, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text("score ${"%,.0f".format(m.value)}", color = muted, fontSize = 12.sp)
            }
            // Act on the tapped country: drill into its regions, or open it on IODA.
            if (m.code.isNotBlank()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onCountry != null)
                        GeoActionChip("Regions here") { onCountry(m.code, m.label) }
                    GeoActionChip("Open on IODA") {
                        val url = "https://ioda.inetintel.cc.gatech.edu/country/${m.code}"
                        runCatching {
                            context.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse(url)))
                        }
                    }
                }
            }
        } else {
            Text("Tap a marker for its country and score. Bigger, redder dots are worse.",
                color = muted, fontSize = 10.5.sp)
        }

        // Legend: the severity scale the dots use.
        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("minor" to blue, "moderate" to amber, "severe" to red)
                .forEachIndexed { i, (lbl, c) ->
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size((5 + i * 3).dp).clip(CircleShape).background(c))
                        Text(lbl, color = muted, fontSize = 10.sp)
                    }
                }
        }
    }
}

@Composable
private fun GeoActionChip(label: String, onClick: () -> Unit) {
    Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.Medium,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp))
}

private fun Color.toArgbInt(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())
