package com.hi3.nettools.ssh

import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties

/**
 * A live SSH session running directly on the device (no engine, no server).
 *
 * It opens a shell channel with a PTY and bridges it to the UI: output accrues
 * in [output], keystrokes go through [send]. This is the interactive terminal
 * the Python engine's `ssh` tool can't be (that one runs a single command). A
 * direct TCP connection from the phone to the host, so it works in either engine
 * mode and on an isolated network.
 *
 * Output is sanitised for a scrolling text view: ANSI colour/cursor escapes are
 * stripped and lone carriage returns dropped. Line-oriented work reads cleanly;
 * full-screen programs (vim, htop, less) drive a real cursor and won't render.
 */
class SshTerminal : TermBackend {

    enum class State { Idle, Connecting, Connected, Closed, Error }

    data class Config(
        val host: String,
        val port: Int,
        val user: String,
        val password: String?,
        val privateKey: String?,
        val passphrase: String?,
    )

    override val state = MutableStateFlow(State.Idle)
    override val output = MutableStateFlow("")

    private var session: Session? = null
    private var channel: ChannelShell? = null
    private var out: OutputStream? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val buffer = StringBuilder()

    fun connect(cfg: Config) {
        if (state.value == State.Connecting || state.value == State.Connected) return
        buffer.setLength(0); output.value = ""
        state.value = State.Connecting
        append("· connecting to ${cfg.user}@${cfg.host}:${cfg.port}\n")
        scope.launch {
            try {
                val jsch = JSch()
                if (!cfg.privateKey.isNullOrBlank()) {
                    jsch.addIdentity(
                        "key",
                        cfg.privateKey.toByteArray(),
                        null,
                        cfg.passphrase?.takeIf { it.isNotEmpty() }?.toByteArray(),
                    )
                }
                val s = jsch.getSession(cfg.user, cfg.host, cfg.port)
                if (!cfg.password.isNullOrBlank()) s.setPassword(cfg.password)
                // Pentest posture: accept a host on first contact, but surface its
                // fingerprint so the operator can eyeball it.
                val props = Properties().apply { put("StrictHostKeyChecking", "no") }
                s.setConfig(props)
                s.connect(CONNECT_TIMEOUT_MS)
                session = s
                runCatching { s.hostKey }.getOrNull()?.let { hk ->
                    append("· host key ${hk.type} ${hk.getFingerPrint(jsch)}\n")
                }

                val ch = s.openChannel("shell") as ChannelShell
                ch.setPtyType("xterm", PTY_COLS, PTY_ROWS, 0, 0)
                val input = ch.inputStream
                out = ch.outputStream
                ch.connect(CHANNEL_TIMEOUT_MS)
                channel = ch
                state.value = State.Connected
                append("· connected\n\n")
                pump(input)
            } catch (e: Exception) {
                append("\n! ${e.message ?: e.javaClass.simpleName}\n")
                state.value = State.Error
                cleanup()
            }
        }
    }

    private fun pump(input: InputStream) {
        val buf = ByteArray(8192)
        try {
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                append(String(buf, 0, n, Charsets.UTF_8))
            }
        } catch (_: Exception) {
            // connection dropped; fall through to the closed notice
        } finally {
            if (state.value == State.Connected) {
                append("\n· session closed\n")
                state.value = State.Closed
            }
            cleanup()
        }
    }

    /** Send literal text (a command line should include its own "\n"). */
    override fun send(text: String) {
        val o = out ?: return
        scope.launch {
            runCatching { o.write(text.toByteArray(Charsets.UTF_8)); o.flush() }
        }
    }

    /** Send a raw control byte (Ctrl-C = 3, Tab = 9, Esc = 27, …). */
    override fun sendBytes(vararg bytes: Int) {
        val o = out ?: return
        scope.launch {
            runCatching { o.write(ByteArray(bytes.size) { bytes[it].toByte() }); o.flush() }
        }
    }

    override fun disconnect() {
        if (state.value == State.Connected || state.value == State.Connecting) {
            append("\n· disconnected\n")
        }
        state.value = State.Closed
        cleanup()
    }

    override fun dispose() {
        cleanup()
        scope.cancel()
    }

    private fun cleanup() {
        runCatching { channel?.disconnect() }
        runCatching { session?.disconnect() }
        channel = null; session = null; out = null
    }

    private fun append(raw: String) {
        buffer.append(sanitize(raw))
        if (buffer.length > MAX_BUFFER) buffer.delete(0, buffer.length - KEEP_BUFFER)
        output.value = buffer.toString()
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15000
        private const val CHANNEL_TIMEOUT_MS = 10000
        private const val PTY_COLS = 100
        private const val PTY_ROWS = 40
        private const val MAX_BUFFER = 140_000
        private const val KEEP_BUFFER = 110_000

        private val CSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")   // colour / cursor
        private val OSC = Regex("\u001B][^\u0007\u001B]*(?:\u0007|\u001B\\\\)")  // title etc.
        private val OTHER_ESC = Regex("\u001B[()][AB0-9]")       // charset selects

        /** Strip escape sequences and lone CRs so a plain text view stays legible. */
        fun sanitize(s: String): String {
            var t = s.replace(OSC, "").replace(CSI, "").replace(OTHER_ESC, "")
            t = t.replace("\r\n", "\n").replace("\r", "")
            // Drop remaining C0 control chars except newline and tab.
            return buildString(t.length) {
                for (c in t) if (c == '\n' || c == '\t' || c.code >= 0x20) append(c)
            }
        }
    }
}
