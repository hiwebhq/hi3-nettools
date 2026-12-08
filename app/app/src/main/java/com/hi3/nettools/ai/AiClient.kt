package com.hi3.nettools.ai

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** The text and token usage of one Anthropic reply. */
data class AiReply(val text: String, val usage: String)

/**
 * A tiny client for the Anthropic Messages API, shared by the UI-level AI
 * features (natural-language command, finding explainer). It makes a plain
 * HTTPS call, so it works in both standalone and network-engine mode. The key
 * stays on the device; only the prompt text is sent to api.anthropic.com.
 */
object AiClient {
    private const val URL_MESSAGES = "https://api.anthropic.com/v1/messages"
    private const val VERSION = "2026-10-21"

    /** Blocking POST to the Messages API. Call off the main thread. */
    fun message(key: String, model: String, system: String, user: String, maxTokens: Int): AiReply {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("system", system)
            .put("messages", JSONArray().put(
                JSONObject().put("role", "user").put("content", user)))
            .toString()
        val conn = (URL(URL_MESSAGES).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 120000
            doOutput = true
            setRequestProperty("x-api-key", key)
            setRequestProperty("anthropic-version", VERSION)
            setRequestProperty("content-type", "application/json")
        }
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        if (code != 200) {
            val detail = runCatching { conn.errorStream?.readBytes()?.toString(Charsets.UTF_8) }
                .getOrNull()?.take(500) ?: ""
            conn.disconnect()
            throw IllegalStateException("API error $code: $detail")
        }
        val json = JSONObject(conn.inputStream.readBytes().toString(Charsets.UTF_8))
        conn.disconnect()
        val content = json.optJSONArray("content")
        val sb = StringBuilder()
        if (content != null) for (i in 0 until content.length()) {
            val b = content.getJSONObject(i)
            if (b.optString("type") == "text") sb.append(b.optString("text"))
        }
        val u = json.optJSONObject("usage")
        val usage = if (u != null)
            "${u.optInt("input_tokens")} in / ${u.optInt("output_tokens")} out" else "?"
        return AiReply(sb.toString().trim(), usage)
    }

    /** Pull the first balanced JSON object out of a reply (tolerates code fences
     *  or surrounding prose from the model). Returns null if none parses. */
    fun firstJsonObject(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(text.substring(start, end + 1)) }.getOrNull()
    }
}
