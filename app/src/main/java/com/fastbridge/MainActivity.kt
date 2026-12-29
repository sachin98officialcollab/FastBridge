package com.fastbridge

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }

        status = TextView(this).apply { text = "Starting Bluetooth HID..." }
        root.addView(status)

        val pad = object : View(this) {
            var lx = 0f
            var ly = 0f
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val h = getHid() ?: return true
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lx = e.x; ly = e.y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (e.x - lx).toInt()
                        val dy = (e.y - ly).toInt()
                        lx = e.x; ly = e.y
                        if (dx != 0 || dy != 0) h.sendMouse(0, dx, dy)
                    }
                }
                return true
            }
        }
        pad.setBackgroundColor(0xFF222222.toInt())
        root.addView(pad, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val clickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun addHoldButton(label: String, btnMask: Int) {
            val b = Button(this).apply { text = label }
            b.setOnTouchListener { _, ev ->
                val h = getHid() ?: return@setOnTouchListener true
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> h.sendMouse(btnMask, 0, 0)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> h.sendMouse(0, 0, 0)
                }
                true
            }
            clickRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addHoldButton("Left Click", 1)
        addHoldButton("Right Click", 2)
        root.addView(clickRow)

        val kbRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val keys = listOf(
            "A" to 0x04,
            "B" to 0x05,
            "C" to 0x06,
            "Space" to 0x2C,
            "Enter" to 0x28,
            "Bksp" to 0x2A
        )
        keys.forEach { (label, code) ->
            val b = Button(this).apply { text = label }
            b.setOnClickListener {
                val h = getHid() ?: return@setOnClickListener
                h.sendKey(0, code)
                h.sendKey(0, 0)
            }
            kbRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(kbRow)

        setContentView(root)

        ensurePermissionsAndStart()
    }

    private fun ensurePermissionsAndStart() {
        val need = Build.VERSION.SDK_INT >= 31 &&
            (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED ||
             ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED)

        if (need) {
            ActivityCompat.requestPermissions(this, arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ), 1)
        } else {
            startBridge()
        }
    }

    private fun startBridge() {
        startForegroundService(Intent(this, BridgeService::class.java))
        BridgeService.instance?.hid?.onState = { msg ->
            runOnUiThread { status.text = msg }
        }
        try {
            startActivity(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(android.bluetooth.BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300))
        } catch (_: Exception) {}
        status.text = "HID active. Pair \"FastBridge HID\" from Mac Bluetooth settings."
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startBridge()
        } else {
            status.text = "Bluetooth permissions required"
        }
    }

    private fun getHid(): HidModule? = BridgeService.instance?.hid
}
