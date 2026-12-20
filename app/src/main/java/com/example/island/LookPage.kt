package com.example.island

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.util.Locale

// Look: orb customization with a live preview at the top, plus his voice
class LookPage(act: OrbActivity) : Page(act) {
    override val title = "Look"
    override val code = "02 // appearance + voice"
    private var preview: OrbView? = null
    private var voice: Voice? = null
    private var voiceList: LinearLayout? = null
    private var voiceName: android.widget.TextView? = null
    private var fakeLevel = 0f
    private val levelTick = object : Runnable {
        override fun run() {
            val p = preview ?: return
            if (p.state == OrbState.LISTENING) {
                fakeLevel = (0.25f + 0.75f * Math.abs(Math.sin(System.currentTimeMillis() / 180.0)).toFloat() * Math.random().toFloat())
                p.level = fakeLevel
                p.postDelayed(this, 90)
            } else {
                p.level = 0f
            }
        }
    }

    private val presets = listOf(
        "Jarvis" to Pair(200, 0.75f), "Arc" to Pair(188, 0.55f), "Ice" to Pair(210, 0.35f), "Vision" to Pair(45, 0.8f),
        "Ultron" to Pair(355, 0.85f), "Nebula" to Pair(275, 0.7f), "Matrix" to Pair(140, 0.8f), "Magma" to Pair(20, 0.9f), "Ghost" to Pair(200, 0.08f)
    )

    private fun changed(rebuild: Boolean = false) {
        preview?.let { applyLook(it, act) }
        applyLook(act.homeOrb, act)
        if (rebuild) {
            JarvisService.instance?.refreshBubble()
            // rebuild after the touch that triggered it has finished
            act.window.decorView.post { act.retheme() }
        }
    }

    override fun build(): View {
        val col = ui.column()

        // live preview
        val pc = ui.card()
        pc.setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(14))
        val o = OrbView(act)
        applyLook(o, act)
        preview = o
        pc.addView(o, LinearLayout.LayoutParams(-1, ui.dp(270)))
        pc.addView(ui.segmented(listOf("Idle", "Listen", "Think", "Speak"), 0) { i ->
            o.state = OrbState.values()[i]
            o.removeCallbacks(levelTick)
            if (i == 1) o.post(levelTick) else o.level = 0f
        })
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        val form = ui.button("Materialize") { o.popIn() }
        val scatter = ui.button("Scatter") { o.popOut { o.postDelayed({ o.popIn() }, 500) } }
        row.addView(form, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = ui.dp(5); topMargin = ui.dp(10) })
        row.addView(scatter, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = ui.dp(5); topMargin = ui.dp(10) })
        pc.addView(row)
        col.addView(pc)

        // color
        col.addView(ui.label("COLOR"))
        val cc = ui.card()
        val sw = LinearLayout(act)
        sw.orientation = LinearLayout.HORIZONTAL
        val hs = android.widget.HorizontalScrollView(act)
        hs.isHorizontalScrollBarEnabled = false
        val curHue = prefs.getInt("hue2", 200)
        val curSat = prefs.getFloat("sat", 0.75f)
        for ((name, v) in presets) {
            val c = Color.HSVToColor(floatArrayOf(v.first.toFloat(), (0.25f + v.second * 0.6f), 1f))
            val holder = ui.column()
            holder.gravity = Gravity.CENTER_HORIZONTAL
            holder.addView(ui.swatch(c, v.first == curHue && Math.abs(v.second - curSat) < 0.02f) {
                prefs.edit().putInt("hue2", v.first).putFloat("sat", v.second).apply()
                changed(true)
            })
            holder.addView(ui.mono(name, 8f, Hud.DIM))
            sw.addView(holder, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ui.dp(6) })
        }
        hs.addView(sw)
        cc.addView(hs)
        val hue = ui.sliderRow("Hue", 0, 359, curHue, { "$it\u00B0" }, {
            prefs.edit().putInt("hue2", it).apply()
            changed()
        }, { changed(true) })
        (hue.getChildAt(1) as? HudSlider)?.hueTrack = true
        cc.addView(hue)
        cc.addView(ui.sliderRow("Color strength", 0, 100, (curSat * 100).toInt(), { "$it%" }, {
            prefs.edit().putFloat("sat", it / 100f).apply()
            changed()
        }, { changed(true) }))
        col.addView(cc)

        // shape
        col.addView(ui.label("DUST"))
        val dc = ui.card()
        dc.addView(ui.sliderRow("Density", 800, 6000, prefs.getInt("specks", 3500), { String.format(Locale.US, "%,d specks", it) }, {
            prefs.edit().putInt("specks", it).apply()
        }, { changed() }))
        dc.addView(ui.note("More specks look richer. Drop it if the orb ever stutters."))
        dc.addView(ui.sliderRow("Size", 50, 130, (prefs.getFloat("size", 1f) * 100).toInt(), { "$it%" }, {
            prefs.edit().putFloat("size", it / 100f).apply()
            changed()
        }))
        dc.addView(ui.sliderRow("Glow", 0, 160, (prefs.getFloat("glow", 1f) * 100).toInt(), { "$it%" }, {
            prefs.edit().putFloat("glow", it / 100f).apply()
            changed()
        }))
        dc.addView(ui.sliderRow("Spin", 0, 300, (prefs.getFloat("spin", 1f) * 100).toInt(), { "$it%" }, {
            prefs.edit().putFloat("spin", it / 100f).apply()
            changed()
        }))
        dc.addView(ui.button("Preview the pop-up", true) { act.popNow() })
        col.addView(dc)

        // voice
        col.addView(ui.label("VOICE"))
        val vc = ui.card()
        val vn = ui.text("Automatic: best British male voice", 15f, Hud.TEXT, Hud.medium)
        voiceName = vn
        vc.addView(vn)
        vc.addView(ui.note("He picks the best British male voice installed. Google's voices sound the most natural; see the setup checklist to download them."))
        vc.addView(ui.sliderRow("Pitch", 60, 130, (prefs.getFloat("pitch", 0.88f) * 100).toInt(), { String.format(Locale.US, "%.2f", it / 100f) }, {
            prefs.edit().putFloat("pitch", it / 100f).apply()
        }))
        vc.addView(ui.sliderRow("Pace", 60, 150, (prefs.getFloat("rate", 0.98f) * 100).toInt(), { String.format(Locale.US, "%.2fx", it / 100f) }, {
            prefs.edit().putFloat("rate", it / 100f).apply()
        }))
        vc.addView(ui.button("Test his voice", true) { say("Good evening, sir. All systems are online, and the kettle, regrettably, is not.") })
        vc.addView(ui.button("Choose a voice") { listVoices() })
        val vl = ui.column()
        voiceList = vl
        vc.addView(vl)
        col.addView(vc)

        val sv = ui.scroll(col)
        scroll = sv
        updateVoiceName()
        return sv
    }

    private fun engine(then: (Voice) -> Unit) {
        val v = voice ?: Voice(act).also { voice = it }
        v.whenReady { act.runOnUiThread { then(v) } }
    }

    private fun say(line: String) {
        engine { it.speak(line) }
    }

    private fun updateVoiceName() {
        engine { v ->
            val t = v.engine() ?: return@engine
            val want = prefs.getString("voice", "") ?: ""
            val chosen = if (want.isBlank()) null else Voice.installed(t).firstOrNull { it.name == want }
            voiceName?.text = if (chosen != null) Voice.describe(chosen) else {
                val b = Voice.best(t)
                "Automatic: " + (if (b != null) Voice.describe(b) else "phone default")
            }
        }
    }

    private fun listVoices() {
        val vl = voiceList ?: return
        engine { v ->
            vl.removeAllViews()
            val t = v.engine() ?: return@engine
            val all = Voice.forPicker(t)
            if (all.isEmpty()) {
                vl.addView(ui.note("No English voices found. Install Google Speech Services and download the English (UK) voices."))
                return@engine
            }
            val current = prefs.getString("voice", "") ?: ""
            vl.addView(voiceRow("Automatic (recommended)", current.isBlank()) {
                prefs.edit().putString("voice", "").apply()
                say("Very good, sir. I'll choose for myself.")
                listVoices()
                updateVoiceName()
            })
            for (voiceItem in all.take(30)) {
                vl.addView(voiceRow(Voice.describe(voiceItem), voiceItem.name == current) {
                    prefs.edit().putString("voice", voiceItem.name).apply()
                    say("Good evening, sir. Shall I take it from here?")
                    listVoices()
                    updateVoiceName()
                })
            }
        }
    }

    private fun voiceRow(label: String, selected: Boolean, onClick: () -> Unit): View {
        val f = HudButtonFrame(act)
        f.background = ui.glass(14f, false, false, if (selected) ui.accent else 0)
        f.isClickable = true
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
        row.addView(ui.text(label, 14f, Hud.TEXT), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(ui.icon(if (selected) Glyph.CHECK else Glyph.PLAY, 18, if (selected) Hud.GOOD else ui.accent))
        f.addView(row, FrameLayout.LayoutParams(-1, -2))
        f.setOnClickListener { onClick() }
        f.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8) }
        return f
    }

    override fun onDestroy() {
        voice?.shutdown()
        voice = null
    }
}
