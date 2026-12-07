package com.hi3.nettools.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hi3.nettools.data.Prefs
import com.hi3.nettools.model.StreamEvent
import com.hi3.nettools.model.Tool
import com.hi3.nettools.net.Api
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.WebSocket

/** Holds all UI state and bridges Compose to the engine [Api]. */
class NettoolsViewModel(private val prefs: Prefs) : ViewModel() {

    sealed interface Load {
        data object Loading : Load
        data object Ready : Load
        data class Error(val message: String) : Load
    }

    var themeMode by mutableStateOf(prefs.theme); private set
    var baseUrl by mutableStateOf(prefs.baseUrl); private set
    var load by mutableStateOf<Load>(Load.Loading); private set
    var version by mutableStateOf(""); private set
    var tools by mutableStateOf<List<Tool>>(emptyList()); private set
    var engines by mutableStateOf<Map<String, Boolean>>(emptyMap()); private set

    val console = mutableStateListOf<StreamEvent>()
    var running by mutableStateOf(false); private set
    var jobState by mutableStateOf(""); private set

    private var api = Api(baseUrl)
    private var socket: WebSocket? = null
    private var jobId: String? = null

    init { refresh() }

    fun setTheme(mode: Int) { themeMode = mode; prefs.theme = mode }

    fun updateBaseUrl(url: String) {
        baseUrl = url.trim().trimEnd('/')
        prefs.baseUrl = baseUrl
        api = Api(baseUrl)
        refresh()
    }

    fun refresh() {
        load = Load.Loading
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val t = api.tools()
                    val e = api.engines()
                    Triple(t.version, t.tools, e)
                }
            }.onSuccess { (v, t, e) ->
                version = v; tools = t; engines = e; load = Load.Ready
            }.onFailure {
                load = Load.Error(it.message ?: "could not reach engine at $baseUrl")
            }
        }
    }

    fun toolsByCategory(): Map<String, List<Tool>> =
        tools.groupBy { it.category }

    fun run(tool: Tool, params: Map<String, String>) {
        if (running) return
        console.clear()
        running = true
        jobState = "starting…"
        viewModelScope.launch {
            val id = runCatching {
                withContext(Dispatchers.IO) { api.startJob(tool.id, params) }
            }.getOrElse {
                console.add(StreamEvent("error", it.message ?: "failed to start"))
                running = false; jobState = "error"
                return@launch
            }
            jobId = id
            jobState = "running"
            socket = api.streamJob(
                id,
                onEvent = { ev -> viewModelScope.launch { console.add(ev); if (ev.type == "error") jobState = "error" } },
                onClosed = { viewModelScope.launch { finish() } },
                onError = { msg -> viewModelScope.launch { console.add(StreamEvent("error", msg)); finish() } },
            )
        }
    }

    fun cancel() {
        val id = jobId ?: return
        viewModelScope.launch { withContext(Dispatchers.IO) { api.cancelJob(id) } }
        jobState = "stopping…"
    }

    private fun finish() {
        running = false
        socket = null
        if (jobState == "running") jobState = "done"
    }

    override fun onCleared() {
        socket?.cancel()
        super.onCleared()
    }
}
