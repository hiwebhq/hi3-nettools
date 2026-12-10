package com.hi3.nettools.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hi3.nettools.BuildConfig
import com.hi3.nettools.ai.AiClient
import com.hi3.nettools.data.Prefs
import com.hi3.nettools.engine.Engine
import com.hi3.nettools.engine.LocalEngine
import com.hi3.nettools.engine.RemoteEngine
import com.hi3.nettools.model.StreamEvent
import com.hi3.nettools.model.Tool
import com.hi3.nettools.update.UpdateInfo
import com.hi3.nettools.update.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Matches "<n> <noun>" in a run summary, for the home-grid count badges. */
private val BADGE_RE =
    Regex("""(\d+)\s+(open|high|hosts?|records?|devices?|risky|found|up|online)\b""",
        RegexOption.IGNORE_CASE)

/** Holds all UI state and bridges Compose to the active [Engine] (network or native). */
class NettoolsViewModel(
    private val prefs: Prefs,
    private val appContext: Context,
) : ViewModel() {

    sealed interface Load {
        data object Loading : Load
        data object Ready : Load
        data class Error(val message: String) : Load
    }

    var themeMode by mutableStateOf(prefs.theme); private set
    var baseUrl by mutableStateOf(prefs.baseUrl); private set
    var standalone by mutableStateOf(prefs.standalone); private set
    var assessApiKey by mutableStateOf(prefs.anthropicApiKey); private set
    var assessModel by mutableStateOf(prefs.assessModel); private set
    var aiEnabled by mutableStateOf(prefs.aiEnabled); private set
    var onboarded by mutableStateOf(prefs.onboarded); private set
    var load by mutableStateOf<Load>(Load.Loading); private set
    var version by mutableStateOf(""); private set
    var tools by mutableStateOf<List<Tool>>(emptyList()); private set
    var engines by mutableStateOf<Map<String, Boolean>>(emptyMap()); private set

    val console = mutableStateListOf<StreamEvent>()
    var running by mutableStateOf(false); private set
    var jobState by mutableStateOf(""); private set

    // Once the user ticks "don't ask again" on the offensive-tool safety gate,
    // suppress it for the rest of this app session (cleared when the app restarts).
    var offensiveAckAll by mutableStateOf(false); private set
    fun ackOffensiveForSession() { offensiveAckAll = true }

    // ---- saved parameter presets -----------------------------------------
    // Bumped on every change so Compose re-reads presetsFor().
    var presetsVersion by mutableStateOf(0); private set

    fun presetsFor(toolId: String): List<com.hi3.nettools.data.ParamPreset> {
        presetsVersion  // read so callers recompose on change
        return prefs.paramPresets.filter { it.tool == toolId }
    }

    fun savePreset(toolId: String, name: String, values: Map<String, String>) {
        val clean = name.trim().ifBlank { return }
        val kept = prefs.paramPresets.filterNot { it.tool == toolId && it.name == clean }
        prefs.paramPresets = kept + com.hi3.nettools.data.ParamPreset(toolId, clean, values)
        presetsVersion++
    }

    fun deletePreset(toolId: String, name: String) {
        prefs.paramPresets = prefs.paramPresets.filterNot { it.tool == toolId && it.name == name }
        presetsVersion++
    }

    // ---- AI command bar (natural-language -> tool + params) ---------------
    var aiCommandBusy by mutableStateOf(false); private set
    var aiCommandStatus by mutableStateOf(""); private set

    /** Map a natural-language request to one tool and its params via Claude,
     *  then hand the tool id + prefill to [onOpen] to navigate. Works in either
     *  engine mode (a plain HTTPS call). Needs the Anthropic key from Settings. */
    fun interpretCommand(query: String, onOpen: (String, Map<String, String>) -> Unit) {
        val q = query.trim()
        if (q.isBlank() || aiCommandBusy) return
        val key = prefs.anthropicApiKey
        if (key.isBlank()) { aiCommandStatus = "Set an Anthropic API key in Settings first."; return }
        aiCommandBusy = true; aiCommandStatus = "Thinking…"
        viewModelScope.launch {
            val catalog = toolCatalogText()
            val user = "Tools:\n$catalog\n\nUser request: \"$q\"\n\nReturn only the JSON object."
            val reply = runCatching {
                withContext(Dispatchers.IO) {
                    AiClient.message(key, assessModel.ifBlank { "claude-haiku-5-5" },
                        NL_SYSTEM, user, 400)
                }
            }.getOrElse { aiCommandBusy = false; aiCommandStatus = "Failed: ${it.message}"; return@launch }
            val obj = AiClient.firstJsonObject(reply.text)
            if (obj == null) { aiCommandBusy = false; aiCommandStatus = "Could not read a tool from the reply."; return@launch }
            val toolId = obj.optString("tool")
            val tool = tools.find { it.id == toolId }
            if (tool == null) { aiCommandBusy = false; aiCommandStatus = "No matching tool for that request."; return@launch }
            val params = HashMap<String, String>()
            obj.optJSONObject("params")?.let { p -> p.keys().forEach { k -> params[k] = p.optString(k) } }
            aiCommandBusy = false
            aiCommandStatus = obj.optString("note").ifBlank { "Opening ${tool.name}" }
            onOpen(toolId, params)
        }
    }

    fun clearAiCommand() { aiCommandStatus = "" }

    /** A compact catalog of the currently-available tools for the model to map onto. */
    private fun toolCatalogText(): String = tools.joinToString("\n") { t ->
        val ps = t.params.joinToString(", ") { p ->
            val extra = buildList {
                if (p.required) add("required")
                if (!p.default.isNullOrBlank()) add("default=${p.default}")
                if (p.choices.isNotEmpty()) add("one of ${p.choices.filter { it.isNotBlank() }.joinToString("|")}")
            }.joinToString("; ")
            if (extra.isBlank()) p.name else "${p.name} ($extra)"
        }
        "- ${t.id} (${t.name}): ${t.summary}${if (ps.isBlank()) "" else " | params: $ps"}"
    }

    // ---- finding explainer (explain a finished result in plain English) ----
    var explainBusy by mutableStateOf(false); private set
    var explainText by mutableStateOf<String?>(null)

    fun clearExplain() { explainText = null }

    /** Explain the current console output for [toolName] in plain English. */
    fun explainFindings(toolName: String) {
        if (explainBusy) return
        val key = prefs.anthropicApiKey
        if (key.isBlank()) { explainText = "Set an Anthropic API key in Settings to use Explain."; return }
        val findings = console.joinToString("\n") { it.text }.trim()
        if (findings.isBlank()) { explainText = "No output to explain yet. Run the tool first."; return }
        explainBusy = true; explainText = "Explaining…"
        viewModelScope.launch {
            val reply = runCatching {
                withContext(Dispatchers.IO) {
                    AiClient.message(key, assessModel.ifBlank { "claude-haiku-5-5" },
                        EXPLAIN_SYSTEM, "Tool: $toolName\n\nOutput:\n$findings", 500)
                }
            }.getOrElse { explainBusy = false; explainText = "Failed: ${it.message}"; return@launch }
            explainBusy = false
            explainText = reply.text.ifBlank { "No explanation returned." }
        }
    }

    private var engine: Engine = buildEngine()
    private var jobHandle: Job? = null
    private var refreshJob: Job? = null

    // ---- in-app over-the-air update --------------------------------------
    private val updater = Updater(appContext, UPDATE_MANIFEST_URL)
    val installedVersion: String = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    var updateStatus by mutableStateOf(""); private set
    var updateInfo by mutableStateOf<UpdateInfo?>(null); private set
    var updateProgress by mutableStateOf(-1); private set   // -1 idle, 0..100 downloading

    init { refresh() }

    fun checkForUpdate() {
        updateStatus = "Checking…"; updateInfo = null; updateProgress = -1
        viewModelScope.launch {
            runCatching { updater.check(BuildConfig.VERSION_CODE) }
                .onSuccess { info ->
                    if (info == null) updateStatus = "Up to date (v${BuildConfig.VERSION_NAME})"
                    else { updateInfo = info; updateStatus = "v${info.versionName} available" }
                }
                .onFailure { updateStatus = "Check failed: ${it.message}" }
        }
    }

    fun downloadAndInstall() {
        val info = updateInfo ?: return
        updateProgress = 0; updateStatus = "Downloading v${info.versionName}…"
        viewModelScope.launch {
            runCatching { updater.download(info) { p -> updateProgress = p } }
                .onSuccess { file ->
                    updateProgress = -1; updateStatus = "Opening installer…"
                    updater.install(file)
                }
                .onFailure { updateProgress = -1; updateStatus = "Download failed: ${it.message}" }
        }
    }

    private fun buildEngine(): Engine =
        if (standalone) LocalEngine(appContext) else RemoteEngine(baseUrl)

    fun modeLabel(): String = engine.describe()

    fun setTheme(mode: Int) { themeMode = mode; prefs.theme = mode }

    fun updateAssessKey(key: String) { assessApiKey = key.trim(); prefs.anthropicApiKey = assessApiKey }
    fun chooseAssessModel(model: String) { assessModel = model; prefs.assessModel = model }
    fun switchAi(on: Boolean) { aiEnabled = on; prefs.aiEnabled = on; if (!on) { aiCommandStatus = ""; explainText = null } }

    fun switchStandalone(on: Boolean) {
        if (on == standalone) return
        standalone = on; prefs.standalone = on
        engine = buildEngine()
        refresh()
    }

    fun updateBaseUrl(url: String) {
        baseUrl = url.trim().trimEnd('/')
        prefs.baseUrl = baseUrl
        if (!standalone) { engine = buildEngine(); refresh() }
    }

    fun refresh() {
        // Cancel any in-flight refresh so a stale engine's result (e.g. a slow
        // RemoteEngine failure after switching to standalone) can't overwrite the
        // newer one and leave the list showing the wrong mode.
        refreshJob?.cancel()
        val active = engine
        load = Load.Loading
        refreshJob = viewModelScope.launch {
            try {
                val (v, t, e) = withContext(Dispatchers.IO) {
                    val (ver, tools) = active.tools()
                    Triple(ver, tools, active.engines())
                }
                version = v; tools = t; engines = e; load = Load.Ready
            } catch (c: CancellationException) {
                throw c // superseded by a newer refresh; leave its state alone
            } catch (t: Throwable) {
                val hint = if (standalone) "native engine failed to initialise"
                else "could not reach engine at $baseUrl"
                load = Load.Error(t.message ?: hint)
            }
        }
    }

    /** Tools shown on the home grid: everything except AI Assess when AI is off. */
    fun visibleTools(): List<Tool> = tools.filter { aiEnabled || it.id != "assess" }

    // ---- favorites & recents (home-grid quick access) ---------------------
    // Bumped on change so the grid recomposes.
    var pinsVersion by mutableStateOf(0); private set

    fun favoriteIds(): List<String> { pinsVersion; return prefs.favorites }
    fun isFavorite(id: String): Boolean = prefs.favorites.contains(id)
    fun toggleFavorite(id: String) {
        val cur = prefs.favorites.toMutableList()
        if (!cur.remove(id)) cur.add(id)
        prefs.favorites = cur
        pinsVersion++
    }

    fun recentIds(): List<String> { pinsVersion; return prefs.recents }
    /** Record a tool as just-opened (most recent first, de-duplicated). */
    fun noteOpened(id: String) {
        if (id == "settings" || id == "version" || id == "update") return
        prefs.recents = listOf(id) + prefs.recents.filterNot { it == id }
        pinsVersion++
    }

    // ---- run history ------------------------------------------------------
    var historyVersion by mutableStateOf(0); private set
    private var lastRunTool: Tool? = null
    private var lastRunParams: Map<String, String> = emptyMap()

    fun history(): List<com.hi3.nettools.data.HistoryEntry> { historyVersion; return prefs.history }

    fun dismissOnboarding() { onboarded = true; prefs.onboarded = true }

    /**
     * A short count badge per tool id for the home grid, derived from each tool's most
     * recent run: the first "<n> <noun>" in its summary (open ports, high findings, hosts,
     * records, devices up, …), or "!" for a failed run. Tools with no countable last result
     * get no badge. Reactive via historyVersion.
     */
    fun tileBadges(): Map<String, String> {
        historyVersion
        val out = HashMap<String, String>()
        for (e in prefs.history) {
            if (out.containsKey(e.tool)) continue   // history is newest-first; keep the latest
            val badge = when {
                e.status == "error" -> "!"
                else -> BADGE_RE.find(e.summary)?.let { m ->
                    val n = m.groupValues[1]
                    val noun = when (m.groupValues[2].lowercase().trimEnd('s')) {
                        "open" -> "open"; "high" -> "high"; "host" -> "hosts"
                        "record" -> "rec"; "device" -> "dev"; "risky" -> "risky"
                        "found" -> "found"; "up" -> "up"; "online" -> "up"
                        else -> m.groupValues[2].lowercase()
                    }
                    "$n $noun"
                }
            }
            if (badge != null) out[e.tool] = badge
        }
        return out
    }

    // ---- network map ------------------------------------------------------
    var networkVersion by mutableStateOf(0); private set
    fun networkHosts(): List<com.hi3.nettools.data.NetworkHost> { networkVersion; return prefs.networkHosts }
    fun clearNetwork() { prefs.networkHosts = emptyList(); networkVersion++ }
    fun forgetHost(ip: String) {
        prefs.networkHosts = prefs.networkHosts.filterNot { it.ip == ip }; networkVersion++
    }

    /** Fold the just-finished run into the accumulating per-host network map. */
    private fun ingestNetwork() {
        val tool = lastRunTool ?: return
        val lines = console.filter { it.type == "line" }.map { it.text }
        if (lines.isEmpty()) return
        val before = prefs.networkHosts
        // Snapshot before ingest, which merges in place: comparing the lists would
        // see the same mutated objects as equal and skip the save.
        val beforeJson = com.hi3.nettools.data.NetworkHost.listToJson(before)
        val after = com.hi3.nettools.data.NetworkMap.ingest(before, tool.id, lastRunParams, lines)
        if (com.hi3.nettools.data.NetworkHost.listToJson(after) != beforeJson) {
            prefs.networkHosts = after; networkVersion++
        }
    }
    fun deleteHistory(id: String) {
        prefs.history = prefs.history.filterNot { it.id == id }; historyVersion++
    }
    fun clearHistory() { prefs.history = emptyList(); historyVersion++ }

    /** Snapshot the just-finished run into history (most recent first). */
    private fun saveHistory() {
        val tool = lastRunTool ?: return
        if (console.isEmpty()) return
        val lines = console.take(com.hi3.nettools.data.HistoryEntry.MAX_LINES).map {
            com.hi3.nettools.data.HistoryEntry.Line(
                it.type, it.text.take(com.hi3.nettools.data.HistoryEntry.MAX_LINE_LEN))
        }
        val summary = console.firstOrNull { it.type == "result" }?.text
            ?: console.lastOrNull { it.type == "status" }?.text
            ?: "${console.size} lines"
        // Keep the structured result envelope so the reopened run renders its
        // tables and tiles, not just the text console. Dropped if oversized.
        val viewJson = console.lastOrNull { it.type == "result" && it.data?.optJSONObject("view") != null }
            ?.data?.optJSONObject("view")?.toString()
            ?.takeIf { it.length <= com.hi3.nettools.data.HistoryEntry.MAX_VIEW_LEN }
        val entry = com.hi3.nettools.data.HistoryEntry(
            id = System.currentTimeMillis().toString(),
            tool = tool.id, toolName = tool.name, params = lastRunParams,
            summary = summary, mode = if (standalone) "standalone" else "network",
            status = if (jobState == "error") "error" else "done",
            time = System.currentTimeMillis(), lines = lines, viewJson = viewJson,
        )
        prefs.history = listOf(entry) + prefs.history
        historyVersion++
    }

    fun run(tool: Tool, params: Map<String, String>) {
        if (running) return
        console.clear()
        lastRunTool = tool; lastRunParams = params
        running = true
        jobState = "running"
        jobHandle = viewModelScope.launch {
            engine.run(tool, params)
                .catch { e -> console.add(StreamEvent("error", e.message ?: "run failed")); jobState = "error" }
                .collect { ev ->
                    console.add(ev)
                    if (ev.type == "error") jobState = "error"
                    if (ev.type == "status" && (ev.text == "done" || ev.text == "closed")) jobState = "done"
                }
            finish()
        }
    }

    /** Clear the shared output when opening a tool, so one tool's result never
     *  lingers on another's screen. Skipped while a job is in flight. */
    fun resetOutput() {
        if (running) return
        console.clear()
        jobState = ""
    }

    fun cancel() {
        jobState = "stopping…"
        jobHandle?.cancel()
    }

    private fun finish() {
        running = false
        if (jobState == "running") jobState = "done"
        saveHistory()
        ingestNetwork()
    }

    override fun onCleared() {
        jobHandle?.cancel()
        super.onCleared()
    }

    companion object {
        // The repo's update manifest. Points at raw GitHub so no server is needed.
        const val UPDATE_MANIFEST_URL =
            "https://raw.githubusercontent.com/hiwebhq/hi3-nettools/main/dist/version.json"

        private const val NL_SYSTEM =
            "You map a user's natural-language networking request to exactly one tool " +
            "from the provided catalog, with its parameters. Reply with ONLY a JSON " +
            "object and nothing else: {\"tool\":\"<id>\",\"params\":{<name>:<value>,...}," +
            "\"note\":\"<short confirmation>\"}. Use only tool ids and parameter names " +
            "from the catalog, and only allowed choice values. Fill the parameters you " +
            "are confident about and omit the rest so the user can complete them. If no " +
            "tool fits, use the closest discovery tool. No prose, no code fences."

        private const val EXPLAIN_SYSTEM =
            "You explain network scan output to a security tester in plain English. " +
            "Walk the notable findings (open ports, services, certificate issues, hosts, " +
            "vulnerabilities) and give each one short line: what it is, then the risk or " +
            "the immediate next step. Be concrete and brief, one bullet per finding, " +
            "starting each with '- '. No preamble, no summary paragraph, no filler."
    }
}
