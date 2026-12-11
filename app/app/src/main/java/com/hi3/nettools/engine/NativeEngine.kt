package com.hi3.nettools.engine

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.wifi.WifiManager
import com.hi3.nettools.data.Prefs
import com.hi3.nettools.net.MsfRpc
import com.hi3.nettools.net.tcpReachable
import com.jcraft.jsch.JSch
import com.hi3.nettools.model.Param
import com.hi3.nettools.model.StreamEvent
import com.hi3.nettools.model.Tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.delay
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
import java.net.MulticastSocket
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
        add(subnetCalc()); add(dhcpInspect()); add(reachMatrix()); add(snmpBrowse()); add(throughput())
        add(asnLookup()); add(ripeLookingGlass())
        add(emailSecurity())
        add(services()); add(speedtest()); add(inetcheck()); add(outages())
        add(netwatch()); add(wifi())
        add(assess()); add(vulnScan())
        add(forgeLite()); add(bruteNative()); add(msfNative()); add(captureNative())
    }.associateBy { it.spec.id }

    /** Full catalog: native tools (available) + the on-device SSH terminal +
     *  engine-only tools (greyed). SSH is handled by its own interactive screen,
     *  not the streaming `run` path, so it lives outside the `tools` map. */
    fun specs(): List<Tool> = tools.values.map { it.spec } + MONITOR_TOOLS + SHELL_TOOLS + ENGINE_ONLY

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
                    "‘$id’ needs the network engine: switch to Network Engine mode in Settings"))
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
        val hostname = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("?")
        line("hostname: $hostname")
        line("")
        line("=== interfaces ===")
        var primaryIp = ""
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.inetAddresses.hasMoreElements() }
            .forEach { nif ->
                val addrList = nif.inetAddresses.toList()
                val addrs = addrList.joinToString(", ") { it.hostAddress ?: "" }
                val mac = nif.hardwareAddress?.joinToString(":") { "%02x".format(it) } ?: ""
                line("${nif.name}  mtu=${runCatching { nif.mtu }.getOrDefault(0)}  $addrs" +
                    if (mac.isNotEmpty()) "  [$mac]" else "")
                if (primaryIp.isBlank() && !nif.isLoopback)
                    addrList.firstOrNull { it is Inet4Address }?.hostAddress?.let { primaryIp = it }
            }
        val lp = linkProps()
        line("")
        line("=== gateway / routes ===")
        var gateway = ""
        lp?.routes?.forEach { r ->
            val via = r.gateway?.hostAddress?.let { "  via $it" } ?: ""
            val def = if (r.isDefaultRoute) "  (default)" else ""
            if (r.isDefaultRoute) r.gateway?.hostAddress?.let { if (gateway.isBlank()) gateway = it }
            line("${r.destination}$via$def")
        } ?: line("; route info unavailable")
        line("")
        line("=== dns ===")
        val dns = lp?.dnsServers.orEmpty()
        if (dns.isEmpty()) line("; no DNS servers reported") else dns.forEach { line(it.hostAddress ?: "") }
        lp?.domains?.let { if (it.isNotBlank()) line("search: $it") }
        line("")
        line("=== arp table ===")
        val arpRows = ArrayList<List<String>>()
        readArp().let { rows ->
            if (rows.isEmpty()) line("; /proc/net/arp empty or unreadable on this device")
            else rows.forEach { line("${it.ip}\t${it.mac}\t${it.device}"); arpRows.add(listOf(it.ip, it.mac, it.device)) }
        }
        val fields = mutableListOf(
            vField("Hostname", hostname),
            vField("IP address", primaryIp.ifBlank { "?" }),
            vField("Gateway", gateway.ifBlank { "?" }),
            vField("DNS", dns.joinToString(", ") { it.hostAddress ?: "" }.ifBlank { "?" }),
        )
        lp?.domains?.let { if (it.isNotBlank()) fields.add(vField("Search domain", it)) }
        val blocks = ArrayList<JSONObject>()
        blocks.add(vCard("This device", fields))
        if (arpRows.isNotEmpty())
            blocks.add(vTable(listOf("IP", "MAC", "Device"), arpRows,
                title = "ARP neighbours", ipCol = 0))
        resultView("interfaces + gateway + dns reported", *blocks.toTypedArray())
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
        val rtts = ArrayList<Double>()
        val series = ArrayList<Double>()   // per-probe RTT, or -1.0 for a timeout
        var best = Long.MAX_VALUE; var worst = 0L
        for (i in 1..count) {
            currentCoroutineContext().ensureActive()
            var reachable = false
            val ms = measureTimeMillis { reachable = runCatching { addr.isReachable(2000) }.getOrDefault(false) }
            if (reachable) {
                ok++; totalMs += ms; rtts.add(ms.toDouble()); series.add(ms.toDouble())
                if (ms < best) best = ms; if (ms > worst) worst = ms
                line("reply from ${addr.hostAddress}: seq=$i time=${ms}ms")
            } else { series.add(-1.0); line("request $i: timeout") }
        }
        val loss = ((count - ok) * 100.0 / count)
        line("--- $target statistics ---")
        line("$count sent, $ok received, ${"%.0f".format(loss)}% loss" +
            if (ok > 0) ", avg ${totalMs / ok}ms" else "")
        val avg = if (ok > 0) totalMs / ok else 0
        // Jitter: mean absolute difference between consecutive replies.
        val jitter = if (rtts.size > 1)
            rtts.zipWithNext { a, b -> kotlin.math.abs(b - a) }.average() else 0.0
        val lossTone = if (loss <= 0.0) "good" else if (loss < 50.0) "warn" else "bad"
        val blocks = ArrayList<JSONObject>()
        blocks.add(vStats(
            vStat("Received", "$ok/$count"),
            vStat("Loss", "${"%.0f".format(loss)}%", lossTone),
            vStat("Avg RTT", if (ok > 0) "$avg ms" else "-"),
        ))
        if (series.isNotEmpty()) blocks.add(vLatency("Round-trip (ms)", series,
            caption = "min $best · avg $avg · max $worst · jitter ${"%.0f".format(jitter)} ms" +
                if (ok < count) " · loss ${count - ok}/$count" else ""))
        resultView("$ok/$count replied", *blocks.toTypedArray())
    }

    private fun dns() = NativeTool(
        spec = tool("dns", "DNS Lookup", "discovery", "safe",
            "Resolve DNS records (A/AAAA/MX/NS/TXT/CNAME/SOA/PTR), on one resolver or many.",
            doc = "A built-in DNS client that queries your network's resolver directly " +
                "over UDP. It works offline against a private/internal DNS server. Set a " +
                "server to override the system resolver. Set resolvers to 'All public' to " +
                "ask the same question of a dozen public resolvers worldwide at once and " +
                "see whether they agree (a propagation check after a DNS change). No root.",
            params = listOf(
                p("name", required = true, help = "Name, or IP for PTR.", ph = "host.internal"),
                p("record", "choice", default = "A",
                    choices = listOf("A", "AAAA", "MX", "NS", "TXT", "CNAME", "SOA", "PTR"),
                    help = "Record type."),
                p("resolvers", "choice", default = "this",
                    choices = listOf("this", "public"),
                    help = "'this' = the server below (or system DNS); 'public' = a dozen " +
                        "public resolvers worldwide, to check propagation."),
                p("server", help = "Resolver IP (default: system DNS). Ignored for 'public'.",
                    ph = "192.168.1.1"),
            )),
    ) { pr ->
        val name = pr["name"].orEmpty()
        if (name.isBlank()) { err("name is required"); return@NativeTool }
        val rtype = pr["record"]?.ifBlank { "A" } ?: "A"
        val qname = if (rtype == "PTR") ptrName(name) else name

        // Propagation mode: ask many public resolvers and show where they agree.
        if (pr["resolvers"]?.ifBlank { "this" } == "public") {
            line("; $rtype $qname across ${PUBLIC_RESOLVERS.size} public resolvers")
            data class Res(val provider: String, val ip: String, val answers: List<String>, val ok: Boolean)
            val results = coroutineScope {
                PUBLIC_RESOLVERS.map { (provider, ip) ->
                    async {
                        val r = runCatching { DnsClient.query(ip, qname, rtype) }
                        Res(provider, ip, r.getOrDefault(emptyList()).sorted(), r.isSuccess)
                    }
                }.map { it.await() }
            }
            val answered = results.filter { it.ok }
            val groups = answered.filter { it.answers.isNotEmpty() }
                .groupBy { it.answers.joinToString(", ") }
            val consistent = groups.size <= 1
            val rows = results.map { listOf(it.provider, it.ip,
                if (!it.ok) "(no response)" else it.answers.joinToString(", ").ifBlank { "(empty)" }) }
            val tones = results.map {
                when {
                    !it.ok || it.answers.isEmpty() -> "bad"
                    consistent -> "good"
                    else -> "warn"
                }
            }
            results.forEach { line("${it.provider.padEnd(12)} ${it.ip.padEnd(16)} " +
                if (it.ok) it.answers.joinToString(", ").ifBlank { "(empty)" } else "(no response)") }
            resultView(
                if (consistent) "$name: consistent" else "$name: ${groups.size} distinct answers",
                vStats(
                    vStat("Agreement", if (consistent) "consistent" else "mismatch",
                        if (consistent) "good" else "warn"),
                    vStat("Resolvers", "${answered.size}/${results.size}"),
                    vStat("Distinct answers", groups.size, if (groups.size > 1) "warn" else "good"),
                ),
                vTable(listOf("Resolver", "IP", "Answer"), rows,
                    title = "$rtype $name", ipCol = 1, tones = tones),
            )
            return@NativeTool
        }

        // Single-resolver lookup (the default).
        val server = pr["server"]?.ifBlank { null }
            ?: systemDnsServers().firstOrNull()?.hostAddress
            ?: run { err("no DNS server known: set one explicitly"); return@NativeTool }
        line("; @$server  $rtype  $name")
        val records = runCatching { DnsClient.query(server, qname, rtype) }.getOrElse {
            err("${it.javaClass.simpleName}: ${it.message}"); return@NativeTool
        }
        if (records.isEmpty()) line("; no records") else records.forEach { line("$qname\t$rtype\t$it") }
        val dnsRows = records.map { listOf(qname, rtype, it) }
        resultView("${records.size} record(s)",
            vStats(vStat("Records", records.size)),
            vTable(listOf("Name", "Type", "Data"), dnsRows, title = "$rtype records", ipCol = 2),
        )
    }

    private fun portscan() = NativeTool(
        spec = tool("portscan", "Port Scan", "discovery", "active",
            "TCP connect-scan a host for open ports.",
            doc = "A parallel TCP connect scan, fully native, no root. `ports` takes a " +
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
        val openSorted = open.sorted()
        if (openSorted.isEmpty()) line("; no open ports found")
        else openSorted.forEach { line("$it/tcp\topen\t${serviceName(it)}") }
        val psRows = openSorted.map { listOf("$it", "tcp", "open", serviceName(it)) }
        val blocks = ArrayList<JSONObject>()
        blocks.add(vStats(vStat("Open ports", open.size), vStat("Scanned", ports.size)))
        if (openSorted.isNotEmpty()) {
            val risky = openSorted.count { portRiskTone(it) == "bad" }
            val chips = openSorted.map { vChip("$it ${serviceName(it)}", portRiskTone(it)) }
            blocks.add(vChips("Exposure", chips,
                subtitle = if (risky > 0) "$risky risky service${if (risky == 1) "" else "s"} exposed"
                    else "no plaintext or risky services in this range"))
        }
        blocks.add(vTable(listOf("Port", "Proto", "State", "Service"), psRows,
            title = "Open ports on ${addr.hostAddress}"))
        resultView("${open.size} open port(s)", *blocks.toTypedArray())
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
        // Stream each host the moment it answers, so the live subnet map fills in as
        // the sweep runs rather than all at once at the end.
        val hostNames = HashMap<String, String>()
        val live = sweepStreaming(hosts, timeout) { ip ->
            val host = runCatching { InetAddress.getByName(ip).canonicalHostName }.getOrDefault(ip)
            val name = if (host != ip) host else ""
            hostNames[ip] = name
            line("$ip\t$name")
        }
        val discRows = live.map { ip -> listOf(ip, hostNames[ip] ?: "") }
        val graphNodes = discRows.map { (ip, host) ->
            val last = ip.substringAfterLast('.', ip)
            vNode(host.ifBlank { last }, ip = ip, kind = if (ip.endsWith(".1")) "gateway" else "")
        }
        val mapHosts = discRows.map { (ip, host) ->
            vHost(ip, name = host, kind = if (ip.endsWith(".1")) "gateway" else "")
        }
        resultView("${live.size} host(s) up",
            vStats(vStat("Hosts up", live.size), vStat("Scanned", hosts.size)),
            vHostMap(cidr, mapHosts, title = "Subnet map"),
            vGraph(vNode(cidr), graphNodes, title = "Topology"),
            vTable(listOf("IP", "Hostname"), discRows, title = "Live hosts", ipCol = 0),
        )
    }

    private fun traceroute() = NativeTool(
        spec = tool("traceroute", "Traceroute", "discovery", "safe",
            "Trace the path to a host (best-effort, via the system ping).",
            doc = "Builds a hop list by invoking the device's own ping binary with " +
                "increasing TTL. Works without root on many devices but some restrict " +
                "it. If you see no hops, use the network engine's traceroute.",
            params = listOf(
                p("target", required = true, ph = "example.com"),
                p("max_hops", "int", default = "20"),
            )),
    ) { pr ->
        val target = pr["target"].orEmpty()
        if (target.isBlank()) { err("target is required"); return@NativeTool }
        if (!hasSystemPing()) { err("no usable ping binary on this device: use the network engine"); return@NativeTool }
        val maxHops = pr["max_hops"]?.toIntOrNull() ?: 20
        val dest = runCatching { InetAddress.getByName(target).hostAddress }.getOrDefault(target)
        line("traceroute to $target ($dest), $maxHops hops max")
        val hopRows = ArrayList<List<String>>()
        val hopBlocks = ArrayList<JSONObject>()
        for (ttl in 1..maxHops) {
            currentCoroutineContext().ensureActive()
            val hop = traceHop(target, ttl)
            val ip = hop?.first
            val rtt = hop?.second ?: -1.0
            line("%2d  %s%s".format(ttl, ip ?: "*",
                if (rtt >= 0) "  ${"%.1f".format(rtt)} ms" else ""))
            if (ip == null) {
                hopRows.add(listOf("$ttl", "*", ""))
                hopBlocks.add(vHop(ttl, "*", "", -1.0, false))
            } else {
                val host = runCatching { InetAddress.getByName(ip).canonicalHostName }
                    .getOrDefault("")
                val hn = if (host != ip) host else ""
                hopRows.add(listOf("$ttl", ip, hn))
                hopBlocks.add(vHop(ttl, ip, hn, rtt, isLanIp(ip)))
            }
            if (ip == dest) break
        }
        resultView("${hopRows.size} hop(s)",
            vStats(vStat("Hops", hopRows.size), vStat("Target", dest)),
            vLadder("Path to $target", hopBlocks),
            vTable(listOf("Hop", "IP", "Host"), hopRows, title = "Hop detail", ipCol = 1),
        )
    }

    private fun fingerprint() = NativeTool(
        spec = tool("fingerprint", "Service Banners", "mapping", "active",
            "Grab banners from open ports to guess services (light).",
            doc = "Connects to the given ports, reads any banner, and guesses the service " +
                "from the port and banner text. This is lightweight service detection; " +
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
        val fpRows = ArrayList<List<String>>()
        for (port in open) {
            currentCoroutineContext().ensureActive()
            val banner = grabBanner(addr, port)
            val svc = serviceName(port)
            line("$port/tcp\t$svc" + if (banner.isNotBlank()) "\t${banner.take(120)}" else "")
            fpRows.add(listOf("$port", svc, banner.take(120)))
        }
        val fpChips = open.map { vChip("$it ${serviceName(it)}", portRiskTone(it)) }
        resultView("${open.size} service(s)",
            vStats(vStat("Services", open.size)),
            vChips("Exposure", fpChips),
            vTable(listOf("Port", "Service", "Banner"), fpRows,
                title = "Services on ${addr.hostAddress}"),
        )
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
        line("IP\tMAC\tVENDOR\tTYPE\tHOSTNAME")
        val invRows = ArrayList<List<String>>()
        live.forEach { ip ->
            val host = runCatching { InetAddress.getByName(ip).canonicalHostName }.getOrDefault("")
            val mac = arp[ip]?.mac ?: ""
            val vendor = if (mac.isNotBlank()) ouiVendor(mac) else ""
            val htype = guessDeviceType(vendor = vendor, hostname = if (host != ip) host else "")
            val hostName = if (host != ip) host else ""
            line("$ip\t$mac\t$vendor\t${htype.ifBlank { "-" }}\t$hostName")
            invRows.add(listOf(ip, mac, vendor.ifBlank { "?" }, htype.ifBlank { "-" }, hostName))
        }
        resultView("${live.size} host(s)",
            vStats(vStat("Hosts", live.size)),
            vTable(listOf("IP", "MAC", "Vendor", "Type", "Hostname"), invRows,
                title = "Assets", ipCol = 0),
        )
    }

    // ---- device/service discovery, internet health, Wi-Fi (Fing-style) --------

    private fun services() = NativeTool(
        spec = tool("services", "Service Discovery", "discovery", "active",
            "Find devices and the services they advertise (mDNS/Bonjour + SSDP/UPnP).",
            doc = "Discovers devices by what they broadcast about themselves over " +
                "mDNS/Bonjour (AirPlay, Chromecast, printers, SSH, SMB, HomeKit) and " +
                "SSDP/UPnP (smart TVs, routers, media servers), with a best-effort " +
                "device-type guess. Multicast on the local link, no root; what shows up " +
                "depends on what each device advertises.",
            params = listOf(p("duration", "int", default = "4", help = "Seconds to listen."))),
    ) { pr ->
        val dur = (pr["duration"]?.toIntOrNull() ?: 4).coerceAtLeast(2)
        line("listening ${dur}s for mDNS + SSDP announcements …")
        val mdns = collectMdns(dur)
        val ssdp = collectSsdp(dur)
        val devRows = ArrayList<List<String>>()
        line("")
        line("=== mDNS / Bonjour ===")
        if (mdns.instances.isEmpty()) line("; nothing answered (the network may block multicast)")
        mdns.instances.sorted().forEach { inst ->
            val kind = guessDeviceType(services = listOf(inst))
            line("  $inst" + if (kind.isNotBlank()) "   [$kind]" else "")
        }
        mdns.addrs.entries.sortedBy { ipKey(it.key) }.forEach { (ip, names) ->
            line("  $ip  (${names.sorted().joinToString(", ")})")
            devRows.add(listOf(ip, names.sorted().joinToString(", "),
                guessDeviceType(services = names.toList()).ifBlank { "-" }))
        }
        line("")
        line("=== SSDP / UPnP ===")
        if (ssdp.isEmpty()) line("; no UPnP devices answered")
        ssdp.sortedBy { ipKey(it.ip) }.forEach { d ->
            val kind = guessDeviceType(services = d.st.toList(), hostname = d.server)
            line("  ${d.ip}  ${d.server.ifBlank { "(device)" }}" +
                if (kind.isNotBlank()) "   [$kind]" else "")
            if (d.location.isNotBlank()) line("      ${d.location}")
            devRows.add(listOf(d.ip, d.server.ifBlank { "(device)" }, kind.ifBlank { "-" }))
        }
        resultView("${mdns.instances.size} mDNS, ${ssdp.size} UPnP",
            vStats(vStat("mDNS", mdns.instances.size), vStat("UPnP", ssdp.size)),
            vTable(listOf("IP", "Device / service", "Type"), devRows,
                title = "Discovered devices", ipCol = 0),
        )
    }

    private fun speedtest() = NativeTool(
        spec = tool("speedtest", "Speed Test", "diagnostics", "safe",
            "Measure internet latency, download, and upload speed.",
            doc = "Measures your internet connection: latency, download, and upload in " +
                "Mbps, using Cloudflare's public speed endpoints. Pick smaller sizes on a " +
                "slow or metered link. This times the path to Cloudflare's edge, a " +
                "practical field reading rather than a certified benchmark.",
            params = listOf(
                p("down_mb", "int", default = "25", help = "Download sample size in MB."),
                p("up_mb", "int", default = "10", help = "Upload sample size in MB."),
                p("pings", "int", default = "5", help = "Latency samples."),
            )),
    ) { pr ->
        val down = (pr["down_mb"]?.toIntOrNull() ?: 25).coerceAtLeast(1) * 1_000_000
        val up = (pr["up_mb"]?.toIntOrNull() ?: 10).coerceAtLeast(1) * 1_000_000
        val pings = (pr["pings"]?.toIntOrNull() ?: 5).coerceAtLeast(1)
        line("measuring latency …")
        val lat = speedLatency(pings)
        line("latency: ${"%.0f".format(lat.second)} ms")

        // Download: stream the body, emit the running Mbps ~5x/sec so the gauge moves.
        line("measuring download …")
        var d = 0.0
        run {
            val t0 = System.nanoTime(); var got = 0L; var last = t0
            speedRequest("https://speed.cloudflare.com/__down?bytes=$down").inputStream.use { ins ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = ins.read(buf); if (n < 0) break
                    got += n
                    val now = System.nanoTime()
                    if (now - last > 200_000_000) {
                        val dt = (now - t0) / 1e9
                        d = if (dt > 0) got * 8 / dt / 1e6 else 0.0
                        line("download: ${"%.1f".format(d)} Mbps")
                        last = now
                    }
                }
            }
            val dt = (System.nanoTime() - t0) / 1e9
            d = if (dt > 0) got * 8 / dt / 1e6 else 0.0
        }
        line("download: ${"%.1f".format(d)} Mbps")

        // Upload: write the payload in chunks and emit progress the same way.
        line("measuring upload …")
        var u = 0.0
        run {
            val payload = ByteArray(up) { '0'.code.toByte() }
            val c = speedRequest("https://speed.cloudflare.com/__up", payload)
            c.setFixedLengthStreamingMode(up)
            val t0 = System.nanoTime(); var sent = 0; var last = t0
            c.outputStream.use { os ->
                var off = 0
                while (off < up) {
                    val len = minOf(65536, up - off)
                    os.write(payload, off, len); off += len; sent += len
                    val now = System.nanoTime()
                    if (now - last > 200_000_000) {
                        val dt = (now - t0) / 1e9
                        u = if (dt > 0) sent * 8 / dt / 1e6 else 0.0
                        line("upload: ${"%.1f".format(u)} Mbps")
                        last = now
                    }
                }
            }
            c.inputStream.use { it.readBytes() }
            val dt = (System.nanoTime() - t0) / 1e9
            u = if (dt > 0) up * 8 / dt / 1e6 else 0.0
        }
        line("upload: ${"%.1f".format(u)} Mbps")

        result("${"%.1f".format(d)}↓ / ${"%.1f".format(u)}↑ Mbps, ${"%.0f".format(lat.second)} ms")
    }

    private fun inetcheck() = NativeTool(
        spec = tool("inetcheck", "Internet Check", "diagnostics", "safe",
            "Check connectivity, public IP, ISP/ASN, and latency to major resolvers.",
            doc = "A quick read on your uplink: whether you can reach the internet, your " +
                "public IP and the ISP/ASN it belongs to, and round-trip latency to " +
                "Cloudflare, Google, and Quad9. Good for spotting an outage, a captive " +
                "portal, or a slow link. Public IP and ISP come from ipinfo.io.",
            params = listOf(p("timeout", "int", default = "5", help = "Per-target timeout (s)."))),
    ) { pr ->
        val timeout = (pr["timeout"]?.toIntOrNull() ?: 5).coerceAtLeast(1) * 1000
        var reachable = 0
        val latRows = ArrayList<List<String>>()
        line("=== latency / reachability ===")
        for ((label, host) in listOf(
            "Cloudflare 1.1.1.1" to "1.1.1.1", "Google 8.8.8.8" to "8.8.8.8",
            "Quad9 9.9.9.9" to "9.9.9.9")) {
            val ms = tcpLatency(host, 443, timeout)
            if (ms == null) { line("  $label: unreachable"); latRows.add(listOf(label, "unreachable")) }
            else { reachable++; line("  $label: ${"%.0f".format(ms)} ms"); latRows.add(listOf(label, "${"%.0f".format(ms)} ms")) }
        }
        val online = reachable > 0
        line("")
        line("internet: ${if (online) "reachable" else "NOT reachable"} ($reachable/3 targets)")
        val idFields = ArrayList<JSONObject>()
        if (online) {
            line("")
            line("=== public identity ===")
            val info = publicInfo()
            if (info == null) line("  public lookup failed")
            else {
                line("  public IP: ${info.optString("ip", "?")}")
                line("  ISP/ASN : ${info.optString("org", "?")}")
                val loc = listOf("city", "region", "country").mapNotNull {
                    info.optString(it, "").ifBlank { null } }.joinToString(", ")
                if (loc.isNotBlank()) line("  location : $loc")
                idFields.add(vField("Public IP", info.optString("ip", "?")))
                idFields.add(vField("ISP / ASN", info.optString("org", "?")))
                if (loc.isNotBlank()) idFields.add(vField("Location", loc))
            }
        }
        val blocks = ArrayList<JSONObject>()
        blocks.add(vStats(
            vStat("Internet", if (online) "online" else "offline", if (online) "good" else "bad"),
            vStat("Reachable", "$reachable/3", if (reachable == 3) "good" else if (online) "warn" else "bad"),
        ))
        if (idFields.isNotEmpty()) blocks.add(vCard("Uplink", idFields))
        blocks.add(vTable(listOf("Target", "Latency"), latRows, title = "Resolver latency"))
        resultView(if (online) "online" else "offline", *blocks.toTypedArray())
    }

    private fun outages() = NativeTool(
        spec = tool("outages", "Internet Outages", "diagnostics", "safe",
            "List recent internet outages worldwide, by country, region, or network.",
            doc = "Shows where the internet is struggling right now. Asks IODA (the Internet " +
                "Outage Detection and Analysis project at Georgia Tech) for the countries, " +
                "regions, or networks (ASNs) with the most disruption over a recent window, " +
                "ranked worst first. IODA infers outages from BGP routing withdrawals, active " +
                "ping measurements, and internet background traffic; a higher score means a " +
                "larger or longer disruption. On a country result, tap a dot on the map to read " +
                "its score, drill into that country's regions, or open it on IODA. Needs " +
                "internet access; the data lives online. Source: api.ioda.inetintel.cc.gatech.edu.",
            params = listOf(
                p("scope", "choice", default = "country",
                    choices = listOf("country", "region", "asn"),
                    help = "Group outages by country, region, or network (ASN)."),
                p("hours", "int", default = "24", help = "Look back this many hours."),
                p("limit", "int", default = "15", help = "Most entries to list."),
                p("country", "string", default = "",
                    help = "Drill into one country's regions by ISO code, e.g. TN. " +
                        "Leave blank for the worldwide list."),
            )),
    ) { pr ->
        var scope = pr["scope"]?.ifBlank { "country" } ?: "country"
        val hours = (pr["hours"]?.toIntOrNull() ?: 24).coerceAtLeast(1)
        val limit = (pr["limit"]?.toIntOrNull() ?: 15).coerceIn(1, 100)
        val country = (pr["country"] ?: "").trim().uppercase()
        val until = System.currentTimeMillis() / 1000L
        val from = until - hours.toLong() * 3600L
        // A country code drills into that country's regions, whatever scope says.
        var related = ""
        if (country.isNotEmpty()) { scope = "region"; related = "country/$country" }
        val where = if (country.isNotEmpty()) "regions in $country" else scope
        line("=== recent internet outages ($where, last ${hours}h) ===")
        val data = iodaOutages(scope, from, until, limit, related)
        if (data == null) { err("could not reach IODA"); return@NativeTool }
        val rows = data.optJSONArray("data")
        if (rows == null || rows.length() == 0) {
            line("No notable outages reported in this window.")
            result("no outages"); return@NativeTool
        }
        val outRows = ArrayList<List<String>>()
        data class Ent(val name: String, val code: String, val score: Double, val cnt: Int)
        val ents = ArrayList<Ent>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val ent = row.optJSONObject("entity")
            val name = ent?.optString("name", "?") ?: "?"
            val code = ent?.optString("code", "") ?: ""
            val score = row.optJSONObject("scores")?.optDouble("overall", 0.0) ?: 0.0
            val cnt = row.optInt("event_cnt", 0)
            val tag = if (code.isNotBlank() && code != name) " ($code)" else ""
            line(String.format(java.util.Locale.US,
                "%2d. %s%s: %d event%s, score %,.0f",
                i + 1, name, tag, cnt, if (cnt != 1) "s" else "", score))
            outRows.add(listOf("$name$tag", "$cnt",
                String.format(java.util.Locale.US, "%,.0f", score)))
            ents.add(Ent(name, code, score, cnt))
        }
        line("")
        line("Higher score means more disruption. Source: IODA (Georgia Tech).")
        val top = ents.maxOfOrNull { it.score } ?: 0.0
        fun tone(s: Double): String = when {
            top <= 0 -> ""
            s / top >= 0.5 -> "bad"
            s / top >= 0.15 -> "warn"
            else -> ""
        }
        val tones = ents.map { tone(it.score) }
        fun compact(n: Double): String = when {
            n >= 1e9 -> String.format(java.util.Locale.US, "%.1fB", n / 1e9).replace(".0B", "B")
            n >= 1e6 -> String.format(java.util.Locale.US, "%.0fM", n / 1e6)
            n >= 1e3 -> String.format(java.util.Locale.US, "%.0fK", n / 1e3)
            else -> String.format(java.util.Locale.US, "%.0f", n)
        }
        val worst = ents.maxByOrNull { it.score }
        if (scope == "country" && country.isEmpty()) {
            // A world map reads better than a table for the worldwide country list.
            // Entries whose country we cannot place still appear in the table view.
            val markers = ents.mapNotNull { e ->
                com.hi3.nettools.data.GeoAtlas.centroid(e.code)?.let { (lat, lon) ->
                    vMarker(lat, lon, e.name, e.score, tone(e.score), e.code)
                }
            }
            val headline = worst?.let {
                "Worst: ${it.name} (${compact(it.score)}). " +
                    "${ents.size} countries affected in the last ${hours}h."
            } ?: ""
            resultView("${rows.length()} affected country(s)",
                vStats(vStat("Affected countries", ents.size), vStat("On map", markers.size)),
                vGeoMap("Outages worldwide (last ${hours}h)", markers,
                    listOf("Name", "Events", "Score"), outRows, tones, headline),
            )
        } else {
            val label = if (country.isNotEmpty()) "regions in $country" else "${scope}s"
            val title = if (country.isNotEmpty()) "Most disrupted regions in $country (last ${hours}h)"
                        else "Most disrupted (last ${hours}h)"
            resultView("${rows.length()} affected $label",
                vStats(vStat("Affected $label", rows.length())),
                vTable(listOf("Name", "Events", "Score"), outRows, title = title, tones = tones),
            )
        }
    }

    private fun netwatch() = NativeTool(
        spec = tool("netwatch", "Network Watch", "discovery", "active",
            "Watch a subnet and alert when devices join or leave.",
            doc = "Repeatedly sweeps a subnet and reports each change: a host that appears " +
                "(joined) or stops answering (left). Good for seeing who is on a network over " +
                "time, or catching a new device the moment it connects. Keeps running until " +
                "you stop it; the first sweep is the baseline.",
            params = listOf(
                p("cidr", required = true, help = "Subnet to watch.", ph = "192.168.1.0/24"),
                p("interval", "int", default = "30", help = "Seconds between sweeps."),
                p("timeout_ms", "int", default = "600", help = "Per-host timeout."),
            )),
    ) { pr ->
        val cidr = pr["cidr"].orEmpty()
        if (cidr.isBlank()) { err("cidr is required"); return@NativeTool }
        val hosts = runCatching { cidrHosts(cidr, cap = 1024) }.getOrElse {
            err(it.message ?: "bad CIDR"); return@NativeTool }
        val interval = (pr["interval"]?.toIntOrNull() ?: 30).coerceAtLeast(5)
        val timeout = pr["timeout_ms"]?.toIntOrNull() ?: 600
        line("watching $cidr (${hosts.size} hosts), every ${interval}s. Stop to end.")
        var known = emptySet<String>()
        var first = true
        // Accumulated change log, newest first, for the structured view.
        val changeRows = ArrayList<List<String>>()
        val changeTones = ArrayList<String>()
        // Per-host presence across sweeps (ordered by first appearance), for the timeline.
        val presence = LinkedHashMap<String, MutableList<Boolean>>()
        var sweepCount = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val live = sweep(hosts, timeout).toSet()
            sweepCount++
            live.forEach { ip -> if (ip !in presence) presence[ip] = MutableList(sweepCount - 1) { false } }
            presence.forEach { (ip, cells) ->
                cells.add(ip in live); if (cells.size > 60) cells.removeAt(0)
            }
            if (first) {
                live.sortedBy { ipKey(it) }.forEach { line("  baseline: $it") }
                line("· baseline is ${live.size} host(s)")
                first = false
            } else {
                (live - known).sortedBy { ipKey(it) }.forEach {
                    line("+ ${nowHms()}  $it joined")
                    changeRows.add(0, listOf(nowHms(), it, "joined")); changeTones.add(0, "good")
                }
                (known - live).sortedBy { ipKey(it) }.forEach {
                    line("- ${nowHms()}  $it left")
                    changeRows.add(0, listOf(nowHms(), it, "left")); changeTones.add(0, "bad")
                }
            }
            known = live
            val shown = changeRows.take(50)
            val span = minOf(sweepCount, 60)
            val tlRows = presence.entries.sortedBy { ipKey(it.key) }.take(60).map { (ip, cells) ->
                vPresence(ip, cells, cells.lastOrNull() ?: false)
            }
            resultView("${live.size} up, ${changeRows.size} change(s)",
                vStats(vStat("Hosts up", live.size), vStat("Changes", changeRows.size)),
                vTimeline("Presence (last $span sweep${if (span == 1) "" else "s"})", tlRows, span),
                vTable(listOf("Time", "Host", "Event"), shown,
                    title = "Changes (newest first)", ipCol = 1,
                    tones = changeTones.take(50)))
            delay(interval * 1000L)
        }
        @Suppress("UNREACHABLE_CODE") Unit
    }

    private fun wifi() = NativeTool(
        spec = tool("wifi", "Wi-Fi Scan", "discovery", "safe",
            "List nearby Wi-Fi networks: SSID, signal, channel, security.",
            doc = "Scans for Wi-Fi access points in range and lists each one's SSID, signal " +
                "(dBm), channel, and security. Native via Android's Wi-Fi scanner. It needs " +
                "location permission (Android ties Wi-Fi scan results to location) and Wi-Fi " +
                "on. Handy for spotting rogue APs, channel congestion, and open networks.",
            params = listOf()),
    ) { _ ->
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm == null) { err("Wi-Fi service unavailable"); return@NativeTool }
        val fine = context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
        if (fine != PackageManager.PERMISSION_GRANTED) {
            err("location permission not granted. Open this tool's screen to grant it, " +
                "then run again (Android requires it for Wi-Fi scans)")
            return@NativeTool
        }
        if (!wm.isWifiEnabled) { err("Wi-Fi is off. Turn it on to scan"); return@NativeTool }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
        val locationOn = lm != null && runCatching {
            lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) ||
                lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
        }.getOrDefault(false)
        if (!locationOn) {
            err("Location is off. Android only returns Wi-Fi scans when Location services are on.")
            return@NativeTool
        }
        // Trigger a fresh scan, then wait briefly for results (startScan is async + throttled).
        line("scanning …")
        @Suppress("DEPRECATION") runCatching { wm.startScan() }
        @Suppress("DEPRECATION") var results = wm.scanResults
        val deadline = System.currentTimeMillis() + 10_000
        while (results.isEmpty() && System.currentTimeMillis() < deadline) {
            delay(700)
            currentCoroutineContext().ensureActive()
            @Suppress("DEPRECATION") val r = wm.scanResults
            results = r
        }
        if (results.isEmpty()) {
            line("; no networks found (Android rate-limits scans; wait ~30s and retry)")
            result("0"); return@NativeTool
        }
        line("SSID\tCHAN\tSIGNAL\tSECURITY\tBSSID")
        results.sortedByDescending { it.level }.forEach { r ->
            @Suppress("DEPRECATION") val ssid = r.SSID.ifBlank { "(hidden)" }
            @Suppress("DEPRECATION") val caps = r.capabilities
            val sec = when {
                caps.contains("WPA3") -> "WPA3"; caps.contains("WPA2") -> "WPA2"
                caps.contains("WPA") -> "WPA"; caps.contains("WEP") -> "WEP"
                else -> "open"
            }
            line("$ssid\t${channelOf(r.frequency)}\t${r.level} dBm\t$sec\t${r.BSSID}")
        }
        result("${results.size} AP(s)")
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
        val hdrRows = ArrayList<List<String>>()
        c.headerFields.forEach { (k, v) ->
            if (k != null) { line("$k: ${v.joinToString(", ")}"); hdrRows.add(listOf(k, v.joinToString(", "))) }
        }
        if (method != "HEAD") line("[body $bodyLen bytes]")
        c.disconnect()
        val statusTone = when (status / 100) { 2 -> "good"; 3 -> "warn"; else -> "bad" }
        val blocks = ArrayList<JSONObject>()
        blocks.add(vStats(
            vStat("Status", "$status", statusTone),
            vStat("Time", "${"%.0f".format(elapsedMs)} ms"),
            vStat("Size", if (method == "HEAD") "-" else "$bodyLen B"),
        ))
        if (chain.isNotEmpty())
            blocks.add(vTable(listOf("Code", "Redirect to"),
                chain.map { listOf("${it.first}", it.second) }, title = "Redirects"))
        blocks.add(vTable(listOf("Header", "Value"), hdrRows, title = "Response headers"))
        resultView("$status in ${"%.0f".format(elapsedMs)} ms", *blocks.toTypedArray())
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

        val daysTone = if (daysLeft < 0) "bad" else if (daysLeft < 30) "warn" else "good"
        val trustTone = if (trusted) "good" else "bad"
        val tlsFields = mutableListOf(
            vField("Subject", cn(cert.subjectX500Principal.name)),
            vField("Issuer", cn(cert.issuerX500Principal.name)),
            vField("Protocol", "$proto  $cipher"),
            vField("Valid from", fmt.format(cert.notBefore)),
            vField("Valid to", fmt.format(cert.notAfter)),
            vField("Days left", daysLeft, daysTone),
        )
        if (sans.isNotEmpty()) tlsFields.add(vField("SANs", sans.joinToString(", ")))
        tlsFields.add(vField("Trusted", if (trusted) "yes" else "NO", trustTone))
        // Expiry gauge: days-to-expiry on a 90-day track, red under 14, amber under 30.
        val expiryCaption = when {
            daysLeft < 0 -> "Expired ${-daysLeft} days ago."
            daysLeft == 0L -> "Expires today."
            else -> "$daysLeft days until expiry."
        }
        val gaugeVal = daysLeft.coerceIn(0, 90)
        resultView("$proto, ${if (trusted) "trusted" else "untrusted"}",
            vStats(
                vStat("Protocol", proto),
                vStat("Days left", daysLeft, daysTone),
                vStat("Trusted", if (trusted) "yes" else "no", trustTone),
            ),
            vGauge("Certificate expiry", gaugeVal, 90,
                listOf(vZone(14, "bad"), vZone(30, "warn"), vZone(90, "good")),
                caption = expiryCaption, title = "TLS validity"),
            vCard("Certificate", tlsFields),
        )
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

    private fun subnetCalc() = NativeTool(
        spec = tool("subnet", "Subnet Calculator", "discovery", "safe",
            "Work out the network, host range, mask, and splits for a CIDR.",
            doc = "Offline IPv4 subnet math. Give a CIDR like 10.0.8.0/22 and it reports the " +
                "network and broadcast addresses, the usable host range and count, the subnet " +
                "mask and wildcard, and a binary view. Set 'split' to a longer prefix to divide " +
                "the block into equal subnets. Nothing leaves the device.",
            params = listOf(
                p("cidr", required = true, help = "Network in CIDR notation.", ph = "10.0.8.0/22"),
                p("split", "int", help = "Split into subnets of this prefix.", ph = "24"),
            )),
    ) { pr ->
        val raw = pr["cidr"].orEmpty().trim()
        val m = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})(?:/(\d{1,2}))?$""").find(raw)
        if (m == null) { err("enter a CIDR like 10.0.8.0/22"); return@NativeTool }
        val octs = (1..4).map { m.groupValues[it].toInt() }
        if (octs.any { it > 255 }) { err("each octet must be 0-255"); return@NativeTool }
        val prefix = m.groupValues[5].ifBlank { "32" }.toInt()
        if (prefix > 32) { err("prefix must be 0-32"); return@NativeTool }
        val ip = octs.fold(0L) { acc, o -> (acc shl 8) or o.toLong() }
        val mask = if (prefix == 0) 0L else (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val network = ip and mask
        val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
        val wildcard = mask.inv() and 0xFFFFFFFFL
        fun s(a: Long) = "${(a shr 24) and 0xff}.${(a shr 16) and 0xff}.${(a shr 8) and 0xff}.${a and 0xff}"
        fun bin(a: Long) = (3 downTo 0).joinToString(".") {
            ((a shr (it * 8)) and 0xff).toString(2).padStart(8, '0')
        }
        val total = 1L shl (32 - prefix)
        val usable = if (prefix >= 31) total else total - 2
        val firstHost = if (prefix >= 31) network else network + 1
        val lastHost = if (prefix >= 31) broadcast else broadcast - 1
        val cidr = "${s(network)}/$prefix"
        line("network   $cidr")
        line("netmask   ${s(mask)}")
        line("wildcard  ${s(wildcard)}")
        line("broadcast ${s(broadcast)}")
        line("range     ${s(firstHost)} - ${s(lastHost)}  ($usable usable)")
        line("")
        line("binary")
        line("  ip   ${bin(ip)}")
        line("  mask ${bin(mask)}")
        line("  net  ${bin(network)}")
        val blocks = ArrayList<JSONObject>()
        blocks.add(vStats(
            vStat("Usable hosts", usable),
            vStat("Prefix", "/$prefix"),
            vStat("Addresses", total),
        ))
        blocks.add(vCard("Subnet $cidr", listOf(
            vField("Network", s(network)),
            vField("Usable range", if (usable > 0) "${s(firstHost)} - ${s(lastHost)}" else "none"),
            vField("Broadcast", s(broadcast)),
            vField("Subnet mask", s(mask)),
            vField("Wildcard", s(wildcard)),
            vField("Host bits", "${32 - prefix}"),
        )))
        val splitPrefix = pr["split"]?.trim()?.toIntOrNull()
        if (splitPrefix != null) {
            if (splitPrefix < prefix || splitPrefix > 32) {
                line(""); line("; split prefix must be between $prefix and 32")
            } else {
                val subCount = 1L shl (splitPrefix - prefix)
                val step = 1L shl (32 - splitPrefix)
                val cap = 256L
                val shown = minOf(subCount, cap)
                val rows = ArrayList<List<String>>()
                for (i in 0 until shown) {
                    val subNet = network + i * step
                    val subBc = subNet or (step - 1)
                    val subUsable = if (splitPrefix >= 31) step else step - 2
                    val lo = if (splitPrefix >= 31) subNet else subNet + 1
                    val hi = if (splitPrefix >= 31) subBc else subBc - 1
                    rows.add(listOf("${s(subNet)}/$splitPrefix",
                        if (subUsable > 0) "${s(lo)} - ${s(hi)}" else "-", s(subBc)))
                }
                val title = "Split into $subCount /$splitPrefix subnets" +
                    if (subCount > cap) " (first $cap shown)" else ""
                blocks.add(vTable(listOf("Subnet", "Usable range", "Broadcast"), rows,
                    title = title, ipCol = 0))
            }
        }
        resultView("$cidr: $usable usable host(s)", *blocks.toTypedArray())
    }

    private fun dhcpInspect() = NativeTool(
        spec = tool("dhcp", "DHCP Lease", "discovery", "safe",
            "Show the DHCP lease this device holds: server, gateway, DNS, mask, lease.",
            doc = "Reads the active DHCP lease the device obtained over Wi-Fi: the DHCP server " +
                "address, the assigned IP, gateway, DNS servers, subnet mask, and lease time. " +
                "Useful for spotting a wrong gateway or an unexpected DHCP server. Reads " +
                "Android's own lease state, so it reports only on a Wi-Fi link and needs no root.",
            params = listOf()),
    ) { _ ->
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        val d = wifi?.dhcpInfo
        if (d == null || (d.ipAddress == 0 && d.gateway == 0 && d.serverAddress == 0)) {
            err("no DHCP lease found. Connect to Wi-Fi; cellular links do not expose a lease.")
            return@NativeTool
        }
        fun f(a: Int) = "${a and 0xff}.${(a shr 8) and 0xff}.${(a shr 16) and 0xff}.${(a shr 24) and 0xff}"
        val ip = f(d.ipAddress); val gw = f(d.gateway); val server = f(d.serverAddress)
        val mask = f(d.netmask); val dns1 = f(d.dns1); val dns2 = f(d.dns2)
        val dnsList = listOf(dns1, dns2).filter { it != "0.0.0.0" }
        val lease = d.leaseDuration
        line("assigned IP  $ip")
        line("DHCP server  $server")
        line("gateway      $gw")
        line("subnet mask  $mask")
        line("dns          ${dnsList.joinToString(", ").ifBlank { "-" }}")
        line("lease        ${humanSecs(lease)}")
        val fields = mutableListOf(
            vField("Assigned IP", ip),
            vField("DHCP server", server),
            vField("Gateway", gw),
            vField("Subnet mask", mask),
            vField("DNS", dnsList.joinToString(", ").ifBlank { "-" }),
            vField("Lease time", humanSecs(lease)),
        )
        val blocks = ArrayList<JSONObject>()
        blocks.add(vCard("DHCP lease", fields))
        if (server != "0.0.0.0" && gw != "0.0.0.0" && server != gw) {
            blocks.add(vChips("Note", listOf(
                vChip("DHCP server is not the gateway", "warn")),
                subtitle = "Normal on many networks, but worth a look if you expected one box."))
        }
        resultView("lease from $server, assigned $ip", *blocks.toTypedArray())
    }

    private fun reachMatrix() = NativeTool(
        spec = tool("reach", "Reachability", "discovery", "active",
            "Test TCP reachability to a list of host:port targets at once.",
            doc = "Opens a TCP connection to each target and reports reachable or not, with the " +
                "connect time. Targets are one per line or comma separated, each a bare 'host' " +
                "or 'host:port'. A bare host uses the default port. Native, no root.",
            params = listOf(
                p("targets", required = true, help = "Hosts or host:port, one per line.",
                    ph = "10.0.8.1:443\n10.0.8.1:22\nexample.com:80"),
                p("port", "int", default = "80", help = "Default port when a target omits one."),
                p("timeout", "int", default = "3000", help = "Connect timeout per target (ms)."),
            )),
    ) { pr ->
        val defPort = pr["port"]?.toIntOrNull() ?: 80
        val timeout = pr["timeout"]?.toIntOrNull() ?: 3000
        val items = splitList(pr["targets"].orEmpty()).distinct()
        if (items.isEmpty()) { err("enter at least one target"); return@NativeTool }
        line("testing ${items.size} target(s), ${timeout}ms timeout")
        data class Res(val host: String, val port: Int, val ok: Boolean, val ms: Long)
        val results = coroutineScope {
            items.map { t ->
                async(Dispatchers.IO) {
                    val idx = t.lastIndexOf(':')
                    val (h, pt) = if (idx > 0 && t.substring(idx + 1).toIntOrNull() != null)
                        Pair(t.substring(0, idx), t.substring(idx + 1).toInt()) else Pair(t, defPort)
                    val start = System.nanoTime()
                    val ok = tcpReachable(h, pt, timeout)
                    Res(h, pt, ok, (System.nanoTime() - start) / 1_000_000)
                }
            }.map { it.await() }
        }
        results.forEach { line("${if (it.ok) "[ok]" else "[--]"} ${it.host}:${it.port}  ${it.ms}ms") }
        val okCount = results.count { it.ok }
        val rows = results.map {
            listOf(it.host, "${it.port}", if (it.ok) "reachable" else "no route",
                if (it.ok) "${it.ms} ms" else "-")
        }
        val tones = results.map { if (it.ok) "good" else "bad" }
        resultView("$okCount of ${results.size} reachable",
            vStats(
                vStat("Reachable", okCount, if (okCount == results.size) "good" else ""),
                vStat("Unreachable", results.size - okCount,
                    if (okCount < results.size) "bad" else ""),
                vStat("Targets", results.size),
            ),
            vTable(listOf("Host", "Port", "State", "Time"), rows, title = "Reachability", tones = tones))
    }

    private fun throughput() = NativeTool(
        spec = tool("iperf", "Throughput", "diagnostics", "active",
            "Measure raw TCP throughput to a listener, up or down.",
            doc = "Opens a TCP connection to a host and measures throughput for a few seconds, " +
                "either sending ('upload') or receiving ('download'). Point it at any plain TCP " +
                "listener: for an upload test run 'nc -l 5201 >/dev/null' on the far end, for a " +
                "download test run 'nc -l 5201 </dev/zero'. It reports the average and peak " +
                "rate, bytes transferred, and a per-interval series. Native, no root. This is a " +
                "raw TCP stream, not the full iperf3 control protocol, so it works against a " +
                "simple listener rather than an 'iperf3 -s' server.",
            params = listOf(
                p("host", required = true, help = "Far-end IP or hostname.", ph = "10.0.8.50"),
                p("port", "int", default = "5201", help = "TCP port of the listener."),
                p("direction", "choice", default = "download",
                    choices = listOf("download", "upload"), help = "Receive or send."),
                p("seconds", "int", default = "5", help = "Test duration (1-30)."),
            )),
    ) { pr ->
        val host = pr["host"].orEmpty().trim()
        if (host.isBlank()) { err("host is required"); return@NativeTool }
        val port = pr["port"]?.toIntOrNull() ?: 5201
        val dir = pr["direction"]?.ifBlank { "download" } ?: "download"
        val secs = (pr["seconds"]?.toIntOrNull() ?: 5).coerceIn(1, 30)
        val durNanos = secs * 1_000_000_000L
        line("connecting to $host:$port …")
        try {
            Socket().use { sock ->
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(host, port), 5000)
                line("connected, $dir for ${secs}s")
                val buf = ByteArray(65536)
                var total = 0L; var lastTotal = 0L
                val samples = ArrayList<Double>()
                val start = System.nanoTime(); var lastMark = start
                if (dir == "upload") {
                    java.util.Random().nextBytes(buf)
                    val os = sock.getOutputStream()
                    while (System.nanoTime() - start < durNanos) {
                        os.write(buf); total += buf.size
                        val now = System.nanoTime()
                        if (now - lastMark >= 500_000_000L) {
                            val mbps = (total - lastTotal) * 8.0 / ((now - lastMark) / 1e9) / 1e6
                            samples.add(mbps); line("${"%.1f".format(mbps)} Mbps")
                            lastMark = now; lastTotal = total
                        }
                        currentCoroutineContext().ensureActive()
                    }
                    os.flush()
                } else {
                    runCatching {
                        sock.getOutputStream().apply { write("GET\n".toByteArray()); flush() }
                    }
                    val ins = sock.getInputStream()
                    while (System.nanoTime() - start < durNanos) {
                        val n = ins.read(buf); if (n < 0) break
                        total += n
                        val now = System.nanoTime()
                        if (now - lastMark >= 500_000_000L) {
                            val mbps = (total - lastTotal) * 8.0 / ((now - lastMark) / 1e9) / 1e6
                            samples.add(mbps); line("${"%.1f".format(mbps)} Mbps")
                            lastMark = now; lastTotal = total
                        }
                        currentCoroutineContext().ensureActive()
                    }
                }
                val elapsed = (System.nanoTime() - start) / 1e9
                if (total == 0L) {
                    err("connected but moved no data. For download run 'nc -l $port </dev/zero'; " +
                        "for upload run 'nc -l $port >/dev/null'.")
                    return@NativeTool
                }
                val avg = total * 8.0 / elapsed / 1e6
                val peak = samples.maxOrNull() ?: avg
                val gmax = maxOf(10.0, Math.ceil(peak / 10.0) * 10.0)
                resultView("avg ${"%.1f".format(avg)} Mbps $dir",
                    vGauge("Mbps", (avg * 10).toLong() / 10.0, gmax,
                        listOf(vZone(gmax, "good")),
                        caption = "average over ${"%.1f".format(elapsed)}s",
                        title = "Throughput (${dir})"),
                    vStats(
                        vStat("Average", "${"%.1f".format(avg)} Mbps"),
                        vStat("Peak", "${"%.1f".format(peak)} Mbps"),
                        vStat("Transferred", humanBytes(total)),
                        vStat("Duration", "${"%.1f".format(elapsed)}s"),
                    ),
                    vSpark("Rate per 0.5s (Mbps)", samples, caption = "instantaneous throughput"))
            }
        } catch (e: java.net.SocketTimeoutException) {
            err("could not connect to $host:$port within 5s. Is a listener running there?")
        } catch (e: Exception) {
            err("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun snmpBrowse() = NativeTool(
        spec = tool("snmp", "SNMP Browser", "mapping", "active",
            "Poll a device over SNMP for system info, interfaces, or any OID subtree.",
            doc = "Queries a device with SNMP v1 or v2c over UDP 161. 'system' reads the system " +
                "group (description, uptime, name, contact, location). 'interfaces' walks the " +
                "interface table (name, status, speed). 'walk' returns every value under a base " +
                "OID, and 'get' reads a single OID. Set the read community (default 'public'). " +
                "Native, no root. SNMP v1 and v2c send the community in clear text, so treat it " +
                "as low-trust.",
            params = listOf(
                p("host", required = true, help = "Device IP or hostname.", ph = "10.0.8.1"),
                p("mode", "choice", default = "system",
                    choices = listOf("system", "interfaces", "walk", "get"),
                    help = "What to read."),
                p("community", default = "public", help = "SNMP read community."),
                p("version", "choice", default = "v2c", choices = listOf("v2c", "v1"),
                    help = "SNMP version."),
                p("oid", help = "Base OID for walk, or target OID for get.", ph = "1.3.6.1.2.1.1"),
                p("port", "int", default = "161", help = "UDP port."),
                p("timeout", "int", default = "3000", help = "Reply timeout per request (ms)."),
            )),
    ) { pr ->
        val host = pr["host"].orEmpty().trim()
        if (host.isBlank()) { err("host is required"); return@NativeTool }
        val mode = pr["mode"]?.ifBlank { "system" } ?: "system"
        val community = pr["community"]?.ifBlank { "public" } ?: "public"
        val ver = pr["version"]?.ifBlank { "v2c" } ?: "v2c"
        val v2c = ver != "v1"
        val port = pr["port"]?.toIntOrNull() ?: 161
        val timeout = pr["timeout"]?.toIntOrNull() ?: 3000
        line("snmp $ver $host:$port community=$community mode=$mode")
        try {
            when (mode) {
                "interfaces" -> {
                    val descr = Snmp.walk(host, community, v2c, "1.3.6.1.2.1.2.2.1.2", port, timeout, 64)
                    if (descr.isEmpty()) { err("no interfaces returned (check host and community)"); return@NativeTool }
                    val oper = Snmp.walk(host, community, v2c, "1.3.6.1.2.1.2.2.1.8", port, timeout, 64)
                        .associate { it.oid.substringAfterLast('.') to it.value }
                    val speed = Snmp.walk(host, community, v2c, "1.3.6.1.2.1.2.2.1.5", port, timeout, 64)
                        .associate { it.oid.substringAfterLast('.') to it.value }
                    val rows = ArrayList<List<String>>(); val tones = ArrayList<String>()
                    for (d in descr) {
                        val idx = d.oid.substringAfterLast('.')
                        val up = oper[idx] == "1"
                        val sp = speed[idx]?.toLongOrNull()?.let { fmtBps(it) } ?: "-"
                        rows.add(listOf(idx, d.value, if (up) "up" else "down", sp))
                        tones.add(if (up) "good" else "")
                        line("if$idx ${d.value}  ${if (up) "up" else "down"}  $sp")
                    }
                    val upCount = descr.count { oper[it.oid.substringAfterLast('.')] == "1" }
                    resultView("${descr.size} interfaces on $host",
                        vStats(vStat("Interfaces", descr.size), vStat("Up", upCount, "good")),
                        vTable(listOf("#", "Interface", "Status", "Speed"), rows,
                            title = "Interfaces", tones = tones))
                }
                "walk" -> {
                    val base = pr["oid"].orEmpty().trim().ifBlank { "1.3.6.1.2.1.1" }
                    val vbs = Snmp.walk(host, community, v2c, base, port, timeout, 200)
                    if (vbs.isEmpty()) { err("no values under $base (check host and community)"); return@NativeTool }
                    vbs.forEach { line("${it.oid} = ${it.value.take(120)}") }
                    resultView("${vbs.size} value(s) under $base",
                        vTable(listOf("OID", "Value"), vbs.map { listOf(it.oid, it.value.take(160)) },
                            title = "Walk of $base"))
                }
                "get" -> {
                    val oid = pr["oid"].orEmpty().trim()
                    if (oid.isBlank()) { err("enter an OID to get, e.g. 1.3.6.1.2.1.1.5.0"); return@NativeTool }
                    val vbs = Snmp.get(host, community, v2c, listOf(oid), port, timeout)
                    if (vbs.isEmpty()) { err("no response"); return@NativeTool }
                    vbs.forEach { line("${it.oid} = ${it.value}") }
                    resultView("$oid = ${vbs[0].value}",
                        vCard("SNMP get  $host", vbs.map { vField(it.oid, it.value.ifBlank { "-" }) }))
                }
                else -> {
                    val names = listOf(
                        "sysDescr" to "1.3.6.1.2.1.1.1.0",
                        "sysObjectID" to "1.3.6.1.2.1.1.2.0",
                        "sysUpTime" to "1.3.6.1.2.1.1.3.0",
                        "sysContact" to "1.3.6.1.2.1.1.4.0",
                        "sysName" to "1.3.6.1.2.1.1.5.0",
                        "sysLocation" to "1.3.6.1.2.1.1.6.0",
                    )
                    val vbs = Snmp.get(host, community, v2c, names.map { it.second }, port, timeout)
                    if (vbs.isEmpty()) { err("no response (check host, community, and that UDP 161 is open)"); return@NativeTool }
                    val byOid = vbs.associateBy { it.oid }
                    names.forEach { (label, oid) -> line("$label = ${byOid[oid]?.value ?: "-"}") }
                    resultView("system group from $host",
                        vCard("SNMP system  $host", names.map { (label, oid) ->
                            vField(label, byOid[oid]?.value?.ifBlank { "-" } ?: "-")
                        }))
                }
            }
        } catch (e: java.net.SocketTimeoutException) {
            err("timed out. The host may not run SNMP, the community may be wrong, or UDP 161 is filtered.")
        } catch (e: Exception) {
            err("${e.javaClass.simpleName}: ${e.message}")
        }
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
            err("no Anthropic API key: set it in Settings (AI assessment)"); return@NativeTool
        }
        var findings = pr["findings"].orEmpty().trim()
        val target = pr["target"].orEmpty().trim()
        if (findings.isBlank() && target.isNotBlank()) {
            line("; no findings given: quick-sweeping $target first")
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

    /** Like [sweep], but invokes [onFound] for each live host the moment it answers,
     *  so a caller can stream results as the sweep runs. Returns them sorted. */
    private suspend fun sweepStreaming(
        ips: List<String>, timeout: Int, onFound: suspend (String) -> Unit,
    ): List<String> = coroutineScope {
        val found = java.util.Collections.synchronizedList(ArrayList<String>())
        val ch = Channel<String>(Channel.UNLIMITED)
        launch {
            val sem = Semaphore(128)
            coroutineScope {
                ips.forEach { ip ->
                    launch {
                        sem.withPermit {
                            currentCoroutineContext().ensureActive()
                            val addr = InetAddress.getByName(ip)
                            val up = runCatching { addr.isReachable(timeout) }.getOrDefault(false) ||
                                tcpOpen(addr, 80, timeout) || tcpOpen(addr, 443, timeout) ||
                                tcpOpen(addr, 22, timeout)
                            if (up) ch.send(ip)
                        }
                    }
                }
            }
            ch.close()
        }
        for (ip in ch) { found.add(ip); onFound(ip) }
        found.sortedBy { ipKey(it) }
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

    /** The hop that answered at this TTL and the round-trip time in ms (-1 if the
     *  output had no timing), or null if nothing answered. */
    private suspend fun traceHop(target: String, ttl: Int): Pair<String, Double>? =
        withTimeoutOrNull(4000) {
            runCatching {
                val p = ProcessBuilder(pingBinary(), "-c", "1", "-W", "1", "-t", "$ttl", target)
                    .redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readText()
                p.waitFor()
                // "From 10.0.0.1 icmp_seq=1 Time to live exceeded" or final "64 bytes from x:"
                val ip = Regex("""From (\d+\.\d+\.\d+\.\d+)""").find(out)?.groupValues?.get(1)
                    ?: Regex("""from (\d+\.\d+\.\d+\.\d+)""").find(out)?.groupValues?.get(1)
                val rtt = Regex("""time[=<]([\d.]+)""").find(out)?.groupValues?.get(1)?.toDoubleOrNull()
                if (ip != null) ip to (rtt ?: -1.0) else null
            }.getOrNull()
        }

    private fun isLanIp(ip: String): Boolean {
        val parts = ip.split(".").mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        val (a, b) = parts
        return a == 10 || a == 127 || (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) || (a == 100 && b in 64..127) ||
            (a == 169 && b == 254)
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

    /** Listen for mDNS/Bonjour announcements. Needs a multicast lock on Android. */
    private fun collectMdns(durationSec: Int): MdnsResult {
        val res = MdnsResult()
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wm?.createMulticastLock("hi3-mdns")?.also {
            it.setReferenceCounted(false); runCatching { it.acquire() }
        }
        try {
            val sock = MulticastSocket(null)
            sock.reuseAddress = true
            runCatching { sock.bind(InetSocketAddress(5353)) }
            sock.soTimeout = 500
            sock.use { s ->
                val group = InetAddress.getByName("224.0.0.251")
                runCatching { s.joinGroup(group) }
                val query = buildMdnsQuery(MDNS_TYPES)
                runCatching { s.send(DatagramPacket(query, query.size, group, 5353)) }
                val end = System.currentTimeMillis() + durationSec * 1000L
                val buf = ByteArray(9000)
                while (System.currentTimeMillis() < end) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        s.receive(pkt)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    } catch (_: Exception) {
                        break
                    }
                    parseMdns(buf, pkt.length, res)
                }
                runCatching { s.leaveGroup(group) }
            }
        } catch (_: Exception) {
            // multicast unavailable on this link; return whatever we have
        } finally {
            runCatching { lock?.release() }
        }
        return res
    }

    /** Send an SSDP M-SEARCH and collect the unicast replies. */
    private fun collectSsdp(durationSec: Int): List<SsdpDevice> {
        val msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n" +
            "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n").toByteArray()
        val seen = LinkedHashMap<String, SsdpDevice>()
        runCatching {
            DatagramSocket().use { sock ->
                sock.soTimeout = 500
                val dst = InetAddress.getByName("239.255.255.250")
                sock.send(DatagramPacket(msg, msg.size, dst, 1900))
                val end = System.currentTimeMillis() + durationSec * 1000L
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < end) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    val headers = String(buf, 0, pkt.length).split("\r\n").drop(1).mapNotNull {
                        val i = it.indexOf(':')
                        if (i > 0) it.substring(0, i).trim().uppercase() to it.substring(i + 1).trim()
                        else null
                    }.toMap()
                    val ip = pkt.address.hostAddress ?: continue
                    val d = seen.getOrPut(ip) { SsdpDevice(ip) }
                    if (d.server.isBlank()) d.server = headers["SERVER"] ?: ""
                    if (d.location.isBlank()) d.location = headers["LOCATION"] ?: ""
                    headers["ST"]?.let { d.st.add(it) }
                }
            }
        }
        return seen.values.toList()
    }

    // ---- native offensive tools (no root; socket/JSch based) ---------------

    private fun forgeLite() = NativeTool(
        spec = tool("forge", "Packet Forge", "packet", "offensive",
            "Send a crafted TCP or UDP payload to a host and show the reply.",
            doc = "Native, no root: opens a normal TCP connection (optionally sending a " +
                "payload) or sends a UDP datagram, then reports the response bytes and " +
                "timing. This is a connect-based probe, not raw packet injection. Raw TCP " +
                "flags (bare SYN/FIN/RST), ICMP, and a spoofed source need the network " +
                "engine (scapy/root). Authorized targets only.",
            params = listOf(
                p("target", required = true, ph = "192.168.1.10"),
                p("proto", "choice", default = "tcp", choices = listOf("tcp", "udp"),
                    help = "Transport."),
                p("port", "int", default = "80", help = "Destination port."),
                p("payload", default = "",
                    help = "Payload to send (text, \\r\\n escapes, or 0x-prefixed hex)."),
                p("count", "int", default = "1", help = "How many to send."),
                p("timeout_ms", "int", default = "3000", help = "Reply wait."),
            )),
    ) { pr ->
        val target = pr["target"].orEmpty()
        if (target.isBlank()) { err("target is required"); return@NativeTool }
        val addr = runCatching { InetAddress.getByName(target) }.getOrElse {
            err("cannot resolve $target"); return@NativeTool }
        val proto = pr["proto"]?.ifBlank { "tcp" } ?: "tcp"
        val port = pr["port"]?.toIntOrNull() ?: 80
        val timeout = pr["timeout_ms"]?.toIntOrNull() ?: 3000
        val count = (pr["count"]?.toIntOrNull() ?: 1).coerceIn(1, 100)
        val payload = decodePayload(pr["payload"].orEmpty())
        line("; forging $proto -> ${addr.hostAddress}:$port  x$count  (authorized targets only)")
        val rows = ArrayList<List<String>>()
        var ok = 0
        repeat(count) { i ->
            currentCoroutineContext().ensureActive()
            if (proto == "udp") {
                runCatching {
                    DatagramSocket().use { s ->
                        s.soTimeout = timeout
                        val send = if (payload.isEmpty()) ByteArray(1) else payload
                        s.send(DatagramPacket(send, send.size, addr, port))
                        val start = System.currentTimeMillis()
                        val buf = ByteArray(2048)
                        val resp = DatagramPacket(buf, buf.size)
                        try {
                            s.receive(resp)
                            val ms = System.currentTimeMillis() - start
                            ok++
                            line("#${i + 1} reply ${resp.length}B in ${ms}ms: ${previewBytes(buf, resp.length)}")
                            rows.add(listOf("${i + 1}", "reply", "${resp.length}B", "${ms}ms"))
                        } catch (e: java.net.SocketTimeoutException) {
                            line("#${i + 1} no reply (UDP is often silent when the port is open)")
                            rows.add(listOf("${i + 1}", "no reply", "-", "${timeout}ms"))
                        }
                    }
                }.onFailure {
                    line("#${i + 1} error: ${it.message}")
                    rows.add(listOf("${i + 1}", "error", "-", "-"))
                }
            } else {
                val s = Socket()
                val start = System.currentTimeMillis()
                try {
                    s.connect(InetSocketAddress(addr, port), timeout)
                    val connectMs = System.currentTimeMillis() - start
                    ok++
                    if (payload.isNotEmpty()) { s.getOutputStream().write(payload); s.getOutputStream().flush() }
                    s.soTimeout = timeout
                    val buf = ByteArray(2048)
                    val n = runCatching { s.getInputStream().read(buf) }.getOrDefault(-1)
                    val reply = if (n > 0) ", reply ${n}B: ${previewBytes(buf, n)}" else ""
                    line("#${i + 1} open in ${connectMs}ms$reply")
                    rows.add(listOf("${i + 1}", "open", "${connectMs}ms", if (n > 0) "${n}B" else "-"))
                } catch (e: Exception) {
                    line("#${i + 1} ${e.javaClass.simpleName}: closed or filtered")
                    rows.add(listOf("${i + 1}", "closed", "-", "-"))
                } finally { runCatching { s.close() } }
            }
        }
        resultView("$ok/$count got a response",
            vStats(vStat("Sent", count), vStat("Responses", ok, if (ok > 0) "good" else "")),
            vTable(listOf("#", "Result", "Connect", "Reply"), rows,
                title = "$proto ${addr.hostAddress}:$port"))
    }

    private fun bruteNative() = NativeTool(
        spec = tool("bruteforce", "Credential Brute", "exploit", "offensive",
            "Test credentials against SSH, FTP, or HTTP Basic, natively on-device.",
            doc = "Online credential testing from the device: SSH (via the bundled client), " +
                "FTP, and HTTP Basic auth. Give usernames and passwords as comma or newline " +
                "separated lists (or single values), and optionally add a short built-in " +
                "common-password list. Loud and active: authorized targets only, and it can " +
                "lock accounts. Large wordlists and RDP/SMB/VNC/Telnet need the network " +
                "engine (hydra).",
            params = listOf(
                p("target", required = true, ph = "192.168.1.10"),
                p("service", "choice", default = "ssh",
                    choices = listOf("ssh", "ftp", "http-basic"), help = "Service to test."),
                p("port", "int", default = "0", help = "Non-default port (0 = service default)."),
                p("users", default = "root", help = "Usernames: comma or newline separated."),
                p("passwords", default = "", help = "Passwords: comma or newline separated."),
                p("use_common", "bool", default = "false",
                    help = "Also try a short built-in common-password list."),
                p("path", default = "/", help = "http-basic: URL path to request."),
                p("stop_on_first", "bool", default = "true",
                    help = "Stop at the first valid pair."),
            )),
    ) { pr ->
        val target = pr["target"].orEmpty()
        if (target.isBlank()) { err("target is required"); return@NativeTool }
        val service = pr["service"]?.ifBlank { "ssh" } ?: "ssh"
        val users = splitList(pr["users"].orEmpty()).ifEmpty { listOf("root") }
        val pwList = splitList(pr["passwords"].orEmpty()).toMutableList()
        if (pr["use_common"] == "true")
            COMMON_PASSWORDS.forEach { if (it !in pwList) pwList.add(it) }
        if (pwList.isEmpty()) {
            err("provide at least one password, or enable the common-password list")
            return@NativeTool
        }
        val total = users.size * pwList.size
        if (total > 2000) {
            err("$total combinations exceed the on-device cap (2000); narrow the lists " +
                "or use the network engine (hydra)")
            return@NativeTool
        }
        val port = pr["port"]?.toIntOrNull()?.takeIf { it > 0 }
            ?: when (service) { "ssh" -> 22; "ftp" -> 21; else -> 80 }
        val stopFirst = pr["stop_on_first"] != "false"
        val path = pr["path"]?.ifBlank { "/" } ?: "/"
        line("; brute $service ${target}:$port  ${users.size} user(s) x ${pwList.size} pass " +
            "= $total  (loud and active: authorized targets only)")
        val found = ArrayList<Pair<String, String>>()
        var tried = 0
        outer@ for (u in users) {
            for (pw in pwList) {
                currentCoroutineContext().ensureActive()
                tried++
                val valid = when (service) {
                    "ssh" -> trySsh(target, port, u, pw)
                    "ftp" -> tryFtp(target, port, u, pw)
                    else -> tryHttpBasic(target, port, path, u, pw)
                }
                if (valid) {
                    line("  [+] VALID  $u : $pw")
                    found.add(u to pw)
                    if (stopFirst) break@outer
                }
            }
        }
        if (found.isEmpty()) line("; no valid credentials in $tried attempt(s)")
        resultView(
            if (found.isEmpty()) "no valid credentials ($tried tried)" else "${found.size} valid pair(s)",
            vStats(vStat("Tried", tried), vStat("Found", found.size, if (found.isNotEmpty()) "bad" else "good")),
            vTable(listOf("Username", "Password"), found.map { listOf(it.first, it.second) },
                title = "Valid credentials"))
    }

    private fun asnLookup() = NativeTool(
        spec = tool("asn", "ASN / BGP Lookup", "discovery", "safe",
            "Map an IP or domain to its ASN, AS name, prefix, country, and registry.",
            doc = "Looks up the autonomous system behind an address using Team Cymru's public " +
                "IP-to-ASN DNS service: the origin ASN, the covering BGP prefix, the country, " +
                "the registry, and the AS name. Give an IP, a domain (resolved first), or an " +
                "AS number like AS15169 (for just the AS name). Needs internet, no key, no root.",
            params = listOf(
                p("target", required = true, help = "IP, domain, or AS number.", ph = "8.8.8.8"),
                p("resolver", help = "DNS resolver to query (default: 8.8.8.8).", ph = "8.8.8.8"),
            )),
    ) { pr ->
        val target = pr["target"].orEmpty().trim()
        if (target.isBlank()) { err("target is required"); return@NativeTool }
        val resolver = pr["resolver"]?.ifBlank { null } ?: "8.8.8.8"

        val asOnly = Regex("^(?i)AS?(\\d+)$").find(target)?.groupValues?.get(1)?.toIntOrNull()
        if (asOnly != null) {
            line("; AS$asOnly via Team Cymru")
            val name = cymruAsName(resolver, asOnly)
            line("AS$asOnly  ${name.ifBlank { "(no name)" }}")
            resultView("AS$asOnly ${name.take(40)}",
                vStats(vStat("ASN", "AS$asOnly")),
                vCard("AS$asOnly", listOf(vField("AS name", name.ifBlank { "?" }))))
            return@NativeTool
        }

        val ip = if (isIpv4(target)) target else {
            val a = runCatching { InetAddress.getByName(target).hostAddress }.getOrNull()
            if (a.isNullOrBlank()) { err("cannot resolve $target"); return@NativeTool }
            line("; $target -> $a"); a
        }
        if (!isIpv4(ip)) { err("ASN lookup needs an IPv4 address (got $ip)"); return@NativeTool }
        line("; origin lookup for $ip via Team Cymru")
        val rev = ip.split(".").reversed().joinToString(".")
        val txt = runCatching { DnsClient.query(resolver, "$rev.origin.asn.cymru.com", "TXT") }
            .getOrElse { err("${it.javaClass.simpleName}: ${it.message}"); return@NativeTool }
        if (txt.isEmpty()) { line("; no ASN data for $ip"); result("no data"); return@NativeTool }
        // "15169 | 8.8.8.0/24 | US | arin | 2000-03-30"
        val f = txt.first().trim().trim('"').split("|").map { it.trim() }
        val origin = f.getOrElse(0) { "" }
        val prefix = f.getOrElse(1) { "" }
        val cc = f.getOrElse(2) { "" }
        val reg = f.getOrElse(3) { "" }
        val alloc = f.getOrElse(4) { "" }
        val firstAsn = origin.split(" ", ",").firstOrNull()?.toIntOrNull()
        val asName = firstAsn?.let { cymruAsName(resolver, it) } ?: ""
        line("ASN     : $origin  $asName")
        line("prefix  : $prefix")
        line("country : $cc   registry: $reg   allocated: $alloc")
        resultView("AS$origin ${asName.take(40)}",
            vStats(vStat("ASN", "AS$origin"), vStat("Country", cc.ifBlank { "?" })),
            vCard(ip, listOf(
                vField("ASN", "AS$origin"),
                vField("AS name", asName.ifBlank { "?" }),
                vField("BGP prefix", prefix.ifBlank { "?" }),
                vField("Country", cc.ifBlank { "?" }),
                vField("Registry", reg.ifBlank { "?" }),
                vField("Allocated", alloc.ifBlank { "?" }),
            )))
    }

    /** Team Cymru AS-number to AS name: "15169 | US | arin | | GOOGLE, US" -> "GOOGLE, US". */
    private fun cymruAsName(resolver: String, asn: Int): String {
        val txt = runCatching { DnsClient.query(resolver, "AS$asn.asn.cymru.com", "TXT") }
            .getOrNull().orEmpty()
        if (txt.isEmpty()) return ""
        return txt.first().trim().trim('"').split("|").map { it.trim() }.getOrElse(4) { "" }
    }

    private fun ripeLookingGlass() = NativeTool(
        spec = tool("ripe", "RIPE Looking Glass", "discovery", "safe",
            "BGP routing for an IP, prefix, or ASN from RIPE's RIS route collectors.",
            doc = "Queries RIPEstat (RIPE NCC's public data API) for the BGP routing the RIS " +
                "route collectors see: the covering prefix and its holder, the origin AS, how " +
                "widely it is announced, and a sample of collectors with the AS paths they " +
                "observe. Give an IP, a prefix like 8.8.8.0/24, or an AS number. Needs " +
                "internet, no key, no root.",
            params = listOf(
                p("resource", required = true, help = "IP, prefix, or AS number.", ph = "8.8.8.8"),
                p("peers", "int", default = "10", help = "Max route-collector peers to list."),
            )),
    ) { pr ->
        val resource = pr["resource"].orEmpty().trim()
        if (resource.isBlank()) { err("resource is required"); return@NativeTool }
        val maxPeers = (pr["peers"]?.toIntOrNull() ?: 10).coerceIn(1, 50)
        val isAsn = Regex("^(?i)AS?\\d+$").matches(resource)
        line("; RIPEstat $resource")

        if (isAsn) {
            val asn = resource.replace(Regex("(?i)AS"), "")
            val ov = ripeStat("as-overview", "AS$asn")?.optJSONObject("data")
                ?: run { err("RIPEstat request failed"); return@NativeTool }
            val holder = ov.optString("holder")
            val announced = ov.optBoolean("announced")
            val rs = ripeStat("routing-status", "AS$asn")?.optJSONObject("data")
            val v4 = rs?.optJSONObject("announced_space")?.optJSONObject("v4")?.optInt("prefixes") ?: 0
            val v6 = rs?.optJSONObject("announced_space")?.optJSONObject("v6")?.optInt("prefixes") ?: 0
            val neighbours = rs?.optInt("observed_neighbours") ?: 0
            line("AS$asn  $holder   announced=$announced")
            line("announced prefixes: v4=$v4  v6=$v6   observed neighbours: $neighbours")
            resultView("AS$asn ${holder.take(40)}",
                vStats(
                    vStat("ASN", "AS$asn"),
                    vStat("Announced", if (announced) "yes" else "no", if (announced) "good" else "warn"),
                    vStat("v4 prefixes", v4),
                    vStat("Neighbours", neighbours),
                ),
                vCard("AS$asn", listOf(
                    vField("Holder", holder.ifBlank { "?" }),
                    vField("IPv4 prefixes", v4),
                    vField("IPv6 prefixes", v6),
                    vField("Observed neighbours", neighbours),
                )))
            return@NativeTool
        }

        val po = ripeStat("prefix-overview", resource)?.optJSONObject("data")
            ?: run { err("RIPEstat request failed"); return@NativeTool }
        val prefix = po.optString("resource").ifBlank { resource }
        val announced = po.optBoolean("announced")
        val asns = po.optJSONArray("asns")
        val originList = buildList {
            if (asns != null) for (i in 0 until asns.length()) {
                val o = asns.optJSONObject(i) ?: continue
                add("AS${o.optInt("asn")} ${o.optString("holder")}".trim())
            }
        }
        line("prefix  : $prefix   announced=$announced")
        line("origin  : ${originList.joinToString("; ").ifBlank { "unknown" }}")

        // looking-glass: collectors and the AS paths they see.
        val lg = ripeStat("looking-glass", prefix)?.optJSONObject("data")
        val rrcs = lg?.optJSONArray("rrcs")
        val rows = mutableListOf<List<String>>()
        if (rrcs != null) {
            outer@ for (i in 0 until rrcs.length()) {
                val rrc = rrcs.optJSONObject(i) ?: continue
                val name = rrc.optString("rrc")
                val loc = rrc.optString("location")
                val peers = rrc.optJSONArray("peers") ?: continue
                for (j in 0 until peers.length()) {
                    val peer = peers.optJSONObject(j) ?: continue
                    val path = peer.optString("as_path")
                    rows.add(listOf(name, loc.take(22), path))
                    if (rows.size >= maxPeers) break@outer
                }
            }
        }
        rows.forEach { line("${it[0]}\t${it[1]}\t${it[2]}") }

        val blocks = mutableListOf(
            vStats(
                vStat("Prefix", prefix),
                vStat("Announced", if (announced) "yes" else "no", if (announced) "good" else "warn"),
                vStat("Origin AS", originList.firstOrNull()?.substringBefore(" ") ?: "?"),
                vStat("RIS peers", rows.size),
            ),
            vCard(prefix, listOf(
                vField("Announced", if (announced) "yes" else "no"),
                vField("Origin", originList.joinToString(", ").ifBlank { "?" }),
            )),
        )
        if (rows.isNotEmpty())
            blocks.add(vTable(listOf("Collector", "Location", "AS path"), rows,
                title = "AS paths seen by RIS"))
        resultView("$prefix, ${rows.size} peers", *blocks.toTypedArray())
    }

    private fun emailSecurity() = NativeTool(
        spec = tool("email", "Email Security", "discovery", "safe",
            "Check a domain's MX, SPF, and DMARC records for mail-security gaps.",
            doc = "Reads a domain's mail DNS and rates its anti-spoofing posture: the MX " +
                "hosts that receive its mail, the SPF record (TXT on the domain) and how " +
                "strict its 'all' rule is, and the DMARC record (TXT on _dmarc.<domain>) " +
                "and its policy. Each check is flagged pass, weak, or fail. Uses the " +
                "built-in DNS client, so it works against a private resolver too. No root.",
            params = listOf(
                p("domain", required = true, help = "Domain to check.", ph = "example.com"),
                p("resolver", help = "DNS resolver (default: 8.8.8.8).", ph = "8.8.8.8"),
            )),
    ) { pr ->
        val domain = pr["domain"].orEmpty().trim().trim('.').lowercase()
        if (domain.isBlank()) { err("domain is required"); return@NativeTool }
        val resolver = pr["resolver"]?.ifBlank { null } ?: "8.8.8.8"
        fun q(name: String, type: String) =
            runCatching { DnsClient.query(resolver, name, type) }.getOrDefault(emptyList())

        line("; email security for $domain via $resolver")

        // MX
        val mx = q(domain, "MX").sortedBy { it.substringBefore(" ").toIntOrNull() ?: 999 }
        mx.forEach { line("MX    $it") }
        val mxTone = if (mx.isNotEmpty()) "good" else "bad"
        val mxResult = if (mx.isNotEmpty()) "${mx.size} host(s)" else "none (cannot receive mail)"

        // SPF: a TXT record on the domain beginning v=spf1
        val txt = q(domain, "TXT")
        val spf = txt.firstOrNull { it.trim().startsWith("v=spf1", ignoreCase = true) }?.trim()
        val spfAll = spf?.let { Regex("([-~?+])all\\b").find(it)?.groupValues?.get(1) }
        val (spfTone, spfResult) = when {
            spf == null -> "bad" to "no SPF record"
            spfAll == "-" -> "good" to "present, strict (-all)"
            spfAll == "~" -> "warn" to "present, softfail (~all)"
            spfAll == "?" -> "warn" to "present, neutral (?all)"
            spfAll == "+" -> "bad" to "present, allows all (+all)"
            else -> "warn" to "present, no 'all' rule"
        }
        if (spf != null) line("SPF   $spf")

        // DMARC: a TXT record on _dmarc.<domain> beginning v=DMARC1
        val dmarcTxt = q("_dmarc.$domain", "TXT")
        val dmarc = dmarcTxt.firstOrNull { it.trim().startsWith("v=DMARC1", ignoreCase = true) }?.trim()
        val policy = dmarc?.let {
            Regex("\\bp\\s*=\\s*(none|quarantine|reject)", RegexOption.IGNORE_CASE)
                .find(it)?.groupValues?.get(1)?.lowercase()
        }
        val pct = dmarc?.let { Regex("\\bpct\\s*=\\s*(\\d+)").find(it)?.groupValues?.get(1) }
        val (dmarcTone, dmarcResult) = when {
            dmarc == null -> "bad" to "no DMARC record"
            policy == "reject" -> "good" to "policy reject" + (pct?.let { " (pct=$it)" } ?: "")
            policy == "quarantine" -> "warn" to "policy quarantine" + (pct?.let { " (pct=$it)" } ?: "")
            policy == "none" -> "warn" to "policy none (monitor only)"
            else -> "warn" to "present, no policy"
        }
        if (dmarc != null) line("DMARC $dmarc")

        val checks = listOf(
            Triple("MX", mxResult, mxTone),
            Triple("SPF", spfResult, spfTone),
            Triple("DMARC", dmarcResult, dmarcTone),
        )
        val fails = checks.count { it.third == "bad" }
        val warns = checks.count { it.third == "warn" }
        val grade = when {
            fails > 0 -> "at risk"
            warns > 0 -> "partial"
            else -> "protected"
        }
        val gradeTone = when { fails > 0 -> "bad"; warns > 0 -> "warn"; else -> "good" }
        resultView("$domain: $grade",
            vStats(
                vStat("Posture", grade, gradeTone),
                vStat("MX hosts", mx.size, mxTone),
                vStat("Issues", fails + warns, if (fails > 0) "bad" else if (warns > 0) "warn" else "good"),
            ),
            vTable(listOf("Check", "Result"), checks.map { listOf(it.first, it.second) },
                title = "Mail security checks", tones = checks.map { it.third }),
            vCard(domain, buildList {
                add(vField("MX", if (mx.isEmpty()) "none" else mx.joinToString("; ")))
                add(vField("SPF", spf ?: "not found"))
                add(vField("DMARC", dmarc ?: "not found"))
            }),
        )
    }

    private fun vulnScan() = NativeTool(
        spec = tool("vulnscan", "Vulnerability Scan", "mapping", "active",
            "Assess a host for exposed services, weak TLS, and risky config (native, no root).",
            doc = "A native vulnerability assessment that needs no nmap and no root. It scans " +
                "the target's ports, reads service banners, and flags findings: exposed or " +
                "plaintext services (Telnet, FTP, SMB, RDP, VNC, and data stores like Redis, " +
                "MongoDB, Elasticsearch, Docker, CouchDB, etcd), service versions with known " +
                "CVEs, and weak TLS (expired, self-signed, untrusted, weak key or hash, name " +
                "mismatch, obsolete protocol or cipher). 'depth' controls how far it goes: " +
                "quick stops at ports, exposed services, and banners; standard adds TLS and " +
                "HTTP security headers; thorough additionally probes whether a flagged data " +
                "store answers with no authentication, checks risky HTTP methods, and looks " +
                "for a few sensitive paths (.git, .env, server-status, actuator). Each finding " +
                "carries a severity and the result ranks them worst first, with a risk score. " +
                "For the full nmap NSE set, use the network engine. Authorized targets only.",
            params = listOf(
                p("target", required = true, help = "Host or IP to assess.", ph = "192.168.1.10"),
                p("ports", default = "common",
                    help = "Ports: 'common', a list like 22,80,443, or a range like 1-1024.",
                    ph = "common"),
                p("depth", "choice", default = "standard",
                    choices = listOf("quick", "standard", "thorough"),
                    help = "quick: ports, exposed services, banners. standard: + TLS and HTTP " +
                        "headers. thorough: + active unauthenticated-service probes, HTTP " +
                        "methods, and sensitive-path checks."),
                p("timeout_ms", "int", default = "1200", help = "Per-port connect timeout."),
            )),
    ) { pr ->
        val target = pr["target"].orEmpty()
        if (target.isBlank()) { err("target is required"); return@NativeTool }
        val timeout = pr["timeout_ms"]?.toIntOrNull() ?: 1200
        val depth = pr["depth"]?.ifBlank { "standard" } ?: "standard"
        val portSpec = pr["ports"]?.ifBlank { "common" } ?: "common"
        val ports = if (portSpec.equals("common", true)) VULN_PORTS else parsePorts(portSpec)
        val addr = runCatching { InetAddress.getByName(target) }.getOrElse {
            err("cannot resolve $target"); return@NativeTool }
        val hostAddr = addr.hostAddress ?: target
        line("; assessing $hostAddr across ${ports.size} ports ($depth) …")

        val open = scanPorts(addr, ports, timeout)
        if (open.isEmpty()) {
            line("; no open ports found")
            resultView("0 findings", vStats(vStat("Open ports", 0), vStat("High", 0)))
            return@NativeTool
        }
        line("; open: ${open.sorted().joinToString(",")}")

        // (severity, port, finding), severity in high|medium|low|info
        val findings = mutableListOf<Triple<String, Int, String>>()
        for (port in open.sorted()) {
            val banner = grabBanner(addr, port)
            RISKY_SERVICES[port]?.let { (sev, msg) -> findings.add(Triple(sev, port, msg)) }
            if (banner.isNotBlank()) {
                for ((needle, sev, msg) in BANNER_RULES)
                    if (banner.contains(needle, ignoreCase = true)) findings.add(Triple(sev, port, msg))
            }
            if (depth != "quick") {
                if (port in TLS_PORTS)
                    tlsFindings(hostAddr, port, target, timeout).forEach { findings.add(Triple(it.first, port, it.second)) }
                if (port in HTTP_PORTS)
                    httpHeaderFindings(hostAddr, port).forEach { findings.add(Triple(it.first, port, it.second)) }
            }
            if (depth == "thorough") {
                unauthProbe(hostAddr, port, timeout).forEach {
                    line("[CONFIRMED] $port/tcp  ${it.second}")
                    findings.add(Triple(it.first, port, it.second))
                }
                val tls = port in TLS_PORTS
                if (port in HTTP_PORTS || tls || port in setOf(5000, 8081, 8888))
                    httpDeep(hostAddr, port, tls, timeout).forEach { findings.add(Triple(it.first, port, it.second)) }
            }
            currentCoroutineContext().ensureActive()
        }
        if (findings.isEmpty()) line("; open ports look clean of the checks run")

        val order = mapOf("high" to 0, "medium" to 1, "low" to 2, "info" to 3)
        val ranked = findings.sortedBy { order[it.first] ?: 9 }
        ranked.forEach { line("[${it.first.uppercase()}] ${it.second}/tcp  ${it.third}") }

        val high = findings.count { it.first == "high" }
        val med = findings.count { it.first == "medium" }
        val low = findings.count { it.first == "low" || it.first == "info" }
        val rows = ranked.map { listOf(it.first.uppercase(), "${it.second}/tcp", it.third) }
        val tones = ranked.map { when (it.first) { "high" -> "bad"; "medium" -> "warn"; else -> "" } }

        // Risk score: high findings weigh most, capped at 100. Zones mark the bands.
        val risk = (high * 40 + med * 15 + low * 4).coerceAtMost(100)
        val riskBand = if (risk >= 60) "bad" else if (risk >= 25) "warn" else "good"
        val riskWord = if (risk >= 60) "high" else if (risk >= 25) "elevated"
            else if (risk > 0) "low" else "clean"

        resultView(
            "${findings.size} finding(s), $high high",
            vStats(
                vStat("Open ports", open.size),
                vStat("High", high, if (high > 0) "bad" else ""),
                vStat("Medium", med, if (med > 0) "warn" else ""),
                vStat("Low/info", low),
            ),
            vDonut("Findings by severity", listOf(
                vSeg("High", high, "bad"),
                vSeg("Medium", med, "warn"),
                vSeg("Low/info", low, "good"),
            )),
            vGauge("Risk score", risk, 100,
                listOf(vZone(25, "good"), vZone(60, "warn"), vZone(100, "bad")),
                caption = "$risk / 100 ($riskWord). Weighted by severity of findings.",
                title = "Host risk"),
            vTable(listOf("Severity", "Port", "Finding"), rows,
                title = "Findings (worst first)", tones = tones),
        )
    }

    /** Weak-TLS findings on one port: expired/near-expiry cert, untrusted chain,
     *  obsolete protocol, or weak cipher. Empty if the port is not TLS or is clean. */
    private fun tlsFindings(host: String, port: Int, sni: String, timeout: Int): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?) {}
            override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        })
        val ctx = SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
        val proto: String; val cipher: String; val cert: X509Certificate
        try {
            val s = ctx.socketFactory.createSocket() as SSLSocket
            s.connect(InetSocketAddress(host, port), timeout)
            s.sslParameters = s.sslParameters.apply { serverNames = listOf(SNIHostName(sni)) }
            s.startHandshake()
            proto = s.session.protocol
            cipher = s.session.cipherSuite
            cert = s.session.peerCertificates[0] as X509Certificate
            s.close()
        } catch (e: Exception) { return out }

        val daysLeft = (cert.notAfter.time - System.currentTimeMillis()) / 86_400_000L
        if (daysLeft < 0) out.add("high" to "TLS certificate expired ${-daysLeft} days ago")
        else if (daysLeft < 15) out.add("medium" to "TLS certificate expires in $daysLeft days")
        if (proto == "TLSv1" || proto == "TLSv1.1" || proto == "SSLv3")
            out.add("medium" to "Obsolete TLS protocol negotiated ($proto)")
        val c = cipher.uppercase()
        if (listOf("RC4", "NULL", "EXPORT", "DES", "MD5", "ANON").any { c.contains(it) })
            out.add("medium" to "Weak TLS cipher negotiated ($cipher)")
        if (cert.issuerX500Principal == cert.subjectX500Principal)
            out.add("medium" to "TLS certificate is self-signed")
        else if (!verifyTrust(sni, port, sni, timeout))
            out.add("medium" to "TLS certificate not trusted by the system store (broken chain)")
        (cert.publicKey as? java.security.interfaces.RSAPublicKey)?.let { k ->
            val bits = k.modulus.bitLength()
            if (bits < 2048) out.add("medium" to "Weak RSA key ($bits-bit; use 2048 or more)")
        }
        val sig = cert.sigAlgName.uppercase()
        if (sig.contains("SHA1") || sig.contains("MD5"))
            out.add("medium" to "Certificate signed with a weak hash (${cert.sigAlgName})")
        if (!sni.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) && !certMatchesHost(cert, sni))
            out.add("medium" to "Certificate name does not match $sni")
        return out
    }

    /** True if the cert's SANs or CN cover [host] (simple leftmost-wildcard match). */
    private fun certMatchesHost(cert: X509Certificate, host: String): Boolean {
        val names = mutableListOf<String>()
        runCatching {
            cert.subjectAlternativeNames?.forEach { entry ->
                if ((entry[0] as? Int) == 2) (entry[1] as? String)?.let { names.add(it) }
            }
        }
        if (names.isEmpty()) {
            Regex("""CN=([^,]+)""").find(cert.subjectX500Principal.name)?.groupValues?.get(1)?.let { names.add(it) }
        }
        val h = host.lowercase()
        return names.any { raw ->
            val n = raw.trim().lowercase()
            if (n.startsWith("*.")) {
                val suffix = n.substring(1)       // ".example.com"
                h.endsWith(suffix) && h.dropLast(suffix.length).isNotEmpty() &&
                    !h.dropLast(suffix.length).contains('.')
            } else n == h
        }
    }

    /** A trust-all SSL socket factory, for probing data stores and HTTPS headers
     *  on hosts that use self-signed certs. Weakness is assessed separately. */
    private fun trustAllFactory(): javax.net.ssl.SSLSocketFactory {
        val tm = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?) {}
            override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        })
        return SSLContext.getInstance("TLS").apply { init(null, tm, SecureRandom()) }.socketFactory
    }

    /** One request/response over a raw TCP socket, for line-oriented probes. */
    private fun rawExchange(host: String, port: Int, send: String, timeout: Int): String = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), timeout)
            s.soTimeout = timeout
            s.getOutputStream().apply { write(send.toByteArray()); flush() }
            val buf = ByteArray(2048)
            val n = runCatching { s.getInputStream().read(buf) }.getOrDefault(-1)
            if (n > 0) String(buf, 0, n) else ""
        }
    }.getOrDefault("")

    /** A short HTTP(S) GET: returns (status, first 4 KiB of body). -1 on failure. */
    private fun httpGet(host: String, port: Int, path: String, tls: Boolean, timeout: Int,
                        method: String = "GET"): Pair<Int, String> = runCatching {
        val scheme = if (tls) "https" else "http"
        val c = (URL("$scheme://$host:$port$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = timeout.coerceAtMost(3000); readTimeout = 3000
            instanceFollowRedirects = false; requestMethod = method
            setRequestProperty("User-Agent", NET_UA)
        }
        if (c is javax.net.ssl.HttpsURLConnection) {
            c.sslSocketFactory = trustAllFactory(); c.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        }
        val code = c.responseCode
        val stream = if (code in 200..399) c.inputStream else c.errorStream
        val buf = ByteArray(4096)
        val n = stream?.let { runCatching { it.read(buf) }.getOrDefault(-1) } ?: -1
        c.disconnect()
        code to (if (n > 0) String(buf, 0, n, Charsets.UTF_8) else "")
    }.getOrDefault(-1 to "")

    /** Active checks that a flagged data store answers with no authentication. */
    private fun unauthProbe(host: String, port: Int, timeout: Int): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        runCatching {
            when (port) {
                6379, 6380 -> {
                    val r = rawExchange(host, port, "PING\r\n", timeout)
                    if (r.startsWith("+PONG")) out.add("high" to "Redis answered PING with no authentication")
                }
                11211 -> {
                    val r = rawExchange(host, port, "stats\r\n", timeout)
                    if (r.contains("STAT ")) out.add("high" to "Memcached returned stats with no authentication")
                }
                9200 -> {
                    val (c, b) = httpGet(host, port, "/", false, timeout)
                    if (c == 200 && (b.contains("cluster_name") || b.contains("lucene_version")))
                        out.add("high" to "Elasticsearch REST API open with no authentication")
                }
                2375 -> {
                    val (c, b) = httpGet(host, port, "/version", false, timeout)
                    if (c == 200 && b.contains("ApiVersion"))
                        out.add("high" to "Docker Engine API open (unauthenticated remote root)")
                }
                5984 -> {
                    val (c, b) = httpGet(host, port, "/", false, timeout)
                    if (c == 200 && b.contains("couchdb", ignoreCase = true))
                        out.add("high" to "CouchDB open with no authentication")
                }
                2379 -> {
                    val (c, b) = httpGet(host, port, "/version", false, timeout)
                    if (c == 200 && b.contains("etcdserver"))
                        out.add("high" to "etcd API open with no authentication")
                }
            }
        }
        return out
    }

    /** HTTP method and sensitive-path checks (thorough depth). */
    private fun httpDeep(host: String, port: Int, tls: Boolean, timeout: Int): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        // Allowed methods via OPTIONS.
        runCatching {
            val scheme = if (tls) "https" else "http"
            val c = (URL("$scheme://$host:$port/").openConnection() as HttpURLConnection).apply {
                connectTimeout = timeout.coerceAtMost(3000); readTimeout = 3000
                requestMethod = "OPTIONS"; setRequestProperty("User-Agent", NET_UA)
            }
            if (c is javax.net.ssl.HttpsURLConnection) {
                c.sslSocketFactory = trustAllFactory(); c.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
            }
            c.connect()
            val allow = (c.getHeaderField("Allow") ?: "").uppercase()
            c.disconnect()
            if (allow.contains("TRACE")) out.add("low" to "HTTP TRACE enabled (cross-site tracing)")
            if (allow.contains("PUT")) out.add("medium" to "HTTP PUT enabled (possible file upload)")
            if (allow.contains("DELETE")) out.add("medium" to "HTTP DELETE enabled")
        }
        if (tls) {
            val (code, _) = httpGet(host, port, "/", true, timeout)
            if (code in 200..499) {
                runCatching {
                    val c = (URL("https://$host:$port/").openConnection() as javax.net.ssl.HttpsURLConnection).apply {
                        connectTimeout = timeout.coerceAtMost(3000); readTimeout = 3000
                        sslSocketFactory = trustAllFactory(); hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
                        setRequestProperty("User-Agent", NET_UA)
                    }
                    c.connect()
                    val hsts = c.getHeaderField("Strict-Transport-Security")
                    c.disconnect()
                    if (hsts.isNullOrBlank()) out.add("low" to "Missing HTTP Strict-Transport-Security (HSTS) header")
                }
            }
        }
        // A small set of sensitive paths, each confirmed by a content signature.
        for ((path, sig, msg) in SENSITIVE_PATHS) {
            val (code, body) = httpGet(host, port, path, tls, timeout)
            if (code == 200 && body.contains(sig, ignoreCase = true))
                out.add("medium" to msg)
        }
        return out
    }

    /** Missing-security-header findings for a plain-HTTP port. */
    private fun httpHeaderFindings(host: String, port: Int): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        runCatching {
            val c = (URL("http://$host:$port/").openConnection() as HttpURLConnection).apply {
                connectTimeout = 2500; readTimeout = 2500; requestMethod = "GET"
                instanceFollowRedirects = false
            }
            c.connect()
            val server = c.getHeaderField("Server")
            if (!server.isNullOrBlank()) out.add("info" to "Server header discloses software: $server")
            val poweredBy = c.getHeaderField("X-Powered-By")
            if (!poweredBy.isNullOrBlank()) out.add("info" to "X-Powered-By discloses software: $poweredBy")
            if (c.getHeaderField("Content-Security-Policy").isNullOrBlank())
                out.add("low" to "Missing Content-Security-Policy header")
            if (c.getHeaderField("X-Frame-Options").isNullOrBlank())
                out.add("low" to "Missing X-Frame-Options header (clickjacking)")
            if (c.getHeaderField("X-Content-Type-Options").isNullOrBlank())
                out.add("low" to "Missing X-Content-Type-Options header (MIME sniffing)")
            c.disconnect()
        }
        return out
    }

    private fun captureNative() = NativeTool(
        spec = tool("capture", "DNS Capture", "capture", "active",
            "Capture this device's DNS lookups with a local VPN (no root).",
            doc = "Runs a local VpnService that captures only DNS queries and leaves all other " +
                "traffic alone, so connectivity is unaffected. Shows every domain the device " +
                "and its apps resolve, with answer IPs, and exports the log. No root. Full " +
                "packet capture with HTTP and cleartext credentials needs the network engine. " +
                "Authorized use only.",
            params = listOf()),
    ) { _ ->
        line("; open the DNS Capture screen (tap this tool) to start or stop capture")
    }

    private fun msfNative() = NativeTool(
        spec = tool("msf", "Metasploit RPC", "exploit", "offensive",
            "Search Metasploit modules and launch exploits via msfrpcd.",
            doc = "Talks to a running Metasploit RPC daemon (msfrpcd) over its MessagePack " +
                "API, natively on the device, no Python. action=search lists modules matching " +
                "a query; action=exploit runs a module against a target (sets RHOSTS, optional " +
                "RPORT/PAYLOAD) and reports the job; action=sessions lists open sessions. Start " +
                "the daemon first, reachable from the phone: msfrpcd -P <password> -S -a 0.0.0.0, " +
                "and set host/port/password here. This is a real exploitation path. Authorized " +
                "targets only.",
            params = listOf(
                p("action", "choice", default = "search",
                    choices = listOf("search", "exploit", "sessions"), help = "What to do."),
                p("query", help = "search: text or CVE to match.", ph = "eternalblue"),
                p("module", help = "exploit: full module path.",
                    ph = "exploit/windows/smb/ms17_010_eternalblue"),
                p("target", help = "exploit: RHOSTS."),
                p("rport", "int", default = "0", help = "exploit: RPORT (optional)."),
                p("payload", help = "exploit: payload (optional)."),
                p("host", default = "127.0.0.1", help = "msfrpcd host."),
                p("port", "int", default = "55553", help = "msfrpcd port."),
                p("ssl", "bool", default = "true", help = "msfrpcd uses SSL (-S)."),
                p("username", default = "msf", help = "msfrpcd username."),
                p("password", help = "msfrpcd password."),
            )),
    ) { pr ->
        val host = pr["host"]?.ifBlank { "127.0.0.1" } ?: "127.0.0.1"
        val port = pr["port"]?.toIntOrNull() ?: 55553
        val ssl = pr["ssl"] != "false"
        val username = pr["username"]?.ifBlank { "msf" } ?: "msf"
        val password = pr["password"].orEmpty()
        if (password.isBlank()) { err("no RPC password: set the password parameter"); return@NativeTool }
        line("; connecting to msfrpcd $host:$port (ssl=$ssl)")
        if (!tcpReachable(host, port)) {
            err("cannot reach msfrpcd at $host:$port (is it running, and bound to 0.0.0.0?)")
            return@NativeTool
        }
        val rpc = MsfRpc(host, port, ssl)
        runCatching { rpc.login(username, password) }.getOrElse {
            err("login failed: ${it.message}"); return@NativeTool
        }
        line("; authenticated")
        when (pr["action"]?.ifBlank { "search" } ?: "search") {
            "search" -> {
                val query = pr["query"].orEmpty()
                if (query.isBlank()) { err("search needs a query"); return@NativeTool }
                val reply = rpc.call("module.search", query)
                val list = (reply as? List<*>)
                    ?: ((reply as? Map<*, *>)?.get("modules") as? List<*>) ?: emptyList<Any?>()
                val rows = ArrayList<List<String>>()
                list.take(50).forEach { item ->
                    val m = item as? Map<*, *> ?: return@forEach
                    val name = MsfRpc.str(m["fullname"]) ?: MsfRpc.str(m["name"]) ?: "?"
                    val rank = MsfRpc.str(m["rank"]) ?: ""
                    line("${rank.padEnd(10)} $name")
                    rows.add(listOf(rank, name))
                }
                resultView("${list.size} module(s) (showing ${rows.size})",
                    vStats(vStat("Matches", list.size)),
                    vTable(listOf("Rank", "Module"), rows, title = "Modules matching \"$query\""))
            }
            "sessions" -> {
                val reply = rpc.call("session.list")
                val m = reply as? Map<*, *> ?: emptyMap<Any?, Any?>()
                if (m.isEmpty()) line("; no open sessions")
                val rows = ArrayList<List<String>>()
                m.forEach { (sid, info) ->
                    val i = info as? Map<*, *> ?: return@forEach
                    val type = MsfRpc.str(i["type"]) ?: ""
                    val peer = MsfRpc.str(i["tunnel_peer"]) ?: ""
                    val desc = MsfRpc.str(i["info"]) ?: ""
                    line("[${MsfRpc.str(sid)}] $type $peer $desc")
                    rows.add(listOf(MsfRpc.str(sid) ?: "?", type, peer, desc))
                }
                resultView("${m.size} session(s)",
                    vStats(vStat("Sessions", m.size)),
                    vTable(listOf("ID", "Type", "Peer", "Info"), rows, title = "Open sessions"))
            }
            else -> {
                val module = pr["module"].orEmpty()
                val target = pr["target"].orEmpty()
                if (module.isBlank() || target.isBlank()) {
                    err("exploit needs both module and target"); return@NativeTool
                }
                val short = if ("/" in module) module.substringAfter("/") else module
                val options = LinkedHashMap<String, Any?>()
                options["RHOSTS"] = target
                pr["rport"]?.toIntOrNull()?.takeIf { it > 0 }?.let { options["RPORT"] = it }
                pr["payload"]?.takeIf { it.isNotBlank() }?.let { options["PAYLOAD"] = it }
                line("; exploit $module -> $target")
                val reply = rpc.call("module.execute", "exploit", short, options)
                val m = reply as? Map<*, *> ?: emptyMap<Any?, Any?>()
                val job = m["job_id"]?.toString() ?: "?"
                val uuid = MsfRpc.str(m["uuid"]) ?: "?"
                line("; launched: job_id=$job uuid=$uuid")
                resultView("launched (job $job)",
                    vStats(vStat("Job", job)),
                    vCard("Launched", listOf(
                        vField("Module", module), vField("Target", target),
                        vField("Job ID", job), vField("UUID", uuid),
                        vField("Next", "check action=sessions for a shell"))))
            }
        }
    }

    companion object {
        const val VERSION = "0.64.0-native"
        private const val ASSESS_API_URL = "https://api.anthropic.com/v1/messages"
        private const val ASSESS_API_VERSION = "2026-10-21"

        /** Latency Watch: a long-running, multi-host ping monitor. Its tile routes to
         *  LatencyWatchScreen (a live dashboard with its own controls), not the
         *  one-shot streaming console. Native and on-device. */
        private val MONITOR_TOOLS: List<Tool> = listOf(
            Tool(
                id = "latencywatch", name = "Latency Watch", category = "lan", danger = "safe",
                summary = "Ping a list of hosts over hours and chart latency over time.",
                doc = "A long-running latency monitor. Give it a list of hosts or IPs and an " +
                    "interval, then let it run for minutes or hours (even with the screen off, " +
                    "via an ongoing notification). For each host it tracks the minimum, average, " +
                    "and maximum round-trip time, packet loss, a live latency chart, and an " +
                    "average by hour of day, so you can see the best and worst times to move " +
                    "traffic to a destination. The run keeps going when you leave the screen and " +
                    "reattaches when you return; it stops only when you tap Stop. Results export " +
                    "to share. Fully on-device, no root.",
                needsRoot = false, requires = emptyList(), missing = emptyList(),
                params = emptyList(),
            ),
        )

        /** The interactive SSH terminal. Available on-device in any mode; its
         *  tile routes to TerminalScreen instead of the streaming console. */
        private val SHELL_TOOLS: List<Tool> = listOf(
            Tool(
                id = "ssh", name = "SSH Terminal", category = "shell", danger = "active",
                summary = "Open a live shell to a host over SSH, or a shell on this device.",
                doc = "A full interactive terminal running on the device itself. Connect to " +
                    "a host over SSH (password or private-key auth), or open a local shell " +
                    "on the phone with no host and no network at all, handy for quick " +
                    "on-device checks like getprop, ip addr, or ping. Saved SSH sessions " +
                    "are kept on this device and reconnect in one tap, and auto-open can " +
                    "reconnect the last session on launch (toggle in Settings). Works in " +
                    "either engine mode and on an isolated network. Line-oriented commands " +
                    "read cleanly; full-screen TUIs won't render.",
                needsRoot = false, requires = emptyList(), missing = emptyList(),
                params = emptyList(),
            ),
            Tool(
                id = "serial", name = "Serial Console", category = "shell", danger = "active",
                summary = "Console into a switch or router over a USB-to-serial adapter.",
                doc = "A live serial console over USB-OTG, running on the device. Drives a " +
                    "USB-to-serial adapter (FTDI, CP210x, CH34x, PL2303, or CDC-ACM), so it " +
                    "works against a console cable with no network at all. Pick the adapter " +
                    "and line settings (baud, framing, parity, line ending), then type at the " +
                    "console. Line-oriented output reads cleanly; full-screen programs won't.",
                needsRoot = false, requires = emptyList(), missing = emptyList(),
                params = emptyList(),
            ),
        )

        /** Tools that can't run unprivileged on-device; shown greyed in standalone. */
        private val ENGINE_ONLY: List<Tool> = listOf(
            engineOnly("mitm", "MITM (ARP spoof)", "mitm", "offensive",
                "ARP-spoof interception. Needs raw sockets/root (network engine)."),
            engineOnly("dnsspoof", "DNS Spoof", "mitm", "offensive",
                "Forged DNS answers. Needs raw sockets/root (network engine)."),
            engineOnly("creds", "Credential Sniffer", "mitm", "offensive",
                "Live traffic dissection. Needs sniffing/root (network engine)."),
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

/** Emit a result carrying a structured view. Data shape matches the Python
 *  engine's `{"view": {"blocks": [...]}}`, which the app's ResultView reads. */
private suspend fun FlowCollector<StreamEvent>.resultView(s: String, vararg blocks: JSONObject) =
    emit(StreamEvent("result", s, JSONObject().put("view", vView(*blocks))))

// ---- structured result view (tables / stat tiles / cards) -----------------
// Mirrors engine/hi3_nettools/view.py so native results render the same way.
private fun vStat(label: String, value: Any, tone: String = ""): JSONObject =
    JSONObject().put("label", label).put("value", value.toString())
        .apply { if (tone.isNotEmpty()) put("tone", tone) }

private fun vStats(vararg items: JSONObject): JSONObject =
    JSONObject().put("kind", "stats").put("items", JSONArray(items.toList()))

private fun vTable(columns: List<String>, rows: List<List<String>>,
                   title: String = "", ipCol: Int = -1,
                   tones: List<String>? = null): JSONObject =
    JSONObject().put("kind", "table")
        .put("columns", JSONArray(columns))
        .put("rows", JSONArray(rows.map { JSONArray(it) }))
        .apply {
            if (title.isNotEmpty()) put("title", title)
            if (ipCol >= 0) put("ip_col", ipCol)
            if (tones != null) put("tones", JSONArray(tones))
        }

private fun vField(label: String, value: Any, tone: String = ""): JSONObject =
    JSONObject().put("label", label).put("value", value.toString())
        .apply { if (tone.isNotEmpty()) put("tone", tone) }

private fun vCard(title: String, fields: List<JSONObject>): JSONObject =
    JSONObject().put("kind", "card").put("title", title).put("fields", JSONArray(fields))

private fun vSpark(title: String, values: List<Double>, caption: String = ""): JSONObject =
    JSONObject().put("kind", "spark").put("title", title)
        .put("values", JSONArray(values))
        .apply { if (caption.isNotEmpty()) put("caption", caption) }

private fun vNode(label: String, ip: String = "", kind: String = ""): JSONObject =
    JSONObject().put("label", label)
        .apply { if (ip.isNotEmpty()) put("ip", ip); if (kind.isNotEmpty()) put("kind", kind) }

private fun vGraph(center: JSONObject, nodes: List<JSONObject>, title: String = ""): JSONObject =
    JSONObject().put("kind", "graph").put("center", center).put("nodes", JSONArray(nodes))
        .apply { if (title.isNotEmpty()) put("title", title) }

/** One host cell in a subnet map: ip, optional name, open-port count, kind. */
private fun vHost(ip: String, name: String = "", ports: Int = 0, kind: String = ""): JSONObject =
    JSONObject().put("ip", ip)
        .apply {
            if (name.isNotEmpty()) put("host", name)
            if (ports > 0) put("ports", ports)
            if (kind.isNotEmpty()) put("kind", kind)
        }

/** A subnet map block: every address slot in [cidr], lit by the hosts found. */
private fun vHostMap(cidr: String, hosts: List<JSONObject>, title: String = ""): JSONObject =
    JSONObject().put("kind", "hostmap").put("cidr", cidr).put("hosts", JSONArray(hosts))
        .apply { if (title.isNotEmpty()) put("title", title) }

/** One service chip: a label and a tone keyed to its exposure risk. */
private fun vChip(label: String, tone: String = ""): JSONObject =
    JSONObject().put("label", label).apply { if (tone.isNotEmpty()) put("tone", tone) }

/** A wrap of service chips, colored by risk, for a one-glance exposure board. */
private fun vChips(title: String, chips: List<JSONObject>, subtitle: String = ""): JSONObject =
    JSONObject().put("kind", "chips").put("chips", JSONArray(chips))
        .apply {
            if (title.isNotEmpty()) put("title", title)
            if (subtitle.isNotEmpty()) put("subtitle", subtitle)
        }

/** Exposure tone for a port: bad = risky/plaintext, warn = remote admin, "" = ordinary. */
private fun portRiskTone(port: Int): String = when (port) {
    23, 21, 135, 137, 138, 139, 445, 512, 513, 514, 1433, 1521, 3306, 3389,
    5432, 5900, 5901, 5902, 5903, 6379, 9200, 11211, 27017 -> "bad"
    22, 161, 389, 636, 5985, 5986 -> "warn"
    else -> ""
}

/** A latency chart block: round-trip times per probe (-1 marks a dropped probe). */
private fun vLatency(title: String, samples: List<Double>, caption: String = ""): JSONObject =
    JSONObject().put("kind", "latency").put("samples", JSONArray(samples)).put("title", title)
        .apply { if (caption.isNotEmpty()) put("caption", caption) }

/** One rung of a [vLadder]: a hop number, the IP that answered, its rDNS name,
 *  the round-trip time in ms (-1 = no reply), and whether it is a LAN address. */
private fun vHop(n: Int, ip: String, host: String, rtt: Double, lan: Boolean): JSONObject =
    JSONObject().put("n", n).put("ip", ip.ifBlank { "*" })
        .apply {
            if (host.isNotBlank()) put("host", host)
            if (rtt >= 0) put("rtt", rtt)
            if (lan) put("lan", true)
        }

/** A traceroute hop ladder: each hop a rung with a latency bar, you to target. */
private fun vLadder(title: String, hops: List<JSONObject>): JSONObject =
    JSONObject().put("kind", "ladder").put("title", title).put("hops", JSONArray(hops))

/** One host row of a [vTimeline]: its presence (1 up / 0 down) across recent sweeps. */
private fun vPresence(ip: String, cells: List<Boolean>, up: Boolean): JSONObject =
    JSONObject().put("ip", ip).put("up", up)
        .put("cells", JSONArray(cells.map { if (it) 1 else 0 }))

/** A presence timeline: one row per host, up/down across the recent sweeps. */
private fun vTimeline(title: String, rows: List<JSONObject>, sweeps: Int): JSONObject =
    JSONObject().put("kind", "timeline").put("title", title).put("sweeps", sweeps)
        .put("rows", JSONArray(rows))

/** One point of a [vGeoMap]: a location, a label, a magnitude and an optional tone. */
private fun vMarker(lat: Double, lon: Double, label: String, value: Double,
                    tone: String, code: String): JSONObject =
    JSONObject().put("lat", lat).put("lon", lon).put("label", label).put("value", value)
        .apply { if (tone.isNotEmpty()) put("tone", tone); if (code.isNotEmpty()) put("code", code) }

/** A world map of located points with a Map/Table toggle; the table is shown too. */
private fun vGeoMap(title: String, markers: List<JSONObject>, columns: List<String>,
                    rows: List<List<String>>, tones: List<String>, headline: String = ""): JSONObject =
    JSONObject().put("kind", "geomap").put("title", title)
        .put("markers", JSONArray(markers))
        .put("columns", JSONArray(columns))
        .put("rows", JSONArray(rows.map { JSONArray(it) }))
        .put("tones", JSONArray(tones))
        .apply { if (headline.isNotEmpty()) put("headline", headline) }

/** One slice of a [vDonut]: a label, a count, and a tone for its color. */
private fun vSeg(label: String, value: Int, tone: String = ""): JSONObject =
    JSONObject().put("label", label).put("value", value)
        .apply { if (tone.isNotEmpty()) put("tone", tone) }

/** A severity donut: arcs sized by each segment's share, total in the center. */
private fun vDonut(title: String, segments: List<JSONObject>): JSONObject =
    JSONObject().put("kind", "donut").put("segments", JSONArray(segments))
        .apply { if (title.isNotEmpty()) put("title", title) }

/** One tone band of a [vGauge], covering the track up to [upto]. */
private fun vZone(upto: Number, tone: String): JSONObject =
    JSONObject().put("upto", upto).put("tone", tone)

/** A horizontal gauge: a value on a 0..[max] track painted in [zones]. */
private fun vGauge(label: String, value: Number, max: Number, zones: List<JSONObject>,
                   caption: String = "", title: String = ""): JSONObject =
    JSONObject().put("kind", "gauge").put("label", label).put("value", value).put("max", max)
        .put("zones", JSONArray(zones))
        .apply {
            if (caption.isNotEmpty()) put("caption", caption)
            if (title.isNotEmpty()) put("title", title)
        }

private fun vView(vararg blocks: JSONObject): JSONObject =
    JSONObject().put("blocks", JSONArray(blocks.toList()))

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

// ---- offensive-tool helpers (forge / bruteforce) --------------------------

/** A byte count as a compact human string, e.g. 1572864 -> "1.5 MB". */
private fun humanBytes(n: Long): String = when {
    n >= 1L shl 30 -> "%.2f GB".format(n / 1.073741824e9)
    n >= 1L shl 20 -> "%.1f MB".format(n / 1.048576e6)
    n >= 1L shl 10 -> "%.0f KB".format(n / 1024.0)
    else -> "$n B"
}

/** A bits-per-second rate as a compact human string, e.g. 1000000000 -> "1.0 Gbps". */
private fun fmtBps(bps: Long): String = when {
    bps <= 0 -> "-"
    bps >= 1_000_000_000 -> "%.1f Gbps".format(bps / 1e9)
    bps >= 1_000_000 -> "%.0f Mbps".format(bps / 1e6)
    bps >= 1_000 -> "%.0f Kbps".format(bps / 1e3)
    else -> "$bps bps"
}

/** Seconds as a compact human duration, e.g. 90061 -> "1d 1h". Falls back to seconds. */
private fun humanSecs(secs: Int): String {
    if (secs <= 0) return "unknown"
    val d = secs / 86400; val h = (secs % 86400) / 3600
    val mnt = (secs % 3600) / 60; val s = secs % 60
    val parts = buildList {
        if (d > 0) add("${d}d"); if (h > 0) add("${h}h")
        if (mnt > 0 && d == 0) add("${mnt}m"); if (s > 0 && d == 0 && h == 0) add("${s}s")
    }
    return if (parts.isEmpty()) "${secs}s" else parts.joinToString(" ")
}

/** Split a comma/newline/whitespace separated list into trimmed, non-empty items. */
private fun splitList(s: String): List<String> =
    s.split(',', '\n', '\r', ' ', '\t').map { it.trim() }.filter { it.isNotEmpty() }

/** Decode a forge payload: 0x-prefixed hex, or text with \r \n escapes. */
private fun decodePayload(s: String): ByteArray {
    if (s.isBlank()) return ByteArray(0)
    val t = s.trim()
    if (t.startsWith("0x") || t.startsWith("0X")) {
        val hex = t.substring(2).filter { !it.isWhitespace() }
        return runCatching { hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }
            .getOrDefault(s.toByteArray())
    }
    return s.replace("\\r", "\r").replace("\\n", "\n").toByteArray()
}

/** A printable preview of up to 80 response bytes (non-printables shown as '.'). */
private fun previewBytes(buf: ByteArray, len: Int): String {
    val n = len.coerceAtMost(80)
    val sb = StringBuilder()
    for (i in 0 until n) {
        val c = buf[i].toInt() and 0xff
        sb.append(if (c in 32..126) c.toChar() else '.')
    }
    return sb.toString() + if (len > n) "…" else ""
}

/** One SSH password attempt via the bundled client. True if auth succeeds. */
private fun trySsh(host: String, port: Int, user: String, pass: String): Boolean = try {
    val session = JSch().getSession(user, host, port)
    session.setPassword(pass)
    session.setConfig(java.util.Properties().apply {
        put("StrictHostKeyChecking", "no")
        put("PreferredAuthentications", "password")
    })
    session.connect(6000)
    val ok = session.isConnected
    session.disconnect()
    ok
} catch (e: Exception) { false }

/** One FTP password attempt (USER/PASS, looks for a 230 reply). */
private fun tryFtp(host: String, port: Int, user: String, pass: String): Boolean = try {
    Socket().use { s ->
        s.connect(InetSocketAddress(host, port), 6000)
        s.soTimeout = 6000
        val reader = s.getInputStream().bufferedReader()
        val writer = s.getOutputStream()
        reader.readLine() // 220 banner
        writer.write("USER $user\r\n".toByteArray()); writer.flush()
        reader.readLine() // 331/230/530
        writer.write("PASS $pass\r\n".toByteArray()); writer.flush()
        (reader.readLine() ?: "").startsWith("230")
    }
} catch (e: Exception) { false }

/** One HTTP Basic attempt. True when the server does not reject with 401/403. */
private fun tryHttpBasic(host: String, port: Int, path: String, user: String, pass: String): Boolean = try {
    val scheme = if (port == 443) "https" else "http"
    val conn = URL("$scheme://$host:$port$path").openConnection() as HttpURLConnection
    conn.connectTimeout = 6000; conn.readTimeout = 6000
    conn.instanceFollowRedirects = false
    val cred = android.util.Base64.encodeToString(
        "$user:$pass".toByteArray(), android.util.Base64.NO_WRAP)
    conn.setRequestProperty("Authorization", "Basic $cred")
    val code = conn.responseCode
    conn.disconnect()
    code != 401 && code != 403
} catch (e: Exception) { false }

/** A short built-in common-password list for a quick on-device sweep. */
private val COMMON_PASSWORDS = listOf(
    "password", "123456", "12345678", "admin", "root", "toor", "123456789",
    "qwerty", "1234", "12345", "password1", "abc123", "letmein", "welcome",
    "changeme", "pass", "test", "guest", "administrator", "default",
)

// ---- parsing / addressing helpers -----------------------------------------

// ---- vulnerability-assessment data ---------------------------------------

/** Common + commonly-risky ports the native vuln scan sweeps for "common". */
private val VULN_PORTS = listOf(
    21, 22, 23, 25, 53, 80, 110, 111, 135, 139, 143, 389, 443, 445, 465, 512,
    513, 514, 587, 631, 636, 873, 993, 995, 1099, 1433, 1521, 2049, 2181, 2375,
    2379, 3306, 3389, 5000, 5432, 5601, 5900, 5901, 5984, 6379, 8000, 8009, 8080,
    8086, 8443, 8888, 9042, 9092, 9200, 11211, 15672, 27017, 27018, 28017, 50070,
)

private val TLS_PORTS = setOf(443, 8443, 993, 995, 465, 990, 636, 989, 992)
private val HTTP_PORTS = setOf(80, 8080, 8000, 631)

/** Sensitive web paths, each with a body signature that confirms a real hit
 *  (so a soft-404 page does not trigger a false finding). (path, signature, finding). */
private val SENSITIVE_PATHS: List<Triple<String, String, String>> = listOf(
    Triple("/.git/HEAD", "ref:", "Exposed .git repository (/.git/HEAD readable)"),
    Triple("/.env", "=", "Exposed .env file (may hold credentials)"),
    Triple("/server-status", "Apache Server Status", "Apache mod_status exposed (/server-status)"),
    Triple("/actuator/env", "\"propertySources\"", "Spring Boot Actuator env exposed (/actuator/env)"),
    Triple("/phpinfo.php", "phpinfo()", "phpinfo() page exposed (/phpinfo.php)"),
    Triple("/.svn/entries", "svn", "Exposed Subversion metadata (/.svn/entries)"),
)

/** Exposed-service findings keyed by port: (severity, message). */
private val RISKY_SERVICES: Map<Int, Pair<String, String>> = mapOf(
    23 to ("high" to "Telnet exposed (credentials sent in cleartext)"),
    21 to ("medium" to "FTP exposed (often cleartext; check for anonymous access)"),
    445 to ("high" to "SMB exposed (common lateral-movement and ransomware target)"),
    139 to ("medium" to "NetBIOS session service exposed"),
    135 to ("medium" to "MSRPC endpoint mapper exposed"),
    3389 to ("high" to "RDP exposed (brute-force and exploit target; restrict access)"),
    5900 to ("high" to "VNC exposed (often weak or no authentication)"),
    5901 to ("high" to "VNC exposed (often weak or no authentication)"),
    6379 to ("high" to "Redis exposed (frequently unauthenticated)"),
    27017 to ("high" to "MongoDB exposed (frequently unauthenticated)"),
    27018 to ("high" to "MongoDB exposed (frequently unauthenticated)"),
    9200 to ("high" to "Elasticsearch exposed (frequently unauthenticated)"),
    11211 to ("high" to "Memcached exposed (no auth; DDoS amplifier)"),
    2375 to ("high" to "Docker API exposed (unauthenticated remote root)"),
    3306 to ("medium" to "MySQL exposed to the network"),
    5432 to ("medium" to "PostgreSQL exposed to the network"),
    1433 to ("medium" to "MSSQL exposed to the network"),
    1521 to ("medium" to "Oracle DB exposed to the network"),
    2049 to ("medium" to "NFS exposed"),
    5984 to ("high" to "CouchDB exposed (frequently unauthenticated)"),
    2379 to ("high" to "etcd client API exposed (frequently unauthenticated; holds secrets)"),
    2181 to ("high" to "ZooKeeper exposed (frequently unauthenticated)"),
    9042 to ("medium" to "Cassandra CQL exposed to the network"),
    9092 to ("medium" to "Kafka broker exposed to the network"),
    8086 to ("medium" to "InfluxDB exposed to the network"),
    5601 to ("medium" to "Kibana exposed to the network"),
    15672 to ("medium" to "RabbitMQ management UI exposed"),
    28017 to ("medium" to "MongoDB HTTP status page exposed"),
    50070 to ("medium" to "Hadoop HDFS NameNode UI exposed"),
    873 to ("medium" to "rsync daemon exposed (check for open modules)"),
    1099 to ("medium" to "Java RMI registry exposed (deserialization risk)"),
    8009 to ("high" to "AJP connector exposed (Ghostcat, CVE-2020-1938)"),
    512 to ("high" to "rexec exposed (legacy r-service, cleartext)"),
    513 to ("high" to "rlogin exposed (legacy r-service, cleartext)"),
    514 to ("high" to "rsh exposed (legacy r-service, cleartext)"),
    389 to ("low" to "LDAP exposed (check for anonymous bind)"),
    111 to ("low" to "rpcbind/portmapper exposed (enumerates RPC services)"),
    25 to ("low" to "SMTP exposed (check for open relay)"),
    53 to ("low" to "DNS exposed (check recursion and zone transfer)"),
)

/** Banner version heuristics: (substring, severity, message). */
private val BANNER_RULES: List<Triple<String, String, String>> = listOf(
    Triple("vsftpd 2.3.4", "high", "vsftpd 2.3.4 ships a known backdoor (CVE-2011-2523)"),
    Triple("ProFTPD 1.3.3", "high", "ProFTPD 1.3.3c had a backdoor/RCE (CVE-2010-4221)"),
    Triple("OpenSSH_5.", "medium", "OpenSSH 5.x is outdated with known issues; update"),
    Triple("OpenSSH_6.", "medium", "OpenSSH 6.x is outdated with known issues; update"),
    Triple("OpenSSH_7.", "low", "OpenSSH 7.x is end-of-life; update"),
    Triple("Apache/2.0", "medium", "Apache httpd 2.0 is end-of-life"),
    Triple("Apache/2.2", "low", "Apache httpd 2.2 is end-of-life"),
    Triple("Microsoft-IIS/6.0", "medium", "IIS 6.0 is end-of-life (CVE-2017-7269)"),
    Triple("Microsoft-IIS/5", "medium", "IIS 5.x is end-of-life"),
    Triple("nginx/1.0", "low", "nginx 1.0.x is old; update"),
    Triple("nginx/1.1", "low", "nginx 1.1.x is old; update"),
    Triple("nginx/1.2", "low", "nginx 1.2.x is old; update"),
    Triple("Exim 4.8", "medium", "Exim 4.8x has known RCEs; update"),
    Triple("Apache/2.4.49", "high", "Apache 2.4.49 path traversal / RCE (CVE-2021-41773)"),
    Triple("Apache/2.4.50", "high", "Apache 2.4.50 path traversal / RCE (CVE-2021-42013)"),
    Triple("OpenSSL/1.0.1", "medium", "OpenSSL 1.0.1 era (Heartbleed, CVE-2014-0160); update"),
    Triple("ProFTPD 1.3.5", "high", "ProFTPD 1.3.5 mod_copy RCE (CVE-2015-3306)"),
    Triple("Microsoft-IIS/7.0", "low", "IIS 7.0 is end-of-life"),
    Triple("Apache Tomcat/7", "low", "Apache Tomcat 7 is end-of-life"),
    Triple("Apache Tomcat/8.0", "low", "Apache Tomcat 8.0 is end-of-life"),
    Triple("nginx/1.3", "low", "nginx 1.3.x is old; update"),
    Triple("nginx/1.4", "low", "nginx 1.4.x is old; update"),
    Triple("PHP/7.0", "low", "PHP 7.0 is end-of-life"),
    Triple("PHP/7.1", "low", "PHP 7.1 is end-of-life"),
    Triple("PHP/7.2", "low", "PHP 7.2 is end-of-life"),
    Triple("PHP/5.", "low", "PHP 5.x is end-of-life"),
)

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

// ---- device-type guess (mirrors the engine's devid.py) --------------------

private val DEVID_VENDOR = listOf(
    "apple" to "Apple device", "samsung" to "Samsung device", "google" to "Google device",
    "amazon" to "Amazon device", "raspberry" to "Raspberry Pi",
    "ubiquiti" to "Network gear (Ubiquiti)", "cisco" to "Network gear (Cisco)",
    "tp-link" to "Network gear (TP-Link)", "netgear" to "Network gear (Netgear)",
    "mikrotik" to "Network gear (MikroTik)", "hikvision" to "IP camera",
    "dahua" to "IP camera", "axis" to "IP camera", "sonos" to "Sonos speaker",
    "roku" to "Roku", "espressif" to "ESP32/IoT", "synology" to "NAS (Synology)",
    "qnap" to "NAS (QNAP)", "nest" to "Nest device", "ring" to "Ring device",
    "vmware" to "Virtual machine", "dell" to "Computer (Dell)", "intel" to "Computer",
)
private val DEVID_SERVICE = listOf(
    "_airplay" to "Apple TV / AirPlay", "_raop" to "AirPlay speaker",
    "_googlecast" to "Chromecast / smart TV", "_spotify-connect" to "Speaker",
    "_sonos" to "Sonos speaker", "_ipp" to "Printer", "_printer" to "Printer",
    "_pdl-datastream" to "Printer", "_scanner" to "Scanner", "_smb" to "File server / NAS",
    "_afpovertcp" to "File server (Apple)", "_nfs" to "NAS", "_homekit" to "HomeKit accessory",
    "_hap" to "HomeKit accessory", "_hue" to "Philips Hue bridge", "_ssh" to "Server / computer",
    "_workstation" to "Computer", "_companion-link" to "Apple device",
    "mediarenderer" to "Media player / TV", "internetgatewaydevice" to "Router / gateway",
)
private val DEVID_PORTS = mapOf(
    9100 to "Printer", 631 to "Printer", 515 to "Printer", 554 to "IP camera",
    32400 to "Plex media server", 8008 to "Chromecast / smart TV",
    8009 to "Chromecast / smart TV", 62078 to "iPhone / iPad", 445 to "Windows / SMB host",
    3389 to "Windows (RDP)", 5000 to "NAS / media",
)

fun guessDeviceType(
    vendor: String = "",
    hostname: String = "",
    services: List<String> = emptyList(),
    ports: List<Int> = emptyList(),
): String {
    val svc = services.joinToString(" ").lowercase()
    for ((token, label) in DEVID_SERVICE) if (svc.contains(token)) return label
    val host = hostname.lowercase()
    for (key in listOf("iphone", "ipad", "macbook", "appletv")) if (host.contains(key)) return "Apple device"
    if (host.contains("printer")) return "Printer"
    for (port in ports) DEVID_PORTS[port]?.let { return it }
    val vend = vendor.lowercase()
    for ((token, label) in DEVID_VENDOR) if (vend.contains(token)) return label
    return ""
}

// ---- mDNS wire helpers ----------------------------------------------------

private class MdnsResult {
    val instances = mutableSetOf<String>()
    val addrs = mutableMapOf<String, MutableSet<String>>()
}

private class SsdpDevice(val ip: String) {
    var server = ""
    var location = ""
    val st = mutableSetOf<String>()
}

private val MDNS_TYPES = listOf(
    "_services._dns-sd._udp.local", "_http._tcp.local", "_ssh._tcp.local",
    "_workstation._tcp.local", "_smb._tcp.local", "_afpovertcp._tcp.local",
    "_ipp._tcp.local", "_printer._tcp.local", "_airplay._tcp.local", "_raop._tcp.local",
    "_googlecast._tcp.local", "_spotify-connect._tcp.local", "_sonos._tcp.local",
    "_hap._tcp.local", "_homekit._tcp.local", "_companion-link._tcp.local",
    "_device-info._tcp.local",
)

private fun buildMdnsQuery(names: List<String>): ByteArray {
    val out = ArrayList<Byte>()
    fun u16(v: Int) { out.add((v ushr 8).toByte()); out.add(v.toByte()) }
    u16(0); u16(0); u16(names.size); u16(0); u16(0); u16(0)
    for (name in names) {
        for (label in name.trim('.').split(".")) {
            out.add(label.length.toByte()); label.forEach { out.add(it.code.toByte()) }
        }
        out.add(0); u16(12); u16(1)   // QTYPE PTR, QCLASS IN
    }
    return out.toByteArray()
}

private fun mdnsReadName(buf: ByteArray, start: Int): Pair<String, Int> {
    val parts = ArrayList<String>()
    var o = start; var jumped = false; var after = start
    var guard = 0
    while (guard++ < 128) {
        if (o >= buf.size) break
        val b = buf[o].toInt() and 0xFF
        if (b == 0) { if (!jumped) after = o + 1; break }
        if (b and 0xC0 == 0xC0) {
            if (o + 1 >= buf.size) break
            val ptr = (b and 0x3F shl 8) or (buf[o + 1].toInt() and 0xFF)
            if (!jumped) after = o + 2
            o = ptr; jumped = true
        } else {
            if (o + 1 + b > buf.size) break
            parts.add(String(buf, o + 1, b)); o += b + 1
        }
    }
    return parts.joinToString(".") to after
}

private fun parseMdns(buf: ByteArray, len: Int, res: MdnsResult) {
    runCatching {
        fun u16(o: Int) = (buf[o].toInt() and 0xFF shl 8) or (buf[o + 1].toInt() and 0xFF)
        val qd = u16(4); val counts = u16(6) + u16(8) + u16(10)
        var off = 12
        repeat(qd) { off = mdnsReadName(buf, off).second; off += 4 }
        repeat(counts) {
            if (off + 10 > len) return@runCatching
            val (name, next) = mdnsReadName(buf, off)
            off = next
            val type = u16(off); val rdlen = u16(off + 8); val rd = off + 10
            when (type) {
                12 -> { res.instances.add(mdnsReadName(buf, rd).first); res.instances.add(name) }
                33 -> res.instances.add(name)   // SRV target -> this service instance exists
                1 -> if (rdlen == 4) {
                    val ip = (0..3).joinToString(".") { (buf[rd + it].toInt() and 0xFF).toString() }
                    if (name.endsWith(".local")) res.addrs.getOrPut(ip) { mutableSetOf() }.add(name)
                }
            }
            off = rd + rdlen
        }
    }
}

// ---- internet / speed helpers ---------------------------------------------

private const val NET_UA = "Mozilla/5.0 (compatible; hi3-nettools)"

private fun tcpLatency(host: String, port: Int, timeoutMs: Int): Double? = runCatching {
    val t0 = System.nanoTime()
    Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
    (System.nanoTime() - t0) / 1e6
}.getOrNull()

private fun publicInfo(): org.json.JSONObject? = runCatching {
    val c = (URL("https://ipinfo.io/json").openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"; connectTimeout = 10000; readTimeout = 10000
        setRequestProperty("User-Agent", NET_UA)
    }
    c.inputStream.bufferedReader().use { org.json.JSONObject(it.readText()) }
}.getOrNull()

private fun isIpv4(s: String): Boolean =
    Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(s) &&
        s.split(".").all { (it.toIntOrNull() ?: 999) in 0..255 }

/** Public DNS resolvers queried by the DNS Propagation tool (provider, IP). */
private val PUBLIC_RESOLVERS: List<Pair<String, String>> = listOf(
    "Google" to "8.8.8.8",
    "Google 2" to "8.8.4.4",
    "Cloudflare" to "1.1.1.1",
    "Cloudflare 2" to "1.0.0.1",
    "Quad9" to "9.9.9.9",
    "OpenDNS" to "208.67.222.222",
    "Level3" to "4.2.2.2",
    "Verisign" to "64.6.64.6",
    "DNS.WATCH" to "84.200.69.80",
    "Comodo" to "8.26.56.26",
    "AdGuard" to "94.140.14.14",
    "Yandex" to "77.88.8.8",
)

/** One RIPEstat data call, e.g. prefix-overview / looking-glass / as-overview. */
private fun ripeStat(call: String, resource: String): org.json.JSONObject? = runCatching {
    val url = "https://stat.ripe.net/data/$call/data.json?resource=" +
        java.net.URLEncoder.encode(resource, "UTF-8") + "&sourceapp=hi3-nettools"
    val c = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"; connectTimeout = 15000; readTimeout = 25000
        setRequestProperty("User-Agent", NET_UA)
    }
    c.inputStream.bufferedReader().use { org.json.JSONObject(it.readText()) }
}.getOrNull()

/** IODA outage summary: most-disrupted entities (country/region/asn) in a window. */
private fun iodaOutages(scope: String, from: Long, until: Long, limit: Int,
                        related: String = ""): org.json.JSONObject? =
    runCatching {
        var url = "https://api.ioda.inetintel.cc.gatech.edu/v2/outages/summary" +
            "?from=$from&until=$until&entityType=$scope&limit=$limit"
        if (related.isNotEmpty())
            url += "&relatedTo=" + java.net.URLEncoder.encode(related, "UTF-8")
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = 15000; readTimeout = 20000
            setRequestProperty("User-Agent", NET_UA)
        }
        c.inputStream.bufferedReader().use { org.json.JSONObject(it.readText()) }
    }.getOrNull()

private fun speedRequest(url: String, upload: ByteArray? = null): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = if (upload != null) "POST" else "GET"
        connectTimeout = 15000; readTimeout = 60000
        setRequestProperty("User-Agent", NET_UA)
        if (upload != null) {
            doOutput = true; setRequestProperty("Content-Type", "application/octet-stream")
        }
    }

private fun speedLatency(samples: Int): Pair<Double, Double> {
    val times = ArrayList<Double>()
    repeat(samples) {
        val t0 = System.nanoTime()
        runCatching {
            speedRequest("https://speed.cloudflare.com/__down?bytes=1").inputStream.use { it.readBytes() }
            times.add((System.nanoTime() - t0) / 1e6)
        }
    }
    if (times.isEmpty()) return 0.0 to 0.0
    return times.min() to times.average()
}

private fun channelOf(freqMhz: Int): Int = when {
    freqMhz == 2484 -> 14
    freqMhz in 2412..2472 -> (freqMhz - 2412) / 5 + 1
    freqMhz in 5000..5900 -> (freqMhz - 5000) / 5
    freqMhz in 5955..7115 -> (freqMhz - 5955) / 5 + 1   // 6 GHz
    else -> 0
}

private fun nowHms(): String =
    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

/**
 * Minimal UDP DNS client — enough for the common record types, working against
 * any resolver (including a private/internal one) with no external dependency.
 */
/** A hand-rolled SNMP v1/v2c client over UDP 161: BER-encoded GET and GETNEXT,
 *  enough to read the system group, walk the interface table, or dump a subtree.
 *  No external library; mirrors the DNS client's approach. */
private object Snmp {
    data class VarBind(val oid: String, val value: String, val type: Int)

    fun get(host: String, community: String, v2c: Boolean, oids: List<String>,
            port: Int, timeoutMs: Int): List<VarBind> =
        request(host, community, v2c, 0xA0, oids, port, timeoutMs)

    /** GETNEXT walk under [baseOid], stopping when the OID leaves the subtree. */
    fun walk(host: String, community: String, v2c: Boolean, baseOid: String,
             port: Int, timeoutMs: Int, max: Int): List<VarBind> {
        val out = ArrayList<VarBind>()
        var cur = baseOid
        var n = 0
        while (n < max) {
            val resp = request(host, community, v2c, 0xA1, listOf(cur), port, timeoutMs)
            if (resp.isEmpty()) break
            val vb = resp[0]
            if (vb.type == 0x80 || vb.type == 0x81 || vb.type == 0x82) break
            if (vb.oid != baseOid && !vb.oid.startsWith("$baseOid.")) break
            if (vb.oid == cur) break   // no forward progress: stop
            out.add(vb); cur = vb.oid; n++
        }
        return out
    }

    private fun request(host: String, community: String, v2c: Boolean, pduTag: Int,
                        oids: List<String>, port: Int, timeoutMs: Int): List<VarBind> {
        val reqId = (Math.random() * 0x7fffffff).toInt()
        val pkt = buildRequest(if (v2c) 1 else 0, community, pduTag, reqId, oids)
        DatagramSocket().use { sock ->
            sock.soTimeout = timeoutMs
            val dst = InetAddress.getByName(host)
            sock.send(DatagramPacket(pkt, pkt.size, dst, port))
            val buf = ByteArray(8192)
            val resp = DatagramPacket(buf, buf.size)
            sock.receive(resp)
            return parse(buf.copyOf(resp.length))
        }
    }

    // ---- BER encoding ----
    private fun len(n: Int): ByteArray {
        if (n < 0x80) return byteArrayOf(n.toByte())
        val bytes = ArrayList<Byte>(); var v = n
        while (v > 0) { bytes.add(0, v.toByte()); v = v ushr 8 }
        return byteArrayOf((0x80 or bytes.size).toByte()) + bytes.toByteArray()
    }
    private fun tlv(tag: Int, body: ByteArray) = byteArrayOf(tag.toByte()) + len(body.size) + body
    private fun encInt(v: Long): ByteArray {
        val bytes = ArrayList<Byte>(); var value = v
        if (value == 0L) bytes.add(0)
        else { while (value > 0) { bytes.add(0, (value and 0xff).toByte()); value = value shr 8 }
            if (bytes[0].toInt() and 0x80 != 0) bytes.add(0, 0) }
        return tlv(0x02, bytes.toByteArray())
    }
    private fun base128(v: Long): List<Byte> {
        if (v == 0L) return listOf(0)
        val tmp = ArrayList<Byte>(); var x = v
        while (x > 0) { tmp.add(0, (x and 0x7f).toByte()); x = x ushr 7 }
        for (i in 0 until tmp.size - 1) tmp[i] = (tmp[i].toInt() or 0x80).toByte()
        return tmp
    }
    private fun encOid(oid: String): ByteArray {
        val parts = oid.trim('.').split(".").map { it.toLong() }
        val body = ArrayList<Byte>()
        body.addAll(base128(parts[0] * 40 + parts[1]))
        for (i in 2 until parts.size) body.addAll(base128(parts[i]))
        return tlv(0x06, body.toByteArray())
    }
    private fun buildRequest(version: Int, community: String, pduTag: Int,
                             reqId: Int, oids: List<String>): ByteArray {
        val varbinds = oids.map { tlv(0x30, encOid(it) + byteArrayOf(0x05, 0x00)) }
        val vbList = tlv(0x30, varbinds.fold(ByteArray(0)) { a, b -> a + b })
        val pdu = tlv(pduTag, encInt(reqId.toLong()) + encInt(0) + encInt(0) + vbList)
        return tlv(0x30, encInt(version.toLong()) + tlv(0x04, community.toByteArray()) + pdu)
    }

    // ---- BER decoding ----
    private class Cur(val b: ByteArray) { var i = 0 }
    private fun readTL(c: Cur): Pair<Int, Int> {
        val tag = c.b[c.i++].toInt() and 0xff
        var ln = c.b[c.i++].toInt() and 0xff
        if (ln and 0x80 != 0) {
            val n = ln and 0x7f; ln = 0
            repeat(n) { ln = (ln shl 8) or (c.b[c.i++].toInt() and 0xff) }
        }
        return Pair(tag, ln)
    }
    private fun parse(b: ByteArray): List<VarBind> {
        val c = Cur(b)
        readTL(c)                                   // outer SEQUENCE
        readTL(c).let { c.i += it.second }          // version
        readTL(c).let { c.i += it.second }          // community
        readTL(c)                                   // PDU
        readTL(c).let { c.i += it.second }          // request-id
        readTL(c).let { c.i += it.second }          // error-status
        readTL(c).let { c.i += it.second }          // error-index
        readTL(c)                                   // varbind list SEQUENCE
        val out = ArrayList<VarBind>()
        while (c.i < b.size) {
            val (vbTag, vbLen) = readTL(c)
            if (vbTag != 0x30) break
            val end = c.i + vbLen
            val (_, oidLen) = readTL(c)
            val oid = decodeOid(b, c.i, oidLen); c.i += oidLen
            val (valTag, valLen) = readTL(c)
            val value = renderValue(valTag, b, c.i, valLen); c.i += valLen
            out.add(VarBind(oid, value, valTag))
            c.i = end
        }
        return out
    }
    private fun decodeOid(b: ByteArray, start: Int, len: Int): String {
        val sb = StringBuilder(); var i = start; val end = start + len
        if (i < end) { val f = b[i++].toInt() and 0xff; sb.append(f / 40).append('.').append(f % 40) }
        var v = 0L
        while (i < end) {
            val byte = b[i++].toInt() and 0xff
            v = (v shl 7) or (byte and 0x7f).toLong()
            if (byte and 0x80 == 0) { sb.append('.').append(v); v = 0 }
        }
        return sb.toString()
    }
    private fun renderValue(tag: Int, b: ByteArray, start: Int, len: Int): String {
        val end = start + len
        return when (tag) {
            0x02, 0x41, 0x42, 0x43, 0x46 -> {
                var v = 0L; for (i in start until end) v = (v shl 8) or (b[i].toLong() and 0xff)
                if (tag == 0x43) humanSecs((v / 100).toInt()) else v.toString()
            }
            0x04 -> {
                val raw = b.copyOfRange(start, end)
                if (raw.isNotEmpty() && raw.all { val x = it.toInt(); x == 9 || x == 10 || x == 13 || x in 32..126 })
                    String(raw, Charsets.US_ASCII)
                else raw.joinToString(":") { "%02x".format(it) }
            }
            0x06 -> decodeOid(b, start, len)
            0x40 -> (start until end).joinToString(".") { (b[it].toInt() and 0xff).toString() }
            0x05 -> ""
            0x80 -> "(no such object)"
            0x81 -> "(no such instance)"
            0x82 -> "(end of MIB)"
            else -> b.copyOfRange(start, end).joinToString(":") { "%02x".format(it) }
        }
    }
}

private object DnsClient {
    fun query(server: String, name: String, type: String): List<String> {
        val qtype = typeCode(type)
        val id = (Math.random() * 65535).toInt()
        val query = buildQuery(id, name, qtype)
        DatagramSocket().use { sock ->
            sock.soTimeout = 4000
            val dst = InetAddress.getByName(server)
            sock.send(DatagramPacket(query, query.size, dst, 53))
            val buf = ByteArray(4096)
            val resp = DatagramPacket(buf, buf.size)
            sock.receive(resp)
            val records = parse(buf, resp.length, qtype)
            val truncated = (buf[2].toInt() and 0x02) != 0   // TC bit in the flags
            if (records.isEmpty() && truncated) {
                throw IllegalStateException(
                    "response truncated (record too large for UDP). TCP queries aren't " +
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
        // Header: 1 question, 0 answers/authority, 1 additional (the EDNS0 OPT below).
        u16(id); u16(0x0100); u16(1); u16(0); u16(0); u16(1)
        for (label in name.trim('.').split(".")) {
            out.add(label.length.toByte()); label.forEach { out.add(it.code.toByte()) }
        }
        out.add(0); u16(qtype); u16(1)
        // EDNS0 OPT record: advertise a 4096-byte UDP buffer so large answers
        // (e.g. a domain's full TXT/SPF set) come back without truncation.
        out.add(0)            // root name
        u16(41)               // TYPE = OPT
        u16(4096)             // CLASS = requestor UDP payload size
        u16(0); u16(0)        // TTL (extended rcode, version, flags) = 0
        u16(0)                // RDLEN = 0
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
