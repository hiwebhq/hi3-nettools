package com.hi3.nettools.model

import org.json.JSONObject

/** A tool parameter, mirrored from the engine's ToolSpec.params. */
data class Param(
    val name: String,
    val type: String,          // string | int | bool | choice
    val label: String,
    val help: String,
    val required: Boolean,
    val default: String?,
    val choices: List<String>,
    val placeholder: String,
) {
    companion object {
        fun from(o: JSONObject): Param {
            val choices = mutableListOf<String>()
            o.optJSONArray("choices")?.let { for (i in 0 until it.length()) choices += it.getString(i) }
            val def = if (o.isNull("default")) null else o.get("default").toString()
            return Param(
                name = o.getString("name"),
                type = o.optString("type", "string"),
                label = o.optString("label", o.getString("name")),
                help = o.optString("help", ""),
                required = o.optBoolean("required", false),
                default = def,
                choices = choices,
                placeholder = o.optString("placeholder", ""),
            )
        }
    }
}

/** A tool, mirrored from the engine's /api/tools entries. */
data class Tool(
    val id: String,
    val name: String,
    val category: String,
    val danger: String,        // safe | active | offensive
    val summary: String,
    val doc: String,
    val needsRoot: Boolean,
    val requires: List<String>,
    val missing: List<String>,
    val params: List<Param>,
) {
    val available: Boolean get() = missing.isEmpty()

    companion object {
        fun from(o: JSONObject): Tool {
            fun strList(key: String): List<String> {
                val a = o.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).map { a.getString(it) }
            }
            val params = mutableListOf<Param>()
            o.optJSONArray("params")?.let {
                for (i in 0 until it.length()) params += Param.from(it.getJSONObject(i))
            }
            return Tool(
                id = o.getString("id"),
                name = o.getString("name"),
                category = o.getString("category"),
                danger = o.getString("danger"),
                summary = o.optString("summary", ""),
                doc = o.optString("doc", ""),
                needsRoot = o.optBoolean("needs_root", false),
                requires = strList("requires"),
                missing = strList("missing"),
                params = params,
            )
        }
    }
}

/** One event in a job's live output stream. [data] carries a structured result
 *  payload on `result` events (may hold a `view` envelope the UI renders). */
data class StreamEvent(val type: String, val text: String, val data: JSONObject? = null) {
    companion object {
        fun from(o: JSONObject) = StreamEvent(
            o.optString("type", "line"),
            o.optString("text", ""),
            o.optJSONObject("data"),
        )
    }
}
