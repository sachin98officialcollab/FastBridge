package com.fastbridge

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private val MP = ViewGroup.LayoutParams.MATCH_PARENT
    private val WC = ViewGroup.LayoutParams.WRAP_CONTENT

    private lateinit var root: FrameLayout
    private lateinit var page1: FrameLayout
    private lateinit var page2: LinearLayout
    private lateinit var trackpad: TrackpadView
    private lateinit var indDot: View
    private lateinit var indText: TextView
    private lateinit var hDot: View
    private lateinit var hText: TextView

    private lateinit var kbPane: LinearLayout
    private lateinit var filePane: ScrollView
    private lateinit var tabKb: TextView
    private lateinit var tabFiles: TextView

    private lateinit var input: AppCompatEditText
    private lateinit var keyContainer: LinearLayout
    private var layoutIdx = 0

    private var mShift = false
    private var mCtrl = false
    private var mAlt = false
    private var mCmd = false
    private var caps = false
    private val modViews = mutableMapOf<String, TextView>()

    private lateinit var ipInput: AppCompatEditText
    private lateinit var portInput: AppCompatEditText
    private lateinit var queueBox: LinearLayout
    private lateinit var recvBox: LinearLayout
    private lateinit var serverUrl: TextView
    private lateinit var recvStatus: TextView

    private val rows = mutableListOf<UploadRow>()
    private var page = 1
    private val handler = Handler(Looper.getMainLooper())
    private var callbacksBound = false

    private class UploadRow(
        val uri: Uri, val name: String, val size: Long,
        val progress: ProgressBar, val pct: TextView,
        val status: TextView, val cancel: TextView, val retry: TextView
    ) { var token: CancelToken? = null }

    private var p2p: P2PModule? = null
    private lateinit var p2pRoom: AppCompatEditText
    private lateinit var p2pStatus: TextView
    private lateinit var p2pBar: ProgressBar
    private lateinit var p2pPct: TextView

    private val pickP2P = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        val module = p2p
        if (module == null) {
            Toast.makeText(this, "Enter room code and tap CONNECT first", Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        for (u in uris) {
            val (n, sz) = FileModule.queryFileInfo(this, u)
            module.send(u, n, sz)
        }
    }

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        for (u in uris) {
            val (n, s) = FileModule.queryFileInfo(this, u)
            addRow(u, n, s)
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            val svc = BridgeService.instance
            val h = svc?.hid
            val conn = h?.isConnected == true
            val reg = h?.registered == true
            val col = when { conn -> T.NEON; reg -> T.AMBER; else -> T.RED }
            val lbl = when { conn -> "MacBook Connected"; reg -> "Ready • Pair on Mac"; else -> "Not Connected" }
            indDot.background = oval(col)
            indText.text = lbl
            hDot.background = oval(col)
            hText.text = when { conn -> "Connected"; reg -> "Ready"; else -> "Offline" }

            val f = svc?.files
            if (f != null && !callbacksBound) {
                callbacksBound = true
                f.onReceivedChanged = { runOnUiThread { refreshReceived() } }
                f.onReceiveProgress = { _, sent, total -> runOnUiThread { recvStatus.text = "Receiving  ${pct(sent, total)}" } }
                refreshReceived()
            }
            handler.postDelayed(this, 400)
        }
    }

    private fun pct(a: Long, b: Long): String =
        if (b <= 0) "$a B" else "${(a * 100 / b)}%  (${kb(a)} / ${kb(b)})"

    private fun kb(v: Long): String = when {
        v >= 1_048_576 -> String.format("%.1f MB", v / 1048576.0)
        v >= 1024 -> String.format("%.1f KB", v / 1024.0)
        else -> "$v B"
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.decorView.isHapticFeedbackEnabled = false
        window.statusBarColor = T.BG
        window.navigationBarColor = T.BG
        root = FrameLayout(this).apply { setBackgroundColor(T.BG) }
        buildPage1()
        buildPage2()
        root.addView(page1)
        root.addView(page2)
        page2.visibility = View.GONE
        setContentView(root)
        askPerms()
    }

    override fun onResume() { super.onResume(); handler.post(poll) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(poll) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (page == 2) goPage1() else super.onBackPressed()
    }

    private fun oval(c: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(c) }

    private fun vib() {}

    private fun buildPage1() {
        page1 = FrameLayout(this)
        trackpad = TrackpadView(this)
        page1.addView(trackpad, FrameLayout.LayoutParams(MP, MP).apply {
            topMargin = dp(64); bottomMargin = dp(16); leftMargin = dp(12); rightMargin = dp(72)
        })

        val cursorStrip = CursorStripView(this)
        page1.addView(cursorStrip, FrameLayout.LayoutParams(dp(58), MP).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = dp(64); bottomMargin = dp(92); rightMargin = dp(10)
        })

        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(0xCC111513.toInt(), 18f, T.NEON_STROKE, 0.7f)
            setPadding(dp(12), dp(7), dp(14), dp(7))
            isClickable = true
            setOnClickListener { manualConnectOrPair() }
        }
        indDot = View(this).apply {
            background = oval(T.RED)
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) }
        }
        indText = TextView(this).apply {
            text = "Connecting…"; setTextColor(T.TEXT); textSize = 12f; typeface = medium()
        }
        pill.addView(indDot); pill.addView(indText)
        page1.addView(pill, FrameLayout.LayoutParams(WC, WC, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(18) })

        val fab = TextView(this).apply {
            text = "+"; gravity = Gravity.CENTER; setTextColor(T.BG); textSize = 30f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); includeFontPadding = false
            background = rippleDrawable(rounded(T.NEON, 31f), 0x88FFFFFF.toInt())
            elevation = dp(10).toFloat(); isClickable = true
            setOnClickListener {
                vib()
                animate().scaleX(0.9f).scaleY(0.9f).setDuration(70).withEndAction {
                    animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                }.start()
                goPage2()
            }
        }
        page1.addView(fab, FrameLayout.LayoutParams(dp(62), dp(62), Gravity.BOTTOM or Gravity.END).apply {
            bottomMargin = dp(24); rightMargin = dp(20)
        })
    }

    private fun goPage2() {
        if (page == 2) return
        page = 2
        val w = if (root.width > 0) root.width.toFloat() else 1080f
        page2.visibility = View.VISIBLE
        page2.translationX = w; page2.alpha = 0f
        page2.animate().translationX(0f).alpha(1f).setDuration(280).start()
    }

    private fun goPage1() {
        if (page == 1) return
        page = 1
        hideKb()
        val w = if (root.width > 0) root.width.toFloat() else 1080f
        page2.animate().translationX(w).alpha(0f).setDuration(240).withEndAction { page2.visibility = View.GONE }.start()
    }

    private fun buildPage2() {
        page2 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(T.BG)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(T.SURFACE, 16f, T.NEON_STROKE, 0.5f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val back = TextView(this).apply {
            text = "‹"; gravity = Gravity.CENTER; setTextColor(T.NEON); textSize = 26f
            typeface = medium(); includeFontPadding = false
            background = rippleDrawable(rounded(T.SURFACE_2, 12f)); isClickable = true
            setOnClickListener { vib(); goPage1() }
        }
        header.addView(back, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(8) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = "FASTBRIDGE"; setTextColor(T.TEXT); textSize = 13f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.12f
        })
        col.addView(TextView(this).apply {
            text = "Keyboard & File Hub"; setTextColor(T.TEXT_DIM); textSize = 10f
        })
        header.addView(col, LinearLayout.LayoutParams(0, WC, 1f))

        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(T.SURFACE_2, 14f, T.NEON_STROKE, 0.5f)
            setPadding(dp(8), dp(5), dp(10), dp(5)); isClickable = true
            setOnClickListener { manualConnectOrPair() }
        }
        hDot = View(this).apply {
            background = oval(T.RED)
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(6) }
        }
        hText = TextView(this).apply { text = "Offline"; setTextColor(T.TEXT); textSize = 10f; typeface = medium() }
        pill.addView(hDot); pill.addView(hText)
        header.addView(pill)

        val pair = TextView(this).apply {
            text = "PAIR"; gravity = Gravity.CENTER; setTextColor(T.BG); textSize = 10f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.08f
            background = rippleDrawable(rounded(T.NEON, 12f), 0x88FFFFFF.toInt())
            isClickable = true; setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener {
                vib(); discoverable()
                Toast.makeText(this@MainActivity, "Discoverable for 5 min — scan on Mac Bluetooth", Toast.LENGTH_LONG).show()
            }
        }
        header.addView(pair, LinearLayout.LayoutParams(WC, dp(34)).apply { marginStart = dp(8) })
        page2.addView(header)

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, dp(8)) }
        tabKb = tab("KEYBOARD"); tabFiles = tab("FILE HUB")
        tabs.addView(tabKb, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(5) })
        tabs.addView(tabFiles, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(5) })
        page2.addView(tabs)
        tabKb.setOnClickListener { vib(); showTab(0) }
        tabFiles.setOnClickListener { vib(); showTab(1) }

        val content = FrameLayout(this)
        page2.addView(content, LinearLayout.LayoutParams(MP, 0, 1f))
        buildKbPane(); buildFilePane()
        content.addView(kbPane); content.addView(filePane)
        filePane.visibility = View.GONE
        showTab(0)
    }

    private fun tab(t: String) = TextView(this).apply {
        text = t; gravity = Gravity.CENTER; textSize = 11f
        typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.1f
        includeFontPadding = false; isClickable = true
    }

    private fun showTab(i: Int) {
        if (i == 0) {
            kbPane.visibility = View.VISIBLE; filePane.visibility = View.GONE
            tabKb.background = rippleDrawable(rounded(T.NEON, 12f), 0x66FFFFFF.toInt()); tabKb.setTextColor(T.BG)
            tabFiles.background = rippleDrawable(rounded(T.SURFACE_2, 12f, T.NEON_STROKE, 0.5f)); tabFiles.setTextColor(T.TEXT_DIM)
        } else {
            kbPane.visibility = View.GONE; filePane.visibility = View.VISIBLE
            tabFiles.background = rippleDrawable(rounded(T.NEON, 12f), 0x66FFFFFF.toInt()); tabFiles.setTextColor(T.BG)
            tabKb.background = rippleDrawable(rounded(T.SURFACE_2, 12f, T.NEON_STROKE, 0.5f)); tabKb.setTextColor(T.TEXT_DIM)
            hideKb(); refreshReceived()
        }
    }

    private fun buildKbPane() {
        kbPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(T.SURFACE, 16f, T.NEON_STROKE, 0.6f)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        input = AppCompatEditText(this).apply {
            hint = "Type text… (sent only on SEND / ENTER)"
            setHintTextColor(0xFF6B7280.toInt()); setTextColor(T.TEXT); textSize = 13.5f
            typeface = medium(); setPadding(dp(10), dp(8), dp(10), dp(8))
            background = rounded(T.SURFACE_2, 12f, T.NEON_STROKE, 0.4f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            maxLines = 4; minLines = 1
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, id, _ ->
                if (id == EditorInfo.IME_ACTION_SEND) { sendBuffer(false); true } else false
            }
        }
        card.addView(input, LinearLayout.LayoutParams(0, WC, 1f))

        val send = TextView(this).apply {
            text = "SEND"; gravity = Gravity.CENTER; setTextColor(T.BG); textSize = 12f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.08f
            background = rippleDrawable(rounded(T.NEON, 12f), 0x88FFFFFF.toInt())
            isClickable = true; setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { vib(); sendBuffer(false) }
        }
        card.addView(send, LinearLayout.LayoutParams(WC, dp(44)).apply { marginStart = dp(8) })
        kbPane.addView(card, LinearLayout.LayoutParams(MP, WC).apply { bottomMargin = dp(4) })

        kbPane.addView(TextView(this).apply {
            text = "Buffered — nothing sends while typing. SEND sends text; ENTER sends text + Enter (or Enter alone if empty)."
            setTextColor(T.TEXT_DIM); textSize = 10f; setPadding(dp(4), 0, dp(4), dp(6))
        })

        val scroll = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        keyContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(2), dp(2), dp(2), dp(8)) }
        scroll.addView(keyContainer)
        kbPane.addView(scroll, LinearLayout.LayoutParams(MP, 0, 1f))
        buildLayout()
    }

    private fun sendBuffer(enter: Boolean) {
        val h = BridgeService.instance?.hid
        val txt = input.text?.toString().orEmpty()
        if (txt.isEmpty() && !enter) { Toast.makeText(this, "Nothing to send", Toast.LENGTH_SHORT).show(); return }
        if (h == null) { Toast.makeText(this, "Not connected", Toast.LENGTH_SHORT).show(); return }
        h.sendText(txt, enter) { runOnUiThread { input.setText(""); hideKb() } }
    }

    private fun enterKey() {
        val h = BridgeService.instance?.hid ?: return
        val txt = input.text?.toString().orEmpty()
        if (txt.isNotEmpty()) h.sendText(txt, true) { runOnUiThread { input.setText(""); hideKb() } }
        else h.sendKeyTap(0, 0x28)
        vib()
    }

    private fun hideKb() {
        try {
            if (::input.isInitialized) {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(input.windowToken, 0); input.clearFocus()
            }
        } catch (_: Exception) {}
    }

    private fun mods(): Int {
        var m = 0
        if (mCtrl) m = m or 0x01
        if (mShift) m = m or 0x02
        if (mAlt) m = m or 0x04
        if (mCmd) m = m or 0x08
        return m
    }

    private fun clearMods() {
        if (mShift || mCtrl || mAlt || mCmd) {
            mShift = false; mCtrl = false; mAlt = false; mCmd = false; refreshMods()
        }
    }

    private fun tap(u: Int) {
        BridgeService.instance?.hid?.sendKeyTap(mods(), u); clearMods(); vib()
    }

    private fun tapLetter(u: Int) {
        var m = mods() and 0x02.inv()
        if (mShift xor caps) m = m or 0x02
        BridgeService.instance?.hid?.sendKeyTap(m, u); clearMods(); vib()
    }

    private fun tapSym(u: Int, shift: Boolean) {
        var m = mods(); if (shift) m = m or 0x02
        BridgeService.instance?.hid?.sendKeyTap(m, u); clearMods(); vib()
    }

    private fun refreshMods() {
        fun set(id: String, on: Boolean) {
            val v = modViews[id] ?: return
            v.background = rippleDrawable(rounded(if (on) T.NEON else T.SURFACE_2, 10f, if (on) T.NEON else T.NEON_STROKE, 0.6f), 0x66FFFFFF.toInt())
            v.setTextColor(if (on) T.BG else T.TEXT)
        }
        set("caps", caps); set("shift", mShift); set("ctrl", mCtrl); set("alt", mAlt); set("cmd", mCmd)
    }

    private fun keyView(label: String, w: Float, bg: Int, fg: Int, small: Boolean): TextView =
        TextView(this).apply {
            text = label; gravity = Gravity.CENTER; setTextColor(fg)
            textSize = if (small) 9.5f else 12.5f; typeface = medium(); maxLines = 1
            includeFontPadding = false; setPadding(0, 0, 0, 0)
            background = rippleDrawable(rounded(bg, 10f, T.NEON_STROKE, 0.6f)); isClickable = true
            layoutParams = LinearLayout.LayoutParams(0, dp(if (small) 38 else 44), w).apply {
                marginStart = dp(1); marginEnd = dp(1); topMargin = dp(2); bottomMargin = dp(2)
            }
        }

    private fun row(views: List<View>) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        views.forEach { r.addView(it) }
        keyContainer.addView(r)
    }

    private fun rowTop() {
        val esc = keyView("ESC", 1.1f, T.SURFACE_2, T.TEXT, true).also { it.setOnClickListener { tap(0x29) } }
        val tab = keyView("TAB", 1.1f, T.SURFACE_2, T.TEXT, true).also { it.setOnClickListener { tap(0x2B) } }
        fun mod(id: String, lbl: String, isOn: Boolean, toggle: () -> Unit): TextView {
            val v = keyView(lbl, 1.1f, if (isOn) T.NEON else T.SURFACE_2, if (isOn) T.BG else T.TEXT, true)
            v.setOnClickListener { vib(); toggle(); refreshMods() }
            modViews[id] = v
            return v
        }
        val capsV = mod("caps", "CAPS", caps) { caps = !caps }
        val shiftV = mod("shift", "SHIFT", mShift) { mShift = !mShift }
        val ctrlV = mod("ctrl", "CTRL", mCtrl) { mCtrl = !mCtrl }
        val altV = mod("alt", "ALT", mAlt) { mAlt = !mAlt }
        row(listOf(esc, tab, capsV, shiftV, ctrlV, altV))
        val cmdV = mod("cmd", "CMD", mCmd) { mCmd = !mCmd }
        val bksp = keyView("BKSP", 1.6f, T.SURFACE_2, T.TEXT, true).also { it.setOnClickListener { tap(0x2A) } }
        val left = keyView("←", 1f, T.SURFACE_2, T.TEXT, true).also { it.setOnClickListener { tap(0x50) } }
        val up = keyView("↑", 1f, T.SURFACE_2, T.TEXT, true).also { it.setOnClickListener { tap(0x52) } }
        val down = keyView("↓", 1f, T.SURFACE_2, T.TEXT, true).also { it.setOnClickListener { tap(0x51) } }
        val right = keyView("→", 1f, T.SURFACE_2, T.TEXT, true).also { it.setOnClickListener { tap(0x4F) } }
        row(listOf(cmdV, bksp, left, up, down, right))
    }

    private fun buildLayout() {
        keyContainer.removeAllViews()
        modViews.clear()
        rowTop()

        val fRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 1..12) {
            val v = keyView("F$i", 1f, T.SURFACE, T.NEON, true)
            val usage = 0x3A + (i - 1)
            v.setOnClickListener { tap(usage) }
            fRow.addView(v, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                marginStart = dp(1); marginEnd = dp(1); topMargin = dp(2)
            })
        }
        keyContainer.addView(fRow)

        when (layoutIdx) {
            0 -> qwerty()
            1 -> numbers()
            else -> navigation()
        }

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val abc = keyView("ABC", 1.2f, if (layoutIdx == 0) T.NEON else T.SURFACE_2, if (layoutIdx == 0) T.BG else T.TEXT, false)
        abc.setOnClickListener { vib(); layoutIdx = 0; buildLayout() }
        val num = keyView("123", 1.2f, if (layoutIdx == 1) T.NEON else T.SURFACE_2, if (layoutIdx == 1) T.BG else T.TEXT, false)
        num.setOnClickListener { vib(); layoutIdx = 1; buildLayout() }
        val nav = keyView("NAV", 1.2f, if (layoutIdx == 2) T.NEON else T.SURFACE_2, if (layoutIdx == 2) T.BG else T.TEXT, false)
        nav.setOnClickListener { vib(); layoutIdx = 2; buildLayout() }
        val space = keyView("SPACE", 3.2f, T.SURFACE_2, T.TEXT, false)
        space.setOnClickListener { tap(0x2C) }
        val enter = keyView("ENTER", 1.8f, T.NEON, T.BG, false)
        enter.setOnClickListener { enterKey() }
        bottom.addView(abc, LinearLayout.LayoutParams(0, dp(44), 1.2f).apply { marginStart = dp(1); marginEnd = dp(1); bottomMargin = dp(2) })
        bottom.addView(num, LinearLayout.LayoutParams(0, dp(44), 1.2f).apply { marginStart = dp(1); marginEnd = dp(1); bottomMargin = dp(2) })
        bottom.addView(nav, LinearLayout.LayoutParams(0, dp(44), 1.2f).apply { marginStart = dp(1); marginEnd = dp(1); bottomMargin = dp(2) })
        bottom.addView(space, LinearLayout.LayoutParams(0, dp(44), 3.2f).apply { marginStart = dp(1); marginEnd = dp(1); bottomMargin = dp(2) })
        bottom.addView(enter, LinearLayout.LayoutParams(0, dp(44), 1.8f).apply { marginStart = dp(1); marginEnd = dp(1); bottomMargin = dp(2) })
        keyContainer.addView(bottom)
    }

    private fun qwerty() {
        val rows = listOf(
            "qwertyuiop",
            "asdfghjkl",
            "zxcvbnm"
        )
        rows.forEachIndexed { idx, s ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (idx == 1) r.addView(Spacer(dp(14)))
            if (idx == 2) r.addView(Spacer(dp(26)))
            for ((i, ch) in s.withIndex()) {
                val usage = 0x04 + (ch - 'a')
                val v = keyView(ch.uppercase(), 1f, T.SURFACE_2, T.TEXT, false)
                v.setOnClickListener { tapLetter(usage) }
                r.addView(v)
            }
            if (idx == 2) {
                val bksp = keyView("⌫", 1.6f, T.SURFACE, T.NEON, false)
                bksp.setOnClickListener { tap(0x2A) }
                r.addView(bksp, LinearLayout.LayoutParams(0, dp(44), 1.6f).apply {
                    marginStart = dp(1); marginEnd = dp(1); topMargin = dp(2); bottomMargin = dp(2)
                })
            }
            if (idx == 1) r.addView(Spacer(dp(14)))
            keyContainer.addView(r)
        }
    }

    private fun numbers() {
        val r1 = listOf("1" to (0x1E to false), "2" to (0x1F to false), "3" to (0x20 to false),
            "4" to (0x21 to false), "5" to (0x22 to false), "6" to (0x23 to false),
            "7" to (0x24 to false), "8" to (0x25 to false), "9" to (0x26 to false),
            "0" to (0x27 to false))
        val r2 = listOf("!" to (0x1E to true), "@" to (0x1F to true), "#" to (0x20 to true),
            "$" to (0x21 to true), "%" to (0x22 to true), "^" to (0x23 to true),
            "&" to (0x24 to true), "*" to (0x25 to true), "(" to (0x26 to true), ")" to (0x27 to true))
        val r3 = listOf("-" to (0x2D to false), "_" to (0x2D to true), "=" to (0x2E to false),
            "+" to (0x2E to true), "[" to (0x2F to false), "]" to (0x30 to false),
            ";" to (0x33 to false), ":" to (0x33 to true), "'" to (0x34 to false),
            "\"" to (0x34 to true))
        val r4 = listOf("/" to (0x38 to false), "?" to (0x38 to true), "," to (0x36 to false),
            "." to (0x37 to false), "<" to (0x36 to true), ">" to (0x37 to true),
            "\\" to (0x31 to false), "|" to (0x31 to true), "`" to (0x35 to false), "~" to (0x35 to true))
        for (list in listOf(r1, r2, r3, r4)) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((label, spec) in list) {
                val (u, sh) = spec
                val v = keyView(label, 1f, T.SURFACE_2, T.TEXT, false)
                v.setOnClickListener { tapSym(u, sh) }
                r.addView(v)
            }
            keyContainer.addView(r)
        }
    }

    private fun navigation() {
        val r1 = listOf("HOME" to 0x4A, "END" to 0x4D, "PGUP" to 0x4B, "PGDN" to 0x4E)
        val r2 = listOf("INS" to 0x49, "DEL" to 0x4C, "PRTSC" to 0x46, "PAUSE" to 0x48)
        val r3 = listOf("ESC" to 0x29, "TAB" to 0x2B, "SPACE" to 0x2C, "ENTER" to 0x28)
        for (list in listOf(r1, r2, r3)) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((label, usage) in list) {
                val v = keyView(label, 1f, T.SURFACE_2, T.TEXT, true)
                if (label == "ENTER") v.setOnClickListener { enterKey() }
                else v.setOnClickListener { tap(usage) }
                r.addView(v)
            }
            keyContainer.addView(r)
        }
        val r4 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = keyView("←", 1f, T.SURFACE, T.NEON, true).also { it.setOnClickListener { tap(0x50) } }
        val up = keyView("↑", 1f, T.SURFACE, T.NEON, true).also { it.setOnClickListener { tap(0x52) } }
        val down = keyView("↓", 1f, T.SURFACE, T.NEON, true).also { it.setOnClickListener { tap(0x51) } }
        val right = keyView("→", 1f, T.SURFACE, T.NEON, true).also { it.setOnClickListener { tap(0x4F) } }
        r4.addView(left); r4.addView(up); r4.addView(down); r4.addView(right)
        keyContainer.addView(r4)
    }

    private fun Spacer(w: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(w, 1) }

    private fun buildFilePane() {
        filePane = ScrollView(this).apply { isFillViewport = true; overScrollMode = View.OVER_SCROLL_NEVER }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(2), dp(2), dp(2), dp(16)) }
        col.addView(buildP2PCard(), LinearLayout.LayoutParams(MP, WC).apply { bottomMargin = dp(12) })

        val targetCard = LinearLayout(this).apply {
            visibility = View.GONE
            orientation = LinearLayout.VERTICAL
            background = rounded(T.SURFACE, 16f, T.NEON_STROKE, 0.6f)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        targetCard.addView(TextView(this).apply {
            text = "MACBOOK RECEIVER"; setTextColor(T.NEON); textSize = 11f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.1f
        })
        targetCard.addView(TextView(this).apply {
            text = "Run the FastBridge receiver on Mac (Terminal), port 9000"
            setTextColor(T.TEXT_DIM); textSize = 10f; setPadding(0, dp(4), 0, dp(8))
        })

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        ipInput = AppCompatEditText(this).apply {
            hint = "Mac IP e.g. 10.81.8.20"; setHintTextColor(0xFF6B7280.toInt())
            setTextColor(T.TEXT); textSize = 13f; typeface = medium(); setSingleLine(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = rounded(T.SURFACE_2, 12f, T.NEON_STROKE, 0.4f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        portInput = AppCompatEditText(this).apply {
            hint = "9000"; setHintTextColor(0xFF6B7280.toInt()); setTextColor(T.TEXT)
            textSize = 13f; typeface = medium(); setSingleLine(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = rounded(T.SURFACE_2, 12f, T.NEON_STROKE, 0.4f)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("9000")
        }
        row1.addView(ipInput, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
        row1.addView(portInput, LinearLayout.LayoutParams(dp(80), dp(42)))
        targetCard.addView(row1)

        val pick = TextView(this).apply {
            text = "＋ PICK FILES TO SEND"; gravity = Gravity.CENTER; setTextColor(T.BG); textSize = 12f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.08f
            background = rippleDrawable(rounded(T.NEON, 14f), 0x88FFFFFF.toInt())
            isClickable = true; setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { vib(); pickFiles.launch(arrayOf("*/*")) }
        }
        targetCard.addView(pick, LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(10) })

        queueBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, 0) }
        targetCard.addView(queueBox)
        col.addView(targetCard, LinearLayout.LayoutParams(MP, WC).apply { bottomMargin = dp(12) })

        val recvCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(T.SURFACE, 16f, T.NEON_STROKE, 0.6f)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        recvCard.addView(TextView(this).apply {
            text = "MACBOOK → ANDROID"; setTextColor(T.NEON); textSize = 11f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.1f
        })
        serverUrl = TextView(this).apply {
            setTextColor(T.TEXT); textSize = 12f; typeface = medium()
            setPadding(0, dp(4), 0, dp(2))
        }
        recvStatus = TextView(this).apply {
            setTextColor(T.TEXT_DIM); textSize = 10.5f; setPadding(0, 0, 0, dp(8))
            text = "Open this URL in Safari on Mac and upload files:"
        }
        recvCard.addView(recvStatus)
        recvCard.addView(serverUrl)
        recvBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, 0) }
        recvCard.addView(recvBox)
        col.addView(recvCard, LinearLayout.LayoutParams(MP, WC))

        filePane.addView(col)
        updateServerUrl()
    }

    private fun updateServerUrl() {
        val f = BridgeService.instance?.files
        val ip = f?.localIp() ?: "phone-ip"
        serverUrl.text = "http://$ip:8080"
    }

    private fun addRow(uri: Uri, name: String, size: Long) {
        val rowCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(T.SURFACE_2, 12f, T.NEON_STROKE, 0.4f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(6) }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val nm = TextView(this).apply { text = name; setTextColor(T.TEXT); textSize = 12f; typeface = medium(); maxLines = 1 }
        top.addView(nm, LinearLayout.LayoutParams(0, WC, 1f))
        val sz = TextView(this).apply { text = kb(size); setTextColor(T.TEXT_DIM); textSize = 10f }
        top.addView(sz)
        rowCard.addView(top)

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progress = 0
        }
        rowCard.addView(bar, LinearLayout.LayoutParams(MP, dp(6)).apply { topMargin = dp(6) })

        val status = TextView(this).apply { text = "Queued"; setTextColor(T.TEXT_DIM); textSize = 10f; setPadding(0, dp(4), 0, 0) }
        val pctView = TextView(this).apply { text = ""; setTextColor(T.NEON); textSize = 10f }
        rowCard.addView(status)
        rowCard.addView(pctView)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0) }
        val cancel = smallBtn("CANCEL")
        val retry = smallBtn("RETRY")
        actions.addView(cancel, LinearLayout.LayoutParams(WC, dp(30)).apply { marginEnd = dp(8) })
        actions.addView(retry, LinearLayout.LayoutParams(WC, dp(30)))
        rowCard.addView(actions)

        queueBox.addView(rowCard)

        val row = UploadRow(uri, name, size, bar, pctView, status, cancel, retry)
        rows.add(row)
        cancel.setOnClickListener { vib(); row.token?.cancel() }
        retry.setOnClickListener { vib(); startUpload(row) }

        startUpload(row)
    }

    private fun smallBtn(t: String) = TextView(this).apply {
        text = t; gravity = Gravity.CENTER; setTextColor(T.NEON); textSize = 10f
        typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.06f
        background = rippleDrawable(rounded(T.SURFACE, 10f, T.NEON_STROKE, 0.6f), 0x66C8FF36)
        isClickable = true; setPadding(dp(10), 0, dp(10), 0)
    }

    private fun startUpload(row: UploadRow) {
        val host = ipInput.text?.toString()?.trim().orEmpty()
        val port = portInput.text?.toString()?.trim()?.toIntOrNull() ?: 9000
        if (host.isEmpty()) {
            row.status.text = "Enter Mac IP first"
            return
        }
        row.status.text = "Connecting…"
        row.progress.progress = 0
        row.pct.text = ""
        row.token = FileModule.uploadToMac(applicationContext, row.uri, row.name, row.size, host, port, object : UploadCallback {
            override fun onProgress(sent: Long, total: Long) = runOnUiThread {
                val p = if (total > 0) (sent * 1000 / total).toInt().coerceIn(0, 1000) else 0
                row.progress.progress = p
                row.pct.text = "${p / 10}%  ${kb(sent)} / ${kb(total)}"
                row.status.text = "Sending…"
            }
            override fun onSuccess() = runOnUiThread {
                row.progress.progress = 1000
                row.pct.text = "100%  ${kb(row.size)}"
                row.status.text = "Uploaded"
                vib()
            }
            override fun onCancelled() = runOnUiThread { row.status.text = "Cancelled" }
            override fun onError(message: String) = runOnUiThread {
                row.status.text = "Error: $message"
            }
        })
    }

    private fun refreshReceived() {
        if (!::recvBox.isInitialized) return
        updateServerUrl()
        recvBox.removeAllViews()
        val list = BridgeService.instance?.files?.listReceived() ?: return
        if (list.isEmpty()) {
            recvBox.addView(TextView(this).apply {
                text = "No files received yet."; setTextColor(T.TEXT_DIM); textSize = 11f
                setPadding(0, dp(4), 0, 0)
            })
            return
        }
        for (it in list) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = rounded(T.SURFACE_2, 10f, T.NEON_STROKE, 0.4f)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(6) }
            }
            r.addView(TextView(this).apply {
                text = it.name; setTextColor(T.TEXT); textSize = 11.5f; typeface = medium(); maxLines = 1
            }, LinearLayout.LayoutParams(0, WC, 1f))
            r.addView(TextView(this).apply {
                text = kb(it.size); setTextColor(T.TEXT_DIM); textSize = 10f
            })
            recvBox.addView(r)
        }
    }

    private fun buildP2PCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(T.SURFACE, 16f, T.NEON_STROKE, 0.6f)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        card.addView(TextView(this).apply {
            text = "P2P STREAM • CODE ONLY (NO IP / ANY WI-FI)"
            setTextColor(T.NEON); textSize = 11f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.1f
        })
        card.addView(TextView(this).apply {
            text = "Mac Chrome: open receiver.html → choose save folder → type its 6-char room here. WebRTC direct or TURN relay; file is not stored on cloud."
            setTextColor(T.TEXT_DIM); textSize = 10f; setPadding(0, dp(4), 0, dp(8))
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        p2pRoom = AppCompatEditText(this).apply {
            hint = "ROOM e.g. ABC123"
            setHintTextColor(0xFF6B7280.toInt()); setTextColor(T.TEXT)
            textSize = 14f; typeface = medium(); setSingleLine(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = rounded(T.SURFACE_2, 12f, T.NEON_STROKE, 0.4f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(android.text.InputFilter.LengthFilter(6))
        }
        val conn = TextView(this).apply {
            text = "CONNECT"; gravity = Gravity.CENTER; setTextColor(T.BG); textSize = 11f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.06f
            background = rippleDrawable(rounded(T.NEON, 12f), 0x88FFFFFF.toInt())
            isClickable = true; setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { connectP2P() }
        }
        row.addView(p2pRoom, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
        row.addView(conn, LinearLayout.LayoutParams(WC, dp(42)))
        card.addView(row)

        val pick = TextView(this).apply {
            text = "▲ PICK FILES & SEND P2P"
            gravity = Gravity.CENTER; setTextColor(T.BG); textSize = 12f
            typeface = Typeface.create("sans-serif", Typeface.BOLD); letterSpacing = 0.08f
            background = rippleDrawable(rounded(T.NEON, 14f), 0x88FFFFFF.toInt())
            isClickable = true; setPadding(0, dp(12), 0, dp(12))
            setOnClickListener { pickP2P.launch(arrayOf("*/*")) }
        }
        card.addView(pick, LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(8) })

        p2pBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progress = 0 }
        card.addView(p2pBar, LinearLayout.LayoutParams(MP, dp(6)).apply { topMargin = dp(8) })
        p2pPct = TextView(this).apply { setTextColor(T.NEON); textSize = 10f; setPadding(0, dp(4), 0, 0) }
        p2pStatus = TextView(this).apply { text = "Not connected"; setTextColor(T.TEXT_DIM); textSize = 10.5f }
        card.addView(p2pPct)
        card.addView(p2pStatus)
        return card
    }

    private fun connectP2P() {
        val code = p2pRoom.text?.toString()?.trim()?.uppercase().orEmpty()
        if (code.length < 4) {
            Toast.makeText(this, "Enter room code from Mac receiver page", Toast.LENGTH_SHORT).show()
            return
        }
        p2p?.stop()
        val mod = P2PModule(this)
        p2p = mod
        mod.onStatus = { msg -> runOnUiThread { if (::p2pStatus.isInitialized) p2pStatus.text = msg } }
        mod.onProgress = { sent, total -> runOnUiThread {
            if (::p2pBar.isInitialized) {
                val p = if (total > 0) (sent * 1000 / total).toInt().coerceIn(0, 1000) else 0
                p2pBar.progress = p
                p2pPct.text = "${p / 10}%  ${kb(sent)} / ${kb(total)}"
            }
        } }
        mod.start(code)
    }

    private fun manualConnectOrPair() {
        val hid = BridgeService.instance?.hid
        if (hid != null && hid.hasSavedMac()) {
            hid.reconnectNow()
        } else {
            discoverable()
        }
    }

    private fun discoverable() {
        try {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300))
        } catch (_: Exception) {}
    }

    private fun askPerms() {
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
    }

    override fun onRequestPermissionsResult(req: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(req, permissions, grants)
        if (req == 1 && grants.isNotEmpty() && grants.all { it == PackageManager.PERMISSION_GRANTED }) startBridge()
        else Toast.makeText(this, "Bluetooth permissions required", Toast.LENGTH_LONG).show()
    }
}
