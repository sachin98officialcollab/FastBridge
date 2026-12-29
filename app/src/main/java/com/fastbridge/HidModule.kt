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

    var onState: ((String) -> Unit)? = null
    var registered = false
        private set

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                connected = device
                onState?.invoke("HID connected: \${device.name}")
            } else {
                onState?.invoke("HID disconnected")
            }
        }
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            this@HidModule.registered = registered
            onState?.invoke(if (registered) "HID registered. Open Bluetooth -> Pair new device on phone, then scan on Mac." else "HID registration failed")
        }
        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {}
        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {}
        override fun onSetProtocol(device: BluetoothDevice, protocol: Byte) {}
        override fun onInterruptData(device: BluetoothDevice, reportId: Byte, data: ByteArray) {}
    }

    fun start() {
        if (adapter == null) { onState?.invoke("No Bluetooth adapter"); return }
        if (!adapter.isEnabled) { onState?.invoke("Bluetooth is OFF"); return }

        adapter.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                val h = proxy as? BluetoothHidDevice
                if (h == null) {
                    onState?.invoke("Phone does not support Bluetooth HID Device profile")
                    return
                }
                hid = h
                val sdp = BluetoothHidDeviceAppSdpSettings(
                    "FastBridge HID",
                    "Low-latency keyboard + mouse",
                    "FastBridge",
                    BluetoothHidDevice.SUBCLASS1_COMBO,
                    HID_REPORT_DESCRIPTOR
                )
                val ok = h.registerApp(sdp, null, null, ContextCompat.getMainExecutor(context), callback)
                if (!ok) onState?.invoke("registerApp returned false (HID profile blocked by firmware?)")
            }
            override fun onServiceDisconnected(profile: Int) {
                hid = null
                onState?.invoke("HID service disconnected")
            }
        }, BluetoothProfile.HID_DEVICE)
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
