package com.example.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

class IslandService : Service() {
    companion object { var instance: IslandService? = null }

    private val glass = 0x26FFFFFF
    private val orange = Color.parseColor("#FF9F0A")
    private val red = Color.parseColor("#FF453A")
    private val green = Color.parseColor("#30D158")

    private lateinit var wm: WindowManager
    private lateinit var root: LinearLayout
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var hit: View
    private lateinit var hlp: WindowManager.LayoutParams
    private lateinit var bg: GradientDrawable
    private lateinit var info: TextView
    private lateinit var playBtn: ImageView
    private lateinit var controls: LinearLayout
    private lateinit var timers: LinearLayout
    private lateinit var callRow: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private var anim: ValueAnimator? = null
    private var mode = 0 // 0 pill, 1 peek, 2 full, 3 call
    private var lastKey = -1
    private var downY = 0f
    private var dragged = false
    private var timerEnd = 0L
    private var notifMsg = ""
    private var notifUntil = 0L
    private var callText = ""
    private var callAnswer: PendingIntent? = null
    private var callDecline: PendingIntent? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val b = this@IslandService.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val pct = if (b == null) 0 else
                b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED -> peek("⚡ Charging · $pct%", 3500)
                Intent.ACTION_POWER_DISCONNECTED -> peek("🔋 Unplugged · $pct%", 3500)
                Intent.ACTION_BATTERY_LOW -> peek("🪫 Battery low · $pct%", 4500)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("island", "Island", NotificationManager.IMPORTANCE_MIN))
        startForeground(1, Notification.Builder(this, "island")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Island is running").build())
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        build()
        registerReceiver(power, IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
        })
        h.post(ticker)
    }

    override fun onDestroy() {
        instance = null
        anim?.cancel()
        h.removeCallbacksAndMessages(null)
        try { unregisterReceiver(power) } catch (e: Exception) {}
        try { wm.removeView(root) } catch (e: Exception) {}
        try { wm.removeView(hit) } catch (e: Exception) {}
        super.onDestroy()
    }

    private fun ctl(): MediaController? = try {
        getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, NotifListener::class.java)).firstOrNull()
    } catch (e: SecurityException) { null }

    private fun iconBtn(res: Int, fill: Int, tint: Int, size: Int = 48, f: () -> Unit) = ImageView(this).apply {
        setImageResource(res); setColorFilter(tint)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) }
        setPadding(dp(size / 4), dp(size / 4), dp(size / 4), dp(size / 4))
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)).apply { setMargins(dp(8), 0, dp(8), 0) }
        setOnClickListener { f(); if (mode == 2) poke(6000) }
    }

    private fun chip(t: String, f: () -> Unit) = TextView(this).apply {
        text = t; setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(glass) }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(4), 0, dp(4), 0) }
        setOnClickListener { f(); poke(6000) }
    }

    private fun squish(down: Boolean) {
        if (down) root.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
        else root.animate().scaleX(1f).scaleY(1f).setDuration(350)
            .setInterpolator(OvershootInterpolator(3f)).start()
    }

    private fun build() {
        bg = GradientDrawable().apply {
            setColor(Color.argb(245, 18, 18, 22)); cornerRadius = dp(18).toFloat(); setStroke(dp(1), 0x33FFFFFF)
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(4), dp(16), dp(4))
            background = bg
            setOnClickListener {
                if (dragged) return@setOnClickListener
                when (mode) { 0, 1 -> setMode(2); 2 -> setMode(0) }
            }
            setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { downY = e.rawY; dragged = false; squish(true) }
                    MotionEvent.ACTION_MOVE ->
                        if (mode < 2 && !dragged && e.rawY - downY > dp(14)) { dragged = true; setMode(2) }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> squish(false)
                }
                false
            }
        }
        info = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        playBtn = iconBtn(android.R.drawable.ic_media_play, Color.WHITE, Color.BLACK, 56) {
            val c = ctl()
            if (c?.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
            else c?.transportControls?.play()
        }
        controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; alpha = 0f
            addView(iconBtn(android.R.drawable.ic_media_previous, glass, Color.WHITE) { ctl()?.transportControls?.skipToPrevious() })
            addView(playBtn)
            addView(iconBtn(android.R.drawable.ic_media_next, glass, Color.WHITE) { ctl()?.transportControls?.skipToNext() })
        }
        timers = LinearLayout(this).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; alpha = 0f
            for (m in listOf(1, 5, 10)) addView(chip("${m}m") { timerEnd = System.currentTimeMillis() + m * 60000L })
            addView(chip("Cancel") { timerEnd = 0 }.apply { setTextColor(red) })
        }
        callRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; alpha = 0f
            addView(iconBtn(android.R.drawable.ic_menu_call, red, Color.WHITE, 60) {
                try { callDecline?.send() } catch (e: Exception) {}
                endCall()
            }.apply { rotation = 135f })
            addView(iconBtn(android.R.drawable.ic_menu_call, green, Color.WHITE, 60) {
                try { callAnswer?.send() } catch (e: Exception) {}
                endCall()
            })
        }
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        root.addView(info)
        root.addView(controls, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(10) })
        root.addView(timers, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(12); bottomMargin = dp(6) })
        root.addView(callRow, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(10) })

        // big invisible tap zone behind the pill (easier with a screen protector)
        hit = View(this).apply {
            setOnTouchListener { _, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { downY = e.rawY; dragged = false; squish(true) }
                    MotionEvent.ACTION_MOVE ->
                        if (!dragged && e.rawY - downY > dp(14)) { dragged = true; squish(false); if (mode < 2) setMode(2) }
                    MotionEvent.ACTION_UP -> { squish(false); if (!dragged && mode < 2) setMode(2) }
                    MotionEvent.ACTION_CANCEL -> squish(false)
                }
                true
            }
        }
        hlp = WindowManager.LayoutParams(
            dp(190), dp(56), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 0 }
        wm.addView(hit, hlp)

        lp = WindowManager.LayoutParams(
            dp(126), dp(36), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(10) }
        if (Build.VERSION.SDK_INT >= 31) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = dp(30)
        }
        wm.addView(root, lp)
    }

    private fun spring(t: Float, damping: Float, freq: Float): Float =
        1f - exp(-damping * t) * cos(freq * t)

    private fun animateTo(w: Int, hh: Int) {
        anim?.cancel()
        val w0 = lp.width; val h0 = lp.height
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 600
            addUpdateListener {
                val t = it.animatedValue as Float
                lp.width = max(dp(20), (w0 + (w - w0) * spring(t, 6f, (2.5 * PI).toFloat())).toInt())
                lp.height = max(dp(20), (h0 + (hh - h0) * spring(t, 7f, (2.1 * PI).toFloat())).toInt())
                bg.cornerRadius = min(lp.height / 2f, dp(34).toFloat())
                val f = ((lp.height - dp(36)).toFloat() / dp(164)).coerceIn(0f, 1f)
                bg.setColor(Color.argb((245 - 85 * f).toInt(), 18, 18, 22))
                try { wm.updateViewLayout(root, lp) } catch (e: Exception) {}
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    if (anim === a) {
                        lp.width = w; lp.height = hh
                        try { wm.updateViewLayout(root, lp) } catch (e: Exception) {}
                    }
                }
            })
            start()
        }
    }

    private fun want(v: View) = if (v === callRow) mode == 3 else mode == 2

    private fun pop(g: LinearLayout) {
        for (i in 0 until g.childCount) g.getChildAt(i).apply {
            scaleX = 0.5f; scaleY = 0.5f
            animate().scaleX(1f).scaleY(1f).setStartDelay(140L + i * 55L).setDuration(380)
                .setInterpolator(OvershootInterpolator(2.5f)).start()
        }
    }

    private fun sync(v: LinearLayout) {
        if (want(v)) {
            if (v.visibility != View.VISIBLE) { v.alpha = 0f; v.visibility = View.VISIBLE; pop(v) }
            v.animate().alpha(1f).setStartDelay(150).setDuration(250).start()
        } else if (v.visibility == View.VISIBLE) {
            v.animate().alpha(0f).setStartDelay(0).setDuration(120)
                .withEndAction { if (!want(v)) v.visibility = View.GONE }.start()
        }
    }

    private val auto = Runnable { setMode(0) }
    private fun poke(ms: Long) { h.removeCallbacks(auto); h.postDelayed(auto, ms) }

    private fun setMode(m: Int) {
        mode = m
        h.removeCallbacks(auto)
        hlp.flags = if (m < 2) hlp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else hlp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.updateViewLayout(hit, hlp) } catch (e: Exception) {}
        when (m) {
            0 -> animateTo(dp(126), dp(36))
            1 -> animateTo(dp(290), dp(64))
            2 -> { animateTo(dp(340), dp(200)); poke(6000) }
            else -> animateTo(dp(340), dp(150))
        }
        sync(controls); sync(timers); sync(callRow)
    }

    private fun peek(msg: String, ms: Long) {
        notifMsg = msg; notifUntil = System.currentTimeMillis() + ms
        if (mode == 0 || mode == 1) { setMode(1); poke(ms + 400) } else if (mode == 2) poke(6000)
    }

    fun showNotif(msg: String) = peek(msg, 4000)

    fun showCall(name: String, answer: PendingIntent?, decline: PendingIntent?) {
        callText = "📞 $name\nIncoming call"; callAnswer = answer; callDecline = decline
        setMode(3); poke(45000)
    }

    fun endCall() {
        callText = ""
        if (mode == 3) setMode(0)
    }

    private fun fmt(s: Long) = "%d:%02d".format(s / 60, s % 60)

    private val ticker = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            if (timerEnd != 0L && now >= timerEnd) {
                timerEnd = 0
                getSystemService(Vibrator::class.java)
                    .vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
                peek("Timer done ⏰", 4000)
            }
            val c = ctl()
            val playing = c?.playbackState?.state == PlaybackState.STATE_PLAYING
            playBtn.setImageResource(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
            val t = if (timerEnd != 0L) fmt((timerEnd - now) / 1000) else ""
            val key = when { mode == 3 -> 0; now < notifUntil -> 1; mode == 2 -> 2; else -> 3 }
            val text = when (key) {
                0 -> callText
                1 -> notifMsg
                2 -> (c?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Nothing playing") +
                    if (t.isNotEmpty()) "  ·  $t" else ""
                else -> t
            }
            info.setTextColor(if (key == 3 && t.isNotEmpty()) orange else Color.WHITE)
            if (key != lastKey) {
                lastKey = key
                info.alpha = 0f; info.text = text
                info.animate().alpha(1f).setDuration(200).start()
            } else info.text = text
            h.postDelayed(this, 500)
        }
    }
}
