package com.hi3.nettools.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.data.Prefs
import com.hi3.nettools.ssh.LocalShell
import com.hi3.nettools.ssh.SshProfile
import com.hi3.nettools.ssh.SshTerminal
import com.hi3.nettools.ssh.TerminalHost

/**
 * Interactive terminal. Shows a connect form (saved-session catalog, a remote SSH
 * form, and a one-tap local shell) until a session is up, then a live console with
 * a command input and a row of control keys. Drives either a remote [SshTerminal]
 * or an on-device [LocalShell] through the shared console view.
 */
@Composable
fun TerminalScreen(initialHost: String? = null) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }

    // A local on-device shell, when the user opens one. While it is set we show its
    // console; otherwise we are on the SSH path (connect form or a live SSH session).
    // It is owned by TerminalHost, not this composable, so it keeps running in the
    // background when you leave the screen and reattaches on return; it ends only on
    // an explicit disconnect. On entry we reattach to one left running, if any.
    var localShell by remember { mutableStateOf(TerminalHost.liveLocal()) }

    val ls = localShell
    if (ls != null) {
        val lState by ls.state.collectAsState()
        val lOutput by ls.output.collectAsState()
        // Deliberately no dispose-on-leave: the shell (and any job it is running, such
        // as a ping) stays alive in the background until the user disconnects.
        TerminalView(
            title = "local shell",
            output = lOutput,
            connected = lState == SshTerminal.State.Connected,
            closed = lState == SshTerminal.State.Closed || lState == SshTerminal.State.Error,
            onSend = { ls.send(it + "\n") },
            onCtrl = { ls.sendBytes(it) },
            onDisconnect = { ls.disconnect() },
            onReset = { TerminalHost.clearLocal(); localShell = null },
        )
        return
    }

    // The SSH backend is likewise held by TerminalHost, so a live session survives
    // leaving and returning to the screen. On a fresh entry, a backend that is not
    // live (idle, or closed by an earlier disconnect) is reset to the connect form.
    val term = remember {
        TerminalHost.ssh().also { if (!it.isLive()) it.state.value = SshTerminal.State.Idle }
    }

    val state by term.state.collectAsState()
    val output by term.output.collectAsState()

    // Auto-open the last session once per screen entry, when the toggle is on and we
    // were not handed a specific host. One-shot, so landing back on the form after a
    // disconnect does not instantly reconnect; the form and Settings both toggle it off.
    var autoTried by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!autoTried && initialHost.isNullOrBlank() && prefs.sshAutoConnect) {
            autoTried = true
            prefs.lastSshSession?.let { term.connect(it.toConfig()) }
        }
    }

    when (state) {
        SshTerminal.State.Idle, SshTerminal.State.Error ->
            ConnectForm(
                error = state == SshTerminal.State.Error,
                lastOutput = output,
                initialHost = initialHost,
                onConnect = { cfg ->
                    prefs.lastSshSession = SshProfile.fromConfig("${cfg.user}@${cfg.host}", cfg)
                    term.connect(cfg)
                },
                onLocalShell = { localShell = TerminalHost.startLocal(ctx.filesDir) },
            )
        else -> TerminalView(
            title = "ssh",
            output = output,
            connected = state == SshTerminal.State.Connected,
            closed = state == SshTerminal.State.Closed,
            onSend = { term.send(it + "\n") },
            onCtrl = { term.sendBytes(it) },
            onDisconnect = { term.disconnect() },
            onReset = { term.state.value = SshTerminal.State.Idle },
        )
    }
}

@Composable
private fun ConnectForm(
    error: Boolean,
    lastOutput: String,
    initialHost: String? = null,
    onConnect: (SshTerminal.Config) -> Unit,
    onLocalShell: () -> Unit,
) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var profiles by remember { mutableStateOf(prefs.sshProfiles) }
    var autoConnect by remember { mutableStateOf(prefs.sshAutoConnect) }
    var filter by remember { mutableStateOf("") }

    var host by remember { mutableStateOf(initialHost.orEmpty()) }
    var port by remember { mutableStateOf("22") }
    var user by remember { mutableStateOf("") }
    var usePassword by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }

    fun currentConfig() = SshTerminal.Config(
        host = host.trim(), port = port.toIntOrNull() ?: 22, user = user.trim(),
        password = if (usePassword) password else null,
        privateKey = if (!usePassword) key else null,
        passphrase = if (!usePassword) passphrase else null,
    )

    // Load a saved session into the form without connecting, so it can be edited.
    fun load(prof: SshProfile) {
        host = prof.host; port = prof.port.toString(); user = prof.user
        usePassword = prof.authType == "password"
        password = if (usePassword) prof.secret else ""
        key = if (!usePassword) prof.secret else ""
        passphrase = prof.passphrase
    }

    Column(
        Modifier.verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Title with a compact local-shell action on the right, so the on-device shell
        // is one tap without taking a whole card of its own.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Terminal", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onLocalShell,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Icon(Icons.Filled.Terminal, contentDescription = null,
                    modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Local shell", fontSize = 13.sp)
            }
        }
        Text("Connect to a host over SSH, or open a shell on this device. The local " +
            "shell needs no host or network.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        // Auto-open the last session on launch. One compact line; the same toggle,
        // with its explanation, lives in Settings.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Auto-open last session", fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Switch(checked = autoConnect, onCheckedChange = {
                autoConnect = it; prefs.sshAutoConnect = it
            })
        }

        // Saved sessions catalog: tap a row to connect, pencil to load for editing,
        // x to remove. A filter appears once the list grows past a handful. Always
        // shown, with a hint when empty so it is clear how it fills up.
        Text("Saved sessions (${profiles.size})", fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (profiles.isEmpty()) {
            Text("None yet. Fill in a connection below and tap Save to keep it here for " +
                "one-tap reconnect.",
                fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
        } else {
            if (profiles.size > 5) {
                OutlinedTextField(
                    value = filter, onValueChange = { filter = it },
                    label = { Text("Filter saved sessions") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val q = filter.trim().lowercase()
            val shown = if (q.isEmpty()) profiles else profiles.filter {
                it.name.lowercase().contains(q) || it.host.lowercase().contains(q) ||
                    it.user.lowercase().contains(q)
            }
            shown.forEach { prof ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                    onClick = { load(prof); onConnect(prof.toConfig()) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(prof.name, fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurface)
                            Text("${prof.user}@${prof.host}:${prof.port} · " +
                                if (prof.authType == "key") "key" else "password",
                                fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { load(prof) }) {
                            Icon(Icons.Filled.Edit, contentDescription = "Load into form",
                                tint = MaterialTheme.colorScheme.outline)
                        }
                        IconButton(onClick = {
                            profiles = profiles.filterNot { it.name == prof.name }
                            prefs.sshProfiles = profiles
                        }) {
                            Icon(Icons.Filled.Close, contentDescription = "Remove",
                                tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
            if (shown.isEmpty()) {
                Text("No saved session matches \"$filter\".", fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline)
            }
        }

        if (error && lastOutput.isNotBlank()) {
            Card(colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(
                    lastOutput.trim().takeLast(400),
                    Modifier.padding(12.dp),
                    fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }

        Text("New SSH connection", fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = host, onValueChange = { host = it },
                label = { Text("Host") }, singleLine = true,
                placeholder = { Text("10.0.0.5") },
                modifier = Modifier.weight(2f),
            )
            OutlinedTextField(
                value = port, onValueChange = { port = it.filter { c -> c.isDigit() } },
                label = { Text("Port") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = user, onValueChange = { user = it },
            label = { Text("Username") }, singleLine = true,
            placeholder = { Text("root") },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = usePassword, onClick = { usePassword = true },
                label = { Text("Password") })
            FilterChip(selected = !usePassword, onClick = { usePassword = false },
                label = { Text("Private key") })
        }

        if (usePassword) {
            OutlinedTextField(
                value = password, onValueChange = { password = it },
                label = { Text("Password") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            OutlinedTextField(
                value = key, onValueChange = { key = it },
                label = { Text("Private key (PEM / OpenSSH)") },
                placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") },
                minLines = 3, maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = passphrase, onValueChange = { passphrase = it },
                label = { Text("Key passphrase (optional)") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        val formValid = host.isNotBlank() && user.isNotBlank() &&
            (if (usePassword) password.isNotBlank() else key.isNotBlank())

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { onConnect(currentConfig()) },
                enabled = formValid,
                modifier = Modifier.weight(1f),
            ) { Text("Connect") }
            OutlinedButton(
                onClick = {
                    val name = "${user.trim()}@${host.trim()}"
                    val prof = SshProfile.fromConfig(name, currentConfig())
                    profiles = profiles.filterNot { it.name == name } + prof
                    prefs.sshProfiles = profiles
                },
                enabled = formValid,
            ) { Text("Save") }
        }

        Text(
            "Saved sessions are stored on this device only, including the secret, so " +
                "they reconnect in one tap. Host keys are accepted on first use; the " +
                "fingerprint is printed when you connect. The local shell runs " +
                "unprivileged with no root. Line-oriented commands read cleanly; " +
                "full-screen programs (vim, htop, less) won't render here.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
private fun TerminalView(
    title: String,
    output: String,
    connected: Boolean,
    closed: Boolean,
    onSend: (String) -> Unit,
    onCtrl: (Int) -> Unit,
    onDisconnect: () -> Unit,
    onReset: () -> Unit,
) {
    var command by remember { mutableStateOf("") }
    val vScroll = rememberScrollState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    // Follow the tail as new output arrives.
    LaunchedEffect(output) { vScroll.scrollTo(vScroll.maxValue) }

    // The screen is a full-height column. imePadding() on the whole column lifts
    // everything above the soft keyboard when it opens, so the command bar at the
    // bottom always clears the keyboard; the console (weight 1f) shrinks to match.
    Column(Modifier.fillMaxSize().imePadding()) {
        // Status + disconnect / reconnect.
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val label = when {
                connected -> "● connected"
                closed -> "○ closed"
                else -> "… connecting"
            }
            Text(title, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                color = if (connected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            if (closed) {
                OutlinedButton(onClick = onReset) { Text("New session") }
            } else {
                OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
            }
        }

        // Output console: a weighted Box takes all the space between the status row
        // and the bar. The weight sits on the Box (not SelectionContainer) so it
        // reliably participates in the Column's layout and leaves room for the bar.
        Box(Modifier.weight(1f).fillMaxWidth().padding(start = 10.dp, end = 10.dp)) {
            SelectionContainer {
                Column(
                    Modifier.fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface)
                        .verticalScroll(vScroll)
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp),
                ) {
                    Text(output, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                        lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurface,
                        softWrap = false)
                }
            }
        }

        if (connected) {
            var kbShown by remember { mutableStateOf(false) }
            // The command bar sits in its own surface so it reads as a distinct input
            // area and never blends into the console. navigationBarsPadding() keeps it
            // off the gesture bar; the outer column's imePadding() lifts it above the
            // keyboard.
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                tonalElevation = 3.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // Control keys, plus a keyboard toggle so you can hide the keyboard
                    // to scroll back through history and bring it back with one tap.
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CtrlChip("Ctrl-C") { onCtrl(3) }
                        CtrlChip("Ctrl-D") { onCtrl(4) }
                        CtrlChip("Tab") { onCtrl(9) }
                        CtrlChip("Esc") { onCtrl(27) }
                        CtrlChip("↑") { onCtrl(27); onCtrl('['.code); onCtrl('A'.code) }
                        IconButton(onClick = {
                            if (kbShown) { keyboard?.hide(); kbShown = false }
                            else { focusRequester.requestFocus(); keyboard?.show(); kbShown = true }
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(if (kbShown) Icons.Filled.KeyboardHide else Icons.Filled.Keyboard,
                                contentDescription = "Toggle keyboard")
                        }
                    }
                    // Command input.
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = command, onValueChange = { command = it },
                            label = { Text("command") }, singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = FontFamily.Monospace),
                            keyboardOptions = KeyboardOptions(
                                autoCorrectEnabled = false, imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = {
                                onSend(command); command = ""
                            }),
                            modifier = Modifier.weight(1f).focusRequester(focusRequester),
                        )
                        IconButton(onClick = { onSend(command); command = "" }) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CtrlChip(label: String, onClick: () -> Unit) {
    AssistChip(onClick = onClick, label = { Text(label, fontSize = 11.sp) })
}
