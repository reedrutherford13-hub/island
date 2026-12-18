package com.example.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

enum class OrbState { IDLE, LISTENING, THINKING, SPEAKING }

// Jarvis orb: a glowing core, 3D HUD rings and a cloud of dust. Drag it to look around it.
class OrbView(context: Context) : View(context) {

    var state = OrbState.IDLE
        set(v) {
            field = v
            invalidate()
        }

    // look settings, all saved by the app
    var orbScale = 1f
    var hue = 200f
    var glow = 1f
    var spin = 1f
    var ringCount = 3
    var interactive = true
    var mini = false
    var dust = 140
        set(v) {
            field = v.coerceIn(0, 400)
            makeDust()
        }

    // 0 to 1, how loud the voice is right now
    var level = 0f
        set(v) {
            field = v.coerceIn(0f, 1f)
        }

    // 0 = hidden spark, 1 = fully open
    var reveal = 1f

    private var shownLevel = 0f
    private var yaw = 0.4f
    private var pitch = 0.35f
    private var vYaw = 0f
    private var vPitch = 0f
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var longFired = false
    private var lastTime = 0L
    private var clock = 0f
    private var revealAnim: ValueAnimator? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var px = FloatArray(0)
    private var py = FloatArray(0)
    private var pz = FloatArray(0)
    private var pSpeed = FloatArray(0)
    private var pSize = FloatArray(0)
    private var pPhase = FloatArray(0)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)

    private val longPress = Runnable {
        if (!dragging) {
            longFired = true
            performLongClick()
        }
    }

    init {
        line.style = Paint.Style.STROKE
        line.strokeCap = Paint.Cap.ROUND
        makeDust()
    }

    private fun makeDust() {
        val n = dust
        val r = Random(7)
        px = FloatArray(n)
        py = FloatArray(n)
        pz = FloatArray(n)
        pSpeed = FloatArray(n)
        pSize = FloatArray(n)
        pPhase = FloatArray(n)
        for (i in 0 until n) {
            // random point in a thick shell around the core
            var x: Float
            var y: Float
            var z: Float
            var d: Float
            do {
                x = r.nextFloat() * 2f - 1f
                y = r.nextFloat() * 2f - 1f
                z = r.nextFloat() * 2f - 1f
                d = x * x + y * y + z * z
            } while (d > 1f || d < 0.01f)
            val len = Math.sqrt(d.toDouble()).toFloat()
            val radius = 1.25f + r.nextFloat() * 0.95f
            px[i] = x / len * radius
            py[i] = y / len * radius * 0.75f
            pz[i] = z / len * radius
            pSpeed[i] = (0.15f + r.nextFloat() * 0.5f) * (if (r.nextBoolean()) 1f else -0.6f)
            pSize[i] = 0.6f + r.nextFloat() * 1.6f
            pPhase[i] = r.nextFloat() * 6.28f
        }
    }

    fun popIn() {
        revealAnim?.cancel()
        reveal = 0f
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 900L
        a.interpolator = DecelerateInterpolator(1.6f)
        a.addUpdateListener { reveal = it.animatedValue as Float }
        revealAnim = a
        a.start()
        invalidate()
    }

    fun popOut(done: () -> Unit) {
        revealAnim?.cancel()
        val a = ValueAnimator.ofFloat(reveal, 0f)
        a.duration = 450L
        a.addUpdateListener { reveal = it.animatedValue as Float }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                done()
            }
        })
        revealAnim = a
        a.start()
    }

    private fun color(h: Float, s: Float, v: Float, alpha: Int): Int {
        val c = Color.HSVToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))
        return Color.argb(alpha.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!interactive) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                lastX = e.x
                lastY = e.y
                dragging = false
                longFired = false
                vYaw = 0f
                vPitch = 0f
                postDelayed(longPress, 550L)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && hypot(e.x - downX, e.y - downY) > slop) {
                    dragging = true
                    removeCallbacks(longPress)
                }
                if (dragging) {
                    val w = max(width, 1).toFloat()
                    val dx = (e.x - lastX) / w * 4f
                    val dy = (e.y - lastY) / w * 4f
                    yaw += dx
                    pitch = (pitch + dy).coerceIn(-1.3f, 1.3f)
                    vYaw = dx
                    vPitch = dy
                }
                lastX = e.x
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (!dragging && !longFired) performClick()
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                dragging = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastTime == 0L) 0.016f else ((now - lastTime) / 1000f).coerceIn(0f, 0.05f)
        lastTime = now
        clock += dt

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val t = clock

        // smooth the voice level so it does not flicker
        var target = level
        if (state == OrbState.SPEAKING) target = 0.35f + 0.35f * abs(sin(t * 9f)) * abs(sin(t * 3.3f))
        shownLevel += (target - shownLevel) * min(1f, dt * 12f)

        // spin and drift back toward a nice angle when you let go
        if (!dragging) {
            yaw += vYaw
            pitch += vPitch
            vYaw *= 0.94f
            vPitch *= 0.9f
            val busy = if (state == OrbState.THINKING) 3.5f else 1f
            yaw += dt * 0.25f * spin * busy
            pitch += (0.35f - pitch) * dt * 0.6f
        }

        val rv = reveal.coerceIn(0f, 1f)
        val pop = if (rv < 1f) {
            // spring overshoot on the way in
            val s = 1.70158f * 1.4f
            val x = rv - 1f
            1f + (s + 1f) * x * x * x + s * x * x
        } else 1f

        val base = min(w, h) * 0.19f * orbScale.coerceIn(0.3f, 1.2f)
        val breathe = when (state) {
            OrbState.IDLE -> 1f + 0.03f * sin(t * 1.6f)
            OrbState.LISTENING -> 1.04f + 0.16f * shownLevel + 0.02f * sin(t * 7f)
            OrbState.THINKING -> 1f + 0.05f * sin(t * 5f)
            OrbState.SPEAKING -> 1.02f + 0.12f * shownLevel
        }
        val r = max(1f, base * breathe * pop)

        val hueNow = when (state) {
            OrbState.THINKING -> hue + 20f * sin(t * 2f)
            else -> hue
        }
        val bright = if (state == OrbState.IDLE) 0.85f else 1f

        val cy0 = cos(yaw)
        val sy0 = sin(yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)

        // big soft glow behind everything
        val glowR = r * (2.6f + 0.6f * shownLevel) * (0.6f + 0.4f * glow)
        paint.shader = RadialGradient(
            cx, cy, glowR,
            intArrayOf(color(hueNow, 0.7f, 1f, (150 * glow * bright).toInt()), color(hueNow, 0.9f, 0.8f, (55 * glow).toInt()), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, glowR, paint)
        paint.shader = null

        // speaking ripples
        if (state == OrbState.SPEAKING || state == OrbState.LISTENING) {
            line.shader = null
            for (k in 0 until 3) {
                val ph = ((t * 0.9f + k / 3f) % 1f)
                line.strokeWidth = r * 0.03f
                line.color = color(hueNow, 0.5f, 1f, ((1f - ph) * 120 * (0.3f + shownLevel)).toInt())
                canvas.drawCircle(cx, cy, r * (1.1f + ph * 1.5f), line)
            }
        }

        // dust: rotate each mote, then the whole cloud by the view angle
        val n = px.size
        val dustScale = if (mini) 0.6f else 1f
        val swirl = (1f - rv) * 4f
        val spread = (0.15f + 0.85f * rv) * (1f + 0.25f * shownLevel)
        val front = ArrayList<Int>(n)
        val sx = FloatArray(n)
        val syy = FloatArray(n)
        val sz = FloatArray(n)
        for (i in 0 until n) {
            val a = t * pSpeed[i] * spin + swirl
            val ca = cos(a)
            val sa = sin(a)
            var x = (px[i] * ca - pz[i] * sa) * spread
            var z = (px[i] * sa + pz[i] * ca) * spread
            var y = (py[i] + 0.05f * sin(t * 0.8f + pPhase[i])) * spread
            val x2 = x * cy0 - z * sy0
            val z2 = x * sy0 + z * cy0
            val y2 = y * cp - z2 * sp
            val z3 = y * sp + z2 * cp
            x = x2
            y = y2
            z = z3
            val f = 3.6f / (3.6f - z)
            sx[i] = cx + x * r * f
            syy[i] = cy + y * r * f
            sz[i] = z
            if (z >= 0f) front.add(i)
        }
        paint.style = Paint.Style.FILL
        for (i in 0 until n) {
            if (sz[i] < 0f) drawMote(canvas, i, sx[i], syy[i], sz[i], r, hueNow, t, dustScale)
        }

        // rings behind the core
        drawRings(canvas, cx, cy, r, hueNow, t, cy0, sy0, cp, sp, false)

        // the core bulb
        val hx = cx - r * 0.25f * sin(yaw)
        val hy = cy - r * 0.3f * cos(pitch)
        paint.shader = RadialGradient(
            hx, hy, r * 1.15f,
            intArrayOf(Color.WHITE, color(hueNow, 0.25f, 1f, 255), color(hueNow, 0.85f, 1f * bright, 255), color(hueNow, 1f, 0.35f, 255)),
            floatArrayOf(0f, 0.22f, 0.62f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, paint)
        paint.shader = null

        // energy swirls inside the core
        line.shader = null
        line.strokeWidth = r * 0.035f
        for (k in 0 until 3) {
            val a0 = t * (1.2f + k * 0.4f) * (if (k % 2 == 0) 1f else -1f) * spin * 57.3f
            line.color = color(hueNow, 0.2f, 1f, 90 + (80 * shownLevel).toInt())
            val rr = r * (0.45f + k * 0.15f)
            canvas.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, a0, 70f + 40f * shownLevel, false, line)
        }

        // bright hot center
        paint.shader = RadialGradient(
            cx, cy, r * 0.5f,
            intArrayOf(color(0f, 0f, 1f, 230), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 0.5f, paint)
        paint.shader = null

        // rings in front of the core
        drawRings(canvas, cx, cy, r, hueNow, t, cy0, sy0, cp, sp, true)

        for (i in front) drawMote(canvas, i, sx[i], syy[i], sz[i], r, hueNow, t, dustScale)

        // flash when it first pops open
        if (rv < 0.45f) {
            val fl = 1f - rv / 0.45f
            paint.shader = RadialGradient(
                cx, cy, max(1f, base * 1.8f),
                intArrayOf(color(0f, 0f, 1f, (255 * fl).toInt()), color(hue, 0.6f, 1f, (140 * fl).toInt()), Color.TRANSPARENT),
                floatArrayOf(0f, 0.3f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, base * 1.8f, paint)
            paint.shader = null
        }

        postInvalidateOnAnimation()
    }

    private fun drawMote(canvas: Canvas, i: Int, x: Float, y: Float, z: Float, r: Float, h: Float, t: Float, scale: Float) {
        val depth = ((z + 2.2f) / 4.4f).coerceIn(0f, 1f)
        val twinkle = 0.55f + 0.45f * sin(t * 2.2f + pPhase[i])
        val a = (40 + 200 * depth * twinkle).toInt()
        paint.color = color(h + (pPhase[i] * 6f), 0.35f, 1f, a)
        canvas.drawCircle(x, y, r * 0.018f * pSize[i] * (0.6f + depth) * scale, paint)
    }

    private fun drawRings(
        canvas: Canvas, cx: Float, cy: Float, r: Float, h: Float, t: Float,
        cy0: Float, sy0: Float, cp: Float, sp: Float, frontPass: Boolean
    ) {
        val rings = ringCount.coerceIn(0, 6)
        val steps = if (mini) 40 else 90
        val busy = if (state == OrbState.THINKING) 3f else 1f
        for (k in 0 until rings) {
            val radius = (1.35f + k * 0.22f) * (0.4f + 0.6f * reveal.coerceIn(0f, 1f))
            val tiltX = 1.1f + k * 0.55f
            val tiltZ = k * 1.1f
            val turn = t * (0.5f + k * 0.25f) * (if (k % 2 == 0) 1f else -1f) * spin * busy
            val ctx = cos(tiltX)
            val stx = sin(tiltX)
            val ctz = cos(tiltZ)
            val stz = sin(tiltZ)
            line.strokeWidth = r * (if (k == 0) 0.03f else 0.018f)
            var prevX = 0f
            var prevY = 0f
            var prevZ = 0f
            for (s in 0..steps) {
                val a = s.toFloat() / steps * 6.2832f + turn
                // dashed HUD look on every other ring
                var x = cos(a) * radius
                var y = 0f
                var z = sin(a) * radius
                // tilt ring
                val y1 = y * ctx - z * stx
                val z1 = y * stx + z * ctx
                y = y1
                z = z1
                val x1 = x * ctz - y * stz
                val y2 = x * stz + y * ctz
                x = x1
                y = y2
                // view angle
                val x3 = x * cy0 - z * sy0
                val z3 = x * sy0 + z * cy0
                val y3 = y * cp - z3 * sp
                val z4 = y * sp + z3 * cp
                val f = 3.6f / (3.6f - z4)
                val qx = cx + x3 * r * f
                val qy = cy + y3 * r * f
                if (s > 0) {
                    val midZ = (z4 + prevZ) / 2f
                    val isFront = midZ >= 0f
                    val dashed = k % 2 == 1 && (s / 3) % 2 == 0
                    if (isFront == frontPass && !dashed) {
                        val depth = ((midZ + 2.5f) / 5f).coerceIn(0f, 1f)
                        line.color = color(h, 0.45f, 1f, (50 + 170 * depth).toInt())
                        canvas.drawLine(prevX, prevY, qx, qy, line)
                    }
                }
                prevX = qx
                prevY = qy
                prevZ = z4
            }
        }
    }
}
