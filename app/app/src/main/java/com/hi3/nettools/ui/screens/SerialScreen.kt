package com.hi3.nettools.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hi3.nettools.serial.SerialTerminal
import com.hoho.android.usbserial.driver.UsbSerialPort

/**
 * Interactive serial console over USB-OTG. Shows a connect form (adapter picker and
 * line settings) until a port is open, then a live console with an input and a row
 * of control keys. Mirrors the SSH terminal.
 */
@Composable
fun SerialScreen() {
    val ctx = LocalContext.current
    val term = remember { SerialTerminal(ctx) }
    DisposableEffect(Unit) { onDispose { term.dispose() } }

    val state by term.state.collectAsState()
    val output by term.output.collectAsState()

    // The newline a command line sends is a connect-form choice; the console reads it.
    var newline by remember { mutableStateOf("\r\n") }

    when (state) {
        SerialTerminal.State.Idle, SerialTerminal.State.Error ->
            SerialConnectForm(
                term = term,
                error = state == SerialTerminal.State.Error,
                lastOutput = output,
                newline = newline,
                onNewline = { newline = it },
            ) { term.connect(it) }
        else -> SerialTerminalView(
            output = output,
            connected = state == SerialTerminal.State.Connected,
            closed = state == SerialTerminal.State.Closed,
            onSend = { term.send(it + newline) },
            onCtrl = { term.sendBytes(it) },
            onDisconnect = { term.disconnect() },
            onReset = { term.reset() },
        )
    }
}

@Composable
private fun SerialConnectForm(
    term: SerialTerminal,
    error: Boolean,
    lastOutput: String,
    newline: String,
    onNewline: (String) -> Unit,
    onConnect: (SerialTerminal.Config) -> Unit,
) {
    var devices by remember { mutableStateOf(term.listDevices()) }
    var deviceId by remember { mutableStateOf(devices.firstOrNull()?.deviceId ?: -1) }
    var baud by remember { mutableStateOf(9600) }
    var dataBits by remember { mutableStateOf(8) }
    var parity by remember { mutableStateOf(UsbSerialPort.PARITY_NONE) }
    var stop2 by remember { mutableStateOf(false) }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Serial Console", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurface)
        Text(
            "Console into a switch or router through a USB-to-serial adapter on a USB-OTG " +
                "cable. Runs entirely on the device. Covers FTDI, CP210x, CH34x, PL2303 and " +
                "CDC-ACM adapters.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Adapters", fontSize = 13.sp, modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = {
                devices = term.listDevices()
                if (devices.none { it.deviceId == deviceId }) deviceId = devices.firstOrNull()?.deviceId ?: -1
            }) {
                Icon(Icons.Filled.Refresh, contentDescription = "Rescan",
                    modifier = Modifier.size(18.dp))
                Text("  Rescan")
            }
        }

        if (devices.isEmpty()) {
            Text(
                "No USB-serial adapter detected. Connect one through a USB-OTG cable, then " +
                    "tap Rescan. Android will ask for permission the first time you connect.",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.outline,
            )
        } else {
            devices.forEach { d ->
                FilterChip(
                    selected = d.deviceId == deviceId,
                    onClick = { deviceId = d.deviceId },
                    label = { Text(d.label, fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                )
            }
        }

        if (error && lastOutput.isNotBlank()) {
            Surface(color = MaterialTheme.colorScheme.errorContainer,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()) {
                Text(lastOutput.trim().takeLast(400), Modifier.padding(12.dp),
                    fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }

        Text("Baud", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SerialTerminal.BAUD_RATES.forEach { b ->
                FilterChip(selected = baud == b, onClick = { baud = b }, label = { Text("$b") })
            }
        }

        Text("Framing", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = dataBits == 8, onClick = { dataBits = 8 }, label = { Text("8 data") })
            FilterChip(selected = dataBits == 7, onClick = { dataBits = 7 }, label = { Text("7 data") })
            FilterChip(selected = !stop2, onClick = { stop2 = false }, label = { Text("1 stop") })
            FilterChip(selected = stop2, onClick = { stop2 = true }, label = { Text("2 stop") })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = parity == UsbSerialPort.PARITY_NONE,
                onClick = { parity = UsbSerialPort.PARITY_NONE }, label = { Text("No parity") })
            FilterChip(selected = parity == UsbSerialPort.PARITY_EVEN,
                onClick = { parity = UsbSerialPort.PARITY_EVEN }, label = { Text("Even") })
            FilterChip(selected = parity == UsbSerialPort.PARITY_ODD,
                onClick = { parity = UsbSerialPort.PARITY_ODD }, label = { Text("Odd") })
        }

        Text("Line ending", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = newline == "\r\n", onClick = { onNewline("\r\n") }, label = { Text("CR LF") })
            FilterChip(selected = newline == "\r", onClick = { onNewline("\r") }, label = { Text("CR") })
            FilterChip(selected = newline == "\n", onClick = { onNewline("\n") }, label = { Text("LF") })
        }

        Button(
            onClick = { onConnect(SerialTerminal.Config(
                deviceId = deviceId, baud = baud, dataBits = dataBits, parity = parity,
                stopBits = if (stop2) UsbSerialPort.STOPBITS_2 else UsbSerialPort.STOPBITS_1)) },
            enabled = deviceId >= 0,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Connect") }

        Text(
            "A Cisco or similar console is usually 9600 8N1 with CR. Line-oriented output " +
                "reads cleanly; full-screen programs will not render here.",
            fontSize = 11.sp, color = MaterialTheme.colorScheme.outline,
        )
    }
}

@Composable
private fun SerialTerminalView(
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

    LaunchedEffect(output) { vScroll.scrollTo(vScroll.maxValue) }

    Column(Modifier.fillMaxSize().imePadding()) {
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
            Text(label, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                color = if (connected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f))
            if (closed) OutlinedButton(onClick = onReset) { Text("New session") }
            else OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
        }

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
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AssistChip(onClick = { onCtrl(13) }, label = { Text("Enter", fontSize = 11.sp) })
                        AssistChip(onClick = { onCtrl(3) }, label = { Text("Ctrl-C", fontSize = 11.sp) })
                        AssistChip(onClick = { onCtrl(9) }, label = { Text("Tab", fontSize = 11.sp) })
                        AssistChip(onClick = { onCtrl(27) }, label = { Text("Esc", fontSize = 11.sp) })
                        AssistChip(onClick = { onCtrl(32) }, label = { Text("Space", fontSize = 11.sp) })
                        IconButton(onClick = {
                            if (kbShown) { keyboard?.hide(); kbShown = false }
                            else { focusRequester.requestFocus(); keyboard?.show(); kbShown = true }
                        }, modifier = Modifier.size(36.dp)) {
                            Icon(if (kbShown) Icons.Filled.KeyboardHide else Icons.Filled.Keyboard,
                                contentDescription = "Toggle keyboard")
                        }
                    }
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
