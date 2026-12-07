package com.hi3.nettools.net

import com.hi3.nettools.model.StreamEvent
import com.hi3.nettools.model.Tool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Thin client over the nettools engine's HTTP + WebSocket API (see docs/API.md).
 * All REST calls are blocking and meant to be invoked from a background
 * dispatcher; [streamJob] is callback-based over a WebSocket.
 */
class Api(private val baseUrl: String) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)   // 0 = no timeout: jobs stream for a while
        .build()

    private val json = "application/json".toMediaType()

    data class ToolsResponse(val version: String, val tools: List<Tool>)

    /** GET /api/tools */
    fun tools(): ToolsResponse {
        http.newCall(Request.Builder().url("$baseUrl/api/tools").build()).execute().use { r ->
            val body = r.require()
            val o = JSONObject(body)
            val arr = o.getJSONArray("tools")
            val tools = (0 until arr.length()).map { Tool.from(arr.getJSONObject(it)) }
            return ToolsResponse(o.optString("version", "?"), tools)
        }
    }

    /** GET /api/engines -> map of engine id to installed? */
    fun engines(): Map<String, Boolean> {
        http.newCall(Request.Builder().url("$baseUrl/api/engines").build()).execute().use { r ->
            val o = JSONObject(r.require())
            return o.keys().asSequence().associateWith { o.getBoolean(it) }
        }
    }

    /** POST /api/jobs {tool, params} -> job id */
    fun startJob(toolId: String, params: Map<String, String>): String {
        val payload = JSONObject()
            .put("tool", toolId)
            .put("params", JSONObject(params as Map<*, *>))
            .toString()
        val req = Request.Builder().url("$baseUrl/api/jobs")
            .post(payload.toRequestBody(json)).build()
        http.newCall(req).execute().use { r ->
            val o = JSONObject(r.require())
            if (o.has("error")) error(o.getString("error"))
            return o.getString("job_id")
        }
    }

    /** POST /api/jobs/{id}/cancel */
    fun cancelJob(jobId: String) {
        val req = Request.Builder().url("$baseUrl/api/jobs/$jobId/cancel")
            .post(ByteArray(0).toRequestBody(null)).build()
        runCatching { http.newCall(req).execute().close() }
    }

    /** Open WS /ws/jobs/{id}. Returns the socket so the caller can cancel/close. */
    fun streamJob(
        jobId: String,
        onEvent: (StreamEvent) -> Unit,
        onClosed: () -> Unit,
        onError: (String) -> Unit,
    ): WebSocket {
        val wsUrl = baseUrl.replaceFirst("http", "ws") + "/ws/jobs/$jobId"
        val req = Request.Builder().url(wsUrl).build()
        return http.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val ev = StreamEvent.from(JSONObject(text))
                onEvent(ev)
                if (ev.type == "status" && (ev.text == "closed")) onClosed()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = onClosed()
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                onError(t.message ?: "stream error")
            }
        })
    }

    private fun Response.require(): String {
        val body = body?.string().orEmpty()
        if (!isSuccessful && body.isEmpty()) error("HTTP $code")
        return body
    }
}
