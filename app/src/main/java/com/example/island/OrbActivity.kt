package com.example.island

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray

class OrbActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var wakeBtn: Button

    private fun button(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setOnClickListener { onClick() }
        return b
    }

    private fun open(i: Intent) {
        try {
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(this, "I couldn't open that screen.", Toast.LENGTH_LONG).show()
        }
    }

    private fun ok(p: String): Boolean = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("orb", Context.MODE_PRIVATE)
        val pad = (20 * resources.displayMetrics.density).toInt()

        val orb = OrbView(this)
        orb.orbScale = prefs.getFloat("size", 1f).coerceIn(0.3f, 1.2f)
        val shift = prefs.getInt("hue", 0)
        orb.colorA = Color.HSVToColor(floatArrayOf((215f + shift) % 360f, 0.85f, 1f))
        orb.colorB = Color.HSVToColor(floatArrayOf((270f + shift) % 360f, 0.7f, 1f))
        orb.setOnClickListener {
            orb.state = OrbState.values()[(orb.state.ordinal + 1) % 3]
        }

        val title = TextView(this)
        title.text = "Jarvis setup"
        title.setTextColor(Color.WHITE)
        title.textSize = 20f

        val help = TextView(this)
        help.text = "Go down the buttons from the top. Tap each one once. The list at the bottom shows what is done. " +
            "Screen control needs one extra step: tap Open app info, tap the three dots at the top right, and tap Allow restricted settings if you see it."
        help.setTextColor(0xCCFFFFFF.toInt())
        help.textSize = 13f
        help.setPadding(0, pad / 2, 0, pad / 2)

        val keyBox = EditText(this)
        keyBox.hint = "Paste your Groq key here"
        keyBox.setHintTextColor(0x88FFFFFF.toInt())
        keyBox.setTextColor(Color.WHITE)
        keyBox.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

        val save = button("Save key") {
            val k = keyBox.text.toString().trim()
            if (k.isEmpty()) {
                status.text = "Paste the key first."
            } else {
                prefs.edit().putString("groq_key", k).apply()
                keyBox.setText("")
                refresh()
            }
        }

        val mic = button("Allow microphone") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }

        val contacts = button("Allow contacts, calls and texts") {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_CONTACTS,
                    Manifest.permission.CALL_PHONE,
                    Manifest.permission.SEND_SMS,
                    Manifest.permission.READ_SMS,
                    Manifest.permission.READ_CALENDAR
                ),
                2
            )
        }

        val appInfo = button("Open app info (for restricted settings)") {
            open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
        }

        val access = button("Open accessibility settings (screen control)") {
            open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        val overlay = button("Allow display over other apps") {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName)))
        }

        val island = button("Start the island") {
            if (!Settings.canDrawOverlays(this)) {
                status.text = "Tap Allow display over other apps first."
            } else {
                try {
                    startForegroundService(Intent(this, IslandService::class.java))
                } catch (e: Exception) {
                    status.text = "Island would not start: " + e.message
                }
                status.postDelayed({ refresh() }, 800)
            }
        }

        val bright = button("Allow brightness") {
            open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + packageName)))
        }

        val dnd = button("Allow Do Not Disturb") {
            open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }

        wakeBtn = button("") {
            if (WakeBus.running) {
                stopService(Intent(this, WakeService::class.java))
                WakeBus.running = false
            } else if (!ok(Manifest.permission.RECORD_AUDIO)) {
                status.text = "Allow the microphone first."
            } else {
                startForegroundService(Intent(this, WakeService::class.java))
            }
            wakeBtn.postDelayed({ refresh() }, 400)
        }

        val test = button("Test brain") {
            val k = prefs.getString("groq_key", "") ?: ""
            if (k.isBlank()) {
                status.text = "Save your key first."
            } else {
                status.text = "Asking the brain..."
                Thread {
                    val r = Brain.ask(k, JSONArray(), "Say hello and tell me you are online.")
                    runOnUiThread { status.text = "Brain says: " + r.say }
                }.start()
            }
        }

        val forget = button("Clear what Jarvis remembers") {
            prefs.edit().remove("notes").apply()
            status.text = "Memory cleared."
        }

        status = TextView(this)
        status.setTextColor(Color.WHITE)
        status.textSize = 14f
        status.setPadding(0, pad / 2, 0, 0)

        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(pad, 0, pad, pad)
        panel.addView(title)
        panel.addView(help)
        panel.addView(keyBox)
        panel.addView(save)
        panel.addView(mic)
        panel.addView(contacts)
        panel.addView(appInfo)
        panel.addView(access)
        panel.addView(overlay)
        panel.addView(island)
        panel.addView(bright)
        panel.addView(dnd)
        panel.addView(wakeBtn)
        panel.addView(test)
        panel.addView(forget)
        panel.addView(status)

        val scroll = ScrollView(this)
        scroll.addView(panel)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.BLACK)
        root.addView(orb, LinearLayout.LayoutParams(-1, 0, 0.7f))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1.3f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun mark(good: Boolean, name: String): String =
        if (good) name + " \u2713" else name + " (not yet)"

    private fun refresh() {
        val prefs = getSharedPreferences("orb", Context.MODE_PRIVATE)
        val hasKey = (prefs.getString("groq_key", "") ?: "").isNotBlank()
        val calls = ok(Manifest.permission.READ_CONTACTS) && ok(Manifest.permission.CALL_PHONE)
        val texts = ok(Manifest.permission.SEND_SMS) && ok(Manifest.permission.READ_SMS)
        var dndOk = false
        try {
            dndOk = getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
        } catch (e: Exception) {
        }
        val lines = ArrayList<String>()
        lines.add(mark(hasKey, "Key saved"))
        lines.add(mark(ok(Manifest.permission.RECORD_AUDIO), "Microphone"))
        lines.add(mark(calls, "Contacts and calls"))
        lines.add(mark(texts, "Texts"))
        lines.add(mark(ok(Manifest.permission.READ_CALENDAR), "Calendar"))
        lines.add(mark(JarvisAccess.instance != null, "Screen control"))
        lines.add(mark(Settings.System.canWrite(this), "Brightness"))
        lines.add(mark(dndOk, "Do Not Disturb"))
        lines.add(mark(IslandService.instance != null, "Island running"))
        lines.add(mark(WakeBus.running, "Wake word"))
        status.text = lines.joinToString("\n")
        wakeBtn.text = if (WakeBus.running) "Wake word: ON (tap to turn off)" else "Wake word: OFF (tap to turn on)"
    }
}
