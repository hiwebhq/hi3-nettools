package com.hi3.nettools.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.rememberScrollState
import kotlin.math.PI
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
import androidx.compose.ui.graphics.Color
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
fun ResultView(view: JSONObject, onIp: (String) -> Unit) {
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

/** A compact aligned grid for tables up to 4 columns. */
@Composable
private fun GridTable(
    columns: List<String>,
    rows: List<List<String>>,
    ipCol: Int,
    onIp: (String) -> Unit,
    tones: List<String> = emptyList(),
) {
    Card(colors = CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                columns.forEach { c ->
                    Text(c.uppercase(), Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            HorizontalDivider()
            rows.forEachIndexed { r, row ->
                val rowTone = toneColor(tones.getOrNull(r) ?: "")
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    columns.indices.forEach { c ->
                        val cell = row.getOrElse(c) { "" }
                        Cell(cell, Modifier.weight(1f), tappable = (c == ipCol),
                            onIp = onIp, overrideColor = rowTone)
                    }
                }
                if (r < rows.size - 1) HorizontalDivider(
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
    Text(
        text.ifBlank { "·" },
        modifier = if (isIp) modifier.clickable { onIp(text) } else modifier,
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
