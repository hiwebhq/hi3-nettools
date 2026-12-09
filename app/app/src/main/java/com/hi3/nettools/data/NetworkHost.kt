package com.hi3.nettools.data

import org.json.JSONArray
import org.json.JSONObject

/** One host on the network being assessed, accumulated across tool runs this
 *  session. Discover seeds it with an IP and hostname; Port Scan and Fingerprint
 *  add open ports and services; Vuln Scan adds a risk score and finding counts;
 *  Inventory adds MAC and vendor. Kept on this device only. */
data class NetworkHost(
    val ip: String,
    var hostname: String = "",
    var mac: String = "",
    var vendor: String = "",
    var deviceType: String = "",
    val ports: MutableSet<Int> = sortedSetOf(),
    val services: MutableMap<Int, String> = linkedMapOf(),
    var vulnHigh: Int = 0,
    var vulnMed: Int = 0,
    var vulnLow: Int = 0,
    var risk: Int = -1,       // -1 = not yet assessed
    var note: String = "",    // TLS/cert or other one-line note
    var lastSeen: Long = 0,
    val sources: MutableSet<String> = linkedSetOf(),
) {
    val assessed: Boolean get() = risk >= 0
    val vulnCount: Int get() = vulnHigh + vulnMed + vulnLow

    fun toJson(): JSONObject = JSONObject()
        .put("ip", ip).put("hostname", hostname).put("mac", mac)
        .put("vendor", vendor).put("deviceType", deviceType)
        .put("ports", JSONArray().apply { ports.forEach { put(it) } })
        .put("services", JSONObject().apply { services.forEach { (k, v) -> put(k.toString(), v) } })
        .put("vh", vulnHigh).put("vm", vulnMed).put("vl", vulnLow)
        .put("risk", risk).put("note", note).put("lastSeen", lastSeen)
        .put("sources", JSONArray().apply { sources.forEach { put(it) } })

    companion object {
        fun fromJson(o: JSONObject): NetworkHost {
            val ports = sortedSetOf<Int>()
            o.optJSONArray("ports")?.let { for (i in 0 until it.length()) ports.add(it.getInt(i)) }
            val services = linkedMapOf<Int, String>()
            o.optJSONObject("services")?.let { so ->
                so.keys().forEach { k -> k.toIntOrNull()?.let { services[it] = so.getString(k) } }
            }
            val sources = linkedSetOf<String>()
            o.optJSONArray("sources")?.let { for (i in 0 until it.length()) sources.add(it.getString(i)) }
            return NetworkHost(
                ip = o.getString("ip"),
                hostname = o.optString("hostname", ""),
                mac = o.optString("mac", ""),
                vendor = o.optString("vendor", ""),
                deviceType = o.optString("deviceType", ""),
                ports = ports, services = services,
                vulnHigh = o.optInt("vh", 0), vulnMed = o.optInt("vm", 0), vulnLow = o.optInt("vl", 0),
                risk = o.optInt("risk", -1), note = o.optString("note", ""),
                lastSeen = o.optLong("lastSeen", 0L), sources = sources,
            )
        }

        fun listToJson(list: List<NetworkHost>): String =
            JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()

        fun listFromJson(s: String): List<NetworkHost> {
            if (s.isBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(s)
                (0 until arr.length()).map { fromJson(arr.getJSONObject(it)) }
            }.getOrDefault(emptyList())
        }

        fun ipKey(ip: String): Long = ip.split(".").fold(0L) { acc, p ->
            acc * 256 + (p.toLongOrNull() ?: 0L)
        }
    }
}

/** Merges a finished run's console output into the accumulating host map. Pure:
 *  takes the current list and returns the new one, so the ViewModel can persist it. */
object NetworkMap {
    const val MAX_HOSTS = 512

    private val RE_IP = Regex("""^\d{1,3}(?:\.\d{1,3}){3}$""")
    private val RE_HOST = Regex("""^(\d{1,3}(?:\.\d{1,3}){3})(?:\t(.*))?\s*$""")
    private val RE_SVC_IP = Regex("""^\s{2,}(\d{1,3}(?:\.\d{1,3}){3})\b""")
    private val RE_FINDING = Regex("""^\[(HIGH|MEDIUM|MED|LOW|INFO)]\s+(\d+)/""")
    private val RE_OPEN = Regex("""^;\s*open:\s*([0-9,]+)""")

    private fun isIp(s: String) = RE_IP.matches(s)

    fun ingest(
        existing: List<NetworkHost>, toolId: String,
        params: Map<String, String>, lines: List<String>,
    ): List<NetworkHost> {
        val map = LinkedHashMap<String, NetworkHost>()
        existing.forEach { map[it.ip] = it }
        val now = System.currentTimeMillis()
        fun host(ip: String) = map.getOrPut(ip) { NetworkHost(ip) }.also { it.lastSeen = now }
        val target = (params["target"] ?: params["host"] ?: "").trim()

        when (toolId) {
            "discover" -> lines.forEach { ln ->
                val m = RE_HOST.find(ln) ?: return@forEach
                val h = host(m.groupValues[1])
                val name = m.groupValues.getOrNull(2).orEmpty()
                if (name.isNotBlank()) h.hostname = name
                if (h.ip.endsWith(".1") && h.deviceType.isBlank()) h.deviceType = "gateway"
                h.sources.add("discover")
            }
            "inventory" -> lines.forEach { ln ->
                if (ln.startsWith("IP\t")) return@forEach
                val c = ln.split("\t")
                if (c.size >= 2 && isIp(c[0])) {
                    val h = host(c[0])
                    c.getOrNull(1)?.let { if (it.isNotBlank() && it != "?" && it != "-") h.mac = it }
                    c.getOrNull(2)?.let { if (it.isNotBlank() && it != "?" && it != "-") h.vendor = it }
                    c.getOrNull(3)?.let { if (it.isNotBlank() && it != "-") h.deviceType = it }
                    c.getOrNull(4)?.let { if (it.isNotBlank() && it != c[0] && it != "-") h.hostname = it }
                    h.sources.add("inventory")
                }
            }
            "portscan", "fingerprint" -> if (isIp(target)) {
                val h = host(target)
                lines.forEach { ln ->
                    val parts = ln.split("\t")
                    val port = parts.getOrNull(0)?.substringBefore('/')?.toIntOrNull() ?: return@forEach
                    if (!ln.contains("/tcp") && !ln.contains("/udp")) return@forEach
                    h.ports.add(port)
                    val svc = parts.drop(1).firstOrNull { it.isNotBlank() && it != "open" }
                    if (svc != null) h.services[port] = svc.take(40)
                }
                h.sources.add(toolId)
            }
            "vulnscan" -> if (isIp(target)) {
                val h = host(target)
                var hi = 0; var me = 0; var lo = 0
                lines.forEach { ln ->
                    RE_FINDING.find(ln)?.let { m ->
                        when (m.groupValues[1].uppercase()) {
                            "HIGH" -> hi++
                            "MEDIUM", "MED" -> me++
                            else -> lo++
                        }
                        m.groupValues.getOrNull(2)?.toIntOrNull()?.let { h.ports.add(it) }
                    }
                    RE_OPEN.find(ln)?.let { m ->
                        m.groupValues[1].split(",").mapNotNull { it.trim().toIntOrNull() }
                            .forEach { h.ports.add(it) }
                    }
                }
                h.vulnHigh = hi; h.vulnMed = me; h.vulnLow = lo
                h.risk = (hi * 40 + me * 15 + lo * 4).coerceAtMost(100)
                h.sources.add("vulnscan")
            }
            "tls" -> if (isIp(target)) {
                val h = host(target); h.ports.add(443)
                lines.firstOrNull { it.contains("expir", true) || it.contains("days", true) }
                    ?.let { h.note = it.trim().take(80) }
                h.sources.add("tls")
            }
            "ping" -> if (isIp(target) && lines.any { it.contains("reply from", true) }) {
                host(target).sources.add("ping")
            }
            "services" -> lines.forEach { ln ->
                val m = RE_SVC_IP.find(ln) ?: return@forEach
                host(m.groupValues[1]).sources.add("services")
            }
        }

        val list = map.values.sortedBy { NetworkHost.ipKey(it.ip) }
        return if (list.size > MAX_HOSTS) list.takeLast(MAX_HOSTS) else list
    }
}
