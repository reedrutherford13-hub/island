package com.example.island

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

// ---------- theme ----------
object Hud {
    const val BG = 0xFF02050A.toInt()
    const val TEXT = 0xFFEAF4FF.toInt()
    const val DIM = 0x99CFE3F2.toInt()
    const val FAINT = 0x4DCFE3F2.toInt()
    const val GOOD = 0xFF4BE3A0.toInt()
    const val WARN = 0xFFFFB454.toInt()
    var accent = 0xFF5AC8FF.toInt()

    val heading: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    val mono: Typeface = Typeface.MONOSPACE
    val body: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun accentFrom(c: Context): Int {
        val p = c.getSharedPreferences("orb", Context.MODE_PRIVATE)
        val h = p.getInt("hue2", 200).toFloat()
        val s = p.getFloat("sat", 0.75f)
        return Color.HSVToColor(floatArrayOf(h, (0.25f + s * 0.6f).coerceIn(0f, 1f), 1f))
    }

    fun alpha(c: Int, a: Int): Int = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

    fun darker(c: Int, f: Float): Int = Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())
}

// ---------- frosted glass panel with glowing edge, corner brackets, ticks and scan lines ----------
class GlassDrawable(
    context: Context,
    private val accent: Int,
    radiusDp: Float = 22f,
    private val brackets: Boolean = true,
    private val ticks: Boolean = false,
    private val tint: Int = 0
) : Drawable() {
    private val d = context.resources.displayMetrics.density
    private val radius = radiusDp * d
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val clip = Path()
    private val corner = Path()
    private var pressed = false
    private var alphaValue = 255

    init {
        edge.style = Paint.Style.STROKE
        line.style = Paint.Style.STROKE
        line.strokeCap = Paint.Cap.ROUND
    }

    override fun onBoundsChange(b: Rect) {
        super.onBoundsChange(b)
        rect.set(b.left + d, b.top + d, b.right - d, b.bottom - d)
        val top = if (tint != 0) Hud.alpha(tint, 0x40) else 0x1CFFFFFF
        val bottom = if (tint != 0) Hud.alpha(tint, 0x1A) else 0x08FFFFFF
        fill.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, top, bottom, Shader.TileMode.CLAMP)
        clip.reset()
        clip.addRoundRect(rect, radius, radius, Path.Direction.CW)
        corner.reset()
        val o = 7f * d
        val l = 11f * d
        val r = rect
        corner.moveTo(r.left + o, r.top + o + l)
        corner.lineTo(r.left + o, r.top + o)
        corner.lineTo(r.left + o + l, r.top + o)
        corner.moveTo(r.right - o - l, r.top + o)
        corner.lineTo(r.right - o, r.top + o)
        corner.lineTo(r.right - o, r.top + o + l)
        corner.moveTo(r.right - o, r.bottom - o - l)
        corner.lineTo(r.right - o, r.bottom - o)
        corner.lineTo(r.right - o - l, r.bottom - o)
        corner.moveTo(r.left + o + l, r.bottom - o)
        corner.lineTo(r.left + o, r.bottom - o)
        corner.lineTo(r.left + o, r.bottom - o - l)
    }

    override fun draw(canvas: Canvas) {
        if (rect.width() <= 0f) return
        val a = alphaValue / 255f
        fill.alpha = alphaValue
        canvas.drawRoundRect(rect, radius, radius, fill)
        if (pressed) {
            line.style = Paint.Style.FILL
            line.color = Hud.alpha(accent, (0x26 * a).toInt())
            canvas.drawRoundRect(rect, radius, radius, line)
            line.style = Paint.Style.STROKE
        }
        // thin scan lines
        canvas.save()
        canvas.clipPath(clip)
        line.strokeWidth = d * 0.6f
        line.color = Hud.alpha(Color.WHITE, (0x07 * a).toInt())
        var y = rect.top + 3f * d
        while (y < rect.bottom) {
            canvas.drawLine(rect.left, y, rect.right, y, line)
            y += 3.5f * d
        }
        canvas.restore()
        // top highlight
        line.strokeWidth = d
        line.color = Hud.alpha(Color.WHITE, (0x2A * a).toInt())
        canvas.drawLine(rect.left + radius, rect.top + d * 0.8f, rect.right - radius, rect.top + d * 0.8f, line)
        // soft outer glow and the thin glowing edge
        edge.strokeWidth = d * 3f
        edge.color = Hud.alpha(accent, (0x14 * a).toInt())
        canvas.drawRoundRect(rect, radius, radius, edge)
        edge.strokeWidth = d
        edge.color = Hud.alpha(accent, ((if (pressed) 0xAA else 0x5C) * a).toInt())
        canvas.drawRoundRect(rect, radius, radius, edge)
        if (brackets) {
            line.strokeWidth = d * 1.6f
            line.color = Hud.alpha(accent, (0xD0 * a).toInt())
            canvas.drawPath(corner, line)
        }
        if (ticks) {
            line.strokeWidth = d
            line.color = Hud.alpha(accent, (0x90 * a).toInt())
            var x = rect.right - 22f * d
            for (i in 0 until 6) {
                val h = if (i % 3 == 0) 6f * d else 3.5f * d
                canvas.drawLine(x, rect.top + 9f * d, x, rect.top + 9f * d + h, line)
                x -= 4f * d
            }
        }
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        val p = state.contains(android.R.attr.state_pressed)
        if (p != pressed) {
            pressed = p
            invalidateSelf()
            return true
        }
        return false
    }

    override fun setAlpha(alpha: Int) {
        alphaValue = alpha
        invalidateSelf()
    }

    override fun setColorFilter(cf: ColorFilter?) {}

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

// ---------- deep dark background with soft depth ----------
class HudBackground(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint()
    private var blobs: Array<RadialGradient> = emptyArray()
    private var vignette: RadialGradient? = null
    private var accentUsed = 0

    private fun make(w: Int, h: Int) {
        val a = Hud.accent
        accentUsed = a
        val hsv = FloatArray(3)
        Color.colorToHSV(a, hsv)
        val second = Color.HSVToColor(floatArrayOf((hsv[0] + 40f) % 360f, hsv[1], 0.9f))
        val wf = w.toFloat()
        val hf = h.toFloat()
        blobs = arrayOf(
            RadialGradient(wf * 0.15f, hf * 0.12f, wf * 0.8f, Hud.alpha(a, 0x34), Color.TRANSPARENT, Shader.TileMode.CLAMP),
            RadialGradient(wf * 0.95f, hf * 0.55f, wf * 0.85f, Hud.alpha(second, 0x1E), Color.TRANSPARENT, Shader.TileMode.CLAMP),
            RadialGradient(wf * 0.3f, hf * 1.02f, wf * 0.7f, Hud.alpha(a, 0x1C), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        )
        vignette = RadialGradient(wf / 2f, hf * 0.45f, max(wf, hf) * 0.75f, Color.TRANSPARENT, 0xB0000000.toInt(), Shader.TileMode.CLAMP)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0) make(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (accentUsed != Hud.accent && width > 0) make(width, height)
        canvas.drawColor(Hud.BG)
        for (b in blobs) {
            p.shader = b
            canvas.drawRect(0f, 0f, w, h, p)
        }
        p.shader = null
        grid.color = Hud.alpha(Hud.accent, 0x08)
        grid.strokeWidth = d * 0.6f
        val step = 34f * d
        var x = step
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, grid)
            x += step
        }
        var y = step
        while (y < h) {
            canvas.drawLine(0f, y, w, y, grid)
            y += step
        }
        p.shader = vignette
        canvas.drawRect(0f, 0f, w, h, p)
        p.shader = null
    }
}

// ---------- line icons ----------
enum class Glyph { CHAT, EYE, FLOW, BOLT, GEAR, BACK, SEND, MIC, PLUS, UP, DOWN, CLOSE, PLAY, CHECK, DOT, EDIT, KEY, MUSIC }

class GlyphDrawable(private val kind: Glyph, private var color: Int) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.8f
    }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = min(b.width(), b.height()).toFloat()
        if (s <= 0f) return
        canvas.save()
        canvas.translate(b.left + (b.width() - s) / 2f, b.top + (b.height() - s) / 2f)
        canvas.scale(s / 24f, s / 24f)
        p.color = color
        p.style = Paint.Style.STROKE
        path.reset()
        when (kind) {
            Glyph.CHAT -> {
                canvas.drawRoundRect(RectF(3f, 4f, 21f, 16f), 4f, 4f, p)
                path.moveTo(8f, 16f)
                path.lineTo(7f, 20.5f)
                path.lineTo(12f, 16f)
                canvas.drawPath(path, p)
                canvas.drawLine(7.5f, 10f, 16.5f, 10f, p)
            }
            Glyph.EYE -> {
                path.moveTo(2f, 12f)
                path.quadTo(12f, 2f, 22f, 12f)
                path.quadTo(12f, 22f, 2f, 12f)
                canvas.drawPath(path, p)
                canvas.drawCircle(12f, 12f, 3.2f, p)
            }
            Glyph.FLOW -> {
                canvas.drawCircle(5f, 6f, 2.2f, p)
                canvas.drawCircle(19f, 12f, 2.2f, p)
                canvas.drawCircle(5f, 18f, 2.2f, p)
                path.moveTo(7.2f, 6f)
                path.cubicTo(13f, 6f, 12f, 12f, 16.8f, 12f)
                path.moveTo(7.2f, 18f)
                path.cubicTo(13f, 18f, 12f, 12f, 16.8f, 12f)
                canvas.drawPath(path, p)
            }
            Glyph.BOLT -> {
                path.moveTo(13.5f, 2.5f)
                path.lineTo(5f, 13.5f)
                path.lineTo(11.5f, 13.5f)
                path.lineTo(10.5f, 21.5f)
                path.lineTo(19f, 10.5f)
                path.lineTo(12.5f, 10.5f)
                path.close()
                canvas.drawPath(path, p)
            }
            Glyph.GEAR -> {
                canvas.drawCircle(12f, 12f, 3.2f, p)
                canvas.drawCircle(12f, 12f, 7f, p)
                for (k in 0 until 8) {
                    canvas.save()
                    canvas.rotate(k * 45f, 12f, 12f)
                    canvas.drawLine(12f, 2.5f, 12f, 5f, p)
                    canvas.restore()
                }
            }
            Glyph.BACK -> {
                path.moveTo(15f, 4.5f)
                path.lineTo(7.5f, 12f)
                path.lineTo(15f, 19.5f)
                canvas.drawPath(path, p)
            }
            Glyph.SEND -> {
                path.moveTo(3.5f, 11.5f)
                path.lineTo(20.5f, 3.5f)
                path.lineTo(13.5f, 20.5f)
                path.lineTo(11f, 13f)
                path.close()
                canvas.drawPath(path, p)
                canvas.drawLine(11f, 13f, 20.5f, 3.5f, p)
            }
            Glyph.MIC -> {
                canvas.drawRoundRect(RectF(9f, 3f, 15f, 14f), 3f, 3f, p)
                path.moveTo(5.5f, 11f)
                path.quadTo(5.5f, 18f, 12f, 18f)
                path.quadTo(18.5f, 18f, 18.5f, 11f)
                canvas.drawPath(path, p)
                canvas.drawLine(12f, 18f, 12f, 21.5f, p)
            }
            Glyph.PLUS -> {
                canvas.drawLine(12f, 5f, 12f, 19f, p)
                canvas.drawLine(5f, 12f, 19f, 12f, p)
            }
            Glyph.UP -> {
                path.moveTo(5f, 15f)
                path.lineTo(12f, 8f)
                path.lineTo(19f, 15f)
                canvas.drawPath(path, p)
            }
            Glyph.DOWN -> {
                path.moveTo(5f, 9f)
                path.lineTo(12f, 16f)
                path.lineTo(19f, 9f)
                canvas.drawPath(path, p)
            }
            Glyph.CLOSE -> {
                canvas.drawLine(6f, 6f, 18f, 18f, p)
                canvas.drawLine(18f, 6f, 6f, 18f, p)
            }
            Glyph.PLAY -> {
                path.moveTo(8f, 5f)
                path.lineTo(19f, 12f)
                path.lineTo(8f, 19f)
                path.close()
                canvas.drawPath(path, p)
            }
            Glyph.CHECK -> {
                path.moveTo(5f, 12.5f)
                path.lineTo(10f, 17.5f)
                path.lineTo(19f, 7f)
                canvas.drawPath(path, p)
            }
            Glyph.DOT -> {
                p.style = Paint.Style.FILL
                canvas.drawCircle(12f, 12f, 3f, p)
            }
            Glyph.EDIT -> {
                path.moveTo(4f, 20f)
                path.lineTo(5f, 15.5f)
                path.lineTo(16f, 4.5f)
                path.lineTo(19.5f, 8f)
                path.lineTo(8.5f, 19f)
                path.close()
                canvas.drawPath(path, p)
            }
            Glyph.KEY -> {
                canvas.drawCircle(7.5f, 12f, 4f, p)
                canvas.drawLine(11.5f, 12f, 21f, 12f, p)
                canvas.drawLine(17f, 12f, 17f, 15.5f, p)
                canvas.drawLine(20f, 12f, 20f, 14.5f, p)
            }
            Glyph.MUSIC -> {
                canvas.drawCircle(7f, 17.5f, 2.8f, p)
                canvas.drawCircle(17f, 15.5f, 2.8f, p)
                path.moveTo(9.8f, 17.5f)
                path.lineTo(9.8f, 5.5f)
                path.lineTo(19.8f, 3.5f)
                path.lineTo(19.8f, 15.5f)
                canvas.drawPath(path, p)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        p.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(cf: ColorFilter?) {
        p.colorFilter = cf
        invalidateSelf()
    }

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

// ---------- button that shrinks a touch when pressed ----------
class HudButton(context: Context) : TextView(context) {
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        return super.onTouchEvent(e)
    }
}

// ---------- glowing toggle switch ----------
class HudSwitch(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var pos = 0f
    private var anim: ValueAnimator? = null
    var onChange: ((Boolean) -> Unit)? = null
    var checked = false
        private set

    init {
        isClickable = true
        setOnClickListener { setChecked(!checked, true, true) }
    }

    fun setChecked(v: Boolean, animate: Boolean = false, fromUser: Boolean = false) {
        if (v == checked && !animate) {
            pos = if (v) 1f else 0f
            invalidate()
            return
        }
        checked = v
        anim?.cancel()
        if (animate) {
            val a = ValueAnimator.ofFloat(pos, if (v) 1f else 0f)
            a.duration = 200
            a.addUpdateListener {
                pos = it.animatedValue as Float
                invalidate()
            }
            anim = a
            a.start()
        } else {
            pos = if (v) 1f else 0f
            invalidate()
        }
        if (fromUser) onChange?.invoke(v)
    }

    override fun onMeasure(wm: Int, hm: Int) {
        setMeasuredDimension((52 * d).toInt(), (30 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val a = Hud.accent
        val h = height.toFloat()
        val w = width.toFloat()
        r.set(d * 1.5f, d * 3f, w - d * 1.5f, h - d * 3f)
        val rad = r.height() / 2f
        p.style = Paint.Style.FILL
        p.color = 0x22FFFFFF
        canvas.drawRoundRect(r, rad, rad, p)
        p.color = Hud.alpha(a, (0x70 * pos).toInt())
        canvas.drawRoundRect(r, rad, rad, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = d
        p.color = Hud.alpha(a, (0x50 + 0x80 * pos).toInt())
        canvas.drawRoundRect(r, rad, rad, p)
        val tx = r.left + rad + (r.width() - rad * 2f) * pos
        val ty = h / 2f
        p.style = Paint.Style.FILL
        if (pos > 0.01f) {
            p.color = Hud.alpha(a, (0x55 * pos).toInt())
            canvas.drawCircle(tx, ty, rad * 1.35f, p)
        }
        p.color = if (pos > 0.5f) Color.WHITE else 0xFFB8C6D2.toInt()
        canvas.drawCircle(tx, ty, rad - d * 3f, p)
    }
}

// ---------- slider with glowing fill and tick marks ----------
class HudSlider(context: Context, private val lo: Int, private val hi: Int, start: Int) : View(context) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var dragging = false
    private var rainbow: LinearGradient? = null
    var hueTrack = false
    var onChange: ((Int) -> Unit)? = null
    var onDone: (() -> Unit)? = null
    var value = start.coerceIn(lo, hi)
        private set

    init {
        p.strokeCap = Paint.Cap.ROUND
    }

    override fun onMeasure(wm: Int, hm: Int) {
        setMeasuredDimension(MeasureSpec.getSize(wm), (40 * d).toInt())
    }

    private fun pad() = 12f * d

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        val cols = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 0.7f, 1f)) }
        rainbow = LinearGradient(pad(), 0f, w - pad(), 0f, cols, null, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        val a = Hud.accent
        val w = width.toFloat()
        val cy = height / 2f
        val left = pad()
        val right = w - pad()
        val f = if (hi == lo) 0f else (value - lo).toFloat() / (hi - lo)
        val x = left + (right - left) * f
        // ticks
        p.style = Paint.Style.STROKE
        p.strokeWidth = d * 0.8f
        p.color = Hud.alpha(a, 0x40)
        for (i in 0..20) {
            val tx = left + (right - left) * i / 20f
            val th = if (i % 5 == 0) 5f * d else 2.5f * d
            canvas.drawLine(tx, cy + 7f * d, tx, cy + 7f * d + th, p)
        }
        // track
        p.strokeWidth = 3f * d
        if (hueTrack) {
            p.shader = rainbow
            canvas.drawLine(left, cy, right, cy, p)
            p.shader = null
        } else {
            p.color = 0x26FFFFFF
            canvas.drawLine(left, cy, right, cy, p)
            p.color = Hud.alpha(a, 0x40)
            p.strokeWidth = 7f * d
            canvas.drawLine(left, cy, x, cy, p)
            p.strokeWidth = 3f * d
            p.color = a
            canvas.drawLine(left, cy, x, cy, p)
        }
        // thumb
        p.style = Paint.Style.FILL
        if (dragging) {
            p.color = Hud.alpha(a, 0x40)
            canvas.drawCircle(x, cy, 16f * d, p)
        }
        p.color = Hud.BG
        canvas.drawCircle(x, cy, 9f * d, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f * d
        p.color = a
        canvas.drawCircle(x, cy, 9f * d, p)
        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        canvas.drawCircle(x, cy, 3.5f * d, p)
    }

    private fun setFromX(x: Float) {
        val left = pad()
        val right = width - pad()
        val f = ((x - left) / max(1f, right - left)).coerceIn(0f, 1f)
        val v = lo + Math.round(f * (hi - lo))
        if (v != value) {
            value = v
            onChange?.invoke(v)
        }
        invalidate()
    }

    fun set(v: Int) {
        value = v.coerceIn(lo, hi)
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                setFromX(e.x)
            }
            MotionEvent.ACTION_MOVE -> setFromX(e.x)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                onDone?.invoke()
            }
        }
        return true
    }
}

// ---------- builders used by every page ----------
class Ui(val act: Activity) {
    fun dp(v: Int): Int = (v * act.resources.displayMetrics.density).toInt()
    fun dpf(v: Float): Float = v * act.resources.displayMetrics.density
    val accent: Int get() = Hud.accent

    fun text(t: String, size: Float, color: Int = Hud.TEXT, face: Typeface = Hud.body): TextView {
        val v = TextView(act)
        v.text = t
        v.textSize = size
        v.setTextColor(color)
        v.typeface = face
        return v
    }

    fun heading(t: String, size: Float = 22f): TextView {
        val v = text(t.uppercase(), size, Hud.TEXT, Hud.heading)
        v.letterSpacing = 0.18f
        v.setShadowLayer(dpf(10f), 0f, 0f, Hud.alpha(accent, 0x90))
        return v
    }

    fun mono(t: String, size: Float = 11f, color: Int = Hud.alpha(accent, 0xC0)): TextView {
        val v = text(t.uppercase(), size, color, Hud.mono)
        v.letterSpacing = 0.12f
        return v
    }

    fun note(t: String): TextView {
        val v = text(t, 13f, Hud.DIM)
        v.setLineSpacing(dpf(2f), 1f)
        v.setPadding(0, dp(4), 0, dp(6))
        return v
    }

    // section label like "// VOICE  ─────"
    fun label(t: String): LinearLayout {
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(2), dp(4), 0, dp(10))
        row.addView(mono("// $t", 11f))
        val line = View(act)
        line.setBackgroundColor(Hud.alpha(accent, 0x38))
        val lp = LinearLayout.LayoutParams(0, dp(1), 1f)
        lp.leftMargin = dp(10)
        row.addView(line, lp)
        return row
    }

    fun glass(radius: Float = 22f, brackets: Boolean = true, ticks: Boolean = false, tint: Int = 0): GlassDrawable =
        GlassDrawable(act, accent, radius, brackets, ticks, tint)

    fun card(ticks: Boolean = true): LinearLayout {
        val c = LinearLayout(act)
        c.orientation = LinearLayout.VERTICAL
        c.setPadding(dp(18), dp(16), dp(18), dp(18))
        c.background = glass(22f, true, ticks)
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(14)
        c.layoutParams = lp
        return c
    }

    fun button(label: String, primary: Boolean = false, onClick: () -> Unit): TextView {
        val b = HudButton(act)
        b.text = label.uppercase()
        b.textSize = 13f
        b.letterSpacing = 0.1f
        b.typeface = Hud.medium
        b.gravity = Gravity.CENTER
        b.setPadding(dp(16), dp(14), dp(16), dp(14))
        if (primary) {
            val g = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(accent, Hud.darker(accent, 0.72f)))
            g.cornerRadius = dpf(16f)
            g.setStroke(dp(1), Hud.alpha(Color.WHITE, 0x55))
            b.background = g
            b.setTextColor(Hud.BG)
        } else {
            b.background = glass(16f, false)
            b.setTextColor(Hud.TEXT)
        }
        b.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.topMargin = dp(10)
        b.layoutParams = lp
        return b
    }

    fun chip(label: String, onClick: () -> Unit): TextView {
        val c = HudButton(act)
        c.text = label
        c.textSize = 13f
        c.setTextColor(Hud.TEXT)
        c.setPadding(dp(14), dp(9), dp(14), dp(9))
        c.background = glass(18f, false)
        c.setOnClickListener { onClick() }
        val lp = LinearLayout.LayoutParams(-2, -2)
        lp.rightMargin = dp(8)
        c.layoutParams = lp
        return c
    }

    fun chipRow(labels: List<String>, onClick: (String) -> Unit): HorizontalScrollView {
        val sv = HorizontalScrollView(act)
        sv.isHorizontalScrollBarEnabled = false
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(dp(2), dp(4), dp(2), dp(4))
        for (l in labels) row.addView(chip(l) { onClick(l) })
        sv.addView(row)
        return sv
    }

    fun icon(g: Glyph, sizeDp: Int, color: Int = accent): ImageView {
        val v = ImageView(act)
        v.setImageDrawable(GlyphDrawable(g, color))
        v.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return v
    }

    // round glass button holding an icon
    fun iconButton(g: Glyph, sizeDp: Int, primary: Boolean = false, onClick: () -> Unit): FrameLayout {
        val f = object : FrameLayout(act) {
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).start()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                }
                return super.onTouchEvent(e)
            }
        }
        if (primary) {
            val bg = GradientDrawable()
            bg.shape = GradientDrawable.OVAL
            bg.colors = intArrayOf(accent, Hud.darker(accent, 0.7f))
            bg.setStroke(dp(1), Hud.alpha(Color.WHITE, 0x55))
            f.background = bg
        } else {
            f.background = glass(sizeDp / 2f, false)
        }
        val iv = ImageView(act)
        iv.setImageDrawable(GlyphDrawable(g, if (primary) Hud.BG else accent))
        val ip = (sizeDp * 0.28f).toInt()
        f.addView(iv, FrameLayout.LayoutParams(-1, -1).apply { setMargins(dp(ip), dp(ip), dp(ip), dp(ip)) })
        f.isClickable = true
        f.setOnClickListener { onClick() }
        f.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        return f
    }

    fun toggleRow(title: String, sub: String?, on: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(8), 0, dp(8))
        val texts = LinearLayout(act)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(text(title, 15f, Hud.TEXT, Hud.medium))
        if (!sub.isNullOrBlank()) {
            val s = text(sub, 12f, Hud.DIM)
            s.setPadding(0, dp(2), dp(10), 0)
            texts.addView(s)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val sw = HudSwitch(act)
        sw.setChecked(on)
        sw.onChange = onChange
        row.addView(sw)
        row.setOnClickListener { sw.setChecked(!sw.checked, true, true) }
        return row
    }

    fun sliderRow(title: String, lo: Int, hi: Int, value: Int, shown: (Int) -> String, onChange: (Int) -> Unit, onDone: () -> Unit = {}): LinearLayout {
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(0, dp(6), 0, 0)
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(text(title, 14f, Hud.TEXT, Hud.medium), LinearLayout.LayoutParams(0, -2, 1f))
        val v = mono(shown(value), 11f)
        row.addView(v)
        col.addView(row)
        val s = HudSlider(act, lo, hi, value)
        s.onChange = {
            v.text = shown(it).uppercase()
            onChange(it)
        }
        s.onDone = onDone
        col.addView(s, LinearLayout.LayoutParams(-1, -2))
        return col
    }

    // three or four choices in a glass strip
    fun segmented(options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(dp(4), dp(4), dp(4), dp(4))
        row.background = glass(16f, false)
        val views = ArrayList<TextView>()
        fun paint(sel: Int) {
            for ((i, t) in views.withIndex()) {
                if (i == sel) {
                    val g = GradientDrawable()
                    g.cornerRadius = dpf(12f)
                    g.setColor(Hud.alpha(accent, 0x40))
                    g.setStroke(dp(1), Hud.alpha(accent, 0xB0))
                    t.background = g
                    t.setTextColor(Hud.TEXT)
                } else {
                    t.background = null
                    t.setTextColor(Hud.DIM)
                }
            }
        }
        for ((i, o) in options.withIndex()) {
            val t = text(o.uppercase(), 12f, Hud.DIM, Hud.medium)
            t.letterSpacing = 0.08f
            t.gravity = Gravity.CENTER
            t.setPadding(0, dp(10), 0, dp(10))
            t.setOnClickListener {
                paint(i)
                onPick(i)
            }
            views.add(t)
            row.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        }
        paint(selected)
        row.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        return row
    }

    fun input(hint: String, password: Boolean = false): EditText {
        val e = EditText(act)
        e.hint = hint
        e.setHintTextColor(Hud.FAINT)
        e.setTextColor(Hud.TEXT)
        e.textSize = 15f
        e.typeface = Hud.body
        e.setPadding(dp(16), dp(13), dp(16), dp(13))
        e.background = glass(16f, false)
        e.inputType = if (password) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        e.highlightColor = Hud.alpha(accent, 0x55)
        if (Build.VERSION.SDK_INT >= 29) {
            val cur = GradientDrawable()
            cur.setColor(accent)
            cur.setSize(dp(2), dp(20))
            e.textCursorDrawable = cur
        }
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.topMargin = dp(8)
        e.layoutParams = lp
        return e
    }

    fun scroll(inner: LinearLayout): ScrollView {
        val sv = ScrollView(act)
        sv.isVerticalScrollBarEnabled = false
        sv.overScrollMode = View.OVER_SCROLL_NEVER
        inner.setPadding(dp(16), dp(6), dp(16), dp(40))
        sv.addView(inner)
        return sv
    }

    fun column(): LinearLayout {
        val c = LinearLayout(act)
        c.orientation = LinearLayout.VERTICAL
        return c
    }

    // a round color dot for the presets
    fun swatch(color: Int, selected: Boolean, onClick: () -> Unit): View {
        val v = object : View(act) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(canvas: Canvas) {
                val c = width / 2f
                p.style = Paint.Style.FILL
                p.shader = RadialGradient(c, c, c, Hud.alpha(color, 0x70), Color.TRANSPARENT, Shader.TileMode.CLAMP)
                canvas.drawCircle(c, c, c, p)
                p.shader = null
                p.color = color
                canvas.drawCircle(c, c, c * 0.42f, p)
                p.color = Color.WHITE
                p.alpha = 200
                canvas.drawCircle(c - c * 0.12f, c - c * 0.12f, c * 0.1f, p)
                if (selected) {
                    p.style = Paint.Style.STROKE
                    p.strokeWidth = dpf(1.6f)
                    p.color = Color.WHITE
                    canvas.drawCircle(c, c, c * 0.62f, p)
                }
            }
        }
        v.setOnClickListener { onClick() }
        v.layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { rightMargin = dp(4) }
        return v
    }
}
