package com.hi3.nettools.net

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * A minimal client for Metasploit's RPC daemon (msfrpcd), which speaks
 * MessagePack-RPC over HTTP. No third-party dependency: this hand-rolls the
 * small slice of MessagePack the RPC uses (strings, ints, bools, arrays, maps,
 * binary) so the exploit tool can run natively on the device.
 *
 * msfrpcd is usually started with a self-signed cert (`-S`), so when ssl is on
 * the client trusts that endpoint's certificate. The daemon is the user's own,
 * reached by host/port/password, so this is the expected setup, not a downgrade
 * of anyone else's security.
 */
class MsfRpc(
    private val host: String,
    private val port: Int,
    private val ssl: Boolean,
) {
    private var token: String? = null

    /** Authenticate; stores the session token for later calls. */
    fun login(username: String, password: String) {
        val reply = call("auth.login", username, password, authed = false)
        val map = reply as? Map<*, *> ?: throw IllegalStateException("unexpected login reply")
        val result = str(map["result"])
        if (result != "success") {
            val msg = str(map["error_message"]) ?: str(map["error"]) ?: "login failed"
            throw IllegalStateException(msg)
        }
        token = str(map["token"]) ?: throw IllegalStateException("login returned no token")
    }

    /** Call an RPC method. When authed, the stored token is inserted as the
     *  second element (the convention msfrpcd expects). Returns the decoded reply. */
    fun call(method: String, vararg args: Any?, authed: Boolean = true): Any? {
        val request = ArrayList<Any?>()
        request.add(method)
        if (authed) request.add(token ?: throw IllegalStateException("not logged in"))
        request.addAll(args)
        val body = MsgPack.encode(request)

        val scheme = if (ssl) "https" else "http"
        val conn = (URL("$scheme://$host:$port/api/").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 60000
            doOutput = true
            setRequestProperty("Content-Type", "binary/message-pack")
        }
        if (conn is HttpsURLConnection) conn.sslSocketFactory = trustAllFactory()
        conn.outputStream.use { it.write(body) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        val bytes = stream.readBytes()
        conn.disconnect()
        val decoded = MsgPack.decode(bytes)
        // msfrpcd reports RPC errors as a map with error=true.
        if (decoded is Map<*, *> && decoded["error"] == true) {
            val msg = str(decoded["error_message"]) ?: str(decoded["error_string"]) ?: "RPC error"
            throw IllegalStateException(msg)
        }
        return decoded
    }

    companion object {
        /** Decode a MessagePack string or binary value to a String. */
        fun str(v: Any?): String? = when (v) {
            is String -> v
            is ByteArray -> String(v, Charsets.UTF_8)
            null -> null
            else -> v.toString()
        }

        private fun trustAllFactory() = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(c: Array<java.security.cert.X509Certificate>?, a: String?) {}
                override fun checkServerTrusted(c: Array<java.security.cert.X509Certificate>?, a: String?) {}
                override fun getAcceptedIssuers() = arrayOf<java.security.cert.X509Certificate>()
            }), java.security.SecureRandom())
        }.socketFactory
    }
}

/** The small MessagePack subset msfrpcd needs: encode requests, decode replies. */
object MsgPack {

    // ---- encode -----------------------------------------------------------

    fun encode(value: Any?): ByteArray {
        val out = ByteArrayOutputStream()
        write(out, value)
        return out.toByteArray()
    }

    private fun write(out: ByteArrayOutputStream, v: Any?) {
        when (v) {
            null -> out.write(0xc0)
            is Boolean -> out.write(if (v) 0xc3 else 0xc2)
            is Int -> writeInt(out, v.toLong())
            is Long -> writeInt(out, v)
            is String -> writeStr(out, v)
            is ByteArray -> writeBin(out, v)
            is List<*> -> { writeArrayHeader(out, v.size); v.forEach { write(out, it) } }
            is Map<*, *> -> {
                writeMapHeader(out, v.size)
                v.forEach { (k, value) -> write(out, k); write(out, value) }
            }
            else -> writeStr(out, v.toString())
        }
    }

    private fun writeInt(out: ByteArrayOutputStream, v: Long) {
        if (v in 0..127) { out.write(v.toInt()); return }
        if (v in -32..-1) { out.write((0xe0 or (v.toInt() and 0x1f))); return }
        // int64, big-endian (0xd3) covers everything else simply.
        out.write(0xd3)
        for (i in 7 downTo 0) out.write(((v shr (i * 8)) and 0xff).toInt())
    }

    private fun writeStr(out: ByteArrayOutputStream, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        when {
            b.size < 32 -> out.write(0xa0 or b.size)
            b.size < 256 -> { out.write(0xd9); out.write(b.size) }
            b.size < 65536 -> { out.write(0xda); writeU16(out, b.size) }
            else -> { out.write(0xdb); writeU32(out, b.size) }
        }
        out.write(b)
    }

    private fun writeBin(out: ByteArrayOutputStream, b: ByteArray) {
        when {
            b.size < 256 -> { out.write(0xc4); out.write(b.size) }
            b.size < 65536 -> { out.write(0xc5); writeU16(out, b.size) }
            else -> { out.write(0xc6); writeU32(out, b.size) }
        }
        out.write(b)
    }

    private fun writeArrayHeader(out: ByteArrayOutputStream, n: Int) = when {
        n < 16 -> out.write(0x90 or n)
        n < 65536 -> { out.write(0xdc); writeU16(out, n) }
        else -> { out.write(0xdd); writeU32(out, n) }
    }

    private fun writeMapHeader(out: ByteArrayOutputStream, n: Int) = when {
        n < 16 -> out.write(0x80 or n)
        n < 65536 -> { out.write(0xde); writeU16(out, n) }
        else -> { out.write(0xdf); writeU32(out, n) }
    }

    private fun writeU16(out: ByteArrayOutputStream, n: Int) {
        out.write((n shr 8) and 0xff); out.write(n and 0xff)
    }

    private fun writeU32(out: ByteArrayOutputStream, n: Int) {
        for (i in 3 downTo 0) out.write((n shr (i * 8)) and 0xff)
    }

    // ---- decode -----------------------------------------------------------

    fun decode(bytes: ByteArray): Any? {
        val din = DataInputStream(bytes.inputStream())
        return read(din)
    }

    private fun read(din: DataInputStream): Any? {
        val c = din.readUnsignedByte()
        return when {
            c <= 0x7f -> c.toLong()                       // positive fixint
            c >= 0xe0 -> (c - 0x100).toLong()             // negative fixint
            c in 0x80..0x8f -> readMap(din, c and 0x0f)    // fixmap
            c in 0x90..0x9f -> readArray(din, c and 0x0f)  // fixarray
            c in 0xa0..0xbf -> readStr(din, c and 0x1f)    // fixstr
            c == 0xc0 -> null
            c == 0xc2 -> false
            c == 0xc3 -> true
            c == 0xc4 -> readBin(din, din.readUnsignedByte())
            c == 0xc5 -> readBin(din, readU16(din))
            c == 0xc6 -> readBin(din, readU32(din))
            c == 0xca -> Float.fromBits(readU32(din))
            c == 0xcb -> Double.fromBits(readLong(din))
            c == 0xcc -> din.readUnsignedByte().toLong()
            c == 0xcd -> readU16(din).toLong()
            c == 0xce -> (readU32(din).toLong() and 0xffffffffL)
            c == 0xcf -> readLong(din)
            c == 0xd0 -> din.readByte().toLong()
            c == 0xd1 -> din.readShort().toLong()
            c == 0xd2 -> din.readInt().toLong()
            c == 0xd3 -> readLong(din)
            c == 0xd9 -> readStr(din, din.readUnsignedByte())
            c == 0xda -> readStr(din, readU16(din))
            c == 0xdb -> readStr(din, readU32(din))
            c == 0xdc -> readArray(din, readU16(din))
            c == 0xdd -> readArray(din, readU32(din))
            c == 0xde -> readMap(din, readU16(din))
            c == 0xdf -> readMap(din, readU32(din))
            else -> throw IllegalStateException("unsupported msgpack byte 0x%02x".format(c))
        }
    }

    private fun readStr(din: DataInputStream, len: Int): String {
        val b = ByteArray(len); din.readFully(b); return String(b, Charsets.UTF_8)
    }

    private fun readBin(din: DataInputStream, len: Int): ByteArray {
        val b = ByteArray(len); din.readFully(b); return b
    }

    private fun readArray(din: DataInputStream, len: Int): List<Any?> =
        (0 until len).map { read(din) }

    private fun readMap(din: DataInputStream, len: Int): Map<Any?, Any?> {
        val m = LinkedHashMap<Any?, Any?>()
        repeat(len) {
            val k = read(din)
            // Map keys arrive as bin/str; normalise to String for easy lookup.
            m[MsfRpc.str(k) ?: k] = read(din)
        }
        return m
    }

    private fun readU16(din: DataInputStream): Int =
        (din.readUnsignedByte() shl 8) or din.readUnsignedByte()

    private fun readU32(din: DataInputStream): Int {
        var v = 0
        repeat(4) { v = (v shl 8) or din.readUnsignedByte() }
        return v
    }

    private fun readLong(din: DataInputStream): Long {
        var v = 0L
        repeat(8) { v = (v shl 8) or din.readUnsignedByte().toLong() }
        return v
    }
}

/** Quick reachability probe so the tool can report a clear "no daemon" message. */
fun tcpReachable(host: String, port: Int, timeoutMs: Int = 4000): Boolean = runCatching {
    Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }; true
}.getOrDefault(false)
