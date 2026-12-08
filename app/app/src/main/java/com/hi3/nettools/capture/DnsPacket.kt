package com.hi3.nettools.capture

/**
 * Minimal DNS wire parsing (question name/type, A/AAAA answers) plus the IPv4 +
 * UDP framing needed to write a DNS reply back into the VPN tunnel. No external
 * dependency; just the slice the capture needs.
 */
object DnsPacket {

    /** The question's domain and record type, or null if it can't be read. */
    fun parseQuestion(dns: ByteArray): Pair<String, String>? {
        if (dns.size < 13) return null
        val (name, _) = readName(dns, 12) ?: return null
        var pos = skipName(dns, 12)
        if (pos + 2 > dns.size) return null
        val qtype = u16(dns, pos)
        return name to typeName(qtype)
    }

    /** The A/AAAA answer addresses in a DNS reply. */
    fun parseAnswers(dns: ByteArray): List<String> {
        if (dns.size < 12) return emptyList()
        val qd = u16(dns, 4)
        val an = u16(dns, 6)
        var pos = 12
        repeat(qd) {
            pos = skipName(dns, pos)
            pos += 4 // qtype + qclass
        }
        val out = ArrayList<String>()
        repeat(an) {
            if (pos >= dns.size) return out
            pos = skipName(dns, pos)
            if (pos + 10 > dns.size) return out
            val type = u16(dns, pos)
            val rdlen = u16(dns, pos + 8)
            val rdata = pos + 10
            if (rdata + rdlen > dns.size) return out
            when {
                type == 1 && rdlen == 4 ->
                    out.add((0 until 4).joinToString(".") { (dns[rdata + it].toInt() and 0xff).toString() })
                type == 28 && rdlen == 16 ->
                    out.add(ipv6(dns, rdata))
            }
            pos = rdata + rdlen
        }
        return out
    }

    fun typeName(t: Int): String = when (t) {
        1 -> "A"; 28 -> "AAAA"; 5 -> "CNAME"; 15 -> "MX"; 16 -> "TXT"
        2 -> "NS"; 12 -> "PTR"; 6 -> "SOA"; 33 -> "SRV"; 65 -> "HTTPS"; 64 -> "SVCB"
        else -> "TYPE$t"
    }

    // ---- name reading (with compression pointers) -------------------------

    /** Read a domain name starting at [start]; returns (name, posAfterIfInline). */
    private fun readName(buf: ByteArray, start: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var pos = start
        var guard = 0
        while (pos < buf.size) {
            if (guard++ > 128) return null
            val len = buf[pos].toInt() and 0xff
            when {
                len == 0 -> { pos += 1; break }
                len and 0xc0 == 0xc0 -> {
                    if (pos + 1 >= buf.size) return null
                    val ptr = ((len and 0x3f) shl 8) or (buf[pos + 1].toInt() and 0xff)
                    val (sub, _) = readName(buf, ptr) ?: return null
                    if (sb.isNotEmpty()) sb.append('.')
                    sb.append(sub)
                    pos += 2
                    return sb.toString() to pos
                }
                else -> {
                    if (pos + 1 + len > buf.size) return null
                    if (sb.isNotEmpty()) sb.append('.')
                    sb.append(String(buf, pos + 1, len, Charsets.UTF_8))
                    pos += 1 + len
                }
            }
        }
        return sb.toString() to pos
    }

    /** Return the position just past a name field at [start] (follows no pointer). */
    private fun skipName(buf: ByteArray, start: Int): Int {
        var pos = start
        while (pos < buf.size) {
            val len = buf[pos].toInt() and 0xff
            when {
                len == 0 -> return pos + 1
                len and 0xc0 == 0xc0 -> return pos + 2
                else -> pos += 1 + len
            }
        }
        return pos
    }

    private fun ipv6(buf: ByteArray, at: Int): String =
        (0 until 8).joinToString(":") { "%x".format(u16(buf, at + it * 2)) }

    private fun u16(buf: ByteArray, at: Int): Int =
        ((buf[at].toInt() and 0xff) shl 8) or (buf[at + 1].toInt() and 0xff)

    // ---- IPv4 + UDP framing for the reply ---------------------------------

    /** Build an IPv4/UDP packet carrying [payload]. UDP checksum is left 0 (valid
     *  for IPv4); the IP header checksum is computed. */
    fun buildUdpIpv4(
        srcIp: ByteArray, dstIp: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray,
    ): ByteArray {
        val udpLen = 8 + payload.size
        val total = 20 + udpLen
        val p = ByteArray(total)
        // IP header
        p[0] = 0x45           // version 4, IHL 5
        p[1] = 0              // DSCP/ECN
        p[2] = ((total shr 8) and 0xff).toByte()
        p[3] = (total and 0xff).toByte()
        p[4] = 0; p[5] = 0    // id
        p[6] = 0x40; p[7] = 0 // flags: don't fragment
        p[8] = 64             // TTL
        p[9] = 17             // protocol UDP
        p[10] = 0; p[11] = 0  // checksum (filled below)
        System.arraycopy(srcIp, 0, p, 12, 4)
        System.arraycopy(dstIp, 0, p, 16, 4)
        val ipCk = checksum(p, 0, 20)
        p[10] = ((ipCk shr 8) and 0xff).toByte()
        p[11] = (ipCk and 0xff).toByte()
        // UDP header
        p[20] = ((srcPort shr 8) and 0xff).toByte()
        p[21] = (srcPort and 0xff).toByte()
        p[22] = ((dstPort shr 8) and 0xff).toByte()
        p[23] = (dstPort and 0xff).toByte()
        p[24] = ((udpLen shr 8) and 0xff).toByte()
        p[25] = (udpLen and 0xff).toByte()
        p[26] = 0; p[27] = 0  // checksum 0 = none (valid for IPv4)
        System.arraycopy(payload, 0, p, 28, payload.size)
        return p
    }

    private fun checksum(buf: ByteArray, start: Int, len: Int): Int {
        var sum = 0L
        var i = start
        var remaining = len
        while (remaining > 1) {
            sum += (((buf[i].toInt() and 0xff) shl 8) or (buf[i + 1].toInt() and 0xff)).toLong()
            i += 2; remaining -= 2
        }
        if (remaining > 0) sum += ((buf[i].toInt() and 0xff) shl 8).toLong()
        while (sum shr 16 != 0L) sum = (sum and 0xffff) + (sum shr 16)
        return (sum.inv() and 0xffff).toInt()
    }
}
