package com.hi3.nettools.ssh

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import android.os.Process as AndroidProcess

/**
 * A shell running on the device itself, with no network and no engine. It spawns
 * the system shell (/system/bin/sh) as an unprivileged process in the app's own
 * sandbox, then bridges it to the terminal view the same way [SshTerminal] does.
 *
 * Handy on an isolated network for quick checks that need no target: `getprop`,
 * `ip addr`, `cat /proc/net/route`, `ping -c 4 <host>`, `ps`, and the like. It
 * runs with the app's permissions, so anything needing root will be refused by
 * the OS, and there is no PTY, so there is no prompt and full-screen programs
 * will not render. Typed commands are echoed back so the log stays readable.
 */
class LocalShell(private val workingDir: File? = null) : TermBackend {

    override val state = MutableStateFlow(SshTerminal.State.Idle)
    override val output = MutableStateFlow("")

    private var process: Process? = null
    private var stdin: OutputStream? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val buffer = StringBuilder()

    fun start() {
        if (state.value == SshTerminal.State.Connecting ||
            state.value == SshTerminal.State.Connected) return
        buffer.setLength(0); output.value = ""
        state.value = SshTerminal.State.Connecting
        append("· starting local shell on this device\n")
        scope.launch {
            try {
                // Run interactively (-i) so the shell prints its prompt straight away and
                // again after each command, like a real terminal. With no PTY that costs
                // two harmless startup warnings, which append() filters out; the prompt
                // itself goes to stderr, so stderr is merged in to keep it visible.
                val pb = ProcessBuilder(SHELL, "-i")
                    .redirectErrorStream(true)
                workingDir?.let { if (it.isDirectory) pb.directory(it) }
                // The shell's default prompt is the full working-directory path, which
                // eats most of a portrait line. mksh (Android's sh) resets PS1 at
                // interactive startup, so an exported PS1 is ignored. Instead point its
                // ENV at a tiny rc file that sets a plain "$ " prompt; mksh sources ENV
                // before printing its first prompt, so even that first one is short.
                val rc = workingDir?.let { runCatching {
                    File(it, ".nettools_mkshrc").apply {
                        writeText("PS1='$ '\nPS2='> '\n")
                    }
                }.getOrNull() }
                if (rc != null) pb.environment()["ENV"] = rc.absolutePath
                val p = pb.start()
                process = p
                stdin = p.outputStream
                state.value = SshTerminal.State.Connected
                append("· running ${SHELL} as uid shell (unprivileged, no root)\n\n")
                pump(p.inputStream)
            } catch (e: Exception) {
                append("\n! ${e.message ?: e.javaClass.simpleName}\n")
                append("! could not start a local shell on this device\n")
                state.value = SshTerminal.State.Error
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
            // process ended or stream closed; fall through to the closed notice
        } finally {
            if (state.value == SshTerminal.State.Connected) {
                append("\n· shell exited\n")
                state.value = SshTerminal.State.Closed
            }
            cleanup()
        }
    }

    override fun send(text: String) {
        val o = stdin ?: return
        // No PTY means the shell can't echo keystrokes, so mirror the typed line. The
        // shell's own prompt is already on the line ahead of it, so this reads like
        // "<prompt> <command>" without adding a prompt marker of our own.
        if (text.isNotEmpty()) append(text)
        scope.launch {
            runCatching { o.write(text.toByteArray(Charsets.UTF_8)); o.flush() }
        }
    }

    override fun sendBytes(vararg bytes: Int) {
        // There is no PTY, so the kernel line discipline that turns ^C into SIGINT and
        // ^D into EOF does not exist here: a raw 3 or 4 byte would just sit unread in the
        // foreground program's stdin (why a continuous ping could not be stopped). Handle
        // the two that carry signal/EOF meaning ourselves; pass the rest through literally.
        when {
            bytes.size == 1 && bytes[0] == CTRL_C -> interrupt()
            bytes.size == 1 && bytes[0] == CTRL_D -> endOfFile()
            else -> {
                val o = stdin ?: return
                scope.launch {
                    runCatching { o.write(ByteArray(bytes.size) { bytes[it].toByte() }); o.flush() }
                }
            }
        }
    }

    /** Ctrl-C: SIGINT the shell's foreground child (e.g. a running ping), the way a
     *  terminal would, while sparing the shell itself so the session stays alive. */
    private fun interrupt() {
        append("^C\n")
        val kids = shellPid()?.let { descendants(it) }.orEmpty()
        if (kids.isEmpty()) {
            // Nothing is running; nudge the shell to print a fresh prompt, like ^C at an
            // empty prompt on a real terminal.
            val o = stdin ?: return
            scope.launch { runCatching { o.write('\n'.code); o.flush() } }
            return
        }
        // Signal children before their parents so a child dies before its wrapper shell
        // can react; the shell we started (the root) is never in this list.
        scope.launch {
            for (pid in kids.asReversed()) runCatching { AndroidProcess.sendSignal(pid, SIGINT) }
        }
    }

    /** Ctrl-D: end-of-file. At an idle prompt this exits the shell, as a terminal does;
     *  while a program is reading input, forward a literal EOT so that program sees it. */
    private fun endOfFile() {
        val kids = shellPid()?.let { descendants(it) }.orEmpty()
        if (kids.isNotEmpty()) {
            val o = stdin ?: return
            scope.launch { runCatching { o.write(CTRL_D); o.flush() } }
            return
        }
        append("^D\n")
        // Closing stdin sends real EOF to the shell, which then exits; the output pump
        // sees the stream end and reports the shell closed.
        runCatching { stdin?.close() }
    }

    /** The pid of the shell process we started, or null if it is not running.
     *  Android's java.lang.Process does not expose pid(), so read the implementation's
     *  private `pid` field (java.lang.ProcessImpl on current Android). */
    private fun shellPid(): Int? {
        val p = process ?: return null
        var cls: Class<*>? = p.javaClass
        while (cls != null) {
            val field = runCatching { cls!!.getDeclaredField("pid") }.getOrNull()
            if (field != null) {
                return runCatching { field.isAccessible = true; field.getInt(p) }.getOrNull()
            }
            cls = cls.superclass
        }
        return null
    }

    /** Every descendant pid of [root] (the shell), found by walking /proc. Children of
     *  our shell share the app's uid, so they are visible to us even under hidepid. */
    private fun descendants(root: Int): List<Int> {
        val childrenOf = HashMap<Int, MutableList<Int>>()
        File("/proc").listFiles { f -> f.isDirectory && f.name.all(Char::isDigit) }
            ?.forEach { d ->
                val pid = d.name.toIntOrNull() ?: return@forEach
                val stat = runCatching { File(d, "stat").readText() }.getOrNull() ?: return@forEach
                // Format: "pid (comm) state ppid ...". comm may hold spaces or ')', so read
                // the fields after the final ')': [0]=state, [1]=ppid.
                val close = stat.lastIndexOf(')')
                if (close < 0) return@forEach
                val fields = stat.substring(close + 1).trim().split(Regex("\\s+"))
                val ppid = fields.getOrNull(1)?.toIntOrNull() ?: return@forEach
                childrenOf.getOrPut(ppid) { mutableListOf() }.add(pid)
            }
        val out = mutableListOf<Int>()
        val stack = ArrayDeque<Int>().apply { childrenOf[root]?.let { addAll(it) } }
        while (stack.isNotEmpty()) {
            val p = stack.removeLast()
            out.add(p)
            childrenOf[p]?.let { stack.addAll(it) }
        }
        return out
    }

    override fun disconnect() {
        if (state.value == SshTerminal.State.Connected ||
            state.value == SshTerminal.State.Connecting) {
            append("\n· shell stopped\n")
        }
        state.value = SshTerminal.State.Closed
        cleanup()
    }

    override fun dispose() {
        cleanup()
        scope.cancel()
    }

    private fun cleanup() {
        runCatching { stdin?.close() }
        runCatching { process?.destroy() }
        stdin = null; process = null
    }

    private fun append(raw: String) {
        var clean = SshTerminal.sanitize(raw)
        // Drop the two cosmetic warnings an interactive shell prints when it has no
        // controlling terminal. Only touch chunks that contain them, so ordinary
        // output is never reflowed.
        if (clean.contains("tty fd") || clean.contains("job control")) {
            clean = clean.lineSequence().filterNot {
                it.contains("can't find tty fd") || it.contains("won't have full job control")
            }.joinToString("\n")
        }
        buffer.append(clean)
        if (buffer.length > MAX_BUFFER) buffer.delete(0, buffer.length - KEEP_BUFFER)
        output.value = buffer.toString()
    }

    companion object {
        private const val SHELL = "/system/bin/sh"
        private const val MAX_BUFFER = 140_000
        private const val KEEP_BUFFER = 110_000
        private const val CTRL_C = 3
        private const val CTRL_D = 4
        private const val SIGINT = 2
    }
}
