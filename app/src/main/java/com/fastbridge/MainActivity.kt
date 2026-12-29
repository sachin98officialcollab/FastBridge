package com.fastbridge

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var statusDot: View
    private lateinit var subText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            val hid = BridgeService.instance?.hid
            val connected = hid?.isConnected == true
            val reg = hid?.registered == true
            val msg = hid?.state ?: "Starting HID..."
            statusText.text = msg
            statusDot.background = circle(if (connected) 0xFF2ECC71.toInt() else if (reg) 0xFFF5A623.toInt() else 0xFFE74C3C.toInt())
            subText.text = "v2.0  •  Phone: " + phoneName() + "  •  HTTP: " + localIp() + ":8080"
            handler.postDelayed(this, 300)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF0E1116.toInt()
        window.decorView.setBackgroundColor(0xFF0E1116.toInt())

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                colors = intArrayOf(0xFF0E1116.toInt(), 0xFF12161D.toInt())
                orientation = GradientDrawable.Orientation.TOP_BOTTOM
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(0xFF1A1F27.toInt(), 16f)
        }
        statusDot = View(this).apply {
            background = circle(0xFFE74C3C.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(10) }
        }
        header.addView(statusDot)
        val headerCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        statusText = TextView(this).apply {
            text = "Starting..."
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            maxLines = 2
        }
        subText = TextView(this).apply {
            text = "v2.0"
            setTextColor(0xFF9AA4B2.toInt())
            textSize = 11f
        }
        headerCol.addView(statusText)
        headerCol.addView(subText)
        header.addView(headerCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val discBtn = styledButton("DISCOVERABLE", 0xFF2563EB.toInt())
        discBtn.setOnClickListener { makeDiscoverable() }
        header.addView(discBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginStart = dp(8) })
        root.addView(header)

        val padHint = TextView(this).apply {
            text = "Touchpad  •  drag to move  •  tap to click  •  2-finger scroll"
            setTextColor(0xFF7C8797.toInt())
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(6))
        }
        root.addView(padHint)

        val pad = TouchpadView(this)
        root.addView(pad, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val clickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(4))
        }
        fun addClick(label: String, mask: Int, color: Int) {
            val b = styledButton(label, color)
            b.setOnTouchListener { _, ev ->
                val h = BridgeService.instance?.hid
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> h?.sendMouse(mask, 0, 0)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> h?.sendMouse(0, 0, 0)
                }
                true
            }
            clickRow.addView(b, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginStart = dp(3); marginEnd = dp(3)
            })
        }
        addClick("LEFT", 1, 0xFF2B313B.toInt())
        addClick("MIDDLE", 4, 0xFF2B313B.toInt())
        addClick("RIGHT", 2, 0xFF2B313B.toInt())
        root.addView(clickRow)

        val typeBox = HidEditText(this).apply {
            hint = "Type here -> sends to Mac"
            setHintTextColor(0xFF6B7280.toInt())
            setTextColor(Color.WHITE)
            textSize = 15f
            setSingleLine(true)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = rounded(0xFF1A1F27.toInt(), 12f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        root.addView(typeBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(46)).apply {
            topMargin = dp(4); bottomMargin = dp(6)
        })

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun addKey(row: LinearLayout, label: String, mods: Int = 0, usage: Int, weight: Float = 1f) {
            val b = styledButton(label, 0xFF20252E.toInt())
            b.textSize = 12f
            b.setPadding(0, 0, 0, 0)
            b.setOnClickListener { BridgeService.instance?.hid?.sendKeyTap(mods, usage) }
            row.addView(b, LinearLayout.LayoutParams(0, dp(40), weight).apply {
                marginStart = dp(2); marginEnd = dp(2)
            })
        }
        addKey(row1, "ESC", 0, 0x29)
        addKey(row1, "TAB", 0, 0x2B)
        addKey(row1, "SHIFT", 0x02, 0)
        addKey(row1, "CTRL", 0x01, 0)
        addKey(row1, "CMD", 0x08, 0)
        addKey(row1, "BKSP", 0, 0x2A)
        root.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addKey(row2, "←", 0, 0x50)
        addKey(row2, "↑", 0, 0x52)
        addKey(row2, "↓", 0, 0x51)
        addKey(row2, "→", 0, 0x4F)
        addKey(row2, "SPACE", 0, 0x2C, 2.2f)
        addKey(row2, "ENTER", 0, 0x28, 1.4f)
        root.addView(row2)

        setContentView(root)
        ensurePermissions()
    }

    override fun onResume() { super.onResume(); handler.post(poll) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(poll) }

    private fun ensurePermissions() {
        val need = Build.VERSION.SDK_INT >= 31 &&
            (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED ||
             ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED)
        if (need) {
            ActivityCompat.requestPermissions(this, arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ), 1)
        } else startBridge()
    }

    private fun startBridge() {
        startForegroundService(Intent(this, BridgeService::class.java))
        makeDiscoverable()
    }

    private fun makeDiscoverable() {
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
            statusText.text = "Bluetooth permissions denied"
        }
    }

    private fun phoneName(): String {
        return try {
            val mgr = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            mgr.adapter?.name ?: "phone"
        } catch (_: Exception) { "phone" }
    }

    private fun localIp(): String {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.hostAddress?.startsWith("10.") == true || it.hostAddress?.startsWith("192.168.") == true }
                ?.hostAddress ?: "wifi-ip"
        } catch (_: Exception) { "wifi-ip" }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun rounded(color: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius * resources.displayMetrics.density
        }
    }
    private fun circle(color: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }
    private fun styledButton(label: String, bg: Int): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
            includeFontPadding = false
            background = rounded(bg, 10f)
            setPadding(dp(10), 0, dp(10), 0)
        }
    }

    inner class TouchpadView(context: Context) : View(context) {
        private var lx = 0f
        private var ly = 0f
        private var ly2 = 0f
        private var downTime = 0L
        private var moved = 0f
        private var twoFinger = false

        init {
            background = GradientDrawable().apply {
                setColor(0xFF151A22.toInt())
                cornerRadius = 18f * resources.displayMetrics.density
                setStroke(dp(1), 0xFF2A313D.toInt())
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val h = BridgeService.instance?.hid ?: return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lx = e.x; ly = e.y
                    downTime = System.currentTimeMillis()
                    moved = 0f
                    twoFinger = false
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (e.pointerCount >= 2) {
                        twoFinger = true
                        ly2 = e.getY(1)
                        h.sendMouse(0, 0, 0)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (twoFinger && e.pointerCount >= 2) {
                        val y = e.getY(1)
                        val dy = y - ly2
                        ly2 = y
                        if (dy > 1f || dy < -1f) h.sendMouse(0, 0, 0, (dy / 4f).toInt())
                    } else {
                        val dx = (e.x - lx) * 1.4f
                        val dy = (e.y - ly) * 1.4f
                        lx = e.x; ly = e.y
                        moved += Math.abs(dx) + Math.abs(dy)
                        val ix = dx.toInt()
                        val iy = dy.toInt()
                        if (ix != 0 || iy != 0) h.sendMouse(0, ix, iy)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val dt = System.currentTimeMillis() - downTime
                    if (!twoFinger && dt < 220 && moved < dp(12)) {
                        h.sendMouse(1, 0, 0)
                        h.sendMouse(0, 0, 0)
                    }
                }
            }
            return true
        }
    }

    inner class HidEditText(context: Context) : AppCompatEditText(context) {
        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
            val base = super.onCreateInputConnection(outAttrs) ?: return null
            return object : InputConnectionWrapper(base, true) {
                override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                    text?.forEach { BridgeService.instance?.hid?.sendTextChar(it) }
                    return super.commitText(text, newCursorPosition)
                }
                override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                    repeat(beforeLength) { BridgeService.instance?.hid?.sendKeyTap(0, 0x2A) }
                    return super.deleteSurroundingText(beforeLength, afterLength)
                }
                override fun sendKeyEvent(event: KeyEvent?): Boolean {
                    if (event?.action == KeyEvent.ACTION_DOWN) {
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_DEL -> BridgeService.instance?.hid?.sendKeyTap(0, 0x2A)
                            KeyEvent.KEYCODE_ENTER -> BridgeService.instance?.hid?.sendKeyTap(0, 0x28)
                        }
                    }
                    return super.sendKeyEvent(event)
                }
            }
        }
    }
}
