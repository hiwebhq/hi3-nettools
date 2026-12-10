package com.hi3.nettools.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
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
import com.hi3.nettools.ui.screens.PrivacyScreen
import com.hi3.nettools.ui.screens.SettingsScreen
import com.hi3.nettools.ui.screens.SpeedTestScreen
import com.hi3.nettools.ui.screens.TerminalScreen
import com.hi3.nettools.ui.screens.SerialScreen
import com.hi3.nettools.ui.screens.ToolDetailScreen
import com.hi3.nettools.ui.screens.ToolListScreen
import com.hi3.nettools.ui.screens.WifiScreen

private sealed interface Screen {
    data object Home : Screen
    data class Detail(val tool: Tool, val prefill: Map<String, String> = emptyMap()) : Screen
    data class Terminal(val host: String? = null) : Screen
    data object Serial : Screen
    data class Speed(val tool: Tool) : Screen
    data object Wifi : Screen
    data object Capture : Screen
    data object Settings : Screen
    data object About : Screen
    data object Privacy : Screen
    data object Help : Screen
    data object Network : Screen
    data object History : Screen
    data class HistoryView(val entry: HistoryEntry) : Screen
}

// The four top-level destinations reachable from the bottom navigation bar.
// Everything else is a drill-down that hides the bar and shows a back arrow.
private fun Screen.isTopLevel(): Boolean =
    this is Screen.Home || this is Screen.Network ||
        this is Screen.History || this is Screen.Settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NettoolsApp(vm: NettoolsViewModel) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var searchOpen by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    // The host Activity, so the power item can fully close the app and drop it from recents.
    val activity = LocalContext.current as? android.app.Activity

    // Open a tool, routing the few tools that have a purpose-built screen (SSH is
    // interactive, speed test shows gauges, wifi/capture have their own views) and
    // sending the rest to the standard param-form + console detail screen. Shared by
    // the home grid, the global search, and cross-tool handoff so routing lives in one place.
    val open: (Tool, Map<String, String>) -> Unit = { tool, prefill ->
        vm.noteOpened(tool.id)
        screen = when {
            tool.id == "serial" -> Screen.Serial
            tool.category == "shell" -> Screen.Terminal(prefill["host"])
            tool.id == "speedtest" -> Screen.Speed(tool)
            tool.id == "wifi" -> Screen.Wifi
            tool.id == "capture" && vm.standalone -> Screen.Capture
            else -> Screen.Detail(tool, prefill)
        }
    }

    // Cross-tool handoff: open another tool by id with a value (usually an IP) prefilled.
    val openWith: (String, Map<String, String>) -> Unit = openWith@{ toolId, prefill ->
        val t = vm.tools.find { it.id == toolId } ?: return@openWith
        open(t, prefill)
    }

    // On any screen but Home the system Back button steps back toward Home rather than
    // leaving the app. On Home it stays disabled so Back exits as usual.
    BackHandler(enabled = screen !is Screen.Home) {
        screen = if (screen is Screen.HistoryView) Screen.History else Screen.Home
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
                navigationIcon = {
                    if (!screen.isTopLevel()) {
                        IconButton(onClick = {
                            screen = if (screen is Screen.HistoryView) Screen.History else Screen.Home
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                title = { BrandTitle(onClick = { screen = Screen.About }) },
                actions = {
                    // Search jumps to any tool from any top-level screen. Help and Reload
                    // stay on Home only. Network/History/Settings now live in the bottom bar.
                    if (screen.isTopLevel()) {
                        IconButton(onClick = { searchOpen = true }) {
                            Icon(Icons.Default.Search, contentDescription = "Search tools")
                        }
                    }
                    if (screen is Screen.Home) {
                        IconButton(onClick = { screen = Screen.Help }) {
                            Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = "Help")
                        }
                        IconButton(onClick = { vm.refresh() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Reload")
                        }
                    }
                    // Overflow menu: a single hub for the secondary destinations, reachable
                    // from every top-level screen, plus a power item that fully exits the app.
                    if (screen.isTopLevel()) {
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "More")
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Settings") },
                                    leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                    onClick = { menuOpen = false; screen = Screen.Settings },
                                )
                                DropdownMenuItem(
                                    text = { Text("Help") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null) },
                                    onClick = { menuOpen = false; screen = Screen.Help },
                                )
                                DropdownMenuItem(
                                    text = { Text("About") },
                                    leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                                    onClick = { menuOpen = false; screen = Screen.About },
                                )
                                DropdownMenuItem(
                                    text = { Text("Privacy policy") },
                                    leadingIcon = { Icon(Icons.Default.PrivacyTip, contentDescription = null) },
                                    onClick = { menuOpen = false; screen = Screen.Privacy },
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Power off", color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.PowerSettingsNew, contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        // Close every activity, drop the task from recents, then
                                        // end the process so nothing lingers in the background.
                                        activity?.finishAndRemoveTask()
                                        kotlin.system.exitProcess(0)
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (screen.isTopLevel()) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NavigationBarItem(
                        selected = screen is Screen.Home,
                        onClick = { screen = Screen.Home },
                        icon = { Icon(Icons.Default.Apps, contentDescription = null) },
                        label = { Text("Tools") },
                    )
                    NavigationBarItem(
                        selected = screen is Screen.Network,
                        onClick = { screen = Screen.Network },
                        icon = { Icon(Icons.Default.Hub, contentDescription = null) },
                        label = { Text("Network") },
                    )
                    NavigationBarItem(
                        selected = screen is Screen.History,
                        onClick = { screen = Screen.History },
                        icon = { Icon(Icons.Default.History, contentDescription = null) },
                        label = { Text("History") },
                    )
                    NavigationBarItem(
                        selected = screen is Screen.Settings,
                        onClick = { screen = Screen.Settings },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text("Settings") },
                    )
                }
            }
        },
    ) { padding ->
        // consumeWindowInsets lets inner screens use imePadding/navigationBarsPadding
        // (the SSH terminal) without double-counting what the Scaffold already applied.
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when (val s = screen) {
                is Screen.Home -> ToolListScreen(vm, onOpen = { tool -> open(tool, emptyMap()) }, onOpenWith = openWith)
                is Screen.Detail -> ToolDetailScreen(vm, s.tool, s.prefill, openWith)
                is Screen.Terminal -> TerminalScreen(s.host)
                is Screen.Serial -> SerialScreen()
                is Screen.Speed -> SpeedTestScreen(vm, s.tool)
                is Screen.Wifi -> WifiScreen()
                is Screen.Capture -> CaptureScreen()
                is Screen.Settings -> SettingsScreen(vm, onDone = { screen = Screen.Home })
                is Screen.About -> AboutScreen(vm)
                is Screen.Privacy -> PrivacyScreen()
                is Screen.Help -> HelpScreen(vm, onOpen = { tool -> screen = Screen.Detail(tool) })
                is Screen.Network -> NetworkScreen(vm, onOpenWith = openWith)
                is Screen.History -> HistoryScreen(vm, onOpenEntry = { screen = Screen.HistoryView(it) })
                is Screen.HistoryView -> HistoryEntryScreen(
                    vm, s.entry,
                    onReRun = { id, prefill -> openWith(id, prefill) },
                    onDeleted = { screen = Screen.History },
                )
            }

            if (searchOpen) {
                ToolSearchOverlay(
                    vm = vm,
                    onPick = { tool ->
                        searchOpen = false
                        open(tool, emptyMap())
                    },
                    onClose = { searchOpen = false },
                )
            }
        }
    }
}

/**
 * A full-screen jump-to-tool search opened from the top bar on any top-level screen.
 * Filters every visible tool by name, id, summary, or category and opens the pick.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolSearchOverlay(
    vm: NettoolsViewModel,
    onPick: (Tool) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(enabled = true) { onClose() }

    val q = query.trim().lowercase()
    val matches = remember(q) {
        val all = vm.visibleTools()
        if (q.isEmpty()) all
        else all.filter {
            it.name.lowercase().contains(q) || it.id.lowercase().contains(q) ||
                it.summary.lowercase().contains(q) || it.category.lowercase().contains(q)
        }
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Search, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 6.dp, end = 4.dp),
                )
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search tools") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                )
                IconButton(onClick = { focusManager.clearFocus(); onClose() }) {
                    Icon(Icons.Default.Close, contentDescription = "Close search")
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

            if (matches.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "No tools match \"$query\"",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(matches, key = { it.id }) { tool ->
                        Column(
                            Modifier.fillMaxWidth()
                                .clickable { focusManager.clearFocus(); onPick(tool) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    tool.name,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (!tool.available) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "needs engine",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (tool.summary.isNotBlank()) {
                                Text(
                                    tool.summary,
                                    fontSize = 12.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                    }
                }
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
