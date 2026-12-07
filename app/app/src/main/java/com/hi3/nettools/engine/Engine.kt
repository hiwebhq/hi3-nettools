package com.hi3.nettools.engine

import android.content.Context
import com.hi3.nettools.model.StreamEvent
import com.hi3.nettools.model.Tool
import com.hi3.nettools.net.Api
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/**
 * A source of tools + a way to run them, streaming [StreamEvent]s. Two
 * implementations back the two modes the user picks in Settings:
 *
 *  - [RemoteEngine]  — the Python engine over HTTP/WebSocket (all 19 modules).
 *  - [LocalEngine]   — native on-device tools, no server, works fully offline.
 *
 * The UI is identical in both: it asks for [tools] and collects [run].
 */
interface Engine {
    /** Returns (version label, tools). */
    suspend fun tools(): Pair<String, List<Tool>>

    /** Capability/engine presence map for the status bar. */
    suspend fun engines(): Map<String, Boolean>

    /** Run a tool, emitting events until done. Cancel by cancelling collection. */
    fun run(tool: Tool, params: Map<String, String>): Flow<StreamEvent>

    /** Short human description shown in the status bar. */
    fun describe(): String
}

/** Network-engine mode: talks to `nettools serve` over its API. */
class RemoteEngine(private val baseUrl: String) : Engine {
    private val api = Api(baseUrl)

    override suspend fun tools(): Pair<String, List<Tool>> =
        api.tools().let { it.version to it.tools }

    override suspend fun engines(): Map<String, Boolean> = api.engines()

    override fun run(tool: Tool, params: Map<String, String>): Flow<StreamEvent> = callbackFlow {
        val id = withContext(Dispatchers.IO) { api.startJob(tool.id, params) }
        val socket = api.streamJob(
            id,
            onEvent = { trySend(it) },
            onClosed = { close() },
            onError = { trySend(StreamEvent("error", it)); close() },
        )
        awaitClose {
            api.cancelJob(id)
            socket.cancel()
        }
    }

    override fun describe() = baseUrl
}

/** Standalone mode: native tools running on the device itself. */
class LocalEngine(context: Context) : Engine {
    private val native = NativeEngine(context.applicationContext)

    override suspend fun tools(): Pair<String, List<Tool>> = NativeEngine.VERSION to native.specs()

    override suspend fun engines(): Map<String, Boolean> = native.capabilities()

    override fun run(tool: Tool, params: Map<String, String>): Flow<StreamEvent> =
        native.run(tool.id, params)

    override fun describe() = "on-device (standalone)"
}
