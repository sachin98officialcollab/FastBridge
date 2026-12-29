package com.fastbridge

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

@SuppressLint("MissingPermission")
class HidModule(private val context: Context) {

    private val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val adapter: BluetoothAdapter? = mgr.adapter
    private val prefs = context.getSharedPreferences("fastbridge", Context.MODE_PRIVATE)

    private var hid: BluetoothHidDevice? = null
    private var connected: BluetoothDevice? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val reconnectHandler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hid-io").apply { priority = Thread.MAX_PRIORITY }
    }

    @Volatile var state: String = "Starting HID..."
    @Volatile var registered: Boolean = false
    @Volatile var isConnected: Boolean = false
    var onState: ((String) -> Unit)? = null

    private var receiverRegistered = false
    private var attempt = 0
    private var proxyRequested = false

    private fun updateState(s: String) {
        state = s
        mainHandler.post { onState?.invoke(s) }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val st = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                when (st) {
                    BluetoothAdapter.STATE_ON -> {
                        proxyRequested = false
                        attempt = 0
                        start()
                    }
                    BluetoothAdapter.STATE_OFF -> updateState("Bluetooth is OFF")
                }
            }
        }
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onConnectionStateChanged(device: BluetoothDevice, st: Int) {
            when (st) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connected = device
                    isConnected = true
                    attempt = 0
                    reconnectHandler.removeCallbacks(reconnectRunnable)
                    try {
                        prefs.edit().putString("hid_last_mac", device.address).apply()
                    } catch (_: Exception) {}
                    updateState("MacBook Connected")
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    connected = null
                    isConnected = false
                    updateState("Not Connected")
                    scheduleReconnect(800)
                }
                BluetoothProfile.STATE_CONNECTING -> updateState("Connecting to MacBook…")
            }
        }

        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, reg: Boolean) {
            registered = reg
            updateState(if (reg) "HID Ready • Connecting to MacBook…" else "HID registration failed")
            if (reg) {
                attempt = 0
                scheduleReconnect(250)
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {}
        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {}
        override fun onSetProtocol(device: BluetoothDevice, protocol: Byte) {}
        override fun onInterruptData(device: BluetoothDevice, reportId: Byte, data: ByteArray) {}
    }

    private val reconnectRunnable = object : Runnable {
        override fun run() {
            if (isConnected) return
            if (tryAutoConnect()) {
                scheduleReconnect(1800)
            } else {
                scheduleReconnect(3000)
            }
        }
    }

    private fun scheduleReconnect(delayMs: Long) {
        reconnectHandler.removeCallbacks(reconnectRunnable)
        if (!isConnected) reconnectHandler.postDelayed(reconnectRunnable, delayMs)
    }

    private fun startProfileProxy() {
        if (proxyRequested) return
        proxyRequested = true
        adapter?.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                val h = proxy as? BluetoothHidDevice
                if (h == null) {
                    proxyRequested = false
                    updateState("Phone does not support Bluetooth HID Device profile")
                    return
                }
                hid = h
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "FastBridge HID", "Keyboard + Mouse", "FastBridge",
                    BluetoothHidDevice.SUBCLASS1_COMBO, HID_REPORT_DESCRIPTOR
                )
                val ok = h.registerApp(sdp, null, null, ContextCompat.getMainExecutor(context), callback)
                if (!ok) {
                    proxyRequested = false
                    updateState("registerApp returned false (HID blocked by firmware?)")
                }
            }

            override fun onServiceDisconnected(profile: Int) {
                hid = null
                registered = false
                isConnected = false
                proxyRequested = false
                updateState("HID service disconnected")
            }
        }, BluetoothProfile.HID_DEVICE)
    }

    fun start() {
        if (!receiverRegistered) {
            receiverRegistered = true
            try {
                context.registerReceiver(btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
            } catch (_: Exception) {}
        }
        if (adapter == null) { updateState("No Bluetooth adapter"); return }
        if (!adapter.isEnabled) { updateState("Bluetooth is OFF"); return }
        startProfileProxy()
    }

    private fun isTargetMac(d: BluetoothDevice): Boolean {
        val nm = try { d.name ?: "" } catch (_: Exception) { "" }
        if (nm.contains("Mac", true) || nm.contains("Sachin", true) || nm.contains("Book", true)) return true
        try {
            if (d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.COMPUTER) return true
        } catch (_: Exception) {}
        return false
    }

    private fun tryAutoConnect(): Boolean {
        val h = hid ?: return false
        if (!registered) return false
        val bonded = try { adapter?.bondedDevices } catch (_: Exception) { null } ?: return false
        if (bonded.isEmpty()) return false

        val lastMac = prefs.getString("hid_last_mac", null)
        val ordered = mutableListOf<BluetoothDevice>()
        if (lastMac != null) {
            bonded.firstOrNull { it.address == lastMac }?.let { ordered.add(it) }
        }
        bonded.filter { isTargetMac(it) && !ordered.contains(it) }.forEach { ordered.add(it) }

        for (d in ordered) {
            val connState = try { h.getConnectionState(d) } catch (_: Exception) { BluetoothProfile.STATE_DISCONNECTED }
            if (connState == BluetoothProfile.STATE_CONNECTED || connState == BluetoothProfile.STATE_CONNECTING) {
                return true
            }
            try { h.connect(d) } catch (_: Exception) {}
            return true
        }
        return false
    }

    fun reconnectNow() {
        attempt = 0
        updateState("Connecting to MacBook…")
        reconnectHandler.removeCallbacks(reconnectRunnable)
        if (!tryAutoConnect()) scheduleReconnect(600)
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
        io.execute {
            val down = byteArrayOf(mods.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0)
            val up = ByteArray(8)
            h.sendReport(d, 1, down)
            try { Thread.sleep(12) } catch (_: Exception) {}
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

    fun sendDoubleClick() {
        io.execute {
            val h = hid ?: return@execute
            val d = connected ?: return@execute
            val down = byteArrayOf(1, 0, 0, 0)
            val up = ByteArray(4)
            h.sendReport(d, 2, down)
            h.sendReport(d, 2, up)
            try { Thread.sleep(45) } catch (_: Exception) {}
            h.sendReport(d, 2, down)
            h.sendReport(d, 2, up)
        }
    }

    fun sendText(text: String, appendEnter: Boolean = false, onDone: (() -> Unit)? = null) {
        io.execute {
            val h = hid ?: return@execute
            val d = connected ?: return@execute
            val up = ByteArray(8)
            for (ch in text) {
                val mapped = charToHid(ch) ?: continue
                val (mods, usage) = mapped
                val down = byteArrayOf(mods.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0)
                h.sendReport(d, 1, down)
                try { Thread.sleep(10) } catch (_: Exception) {}
                h.sendReport(d, 1, up)
                try { Thread.sleep(6) } catch (_: Exception) {}
            }
            if (appendEnter) {
                val enter = byteArrayOf(0, 0, 0x28, 0, 0, 0, 0, 0)
                h.sendReport(d, 1, enter)
                try { Thread.sleep(10) } catch (_: Exception) {}
                h.sendReport(d, 1, up)
            }
            onDone?.let { mainHandler.post(it) }
        }
    }

    private fun charToHid(c: Char): Pair<Int, Int>? {
        val shift = 0x02
        return when {
            c in 'a'..'z' -> 0 to (0x04 + (c - 'a'))
            c in 'A'..'Z' -> shift to (0x04 + (c - 'A'))
            c in '1'..'9' -> 0 to (0x1E + (c - '1'))
            c == '0' -> 0 to 0x27
            c == ' ' -> 0 to 0x2C
            c == '\n' -> 0 to 0x28
            c == '\b' -> 0 to 0x2A
            c == '\t' -> 0 to 0x2B
            c == '-' -> 0 to 0x2D
            c == '_' -> shift to 0x2D
            c == '=' -> 0 to 0x2E
            c == '+' -> shift to 0x2E
            c == '[' -> 0 to 0x2F
            c == '{' -> shift to 0x2F
            c == ']' -> 0 to 0x30
            c == '}' -> shift to 0x30
            c == '\\' -> 0 to 0x31
            c == '|' -> shift to 0x31
            c == ';' -> 0 to 0x33
            c == ':' -> shift to 0x33
            c == '\'' -> 0 to 0x34
            c == '"' -> shift to 0x34
            c == '`' -> 0 to 0x35
            c == '~' -> shift to 0x35
            c == ',' -> 0 to 0x36
            c == '<' -> shift to 0x36
            c == '.' -> 0 to 0x37
            c == '>' -> shift to 0x37
            c == '/' -> 0 to 0x38
            c == '?' -> shift to 0x38
            c == '!' -> shift to 0x1E
            c == '@' -> shift to 0x1F
            c == '#' -> shift to 0x20
            c == '$' -> shift to 0x21
            c == '%' -> shift to 0x22
            c == '^' -> shift to 0x23
            c == '&' -> shift to 0x24
            c == '*' -> shift to 0x25
            c == '(' -> shift to 0x26
            c == ')' -> shift to 0x27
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
