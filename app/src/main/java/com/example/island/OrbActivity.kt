package com.example.island

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray

class OrbActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var wakeBtn: Button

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
        help.text = "1. Paste your Groq key and tap Save key.\n2. Tap Allow microphone.\n3. Tap Allow contacts and calls.\n4. Open the other Island icon and tap Start island.\n5. Tap Wake word, then say Jarvis, or long press the pill."
        help.setTextColor(0xCCFFFFFF.toInt())
        help.textSize = 13f
        help.setPadding(0, pad / 2, 0, pad / 2)

        val keyBox = EditText(this)
        keyBox.hint = "Paste your Groq key here"
        keyBox.setHintTextColor(0x88FFFFFF.toInt())
        keyBox.setTextColor(Color.WHITE)
        keyBox.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

        val save = Button(this)
        save.text = "Save key"
        save.setOnClickListener {
            val k = keyBox.text.toString().trim()
            if (k.isEmpty()) {
                status.text = "Paste the key first."
            } else {
                prefs.edit().putString("groq_key", k).apply()
                keyBox.setText("")
                refresh()
            }
        }

        val mic = Button(this)
        mic.text = "Allow microphone"
        mic.setOnClickListener {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }

        val contacts = Button(this)
        contacts.text = "Allow contacts and calls"
        contacts.setOnClickListener {
            requestPermissions(
                arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE),
                2
            )
        }

        wakeBtn = Button(this)
        wakeBtn.setOnClickListener {
            if (WakeBus.running) {
                stopService(Intent(this, WakeService::class.java))
                WakeBus.running = false
            } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                status.text = "Allow the microphone first."
                return@setOnClickListener
            } else {
                startForegroundService(Intent(this, WakeService::class.java))
            }
            wakeBtn.postDelayed({ refresh() }, 400)
        }

        val test = Button(this)
        test.text = "Test brain"
        test.setOnClickListener {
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

        val forget = Button(this)
        forget.text = "Clear what Jarvis remembers"
        forget.setOnClickListener {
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
        panel.addView(wakeBtn)
        panel.addView(test)
        panel.addView(forget)
        panel.addView(status)

        val scroll = ScrollView(this)
        scroll.addView(panel)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.BLACK)
        root.addView(orb, LinearLayout.LayoutParams(-1, 0, 0.8f))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1.2f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val prefs = getSharedPreferences("orb", Context.MODE_PRIVATE)
        val hasKey = (prefs.getString("groq_key", "") ?: "").isNotBlank()
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val hasContacts = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val hasCalls = checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val keyLine = if (hasKey) "Key saved \u2713" else "Key missing"
        val micLine = if (hasMic) "Microphone allowed \u2713" else "Microphone not allowed yet"
        val conLine = if (hasContacts && hasCalls) "Contacts and calls allowed \u2713" else "Contacts and calls not allowed yet"
        val isleLine = if (IslandService.instance != null) "Island running \u2713" else "Island not running (open the other Island icon, tap Start island)"
        val wakeLine = if (WakeBus.running) "Wake word on \u2713 say Jarvis" else "Wake word off"
        status.text = keyLine + "\n" + micLine + "\n" + conLine + "\n" + isleLine + "\n" + wakeLine
        wakeBtn.text = if (WakeBus.running) "Wake word: ON (tap to turn off)" else "Wake word: OFF (tap to turn on)"
    }
}
