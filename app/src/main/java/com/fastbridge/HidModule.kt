package com.fastbridge

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

@SuppressLint("MissingPermission")
class HidModule(private val context: Context) {

    private val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? = mgr.adapter
    private var hid: BluetoothHidDevice? = null
    private var connected: BluetoothDevice? = null
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hid-io").apply { priority = Thread.MAX_PRIORITY }
    }

    @Volatile var state: String = "Starting HID..."
    @Volatile var registered: Boolean = false
    @Volatile var isConnected: Boolean = false
    var onState: ((String) -> Unit)? = null

    private fun updateState(s: String) {
        state = s
        onState?.invoke(s)
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onConnectionStateChanged(device: BluetoothDevice, st: Int) {
            if (st == BluetoothProfile.STATE_CONNECTED) {
                connected = device
                isConnected = true
                updateState("Connected to " + (device.name ?: "Mac"))
            } else {
                connected = null
                isConnected = false
                updateState("Disconnected")
            }
        }
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, reg: Boolean) {
            registered = reg
            updateState(if (reg) "HID registered. Make phone discoverable, then scan on Mac." else "HID registration failed")
        }
        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {}
        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {}
        override fun onSetProtocol(device: BluetoothDevice, protocol: Byte) {}
        override fun onInterruptData(device: BluetoothDevice, reportId: Byte, data: ByteArray) {}
    }

    fun start() {
        if (adapter == null) { updateState("No Bluetooth adapter"); return }
        if (!adapter.isEnabled) { updateState("Bluetooth is OFF"); return }

        adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                val h = proxy as? BluetoothHidDevice
                if (h == null) {
                    updateState("Phone does not support Bluetooth HID Device profile")
                    return
                }
                hid = h
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "FastBridge HID",
                    "Keyboard + Mouse",
                    "FastBridge",
                    BluetoothHidDevice.SUBCLASS1_COMBO,
                    HID_REPORT_DESCRIPTOR
                )
                val ok = h.registerApp(sdp, null, null, ContextCompat.getMainExecutor(context), callback)
                if (!ok) updateState("registerApp returned false (HID blocked by firmware?)")
            }
            override fun onServiceDisconnected(profile: Int) {
                hid = null
                updateState("HID service disconnected")
            }
        }, BluetoothProfile.HID_DEVICE)
    }

    private fun reportKey(mods: Int, usage: Int) {
        val h = hid ?: return
        val d = connected ?: return
        val data = byteArrayOf(mods.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0)
        io.execute { h.sendReport(d, 1, data) }
    }

    fun sendKey(mods: Int, key1: Int = 0, key2: Int = 0, key3: Int = 0, key4: Int = 0, key5: Int = 0, key6: Int = 0) {
        val h = hid ?: return
        val d = connected ?: return
        val data = byteArrayOf(
            mods.toByte(), 0,
            key1.toByte(), key2.toByte(), key3.toByte(),
            key4.toByte(), key5.toByte(), key6.toByte()
        )
        io.execute { h.sendReport(d, 1, data) }
    }

    fun sendKeyTap(mods: Int, usage: Int) {
        val h = hid ?: return
        val d = connected ?: return
        val down = byteArrayOf(mods.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0)
        val up = ByteArray(8)
        io.execute {
            h.sendReport(d, 1, down)
            h.sendReport(d, 1, up)
        }
    }

    fun sendMouse(buttons: Int, dx: Int, dy: Int, wheel: Int = 0) {
        val h = hid ?: return
        val d = connected ?: return
        val data = byteArrayOf(
            buttons.toByte(),
            dx.coerceIn(-127, 127).toByte(),
            dy.coerceIn(-127, 127).toByte(),
            wheel.coerceIn(-127, 127).toByte()
        )
        io.execute { h.sendReport(d, 2, data) }
    }

    fun sendTextChar(c: Char) {
        val (mods, usage) = charToHid(c) ?: return
        sendKeyTap(mods, usage)
    }

    private fun charToHid(c: Char): Pair<Int, Int>? {
        return when {
            c in 'a'..'z' -> 0 to (0x04 + (c - 'a'))
            c in 'A'..'Z' -> 0x02 to (0x04 + (c - 'A'))
            c in '1'..'9' -> 0 to (0x1E + (c - '1'))
            c == '0' -> 0 to 0x27
            c == ' ' -> 0 to 0x2C
            c == '\n' -> 0 to 0x28
            c == '\b' -> 0 to 0x2A
            c == '\t' -> 0 to 0x2B
            c == '-' -> 0 to 0x2D
            c == '_' -> 0x02 to 0x2D
            c == '=' -> 0 to 0x2E
            c == '+' -> 0x02 to 0x2E
            c == '[' -> 0 to 0x2F
            c == ']' -> 0 to 0x30
            c == ';' -> 0 to 0x33
            c == ':' -> 0x02 to 0x33
            c == '\'' -> 0 to 0x34
            c == '"' -> 0x02 to 0x34
            c == '`' -> 0 to 0x35
            c == '~' -> 0x02 to 0x35
            c == ',' -> 0 to 0x36
            c == '<' -> 0x02 to 0x36
            c == '.' -> 0 to 0x37
            c == '>' -> 0x02 to 0x37
            c == '/' -> 0 to 0x38
            c == '?' -> 0x02 to 0x38
            c == '!' -> 0x02 to 0x1E
            c == '@' -> 0x02 to 0x1F
            c == '#' -> 0x02 to 0x20
            c == '$' -> 0x02 to 0x21
            c == '%' -> 0x02 to 0x22
            c == '^' -> 0x02 to 0x23
            c == '&' -> 0x02 to 0x24
            c == '*' -> 0x02 to 0x25
            c == '(' -> 0x02 to 0x26
            c == ')' -> 0x02 to 0x27
            else -> null
        }
    }

    companion object {
        val HID_REPORT_DESCRIPTOR: ByteArray = byteArrayOf(
            0x05, 0x01, 0x09, 0x06, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x01,
            0x05, 0x07, 0x19, 0xE0.toByte(), 0x29, 0xE7.toByte(),
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95.toByte(), 0x08, 0x81.toByte(), 0x02,
            0x95.toByte(), 0x01, 0x75, 0x08, 0x81.toByte(), 0x01,
            0x95.toByte(), 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91.toByte(), 0x02,
            0x95.toByte(), 0x01, 0x75, 0x03, 0x91.toByte(), 0x01,
            0x95.toByte(), 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65,
            0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81.toByte(), 0x00, 0xC0.toByte(),

            0x05, 0x01, 0x09, 0x02, 0xA1.toByte(), 0x01, 0x85.toByte(), 0x02,
            0x09, 0x01, 0xA1.toByte(), 0x00, 0x05, 0x09, 0x19, 0x01, 0x29, 0x03,
            0x15, 0x00, 0x25, 0x01, 0x95.toByte(), 0x03, 0x75, 0x01, 0x81.toByte(), 0x02,
            0x95.toByte(), 0x01, 0x75, 0x05, 0x81.toByte(), 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31,
            0x15, 0x81.toByte(), 0x25, 0x7F,
            0x75, 0x08, 0x95.toByte(), 0x02, 0x81.toByte(), 0x06,
            0x09, 0x38, 0x15, 0x81.toByte(), 0x25, 0x7F,
            0x75, 0x08, 0x95.toByte(), 0x01, 0x81.toByte(), 0x06,
            0xC0.toByte(), 0xC0.toByte()
        )
    }
}
