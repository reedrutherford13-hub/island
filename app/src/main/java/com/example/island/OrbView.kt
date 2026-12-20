package com.example.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

enum class OrbState { IDLE, LISTENING, THINKING, SPEAKING }

// Jarvis orb: a sphere of fine glowing dust. Drag it to look around it.
// Drawn in batches (one drawPoints call per depth/twinkle group) with no allocations per frame.
class OrbView(context: Context) : View(context) {

    companion object {
        private const val TABLE = 4096
        private const val TWO_PI = 6.2831855f
        private val SIN = FloatArray(TABLE) { kotlin.math.sin(it * TWO_PI / TABLE) }
        private const val BUCKETS = 6
        private const val GROUPS = 3
        private const val KEYS = BUCKETS * GROUPS
        private const val SPARKS = 5

        fun sinT(x: Float): Float = SIN[((x * (TABLE / TWO_PI)).toInt()) and (TABLE - 1)]
        fun cosT(x: Float): Float = SIN[((x * (TABLE / TWO_PI)).toInt() + TABLE / 4) and (TABLE - 1)]
    }

    var state = OrbState.IDLE
        set(v) {
            field = v
            invalidate()
        }

    // look settings, all saved by the app
    var orbScale = 1f
    var hue = 200f
        set(v) {
            if (field != v) {
                field = v
                colorsDirty = true
            }
            invalidate()
        }
    var sat = 0.75f
        set(v) {
            if (field != v) {
                field = v.coerceIn(0f, 1f)
                colorsDirty = true
            }
            invalidate()
        }
    var glow = 1f
    var spin = 1f
    var ringCount = 0 // kept so older code still compiles, the dust orb has no rings
    var interactive = true
    var mini = false
        set(v) {
            field = v
            rebuild()
        }

    // how many specks: 300 to 7000. The small bubble uses fewer.
    var dust = 3500
        set(v) {
            field = v.coerceIn(10, 8000)
            rebuild()
        }

    // 0 to 1, how loud the voice is right now
    var level = 0f
        set(v) {
            field = v.coerceIn(0f, 1f)
        }

    // 0 = scattered dust, 1 = fully formed orb
    var reveal = 1f

    // ---------- per speck data (allocated only when the count changes) ----------
    private var n = 0
    private var bx = FloatArray(0)
    private var by = FloatArray(0)
    private var bz = FloatArray(0)
    private var shellR = FloatArray(0)
    private var vk = FloatArray(0)
    private var sx = FloatArray(0)
    private var sy = FloatArray(0)
    private var sz = FloatArray(0)
    private var delay = FloatArray(0)
    private var amp = FloatArray(0)
    private var ph1 = FloatArray(0)
    private var ph2 = FloatArray(0)
    private var ph3 = FloatArray(0)
    private var freq = FloatArray(0)
    private var grp = IntArray(0)
    private var keys = IntArray(0)
    private var scrX = FloatArray(0)
    private var scrY = FloatArray(0)
    private var pts = FloatArray(0)
    private val counts = IntArray(KEYS)
    private val offs = IntArray(KEYS)
    private val fill = IntArray(KEYS)

    // ---------- animation state ----------
    private var clock = 0f
    private var lastTime = 0L
    private var energy = 0.55f
    private var shownLevel = 0f
    private var vortex = 0f
    private var vortexPhase = 0f
    private var listenAmt = 0f
    private var speakAmt = 0f
    private var lastPulse = 0f
    private val pulseT = FloatArray(4) { 9f }
    private val pulseA = FloatArray(4)
    private val sparkIdx = IntArray(SPARKS)
    private val sparkAge = FloatArray(SPARKS) { -1f }
    private var revealAnim: ValueAnimator? = null

    // ---------- touch ----------
    private var yaw = 0.3f
    private var pitch = 0.25f
    private var vYaw = 0f
    private var vPitch = 0f
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var longFired = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // ---------- paint ----------
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowMatrix = Matrix()
    private var glowShader: RadialGradient? = null
    private val bucketColor = IntArray(BUCKETS)
    private var colorsDirty = true
    private val density = resources.displayMetrics.density

    private val longPress = Runnable {
        if (!dragging) {
            longFired = true
            performLongClick()
        }
    }

    init {
        dotPaint.style = Paint.Style.STROKE
        dotPaint.strokeCap = Paint.Cap.ROUND
        sparkPaint.style = Paint.Style.STROKE
        sparkPaint.strokeCap = Paint.Cap.ROUND
        glowPaint.style = Paint.Style.FILL
        rebuild()
    }

    private fun wanted(): Int = if (mini) (dust * 15).coerceIn(300, 900) else dust.coerceIn(300, 7000)

    private fun rebuild() {
        val count = wanted()
        if (count == n) return
        n = count
        bx = FloatArray(n)
        by = FloatArray(n)
        bz = FloatArray(n)
        shellR = FloatArray(n)
        vk = FloatArray(n)
        sx = FloatArray(n)
        sy = FloatArray(n)
        sz = FloatArray(n)
        delay = FloatArray(n)
        amp = FloatArray(n)
        ph1 = FloatArray(n)
        ph2 = FloatArray(n)
        ph3 = FloatArray(n)
        freq = FloatArray(n)
        grp = IntArray(n)
        keys = IntArray(n)
        scrX = FloatArray(n)
        scrY = FloatArray(n)
        pts = FloatArray(n * 2)
        val r = Random(11)
        for (i in 0 until n) {
            // random direction on a sphere
            val z0 = r.nextFloat() * 2f - 1f
            val a0 = r.nextFloat() * TWO_PI
            val rxy = sqrt(max(0f, 1f - z0 * z0))
            val dx = rxy * cosT(a0)
            val dy = rxy * sinT(a0)
            val roll = r.nextFloat()
            val radius: Float
            var drift = 0.012f + r.nextFloat() * 0.018f
            if (roll < 0.74f) {
                // the soft shell
                val g = (r.nextFloat() + r.nextFloat() + r.nextFloat() - 1.5f)
                radius = 1f + g * 0.06f
            } else if (roll < 0.93f) {
                // some inside
                radius = Math.cbrt(r.nextDouble()).toFloat() * 0.92f
            } else {
                // a few drifting just outside
                radius = 1.07f + r.nextFloat() * 0.38f
                drift = 0.035f + r.nextFloat() * 0.05f
            }
            bx[i] = dx * radius
            by[i] = z0 * radius
            bz[i] = dy * radius
            shellR[i] = radius
            val rxz = sqrt(bx[i] * bx[i] + bz[i] * bz[i])
            vk[i] = 1f / (0.35f + rxz)
            // where it starts when the orb materializes
            val sz0 = r.nextFloat() * 2f - 1f
            val sa = r.nextFloat() * TWO_PI
            val sxy = sqrt(max(0f, 1f - sz0 * sz0))
            val far = 2.0f + r.nextFloat() * 2.4f
            sx[i] = sxy * cosT(sa) * far
            sy[i] = sz0 * far * 0.8f
            sz[i] = sxy * sinT(sa) * far
            delay[i] = r.nextFloat() * 0.45f
            amp[i] = drift
            ph1[i] = r.nextFloat() * TWO_PI
            ph2[i] = r.nextFloat() * TWO_PI
            ph3[i] = r.nextFloat() * TWO_PI
            freq[i] = 0.25f + r.nextFloat() * 0.55f
            grp[i] = r.nextInt(GROUPS)
        }
        for (k in 0 until SPARKS) sparkAge[k] = -1f
        invalidate()
    }

    // a burst pushed out from the center, one per spoken word
    fun pulse(strength: Float = 1f) {
        var slot = 0
        var oldest = -1f
        for (k in pulseT.indices) {
            if (pulseT[k] > oldest) {
                oldest = pulseT[k]
                slot = k
            }
        }
        pulseT[slot] = 0f
        pulseA[slot] = strength.coerceIn(0.2f, 1.2f)
        lastPulse = clock
    }

    fun popIn() {
        revealAnim?.cancel()
        reveal = 0f
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 1300L
        a.interpolator = LinearInterpolator()
        a.addUpdateListener { reveal = it.animatedValue as Float }
        revealAnim = a
        a.start()
        invalidate()
    }

    fun popOut(done: () -> Unit) {
        revealAnim?.cancel()
        val a = ValueAnimator.ofFloat(reveal, 0f)
        a.duration = 900L
        a.interpolator = LinearInterpolator()
        a.addUpdateListener { reveal = it.animatedValue as Float }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                done()
            }
        })
        revealAnim = a
        a.start()
    }

    private fun hsv(h: Float, s: Float, v: Float): Int =
        Color.HSVToColor(floatArrayOf(((h % 360f) + 360f) % 360f, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))

    private fun updateColors() {
        colorsDirty = false
        for (b in 0 until BUCKETS) {
            // near specks run hotter and whiter, far ones keep the color
            bucketColor[b] = hsv(hue, sat * (1f - 0.5f * b / (BUCKETS - 1f)), 1f)
        }
        val c = hsv(hue, sat * 0.9f, 1f)
        val r = Color.red(c)
        val g = Color.green(c)
        val bl = Color.blue(c)
        glowShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(Color.argb(150, r, g, bl), Color.argb(55, r, g, bl), Color.argb(14, r, g, bl), Color.TRANSPARENT),
            floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP
        )
        glowPaint.shader = glowShader
        sparkPaint.color = hsv(hue, sat * 0.25f, 1f)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            lastTime = 0L
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastTime = 0L
        invalidate()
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
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || n == 0) return
        if (colorsDirty) updateColors()

        val now = SystemClock.uptimeMillis()
        val dt = if (lastTime == 0L) 0.016f else ((now - lastTime) / 1000f).coerceIn(0f, 0.05f)
        lastTime = now
        clock += dt
        val t = clock
        val ease = min(1f, dt * 4f)

        // ---------- state energy (color never changes, only energy) ----------
        shownLevel += (level - shownLevel) * min(1f, dt * 14f)
        val targetEnergy = when (state) {
            OrbState.IDLE -> 0.55f
            OrbState.LISTENING -> 0.78f + 0.22f * shownLevel
            OrbState.THINKING -> 0.72f + 0.14f * sinT(t * 4.2f)
            OrbState.SPEAKING -> 1f
        }
        energy += (targetEnergy - energy) * ease
        vortex += ((if (state == OrbState.THINKING) 1f else 0f) - vortex) * min(1f, dt * 2.5f)
        listenAmt += ((if (state == OrbState.LISTENING) 1f else 0f) - listenAmt) * ease
        speakAmt += ((if (state == OrbState.SPEAKING) 1f else 0f) - speakAmt) * ease
        vortexPhase += dt * spin * 2.4f * vortex
        // voices without word timing still get pulses
        if (state == OrbState.SPEAKING && t - lastPulse > 0.42f) pulse(0.55f + 0.4f * Random.nextFloat())
        for (k in pulseT.indices) if (pulseT[k] < 9f) pulseT[k] += dt

        // ---------- rotation ----------
        if (!dragging) {
            yaw += vYaw
            pitch += vPitch
            vYaw *= 0.94f
            vPitch *= 0.9f
            yaw += dt * (0.1f + 0.08f * energy) * spin
            pitch += (0.25f - pitch) * dt * 0.6f
        }
        val cyw = cosT(yaw)
        val syw = sinT(yaw)
        val cp = cosT(pitch)
        val sp = sinT(pitch)

        val rv = reveal.coerceIn(0f, 1f)
        val cx = w / 2f
        val cy = h / 2f
        val baseR = min(w, h) * (if (mini) 0.36f else 0.3f) * orbScale.coerceIn(0.3f, 1.3f)
        val breathe = 1f + 0.035f * sinT(t * 1.3f) * (1f - speakAmt * 0.5f) + 0.07f * shownLevel * listenAmt
        val R = max(1f, baseR * breathe)
        val flatten = 1f - 0.18f * vortex
        val rippleAmp = listenAmt * (0.025f + 0.17f * shownLevel)
        val vib = speakAmt * 0.009f

        // ---------- faint glow behind it ----------
        val gs = glowShader
        if (gs != null && glow > 0.01f) {
            val gr = R * (1.9f + 0.35f * shownLevel + 0.15f * speakAmt)
            glowMatrix.setScale(gr, gr)
            glowMatrix.postTranslate(cx, cy)
            gs.setLocalMatrix(glowMatrix)
            glowPaint.alpha = (255f * (0.25f + 0.55f * energy) * glow.coerceIn(0f, 1.6f) / 1.6f * rv).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, gr, glowPaint)
        }

        // ---------- move every speck ----------
        java.util.Arrays.fill(counts, 0)
        for (i in 0 until n) {
            var x = bx[i] + amp[i] * sinT(ph1[i] + t * freq[i])
            var y = by[i] + amp[i] * sinT(ph2[i] + t * freq[i] * 0.8f)
            var z = bz[i] + amp[i] * sinT(ph3[i] + t * freq[i] * 1.1f)
            var rf = 1f
            if (rippleAmp > 0.002f) {
                rf += rippleAmp * (sinT(by[i] * 7f - t * 8f) * 0.7f + sinT(bx[i] * 5f + t * 6f) * 0.3f)
            }
            if (speakAmt > 0.01f) {
                val sr = shellR[i]
                for (k in pulseT.indices) {
                    val pt = pulseT[k]
                    if (pt < 1f) {
                        val d = (sr - pt * 1.7f) / 0.32f
                        if (d > -1f && d < 1f) rf += pulseA[k] * 0.15f * (1f - d * d) * (1f - pt)
                    }
                }
                rf += vib * sinT(t * 57f + ph1[i] * 9f)
            }
            if (vortex > 0.01f) {
                val a = vortexPhase * vk[i]
                val ca = cosT(a)
                val sa = sinT(a)
                val nx = x * ca - z * sa
                z = x * sa + z * ca
                x = nx
                y *= flatten
            }
            x *= rf
            y *= rf
            z *= rf
            if (rv < 1f) {
                val e0 = (rv * 1.45f - delay[i]).coerceIn(0f, 1f)
                val e = e0 * e0 * (3f - 2f * e0)
                if (e < 1f) {
                    val inv = 1f - e
                    x = sx[i] + (x - sx[i]) * e
                    y = sy[i] + (y - sy[i]) * e
                    z = sz[i] + (z - sz[i]) * e
                    // swirl as it gathers
                    val sw = inv * 2.6f
                    val ca = cosT(sw)
                    val sa = sinT(sw)
                    val nx = x * ca - z * sa
                    z = x * sa + z * ca
                    x = nx
                }
            }
            // look angle
            val x2 = x * cyw - z * syw
            val z2 = x * syw + z * cyw
            val y2 = y * cp - z2 * sp
            val z3 = y * sp + z2 * cp
            val f = 3.4f / (3.4f - z3.coerceIn(-3f, 2.6f))
            scrX[i] = cx + x2 * R * f
            scrY[i] = cy + y2 * R * f
            var b = ((z3 + 1.25f) / 2.5f * BUCKETS).toInt()
            if (b < 0) b = 0
            if (b >= BUCKETS) b = BUCKETS - 1
            val key = b * GROUPS + grp[i]
            keys[i] = key
            counts[key]++
        }

        // ---------- sort into batches and draw far to near ----------
        var acc = 0
        for (k in 0 until KEYS) {
            offs[k] = acc
            fill[k] = acc
            acc += counts[k]
        }
        for (i in 0 until n) {
            val p = fill[keys[i]]++
            pts[p * 2] = scrX[i]
            pts[p * 2 + 1] = scrY[i]
        }
        val sizeK = (R / (110f * density)).coerceIn(0.55f, 1.4f) * (if (mini) 0.85f else 1f)
        val revealA = sqrt(rv)
        for (b in 0 until BUCKETS) {
            val baseA = 0.2f + b * 0.155f
            dotPaint.strokeWidth = density * (0.75f + b * 0.27f) * sizeK
            for (g in 0 until GROUPS) {
                val key = b * GROUPS + g
                val c = counts[key]
                if (c == 0) continue
                val tw = 0.72f + 0.28f * sinT(t * (1.1f + g * 0.65f) + g * 2.1f + b)
                val a = (255f * baseA * tw * (0.45f + 0.55f * energy) * revealA).toInt().coerceIn(0, 255)
                dotPaint.color = bucketColor[b]
                dotPaint.alpha = a
                canvas.drawPoints(pts, offs[key] * 2, c * 2, dotPaint)
            }
        }

        // ---------- rare cross-shaped sparkles ----------
        if (rv > 0.9f) {
            if (Random.nextFloat() < dt * (0.5f + 1.2f * energy)) {
                for (k in 0 until SPARKS) {
                    if (sparkAge[k] < 0f) {
                        val i = Random.nextInt(n)
                        if (keys[i] / GROUPS >= BUCKETS / 2) {
                            sparkIdx[k] = i
                            sparkAge[k] = 0f
                        }
                        break
                    }
                }
            }
            for (k in 0 until SPARKS) {
                if (sparkAge[k] < 0f) continue
                sparkAge[k] += dt
                val life = 0.7f
                if (sparkAge[k] > life) {
                    sparkAge[k] = -1f
                    continue
                }
                val s = sinT(sparkAge[k] / life * 3.1415927f)
                val i = sparkIdx[k]
                val x = scrX[i]
                val y = scrY[i]
                val len = density * 5.5f * s * sizeK
                sparkPaint.strokeWidth = density * 0.8f
                sparkPaint.alpha = (230f * s).toInt().coerceIn(0, 255)
                canvas.drawLine(x - len, y, x + len, y, sparkPaint)
                canvas.drawLine(x, y - len, x, y + len, sparkPaint)
            }
        }

        if (isShown) postInvalidateOnAnimation()
    }
}
