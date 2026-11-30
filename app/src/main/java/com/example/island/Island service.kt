package com.example.island

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView

class IslandService : Service() {
    companion object { var instance: IslandService? = null }

    private lateinit var wm: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var info: TextView
    private lateinit var controls: LinearLayout
    private lateinit var timers: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private var expanded = false
    private var timerEnd = 0L
    private var notifMsg = ""
    private var notifUntil = 0L

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onCreate() {
        super.onCreate()
        instance = this
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("island", "Island", NotificationManager.IMPORTANCE_MIN))
        startForeground(1, Notification.Builder(this, "island")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Island is running").build())
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        build()
        h.post(ticker)
    }

    override fun onDestroy() {
        instance = null
        h.removeCallbacksAndMessages(null)
        try { wm.removeView(root) } catch (e: Exception) {}
        super.onDestroy()
    }

    private fun ctl(): MediaController? = try {
        getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, NotifListener::class.java)).firstOrNull()
    } catch (e: SecurityException) { null }

    private fun btn(t: String, f: () -> Unit) = TextView(this).apply {
        text = t; setTextColor(Color.WHITE); textSize = 22f; gravity = Gravity.CENTER
        setPadding(dp(16), dp(6), dp(16), dp(6))
        setOnClickListener { f(); poke() }
    }

    private fun build() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(4), dp(16), dp(4))
            background = GradientDrawable().apply { setColor(Color.BLACK); cornerRadius = dp(32).toFloat() }
            setOnClickListener { if (expanded) collapse() else expand() }
        }
        info = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER; visibility = View.GONE
            addView(btn("⏮") { ctl()?.transportControls?.skipToPrevious() })
            addView(btn("⏯") {
                val c = ctl()
                if (c?.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
                else c?.transportControls?.play()
            })
            addView(btn("⏭") { ctl()?.transportControls?.skipToNext() })
        }
        timers = LinearLayout(this).apply {
            gravity = Gravity.CENTER; visibility = View.GONE
            for (m in listOf(1, 5, 10)) addView(btn("⏱${m}m") { timerEnd = System.currentTimeMillis() + m * 60000L }.apply { textSize = 15f })
            addView(btn("✕") { timerEnd = 0 }.apply { textSize = 15f })
        }
        root.addView(info); root.addView(controls); root.addView(timers)

        lp = WindowManager.LayoutParams(
            dp(126), dp(36), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(10) }
        wm.addView(root, lp)
    }

    private fun animateTo(w: Int, hh: Int) {
        val w0 = lp.width; val h0 = lp.height
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 350; interpolator = OvershootInterpolator(1.2f)
            addUpdateListener {
                val f = it.animatedValue as Float
                lp.width = (w0 + (w - w0) * f).toInt()
                lp.height = (h0 + (hh - h0) * f).toInt()
                try { wm.updateViewLayout(root, lp) } catch (e: Exception) {}
            }
            start()
        }
    }

    private val auto = Runnable { collapse() }
    private fun poke() { h.removeCallbacks(auto); h.postDelayed(auto, 6000) }

    private fun expand() {
        expanded = true
        animateTo(dp(340), dp(170))
        h.postDelayed({ if (expanded) { controls.visibility = View.VISIBLE; timers.visibility = View.VISIBLE } }, 150)
        poke()
    }

    private fun collapse() {
        expanded = false
        h.removeCallbacks(auto)
        controls.visibility = View.GONE; timers.visibility = View.GONE
        animateTo(dp(126), dp(36))
    }

    fun showNotif(msg: String) {
        notifMsg = msg; notifUntil = System.currentTimeMillis() + 4000
        if (!expanded) expand() else poke()
    }

    private fun fmt(s: Long) = "%d:%02d".format(s / 60, s % 60)

    private val ticker = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (timerEnd != 0L && now >= timerEnd) {
                timerEnd = 0
                getSystemService(Vibrator::class.java)
                    .vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
                showNotif("Timer done ⏰")
            }
            val t = if (timerEnd != 0L) "⏱ " + fmt((timerEnd - now) / 1000) else ""
            info.text = when {
                now < notifUntil -> notifMsg
                expanded -> {
                    val title = ctl()?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
                    (if (title != null) "🎵 $title" else "Nothing playing") + if (t.isNotEmpty()) "  $t" else ""
                }
                else -> t
            }
            h.postDelayed(this, 500)
        }
    }
}
