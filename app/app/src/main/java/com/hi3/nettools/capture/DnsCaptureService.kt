package com.hi3.nettools.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hi3.nettools.MainActivity
import com.hi3.nettools.R
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.concurrent.thread

/**
 * A local VpnService that captures only the device's DNS lookups and leaves all
 * other traffic on the normal network, so connectivity is unaffected. It routes
 * a sentinel DNS address through the tunnel, reads each query, forwards it to the
 * real upstream resolver over a protected socket, logs the domain and answers,
 * and writes the reply back. No root. Authorized use only.
 */
class DnsCaptureService : VpnService() {

    private var tunnel: ParcelFileDescriptor? = null
    private var worker: Thread? = null
    @Volatile private var running = false
    private lateinit var upstream: InetAddress

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stop(); return START_NOT_STICKY }
        if (running) return START_STICKY
        start()
        return START_STICKY
    }

    private fun start() {
        upstream = realUpstreamResolver()
        val tun = Builder()
            .setSession("Hi3-NetTools DNS Capture")
            .addAddress(TUN_ADDR, 32)
            .addDnsServer(SENTINEL_DNS)
            .addRoute(SENTINEL_DNS, 32)
            .setBlocking(true)
            .establish()
        if (tun == null) { CaptureLog.status = "could not establish the VPN"; stopSelf(); return }
        tunnel = tun
        running = true
        CaptureLog.setRunning(true)
        CaptureLog.status = "capturing DNS (upstream ${upstream.hostAddress})"
        startForegroundNotice()
        worker = thread(name = "dns-capture") { loop(tun) }
    }

    private fun loop(tun: ParcelFileDescriptor) {
        val input = FileInputStream(tun.fileDescriptor)
        val output = FileOutputStream(tun.fileDescriptor)
        val packet = ByteArray(32767)
        while (running) {
            val n = try { input.read(packet) } catch (e: Exception) { break }
            if (n <= 0) continue
            runCatching { handle(packet, n, output) }
        }
    }

    /** Parse one IPv4/UDP/DNS query, forward it, log the answer, write the reply. */
    private fun handle(packet: ByteArray, len: Int, output: FileOutputStream) {
        if (len < 28) return
        if ((packet[0].toInt() and 0xf0) != 0x40) return   // IPv4 only
        val ihl = (packet[0].toInt() and 0x0f) * 4
        if (packet[9].toInt() != 17) return                // UDP only
        val srcIp = packet.copyOfRange(12, 16)
        val dstIp = packet.copyOfRange(16, 20)
        val srcPort = u16(packet, ihl)
        val dstPort = u16(packet, ihl + 2)
        if (dstPort != 53) return
        val dnsStart = ihl + 8
        val dns = packet.copyOfRange(dnsStart, len)

        // Forward the query to the real resolver over a protected socket.
        val reply = forward(dns) ?: return

        val q = DnsPacket.parseQuestion(dns)
        if (q != null) {
            CaptureLog.add(DnsEntry(
                timeMillis = System.currentTimeMillis(),
                domain = q.first, type = q.second,
                answers = DnsPacket.parseAnswers(reply),
            ))
        }

        // Write the reply back: from the sentinel DNS to the app's source port.
        val out = DnsPacket.buildUdpIpv4(dstIp, srcIp, 53, srcPort, reply)
        synchronized(output) { output.write(out); output.flush() }
    }

    private fun forward(query: ByteArray): ByteArray? = runCatching {
        DatagramSocket().use { sock ->
            protect(sock)
            sock.soTimeout = 5000
            sock.send(DatagramPacket(query, query.size, upstream, 53))
            val buf = ByteArray(4096)
            val resp = DatagramPacket(buf, buf.size)
            sock.receive(resp)
            buf.copyOf(resp.length)
        }
    }.getOrNull()

    /** The device's real DNS server, captured before the VPN overrides it. */
    private fun realUpstreamResolver(): InetAddress {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val lp = cm?.activeNetwork?.let { cm.getLinkProperties(it) }
        val v4 = lp?.dnsServers?.firstOrNull { it is Inet4Address }
        return v4 ?: InetAddress.getByName("1.1.1.1")
    }

    private fun startForegroundNotice() {
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mgr.createNotificationChannel(NotificationChannel(
                CHANNEL, "DNS capture", NotificationManager.IMPORTANCE_LOW))
        }
        val tap = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Hi3-NetTools: DNS capture active")
            .setContentText("Logging this device's DNS lookups. Tap to open.")
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setOngoing(true)
            .setContentIntent(tap)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTE_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTE_ID, note)
        }
    }

    private fun stop() {
        running = false
        CaptureLog.setRunning(false)
        CaptureLog.status = "stopped"
        runCatching { tunnel?.close() }
        tunnel = null
        worker = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
            stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        running = false
        CaptureLog.setRunning(false)
        runCatching { tunnel?.close() }
        super.onDestroy()
    }

    private fun u16(b: ByteArray, at: Int) = ((b[at].toInt() and 0xff) shl 8) or (b[at + 1].toInt() and 0xff)

    companion object {
        private const val TUN_ADDR = "10.111.222.1"
        private const val SENTINEL_DNS = "10.111.222.2"
        private const val CHANNEL = "dns_capture"
        private const val NOTE_ID = 42
        const val ACTION_STOP = "com.hi3.nettools.capture.STOP"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, DnsCaptureService::class.java))
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, DnsCaptureService::class.java).setAction(ACTION_STOP))
        }
    }
}
