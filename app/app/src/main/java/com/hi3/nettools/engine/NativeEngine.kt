package com.hi3.nettools.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import com.hi3.nettools.data.Prefs
import com.hi3.nettools.model.Param
import com.hi3.nettools.model.StreamEvent
import com.hi3.nettools.model.Tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.FileReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.system.measureTimeMillis
import org.json.JSONArray
import org.json.JSONObject

/**
 * The standalone, on-device engine. Pure-Kotlin / JVM networking — no server, no
 * root, works on an isolated private network. It implements the tools that can be
 * done from an unprivileged app; the rest are listed but marked as needing the
 * network engine (raw sockets / external tools / root), so the catalog stays
 * honest and the UI explains what runs where.
 */
class NativeEngine(private val context: Context) {

    private val prefs = Prefs(context)

    private val tools: Map<String, NativeTool> = buildList {
        add(netinfo()); add(ping()); add(dns()); add(portscan())
        add(discover()); add(traceroute()); add(fingerprint()); add(inventory())
        add(httpProbe()); add(tlsCert()); add(whoisLookup()); add(wol())
        add(assess())
    }.associateBy { it.spec.id }

    /** Full catalog: native tools (available) + the on-device SSH terminal +
     *  engine-only tools (greyed). SSH is handled by its own interactive screen,
     *  not the streaming `run` path, so it lives outside the `tools` map. */
    fun specs(): List<Tool> = tools.values.map { it.spec } + SHELL_TOOLS + ENGINE_ONLY

    fun capabilities(): Map<String, Boolean> = mapOf(
        "on-device" to true,
        "tcp-sockets" to true,
        "system-ping" to hasSystemPing(),
        "root" to false,
    )

    fun run(id: String, params: Map<String, String>): Flow<StreamEvent> {
        val tool = tools[id]
        return flow {
            if (tool == null) {
                emit(StreamEvent("error",
                    "‘$id’ needs the network engine — switch to Network Engine mode in Settings"))
                return@flow
            }
            try {
                tool.run(this, params)
            } catch (e: Exception) {
                emit(StreamEvent("error", "${e.javaClass.simpleName}: ${e.message}"))
            }
        }.flowOn(Dispatchers.IO)
    }

    // ---- helpers exposed to tools -----------------------------------------

    private fun linkProps(): LinkProperties? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val net = cm.activeNetwork ?: return null
        return cm.getLinkProperties(net)
    }

    private fun systemDnsServers(): List<InetAddress> = linkProps()?.dnsServers ?: emptyList()

    // =======================================================================
    // Native tools
    // =======================================================================

    private fun netinfo() = NativeTool(
        spec = tool("netinfo", "Network Info", "discovery", "safe",
            "Show this device's interfaces, gateway, DNS, and ARP neighbours.",
            doc = "Reads the device's own network state via Android APIs: interface " +
                "addresses, the default gateway, DNS resolvers, and the ARP table " +
                "(/proc/net/arp when readable). Fully offline. No root.",
            params = listOf()),
    ) { _ ->
        line("hostname: ${runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("?")}")
        line("")
        line("=== interfaces ===")
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.inetAddresses.hasMoreElements() }
            .forEach { nif ->
                val addrs = nif.inetAddresses.toList().joinToString(", ") { it.hostAddress ?: "" }
                val mac = nif.hardwareAddress?.joinToString(":") { "%02x".format(it) } ?: ""
                line("${nif.name}  mtu=${runCatching { nif.mtu }.getOrDefault(0)}  $addrs" +
                    if (mac.isNotEmpty()) "  [$mac]" else "")
            }
        val lp = linkProps()
        line("")
        line("=== gateway / routes ===")
        lp?.routes?.forEach { r ->
            val via = r.gateway?.hostAddress?.let { "  via $it" } ?: ""
            val def = if (r.isDefaultRoute) "  (default)" else ""
            line("${r.destination}$via$def")
        } ?: line("; route info unavailable")
        line("")
        line("=== dns ===")
        val dns = lp?.dnsServers.orEmpty()
        if (dns.isEmpty()) line("; no DNS servers reported") else dns.forEach { line(it.hostAddress ?: "") }
        lp?.domains?.let { if (it.isNotBlank()) line("search: $it") }
        line("")
        line("=== arp table ===")
        readArp().let { rows ->
            if (rows.isEmpty()) line("; /proc/net/arp empty or unreadable on this device")
            else rows.forEach { line("${it.ip}\t${it.mac}\t${it.device}") }
        }
        result("interfaces + gateway + dns reported")
    }

    private fun ping() = NativeTool(
        spec = tool("ping", "Ping", "discovery", "safe",
            "Check host reachability and round-trip time.",
            doc = "Uses the JVM's reachability check (ICMP where the OS allows it, " +
                "otherwise a TCP probe). Fully on-device. No root.",
            params = listOf(
                p("target", required = true, help = "Host or IP.", ph = "192.168.1.1"),
                p("count", "int", default = "4", help = "Echo attempts."),
            )),
    ) { pr ->
        val target = pr["target"].orEmpty()
        if (target.isBlank()) { err("target is required"); return@NativeTool }
        val count = pr["count"]?.toIntOrNull() ?: 4
        val addr = runCatching { InetAddress.getByName(target) }.getOrElse {
            err("cannot resolve $target"); return@NativeTool
        }
        line("PING $target (${addr.hostAddress})")
        var ok = 0; var totalMs = 0L
        for (i in 1..count) {
            currentCoroutineContext().ensureActive()
            var reachable = false
            val ms = measureTimeMillis { reachable = runCatching { addr.isReachable(2000) }.getOrDefault(false) }
            if (reachable) { ok++; totalMs += ms; line("reply from ${addr.hostAddress}: seq=$i time=${ms}ms") }
            else line("request $i: timeout")
        }
        val loss = ((count - ok) * 100.0 / count)
        line("--- $target statistics ---")
        line("$count sent, $ok received, ${"%.0f".format(loss)}% loss" +
            if (ok > 0) ", avg ${totalMs / ok}ms" else "")
        result("$ok/$count replied")
    }

    private fun dns() = NativeTool(
        spec = tool("dns", "DNS Lookup", "discovery", "safe",
            "Resolve DNS records (A/AAAA/MX/NS/TXT/CNAME/SOA/PTR).",
            doc = "A built-in DNS client that queries your network's resolver directly " +
                "over UDP — works offline against a private/internal DNS server. Set a " +
                "server to override the system resolver. No root.",
            params = listOf(
                p("name", required = true, help = "Name, or IP for PTR.", ph = "host.internal"),
                p("record", "choice", default = "A",
                    choices = listOf("A", "AAAA", "MX", "NS", "TXT", "CNAME", "SOA", "PTR"),
                    help = "Record type."),
                p("server", help = "Resolver IP (default: system DNS).", ph = "192.168.1.1"),
            )),
    ) { pr ->
        val name = pr["name"].orEmpty()
        if (name.isBlank()) { err("name is required"); return@NativeTool }
        val rtype = pr["record"]?.ifBlank { "A" } ?: "A"
        val server = pr["server"]?.ifBlank { null }
            ?: systemDnsServers().firstOrNull()?.hostAddress
            ?: run { err("no DNS server known — set one explicitly"); return@NativeTool }
        line("; @$server  $rtype  $name")
        val qname = if (rtype == "PTR") ptrName(name) else name
        val records = runCatching { DnsClient.query(server, qname, rtype) }.getOrElse {
            err("${it.javaClass.simpleName}: ${it.message}"); return@NativeTool
        }
        if (records.isEmpty()) line("; no records") else records.forEach { line("$qname\t$rtype\t$it") }
        result("${records.size} record(s)")
    }

    private fun portscan() = NativeTool(
        spec = tool("portscan", "Port Scan", "discovery", "active",
            "TCP connect-scan a host for open ports.",
            doc = "A parallel TCP connect scan — fully native, no root. `ports` takes a " +
                "range (1-1024), a list (22,80,443), or 'top'. UDP scanning needs the " +
                "network engine (raw sockets).",
            params = listOf(
                p("target", required = true, ph = "192.168.1.10"),
                p("ports", default = "1-1024", help = "Range, list, or 'top'."),
                p("timeout_ms", "int", default = "600", help = "Per-port connect timeout."),
            )),
    ) { pr ->
        val target = pr["target"].orEmpty()
        if (target.isBlank()) { err("target is required"); return@NativeTool }
        val addr = runCatching { InetAddress.getByName(target) }.getOrElse {
            err("cannot resolve $target"); return@NativeTool }
        val timeout = pr["timeout_ms"]?.toIntOrNull() ?: 600
        val ports = parsePorts(pr["ports"]?.ifBlank { "1-1024" } ?: "1-1024")
        line("; scanning ${ports.size} ports on ${addr.hostAddress}")
        val open = scanPorts(addr, ports, timeout)
        if (open.isEmpty()) line("; no open ports found")
        else open.sorted().forEach { line("$it/tcp\topen\t${serviceName(it)}") }
        result("${open.size} open port(s)")
    }

    private fun discover() = NativeTool(
        spec = tool("discover", "Network Discovery", "discovery", "active",
            "Sweep a subnet for live hosts.",
            doc = "Reachability-sweeps a subnet (CIDR) in parallel and lists responders " +
                "with reverse-DNS names. Native, no root. Capped at 1024 hosts.",
            params = listOf(
                p("cidr", required = true, help = "Subnet in CIDR.", ph = "192.168.1.0/24"),
                p("timeout_ms", "int", default = "500", help = "Per-host timeout."),
            )),
    ) { pr ->
        val cidr = pr["cidr"].orEmpty()
        if (cidr.isBlank()) { err("cidr is required"); return@NativeTool }
        val hosts = runCatching { cidrHosts(cidr, cap = 1024) }.getOrElse {
            err(it.message ?: "bad CIDR"); return@NativeTool }
        val timeout = pr["timeout_ms"]?.toIntOrNull() ?: 500
        line("; sweeping ${hosts.size} addresses …")
        val live = sweep(hosts, timeout)
        live.forEach { ip ->
            val host = runCatching { InetAddress.getByName(ip).canonicalHostName }.getOrDefault(ip)
            line("$ip\t${if (host != ip) host else ""}")
        }
        result("${live.size} host(s) up")
    }

    private fun traceroute() = NativeTool(
        spec = tool("traceroute", "Traceroute", "discovery", "safe",
            "Trace the path to a host (best-effort, via the system ping).",
            doc = "Builds a hop list by invoking the device's own ping binary with " +
                "increasing TTL. Works without root on many devices but some restrict " +
                "it — if you see no hops, use the network engine's traceroute.",
            params = listOf(
                p("target", required = true, ph = "example.com"),
                p("max_hops", "int", default = "20"),
            )),
    ) { pr ->
        val target = pr["target"].orEmpty()
        if (target.isBlank()) { err("target is required"); return@NativeTool }
        if (!hasSystemPing()) { err("no usable ping binary on this device — use the network engine"); return@NativeTool }
        val maxHops = pr["max_hops"]?.toIntOrNull() ?: 20
        val dest = runCatching { InetAddress.getByName(target).hostAddress }.getOrDefault(target)
        line("traceroute to $target ($dest), $maxHops hops max")
        for (ttl in 1..maxHops) {
            currentCoroutineContext().ensureActive()
            val hop = traceHop(target, ttl)
            line("%2d  %s".format(ttl, hop ?: "*"))
            if (hop == dest) break
        }
        result("done")
    }

    private fun fingerprint() = NativeTool(
        spec = tool("fingerprint", "Service Banners", "mapping", "active",
            "Grab banners from open ports to guess services (light).",
            doc = "Connects to the given ports, reads any banner, and guesses the service " +
                "from the port and banner text. This is lightweight service detection — " +
                "it does NOT do OS detection or deep version probing; use the network " +
                "engine's nmap-based fingerprint/vulnscan for that.",
            params = listOf(
                p("target", required = true, ph = "192.168.1.10"),
                p("ports", default = "21,22,23,25,80,110,143,443,3306,3389,8080",
                    help = "Ports to probe."),
            )),
    ) { pr ->
        val target = pr["target"].orEmpty()
        if (target.isBlank()) { err("target is required"); return@NativeTool }
        val addr = runCatching { InetAddress.getByName(target) }.getOrElse {
            err("cannot resolve $target"); return@NativeTool }
        val ports = parsePorts(pr["ports"]?.ifBlank { "80" } ?: "80")
        val open = scanPorts(addr, ports, 800).sorted()
        if (open.isEmpty()) { line("; no open ports to fingerprint"); result("0"); return@NativeTool }
        for (port in open) {
            currentCoroutineContext().ensureActive()
            val banner = grabBanner(addr, port)
            val svc = serviceName(port)
            line("$port/tcp\t$svc" + if (banner.isNotBlank()) "\t${banner.take(120)}" else "")
        }
        result("${open.size} service(s)")
    }

    private fun inventory() = NativeTool(
        spec = tool("inventory", "Asset Inventory", "discovery", "active",
            "Sweep a subnet into IP + hostname + MAC (vendor where known).",
            doc = "Sweeps the subnet, reverse-resolves hostnames, and reads MACs from the " +
                "ARP table (/proc/net/arp) for responders, naming the vendor from a small " +
                "built-in OUI table. ARP/MAC availability depends on the device (newer " +
                "Android may restrict /proc/net); the network engine's ARP scan is more " +
                "complete.",
            params = listOf(
                p("cidr", required = true, ph = "192.168.1.0/24"),
                p("timeout_ms", "int", default = "500"),
            )),
    ) { pr ->
        val cidr = pr["cidr"].orEmpty()
        if (cidr.isBlank()) { err("cidr is required"); return@NativeTool }
        val hosts = runCatching { cidrHosts(cidr, cap = 1024) }.getOrElse {
            err(it.message ?: "bad CIDR"); return@NativeTool }
        val timeout = pr["timeout_ms"]?.toIntOrNull() ?: 500
        line("; sweeping ${hosts.size} addresses …")
        val live = sweep(hosts, timeout)
        val arp = readArp().associateBy { it.ip }
        line("IP\tMAC\tVENDOR\tHOSTNAME")
        live.forEach { ip ->
            val host = runCatching { InetAddress.getByName(ip).canonicalHostName }.getOrDefault("")
            val mac = arp[ip]?.mac ?: ""
            val vendor = if (mac.isNotBlank()) ouiVendor(mac) else ""
            line("$ip\t$mac\t$vendor\t${if (host != ip) host else ""}")
        }
        result("${live.size} host(s)")
    }

    private fun httpProbe() = NativeTool(
        spec = tool("http", "HTTP Probe", "mapping", "active",
            "Request a URL and report status, headers, redirects, and timing.",
            doc = "Sends one HTTP(S) request and reports the status line, response " +
                "headers, the redirect chain it followed, the response time, and the " +
                "body size. HEAD skips the body. Turn off 'follow' to see the first " +
                "hop's raw 3xx. Fully native, no root.",
            params = listOf(
                p("url", required = true, help = "Full URL to request.", ph = "https://example.com"),
                p("method", "choice", default = "GET", choices = listOf("GET", "HEAD"),
                    help = "Request method. HEAD fetches headers only."),
                p("follow", "bool", default = "true", help = "Follow redirects."),
                p("timeout_ms", "int", default = "10000", help = "Per-request timeout."),
            )),
    ) { pr ->
        var url = pr["url"].orEmpty()
        if (url.isBlank()) { err("url is required"); return@NativeTool }
        if (!url.contains("://")) url = "http://$url"
        val method = pr["method"]?.ifBlank { "GET" } ?: "GET"
        val follow = pr["follow"]?.lowercase() != "false"
        val timeout = pr["timeout_ms"]?.toIntOrNull() ?: 10000
        line("$method $url")

        val chain = ArrayList<Pair<Int, String>>()
        var current = url
        var conn: HttpURLConnection? = null
        var status: Int
        val started = System.nanoTime()
        while (true) {
            currentCoroutineContext().ensureActive()
            val c = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = method
                connectTimeout = timeout
                readTimeout = timeout
                setRequestProperty("User-Agent", "hi3-nettools/http")
            }
            status = c.responseCode
            if (follow && status in 300..399) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrBlank() || chain.size >= 10) break
                val next = URL(URL(current), loc).toString()
                chain.add(status to next)
                current = next
                continue
            }
            conn = c
            break
        }
        val elapsedMs = (System.nanoTime() - started) / 1_000_000.0
        val c = conn ?: run { err("too many redirects"); return@NativeTool }

        var bodyLen = 0
        if (method != "HEAD") {
            val stream = if (status >= 400) c.errorStream else c.inputStream
            bodyLen = runCatching { stream?.readBytes()?.size ?: 0 }.getOrDefault(0)
        }
        chain.forEach { (code, dest) -> line("  $code -> $dest") }
        line("HTTP $status ${c.responseMessage ?: ""}  (${"%.1f".format(elapsedMs)} ms)")
        if (current != url) line("final: $current")
        c.headerFields.forEach { (k, v) -> if (k != null) line("$k: ${v.joinToString(", ")}") }
        if (method != "HEAD") line("[body $bodyLen bytes]")
        c.disconnect()
        result("$status in ${"%.0f".format(elapsedMs)} ms")
    }

    private fun tlsCert() = NativeTool(
        spec = tool("tls", "TLS Certificate", "mapping", "active",
            "Inspect a TLS server's certificate, SANs, expiry, and protocol.",
            doc = "Opens a TLS connection and reports the certificate (subject, issuer, " +
                "validity window, days to expiry, serial, and subject alternative names) " +
                "plus the negotiated protocol and cipher, and whether the system trust " +
                "store accepts it. Inspects any certificate, including self-signed or " +
                "expired ones. Native, no root.",
            params = listOf(
                p("host", required = true, help = "Server hostname or IP.", ph = "example.com"),
                p("port", "int", default = "443", help = "TLS port."),
                p("servername", help = "SNI name to request (default: host).", ph = "example.com"),
                p("timeout_ms", "int", default = "10000", help = "Connect timeout."),
            )),
    ) { pr ->
        val host = pr["host"].orEmpty()
        if (host.isBlank()) { err("host is required"); return@NativeTool }
        val port = pr["port"]?.toIntOrNull() ?: 443
        val servername = pr["servername"]?.ifBlank { null } ?: host
        val timeout = pr["timeout_ms"]?.toIntOrNull() ?: 10000
        line("; TLS $host:$port (SNI $servername)")

        // Inspect any cert by trusting all during inspection.
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?) {}
            override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        })
        val ctx = SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
        val cert: X509Certificate
        val proto: String
        val cipher: String
        try {
            val s = ctx.socketFactory.createSocket() as SSLSocket
            s.connect(InetSocketAddress(host, port), timeout)
            s.sslParameters = s.sslParameters.apply { serverNames = listOf(SNIHostName(servername)) }
            s.startHandshake()
            proto = s.session.protocol
            cipher = s.session.cipherSuite
            cert = s.session.peerCertificates[0] as X509Certificate
            s.close()
        } catch (e: Exception) {
            err("${e.javaClass.simpleName}: ${e.message}"); return@NativeTool
        }

        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val daysLeft = (cert.notAfter.time - System.currentTimeMillis()) / 86_400_000L
        line("protocol : $proto  $cipher")
        line("subject  : ${cn(cert.subjectX500Principal.name)}")
        line("issuer   : ${cn(cert.issuerX500Principal.name)}")
        line("valid    : ${fmt.format(cert.notBefore)} -> ${fmt.format(cert.notAfter)}  ($daysLeft days left)")
        val sans = runCatching {
            cert.subjectAlternativeNames?.mapNotNull { if (it.size >= 2) it[1]?.toString() else null }
        }.getOrNull().orEmpty()
        if (sans.isNotEmpty()) line("SANs     : ${sans.joinToString(", ")}")
        val trusted = verifyTrust(host, port, servername, timeout)
        line(if (trusted) "trusted  : yes (system trust store)" else "trusted  : NO (not accepted by system trust store)")
        result("$proto, ${if (trusted) "trusted" else "untrusted"}")
    }

    private fun whoisLookup() = NativeTool(
        spec = tool("whois", "WHOIS", "discovery", "safe",
            "Look up registration/ownership for a domain or IP over WHOIS.",
            doc = "Queries a WHOIS server (TCP 43) for a domain or IP and prints the raw " +
                "record. By default it starts at IANA and follows one referral to the " +
                "authoritative registry. Set 'server' to query a specific host directly. " +
                "Native, no root.",
            params = listOf(
                p("query", required = true, help = "Domain name or IP address.", ph = "example.com"),
                p("server", help = "WHOIS server (default: whois.iana.org, with referral).",
                    ph = "whois.iana.org"),
                p("timeout_ms", "int", default = "10000", help = "Connect/read timeout."),
            )),
    ) { pr ->
        val query = pr["query"].orEmpty()
        if (query.isBlank()) { err("query is required"); return@NativeTool }
        val timeout = pr["timeout_ms"]?.toIntOrNull() ?: 10000
        val explicit = pr["server"]?.ifBlank { null }
        var server = explicit ?: "whois.iana.org"
        line("; whois $query @ $server")
        var text = runCatching { whoisAsk(server, query, timeout) }.getOrElse {
            err("${it.javaClass.simpleName}: ${it.message}"); return@NativeTool }

        if (explicit == null) {
            val ref = whoisReferral(text)
            if (ref != null && ref != server) {
                line("; referral -> $ref")
                runCatching { whoisAsk(ref, query, timeout) }
                    .onSuccess { text = it; server = ref }
                    .onFailure { line("; referral failed: ${it.message} (showing IANA record)") }
            }
        }
        text.split("\n").forEach { line(it.trimEnd('\r')) }
        result("whois via $server")
    }

    private fun wol() = NativeTool(
        spec = tool("wol", "Wake-on-LAN", "discovery", "active",
            "Send a Wake-on-LAN magic packet to power on a host by MAC.",
            doc = "Builds a Wake-on-LAN magic packet (six 0xFF bytes then the target MAC " +
                "repeated sixteen times) and broadcasts it over UDP. The MAC accepts any " +
                "separator. To reach another subnet, set 'broadcast' to that subnet's " +
                "directed broadcast address. Native, no root.",
            params = listOf(
                p("mac", required = true, help = "Target MAC address.", ph = "AA:BB:CC:DD:EE:FF"),
                p("broadcast", default = "255.255.255.255", help = "Broadcast address."),
                p("port", "int", default = "9", help = "UDP port (commonly 7 or 9)."),
                p("count", "int", default = "3", help = "How many packets to send."),
            )),
    ) { pr ->
        val macRaw = pr["mac"].orEmpty()
        if (macRaw.isBlank()) { err("mac is required"); return@NativeTool }
        val hex = macRaw.filter { it.isLetterOrDigit() }
        if (hex.length != 12 || hex.any { it.digitToIntOrNull(16) == null }) {
            err("MAC must be 12 hex digits"); return@NativeTool
        }
        val macBytes = ByteArray(6) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val packet = ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * 6) { macBytes[it % 6] }
        val broadcast = pr["broadcast"]?.ifBlank { "255.255.255.255" } ?: "255.255.255.255"
        val port = pr["port"]?.toIntOrNull() ?: 9
        val count = pr["count"]?.toIntOrNull() ?: 3
        try {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                val dst = InetAddress.getByName(broadcast)
                repeat(count) { sock.send(DatagramPacket(packet, packet.size, dst, port)) }
            }
        } catch (e: Exception) {
            err("${e.javaClass.simpleName}: ${e.message}"); return@NativeTool
        }
        val macPretty = (0 until 6).joinToString(":") { "%02x".format(macBytes[it]) }
        line("magic packet -> $macPretty via $broadcast:$port")
        line("sent $count packet(s), ${packet.size} bytes each")
        result("woke $macPretty")
    }

    private fun assess() = NativeTool(
        spec = tool("assess", "AI Assess", "analysis", "safe",
            "Send scan findings to Claude for a plain-English risk assessment.",
            doc = "Hands scan output to Claude and streams back an assessment in plain " +
                "English: what the host looks like, what is exposed, and what to examine " +
                "first. Give it findings by pasting a scan's output into 'findings', or " +
                "pass a bare 'target' to run a quick top-ports sweep first and assess that. " +
                "'focus' shapes the answer (summary, risks, remediation, report). The " +
                "findings are sent to the Anthropic API for analysis, so only pass what " +
                "you are comfortable sending there. Set the API key in Settings. Leave " +
                "'model' blank to use the configured default (claude-haiku-5-5).",
            params = listOf(
                p("findings", help = "Scan output to assess. Blank sweeps 'target' instead.",
                    ph = "paste portscan / discover output"),
                p("target", help = "A host to quick-sweep when no findings are given.",
                    ph = "192.168.1.10"),
                p("focus", "choice", default = "summary",
                    choices = listOf("summary", "risks", "remediation", "report"),
                    help = "What kind of assessment to produce."),
                p("model", "choice", default = "",
                    choices = listOf("", "claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5"),
                    help = "Blank uses the configured default."),
                p("max_tokens", "int", default = "1024", help = "Cap on assessment length."),
            )),
    ) { pr ->
        val key = prefs.anthropicApiKey
        if (key.isBlank()) {
            err("no Anthropic API key — set it in Settings (AI assessment)"); return@NativeTool
        }
        var findings = pr["findings"].orEmpty().trim()
        val target = pr["target"].orEmpty().trim()
        if (findings.isBlank() && target.isNotBlank()) {
            line("; no findings given — quick-sweeping $target first")
            val addr = runCatching { InetAddress.getByName(target) }.getOrElse {
                err("cannot resolve $target"); return@NativeTool }
            val open = scanPorts(addr, parsePorts("top"), 600).sorted()
            val sb = StringBuilder("Quick TCP port sweep of $target (${addr.hostAddress}):\n")
            if (open.isEmpty()) sb.append("  no common TCP ports open\n")
            else open.forEach { sb.append("  $it/tcp open ${serviceName(it)}\n".trimEnd() + "\n") }
            findings = sb.toString().trim()
            findings.split("\n").forEach { line(it) }
        }
        if (findings.isBlank()) {
            err("provide 'findings' text to assess, or a 'target' to sweep"); return@NativeTool
        }
        val focus = pr["focus"]?.ifBlank { "summary" } ?: "summary"
        val model = pr["model"]?.ifBlank { null } ?: prefs.assessModel
        val maxTokens = pr["max_tokens"]?.toIntOrNull() ?: 1024
        line("; assessing with $model (focus: $focus) …")

        val result = runCatching {
            assessApi(key, model, assessSystem(focus), "Findings to assess:\n\n$findings", maxTokens)
        }.getOrElse {
            err(it.message ?: "${it.javaClass.simpleName}"); return@NativeTool
        }
        line("")
        result.text.split("\n").forEach { line(it) }
        line("")
        line("; $model  (${result.usage} tokens)")
        result("assessed (${result.usage} tokens)")
    }

    private fun assessSystem(focus: String): String {
        val f = when (focus) {
            "risks" -> "Produce a prioritised list of security risks, highest severity first. " +
                "For each, give the issue, why it matters, and a severity of high, medium, or low."
            "remediation" -> "Produce concrete remediation steps for the issues visible in the " +
                "findings, ordered by impact, with the specific action to take for each."
            "report" -> "Write a short assessment suitable for a report: a one-paragraph " +
                "overview, the key findings as bullets, and recommended next steps."
            else -> "Write a concise plain-English assessment: what this host or network " +
                "appears to be, which services are exposed, and the most notable security " +
                "observations."
        }
        return "You are a senior network security analyst reviewing output from network " +
            "scanning tools during an authorised penetration test. $f Base every statement " +
            "strictly on the findings provided; do not invent hosts, ports, or services that " +
            "are not present. If the findings are empty or inconclusive, say so plainly rather " +
            "than speculating. Keep it tight and skip filler."
    }

    private data class AssessResult(val text: String, val usage: String)

    /** POST to the Anthropic Messages API and return the text + token usage. */
    private fun assessApi(
        key: String, model: String, system: String, user: String, maxTokens: Int,
    ): AssessResult {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("system", system)
            .put("messages", JSONArray().put(
                JSONObject().put("role", "user").put("content", user)))
            .toString()
        val conn = (URL(ASSESS_API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 120000
            doOutput = true
            setRequestProperty("x-api-key", key)
            setRequestProperty("anthropic-version", ASSESS_API_VERSION)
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
            val block = content.getJSONObject(i)
            if (block.optString("type") == "text") sb.append(block.optString("text"))
        }
        val u = json.optJSONObject("usage")
        val usage = if (u != null) "${u.optInt("input_tokens")} in / ${u.optInt("output_tokens")} out"
            else "?"
        return AssessResult(sb.toString().trim(), usage)
    }

    private fun verifyTrust(host: String, port: Int, servername: String, timeout: Int): Boolean =
        runCatching {
            val f = SSLSocketFactory.getDefault() as SSLSocketFactory
            (f.createSocket() as SSLSocket).use { s ->
                s.connect(InetSocketAddress(host, port), timeout)
                s.sslParameters = s.sslParameters.apply {
                    serverNames = listOf(SNIHostName(servername))
                    endpointIdentificationAlgorithm = "HTTPS"
                }
                s.startHandshake()
            }
            true
        }.getOrDefault(false)

    private fun whoisAsk(server: String, query: String, timeout: Int): String =
        Socket().use { s ->
            s.connect(InetSocketAddress(server, 43), timeout)
            s.soTimeout = timeout
            s.getOutputStream().write((query + "\r\n").toByteArray())
            s.getInputStream().readBytes().toString(Charsets.UTF_8)
        }

    private fun whoisReferral(text: String): String? {
        for (raw in text.split("\n")) {
            val l = raw.trim()
            val low = l.lowercase()
            if (low.startsWith("refer:") || low.startsWith("whois:")) {
                return l.substringAfter(":").trim()
            }
        }
        return null
    }

    // ---- shared scanning primitives ---------------------------------------

    private suspend fun scanPorts(addr: InetAddress, ports: List<Int>, timeout: Int): List<Int> =
        coroutineScope {
            val sem = Semaphore(128)
            ports.map { port ->
                async {
                    sem.withPermit {
                        currentCoroutineContext().ensureActive()
                        if (tcpOpen(addr, port, timeout)) port else null
                    }
                }
            }.mapNotNull { it.await() }
        }

    private suspend fun sweep(ips: List<String>, timeout: Int): List<String> = coroutineScope {
        val sem = Semaphore(128)
        ips.map { ip ->
            async {
                sem.withPermit {
                    currentCoroutineContext().ensureActive()
                    val addr = InetAddress.getByName(ip)
                    val up = runCatching { addr.isReachable(timeout) }.getOrDefault(false) ||
                        tcpOpen(addr, 80, timeout) || tcpOpen(addr, 443, timeout) ||
                        tcpOpen(addr, 22, timeout)
                    if (up) ip else null
                }
            }
        }.mapNotNull { it.await() }.sortedBy { ipKey(it) }
    }

    private fun tcpOpen(addr: InetAddress, port: Int, timeout: Int): Boolean =
        runCatching {
            Socket().use { it.connect(InetSocketAddress(addr, port), timeout); true }
        }.getOrDefault(false)

    private fun grabBanner(addr: InetAddress, port: Int): String = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(addr, port), 800)
            s.soTimeout = 800
            // Nudge HTTP so it replies with headers.
            if (port == 80 || port == 8080) s.getOutputStream().write("HEAD / HTTP/1.0\r\n\r\n".toByteArray())
            val buf = ByteArray(256)
            val n = runCatching { s.getInputStream().read(buf) }.getOrDefault(-1)
            if (n > 0) String(buf, 0, n).trim().replace("\r", " ").replace("\n", " ") else ""
        }
    }.getOrDefault("")

    private suspend fun traceHop(target: String, ttl: Int): String? = withTimeoutOrNull(4000) {
        runCatching {
            val p = ProcessBuilder(pingBinary(), "-c", "1", "-W", "1", "-t", "$ttl", target)
                .redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor()
            // "From 10.0.0.1 icmp_seq=1 Time to live exceeded" or final "64 bytes from x:"
            Regex("""From (\d+\.\d+\.\d+\.\d+)""").find(out)?.groupValues?.get(1)
                ?: Regex("""from (\d+\.\d+\.\d+\.\d+)""").find(out)?.groupValues?.get(1)
        }.getOrNull()
    }

    private fun readArp(): List<ArpRow> = runCatching {
        BufferedReader(FileReader("/proc/net/arp")).useLines { lines ->
            lines.drop(1).mapNotNull { l ->
                val f = l.trim().split(Regex("\\s+"))
                if (f.size >= 6 && f[3] != "00:00:00:00:00:00") ArpRow(f[0], f[3], f[5]) else null
            }.toList()
        }
    }.getOrDefault(emptyList())

    private fun hasSystemPing(): Boolean = java.io.File(pingBinary()).exists()
    private fun pingBinary(): String =
        listOf("/system/bin/ping", "/system/xbin/ping").firstOrNull { java.io.File(it).exists() }
            ?: "ping"

    // ---- small helpers -----------------------------------------------------

    private data class ArpRow(val ip: String, val mac: String, val device: String)

    companion object {
        const val VERSION = "0.10.0-native"
        private const val ASSESS_API_URL = "https://api.anthropic.com/v1/messages"
        private const val ASSESS_API_VERSION = "2026-10-21"

        /** The interactive SSH terminal. Available on-device in any mode; its
         *  tile routes to TerminalScreen instead of the streaming console. */
        private val SHELL_TOOLS: List<Tool> = listOf(
            Tool(
                id = "ssh", name = "SSH Terminal", category = "shell", danger = "active",
                summary = "Open a live interactive shell to a host, straight from this device.",
                doc = "A full interactive SSH session running on the device itself. " +
                    "Connects directly to the host, so it works in either engine mode " +
                    "and on an isolated network. Supports password and private-key auth. " +
                    "Line-oriented commands read cleanly; full-screen TUIs won't render.",
                needsRoot = false, requires = emptyList(), missing = emptyList(),
                params = emptyList(),
            ),
        )

        /** Tools that can't run unprivileged on-device; shown greyed in standalone. */
        private val ENGINE_ONLY: List<Tool> = listOf(
            engineOnly("vulnscan", "Vulnerability Scan", "mapping", "active",
                "nmap NSE vuln scripts — needs the network engine."),
            engineOnly("forge", "Packet Forge", "packet", "offensive",
                "Raw TCP/UDP/ICMP crafting — needs raw sockets (network engine / root)."),
            engineOnly("capture", "Packet Capture", "capture", "offensive",
                "PCAP capture — needs tcpdump + root (network engine)."),
            engineOnly("mitm", "MITM (ARP spoof)", "mitm", "offensive",
                "ARP-spoof interception — needs raw sockets/root (network engine)."),
            engineOnly("dnsspoof", "DNS Spoof", "mitm", "offensive",
                "Forged DNS answers — needs raw sockets/root (network engine)."),
            engineOnly("creds", "Credential Sniffer", "mitm", "offensive",
                "Live traffic dissection — needs sniffing/root (network engine)."),
            engineOnly("msf", "Metasploit RPC", "exploit", "offensive",
                "Metasploit exploits — needs msfrpcd (network engine)."),
            engineOnly("bruteforce", "Credential Brute", "exploit", "offensive",
                "THC-hydra — needs the network engine."),
        )
    }
}

/** A native tool: its spec plus a suspend runner that emits events. */
class NativeTool(
    val spec: Tool,
    val run: suspend FlowCollector<StreamEvent>.(Map<String, String>) -> Unit,
)

// ---- event + spec builders (top-level so tools read cleanly) --------------

private suspend fun FlowCollector<StreamEvent>.line(s: String) = emit(StreamEvent("line", s))
private suspend fun FlowCollector<StreamEvent>.err(s: String) = emit(StreamEvent("error", s))
private suspend fun FlowCollector<StreamEvent>.result(s: String) = emit(StreamEvent("result", s))

private fun p(
    name: String, type: String = "string", label: String = name.replaceFirstChar { it.uppercase() },
    help: String = "", required: Boolean = false, default: String? = null,
    choices: List<String> = emptyList(), ph: String = "",
) = Param(name, type, label, help, required, default, choices, ph)

private fun tool(
    id: String, name: String, category: String, danger: String, summary: String,
    doc: String, params: List<Param>,
) = Tool(id, name, category, danger, summary, doc, needsRoot = false,
    requires = emptyList(), missing = emptyList(), params = params)

private fun engineOnly(id: String, name: String, category: String, danger: String, summary: String) =
    Tool(id, name, category, danger, summary,
        doc = "This module runs only in Network Engine mode. Switch modes in Settings.",
        needsRoot = false, requires = listOf("network engine"),
        missing = listOf("network engine"), params = emptyList())

// ---- parsing / addressing helpers -----------------------------------------

private fun parsePorts(spec: String): List<Int> {
    if (spec.equals("top", true)) return listOf(21, 22, 23, 25, 53, 80, 110, 139, 143,
        443, 445, 993, 995, 1723, 3306, 3389, 5900, 8080)
    val out = sortedSetOf<Int>()
    for (part in spec.split(",")) {
        val t = part.trim()
        if (t.isEmpty()) continue
        if ("-" in t) {
            val (a, b) = t.split("-", limit = 2)
            val lo = a.trim().toIntOrNull() ?: continue
            val hi = b.trim().toIntOrNull() ?: continue
            for (x in lo..hi) if (x in 1..65535) out.add(x)
        } else t.toIntOrNull()?.let { if (it in 1..65535) out.add(it) }
    }
    return out.toList()
}

private fun cidrHosts(cidr: String, cap: Int): List<String> {
    val (base, bitsStr) = cidr.split("/", limit = 2).let {
        if (it.size == 2) it[0] to it[1] else it[0] to "32"
    }
    val bits = bitsStr.toIntOrNull() ?: throw IllegalArgumentException("bad prefix")
    val baseAddr = InetAddress.getByName(base.trim())
    require(baseAddr is Inet4Address) { "only IPv4 CIDR supported in standalone mode" }
    val baseInt = ipToInt(baseAddr)
    val hostBits = 32 - bits
    if (hostBits < 0 || hostBits > 24) throw IllegalArgumentException("prefix out of range (max /8 span)")
    val size = (1L shl hostBits)
    val network = baseInt and (0xFFFFFFFF.toInt() shl hostBits)
    val out = ArrayList<String>()
    var i = if (hostBits == 0) 0L else 1L            // skip network addr for real subnets
    val last = if (hostBits == 0) 0L else size - 2   // skip broadcast
    while (i <= last && out.size < cap) {
        out.add(intToIp(network + i.toInt()))
        i++
    }
    return out
}

private fun ipToInt(a: InetAddress): Int {
    val b = a.address
    return (b[0].toInt() and 0xFF shl 24) or (b[1].toInt() and 0xFF shl 16) or
        (b[2].toInt() and 0xFF shl 8) or (b[3].toInt() and 0xFF)
}

private fun intToIp(v: Int): String =
    "${v ushr 24 and 0xFF}.${v ushr 16 and 0xFF}.${v ushr 8 and 0xFF}.${v and 0xFF}"

private fun ipKey(ip: String): Long =
    ip.split(".").fold(0L) { acc, o -> (acc shl 8) or (o.toLongOrNull() ?: 0L) }

private fun ptrName(ip: String): String =
    ip.split(".").reversed().joinToString(".") + ".in-addr.arpa"

/** Pull the common name (CN=) out of an X.500 DN, else return the whole DN. */
private fun cn(dn: String): String =
    Regex("""CN=([^,]+)""").find(dn)?.groupValues?.get(1)?.trim() ?: dn

private fun serviceName(port: Int): String = when (port) {
    21 -> "ftp"; 22 -> "ssh"; 23 -> "telnet"; 25 -> "smtp"; 53 -> "dns"; 80 -> "http"
    110 -> "pop3"; 139 -> "netbios"; 143 -> "imap"; 443 -> "https"; 445 -> "smb"
    993 -> "imaps"; 995 -> "pop3s"; 3306 -> "mysql"; 3389 -> "rdp"; 5900 -> "vnc"
    8080 -> "http-alt"; else -> ""
}

/** Tiny OUI table — common vendors; offline best-effort. */
private val OUI = mapOf(
    "fc:fb:fb" to "Cisco", "00:1a:11" to "Google", "3c:5a:b4" to "Google",
    "d8:eb:97" to "TP-Link", "50:c7:bf" to "TP-Link", "b8:27:eb" to "Raspberry Pi",
    "dc:a6:32" to "Raspberry Pi", "e4:5f:01" to "Raspberry Pi", "00:0c:29" to "VMware",
    "00:50:56" to "VMware", "08:00:27" to "VirtualBox", "00:1c:42" to "Parallels",
    "f0:18:98" to "Apple", "a4:83:e7" to "Apple", "ac:de:48" to "Apple",
    "00:1b:63" to "Apple", "d0:03:4b" to "Apple", "00:25:9c" to "Cisco-Linksys",
    "c0:56:27" to "Belkin", "00:18:0a" to "Cisco Meraki", "e0:cb:bc" to "Samsung",
    "00:16:6c" to "Samsung", "f4:f5:d8" to "Google", "18:b4:30" to "Nest",
)

private fun ouiVendor(mac: String): String =
    OUI[mac.lowercase().split(":").take(3).joinToString(":")] ?: ""

/**
 * Minimal UDP DNS client — enough for the common record types, working against
 * any resolver (including a private/internal one) with no external dependency.
 */
private object DnsClient {
    fun query(server: String, name: String, type: String): List<String> {
        val qtype = typeCode(type)
        val id = (Math.random() * 65535).toInt()
        val query = buildQuery(id, name, qtype)
        DatagramSocket().use { sock ->
            sock.soTimeout = 4000
            val dst = InetAddress.getByName(server)
            sock.send(DatagramPacket(query, query.size, dst, 53))
            val buf = ByteArray(2048)
            val resp = DatagramPacket(buf, buf.size)
            sock.receive(resp)
            val records = parse(buf, resp.length, qtype)
            val truncated = (buf[2].toInt() and 0x02) != 0   // TC bit in the flags
            if (records.isEmpty() && truncated) {
                throw IllegalStateException(
                    "response truncated (record too large for UDP) — TCP queries aren't " +
                        "supported in standalone mode; use the network engine for this record")
            }
            return records
        }
    }

    private fun typeCode(t: String) = when (t.uppercase()) {
        "A" -> 1; "NS" -> 2; "CNAME" -> 5; "SOA" -> 6; "PTR" -> 12
        "MX" -> 15; "TXT" -> 16; "AAAA" -> 28; else -> 1
    }

    private fun buildQuery(id: Int, name: String, qtype: Int): ByteArray {
        val out = ArrayList<Byte>()
        fun u16(v: Int) { out.add((v ushr 8).toByte()); out.add(v.toByte()) }
        u16(id); u16(0x0100); u16(1); u16(0); u16(0); u16(0)
        for (label in name.trim('.').split(".")) {
            out.add(label.length.toByte()); label.forEach { out.add(it.code.toByte()) }
        }
        out.add(0); u16(qtype); u16(1)
        return out.toByteArray()
    }

    private fun parse(buf: ByteArray, len: Int, qtype: Int): List<String> {
        fun u16(o: Int) = (buf[o].toInt() and 0xFF shl 8) or (buf[o + 1].toInt() and 0xFF)
        val ancount = u16(6)
        var off = 12
        // Skip the question.
        off = skipName(buf, off); off += 4
        val out = ArrayList<String>()
        repeat(ancount) {
            off = skipName(buf, off)
            val type = u16(off); val rdlen = u16(off + 8); val rd = off + 10
            when (type) {
                1 -> out.add((0..3).joinToString(".") { (buf[rd + it].toInt() and 0xFF).toString() })
                28 -> out.add((0 until 16 step 2).joinToString(":") {
                    "%x".format(u16(rd + it))
                })
                5, 2, 12 -> out.add(readName(buf, rd).first)
                15 -> out.add("${u16(rd)} ${readName(buf, rd + 2).first}")
                16 -> { val tl = buf[rd].toInt() and 0xFF; out.add(String(buf, rd + 1, tl)) }
                6 -> {
                    val (mname, o2) = readName(buf, rd)
                    val (rname, _) = readName(buf, o2)
                    out.add("$mname $rname")
                }
            }
            off = rd + rdlen
        }
        return out
    }

    private fun skipName(buf: ByteArray, start: Int): Int {
        var o = start
        while (true) {
            val b = buf[o].toInt() and 0xFF
            if (b == 0) return o + 1
            if (b and 0xC0 == 0xC0) return o + 2
            o += b + 1
        }
    }

    private fun readName(buf: ByteArray, start: Int): Pair<String, Int> {
        val parts = ArrayList<String>()
        var o = start; var jumped = false; var after = start
        while (true) {
            val b = buf[o].toInt() and 0xFF
            if (b == 0) { if (!jumped) after = o + 1; break }
            if (b and 0xC0 == 0xC0) {
                val ptr = (b and 0x3F shl 8) or (buf[o + 1].toInt() and 0xFF)
                if (!jumped) after = o + 2
                o = ptr; jumped = true
            } else {
                parts.add(String(buf, o + 1, b)); o += b + 1
            }
        }
        return parts.joinToString(".") to after
    }
}
