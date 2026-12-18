package com.example.island

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.abs

// keeps Jarvis ready in the background: the orb, the floating bubble and the notification
class JarvisService : Service() {
    companion object {
        var instance: JarvisService? = null
        const val SHOW = "com.example.island.SHOW_ORB"
        const val REFRESH = "com.example.island.REFRESH"

        fun start(c: Context, show: Boolean) {
            val i = Intent(c, JarvisService::class.java)
            i.action = if (show) SHOW else REFRESH
            try {
                c.startForegroundService(i)
            } catch (e: Exception) {
                try {
                    Toast.makeText(c, "Jarvis couldn't start: " + e.message, Toast.LENGTH_LONG).show()
                } catch (x: Exception) {
                }
            }
        }
    }

    val orb by lazy { OrbOverlay(this) }
    private var bubble: View? = null
    private var bubbleLp: WindowManager.LayoutParams? = null
    private lateinit var wm: WindowManager

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("jarvis", "Jarvis", NotificationManager.IMPORTANCE_MIN))
        val ask = PendingIntent.getActivity(
            this, 1, Intent(this, AskActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val app = PendingIntent.getActivity(
            this, 2, Intent(this, OrbActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = Notification.Builder(this, "jarvis")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis is standing by")
            .setContentText("Tap to talk to Jarvis")
            .setContentIntent(ask)
            .addAction(Notification.Action.Builder(null, "Settings", app).build())
            .setOngoing(true)
            .build()
        startForeground(2, n)
        orb.onOpenChange = { open -> bubble?.visibility = if (open) View.INVISIBLE else View.VISIBLE }
        refreshBubble()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            SHOW -> orb.show(true)
            else -> refreshBubble()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        removeBubble()
        try {
            orb.hide()
        } catch (e: Exception) {
        }
        instance = null
        super.onDestroy()
    }

    fun refreshBubble() {
        val prefs = getSharedPreferences("orb", Context.MODE_PRIVATE)
        removeBubble()
        if (!prefs.getBoolean("bubble", false)) return
        if (!Settings.canDrawOverlays(this)) return
        try {
            addBubble()
        } catch (e: Exception) {
            Toast.makeText(this, "Bubble failed: " + e.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun removeBubble() {
        bubble?.let {
            try {
                wm.removeView(it)
            } catch (e: Exception) {
            }
        }
        bubble = null
    }

    private fun addBubble() {
        val prefs = getSharedPreferences("orb", Context.MODE_PRIVATE)
        val size = dp(prefs.getInt("bubble_size", 64))
        val v = OrbView(this)
        applyLook(v, this)
        v.interactive = false
        v.mini = true
        v.dust = 40
        v.ringCount = 2
        v.orbScale = 1.15f

        val frame = FrameLayout(this)
        frame.addView(v, FrameLayout.LayoutParams(size, size))
        frame.alpha = prefs.getFloat("bubble_alpha", 0.9f)

        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        val sw = resources.displayMetrics.widthPixels
        lp.x = prefs.getInt("bubble_x", sw - size)
        lp.y = prefs.getInt("bubble_y", dp(300))

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var downAt = 0L
        frame.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX
                    downRawY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                    downAt = System.currentTimeMillis()
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downRawX
                    val dy = e.rawY - downRawY
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        try {
                            wm.updateViewLayout(frame, lp)
                        } catch (x: Exception) {
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        if (System.currentTimeMillis() - downAt > 600) {
                            orb.toggleSettings()
                        } else {
                            orb.toggle()
                        }
                    } else {
                        // snap to the nearest side
                        val w = resources.displayMetrics.widthPixels
                        lp.x = if (lp.x + size / 2 < w / 2) 0 else w - size
                        try {
                            wm.updateViewLayout(frame, lp)
                        } catch (x: Exception) {
                        }
                        prefs.edit().putInt("bubble_x", lp.x).putInt("bubble_y", lp.y).apply()
                    }
                }
            }
            true
        }

        wm.addView(frame, lp)
        bubble = frame
        bubbleLp = lp
    }
}
