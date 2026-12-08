package com.hi3.nettools.ui.screens

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * On-device Wi-Fi scanner. Triggers a real scan (needs CHANGE_WIFI_STATE +
 * location permission + Location services on), listens for results, and lists
 * access points as cards with signal bars, channel/band, and security, sorted
 * by signal. Re-scannable. Scans the phone's own radio in either engine mode.
 */
@Composable
fun WifiScreen() {
    val context = LocalContext.current
    val wm = remember {
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }

    var aps by remember { mutableStateOf<List<ScanResult>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var lastScan by remember { mutableLongStateOf(0L) }
    var hasPerm by remember {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED)
    }

    fun loadResults(finalize: Boolean) {
        @Suppress("DEPRECATION")
        val res = runCatching { wm?.scanResults ?: emptyList() }.getOrDefault(emptyList())
        aps = res.sortedByDescending { it.level }
        if (finalize) {
            scanning = false
            lastScan = System.currentTimeMillis()
            message = if (aps.isEmpty())
                "No networks found. Check that Wi-Fi and Location are on. Android also " +
                    "rate-limits scans, so wait about 30 seconds and try again."
            else null
        }
    }

    fun beginScan() {
        if (wm == null) { message = "Wi-Fi service is unavailable on this device."; return }
        if (!hasPerm) { message = "Location permission is required for Wi-Fi scans."; return }
        if (!wm.isWifiEnabled) { message = "Wi-Fi is off. Turn it on, then scan."; return }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val locationOn = lm != null && runCatching {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
        if (!locationOn) {
            message = "Location is off. Android only returns Wi-Fi scan results when " +
                "Location services are on. Turn Location on, then scan."
            return
        }
        scanning = true
        message = null
        loadResults(finalize = false)          // show any cached APs immediately
        @Suppress("DEPRECATION")
        runCatching { wm.startScan() }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()) { granted ->
        hasPerm = granted
        if (granted) beginScan()
        else message = "Location permission denied. Grant it to scan for Wi-Fi networks."
    }

    // Deliver results as the system finishes each scan.
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { loadResults(finalize = true) }
        }
        runCatching {
            context.registerReceiver(receiver,
                IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    // Kick off a scan on open (asking for permission first if needed).
    LaunchedEffect(Unit) {
        if (hasPerm) beginScan()
        else permLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    // Fallback: if no results broadcast arrives, read the cache after a timeout.
    LaunchedEffect(scanning) {
        if (scanning) { delay(12_000); if (scanning) loadResults(finalize = true) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Wi-Fi Scan", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurface)
        Text("Nearby access points, strongest first. Scans the phone's radio.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = { if (hasPerm) beginScan()
                    else permLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION) },
                enabled = !scanning,
            ) { Text(if (aps.isEmpty()) "Scan" else "Rescan") }
            if (scanning) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("scanning …", fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (aps.isNotEmpty()) {
                Text("${aps.size} network${if (aps.size == 1) "" else "s"}",
                    fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary)
            }
        }

        message?.let {
            Card(colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(it, Modifier.padding(12.dp), fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        aps.forEach { ap -> ApCard(ap) }
    }
}

@Composable
private fun ApCard(ap: ScanResult) {
    @Suppress("DEPRECATION") val ssidRaw = ap.SSID ?: ""
    val ssid = ssidRaw.ifBlank { "(hidden network)" }
    @Suppress("DEPRECATION") val caps = ap.capabilities ?: ""
    val sec = security(caps)
    val bars = signalBars(ap.level)
    val barColor = when {
        bars >= 3 -> Color(0xFF4FC3F7)
        bars == 2 -> Color(0xFFFFB74D)
        else -> MaterialTheme.colorScheme.error
    }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SignalBars(bars, barColor)
            Column(Modifier.weight(1f)) {
                Text(ssid, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface)
                Text("ch ${channel(ap.frequency)} · ${band(ap.frequency)} · ${ap.level} dBm",
                    fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(ap.BSSID ?: "", fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.outline)
            }
            SecurityBadge(sec)
        }
    }
}

@Composable
private fun SignalBars(bars: Int, color: Color) {
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.size(width = 30.dp, height = 26.dp)) {
        val n = 4
        val gap = 3.dp.toPx()
        val barW = (size.width - gap * (n - 1)) / n
        for (i in 0 until n) {
            val h = size.height * (0.4f + 0.2f * i)
            val x = i * (barW + gap)
            val y = size.height - h
            drawRect(
                color = if (i < bars) color else empty,
                topLeft = Offset(x, y),
                size = Size(barW, h),
            )
        }
    }
}

@Composable
private fun SecurityBadge(sec: String) {
    val color = when (sec) {
        "Open" -> MaterialTheme.colorScheme.error
        "WEP" -> Color(0xFFFFB74D)
        else -> Color(0xFF4FC3F7)
    }
    Surface(color = color.copy(alpha = 0.15f), shape = RoundedCornerShape(8.dp)) {
        Text(sec, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            fontSize = 11.sp, color = color, fontWeight = FontWeight.Medium)
    }
}

private fun security(caps: String): String = when {
    caps.contains("WPA3") -> "WPA3"
    caps.contains("WPA2") -> "WPA2"
    caps.contains("WPA") -> "WPA"
    caps.contains("WEP") -> "WEP"
    caps.contains("OWE") -> "OWE"
    else -> "Open"
}

/** 0..4 bars from RSSI (dBm). */
private fun signalBars(level: Int): Int = when {
    level >= -55 -> 4
    level >= -66 -> 3
    level >= -74 -> 2
    level >= -82 -> 1
    else -> 0
}

private fun channel(freqMhz: Int): Int = when {
    freqMhz == 2484 -> 14
    freqMhz in 2412..2472 -> (freqMhz - 2412) / 5 + 1
    freqMhz in 5000..5900 -> (freqMhz - 5000) / 5
    freqMhz in 5955..7115 -> (freqMhz - 5955) / 5 + 1
    else -> 0
}

private fun band(freqMhz: Int): String = when {
    freqMhz in 2400..2500 -> "2.4 GHz"
    freqMhz in 4900..5900 -> "5 GHz"
    freqMhz in 5925..7125 -> "6 GHz"
    else -> "?"
}
