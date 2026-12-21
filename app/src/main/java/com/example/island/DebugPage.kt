package com.example.island

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Hidden debug screen: long-press the title on the home screen.
// Shows how long each stage of the last 20 requests took. Nothing here leaves the phone unless you copy it.
class DebugPage(act: OrbActivity) : Page(act) {
    override val title = "Timing"
    override val code = "debug // last 20 requests"
    private var list: LinearLayout? = null
    private var engine: android.widget.TextView? = null

    override fun build(): View {
        val col = ui.column()
        val top = ui.card(false)
        val e = ui.text("", 13f, Hud.DIM)
        engine = e
        top.addView(e)
        top.addView(ui.button("Copy all as text") {
            val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("jarvis timing", Timing.asText(act) + "\n" + WakeEngine.status(act)))
            act.toast("Copied. Paste it into your chat with Claude.")
        })
        top.addView(ui.button("Clear") {
            Timing.clear(act)
            draw()
        })
        col.addView(top)
        val l = ui.column()
        list = l
        col.addView(l)
        val sv = ui.scroll(col)
        scroll = sv
        draw()
        return sv
    }

    override fun onShow() = draw()
    override fun onResume() = draw()

    private fun draw() {
        engine?.text = WakeEngine.status(act)
        val l = list ?: return
        l.removeAllViews()
        val all = Timing.all(act)
        if (all.isEmpty()) {
            l.addView(ui.note("No requests yet. Talk to Jarvis, then come back here."))
            return
        }
        val fmt = SimpleDateFormat("MMM d, h:mm:ss a", Locale.US)
        for (r in all) {
            val c = ui.card(false)
            val head = fmt.format(Date(r.optLong("at"))) + "  ·  " + r.optString("source") +
                (if (r.has("route")) "  ·  " + r.optString("route") else "")
            c.addView(ui.text(head, 14f, Hud.TEXT, Hud.medium))
            if (r.has("heard")) c.addView(ui.text("\u201C" + r.optString("heard") + "\u201D", 13f, Hud.DIM))
            if (r.has("engine")) c.addView(ui.text("Hearing: " + r.optString("engine"), 12f, Hud.DIM))
            for ((label, v) in Timing.headline(r)) {
                if (v == null) continue
                c.addView(ui.text("$label  ${v} ms", 15f, Hud.TEXT))
            }
            val m = r.optJSONObject("marks")
            if (m != null) {
                val sb = StringBuilder()
                for ((k, label) in Timing.STAGES) if (m.has(k)) sb.append(label).append(" at ").append(m.getLong(k)).append(" ms\n")
                c.addView(ui.text(sb.toString().trimEnd(), 12f, Hud.DIM))
            }
            l.addView(c)
        }
    }
}
