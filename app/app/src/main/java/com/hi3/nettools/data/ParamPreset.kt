package com.hi3.nettools.data

import org.json.JSONArray
import org.json.JSONObject

/** A saved set of parameter values for one tool, named by the user. */
data class ParamPreset(
    val tool: String,
    val name: String,
    val values: Map<String, String>,
) {
    companion object {
        fun listToJson(list: List<ParamPreset>): String {
            val arr = JSONArray()
            for (p in list) {
                val vo = JSONObject()
                for ((k, v) in p.values) vo.put(k, v)
                arr.put(JSONObject().put("tool", p.tool).put("name", p.name).put("values", vo))
            }
            return arr.toString()
        }

        fun listFromJson(s: String): List<ParamPreset> {
            if (s.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(s)
                (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    val vo = o.optJSONObject("values") ?: JSONObject()
                    val values = vo.keys().asSequence().associateWith { vo.getString(it) }
                    ParamPreset(o.getString("tool"), o.getString("name"), values)
                }
            }.getOrDefault(emptyList())
        }
    }
}
