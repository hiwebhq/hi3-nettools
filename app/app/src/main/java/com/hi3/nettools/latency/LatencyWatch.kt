package com.hi3.nettools.latency

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.util.Calendar
import kotlin.system.measureTimeMillis

/** A point-in-time read of one host's latency record. Immutable, rebuilt each tick. */
data class HostStat(
    val target: String,
    val ip: String,
    val sent: Int,
    val recv: Int,
    val lastMs: Int,          // most recent round trip, or -1 for a timeout
    val minMs: Int,
    val maxMs: Int,
    val avgMs: Int,
    val series: List<Int>,    // recent per-sample RTTs, -1 for a loss, oldest first
    val hourAvg: List<Int>,   // 24 entries: average ms per hour of day, -1 if no data
) {
    val lossPct: Int get() = if (sent == 0) 0 else (sent - recv) * 100 / sent
}

/**
 * Long-running latency monitor: pings a list of hosts on a fixed interval over an
 * extended period (hours), keeping per-host min/avg/max, packet loss, a rolling
 * sample series for the chart, and a per-hour-of-day average so you can read the
 * best and worst times to move traffic.
 *
 * It is a process singleton so a run survives leaving and returning to the screen,
 * and it is paired with [LatencyWatchService], a foreground service that keeps the
 * process alive (with an ongoing notification) so a run continues with the screen
 * off. A run ends only when the user stops it, or the app process ends.
 */
object LatencyWatch {

    private const val SERIES_CAP = 240      // samples kept for the live chart, per host
    private const val PING_TIMEOUT_MS = 1500

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var loop: Job? = null

    // Compose-observable state read by the screen.
    var running by mutableStateOf(false)
        private set
    var hosts by mutableStateOf<List<HostStat>>(emptyList())
        private set
    var samples by mutableStateOf(0)
        private set
    var startedAtMs by mutableStateOf(0L)
        private set
    var intervalMs by mutableStateOf(5000L)
        private set

    private val accs = LinkedHashMap<String, Acc>()

    /** Mutable accumulator kept off the UI; snapshotted into [HostStat] each tick. */
    private class Acc(val target: String) {
        @Volatile var ip = ""
        var sent = 0; var recv = 0
        var last = -1
        var min = Int.MAX_VALUE; var max = 0
        var sum = 0L
        val series = ArrayDeque<Int>()
        val hourSum = LongArray(24); val hourCnt = IntArray(24)

        fun record(rttMs: Int, hour: Int) {
            sent++
            series.addLast(rttMs)
            while (series.size > SERIES_CAP) series.removeFirst()
            if (rttMs >= 0) {
                recv++; sum += rttMs
                if (rttMs < min) min = rttMs
                if (rttMs > max) max = rttMs
                hourSum[hour] += rttMs; hourCnt[hour]++
            }
            last = rttMs
        }

        fun snapshot(): HostStat = HostStat(
            target = target, ip = ip, sent = sent, recv = recv, lastMs = last,
            minMs = if (min == Int.MAX_VALUE) 0 else min, maxMs = max,
            avgMs = if (recv > 0) (sum / recv).toInt() else 0,
            series = series.toList(),
            hourAvg = IntArray(24) { h -> if (hourCnt[h] > 0) (hourSum[h] / hourCnt[h]).toInt() else -1 }.toList(),
        )
    }

    /** Start (or restart) a run against [targets] at [everyMs], and bring up the
     *  foreground service so it keeps running with the screen off. */
    fun start(context: Context, targets: List<String>, everyMs: Long) {
        val clean = targets.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) return
        stopLoop()
        accs.clear()
        clean.forEach { accs[it] = Acc(it) }
        intervalMs = everyMs.coerceIn(1000L, 300_000L)
        samples = 0
        startedAtMs = System.currentTimeMillis()
        publish()
        running = true
        LatencyWatchService.start(context, clean.size)
        loop = scope.launch {
            while (isActive) {
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                coroutineScope {
                    accs.values.map { acc -> async { pingOnce(acc, hour) } }.awaitAll()
                }
                samplesInc()
                publish()
                delay(intervalMs)
            }
        }
    }

    private suspend fun pingOnce(acc: Acc, hour: Int) {
        val addr = runCatching {
            InetAddress.getByName(acc.target).also { if (acc.ip.isEmpty()) acc.ip = it.hostAddress ?: "" }
        }.getOrNull()
        val rtt = if (addr == null) -1 else {
            var ok = false
            val ms = measureTimeMillis { ok = runCatching { addr.isReachable(PING_TIMEOUT_MS) }.getOrDefault(false) }
            if (ok) ms.toInt() else -1
        }
        acc.record(rtt, hour)
    }

    /** Stop the run but keep the collected data on screen for review and export.
     *  Called from the UI (main) thread, so [running] is set directly: posting it
     *  would race a just-issued start() that set it true. */
    fun stop(context: Context) {
        stopLoop()
        running = false
        LatencyWatchService.stop(context)
    }

    /** Cancel the ping loop only; does not touch [running] (start/stop own that). */
    private fun stopLoop() {
        loop?.cancel()
        loop = null
    }

    /** Discard the run and its data. */
    fun clear(context: Context) {
        stop(context)
        accs.clear()
        hosts = emptyList(); samples = 0; startedAtMs = 0L
    }

    private fun samplesInc() = main.post { samples += 1 }

    private fun publish() {
        val snap = accs.values.map { it.snapshot() }
        main.post { hosts = snap }
    }
}
