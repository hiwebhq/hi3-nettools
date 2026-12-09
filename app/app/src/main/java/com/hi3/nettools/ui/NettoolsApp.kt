package com.hi3.nettools.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.R
import com.hi3.nettools.data.HistoryEntry
import com.hi3.nettools.model.Tool
import com.hi3.nettools.ui.screens.AboutScreen
import com.hi3.nettools.ui.screens.CaptureScreen
import com.hi3.nettools.ui.screens.HelpScreen
import com.hi3.nettools.ui.screens.HistoryEntryScreen
import com.hi3.nettools.ui.screens.HistoryScreen
import com.hi3.nettools.ui.screens.NetworkScreen
import com.hi3.nettools.ui.screens.SettingsScreen
import com.hi3.nettools.ui.screens.SpeedTestScreen
import com.hi3.nettools.ui.screens.TerminalScreen
import com.hi3.nettools.ui.screens.ToolDetailScreen
import com.hi3.nettools.ui.screens.ToolListScreen
import com.hi3.nettools.ui.screens.WifiScreen

private sealed interface Screen {
    data object Home : Screen
    data class Detail(val tool: Tool, val prefill: Map<String, String> = emptyMap()) : Screen
    data class Terminal(val host: String? = null) : Screen
    data class Speed(val tool: Tool) : Screen
    data object Wifi : Screen
    data object Capture : Screen
    data object Settings : Screen
    data object About : Screen
    data object Help : Screen
    data object Network : Screen
    data object History : Screen
    data class HistoryView(val entry: HistoryEntry) : Screen
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NettoolsApp(vm: NettoolsViewModel) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }

    // On Detail/Settings, the system Back button returns to Home instead of
    // exiting the app (mirrors the toolbar back arrow). On Home it stays disabled
    // so Back falls through and leaves the app as usual.
    BackHandler(enabled = screen !is Screen.Home) {
        screen = if (screen is Screen.HistoryView) Screen.History else Screen.Home
    }

    // Cross-tool handoff: open another tool with a value (usually an IP) prefilled.
    val openWith: (String, Map<String, String>) -> Unit = openWith@{ toolId, prefill ->
        val t = vm.tools.find { it.id == toolId } ?: return@openWith
        vm.noteOpened(t.id)
        screen = when {
            t.category == "shell" -> Screen.Terminal(prefill["host"])
            t.id == "speedtest" -> Screen.Speed(t)
            t.id == "wifi" -> Screen.Wifi
            else -> Screen.Detail(t, prefill)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                navigationIcon = {
                    if (screen !is Screen.Home) {
                        IconButton(onClick = {
                            screen = if (screen is Screen.HistoryView) Screen.History else Screen.Home
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                title = { BrandTitle(onClick = { screen = Screen.About }) },
                actions = {
                    if (screen is Screen.Home) {
                        IconButton(onClick = { screen = Screen.Help }) {
                            Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = "Help")
                        }
                        IconButton(onClick = { screen = Screen.Network }) {
                            Icon(Icons.Default.Hub, contentDescription = "Network map")
                        }
                        IconButton(onClick = { screen = Screen.History }) {
                            Icon(Icons.Default.History, contentDescription = "History")
                        }
                        IconButton(onClick = { vm.refresh() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reload")
                        }
                        IconButton(onClick = { screen = Screen.Settings }) {
                            Icon(Icons.Default.Settings, contentDescription = "Settings")
                        }
                    }
                },
            )
        },
    ) { padding ->
        // consumeWindowInsets lets inner screens use imePadding/navigationBarsPadding
        // (the SSH terminal) without double-counting what the Scaffold already applied.
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when (val s = screen) {
                is Screen.Home -> ToolListScreen(vm, onOpen = { tool ->
                    // A few tools get a purpose-built screen instead of the standard
                    // param-form/console view: SSH is interactive, speed test shows gauges.
                    vm.noteOpened(tool.id)
                    screen = when {
                        tool.category == "shell" -> Screen.Terminal()
                        tool.id == "speedtest" -> Screen.Speed(tool)
                        tool.id == "wifi" -> Screen.Wifi
                        tool.id == "capture" && vm.standalone -> Screen.Capture
                        else -> Screen.Detail(tool)
                    }
                }, onOpenWith = openWith)
                is Screen.Detail -> ToolDetailScreen(vm, s.tool, s.prefill, openWith)
                is Screen.Terminal -> TerminalScreen(s.host)
                is Screen.Speed -> SpeedTestScreen(vm, s.tool)
                is Screen.Wifi -> WifiScreen()
                is Screen.Capture -> CaptureScreen()
                is Screen.Settings -> SettingsScreen(vm, onDone = { screen = Screen.Home })
                is Screen.About -> AboutScreen(vm)
                is Screen.Help -> HelpScreen(vm, onOpen = { tool -> screen = Screen.Detail(tool) })
                is Screen.Network -> NetworkScreen(vm, onOpenWith = openWith)
                is Screen.History -> HistoryScreen(vm, onOpenEntry = { screen = Screen.HistoryView(it) })
                is Screen.HistoryView -> HistoryEntryScreen(
                    vm, s.entry,
                    onReRun = { id, prefill -> openWith(id, prefill) },
                    onDeleted = { screen = Screen.History },
                )
            }
        }
    }
}

@Composable
private fun BrandTitle(onClick: () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Image(
            painter = painterResource(R.drawable.ic_brand_mark),
            contentDescription = null,
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.width(8.dp))
        val primary = MaterialTheme.colorScheme.primary
        val onSurface = MaterialTheme.colorScheme.onSurface
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = primary, fontWeight = FontWeight.Bold)) { append("Hi3") }
                withStyle(SpanStyle(color = onSurface, fontWeight = FontWeight.Light)) { append("-") }
                withStyle(SpanStyle(color = onSurface, fontWeight = FontWeight.SemiBold)) { append("NetTools") }
            },
            fontSize = 19.sp,
            letterSpacing = 0.3.sp,
        )
    }
}
