package com.hi3.nettools.ssh

import kotlinx.coroutines.flow.StateFlow

/**
 * Common surface for an interactive terminal, so one terminal view can drive
 * either a remote SSH session ([SshTerminal]) or a local device shell
 * ([LocalShell]). Both expose the same connection [state] and scrolling [output]
 * and take the same keystrokes.
 */
interface TermBackend {
    val state: StateFlow<SshTerminal.State>
    val output: StateFlow<String>

    /** Send literal text; a command line should include its own trailing "\n". */
    fun send(text: String)

    /** Send a raw control byte (Ctrl-C = 3, Tab = 9, Esc = 27, ...). */
    fun sendBytes(vararg bytes: Int)

    /** End the session but keep the object usable for a closing notice. */
    fun disconnect()

    /** Release everything; the object is done after this. */
    fun dispose()

    /** True while the session is connecting or connected, i.e. worth reattaching to. */
    fun isLive(): Boolean =
        state.value == SshTerminal.State.Connecting || state.value == SshTerminal.State.Connected
}
