package com.example.island

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray

// Setup: the brain key, permissions with clear checkmarks, and how he listens
class SetupPage(act: OrbActivity) : Page(act) {
    override val title = "Setup"
    override val code = "05 // system diagnostics"
    private var brainStatus: TextView? = null
    private val checks = ArrayList<Triple<() -> Boolean, ImageView, TextView>>()
    private var summary: TextView? = null

    override fun build(): View {
        checks.clear()
        val col = ui.column()

        // ----- brain key -----
        col.addView(ui.label("BRAIN"))
        val kc = ui.card()
        kc.addView(ui.text("Groq key (free)", 15f, Hud.TEXT, Hud.medium))
        kc.addView(ui.note("Get one free at console.groq.com \u203A API Keys, then paste it here. Brain: gpt-oss-20b, backup llama-3.3-70b."))
        val input = ui.input("Paste your Groq key", true)
        kc.addView(input)
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(ui.button("Save key", true) {
            val k = input.text.toString().trim()
            if (k.isEmpty()) {
                act.toast("Paste the key first.")
            } else {
                Secrets.set(act, Secrets.GROQ, k)
                input.setText("")
                act.toast("Key saved.")
                update()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = ui.dp(10); rightMargin = ui.dp(5) })
        row.addView(ui.button("Test brain") { testBrain() }, LinearLayout.LayoutParams(0, -2, 1f).apply { topMargin = ui.dp(10); leftMargin = ui.dp(5) })
        kc.addView(row)
        val bs = ui.mono("", 10f)
        bs.setPadding(0, ui.dp(10), 0, 0)
        brainStatus = bs
        kc.addView(bs)
        col.addView(kc)

        // ----- permissions -----
        col.addView(ui.label("PERMISSIONS"))
        val pc = ui.card()
        val sm = ui.mono("", 11f)
        summary = sm
        pc.addView(sm)
        val pkg = Uri.parse("package:" + act.packageName)
        perm(pc, "Brain key", "Saved above.", { Secrets.has(act, Secrets.GROQ) }) {}
        perm(pc, "Microphone", "So he can hear you.", { act.ok(Manifest.permission.RECORD_AUDIO) }) {
            act.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        perm(pc, "Display over other apps", "Lets the orb pop up anywhere.", { Settings.canDrawOverlays(act) }) {
            act.open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg))
        }
        perm(pc, "Contacts, calls and texts", "Calls and texts by name.", {
            act.ok(Manifest.permission.READ_CONTACTS) && act.ok(Manifest.permission.CALL_PHONE) &&
                act.ok(Manifest.permission.SEND_SMS) && act.ok(Manifest.permission.READ_SMS)
        }) {
            act.requestPermissions(
                arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS, Manifest.permission.READ_SMS), 2
            )
        }
        perm(pc, "Calendar", "Read today's plans and add events.", {
            act.ok(Manifest.permission.READ_CALENDAR) && act.ok(Manifest.permission.WRITE_CALENDAR)
        }) {
            act.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), 3)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            perm(pc, "Notifications", "Reminders and his status icon.", { act.ok("android.permission.POST_NOTIFICATIONS") }) {
                act.requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 4)
            }
        }
        perm(pc, "Notification access", "New-text announcements and \u201Creply to that\u201D.", {
            (Settings.Secure.getString(act.contentResolver, "enabled_notification_listeners") ?: "").contains(act.packageName)
        }) {
            act.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        perm(pc, "Screen control", "Tapping, scrolling, Wi-Fi, Bluetooth and seeing your screen. If it's greyed out, use Restricted settings below first.", {
            JarvisAccess.instance != null
        }) {
            act.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        perm(pc, "Brightness", "Change screen brightness.", { Settings.System.canWrite(act) }) {
            act.open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkg))
        }
        perm(pc, "Do Not Disturb", "Turn DND on and off.", {
            try {
                act.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
            } catch (e: Exception) {
                false
            }
        }) {
            act.open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
        perm(pc, "Unrestricted battery", "Stops Samsung from putting him to sleep.", {
            (act.getSystemService(PowerManager::class.java)).isIgnoringBatteryOptimizations(act.packageName)
        }) {
            try {
                act.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg))
            } catch (e: Exception) {
                act.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
            }
        }
        perm(pc, "Ready in the background", "Jarvis service running.", { JarvisService.instance != null }) {
            if (Settings.canDrawOverlays(act)) JarvisService.start(act, false)
        }
        pc.addView(ui.button("Restricted settings (App info)") {
            act.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg))
        })
        pc.addView(ui.note("If Screen control won't switch on: in App info tap \u22EE at the top right, then Allow restricted settings."))
        col.addView(pc)

        // ----- hearing -----
        col.addView(ui.label("HEARING"))
        val hc = ui.card()
        hc.addView(ui.sliderRow("Wait after you stop talking", 600, 3000, prefs.getInt("pause_ms", 1300), { String.format("%.1f s", it / 1000f) }, {
            prefs.edit().putInt("pause_ms", it).apply()
        }))
        hc.addView(ui.note("Lower answers faster. Raise it if he cuts you off mid-sentence."))
        hc.addView(ui.text("Basic listener sensitivity", 14f, Hud.TEXT, Hud.medium).apply { setPadding(0, ui.dp(10), 0, 0) })
        hc.addView(ui.segmented(listOf("Strict", "Normal", "Loose"), prefs.getInt("sens", 1)) { prefs.edit().putInt("sens", it).apply() })
        hc.addView(ui.note("Only for the old listener, used until the hearing pack is installed. Loose also accepts close mishearings like \u201CTravis\u201D. The on-device engine has its own slider in Powers \u203A Test my wake word."))
        hc.addView(ui.toggleRow("Keep listening after he answers", "Follow-ups without saying his name again, until you go quiet.", prefs.getBoolean("follow_up", true)) {
            prefs.edit().putBoolean("follow_up", it).apply()
        })
        hc.addView(ui.toggleRow("Close the orb when you go quiet", null, prefs.getBoolean("auto_close", true)) {
            prefs.edit().putBoolean("auto_close", it).apply()
        })
        hc.addView(ui.toggleRow("Say \u201CSir?\u201D when woken", "Off = he starts listening silently.", prefs.getBoolean("greet", false)) {
            prefs.edit().putBoolean("greet", it).apply()
        })
        val onDevice = Ear.onDeviceAvailable(act)
        hc.addView(ui.toggleRow("Interrupt him by saying \u201CJarvis\u201D", if (onDevice) "Uses on-device hearing while he talks." else "Needs on-device speech (Android 12+ with Google's offline English). Tapping the orb always works.", prefs.getBoolean("barge", true)) {
            prefs.edit().putBoolean("barge", it).apply()
        })
        hc.addView(ui.toggleRow("Silent on-device wake listener", "No ding and lighter on battery. Turn off if he misses his name.", prefs.getBoolean("ondevice_wake", true)) {
            prefs.edit().putBoolean("ondevice_wake", it).apply()
        })
        hc.addView(ui.toggleRow("On-device hearing for commands", "Faster but less accurate than Google's online hearing.", prefs.getBoolean("ondevice_cmd", false)) {
            prefs.edit().putBoolean("ondevice_cmd", it).apply()
        })
        hc.addView(ui.toggleRow("Turn music down while he listens", "Back to your volume when the orb closes.", prefs.getBoolean("duck", true)) {
            prefs.edit().putBoolean("duck", it).apply()
        })
        hc.addView(ui.toggleRow("Echo cancellation", "Removes his own voice and the TV's from the wake mic, where the phone supports it.", prefs.getBoolean("mic_aec", true)) {
            prefs.edit().putBoolean("mic_aec", it).apply()
            WakeEngine.reconfigure(act)
        })
        hc.addView(ui.toggleRow("Noise suppression", "Cuts steady background noise like fans.", prefs.getBoolean("mic_ns", true)) {
            prefs.edit().putBoolean("mic_ns", it).apply()
            WakeEngine.reconfigure(act)
        })
        hc.addView(ui.toggleRow("Phone-call microphone", "Uses the mic tuned for calls, with Samsung's stronger noise cleaning. Try it if the TV wakes him.", prefs.getBoolean("mic_call_mode", false)) {
            prefs.edit().putBoolean("mic_call_mode", it).apply()
            WakeEngine.reconfigure(act)
        })
        hc.addView(ui.toggleRow("Auto gain", "Boosts quiet voices. Can also boost the TV, so it starts off.", prefs.getBoolean("mic_agc", false)) {
            prefs.edit().putBoolean("mic_agc", it).apply()
            WakeEngine.reconfigure(act)
        })
        hc.addView(ui.toggleRow("Speak replies in the app", null, prefs.getBoolean("speak_chat", true)) {
            prefs.edit().putBoolean("speak_chat", it).apply()
            act.assistant?.speakOut = it
        })
        col.addView(hc)

        // ----- reset -----
        col.addView(ui.label("MEMORY"))
        val rc = ui.card()
        rc.addView(ui.button("Clear what Jarvis remembers") {
            prefs.edit().remove("notes").apply()
            act.toast("Memory cleared.")
        })
        rc.addView(ui.button("Clear the chat") {
            prefs.edit().remove("chat").apply()
            act.chat.reset()
            act.toast("Chat cleared.")
        })
        col.addView(rc)

        // ----- backup -----
        col.addView(ui.label("BACKUP"))
        val bc = ui.card()
        bc.addView(ui.note("Save your look, voice, hearing settings, routines, playlists and notes to a file, and load them back after a reinstall. Your Groq key is never included."))
        bc.addView(ui.button("Back up settings") { act.backupSettings() })
        bc.addView(ui.button("Restore settings") { act.restoreSettings() })
        col.addView(bc)

        val sv = ui.scroll(col)
        scroll = sv
        update()
        return sv
    }

    private fun perm(parent: LinearLayout, title: String, sub: String, ok: () -> Boolean, fix: () -> Unit) {
        val f = HudButtonFrame(act)
        f.isClickable = true
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10))
        val mark = ImageView(act)
        row.addView(mark, LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)))
        val texts = ui.column()
        texts.setPadding(ui.dp(12), 0, 0, 0)
        texts.addView(ui.text(title, 15f, Hud.TEXT, Hud.medium))
        texts.addView(ui.text(sub, 12f, Hud.DIM))
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val state = ui.mono("", 10f)
        state.gravity = Gravity.END
        row.addView(state)
        f.addView(row, FrameLayout.LayoutParams(-1, -2))
        f.setOnClickListener {
            if (!ok()) fix()
        }
        parent.addView(f)
        val line = View(act)
        line.setBackgroundColor(Hud.alpha(ui.accent, 0x1C))
        parent.addView(line, LinearLayout.LayoutParams(-1, 1))
        checks.add(Triple(ok, mark, state))
    }

    private fun update() {
        var good = 0
        for ((ok, mark, state) in checks) {
            val yes = try {
                ok()
            } catch (e: Exception) {
                false
            }
            if (yes) good++
            mark.setImageDrawable(GlyphDrawable(if (yes) Glyph.CHECK else Glyph.DOT, if (yes) Hud.GOOD else Hud.WARN))
            mark.background = ui.glass(15f, false, false, if (yes) Hud.GOOD else 0)
            mark.setPadding(ui.dp(6), ui.dp(6), ui.dp(6), ui.dp(6))
            state.text = if (yes) "ONLINE" else "TAP TO FIX"
            state.setTextColor(if (yes) Hud.GOOD else Hud.WARN)
        }
        summary?.text = "$good / ${checks.size} systems online"
        summary?.setTextColor(if (good == checks.size) Hud.GOOD else ui.accent)
        act.refresh()
    }

    override fun onShow() = update()
    override fun onResume() = update()

    private fun testBrain() {
        val k = Secrets.groq(act)
        if (k.isBlank()) {
            act.toast("Save your key first.")
            return
        }
        brainStatus?.text = "CONTACTING BRAIN\u2026"
        Thread {
            val r = Brain.ask(k, JSONArray(), "Say hello and tell me you are online, in one sentence.")
            act.runOnUiThread { brainStatus?.text = "BRAIN: " + r.say.uppercase() }
        }.start()
    }
}
