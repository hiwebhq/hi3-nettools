package com.hi3.nettools.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hi3.nettools.data.Prefs
import com.hi3.nettools.engine.Engine
import com.hi3.nettools.engine.LocalEngine
import com.hi3.nettools.engine.RemoteEngine
import com.hi3.nettools.model.StreamEvent
import com.hi3.nettools.model.Tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    var load by mutableStateOf<Load>(Load.Loading); private set
    var version by mutableStateOf(""); private set
    var tools by mutableStateOf<List<Tool>>(emptyList()); private set
    var engines by mutableStateOf<Map<String, Boolean>>(emptyMap()); private set

    val console = mutableStateListOf<StreamEvent>()
    var running by mutableStateOf(false); private set
    var jobState by mutableStateOf(""); private set

    private var engine: Engine = buildEngine()
    private var jobHandle: Job? = null

    init { refresh() }

    private fun buildEngine(): Engine =
        if (standalone) LocalEngine(appContext) else RemoteEngine(baseUrl)

    fun modeLabel(): String = engine.describe()

    fun setTheme(mode: Int) { themeMode = mode; prefs.theme = mode }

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
        load = Load.Loading
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (v, t) = engine.tools()
                    Triple(v, t, engine.engines())
                }
            }.onSuccess { (v, t, e) ->
                version = v; tools = t; engines = e; load = Load.Ready
            }.onFailure {
                val hint = if (standalone) "native engine failed to initialise"
                else "could not reach engine at $baseUrl"
                load = Load.Error(it.message ?: hint)
            }
        }
    }

    fun toolsByCategory(): Map<String, List<Tool>> = tools.groupBy { it.category }

    fun run(tool: Tool, params: Map<String, String>) {
        if (running) return
        console.clear()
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

    fun cancel() {
        jobState = "stopping…"
        jobHandle?.cancel()
    }

    private fun finish() {
        running = false
        if (jobState == "running") jobState = "done"
    }

    override fun onCleared() {
        jobHandle?.cancel()
        super.onCleared()
    }
}
