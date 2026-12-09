package com.hi3.nettools.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.data.NetworkHost
import com.hi3.nettools.ui.NettoolsViewModel

private val RISKY_PORTS = setOf(23, 21, 139, 445, 3389, 5900, 3306, 6379, 27017, 9200, 1433, 5432, 11211)
private val ADMIN_PORTS = setOf(22, 3389, 5985, 5986, 389, 636, 161, 23)

private fun portTone(port: Int): Int = when {
    port in RISKY_PORTS -> 2   // risky / plaintext
    port in ADMIN_PORTS -> 1   // remote admin
    else -> 0                  // ordinary
}

private fun riskColor(score: Int): Color = when {
    score >= 60 -> Color(0xFFE5534B)
    score >= 25 -> Color(0xFFFFB300)
    else -> Color(0xFF4CAF50)
}

/** The accumulating network map: every host learned across tool runs this session,
 *  with the ports, services, vendor and risk gathered about each. Tap a host to run
 *  another tool against it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkScreen(vm: NettoolsViewModel, onOpenWith: (String, Map<String, String>) -> Unit) {
    val hosts = vm.networkHosts()
    var handoffIp by remember { mutableStateOf<String?>(null) }
    val toolIds = remember(vm) { vm.tools.map { it.id }.toSet() }

    handoffIp?.let { ip ->
        val sheet = rememberModalBottomSheetState()
        ModalBottomSheet(onDismissRequest = { handoffIp = null }, sheetState = sheet) {
            HandoffSheet(ip, toolIds) { toolId, pf -> handoffIp = null; onOpenWith(toolId, pf) }
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Network map", fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(10.dp))
            Text(if (hosts.isEmpty()) "" else "${hosts.size} host${if (hosts.size == 1) "" else "s"}",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (hosts.isNotEmpty()) {
                TextButton(onClick = { vm.clearNetwork() }) { Text("Clear") }
            }
        }
        Text(
            "Hosts collected from your scans this session. Run Discover, Port Scan, " +
                "Fingerprint, Vuln Scan or Inventory and they fill in here.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )

        if (hosts.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No hosts yet.\nRun a discovery or scan to build the map.",
                    fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(hosts, key = { it.ip }) { h ->
                    HostCard(h, onTap = { handoffIp = h.ip }, onForget = { vm.forgetHost(h.ip) })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HostCard(h: NetworkHost, onTap: () -> Unit, onForget: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onTap),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (h.deviceType == "gateway") {
                    Box(Modifier.size(8.dp).clip(CircleShape)
                        .background(Color(0xFFFFB300)))
                    Spacer(Modifier.width(8.dp))
                }
                Text(h.ip, fontFamily = FontFamily.Monospace, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.weight(1f))
                if (h.assessed) RiskPill(h.risk)
                if (h.vulnCount > 0) {
                    Spacer(Modifier.width(6.dp))
                    VulnBadge(h)
                }
            }

            val sub = buildList {
                if (h.hostname.isNotBlank()) add(h.hostname)
                if (h.vendor.isNotBlank()) add(h.vendor)
                if (h.deviceType.isNotBlank() && h.deviceType != "gateway") add(h.deviceType)
            }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (h.ports.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    h.ports.sorted().forEach { port ->
                        PortChip(port, h.services[port])
                    }
                }
            }

            if (h.note.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(h.note, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("seen by ${h.sources.joinToString(", ")}", fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                Spacer(Modifier.weight(1f))
                Icon(Icons.Default.DeleteOutline, contentDescription = "Forget host",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(18.dp).clickable(onClick = onForget))
            }
        }
    }
}

@Composable
private fun RiskPill(score: Int) {
    val c = riskColor(score)
    Box(
        Modifier.clip(RoundedCornerShape(8.dp)).background(c.copy(alpha = 0.18f))
            .border(1.dp, c.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text("risk $score", color = c, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun VulnBadge(h: NetworkHost) {
    val c = when {
        h.vulnHigh > 0 -> Color(0xFFE5534B)
        h.vulnMed > 0 -> Color(0xFFFFB300)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        Modifier.clip(RoundedCornerShape(8.dp)).background(c.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text("${h.vulnCount} finding${if (h.vulnCount == 1) "" else "s"}",
            color = c, fontSize = 11.sp)
    }
}

@Composable
private fun PortChip(port: Int, service: String?) {
    val tone = when (portTone(port)) {
        2 -> Color(0xFFE5534B)
        1 -> Color(0xFFFFB300)
        else -> MaterialTheme.colorScheme.primary
    }
    val label = if (service.isNullOrBlank()) "$port" else "$port $service"
    Box(
        Modifier.clip(RoundedCornerShape(7.dp)).background(tone.copy(alpha = 0.14f))
            .border(1.dp, tone.copy(alpha = 0.55f), RoundedCornerShape(7.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
    ) {
        Text(label, color = tone, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
    }
}
