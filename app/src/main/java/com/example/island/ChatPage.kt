package com.example.island

import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray

// Chat: glass bubbles, type or talk
class ChatPage(act: OrbActivity) : Page(act) {
    override val title = "Chat"
    override val code = "01 // comms channel"
    private var list: LinearLayout? = null
    private var sv: ScrollView? = null
    private var live: TextView? = null
    private var mini: OrbView? = null
    private var stateText: TextView? = null

    override fun build(): View {
        val col = ui.column()

        // little live orb and status
        val head = LinearLayout(act)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(ui.dp(16), 0, ui.dp(16), ui.dp(6))
        val o = OrbView(act)
        applyLook(o, act)
        o.mini = true
        o.dust = 50
        o.interactive = false
        o.setOnClickListener { act.talk() }
        mini = o
        head.addView(o, LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)))
        val st = ui.mono("Standing by", 11f)
        st.setPadding(ui.dp(10), 0, 0, 0)
        stateText = st
        head.addView(st, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(ui.iconButton(Glyph.CLOSE, 34) {
            prefs.edit().remove("chat").apply()
            load()
        })
        col.addView(head)

        val s = ScrollView(act)
        s.isVerticalScrollBarEnabled = false
        s.overScrollMode = View.OVER_SCROLL_NEVER
        val l = ui.column()
        l.setPadding(ui.dp(14), ui.dp(6), ui.dp(14), ui.dp(12))
        s.addView(l)
        list = l
        sv = s
        col.addView(s, LinearLayout.LayoutParams(-1, 0, 1f))

        val lv = ui.mono("", 11f)
        lv.setPadding(ui.dp(20), ui.dp(2), ui.dp(20), ui.dp(4))
        lv.visibility = View.GONE
        live = lv
        col.addView(lv)

        val chips = ui.chipRow(
            listOf(
                "Good morning", "What's the weather?", "Read my texts", "Set a 5 minute timer", "Play my playlist",
                "What's on my screen?", "Tennessee score", "Top headlines", "What's on my calendar?", "Flashlight on"
            )
        ) { send(it) }
        chips.setPadding(ui.dp(12), 0, ui.dp(12), 0)
        col.addView(chips)

        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(14))
        val input = ui.input("Message Jarvis\u2026")
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.setSingleLine(true)
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) {
                send(input.text.toString())
                input.setText("")
                true
            } else false
        }
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = 0 })
        val sendBtn = ui.iconButton(Glyph.SEND, 48, true) {
            send(input.text.toString())
            input.setText("")
        }
        (sendBtn.layoutParams as LinearLayout.LayoutParams).leftMargin = ui.dp(8)
        row.addView(sendBtn)
        val mic = ui.iconButton(Glyph.MIC, 48) { act.talk() }
        (mic.layoutParams as LinearLayout.LayoutParams).leftMargin = ui.dp(8)
        row.addView(mic)
        col.addView(row)

        load()
        return col
    }

    override fun onShow() {
        sv?.post { sv?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun send(t: String) {
        val msg = t.trim()
        if (msg.isEmpty()) return
        act.assistant?.typed(msg)
    }

    fun setState(s: OrbState) {
        mini?.state = s
        stateText?.text = when (s) {
            OrbState.LISTENING -> "LISTENING"
            OrbState.THINKING -> "THINKING"
            OrbState.SPEAKING -> "SPEAKING"
            OrbState.IDLE -> "STANDING BY"
        }
    }

    fun setLevel(v: Float) {
        mini?.level = v
    }

    fun pulse() {
        mini?.pulse()
    }

    private fun bubble(who: String, t: String) {
        val l = list ?: return
        val mine = who == "you"
        val wrap = FrameLayout(act)
        val b = ui.text(t, 15f, Hud.TEXT)
        b.setLineSpacing(ui.dpf(2f), 1f)
        b.setPadding(ui.dp(16), ui.dp(11), ui.dp(16), ui.dp(12))
        b.background = if (mine) ui.glass(18f, false, false, ui.accent) else ui.glass(18f, false)
        b.maxWidth = (act.resources.displayMetrics.widthPixels * 0.78f).toInt()
        wrap.addView(b, FrameLayout.LayoutParams(-2, -2, if (mine) Gravity.END else Gravity.START))
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.topMargin = ui.dp(8)
        l.addView(wrap, lp)
        if (!mine) {
            val tag = ui.mono("JARVIS", 8f, Hud.alpha(ui.accent, 0x90))
            tag.setPadding(ui.dp(6), ui.dp(2), 0, 0)
            l.addView(tag)
        }
        while (l.childCount > 160) l.removeViewAt(0)
        sv?.post { sv?.fullScroll(View.FOCUS_DOWN) }
    }

    fun showLine(who: String, t: String) {
        val lv = live ?: return
        if (who == "live") {
            lv.text = (t + "\u2026").uppercase()
            lv.visibility = View.VISIBLE
            return
        }
        lv.visibility = View.GONE
        bubble(who, t)
    }

    private fun load() {
        val l = list ?: return
        l.removeAllViews()
        try {
            val a = JSONArray(prefs.getString("chat", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                bubble(o.optString("who"), o.optString("text"))
            }
        } catch (e: Exception) {
        }
        if (l.childCount == 0) bubble("jarvis", "Good day, sir. Type here, tap the microphone, or try one of the suggestions below.")
    }
}
