package com.hi3.nettools.data

import org.json.JSONArray
import org.json.JSONObject

/** One finished tool run, kept so the user can reopen, re-run, or export it later.
 *  Output is stored as plain console lines (type + text). [viewJson] holds the
 *  run's structured result envelope (the same `view` the live screen renders) when
 *  one was produced and it fits the size cap, so reopened runs show their tables
 *  and stat tiles, not just text. */
data class HistoryEntry(
    val id: String,
    val tool: String,
    val toolName: String,
    val params: Map<String, String>,
    val summary: String,
    val mode: String,
    val status: String,
    val time: Long,
    val lines: List<Line>,
    val viewJson: String? = null,
) {
    data class Line(val type: String, val text: String)

    companion object {
        const val MAX_ENTRIES = 100
        const val MAX_LINES = 400
        const val MAX_LINE_LEN = 500
        const val MAX_VIEW_LEN = 24000

        fun listToJson(list: List<HistoryEntry>): String {
            val arr = JSONArray()
            for (e in list) {
                val po = JSONObject()
                for ((k, v) in e.params) po.put(k, v)
                val la = JSONArray()
                for (l in e.lines) la.put(JSONObject().put("t", l.type).put("x", l.text))
                val o = JSONObject()
                    .put("id", e.id).put("tool", e.tool).put("toolName", e.toolName)
                    .put("params", po).put("summary", e.summary).put("mode", e.mode)
                    .put("status", e.status).put("time", e.time).put("lines", la)
                if (e.viewJson != null) o.put("view", e.viewJson)
                arr.put(o)
            }
            return arr.toString()
        }

        fun listFromJson(s: String): List<HistoryEntry> {
            if (s.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(s)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    val po = o.optJSONObject("params") ?: JSONObject()
                    val params = po.keys().asSequence().associateWith { po.getString(it) }
                    val la = o.optJSONArray("lines") ?: JSONArray()
                    val lines = (0 until la.length()).map { j ->
                        val lo = la.getJSONObject(j)
                        Line(lo.optString("t", ""), lo.optString("x", ""))
                    }
                    HistoryEntry(
                        id = o.getString("id"),
                        tool = o.getString("tool"),
                        toolName = o.optString("toolName", o.getString("tool")),
                        params = params,
                        summary = o.optString("summary", ""),
                        mode = o.optString("mode", ""),
                        status = o.optString("status", ""),
                        time = o.optLong("time", 0L),
                        lines = lines,
                        viewJson = if (o.isNull("view")) null else o.optString("view", null),
                    )
                }
            }.getOrDefault(emptyList())
        }
    }
}
