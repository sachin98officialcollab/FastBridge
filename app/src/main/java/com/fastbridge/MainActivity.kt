package com.fastbridge

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            status.text = BridgeService.lastHidState
            handler.postDelayed(this, 400)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }

        status = TextView(this).apply {
            text = "Starting..."
            textSize = 16f
        }
        root.addView(status)

        val pad = object : View(this) {
            var lx = 0f
            var ly = 0f
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val h = BridgeService.instance?.hid ?: return true
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y }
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
        fun addHoldButton(label: String, mask: Int) {
            val b = Button(this).apply { text = label }
            b.setOnTouchListener { _, ev ->
                val h = BridgeService.instance?.hid ?: return@setOnTouchListener true
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> h.sendMouse(mask, 0, 0)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> h.sendMouse(0, 0, 0)
                }
                true
            }
            clickRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        addHoldButton("LEFT CLICK", 1)
        addHoldButton("RIGHT CLICK", 2)
        root.addView(clickRow)

        val kbRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val keys = listOf(
            "A" to 0x04, "B" to 0x05, "C" to 0x06,
            "SPACE" to 0x2C, "ENTER" to 0x28, "BKSP" to 0x2A
        )
        keys.forEach { (label, code) ->
            val b = Button(this).apply { text = label }
            b.setOnClickListener {
                val h = BridgeService.instance?.hid ?: return@setOnClickListener
                h.sendKey(0, code)
                h.sendKey(0, 0)
            }
            kbRow.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(kbRow)

        setContentView(root)
        ensurePermissionsAndStart()
    }

    override fun onResume() { super.onResume(); handler.post(poll) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(poll) }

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
        val adapter = BluetoothAdapter.getDefaultAdapter()
        val phoneName = try { adapter?.name ?: "phone" } catch (_: Exception) { "phone" }
        BridgeService.lastHidState = "HID starting. Phone name: \$phoneName"
        try {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300))
        } catch (_: Exception) {}
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
            startBridge()
        } else {
            status.text = "Bluetooth permissions denied"
        }
    }
}
