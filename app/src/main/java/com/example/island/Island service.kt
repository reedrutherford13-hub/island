package com.example.island

import android.animation.*
import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.*
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.*
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.*
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.view.animation.OvershootInterpolator
import android.widget.*
import kotlin.math.*

class IslandService : Service() {
    companion object { var instance: IslandService? = null }
    private val orbOverlay by lazy { OrbOverlay(this) { root } }

    private val orange = Color.parseColor("#FF9F0A")
    private val red = Color.parseColor("#FF453A")
    private val green = Color.parseColor("#30D158")

    private lateinit var wm: WindowManager
    private lateinit var am: AudioManager
    private lateinit var cm: CameraManager
    private lateinit var root: LinearLayout
    private lateinit var lp: WindowManager.LayoutParams
    private lateinit var hit: View
    private lateinit var hlp: WindowManager.LayoutParams
    private lateinit var rim: GradientDrawable
    private lateinit var fill: GradientDrawable
    private lateinit var gloss: GradientDrawable
    private lateinit var info: TextView
    private lateinit var playBtn: ImageView
    private lateinit var controls: LinearLayout
    private lateinit var toggles: LinearLayout
    private lateinit var volRow: LinearLayout
    private lateinit var callRow: LinearLayout
    private lateinit var torchBtn: ImageView
    private lateinit var ringBtn: ImageView
    private lateinit var timerBtn: ImageView
    private lateinit var vol: SeekBar
    private val h = Handler(Looper.getMainLooper())
    private var anim: ValueAnimator? = null
    private var camId: String? = null
    private var torch = false
    private var timerStep = 0
    private var seeking = false
    private var mode = 0 // 0 pill, 1 peek, 2 full, 3 call
    private var lastKey = -1
    private var downY = 0f
    private var dragged = false
    private var timerEnd = 0L
    private var notifMsg = ""
    private var notifUntil = 0L
    private var callText = ""
    private var ringKind = IconKind.BELL
    private var callAnswer: PendingIntent? = null
    private var callDecline: PendingIntent? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    private fun battery(): Int {
        val b = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return 0
        return b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
    }

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val pct = battery()
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED -> peek("⚡ Charging · $pct%", 3500)
                Intent.ACTION_POWER_DISCONNECTED -> peek("🔋 Unplugged · $pct%", 3500)
                Intent.ACTION_BATTERY_LOW -> peek("🪫 Battery low · $pct%", 4500)
            }
        }
    }

    private val torchCb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, on: Boolean) { torch = on }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("island", "Island", NotificationManager.IMPORTANCE_MIN))
        startForeground(1, Notification.Builder(this, "island")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Island is running").build())
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        am = getSystemService(AudioManager::class.java)
        cm = getSystemService(CameraManager::class.java)
        camId = try {
            cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        } catch (e: Exception) { null }
        try { cm.registerTorchCallback(torchCb, h) } catch (e: Exception) {}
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
        try { cm.unregisterTorchCallback(torchCb) } catch (e: Exception) {}
        try { unregisterReceiver(power) } catch (e: Exception) {}
        try { wm.removeView(root) } catch (e: Exception) {}
        try { wm.removeView(hit) } catch (e: Exception) {}
        super.onDestroy()
    }

    private fun ctl(): MediaController? = try {
        getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(this, NotifListener::class.java)).firstOrNull()
    } catch (e: SecurityException) { null }

    // frosted glass disc: gradient rim + soft translucent body
    private fun disc(on: Boolean): LayerDrawable {
        val r = GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0x99FFFFFF.toInt(), 0x14FFFFFF, 0x44FFFFFF)).apply { shape = GradientDrawable.OVAL }
        val f = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            if (on) intArrayOf(0xFFFFFFFF.toInt(), 0xFFD6D6DC.toInt()) else intArrayOf(0x3CFFFFFF, 0x12FFFFFF)
        ).apply { shape = GradientDrawable.OVAL }
        return LayerDrawable(arrayOf(r, f)).apply { setLayerInset(1, dp(1), dp(1), dp(1), dp(1)) }
    }

    // clean rounded tile for the toggle row
    private fun tile(on: Boolean): GradientDrawable {
        val d = GradientDrawable()
        d.cornerRadius = dp(13).toFloat()
        if (on) {
            d.setColor(0xFFF2F2F7.toInt())
        } else {
            d.setColor(0x2EFFFFFF)
            d.setStroke(dp(1), 0x1FFFFFFF)
        }
        return d
    }

    private fun iconBtn(res: Int, tint: Int, size: Int, bgd: Drawable, f: () -> Unit) = ImageView(this).apply {
        setImageResource(res); setColorFilter(tint); background = bgd
        setPadding(dp(size / 4), dp(size / 4), dp(size / 4), dp(size / 4))
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)).apply { setMargins(dp(8), 0, dp(8), 0) }
        setOnClickListener { f(); if (mode == 2) poke(6000) }
    }

    private fun tog(kind: IconKind, f: () -> Unit) = ImageView(this).apply {
        setImageDrawable(IconDrawable(kind))
        tag = false
        scaleType = ImageView.ScaleType.CENTER
        background = tile(false)
        setPadding(dp(9), dp(9), dp(9), dp(9))
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { setMargins(dp(3), 0, dp(3), 0) }
        setOnClickListener { f(); poke(6000) }
    }

    private fun tint(v: ImageView, on: Boolean) {
        if (v.tag != on) {
            v.tag = on
            v.background = tile(on)
            (v.drawable as? IconDrawable)?.recolor(if (on) 0xFF111114.toInt() else Color.WHITE)
        }
    }

    private fun openSettings(i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(i) } catch (e: Exception) {}
        setMode(0)
    }

    private fun squish(down: Boolean) {
        if (down) root.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
        else root.animate().scaleX(1f).scaleY(1f).setDuration(350)
            .setInterpolator(OvershootInterpolator(3f)).start()
    }

    // f = 0 (closed, near-black) .. 1 (open, see-through glass)
    private fun paint(height: Int, f: Float) {
        val r = min(height / 2f, dp(34).toFloat())
        rim.cornerRadius = r
        fill.cornerRadius = max(0f, r - dp(1))
        gloss.cornerRadius = fill.cornerRadius
        val a = (250 - 110 * f).toInt()
        fill.setColors(intArrayOf(Color.argb(a, 46, 46, 54), Color.argb(a, 10, 10, 14)))
        gloss.alpha = (255 * f).toInt()
    }

    private fun build() {
        rim = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xB0FFFFFF.toInt(), 0x10FFFFFF, 0x55FFFFFF))
        fill = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFA2E2E36.toInt(), 0xFA0A0A0E.toInt()))
        gloss = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x30FFFFFF, 0x00FFFFFF))
        val bgL = LayerDrawable(arrayOf(rim, fill, gloss))
        for (i in 1..2) bgL.setLayerInset(i, dp(1), dp(1), dp(1), dp(1))
        paint(dp(36), 0f)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(4), dp(16), dp(4))
            background = bgL
            setOnLongClickListener { orbOverlay.toggle(); true }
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
        playBtn = iconBtn(android.R.drawable.ic_media_play, Color.BLACK, 56, disc(true)) {
            val c = ctl()
            if (c?.playbackState?.state == PlaybackState.STATE_PLAYING) c.transportControls.pause()
            else c?.transportControls?.play()
        }
        controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; alpha = 0f
            addView(iconBtn(android.R.drawable.ic_media_previous, Color.WHITE, 48, disc(false)) { ctl()?.transportControls?.skipToPrevious() })
            addView(playBtn)
            addView(iconBtn(android.R.drawable.ic_media_next, Color.WHITE, 48, disc(false)) { ctl()?.transportControls?.skipToNext() })
        }
        torchBtn = tog(IconKind.TORCH) { camId?.let { try { cm.setTorchMode(it, !torch) } catch (e: Exception) {} } }
        ringBtn = tog(IconKind.BELL) {
            try {
                am.ringerMode = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL)
                    AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
            } catch (e: Exception) {}
        }
        timerBtn = tog(IconKind.TIMER) {
            timerStep = (timerStep + 1) % 4
            timerEnd = if (timerStep == 0) 0L else System.currentTimeMillis() + listOf(0, 1, 5, 10)[timerStep] * 60000L
        }
        toggles = LinearLayout(this).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; alpha = 0f
            addView(torchBtn); addView(ringBtn)
            addView(tog(IconKind.WIFI) {
                openSettings(Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                    else Settings.ACTION_WIFI_SETTINGS))
            })
            addView(tog(IconKind.BLUETOOTH) { openSettings(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) })
            addView(timerBtn)
            addView(tog(IconKind.ORB) { orbOverlay.toggle() })
            addView(tog(IconKind.SLIDERS) { orbOverlay.toggleSettings() })
        }
        vol = SeekBar(this).apply {
            max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            progress = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val tr = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setSize(0, dp(6)); setColor(0x30FFFFFF) }
            val pg = ClipDrawable(GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setSize(0, dp(6)); setColor(Color.WHITE) },
                Gravity.START, ClipDrawable.HORIZONTAL)
            progressDrawable = LayerDrawable(arrayOf(tr, pg)).apply { setId(0, android.R.id.background); setId(1, android.R.id.progress) }
            thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setSize(dp(16), dp(16)); setColor(Color.WHITE) }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                    if (user) am.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0)
                }
                override fun onStartTrackingTouch(s: SeekBar) { seeking = true; h.removeCallbacks(auto) }
                override fun onStopTrackingTouch(s: SeekBar) { seeking = false; poke(6000) }
            })
        }
        volRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; alpha = 0f
            addView(TextView(this@IslandService).apply { text = "🔈"; textSize = 16f })
            addView(vol, LinearLayout.LayoutParams(dp(230), LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        callRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER; visibility = View.GONE; alpha = 0f
            addView(iconBtn(android.R.drawable.ic_menu_call, Color.WHITE, 60,
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(red) }) {
                try { callDecline?.send() } catch (e: Exception) {}
                endCall()
            }.apply { rotation = 135f })
            addView(iconBtn(android.R.drawable.ic_menu_call, Color.WHITE, 60,
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(green) }) {
                try { callAnswer?.send() } catch (e: Exception) {}
                endCall()
            })
        }
        val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
        root.addView(info)
        root.addView(controls, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(8) })
        root.addView(toggles, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(10) })
        root.addView(volRow, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(8); bottomMargin = dp(6) })
        root.addView(callRow, LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(10) })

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
        val fl = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        hlp = WindowManager.LayoutParams(dp(190), dp(56), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, fl, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 0 }
        wm.addView(hit, hlp)

        lp = WindowManager.LayoutParams(dp(126), dp(36), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, fl, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(10) }
        if (Build.VERSION.SDK_INT >= 31) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = dp(50)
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
                paint(lp.height, ((lp.height - dp(36)).toFloat() / dp(210)).coerceIn(0f, 1f))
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
            2 -> { animateTo(dp(356), dp(246)); poke(6000) }
            else -> animateTo(dp(340), dp(150))
        }
        sync(controls); sync(toggles); sync(volRow); sync(callRow)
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
                timerEnd = 0; timerStep = 0
                getSystemService(Vibrator::class.java)
                    .vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
                peek("Timer done ⏰", 4000)
            }
            val c = ctl()
            val playing = c?.playbackState?.state == PlaybackState.STATE_PLAYING
            playBtn.setImageResource(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
            if (!seeking) vol.progress = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            tint(torchBtn, torch)
            tint(timerBtn, timerEnd != 0L)
            val wantRing = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL) IconKind.BELL else IconKind.VIBRATE
            if (wantRing != ringKind) {
                ringKind = wantRing
                ringBtn.setImageDrawable(IconDrawable(wantRing))
            }
            val t = if (timerEnd != 0L) fmt((timerEnd - now) / 1000) else ""
            val key = when { mode == 3 -> 0; now < notifUntil -> 1; mode == 2 -> 2; else -> 3 }
            val text = when (key) {
                0 -> callText
                1 -> notifMsg
                2 -> (c?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "Nothing playing") +
                    "  ·  🔋${battery()}%" + if (t.isNotEmpty()) "  ·  ⏱ $t" else ""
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
