package com.example.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min

enum class IconKind { TORCH, BELL, VIBRATE, WIFI, BLUETOOTH, TIMER, ORB, SLIDERS }

// simple line icons drawn on a 24 by 24 grid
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

class OrbOverlay(private val context: Context, private val pill: () -> View) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private var box: FrameLayout? = null
    private var orb: OrbView? = null
    private var panel: LinearLayout? = null
    private var assistant: Assistant? = null
    private var pillShape: GradientDrawable? = null
    private var params: WindowManager.LayoutParams? = null
    private var anim: ValueAnimator? = null
    private var closing = false
    private var progress = 0f
    private var startW = 0
    private var startH = 0

    private fun toast(msg: String) {
        try {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        } catch (ex: Exception) {
        }
    }

    private fun applyHue(v: OrbView, shift: Int) {
        v.colorA = Color.HSVToColor(floatArrayOf((215f + shift) % 360f, 0.85f, 1f))
        v.colorB = Color.HSVToColor(floatArrayOf((270f + shift) % 360f, 0.7f, 1f))
    }

    private fun label(t: String): TextView {
        val tv = TextView(context)
        tv.text = t
        tv.setTextColor(0x99FFFFFF.toInt())
        tv.textSize = 11f
        tv.letterSpacing = 0.12f
        tv.setPadding(0, dp(14), 0, dp(4))
        return tv
    }

    // slim rounded slider; a rainbow track is used for the color bar
    private fun styledBar(maxValue: Int, current: Int, rainbow: IntArray?): SeekBar {
        val bar = SeekBar(context)
        bar.max = maxValue
        bar.progress = current
        val track = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            rainbow ?: intArrayOf(0x33FFFFFF, 0x33FFFFFF)
        )
        track.cornerRadius = dp(3).toFloat()
        track.setSize(0, dp(6))
        val fillShape = GradientDrawable()
        fillShape.cornerRadius = dp(3).toFloat()
        fillShape.setSize(0, dp(6))
        fillShape.setColor(if (rainbow == null) Color.WHITE else Color.TRANSPARENT)
        val progressPart = ClipDrawable(fillShape, Gravity.START, ClipDrawable.HORIZONTAL)
        val layers = LayerDrawable(arrayOf<Drawable>(track, progressPart))
        layers.setId(0, android.R.id.background)
        layers.setId(1, android.R.id.progress)
        bar.progressDrawable = layers
        val knob = GradientDrawable()
        knob.shape = GradientDrawable.OVAL
        knob.setColor(Color.WHITE)
        knob.setSize(dp(22), dp(22))
        bar.thumb = knob
        return bar
    }

    private fun buildPanel(v: OrbView, prefs: SharedPreferences): LinearLayout {
        val col = LinearLayout(context)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(22), dp(16), dp(22), dp(20))
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xF01E1E28.toInt(), 0xF00C0C12.toInt())
        )
        bg.cornerRadius = dp(28).toFloat()
        bg.setStroke(dp(1), 0x26FFFFFF)
        col.background = bg

        val head = LinearLayout(context)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(context)
        title.text = "Orb settings"
        title.setTextColor(Color.WHITE)
        title.textSize = 16f
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        head.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val done = TextView(context)
        done.text = "Done"
        done.setTextColor(0xFFA99BFF.toInt())
        done.textSize = 14f
        done.setPadding(dp(10), dp(4), 0, dp(4))
        done.setOnClickListener { hidePanel() }
        head.addView(done)
        col.addView(head)

        col.addView(label("SIZE"))
        val sizeStart = ((v.orbScale - 0.3f) / 0.9f * 100f).toInt().coerceIn(0, 100)
        val sizeBar = styledBar(100, sizeStart, null)
        sizeBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                v.orbScale = 0.3f + p / 100f * 0.9f
                prefs.edit().putFloat("size", v.orbScale).apply()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        col.addView(sizeBar)

        col.addView(label("COLOR"))
        val rainbow = IntArray(7) { i ->
            Color.HSVToColor(floatArrayOf((215f + i * 60f) % 360f, 0.85f, 1f))
        }
        val hueBar = styledBar(360, prefs.getInt("hue", 0).coerceIn(0, 360), rainbow)
        hueBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                applyHue(v, p)
                prefs.edit().putInt("hue", p).apply()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        col.addView(hueBar)
        return col
    }

    fun toggle() {
        if (box == null) show(true) else hide()
    }

    fun toggleSettings() {
        if (closing) return
        if (box == null) show(false)
        if (box == null) return
        if (panel == null) showPanel() else hidePanel()
    }

    private fun showPanel() {
        if (panel != null) return
        val v = orb ?: return
        try {
            val prefs = context.getSharedPreferences("orb", Context.MODE_PRIVATE)
            val pn = buildPanel(v, prefs)
            pn.alpha = 0f
            pn.scaleX = 0.92f
            pn.scaleY = 0.92f
            val panelFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            val pl = WindowManager.LayoutParams(
                dp(290), WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                panelFlags, PixelFormat.TRANSLUCENT
            )
            pl.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            pl.y = dp(452)
            wm.addView(pn, pl)
            panel = pn
            pn.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()
        } catch (ex: Exception) {
            toast("Settings failed: " + ex.message)
        }
    }

    private fun hidePanel() {
        val pn = panel ?: return
        panel = null
        pn.animate().alpha(0f).setDuration(160).withEndAction {
            try {
                wm.removeView(pn)
            } catch (ex: Exception) {
            }
        }.start()
    }

    fun show(greet: Boolean = true) {
        if (box != null) return
        try {
            open(greet)
        } catch (ex: Exception) {
            toast("Orb failed: " + ex.javaClass.simpleName + " " + ex.message)
        }
    }

    private fun open(greet: Boolean) {
        val p = pill()
        startW = max(p.width, dp(40))
        startH = max(p.height, dp(20))

        val prefs = context.getSharedPreferences("orb", Context.MODE_PRIVATE)

        if (assistant == null) {
            assistant = Assistant(context) { s -> orb?.state = s }
        }

        val v = OrbView(context)
        v.orbScale = prefs.getFloat("size", 1f).coerceIn(0.3f, 1.2f)
        applyHue(v, prefs.getInt("hue", 0))
        v.alpha = 0f
        v.setOnClickListener {
            assistant?.tap()
        }
        v.setOnLongClickListener {
            hide()
            true
        }

        // pill look that melts away while the orb grows, nothing is left behind it
        val ps = GradientDrawable()
        ps.setColor(0xFA0A0A0E.toInt())
        ps.setStroke(dp(1), 0x33FFFFFF)
        ps.cornerRadius = min(startW, startH) / 2f

        val b = FrameLayout(context)
        b.background = ps
        b.addView(v, FrameLayout.LayoutParams(-1, -1))

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val lp = WindowManager.LayoutParams(
            startW, startH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags, PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = dp(10)

        wm.addView(b, lp)

        box = b
        orb = v
        pillShape = ps
        params = lp
        closing = false
        progress = 0f
        p.alpha = 0f

        anim?.cancel()
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 750L
        a.interpolator = OvershootInterpolator(1.4f)
        a.addUpdateListener { update(it.animatedValue as Float) }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (greet && !closing && box != null) assistant?.wake()
            }
        })
        anim = a
        a.start()
    }

    fun hide() {
        if (box == null || closing) return
        closing = true
        assistant?.stop()
        hidePanel()
        anim?.cancel()
        val a = ValueAnimator.ofFloat(progress, 0f)
        a.duration = 450L
        a.interpolator = AccelerateDecelerateInterpolator()
        a.addUpdateListener { update(it.animatedValue as Float) }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                finish()
            }
        })
        anim = a
        a.start()
    }

    private fun update(e: Float) {
        progress = e
        val lp = params ?: return
        val b = box ?: return
        val target = dp(320)
        lp.width = max(dp(20), (startW + (target - startW) * e).toInt())
        lp.height = max(dp(20), (startH + (target - startH) * e).toInt())
        lp.y = dp(10) + (dp(110) * e).toInt()
        val fade = ((e - 0.35f) / 0.65f).coerceIn(0f, 1f)
        pillShape?.cornerRadius = min(lp.width, lp.height) / 2f
        pillShape?.setAlpha((255 * (1f - fade)).toInt())
        orb?.alpha = fade
        orb?.scaleX = 0.6f + 0.4f * fade
        orb?.scaleY = 0.6f + 0.4f * fade
        try {
            wm.updateViewLayout(b, lp)
        } catch (ex: Exception) {
        }
    }

    private fun finish() {
        try {
            pill().alpha = 1f
        } catch (ex: Exception) {
        }
        panel?.let {
            try {
                wm.removeView(it)
            } catch (ex: Exception) {
            }
        }
        panel = null
        box?.let {
            try {
                wm.removeView(it)
            } catch (ex: Exception) {
            }
        }
        box = null
        orb = null
        pillShape = null
        params = null
        closing = false
        progress = 0f
    }
}
