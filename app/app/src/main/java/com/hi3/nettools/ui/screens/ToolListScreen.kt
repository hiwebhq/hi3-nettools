package com.hi3.nettools.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Construction
import androidx.compose.material.icons.filled.DeviceHub
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Http
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Https
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Scanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.model.Tool
import com.hi3.nettools.net.NetworkContext
import com.hi3.nettools.ui.NettoolsViewModel
import com.hi3.nettools.ui.theme.Risk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

// Home-grid groups, in display order. These are a presentation choice, keyed by
// tool id in displayGroup(), and deliberately independent of the engine's own
// category field (which still drives routing and the safety gate). Both engines
// stay untouched, so network mode groups identically.
val CATEGORY_ORDER = listOf(
    "lan" to "My Network",
    "domains" to "DNS & Domains",
    "web" to "Web & Services",
    "internet" to "Internet",
    "utility" to "Utilities",
    "analysis" to "AI",
    "shell" to "Shell",
    "packet" to "Packet",
    "capture" to "Capture",
    "mitm" to "MITM",
    "exploit" to "Exploit",
    "system" to "System",
)

/** Groups folded under the "Advanced" divider on the home grid. */
private val ADVANCED_CATEGORIES = setOf("packet", "capture", "mitm", "exploit")

/** Which home-grid group a tool belongs to (presentation only, by id). Advanced
 *  and engine-only tools fall through to their engine category. */
fun displayGroup(tool: Tool): String = when (tool.id) {
    "netinfo", "ping", "discover", "portscan", "traceroute",
    "inventory", "services", "netwatch", "wifi",
    "snmp", "latencywatch" -> "lan"
    "dns", "whois", "email", "asn", "ripe" -> "domains"
    "http", "tls", "fingerprint", "vulnscan" -> "web"
    "speedtest", "inetcheck", "outages", "iperf" -> "internet"
    "wol", "subnet", "dhcp", "reach" -> "utility"
    "assess" -> "analysis"
    "ssh", "serial" -> "shell"
    else -> tool.category
}

/** Short tile label for ids whose engine name wraps awkwardly in the grid. */
fun tileLabel(tool: Tool): String = when (tool.id) {
    "vulnscan" -> "Vuln Scan"
    "ripe" -> "Looking Glass"
    "asn" -> "ASN Lookup"
    "discover" -> "Discover"
    "inventory" -> "Inventory"
    "services" -> "Services"
    "fingerprint" -> "Banners"
    "bruteforce" -> "Cred Brute"
    "msf" -> "Metasploit"
    "outages" -> "Outages"
    "email" -> "Email Sec"
    "tls" -> "TLS Cert"
    "netwatch" -> "Net Watch"
    "inetcheck" -> "Net Check"
    "netinfo" -> "Net Info"
    "subnet" -> "Subnet Calc"
    "reach" -> "Reachability"
    "snmp" -> "SNMP"
    "iperf" -> "Throughput"
    "serial" -> "Serial"
    else -> tool.name
}

fun riskColor(danger: String): Color = when (danger) {
    "offensive" -> Risk.offensive
    "active" -> Risk.active
    else -> Risk.safe
}

/** One icon per tool, so the grid reads like a familiar app launcher. */
fun toolIcon(id: String): ImageVector = when (id) {
    "netinfo" -> Icons.Filled.Lan
    "ping" -> Icons.Filled.Sensors
    "traceroute" -> Icons.Filled.Route
    "dns" -> Icons.Filled.Dns
    "discover" -> Icons.Filled.Radar
    "portscan" -> Icons.Filled.Scanner
    "inventory" -> Icons.Filled.Inventory2
    "fingerprint" -> Icons.Filled.Fingerprint
    "vulnscan" -> Icons.Filled.BugReport
    "http" -> Icons.Filled.Http
    "tls" -> Icons.Filled.Https
    "whois" -> Icons.Filled.Badge
    "wol" -> Icons.Filled.PowerSettingsNew
    "subnet" -> Icons.Filled.Calculate
    "dhcp" -> Icons.Filled.SettingsEthernet
    "reach" -> Icons.Filled.Checklist
    "snmp" -> Icons.Filled.Router
    "iperf" -> Icons.Filled.SwapVert
    "assess" -> Icons.Filled.AutoAwesome
    "ssh" -> Icons.Filled.Terminal
    "serial" -> Icons.Filled.Cable
    "services" -> Icons.Filled.DeviceHub
    "speedtest" -> Icons.Filled.Speed
    "inetcheck" -> Icons.Filled.NetworkCheck
    "outages" -> Icons.Filled.CloudOff
    "netwatch" -> Icons.Filled.Visibility
    "latencywatch" -> Icons.Filled.Timeline
    "wifi" -> Icons.Filled.Wifi
    "forge" -> Icons.Filled.Construction
    "capture" -> Icons.Filled.Download
    "mitm" -> Icons.AutoMirrored.Filled.AltRoute
    "dnsspoof" -> Icons.Filled.Shuffle
    "creds" -> Icons.Filled.Password
    "msf" -> Icons.Filled.Whatshot
    "bruteforce" -> Icons.Filled.VpnKey
    "asn" -> Icons.Filled.Public
    "ripe" -> Icons.Filled.Hub
    "email" -> Icons.Filled.Email
    "settings", "version", "update" -> Icons.Filled.Settings
    else -> Icons.Filled.Terminal
}

@Composable
fun ToolListScreen(
    vm: NettoolsViewModel,
    onOpen: (Tool) -> Unit,
    onOpenWith: (String, Map<String, String>) -> Unit,
) {
    when (val s = vm.load) {
        is NettoolsViewModel.Load.Loading -> Centered { CircularProgressIndicator() }
        is NettoolsViewModel.Load.Error -> ConnectionError(s.message, vm.baseUrl) { vm.refresh() }
        is NettoolsViewModel.Load.Ready -> ToolGrid(vm, onOpen, onOpenWith)
    }
}

@Composable
private fun ToolGrid(
    vm: NettoolsViewModel,
    onOpen: (Tool) -> Unit,
    onOpenWith: (String, Map<String, String>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val visible = vm.visibleTools()
    val byGroup = visible.groupBy { displayGroup(it) }
    val badges = vm.tileBadges()
    val fullSpan: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan =
        { GridItemSpan(maxLineSpan) }

    val q = query.trim().lowercase()
    val searching = q.isNotEmpty()
    val matches = if (!searching) emptyList() else visible.filter {
        it.name.lowercase().contains(q) || it.id.lowercase().contains(q) ||
            it.summary.lowercase().contains(q)
    }

    // Favorites and recents, resolved to the currently-visible tools and de-duplicated.
    val byId = visible.associateBy { it.id }
    val favorites = vm.favoriteIds().mapNotNull { byId[it] }
    val recents = vm.recentIds().mapNotNull { byId[it] }.filter { it.id !in vm.favoriteIds() }.take(6)

    var advancedShown = false
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 28.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = fullSpan) { EngineBar(vm) }
        if (!vm.onboarded && !searching) item(span = fullSpan) { OnboardingCard(vm) }
        item(span = fullSpan) { SearchBar(query) { query = it } }

        if (searching) {
            item(span = fullSpan) { CategoryHeader("${matches.size} result" + if (matches.size == 1) "" else "s") }
            if (matches.isEmpty())
                item(span = fullSpan) {
                    Text("No tool matches “$query”.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                        modifier = Modifier.padding(start = 4.dp, top = 6.dp))
                }
            items(matches, key = { it.id }) { tool -> ToolTile(tool, vm, onOpen, badges[tool.id]) }
            return@LazyVerticalGrid
        }

        if (vm.aiEnabled) item(span = fullSpan) { AskBar(vm, onOpenWith) }

        if (favorites.isNotEmpty()) {
            item(span = fullSpan) { CategoryHeader("Favorites") }
            items(favorites, key = { "fav-${it.id}" }) { tool -> ToolTile(tool, vm, onOpen, badges[tool.id]) }
        }
        if (recents.isNotEmpty()) {
            item(span = fullSpan) { CategoryHeader("Recent") }
            items(recents, key = { "rec-${it.id}" }) { tool -> ToolTile(tool, vm, onOpen, badges[tool.id]) }
        }
        if (favorites.isEmpty())
            item(span = fullSpan) {
                Text("Tip: hold any tool to pin it here.",
                    color = MaterialTheme.colorScheme.outline, fontSize = 11.sp,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp))
            }

        CATEGORY_ORDER.forEach { (key, label) ->
            val tools = byGroup[key].orEmpty()
            if (tools.isNotEmpty()) {
                if (key in ADVANCED_CATEGORIES && !advancedShown) {
                    advancedShown = true
                    item(span = fullSpan) { AdvancedDivider() }
                }
                item(span = fullSpan) { CategoryHeader(label) }
                items(tools, key = { it.id }) { tool -> ToolTile(tool, vm, onOpen, badges[tool.id]) }
            }
        }
    }
}

@Composable
private fun SearchBar(query: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        placeholder = { Text("Search tools", fontSize = 13.sp) },
        singleLine = true,
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, Modifier.size(20.dp)) },
        trailingIcon = {
            if (query.isNotEmpty())
                IconButton(onClick = { onChange("") }) {
                    Icon(Icons.Filled.Close, contentDescription = "Clear", Modifier.size(18.dp))
                }
        },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

/** The natural-language command bar: type a request, Claude maps it to a tool
 *  and opens it prefilled. Needs the Anthropic key (Settings). */
@Composable
private fun AskBar(
    vm: NettoolsViewModel,
    onOpenWith: (String, Map<String, String>) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val submit = {
        if (text.isNotBlank()) {
            focus.clearFocus()
            vm.interpretCommand(text) { id, params -> onOpenWith(id, params) }
        }
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.AutoAwesome, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; if (vm.aiCommandStatus.isNotBlank()) vm.clearAiCommand() },
                    placeholder = { Text("Ask NetTools… e.g. scan my subnet for web servers", fontSize = 13.sp) },
                    singleLine = true,
                    enabled = !vm.aiCommandBusy,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                )
                if (vm.aiCommandBusy)
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                else
                    IconButton(onClick = submit) {
                        Icon(Icons.Filled.Send, contentDescription = "Ask",
                            tint = MaterialTheme.colorScheme.primary)
                    }
            }
            if (vm.aiCommandStatus.isNotBlank())
                Text(
                    vm.aiCommandStatus,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 28.dp, top = 2.dp, bottom = 2.dp),
                )
        }
    }
}

@Composable
private fun CategoryHeader(label: String) {
    Text(
        label.uppercase(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 11.sp, letterSpacing = 1.5.sp,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
    )
}

@Composable
private fun AdvancedDivider() {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("ADVANCED", color = MaterialTheme.colorScheme.outline,
            fontSize = 11.sp, letterSpacing = 2.sp)
        Spacer(Modifier.width(10.dp))
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolTile(tool: Tool, vm: NettoolsViewModel, onOpen: (Tool) -> Unit, badge: String? = null) {
    // One consistent accent for every tile icon (the theme's blue). Risk is conveyed
    // by the Advanced grouping and the detail-screen badge + safety gate, not by color.
    val tint = if (tool.available) MaterialTheme.colorScheme.primary
    else MaterialTheme.colorScheme.outline
    val context = LocalContext.current
    val pinned = vm.isFavorite(tool.id)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
            .copy(alpha = if (tool.available) 1f else 0.4f),
        modifier = Modifier.aspectRatio(1f).combinedClickable(
            onClick = { onOpen(tool) },
            onLongClick = {
                vm.toggleFavorite(tool.id)
                android.widget.Toast.makeText(
                    context,
                    if (pinned) "Unpinned ${tool.name}" else "Pinned ${tool.name}",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            },
        ),
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(toolIcon(tool.id), tool.name, tint = tint, modifier = Modifier.size(30.dp))
                Spacer(Modifier.height(8.dp))
                Text(
                    tileLabel(tool),
                    color = if (tool.available) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.outline,
                    fontSize = 12.sp, lineHeight = 14.sp,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (pinned) {
                Icon(Icons.Filled.Star, "pinned",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).size(13.dp))
            } else if (tool.needsRoot && tool.available) {
                Text("root", fontSize = 9.sp, color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
            }
            if (!tool.available) {
                Icon(Icons.Filled.CloudOff, "needs network engine",
                    tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(13.dp))
            }
            // Last-run count from history (e.g. "9 open", "2 high"), or "!" for a failure.
            if (badge != null && tool.available) {
                val isErr = badge == "!"
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = if (isErr) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp),
                ) {
                    Text(
                        badge,
                        color = if (isErr) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary,
                        fontSize = 9.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

/**
 * The first-run "start here" card on the home grid. Dismissed for good via its button.
 * Orients a new user: pick an engine mode, run Discover first, hold a tile to pin it.
 */
@Composable
private fun OnboardingCard(vm: NettoolsViewModel) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Welcome to Hi3-NetTools",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Your network engineer in your pocket. A few pointers to start:\n" +
                    "•  The bar above shows your mode. Standalone runs on this phone, no " +
                    "server needed; Network uses a remote engine. Switch it in Settings.\n" +
                    "•  New here? Start with Discover to map your subnet, then tap any host " +
                    "to scan or connect to it.\n" +
                    "•  Hold any tool to pin it to Favorites. Search up top, or the bottom bar " +
                    "for the live network map, run history and settings.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.5.sp, lineHeight = 18.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = { vm.dismissOnboarding() }) { Text("Got it") }
            }
        }
    }
}

@Composable
private fun EngineBar(vm: NettoolsViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val net = remember { NetworkContext.current(context) }
    // Public IP + ISP, looked up once the bar is expanded (ipinfo.io).
    var publicId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(expanded) {
        if (expanded && publicId == null) {
            publicId = withContext(Dispatchers.IO) { fetchPublicIdentity() } ?: "unavailable"
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(14.dp, 10.dp),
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
                    if (expanded) Icons.Filled.KeyboardArrowDown
                    else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "Hide details" else "Show details",
                    tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(18.dp),
                )
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                // Where am I on the network: local IP/subnet + public IP and ISP.
                net.localIp?.let {
                    Text("device IP: $it" + (net.subnet?.let { s -> "  ($s)" } ?: ""),
                        fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface)
                }
                net.gateway?.let {
                    Text("gateway: $it", fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("public: ${publicId ?: "looking up …"}",
                    fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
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

/** Public IP + ISP/ASN, from ipinfo.io. Returns "ip · org" or null on failure. */
private fun fetchPublicIdentity(): String? = runCatching {
    val c = (URL("https://ipinfo.io/json").openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"; connectTimeout = 6000; readTimeout = 6000
        setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; hi3-nettools)")
    }
    val json = c.inputStream.bufferedReader().use { org.json.JSONObject(it.readText()) }
    val ip = json.optString("ip", "")
    val org = json.optString("org", "")
    listOf(ip, org).filter { it.isNotBlank() }.joinToString("  ·  ").ifBlank { null }
}.getOrNull()
