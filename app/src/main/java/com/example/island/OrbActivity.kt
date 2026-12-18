package com.example.island

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray

class OrbActivity : Activity() {
    private lateinit var status: TextView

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
        help.text = "1. Paste your Groq key and tap Save key.\n2. Tap Allow microphone.\n3. Tap Test brain.\nThen long press the pill and say something."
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
        panel.addView(test)
        panel.addView(status)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.BLACK)
        root.addView(orb, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(panel, LinearLayout.LayoutParams(-1, -2))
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
        val keyLine = if (hasKey) "Key saved \u2713" else "Key missing"
        val micLine = if (hasMic) "Microphone allowed \u2713" else "Microphone not allowed yet"
        status.text = keyLine + "\n" + micLine
    }
}
