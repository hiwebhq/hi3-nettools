package com.hi3.nettools.ssh

import java.io.File

/**
 * Process-level owner of the live terminal backends, so a session survives leaving
 * and returning to the Terminal screen. The screen composable is torn down whenever
 * you navigate away; if it owned the backend, the shell (and any job it was running,
 * such as a ping) died with it. Holding the backend here instead keeps it running in
 * the background until the user explicitly disconnects, or the app process ends (for
 * example via the Power button in the header).
 */
object TerminalHost {

    /** The local on-device shell, if one has been started and not yet disconnected. */
    @Volatile
    var local: LocalShell? = null
        private set

    /** The SSH session backend. Created lazily and reused across screen entries. */
    @Volatile
    var ssh: SshTerminal? = null
        private set

    /** Reattach to a running local shell, or start a fresh one in [dir]. */
    @Synchronized
    fun startLocal(dir: File): LocalShell {
        local?.let { if (it.isLive()) return it else it.dispose() }
        return LocalShell(dir).also { it.start(); local = it }
    }

    /** The local shell to reattach to on screen entry, or null. A shell that has
     *  exited or been disconnected is cleared, so the connect form returns instead. */
    @Synchronized
    fun liveLocal(): LocalShell? {
        val s = local
        return if (s != null && s.isLive()) s else { clearLocal(); null }
    }

    /** End the local shell for good and forget it; the next entry shows the form. */
    @Synchronized
    fun clearLocal() {
        local?.dispose()
        local = null
    }

    /** The SSH backend, created if needed. It persists across navigation, so a live
     *  session reattaches on return; an idle one simply shows the connect form. */
    @Synchronized
    fun ssh(): SshTerminal = ssh ?: SshTerminal().also { ssh = it }

    /** End the SSH session for good and forget it. */
    @Synchronized
    fun clearSsh() {
        ssh?.dispose()
        ssh = null
    }
}
