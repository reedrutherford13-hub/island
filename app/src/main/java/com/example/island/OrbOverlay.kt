package com.example.island

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import kotlin.math.min

enum class IconKind { TORCH, BELL, VIBRATE, WIFI, BLUETOOTH, TIMER, ORB, SLIDERS }

// simple line icons on a 24 by 24 grid (kept for the old island screen)
class IconDrawable(private val kind: IconKind, private var color: Int = Color.WHITE) : Drawable() {
    private var alphaValue = 255
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2f
    }

    fun recolor(c: Int) {
        color = c
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = min(b.width(), b.height()).toFloat()
        if (s <= 0f) return
        canvas.save()
        canvas.translate(b.left + (b.width() - s) / 2f, b.top + (b.height() - s) / 2f)
        canvas.scale(s / 24f, s / 24f)
        p.color = color
        p.alpha = alphaValue * Color.alpha(color) / 255
        when (kind) {
            IconKind.TORCH -> {
                val head = Path()
                head.moveTo(8f, 2.5f)
                head.lineTo(16f, 2.5f)
                head.lineTo(14.5f, 8f)
                head.lineTo(9.5f, 8f)
                head.close()
                canvas.drawPath(head, p)
                canvas.drawRoundRect(RectF(9.5f, 8f, 14.5f, 21.5f), 2f, 2f, p)
                canvas.drawLine(12f, 12f, 12f, 15f, p)
            }
            IconKind.BELL -> {
                val bell = Path()
                bell.moveTo(6f, 17f)
                bell.lineTo(6f, 11f)
                bell.cubicTo(6f, 7.7f, 8.7f, 5f, 12f, 5f)
                bell.cubicTo(15.3f, 5f, 18f, 7.7f, 18f, 11f)
                bell.lineTo(18f, 17f)
                bell.lineTo(20f, 19f)
                bell.lineTo(4f, 19f)
                bell.close()
                canvas.drawPath(bell, p)
                canvas.drawLine(12f, 2.5f, 12f, 5f, p)
                canvas.drawLine(10f, 21.8f, 14f, 21.8f, p)
            }
            IconKind.VIBRATE -> {
                canvas.drawRoundRect(RectF(8f, 4f, 16f, 20f), 2.5f, 2.5f, p)
                canvas.drawLine(4.5f, 9f, 4.5f, 15f, p)
                canvas.drawLine(19.5f, 9f, 19.5f, 15f, p)
            }
            IconKind.WIFI -> {
                for (r in floatArrayOf(14f, 9.5f, 5f)) canvas.drawArc(RectF(12f - r, 19.5f - r, 12f + r, 19.5f + r), 225f, 90f, false, p)
                canvas.drawPoint(12f, 19.5f, p)
            }
            IconKind.BLUETOOTH -> {
                val bt = Path()
                bt.moveTo(6.5f, 7.5f)
                bt.lineTo(17.5f, 16.5f)
                bt.lineTo(12f, 21f)
                bt.lineTo(12f, 3f)
                bt.lineTo(17.5f, 7.5f)
                bt.lineTo(6.5f, 16.5f)
                canvas.drawPath(bt, p)
            }
            IconKind.TIMER -> {
                canvas.drawCircle(12f, 13.5f, 8f, p)
                canvas.drawLine(12f, 13.5f, 12f, 9f, p)
                canvas.drawLine(9.5f, 2.5f, 14.5f, 2.5f, p)
            }
            IconKind.ORB -> {
                canvas.drawCircle(12f, 12f, 8.5f, p)
                canvas.drawCircle(12f, 12f, 3.5f, p)
            }
            IconKind.SLIDERS -> {
                canvas.drawLine(3f, 6f, 21f, 6f, p)
                canvas.drawLine(3f, 12f, 21f, 12f, p)
                canvas.drawLine(3f, 18f, 21f, 18f, p)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        alphaValue = alpha
        invalidateSelf()
    }

    override fun setColorFilter(cf: ColorFilter?) {
        p.colorFilter = cf
        invalidateSelf()
    }

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

// loads every look setting onto an orb
fun applyLook(v: OrbView, context: Context) {
    val p = context.getSharedPreferences("orb", Context.MODE_PRIVATE)
    v.orbScale = p.getFloat("size", 1f).coerceIn(0.4f, 1.3f)
    v.hue = p.getInt("hue2", 200).toFloat()
    v.sat = p.getFloat("sat", 0.75f)
    v.glow = p.getFloat("glow", 1f)
    v.spin = p.getFloat("spin", 1f)
    v.dust = p.getInt("specks", 3500)
}

// the floating Jarvis orb that materializes at the bottom of the screen, like Siri.
// Only the orb is shown: no captions, no cards.
class OrbOverlay(private val context: Context, private val pill: (() -> View)? = null) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private var orb: OrbView? = null
    private var orbLp: WindowManager.LayoutParams? = null
    private var assistant: Assistant? = null
    private var closing = false
    private val touchBack = Runnable { setTouchable(true) }

    var onOpenChange: ((Boolean) -> Unit)? = null

    val isOpen: Boolean
        get() = orb != null

    private fun toast(msg: String) {
        try {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        } catch (ex: Exception) {
        }
    }

    fun toggle() {
        if (orb == null) show(true) else hide()
    }

    // opens the Look page of the Jarvis app
    fun toggleSettings() {
        try {
            val i = Intent(context, OrbActivity::class.java)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            i.putExtra("tab", 1)
            context.startActivity(i)
        } catch (ex: Exception) {
            toast("Couldn't open Jarvis settings.")
        }
    }

    fun show(greet: Boolean = true) {
        Timing.init(context)
        val w = WakeBus.wakeAt
        WakeBus.wakeAt = 0L
        if (w > 0L) Timing.start("wake", w) else if (orb == null) Timing.start("button")
        if (orb != null) {
            // already open: just wake him again
            if (greet && !closing) assistant?.wake()
            return
        }
        if (!Settings.canDrawOverlays(context)) {
            toast("Jarvis needs Display over other apps. Open the Jarvis app, Setup.")
            return
        }
        try {
            open(greet)
        } catch (ex: Exception) {
            toast("Orb failed: " + ex.javaClass.simpleName + " " + ex.message)
        }
    }

    private fun open(greet: Boolean) {
        val v = OrbView(context)
        applyLook(v, context)
        v.reveal = 0f
        v.onFirstFrame = { Timing.mark("orb") }
        val a = assistant ?: Assistant(context) { s -> orb?.state = s }
        assistant = a
        a.onLevel = { lv -> orb?.level = lv }
        a.onWord = { orb?.pulse() }
        a.onLine = null
        a.speakOut = true
        v.setOnClickListener { assistant?.tap() }
        v.setOnLongClickListener {
            hide()
            true
        }

        try {
            pill?.invoke()?.alpha = 0f
        } catch (ex: Exception) {
        }

        val size = dp(340)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        lp.y = dp(6)
        lp.windowAnimations = 0
        wm.addView(v, lp)
        orb = v
        orbLp = lp
        closing = false
        onOpenChange?.invoke(true)
        try {
            v.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        } catch (ex: Exception) {
        }
        v.popIn()
        Duck.down(context)
        // start listening straight away, while the dust is still gathering
        v.post {
            if (greet && !closing && orb != null) assistant?.wake()
        }
    }

    // the wake engine heard "Jarvis" again while the orb is up
    fun wakeWordAgain() {
        if (closing) return
        assistant?.onWakeWord()
    }

    // lets Jarvis's own swipes and taps go through the orb to the app underneath
    fun passThrough(ms: Long) {
        val v = orb ?: return
        setTouchable(false)
        v.removeCallbacks(touchBack)
        v.postDelayed(touchBack, ms)
    }

    private fun setTouchable(on: Boolean) {
        val v = orb ?: return
        val lp = orbLp ?: return
        val f = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val want = if (on) lp.flags and f.inv() else lp.flags or f
        if (want == lp.flags) return
        lp.flags = want
        try {
            wm.updateViewLayout(v, lp)
        } catch (ex: Exception) {
        }
    }

    fun hide() {
        val v = orb ?: return
        if (closing) return
        closing = true
        assistant?.stop()
        v.popOut { finish() }
    }

    private fun finish() {
        try {
            pill?.invoke()?.alpha = 1f
        } catch (ex: Exception) {
        }
        orb?.let {
            try {
                wm.removeView(it)
            } catch (ex: Exception) {
            }
        }
        orb = null
        orbLp = null
        closing = false
        Duck.up(context)
        onOpenChange?.invoke(false)
    }
}
