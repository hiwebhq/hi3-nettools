package com.hi3.nettools.serial

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import com.hi3.nettools.ssh.SshTerminal
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import com.hoho.android.usbserial.util.SerialInputOutputManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * A live serial console over USB-OTG, running on the device (no engine, no root).
 *
 * Drives a USB-to-serial adapter through usb-serial-for-android, which covers the
 * chips real console cables use (FTDI, CP210x, CH34x, PL2303, CDC-ACM). It mirrors
 * [SshTerminal]: output accrues in [output], keystrokes go through [send], and ANSI
 * escapes are stripped for a plain scrolling view. Line-oriented CLIs (a switch or
 * router console) read cleanly; full-screen curses programs will not.
 *
 * This is the one tool that cannot be exercised without hardware: it needs a real
 * adapter plugged into the phone through a USB-OTG cable, so it is verified in the
 * field rather than on an emulator.
 */
class SerialTerminal(context: Context) {

    enum class State { Idle, Connecting, Connected, Closed, Error }

    /** A USB-serial adapter the prober found, for the connect form's picker. */
    data class DeviceInfo(val deviceId: Int, val label: String, val chip: String)

    data class Config(
        val deviceId: Int,
        val baud: Int = 9600,
        val dataBits: Int = 8,
        val parity: Int = UsbSerialPort.PARITY_NONE,
        val stopBits: Int = UsbSerialPort.STOPBITS_1,
    )

    val state = MutableStateFlow(State.Idle)
    val output = MutableStateFlow("")

    private val appCtx = context.applicationContext
    private var port: UsbSerialPort? = null
    private var ioManager: SerialInputOutputManager? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val buffer = StringBuilder()

    /** USB-serial adapters currently attached, via the default prober. */
    fun listDevices(): List<DeviceInfo> {
        val usb = appCtx.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return UsbSerialProber.getDefaultProber().findAllDrivers(usb).map { d ->
            val dev = d.device
            val chip = d.javaClass.simpleName.removeSuffix("SerialDriver").removeSuffix("Driver")
            DeviceInfo(
                deviceId = dev.deviceId,
                label = "$chip  ${"%04x".format(dev.vendorId)}:${"%04x".format(dev.productId)}",
                chip = chip,
            )
        }
    }

    fun connect(cfg: Config) {
        if (state.value == State.Connecting || state.value == State.Connected) return
        buffer.setLength(0); output.value = ""
        state.value = State.Connecting
        val usb = appCtx.getSystemService(Context.USB_SERVICE) as? UsbManager
        if (usb == null) { fail("USB service unavailable on this device"); return }
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(usb)
        val driver = drivers.firstOrNull { it.device.deviceId == cfg.deviceId } ?: drivers.firstOrNull()
        if (driver == null) {
            fail("no USB-serial adapter found. Plug one in through a USB-OTG cable, then Rescan.")
            return
        }
        val device = driver.device
        if (usb.hasPermission(device)) {
            openPort(usb, driver, cfg)
            return
        }
        append("· requesting USB permission for ${"%04x".format(device.vendorId)}:" +
            "${"%04x".format(device.productId)} …\n")
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            PendingIntent.FLAG_MUTABLE else 0
        val pi = PendingIntent.getBroadcast(
            appCtx, 0, Intent(ACTION_PERM).setPackage(appCtx.packageName), flags)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                runCatching { appCtx.unregisterReceiver(this) }
                val granted = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                if (granted) openPort(usb, driver, cfg)
                else fail("USB permission denied")
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appCtx.registerReceiver(receiver, IntentFilter(ACTION_PERM), Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            appCtx.registerReceiver(receiver, IntentFilter(ACTION_PERM))
        }
        usb.requestPermission(device, pi)
    }

    private fun openPort(usb: UsbManager, driver: UsbSerialDriver, cfg: Config) {
        scope.launch {
            try {
                val connection = usb.openDevice(driver.device)
                    ?: run { fail("could not open the device (permission not granted)"); return@launch }
                val p = driver.ports.firstOrNull()
                    ?: run { fail("adapter exposes no serial port"); return@launch }
                p.open(connection)
                p.setParameters(cfg.baud, cfg.dataBits, cfg.stopBits, cfg.parity)
                port = p
                state.value = State.Connected
                append("· connected  ${cfg.baud} ${cfg.dataBits}${parityLetter(cfg.parity)}" +
                    "${if (cfg.stopBits == UsbSerialPort.STOPBITS_2) 2 else 1}\n\n")
                val io = SerialInputOutputManager(p, object : SerialInputOutputManager.Listener {
                    override fun onNewData(data: ByteArray) {
                        append(String(data, Charsets.UTF_8))
                    }
                    override fun onRunError(e: Exception) {
                        append("\n· ${e.message ?: "connection lost"}\n")
                        if (state.value == State.Connected) state.value = State.Closed
                        cleanup()
                    }
                })
                ioManager = io
                io.start()
            } catch (e: Exception) {
                fail(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** Send literal text (a command line should include its own newline). */
    fun send(text: String) {
        val p = port ?: return
        scope.launch { runCatching { p.write(text.toByteArray(Charsets.UTF_8), WRITE_TIMEOUT_MS) } }
    }

    /** Send raw control bytes (Ctrl-C = 3, Tab = 9, Esc = 27, …). */
    fun sendBytes(vararg bytes: Int) {
        val p = port ?: return
        scope.launch {
            runCatching { p.write(ByteArray(bytes.size) { bytes[it].toByte() }, WRITE_TIMEOUT_MS) }
        }
    }

    fun disconnect() {
        if (state.value == State.Connected || state.value == State.Connecting) {
            append("\n· disconnected\n")
        }
        state.value = State.Closed
        cleanup()
    }

    fun reset() { state.value = State.Idle }

    fun dispose() { cleanup(); scope.cancel() }

    private fun cleanup() {
        runCatching { ioManager?.stop() }; ioManager = null
        runCatching { port?.close() }; port = null
    }

    private fun fail(msg: String) {
        append("! $msg\n"); state.value = State.Error; cleanup()
    }

    private fun append(raw: String) {
        buffer.append(SshTerminal.sanitize(raw))
        if (buffer.length > MAX_BUFFER) buffer.delete(0, buffer.length - KEEP_BUFFER)
        output.value = buffer.toString()
    }

    companion object {
        private const val ACTION_PERM = "com.hi3.nettools.USB_PERMISSION"
        private const val WRITE_TIMEOUT_MS = 2000
        private const val MAX_BUFFER = 140_000
        private const val KEEP_BUFFER = 110_000

        val BAUD_RATES = listOf(9600, 19200, 38400, 57600, 115200)

        fun parityLetter(parity: Int): String = when (parity) {
            UsbSerialPort.PARITY_EVEN -> "E"
            UsbSerialPort.PARITY_ODD -> "O"
            else -> "N"
        }
    }
}
