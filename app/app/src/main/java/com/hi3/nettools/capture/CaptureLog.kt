package com.hi3.nettools.capture

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One observed DNS lookup. */
data class DnsEntry(
    val timeMillis: Long,
    val domain: String,
    val type: String,
    val answers: List<String>,
)

/**
 * Shared, Compose-observable state for the DNS capture. The VpnService writes
 * here (on the main thread) and the CaptureScreen reads it. Kept as a process
 * singleton because the service and the UI run in the same process.
 */
object CaptureLog {
    private const val MAX_ENTRIES = 1000
    private val main = Handler(Looper.getMainLooper())

    val entries = mutableStateListOf<DnsEntry>()
    var running by mutableStateOf(false)
        private set
    var queries by mutableStateOf(0)
        private set
    var status by mutableStateOf("")

    fun setRunning(on: Boolean) = main.post { running = on }

    fun add(entry: DnsEntry) = main.post {
        entries.add(0, entry)
        queries += 1
        while (entries.size > MAX_ENTRIES) entries.removeAt(entries.size - 1)
    }

    fun clear() = main.post { entries.clear(); queries = 0 }
}
