package com.example.island

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import java.util.Locale

// The Jarvis app: chat, look, launch and setup
class OrbActivity : Activity() {
    private val bg = 0xFF04070C.toInt()
    private val card = 0xFF0C131C.toInt()
    private val muted = 0x99FFFFFF.toInt()

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var orb: OrbView
    private lateinit var statusLine: TextView
    private lateinit var content: FrameLayout
    private lateinit var chatList: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var live: TextView
    private lateinit var setupStatus: TextView
    private lateinit var launchStatus: TextView
    private val tabs = ArrayList<TextView>()
    private val pages = ArrayList<View>()
    private var assistant: Assistant? = null
    private var previewTts: TextToSpeech? = null
    private var previewReady = false
    private var voiceList: LinearLayout? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun accent(): Int = Color.HSVToColor(floatArrayOf(prefs.getInt("hue2", 200).toFloat(), 0.55f, 1f))

    private fun ok(p: String): Boolean = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun open(i: Intent) {
        try {
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(this, "I couldn't open that screen.", Toast.LENGTH_LONG).show()
        }
    }

    private fun rounded(color: Int, radius: Int, stroke: Int = 0): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radius).toFloat()
        if (stroke != 0) g.setStroke(dp(1), stroke)
        return g
    }

    private fun text(t: String, size: Float, color: Int = Color.WHITE, bold: Boolean = false): TextView {
        val v = TextView(this)
        v.text = t
        v.textSize = size
        v.setTextColor(color)
        if (bold) v.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        return v
    }

    private fun header(t: String): TextView {
        val v = text(t.uppercase(Locale.US), 12f, accent(), true)
        v.letterSpacing = 0.15f
        v.setPadding(dp(4), dp(18), 0, dp(8))
        return v
    }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit): TextView {
        val b = text(label, 15f, if (primary) Color.BLACK else Color.WHITE, true)
        b.gravity = Gravity.CENTER
        b.setPadding(dp(16), dp(13), dp(16), dp(13))
        b.background = if (primary) rounded(accent(), 24) else rounded(0xFF16202B.toInt(), 24, 0x22FFFFFF)
        b.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.topMargin = dp(8)
        b.layoutParams = lp
        return b
    }

    private fun chip(label: String, onClick: () -> Unit): TextView {
        val c = text(label, 13f, Color.WHITE)
        c.setPadding(dp(14), dp(8), dp(14), dp(8))
        c.background = rounded(0xFF121C27.toInt(), 18, 0x33FFFFFF)
        c.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(-2, -2)
        lp.rightMargin = dp(8)
        c.layoutParams = lp
        return c
    }

    private fun box(): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(16), dp(10), dp(16), dp(16))
        c.background = rounded(card, 20, 0x14FFFFFF)
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(10)
        c.layoutParams = lp
        return c
    }

    private fun note(t: String): TextView {
        val v = text(t, 13f, muted)
        v.setPadding(0, dp(6), 0, dp(4))
        return v
    }

    private fun toggle(label: String, key: String, def: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(8), 0, dp(8))
        row.addView(text(label, 15f), LinearLayout.LayoutParams(0, -2, 1f))
        val sw = Switch(this)
        sw.isChecked = prefs.getBoolean(key, def)
        sw.setOnCheckedChangeListener { _, on ->
            prefs.edit().putBoolean(key, on).apply()
            onChange(on)
        }
        row.addView(sw)
        return row
    }

    private fun slider(label: String, lo: Int, hi: Int, current: Int, shown: (Int) -> String, onChange: (Int) -> Unit, onDone: () -> Unit = {}): LinearLayout {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(0, dp(6), 0, dp(2))
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(text(label, 14f), LinearLayout.LayoutParams(0, -2, 1f))
        val value = text(shown(current), 13f, muted)
        row.addView(value)
        col.addView(row)
        val bar = SeekBar(this)
        bar.setMax(hi - lo)
        bar.progress = (current - lo).coerceIn(0, hi - lo)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                value.text = shown(p + lo)
                if (fromUser) onChange(p + lo)
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {
                onDone()
            }
        })
        col.addView(bar)
        return col
    }

    private fun scrollPage(inner: LinearLayout): ScrollView {
        val sv = ScrollView(this)
        inner.setPadding(dp(14), dp(4), dp(14), dp(30))
        sv.addView(inner)
        return sv
    }

    private fun lookChanged() {
        applyLook(orb, this)
        JarvisService.instance?.refreshBubble()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("orb", Context.MODE_PRIVATE)
        window.statusBarColor = bg
        window.navigationBarColor = bg

        // the old island pill is retired
        try {
            stopService(Intent(this, IslandService::class.java))
        } catch (e: Exception) {
        }

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(bg)

        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(dp(18), dp(14), dp(18), 0)
        val title = text("J.A.R.V.I.S.", 18f, Color.WHITE, true)
        title.letterSpacing = 0.25f
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        statusLine = text("Standing by", 12f, muted)
        top.addView(statusLine)
        root.addView(top)

        orb = OrbView(this)
        applyLook(orb, this)
        orb.setOnClickListener { talk() }
        root.addView(orb, LinearLayout.LayoutParams(-1, dp(250)))

        val hint = text("Tap the orb to talk. Drag it to look around.", 12f, muted)
        hint.gravity = Gravity.CENTER
        root.addView(hint, LinearLayout.LayoutParams(-1, -2))

        val tabRow = LinearLayout(this)
        tabRow.orientation = LinearLayout.HORIZONTAL
        tabRow.setPadding(dp(10), dp(10), dp(10), dp(6))
        for ((n, name) in listOf("Chat", "Look", "Launch", "Setup").withIndex()) {
            val t = text(name, 14f, muted, true)
            t.gravity = Gravity.CENTER
            t.setPadding(0, dp(10), 0, dp(10))
            t.setOnClickListener { showTab(n) }
            tabs.add(t)
            tabRow.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(tabRow)

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        pages.add(buildChat())
        pages.add(buildLook())
        pages.add(buildLaunch())
        pages.add(buildSetup())
        for (p in pages) {
            p.visibility = View.GONE
            content.addView(p, FrameLayout.LayoutParams(-1, -1))
        }

        setContentView(root)

        val a = Assistant(this) { s ->
            runOnUiThread {
                orb.state = s
                statusLine.text = when (s) {
                    OrbState.LISTENING -> "Listening\u2026"
                    OrbState.THINKING -> "Thinking\u2026"
                    OrbState.SPEAKING -> "Speaking"
                    OrbState.IDLE -> "Standing by"
                }
            }
        }
        a.onLevel = { lv -> runOnUiThread { orb.level = lv } }
        a.onLine = { who, t -> runOnUiThread { showLine(who, t) } }
        assistant = a

        orb.popIn()
        val start = intent?.getIntExtra("tab", -1) ?: -1
        showTab(if (start in 0..3) start else if (prefs.getString("groq_key", "").isNullOrBlank()) 3 else 0)
    }

    override fun onResume() {
        super.onResume()
        WakeBus.orbActive = true
        assistant?.speakOut = prefs.getBoolean("speak_chat", true)
        if (prefs.getBoolean("service_on", true) && Settings.canDrawOverlays(this) && JarvisService.instance == null) {
            JarvisService.start(this, false)
        }
        if (::setupStatus.isInitialized && (setupStatus.text.startsWith("Brain says"))) setupStatus.text = ""
        refresh()
    }

    override fun onPause() {
        super.onPause()
        assistant?.stop()
        WakeBus.orbActive = false
    }

    override fun onDestroy() {
        assistant?.shutdown()
        try {
            previewTts?.shutdown()
        } catch (e: Exception) {
        }
        super.onDestroy()
    }

    private fun showTab(n: Int) {
        for ((i, t) in tabs.withIndex()) {
            t.setTextColor(if (i == n) Color.WHITE else muted)
            t.background = if (i == n) rounded(0xFF15202C.toInt(), 16) else null
        }
        for ((i, p) in pages.withIndex()) p.visibility = if (i == n) View.VISIBLE else View.GONE
        if (n == 0) chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
        refresh()
    }

    private fun talk() {
        if (!ok(Manifest.permission.RECORD_AUDIO)) {
            showTab(3)
            Toast.makeText(this, "Tap Allow microphone first.", Toast.LENGTH_LONG).show()
            return
        }
        showTab(0)
        assistant?.tap()
    }

    // ---------- Chat ----------

    private fun buildChat(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        chatScroll = ScrollView(this)
        chatList = LinearLayout(this)
        chatList.orientation = LinearLayout.VERTICAL
        chatList.setPadding(dp(14), dp(6), dp(14), dp(10))
        chatScroll.addView(chatList)
        col.addView(chatScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        live = text("", 14f, 0xCCB8E6FF.toInt())
        live.setPadding(dp(18), 0, dp(18), dp(4))
        live.visibility = View.GONE
        col.addView(live)

        val chipScroll = HorizontalScrollView(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        val chips = LinearLayout(this)
        chips.orientation = LinearLayout.HORIZONTAL
        chips.setPadding(dp(14), dp(4), dp(14), dp(4))
        val quick = listOf(
            "What time is it?", "What's the weather?", "Read my texts", "Set a 5 minute timer",
            "Play some music", "What's on my screen?", "Flashlight on", "What's on my calendar?",
            "Read my notifications", "Turn on Do Not Disturb"
        )
        for (q in quick) chips.addView(chip(q) { send(q) })
        chipScroll.addView(chips)
        col.addView(chipScroll)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(12), dp(6), dp(12), dp(12))
        val input = EditText(this)
        input.hint = "Type to Jarvis\u2026"
        input.setHintTextColor(0x66FFFFFF)
        input.setTextColor(Color.WHITE)
        input.textSize = 15f
        input.setPadding(dp(16), dp(12), dp(16), dp(12))
        input.background = rounded(0xFF101924.toInt(), 24, 0x22FFFFFF)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) {
                send(input.text.toString())
                input.setText("")
                true
            } else false
        }
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))

        val sendBtn = text("\u27A4", 20f, Color.BLACK, true)
        sendBtn.gravity = Gravity.CENTER
        sendBtn.background = rounded(accent(), 24)
        sendBtn.setOnClickListener {
            send(input.text.toString())
            input.setText("")
        }
        val sl = LinearLayout.LayoutParams(dp(46), dp(46))
        sl.leftMargin = dp(8)
        row.addView(sendBtn, sl)

        val micBtn = text("\uD83C\uDF99", 20f, Color.WHITE)
        micBtn.gravity = Gravity.CENTER
        micBtn.background = rounded(0xFF16202B.toInt(), 24, 0x33FFFFFF)
        micBtn.setOnClickListener { talk() }
        val ml = LinearLayout.LayoutParams(dp(46), dp(46))
        ml.leftMargin = dp(8)
        row.addView(micBtn, ml)
        col.addView(row)

        loadChat()
        return col
    }

    private fun send(t: String) {
        val msg = t.trim()
        if (msg.isEmpty()) return
        if (prefs.getString("groq_key", "").isNullOrBlank()) {
            showTab(3)
            Toast.makeText(this, "Save your Groq key first.", Toast.LENGTH_LONG).show()
            return
        }
        assistant?.typed(msg)
    }

    private fun bubble(who: String, t: String) {
        val mine = who == "you"
        val b = text(t, 15f, if (mine) Color.BLACK else Color.WHITE)
        b.setPadding(dp(14), dp(10), dp(14), dp(10))
        b.background = if (mine) rounded(accent(), 18) else rounded(0xFF111B26.toInt(), 18, 0x22FFFFFF)
        b.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        val lp = LinearLayout.LayoutParams(-2, -2)
        lp.gravity = if (mine) Gravity.END else Gravity.START
        lp.topMargin = dp(6)
        chatList.addView(b, lp)
        while (chatList.childCount > 80) chatList.removeViewAt(0)
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun showLine(who: String, t: String) {
        if (who == "live") {
            live.text = t + "\u2026"
            live.visibility = View.VISIBLE
            return
        }
        live.visibility = View.GONE
        bubble(who, t)
    }

    private fun loadChat() {
        chatList.removeAllViews()
        try {
            val a = JSONArray(prefs.getString("chat", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                bubble(o.optString("who"), o.optString("text"))
            }
        } catch (e: Exception) {
        }
        if (chatList.childCount == 0) {
            bubble("jarvis", "Good day, sir. Type here or tap the orb to talk. Try one of the buttons below.")
        }
    }

    // ---------- Look ----------

    private fun buildLook(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        col.addView(header("Color presets"))
        val chipScroll = HorizontalScrollView(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        val chips = LinearLayout(this)
        chips.orientation = LinearLayout.HORIZONTAL
        val presets = listOf("Jarvis" to 200, "Arc reactor" to 188, "Ultron" to 355, "Vision" to 45, "Nebula" to 275, "Matrix" to 140, "Ice" to 210, "Magma" to 20)
        for ((name, hue) in presets) {
            val c = chip(name) {
                prefs.edit().putInt("hue2", hue).apply()
                lookChanged()
            }
            c.setTextColor(Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.5f, 1f)))
            chips.addView(c)
        }
        chipScroll.addView(chips)
        col.addView(chipScroll)

        val orbBox = box()
        orbBox.addView(header("The orb"))
        orbBox.addView(slider("Color", 0, 360, prefs.getInt("hue2", 200), { it.toString() + "\u00B0" }, {
            prefs.edit().putInt("hue2", it).apply()
            applyLook(orb, this)
        }, { lookChanged() }))
        orbBox.addView(slider("Size", 30, 120, (prefs.getFloat("size", 1f) * 100).toInt(), { it.toString() + "%" }, {
            prefs.edit().putFloat("size", it / 100f).apply()
            applyLook(orb, this)
        }, { lookChanged() }))
        orbBox.addView(slider("Glow", 20, 160, (prefs.getFloat("glow", 1f) * 100).toInt(), { it.toString() + "%" }, {
            prefs.edit().putFloat("glow", it / 100f).apply()
            applyLook(orb, this)
        }, { lookChanged() }))
        orbBox.addView(slider("Dust", 0, 300, prefs.getInt("dust", 140), { it.toString() + " motes" }, {
            prefs.edit().putInt("dust", it).apply()
        }, { lookChanged() }))
        orbBox.addView(slider("Rings", 0, 6, prefs.getInt("rings", 3), { it.toString() }, {
            prefs.edit().putInt("rings", it).apply()
            applyLook(orb, this)
        }, { lookChanged() }))
        orbBox.addView(slider("Spin speed", 0, 300, (prefs.getFloat("spin", 1f) * 100).toInt(), { it.toString() + "%" }, {
            prefs.edit().putFloat("spin", it / 100f).apply()
            applyLook(orb, this)
        }, { lookChanged() }))
        val posNames = listOf("Top", "Middle", "Bottom")
        val posBtn = button("Pop-up spot: " + posNames[prefs.getInt("pos", 1).coerceIn(0, 2)]) {}
        posBtn.setOnClickListener {
            val n = (prefs.getInt("pos", 1) + 1) % 3
            prefs.edit().putInt("pos", n).apply()
            posBtn.text = "Pop-up spot: " + posNames[n]
        }
        orbBox.addView(posBtn)
        orbBox.addView(toggle("Dim the screen behind the orb", "dim", true) {})
        orbBox.addView(button("Preview the pop-up", true) { popNow() })
        col.addView(orbBox)

        val voiceBox = box()
        voiceBox.addView(header("His voice"))
        voiceBox.addView(slider("Pitch", 50, 150, (prefs.getFloat("pitch", 0.9f) * 100).toInt(), { (it / 100f).toString() }, {
            prefs.edit().putFloat("pitch", it / 100f).apply()
        }))
        voiceBox.addView(slider("Speed", 50, 180, (prefs.getFloat("rate", 1f) * 100).toInt(), { (it / 100f).toString() + "x" }, {
            prefs.edit().putFloat("rate", it / 100f).apply()
        }))
        voiceBox.addView(button("Test his voice") { preview("Good evening, sir. All systems are online.") })
        voiceBox.addView(button("Pick a different voice") { listVoices() })
        val vl = LinearLayout(this)
        vl.orientation = LinearLayout.VERTICAL
        voiceList = vl
        voiceBox.addView(vl)
        voiceBox.addView(note("Tip: in phone Settings, search Text-to-speech and pick Google as the engine, then download the English voices. They sound way more natural."))
        col.addView(voiceBox)

        val earBox = box()
        earBox.addView(header("Listening"))
        earBox.addView(slider("Patience after you stop talking", 800, 4000, prefs.getInt("pause_ms", 1800), { String.format(Locale.US, "%.1f s", it / 1000f) }, {
            prefs.edit().putInt("pause_ms", it).apply()
        }))
        earBox.addView(note("Higher means he waits longer before deciding you're done. Turn it up if he cuts you off."))
        earBox.addView(toggle("Keep listening after he answers", "follow_up", true) {})
        earBox.addView(toggle("Close the orb when you go quiet", "auto_close", true) {})
        earBox.addView(toggle("Speak replies out loud in the app", "speak_chat", true) { on -> assistant?.speakOut = on })
        col.addView(earBox)

        return scrollPage(col)
    }

    private fun popNow() {
        if (!Settings.canDrawOverlays(this)) {
            showTab(3)
            return
        }
        val svc = JarvisService.instance
        if (svc != null) svc.orb.show(false) else JarvisService.start(this, true)
    }

    private fun preview(line: String) {
        val t = previewTts
        if (t == null) {
            previewTts = TextToSpeech(applicationContext) { st ->
                if (st == TextToSpeech.SUCCESS) {
                    previewReady = true
                    runOnUiThread { preview(line) }
                }
            }
            return
        }
        if (!previewReady) return
        try {
            t.language = Locale.US
            val want = prefs.getString("voice", "") ?: ""
            val v = t.voices?.firstOrNull { it.name == want }
            if (v != null) t.voice = v
            t.setPitch(prefs.getFloat("pitch", 0.9f))
            t.setSpeechRate(prefs.getFloat("rate", 1f))
            t.speak(line, TextToSpeech.QUEUE_FLUSH, null, "preview")
        } catch (e: Exception) {
        }
    }

    private fun listVoices() {
        val vl = voiceList ?: return
        val t = previewTts
        if (t == null || !previewReady) {
            previewTts = TextToSpeech(applicationContext) { st ->
                if (st == TextToSpeech.SUCCESS) {
                    previewReady = true
                    runOnUiThread { listVoices() }
                }
            }
            return
        }
        vl.removeAllViews()
        val all = try {
            t.voices?.filter { it.locale.language == "en" && !it.features.contains("notInstalled") }
                ?.sortedByDescending { it.quality }
        } catch (e: Exception) {
            null
        }
        if (all.isNullOrEmpty()) {
            vl.addView(note("No extra voices found. Install Google speech voices first."))
            return
        }
        val current = prefs.getString("voice", "") ?: ""
        for ((n, v) in all.take(40).withIndex()) {
            val region = v.locale.displayCountry
            val label = "Voice " + (n + 1) + " \u00B7 " + region + (if (v.isNetworkConnectionRequired) " \u00B7 online" else "") + (if (v.name == current) "  \u2713" else "")
            val b = button(label) {}
            b.setOnClickListener {
                prefs.edit().putString("voice", v.name).apply()
                preview("Good evening, sir. Shall I take it from here?")
                listVoices()
            }
            vl.addView(b)
        }
        vl.addView(button("Back to the automatic voice") {
            prefs.edit().putString("voice", "").apply()
            listVoices()
        })
    }

    // ---------- Launch ----------

    private fun buildLaunch(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        launchStatus = note("")
        col.addView(launchStatus)

        val main = box()
        main.addView(header("Always ready"))
        main.addView(toggle("Keep Jarvis ready in the background", "service_on", true) { on ->
            if (on) JarvisService.start(this, false) else stopService(Intent(this, JarvisService::class.java))
            refresh()
        })
        main.addView(note("Needed for the bubble, the wake word and the notification button."))
        main.addView(button("Open the orb now", true) { popNow() })
        col.addView(main)

        val bub = box()
        bub.addView(header("Floating bubble"))
        bub.addView(toggle("Show a mini orb on the edge of the screen", "bubble", false) { on ->
            if (on && !Settings.canDrawOverlays(this)) {
                showTab(3)
                return@toggle
            }
            if (on && JarvisService.instance == null) JarvisService.start(this, false)
            JarvisService.instance?.refreshBubble()
        })
        bub.addView(note("Tap it to open Jarvis. Hold it to open settings. Drag it anywhere and it snaps to the side."))
        bub.addView(slider("Bubble size", 44, 110, prefs.getInt("bubble_size", 64), { it.toString() + " dp" }, {
            prefs.edit().putInt("bubble_size", it).apply()
        }, { JarvisService.instance?.refreshBubble() }))
        bub.addView(slider("Bubble see-through", 25, 100, (prefs.getFloat("bubble_alpha", 0.9f) * 100).toInt(), { it.toString() + "%" }, {
            prefs.edit().putFloat("bubble_alpha", it / 100f).apply()
        }, { JarvisService.instance?.refreshBubble() }))
        col.addView(bub)

        val wake = box()
        wake.addView(header("Wake word"))
        val wakeSw = Switch(this)
        wakeSw.text = "Listen for \"Jarvis\""
        wakeSw.setTextColor(Color.WHITE)
        wakeSw.textSize = 15f
        wakeSw.isChecked = WakeBus.running
        wakeSw.setOnCheckedChangeListener { s, on ->
            if (on) {
                if (!ok(Manifest.permission.RECORD_AUDIO)) {
                    s.isChecked = false
                    showTab(3)
                    return@setOnCheckedChangeListener
                }
                if (JarvisService.instance == null) JarvisService.start(this, false)
                try {
                    startForegroundService(Intent(this, WakeService::class.java))
                } catch (e: Exception) {
                    Toast.makeText(this, "Wake word failed: " + e.message, Toast.LENGTH_LONG).show()
                }
            } else {
                stopService(Intent(this, WakeService::class.java))
                WakeBus.running = false
            }
        }
        wake.addView(wakeSw)
        wake.addView(note("Say \"Jarvis\" or \"Jarvis, what's the weather\". Android's built-in hearing isn't made for always-on listening, so it can miss you and uses battery. The side button and bubble are more reliable."))
        col.addView(wake)

        val more = box()
        more.addView(header("More ways to call him"))
        more.addView(text("Ask Jarvis icon", 15f, Color.WHITE, true))
        more.addView(note("There's an Ask Jarvis icon in your app list. One tap and the orb pops up. Put it on your home screen or dock."))
        more.addView(text("Side button", 15f, Color.WHITE, true))
        more.addView(note("Settings \u203A Advanced features \u203A Side button \u203A Double press \u203A Open app \u203A Ask Jarvis. Double press the power button and he's there."))
        more.addView(button("Open phone settings") { open(Intent(Settings.ACTION_SETTINGS)) })
        more.addView(text("Quick Settings tile", 15f, Color.WHITE, true))
        more.addView(note("Swipe down twice, tap the pencil (edit), find the Jarvis tile and drag it in."))
        more.addView(text("Notification", 15f, Color.WHITE, true))
        more.addView(note("Pull down your notifications and tap \"Jarvis is standing by\"."))
        col.addView(more)

        return scrollPage(col)
    }

    // ---------- Setup ----------

    private fun buildSetup(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        val keyBox = box()
        keyBox.addView(header("Brain key"))
        val input = EditText(this)
        input.hint = "Paste your Groq key here"
        input.setHintTextColor(0x66FFFFFF)
        input.setTextColor(Color.WHITE)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        keyBox.addView(input)
        keyBox.addView(button("Save key", true) {
            val k = input.text.toString().trim()
            if (k.isEmpty()) {
                Toast.makeText(this, "Paste the key first.", Toast.LENGTH_SHORT).show()
            } else {
                prefs.edit().putString("groq_key", k).apply()
                input.setText("")
                Toast.makeText(this, "Key saved.", Toast.LENGTH_SHORT).show()
                refresh()
            }
        })
        keyBox.addView(button("Test the brain") {
            val k = prefs.getString("groq_key", "") ?: ""
            if (k.isBlank()) {
                Toast.makeText(this, "Save your key first.", Toast.LENGTH_SHORT).show()
            } else {
                setupStatus.text = "Asking the brain\u2026"
                Thread {
                    val r = Brain.ask(k, JSONArray(), "Say hello and tell me you are online.")
                    runOnUiThread { setupStatus.text = "Brain says: " + r.say }
                }.start()
            }
        })
        col.addView(keyBox)

        val perms = box()
        perms.addView(header("Permissions, top to bottom"))
        perms.addView(button("Allow microphone") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) })
        perms.addView(button("Allow display over other apps") {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
        })
        perms.addView(button("Allow contacts, calls, texts and calendar") {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
                    Manifest.permission.SEND_SMS, Manifest.permission.READ_SMS, Manifest.permission.READ_CALENDAR
                ), 2
            )
        })
        perms.addView(button("Allow notifications") {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3)
        })
        perms.addView(button("Open app info (for restricted settings)") {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
        })
        perms.addView(note("Screen control needs this first: in App info tap the three dots at the top right, then Allow restricted settings."))
        perms.addView(button("Turn on screen control (accessibility)") { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        perms.addView(button("Allow brightness") {
            open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + packageName)))
        })
        perms.addView(button("Allow Do Not Disturb") { open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) })
        col.addView(perms)

        val st = box()
        st.addView(header("Status"))
        setupStatus = text("", 14f, Color.WHITE)
        setupStatus.setLineSpacing(dp(4).toFloat(), 1f)
        st.addView(setupStatus)
        col.addView(st)

        val wipe = box()
        wipe.addView(header("Reset"))
        wipe.addView(button("Clear what Jarvis remembers") {
            prefs.edit().remove("notes").apply()
            Toast.makeText(this, "Memory cleared.", Toast.LENGTH_SHORT).show()
        })
        wipe.addView(button("Clear the chat") {
            prefs.edit().remove("chat").apply()
            loadChat()
        })
        col.addView(wipe)

        return scrollPage(col)
    }

    private fun mark(good: Boolean, name: String): String = (if (good) "\u2713  " else "\u2022  ") + name + (if (good) "" else "  (not yet)")

    private fun refresh() {
        if (!::setupStatus.isInitialized) return
        val hasKey = !(prefs.getString("groq_key", "").isNullOrBlank())
        var dndOk = false
        try {
            dndOk = getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        } catch (e: Exception) {
        }
        val lines = ArrayList<String>()
        lines.add(mark(hasKey, "Brain key"))
        lines.add(mark(ok(Manifest.permission.RECORD_AUDIO), "Microphone"))
        lines.add(mark(Settings.canDrawOverlays(this), "Display over other apps"))
        lines.add(mark(ok(Manifest.permission.READ_CONTACTS) && ok(Manifest.permission.CALL_PHONE), "Contacts and calls"))
        lines.add(mark(ok(Manifest.permission.SEND_SMS) && ok(Manifest.permission.READ_SMS), "Texts"))
        lines.add(mark(ok(Manifest.permission.READ_CALENDAR), "Calendar"))
        lines.add(mark(JarvisAccess.instance != null, "Screen control"))
        lines.add(mark(Settings.System.canWrite(this), "Brightness"))
        lines.add(mark(dndOk, "Do Not Disturb"))
        lines.add(mark(JarvisService.instance != null, "Jarvis ready in the background"))
        lines.add(mark(WakeBus.running, "Wake word"))
        if (!setupStatus.text.startsWith("Brain says") && !setupStatus.text.startsWith("Asking")) {
            setupStatus.text = lines.joinToString("\n")
        }
        if (::launchStatus.isInitialized) {
            launchStatus.text = if (JarvisService.instance != null) "Jarvis is standing by in the background." else "Jarvis is not running in the background yet."
        }
    }
}
