package com.example.island

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import kotlin.math.*
import kotlin.random.Random

enum class OrbState { IDLE, LISTENING, SPEAKING }

class OrbView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val count = 1400
    private val angle = FloatArray(count) { Random.nextFloat() * 6.2832f }
    private val depth = FloatArray(count) { Random.nextFloat() }
    private val seed = FloatArray(count) { Random.nextFloat() * 100f }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    var state = OrbState.IDLE
    var orbScale = 1f
    var colorA = Color.rgb(40, 120, 255)
    var colorB = Color.rgb(160, 80, 255)

    private var ring = 0f
    private var wave = 0f
    private var time = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        time += 0.016f
        ring += ((if (state == OrbState.LISTENING) 1f else 0f) - ring) * 0.06f
        wave += ((if (state == OrbState.SPEAKING) 1f else 0f) - wave) * 0.06f

        val cx = width / 2f
        val cy = height / 2f
        val base = min(width, height) * 0.3f * orbScale

        for (i in 0 until count) {
            val a = angle[i] + time * (0.15f + depth[i] * 0.2f + wave * 0.5f)
            val flow = sin(time * 0.8f + seed[i]) * 0.15f + sin(a * 3f + time) * 0.1f * (1f + wave * 2f)

            // cloud radius vs ring radius
            val cloudR = base * (0.35f + depth[i] * 0.65f + flow + wave * 0.25f)
            val ringR = base * (0.95f + sin(seed[i] * 7f + time * 2f) * 0.015f)
            val r = cloudR + (ringR - cloudR) * ring

            val squash = 1f - ring * 0.0f
            val x = cx + cos(a) * r
            val y = cy + sin(a) * r * squash

            val mix = (sin(a + time * 0.5f) + 1f) / 2f
            paint.color = blend(colorA, colorB, mix)
            paint.alpha = (90 + depth[i] * 140).toInt()
            canvas.drawCircle(x, y, 1.2f + depth[i] * 1.6f, paint)
        }
        postInvalidateOnAnimation()
    }

    private fun blend(c1: Int, c2: Int, t: Float): Int {
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t).toInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t).toInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t).toInt()
        return Color.rgb(r, g, b)
    }
}
