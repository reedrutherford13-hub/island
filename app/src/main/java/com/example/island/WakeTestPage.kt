package com.example.island

import android.Manifest
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// "Test my wake word": download the hearing pack, set sensitivity, and watch every detection live.
class WakeTestPage(act: OrbActivity) : Page(act) {
    override val title = "Wake word"
    override val code = "hearing // test my wake word"

    private val h = Handler(Looper.getMainLooper())
    private var packState: TextView? = null
    private var packButtons: LinearLayout? = null
    private var live: TextView? = null
    private var meter: TextView? = null
    private var hitsList: LinearLayout? = null
    private var showing = false
    private var weStarted = false
    private var count = 0
    private val onHit: (WakeHit) -> Unit = { hit -> h.post { addHit(hit) } }

    override fun build(): View {
        val col = ui.column()

        // ----- the hearing pack -----
        col.addView(ui.label("HEARING PACK"))
        val pc = ui.card()
        pc.addView(ui.text(Packs.HEARING.title, 15f))
        pc.addView(ui.note(Packs.HEARING.what))
        pc.addView(ui.note("Download " + mb(Packs.HEARING.bytes) + ", " + Packs.HEARING.license + ". Free, stays on your phone."))
        val st = ui.text("", 13f, Hud.DIM)
        packState = st
        pc.addView(st)
        val pb = ui.column()
        packButtons = pb
        pc.addView(pb)
        pc.addView(ui.toggleRow("Use mobile data", "Off = downloads only on Wi-Fi.", prefs.getBoolean("packs_mobile", false)) {
            prefs.edit().putBoolean("packs_mobile", it).apply()
        })
        col.addView(pc)

        // ----- sensitivity -----
        col.addView(ui.label("SENSITIVITY"))
        val sc = ui.card()
        sc.addView(ui.sliderRow("How easily he wakes", 0, 100, WakeEngine.sensitivity(act), { v ->
            when {
                v < 25 -> "Strict"
                v < 45 -> "Careful"
                v < 65 -> "Normal"
                v < 85 -> "Eager"
                else -> "Very eager"
            } + "  $v"
        }, { v -> prefs.edit().putInt("kws_sens", v).apply() }, { WakeEngine.reconfigure(act) }))
        sc.addView(ui.note("Higher wakes him from across the room or over the TV, but he may wake by mistake more often. Lower if he wakes when nobody said his name."))
        col.addView(sc)

        // ----- live test -----
        col.addView(ui.label("LIVE TEST"))
        val lc = ui.card()
        val lv = ui.text("", 14f)
        live = lv
        lc.addView(lv)
        val m = ui.mono("", 12f)
        meter = m
        lc.addView(m)
        lc.addView(ui.note("Say \u201CJarvis\u201D or \u201CHey Jarvis\u201D 20 times from where you usually sit, then 20 times with the TV on. Each one he catches shows below. The orb won't open while this page is up."))
        lc.addView(ui.note("The engine doesn't give a confidence score, so each detection shows the threshold it passed instead (lower = more eager)."))
        lc.addView(ui.button("Clear list") {
            count = 0
            hitsList?.removeAllViews()
            drawLive()
        })
        col.addView(lc)
        val hl = ui.column()
        hitsList = hl
        col.addView(hl)

        val sv = ui.scroll(col)
        scroll = sv
        return sv
    }

    override fun onShow() {
        showing = true
        drawPack()
        startTest()
        h.post(tick)
    }

    // back from another app or the lock screen while this page is open
    override fun onResume() {
        if (showing) return
        onShow()
    }

    override fun onDestroy() = stopTest()

    // this page closed, or the app went to the background
    override fun onHide() {
        showing = false
        h.removeCallbacks(tick)
        stopTest()
    }

    private fun startTest() {
        if (!WakeEngine.listeners.contains(onHit)) WakeEngine.listeners.add(onHit)
        if (!WakeEngine.available(act) || !act.ok(Manifest.permission.RECORD_AUDIO)) return
        if (!WakeEngine.running) weStarted = WakeEngine.start(act)
    }

    private fun stopTest() {
        WakeEngine.listeners.remove(onHit)
        // only stop the engine if this page started it; otherwise the wake service owns it
        if (weStarted && !WakeBus.running) WakeEngine.stop()
        weStarted = false
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!showing) return
            drawLive()
            if (Packs.running.contains(Packs.HEARING.id)) drawPack()
            h.postDelayed(this, 150)
        }
    }

    private fun drawLive() {
        val lv = live ?: return
        lv.text = when {
            !WakeEngine.available(act) -> "Download the hearing pack first."
            !act.ok(Manifest.permission.RECORD_AUDIO) -> "Jarvis needs the microphone. Open Setup."
            WakeEngine.lastError.isNotBlank() && !WakeEngine.running -> "Problem: " + WakeEngine.lastError
            WakeEngine.micSilent -> "The microphone is giving silence. Close Jarvis fully and open him again."
            WakeEngine.running -> "Listening. Caught $count so far."
            else -> "Starting\u2026"
        }
        val bars = (WakeEngine.level.coerceIn(0f, 1f) * 24).toInt()
        meter?.text = "MIC  " + "\u2588".repeat(bars) + "\u2591".repeat(24 - bars) + "   " + WakeEngine.effects
    }

    private fun addHit(hit: WakeHit) {
        if (!showing) return
        count++
        val c = ui.card(false)
        val t = SimpleDateFormat("h:mm:ss a", Locale.US).format(Date(hit.wall))
        c.addView(ui.text("#$count  " + (if (hit.keyword.contains("HEY")) "Hey Jarvis" else "Jarvis"), 15f, Hud.GOOD))
        c.addView(ui.mono(t + "   threshold " + String.format(Locale.US, "%.2f", hit.threshold) + "   boost " + String.format(Locale.US, "%.1f", hit.boost), 11f))
        hitsList?.addView(c, 0)
        drawLive()
    }

    private fun drawPack() {
        val st = packState ?: return
        val pb = packButtons ?: return
        val p = Packs.HEARING
        pb.removeAllViews()
        val busy = Packs.running.contains(p.id)
        when {
            busy -> {
                val pr = Packs.progress[p.id]
                st.text = if (pr != null && pr.second > 0) "Downloading\u2026 " + mb(pr.first) + " of " + mb(pr.second) else "Downloading\u2026"
                pb.addView(ui.button("Pause") { Packs.pause(p) })
            }
            Packs.installed(act, p) -> {
                st.text = "Installed, " + mb(Packs.sizeOnDisk(act, p)) + " on your phone. Wake word runs on-device."
                st.setTextColor(Hud.GOOD)
                pb.addView(ui.button("Delete pack") {
                    if (WakeEngine.running) WakeEngine.stop()
                    Packs.delete(act, p)
                    drawPack()
                })
            }
            else -> {
                val part = Packs.partialBytes(act, p)
                st.text = if (part > 0) "Paused at " + mb(part) + ". Until it's installed, Jarvis uses the old listener." else "Not installed. Until it is, Jarvis uses the old listener."
                st.setTextColor(Hud.DIM)
                pb.addView(ui.button(if (part > 0) "Resume download" else "Download", true) { download() })
            }
        }
    }

    private fun download() {
        val mobile = prefs.getBoolean("packs_mobile", false)
        if (!mobile && !Packs.onUnmetered(act)) {
            act.toast("You're not on Wi-Fi. Turn on \u201CUse mobile data\u201D to download anyway.")
            return
        }
        Packs.download(act, Packs.HEARING, mobile, { _, _ -> }, { err ->
            h.post {
                if (err != null) act.toast(err)
                drawPack()
                if (err == null && showing) startTest()
            }
        })
        drawPack()
    }

    private fun mb(b: Long): String = String.format(Locale.US, "%.1f MB", b / 1048576.0)
}
