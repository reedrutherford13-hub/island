package com.example.island

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.*

class OrbActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("orb", Context.MODE_PRIVATE)

        val orb = OrbView(this)
        orb.orbScale = prefs.getFloat("size", 1f)
        applyHue(orb, prefs.getInt("hue", 0))

        val sizeBar = SeekBar(this).apply {
            max = 100
            progress = ((orb.orbScale - 0.3f) / 1.2f * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    orb.orbScale = 0.3f + p / 100f * 1.2f
                    prefs.edit().putFloat("size", orb.orbScale).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        val hueBar = SeekBar(this).apply {
            max = 360
            progress = prefs.getInt("hue", 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    applyHue(orb, p)
                    prefs.edit().putInt("hue", p).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        orb.setOnClickListener {
            orb.state = OrbState.values()[(orb.state.ordinal + 1) % 3]
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 72)
            addView(TextView(context).apply { text = "Size"; setTextColor(Color.WHITE) })
            addView(sizeBar)
            addView(TextView(context).apply { text = "Color shift"; setTextColor(Color.WHITE) })
            addView(hueBar)
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(orb, FrameLayout.LayoutParams(-1, -1))
            addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        setContentView(root)
    }

    private fun applyHue(orb: OrbView, shift: Int) {
        orb.colorA = Color.HSVToColor(floatArrayOf((215f + shift) % 360f, 0.85f, 1f))
        orb.colorB = Color.HSVToColor(floatArrayOf((270f + shift) % 360f, 0.7f, 1f))
    }
}
