package com.example.island

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var s1: TextView
    private lateinit var s2: TextView
    private val grayText = Color.parseColor("#8E8E93")
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: String, r: Int) =
        GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = dp(r).toFloat() }

    private fun row(parent: LinearLayout, title: String, sub: String, onClick: () -> Unit): TextView {
        val status = TextView(this).apply { textSize = 14f; typeface = medium }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = title; setTextColor(Color.WHITE); textSize = 16f; typeface = medium
            })
            addView(TextView(this@MainActivity).apply {
                text = sub; setTextColor(grayText); textSize = 13f
            })
        }
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = rounded("#1C1C1E", 20)
            addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(status)
            setOnClickListener { onClick() }
        }
        parent.addView(r, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })
        return status
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(22), dp(72), dp(22), dp(32))
        }
        col.addView(TextView(this).apply {
            text = "Island"; setTextColor(Color.WHITE); textSize = 34f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = "A Dynamic Island for your Samsung"; setTextColor(grayText); textSize = 15f
            setPadding(0, dp(4), 0, dp(28))
        })
        s1 = row(col, "Display over other apps", "Lets the island float on top") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        s2 = row(col, "Notification access", "Music controls and notification pop-ups") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        col.addView(TextView(this).apply {
            text = "Start island"; setTextColor(Color.BLACK); textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = rounded("#FFFFFF", 30)
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                if (Settings.canDrawOverlays(this@MainActivity))
                    startForegroundService(Intent(this@MainActivity, IslandService::class.java))
                else Toast.makeText(this@MainActivity, "Allow display over other apps first", Toast.LENGTH_LONG).show()
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(60)).apply { topMargin = dp(20) })
        col.addView(TextView(this).apply {
            text = "Stop island"; setTextColor(grayText); textSize = 15f; gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(18))
            setOnClickListener { stopService(Intent(this@MainActivity, IslandService::class.java)) }
        })
        setContentView(col)
    }

    override fun onResume() {
        super.onResume()
        setStatus(s1, Settings.canDrawOverlays(this))
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        setStatus(s2, enabled)
    }

    private fun setStatus(t: TextView, on: Boolean) {
        t.text = if (on) "On ✓" else "Allow"
        t.setTextColor(Color.parseColor(if (on) "#30D158" else "#0A84FF"))
    }
}
