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
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.min

enum class IconKind { TORCH, BELL, VIBRATE, WIFI, BLUETOOTH, TIMER, ORB, SLIDERS }

// simple line icons drawn on a 24 by 24 grid (still used by the old island screen)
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
                canvas.drawLine(2f, 10.5f, 2f, 13.5f, p)
                canvas.drawLine(22f, 10.5f, 22f, 13.5f, p)
            }
            IconKind.WIFI -> {
                val cx = 12f
                val cy = 19.5f
                for (r in floatArrayOf(14f, 9.5f, 5f)) {
                    canvas.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 225f, 90f, false, p)
                }
                canvas.drawPoint(cx, cy, p)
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
                canvas.drawLine(3f, 6f, 5.8f, 6f, p)
                canvas.drawLine(10.2f, 6f, 21f, 6f, p)
                canvas.drawCircle(8f, 6f, 2.2f, p)
                canvas.drawLine(3f, 12f, 13.8f, 12f, p)
                canvas.drawLine(18.2f, 12f, 21f, 12f, p)
                canvas.drawCircle(16f, 12f, 2.2f, p)
                canvas.drawLine(3f, 18f, 7.8f, 18f, p)
                canvas.drawLine(12.2f, 18f, 21f, 18f, p)
                canvas.drawCircle(10f, 18f, 2.2f, p)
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
    v.orbScale = p.getFloat("size", 1f).coerceIn(0.3f, 1.2f)
    v.hue = p.getInt("hue2", 200).toFloat()
    v.glow = p.getFloat("glow", 1f)
    v.spin = p.getFloat("spin", 1f)
    v.ringCount = p.getInt("rings", 3)
    v.dust = p.getInt("dust", 140)
}

// the floating Jarvis orb that pops up over any app
class OrbOverlay(private val context: Context, private val pill: (() -> View)? = null) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private var box: LinearLayout? = null
    private var dim: View? = null
    private var orb: OrbView? = null
    private var caption: TextView? = null
    private var assistant: Assistant? = null
    private var closing = false
    private val clearCaption = Runnable { caption?.text = "" }

    var onOpenChange: ((Boolean) -> Unit)? = null

    val isOpen: Boolean
        get() = box != null

    private fun toast(msg: String) {
        try {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        } catch (ex: Exception) {
        }
    }

    fun toggle() {
        if (box == null) show(true) else hide()
    }

    // opens the look tab of the Jarvis app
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
        if (box != null) return
        if (!Settings.canDrawOverlays(context)) {
            toast("Jarvis needs Display over other apps. Open the Jarvis app, Setup tab.")
            return
        }
        try {
            open(greet)
        } catch (ex: Exception) {
            toast("Orb failed: " + ex.javaClass.simpleName + " " + ex.message)
        }
    }

    private fun open(greet: Boolean) {
        val prefs = context.getSharedPreferences("orb", Context.MODE_PRIVATE)
        val a = assistant ?: Assistant(context) { s -> orb?.state = s }
        assistant = a
        a.onLevel = { lv -> orb?.level = lv }
        a.onLine = { who, text -> showCaption(who, text) }

        try {
            pill?.invoke()?.alpha = 0f
        } catch (ex: Exception) {
        }

        // soft dark wash behind the orb, touches pass through it
        if (prefs.getBoolean("dim", true)) {
            val d = View(context)
            d.setBackgroundColor(0xFF000000.toInt())
            d.alpha = 0f
            val dl = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            dl.alpha = 0.55f
            try {
                wm.addView(d, dl)
                dim = d
                d.animate().alpha(0.75f).setDuration(400).start()
            } catch (ex: Exception) {
            }
        }

        val v = OrbView(context)
        applyLook(v, context)
        v.reveal = 0f
        v.setOnClickListener { assistant?.tap() }
        v.setOnLongClickListener {
            hide()
            true
        }

        val cap = TextView(context)
        cap.setTextColor(Color.WHITE)
        cap.textSize = 16f
        cap.gravity = Gravity.CENTER
        cap.setShadowLayer(dp(6).toFloat(), 0f, 0f, 0xFF000000.toInt())
        cap.setPadding(dp(18), dp(4), dp(18), dp(4))
        cap.maxLines = 4
        val cb = GradientDrawable()
        cb.cornerRadius = dp(16).toFloat()
        cb.setColor(0x66000000)
        cap.background = cb
        cap.visibility = View.INVISIBLE

        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.addView(v, LinearLayout.LayoutParams(dp(330), dp(330)))
        val capLp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        capLp.topMargin = -dp(20)
        col.addView(cap, capLp)

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        val lp = WindowManager.LayoutParams(
            dp(340), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags, PixelFormat.TRANSLUCENT
        )
        when (prefs.getInt("pos", 1)) {
            0 -> {
                lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                lp.y = dp(40)
            }
            2 -> {
                lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                lp.y = dp(60)
            }
            else -> lp.gravity = Gravity.CENTER
        }

        wm.addView(col, lp)
        box = col
        orb = v
        caption = cap
        closing = false
        onOpenChange?.invoke(true)
        try {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        } catch (ex: Exception) {
        }
        v.popIn()
        v.postDelayed({
            if (greet && !closing && box != null) assistant?.wake()
        }, 650L)
    }

    private fun showCaption(who: String, text: String) {
        val c = caption ?: return
        c.removeCallbacks(clearCaption)
        if (text.isBlank()) return
        c.visibility = View.VISIBLE
        when (who) {
            "you" -> {
                c.setTextColor(0xFFB8E6FF.toInt())
                c.text = "\u201C" + text + "\u201D"
            }
            "live" -> {
                c.setTextColor(0xCCB8E6FF.toInt())
                c.text = text + "\u2026"
            }
            else -> {
                c.setTextColor(Color.WHITE)
                c.text = text
                c.postDelayed(clearCaption, 9000L)
            }
        }
    }

    fun hide() {
        if (box == null || closing) return
        closing = true
        assistant?.stop()
        caption?.animate()?.alpha(0f)?.setDuration(200)?.start()
        dim?.animate()?.alpha(0f)?.setDuration(400)?.start()
        val v = orb
        if (v == null) finish() else v.popOut { finish() }
    }

    private fun finish() {
        try {
            pill?.invoke()?.alpha = 1f
        } catch (ex: Exception) {
        }
        box?.let {
            try {
                wm.removeView(it)
            } catch (ex: Exception) {
            }
        }
        dim?.let {
            try {
                wm.removeView(it)
            } catch (ex: Exception) {
            }
        }
        box = null
        dim = null
        orb = null
        caption = null
        closing = false
        onOpenChange?.invoke(false)
    }
}
