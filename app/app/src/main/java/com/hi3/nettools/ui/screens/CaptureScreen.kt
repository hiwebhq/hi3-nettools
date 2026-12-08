package com.hi3.nettools.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.capture.CaptureLog
import com.hi3.nettools.capture.DnsCaptureService
import com.hi3.nettools.capture.DnsEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun CaptureScreen() {
    val context = LocalContext.current
    val consent = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) DnsCaptureService.start(context)
    }
    val notif = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { }

    fun startCapture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            notif.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        val prep = VpnService.prepare(context)
        if (prep != null) consent.launch(prep) else DnsCaptureService.start(context)
    }

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Text("DNS Capture", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "Logs every domain this device and its apps look up, using a local VPN that " +
                "captures DNS only. Other traffic is untouched, so connectivity stays normal. " +
                "No root. Authorized use only.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )

        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (CaptureLog.running) {
                Button(
                    onClick = { DnsCaptureService.stop(context) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Icon(Icons.Default.Stop, null, Modifier.height(18.dp)); Spacer(Modifier.height(0.dp)); Text(" Stop") }
            } else {
                Button(onClick = { startCapture() }) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.height(18.dp)); Text(" Start capture")
                }
            }
            Text(
                if (CaptureLog.running) "● live · ${CaptureLog.queries} queries"
                else if (CaptureLog.queries > 0) "stopped · ${CaptureLog.queries} captured"
                else "idle",
                fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                color = if (CaptureLog.running) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (CaptureLog.status.isNotBlank())
            Text(CaptureLog.status, fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp))

        if (CaptureLog.entries.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { shareLog(context) }) {
                    Icon(Icons.Default.Share, null, Modifier.height(16.dp)); Text(" Export")
                }
                OutlinedButton(onClick = { CaptureLog.clear() }) { Text("Clear") }
            }
        }

        Spacer(Modifier.height(10.dp))
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(CaptureLog.entries) { e -> DnsRow(e) }
        }
    }
}

@Composable
private fun DnsRow(e: DnsEntry) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.domain, color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Text(e.type, color = MaterialTheme.colorScheme.primary,
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
            if (e.answers.isNotEmpty())
                Text(e.answers.joinToString(", "),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            Text(TIME.format(Date(e.timeMillis)),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
        }
    }
}

private val TIME = SimpleDateFormat("HH:mm:ss", Locale.US)

private fun shareLog(context: android.content.Context) {
    val body = buildString {
        append("Hi3-NetTools DNS capture (${CaptureLog.entries.size} entries)\n\n")
        CaptureLog.entries.asReversed().forEach { e ->
            append(TIME.format(Date(e.timeMillis)))
            append("  ${e.type}  ${e.domain}")
            if (e.answers.isNotEmpty()) append("  -> ${e.answers.joinToString(", ")}")
            append("\n")
        }
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"; putExtra(Intent.EXTRA_TEXT, body)
    }
    context.startActivity(Intent.createChooser(send, "Export DNS capture"))
}
