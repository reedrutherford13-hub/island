package com.example.island

import android.Manifest
import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

// Powers: keep him running, the wake word, the bubble, proactive alerts, playlists, and ways to call him
class PowersPage(act: OrbActivity) : Page(act) {
    override val title = "Powers"
    override val code = "04 // launch systems"
    private var playlistBox: LinearLayout? = null
    private var wakeNote: android.widget.TextView? = null

    override fun build(): View {
        val col = ui.column()

        col.addView(ui.label("ALWAYS READY"))
        val main = ui.card()
        main.addView(ui.toggleRow("Keep Jarvis ready", "Runs quietly in the background for the bubble, the wake word and the side button.", prefs.getBoolean("service_on", true)) { on ->
            prefs.edit().putBoolean("service_on", on).apply()
            if (on) JarvisService.start(act, false) else act.stopService(Intent(act, JarvisService::class.java))
            act.refresh()
        })
        main.addView(ui.toggleRow("Wake word \u201CJarvis\u201D", "Listens only while the screen is on, and pauses when it turns off.", prefs.getBoolean("wake_on", false)) { on ->
            prefs.edit().putBoolean("wake_on", on).apply()
            if (on) {
                if (!act.ok(Manifest.permission.RECORD_AUDIO)) {
                    act.toast("Allow the microphone in Setup first.")
                    return@toggleRow
                }
                if (JarvisService.instance == null && Settings.canDrawOverlays(act)) JarvisService.start(act, false)
                try {
                    act.startForegroundService(Intent(act, WakeService::class.java))
                } catch (e: Exception) {
                    act.toast("Wake word couldn't start: " + e.message)
                }
            } else {
                act.stopService(Intent(act, WakeService::class.java))
                WakeBus.running = false
            }
            act.refresh()
        })
        main.addView(ui.button("Test my wake word") { act.openSection(5, null, true) })
        main.addView(ui.note(if (WakeEngine.available(act)) "Using the on-device wake engine." else "Download the hearing pack in Test my wake word for gap-free hearing. Until then he uses the old listener."))
        main.addView(ui.note("Samsung: so the wake word isn't killed, open Settings \u203A Battery \u203A Background usage limits \u203A Never sleeping apps and add Jarvis. Also App info \u203A Battery \u203A Unrestricted."))
        val wn = ui.note("Say \u201CJarvis\u201D, or the whole thing at once: \u201CJarvis, set a timer for 5 minutes.\u201D The wake word rests while this app is open.")
        wakeNote = wn
        main.addView(wn)
        main.addView(ui.button("Open the orb now", true) { act.popNow() })
        col.addView(main)

        col.addView(ui.label("FLOATING BUBBLE"))
        val bub = ui.card()
        bub.addView(ui.toggleRow("Mini orb on the edge", "Tap to open Jarvis, hold for settings, drag it anywhere.", prefs.getBoolean("bubble", false)) { on ->
            prefs.edit().putBoolean("bubble", on).apply()
            if (on && !Settings.canDrawOverlays(act)) {
                act.toast("Allow Display over other apps in Setup first.")
                return@toggleRow
            }
            if (on && JarvisService.instance == null) JarvisService.start(act, false)
            JarvisService.instance?.refreshBubble()
        })
        bub.addView(ui.sliderRow("Bubble size", 44, 110, prefs.getInt("bubble_size", 64), { "$it dp" }, {
            prefs.edit().putInt("bubble_size", it).apply()
        }, { JarvisService.instance?.refreshBubble() }))
        bub.addView(ui.sliderRow("Bubble see-through", 25, 100, (prefs.getFloat("bubble_alpha", 0.9f) * 100).toInt(), { "$it%" }, {
            prefs.edit().putFloat("bubble_alpha", it / 100f).apply()
        }, { JarvisService.instance?.refreshBubble() }))
        col.addView(bub)

        col.addView(ui.label("PROACTIVE"))
        val pro = ui.card()
        pro.addView(ui.toggleRow("Announce new texts", "\u201CNew message from Sam, shall I read it?\u201D Needs Notification access in Setup.", prefs.getBoolean("pro_texts", true)) { on ->
            prefs.edit().putBoolean("pro_texts", on).apply()
        })
        pro.addView(ui.toggleRow("Low battery warnings", "At 20, 10 and 5 percent. Works while the wake word is on.", prefs.getBoolean("pro_battery", true)) { on ->
            prefs.edit().putBoolean("pro_battery", on).apply()
        })
        pro.addView(ui.note("Say \u201CGood morning\u201D for a briefing: Maryville weather, today's calendar and unread texts. When Do Not Disturb is on he never speaks up on his own."))
        col.addView(pro)

        col.addView(ui.label("SPOTIFY PLAYLISTS"))
        val sp = ui.card()
        sp.addView(ui.note("Save your playlists so \u201Cplay my gym playlist\u201D finds yours. In Spotify open the playlist, tap the three dots, Share, Copy link, then paste it here."))
        val box = ui.column()
        playlistBox = box
        sp.addView(box)
        val name = ui.input("Name you'll say, like \u201Cgym\u201D")
        val link = ui.input("Spotify link (optional)")
        sp.addView(name)
        sp.addView(link)
        sp.addView(ui.button("Save playlist", true) {
            val n = name.text.toString().trim()
            if (n.isEmpty()) {
                act.toast("Give it a name first.")
                return@button
            }
            val all = MorePowers.playlists(act)
            all.removeAll { Routines.norm(it.first) == Routines.norm(n) }
            all.add(Pair(n, link.text.toString().trim()))
            MorePowers.savePlaylists(act, all)
            name.setText("")
            link.setText("")
            drawPlaylists()
        })
        col.addView(sp)
        drawPlaylists()

        col.addView(ui.label("MORE WAYS TO CALL HIM"))
        val more = ui.card()
        more.addView(ui.text("Side button", 15f, Hud.TEXT, Hud.medium))
        more.addView(ui.note("Settings \u203A Advanced features \u203A Side button \u203A Double press \u203A Open app \u203A Ask Jarvis."))
        more.addView(ui.text("Ask Jarvis icon", 15f, Hud.TEXT, Hud.medium))
        more.addView(ui.note("In your app list. Put it on the home screen or dock for one-tap Jarvis."))
        more.addView(ui.text("Quick Settings tile", 15f, Hud.TEXT, Hud.medium))
        more.addView(ui.note("Swipe down twice, tap the pencil, drag the Jarvis tile in."))
        more.addView(ui.text("Notification", 15f, Hud.TEXT, Hud.medium))
        more.addView(ui.note("Pull down and tap \u201CJarvis is standing by\u201D."))
        more.addView(ui.button("Open phone settings") { act.open(Intent(Settings.ACTION_SETTINGS)) })
        col.addView(more)

        val sv = ui.scroll(col)
        scroll = sv
        return sv
    }

    private fun drawPlaylists() {
        val box = playlistBox ?: return
        box.removeAllViews()
        val all = MorePowers.playlists(act)
        if (all.isEmpty()) {
            box.addView(ui.mono("No playlists saved", 10f, Hud.DIM))
            return
        }
        for (p in all) {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(ui.dp(12), ui.dp(8), ui.dp(8), ui.dp(8))
            row.background = ui.glass(14f, false)
            row.addView(ui.icon(Glyph.MUSIC, 20))
            val texts = ui.column()
            texts.setPadding(ui.dp(12), 0, 0, 0)
            texts.addView(ui.text(p.first, 15f, Hud.TEXT, Hud.medium))
            texts.addView(ui.mono(if (p.second.isBlank()) "search spotify" else "linked", 9f, Hud.DIM))
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(ui.iconButton(Glyph.PLAY, 34) { MorePowers(act).run(Step("spotify_playlist", p.first, "")) {} })
            val del = ui.iconButton(Glyph.CLOSE, 34) {
                val list = MorePowers.playlists(act)
                list.removeAll { it.first == p.first }
                MorePowers.savePlaylists(act, list)
                drawPlaylists()
            }
            (del.layoutParams as LinearLayout.LayoutParams).leftMargin = ui.dp(6)
            row.addView(del)
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(8) })
        }
    }
}
