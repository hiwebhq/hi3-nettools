package com.hi3.nettools.ui.screens

import com.hi3.nettools.model.Param

/** Inline parameter validation: returns an error message, or null when the value is
 *  acceptable. Kept deliberately lenient so it never blocks a legitimate value it
 *  cannot fully parse; it only flags input that is clearly wrong. */
object Validate {
    private val CIDR_FIELDS = setOf("cidr", "subnet", "network", "range")
    private val PORT_FIELDS = setOf("port", "ports")
    private val HOST_FIELDS = setOf("target", "host", "ip", "gateway", "address", "name")
    private val PORT_KEYWORDS = setOf("all", "top-100", "top-1000", "web", "common")

    fun error(p: Param, value: String): String? {
        val v = value.trim()
        if (v.isEmpty()) return if (p.required) "Required" else null
        val name = p.name.lowercase()
        return when {
            p.type == "int" -> if (v.toIntOrNull() == null) "Must be a whole number" else null
            name in CIDR_FIELDS -> if (!isCidr(v)) "Not a valid CIDR, e.g. 192.168.1.0/24" else null
            name in PORT_FIELDS -> if (!isPortSpec(v)) "Not a valid port or range" else null
            name == "mac" -> if (!isMac(v)) "Not a valid MAC address" else null
            name in HOST_FIELDS -> hostError(v)
            else -> null
        }
    }

    /** True if the value contains no field-level error. */
    fun ok(p: Param, value: String): Boolean = error(p, value) == null

    private fun isIpv4(s: String): Boolean {
        val parts = s.split(".")
        return parts.size == 4 && parts.all { (it.toIntOrNull() ?: -1) in 0..255 }
    }

    private fun isCidr(s: String): Boolean {
        val slash = s.split("/")
        if (slash.size != 2) return false
        val bits = slash[1].toIntOrNull() ?: return false
        return isIpv4(slash[0]) && bits in 0..32
    }

    /** A host field accepts an IP, a CIDR, or a hostname. Only flag a value that is
     *  plainly an attempt at a dotted IP but out of range (e.g. 10.0.0.300). */
    private fun hostError(s: String): String? {
        val looksNumeric = s.all { it.isDigit() || it == '.' || it == '/' }
        if (!looksNumeric) return null            // hostname: accept
        if (s.contains("/")) return if (isCidr(s)) null else "Not a valid CIDR"
        return if (isIpv4(s)) null else "Not a valid IP address"
    }

    /** Accepts 80, 1-1000, 22,80,443, and the engine's keyword specs (top-1000, web, …). */
    private fun isPortSpec(s: String): Boolean {
        if (s.lowercase() in PORT_KEYWORDS) return true
        return s.split(",").all { part ->
            val range = part.trim().split("-")
            when (range.size) {
                1 -> range[0].toIntOrNull()?.let { it in 1..65535 } == true
                2 -> {
                    val a = range[0].toIntOrNull(); val b = range[1].toIntOrNull()
                    a != null && b != null && a in 1..65535 && b in 1..65535 && a <= b
                }
                else -> false
            }
        }
    }

    private fun isMac(s: String): Boolean {
        val parts = s.split(":", "-")
        return parts.size == 6 && parts.all { it.length == 2 && it.all { c -> c.isHexDigit() } }
    }

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}
