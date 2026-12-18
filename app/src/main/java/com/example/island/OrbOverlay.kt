package com.example.island

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min

class OrbOverlay(private val context: Context, private val pill: () -> View) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private var box: FrameLayout? = null
    private var orb: OrbView? = null
    private var shape: GradientDrawable? = null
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

    fun toggle() {
        toast(if (box == null) "Orb: opening" else "Orb: closing")
        if (box == null) show() else hide()
    }

    fun show() {
        if (box != null) return
        try {
            open()
        } catch (ex: Exception) {
            toast("Orb failed: " + ex.javaClass.simpleName + " " + ex.message)
        }
    }

    private fun open() {
        val p = pill()
        startW = max(p.width, dp(40))
        startH = max(p.height, dp(20))

        val prefs = context.getSharedPreferences("orb", Context.MODE_PRIVATE)
        val shift = prefs.getInt("hue", 0)

        val v = OrbView(context)
        v.orbScale = prefs.getFloat("size", 1f)
        v.colorA = Color.HSVToColor(floatArrayOf((215f + shift) % 360f, 0.85f, 1f))
        v.colorB = Color.HSVToColor(floatArrayOf((270f + shift) % 360f, 0.7f, 1f))
        v.alpha = 0f
        v.setOnClickListener {
            v.state = OrbState.values()[(v.state.ordinal + 1) % 3]
        }
        v.setOnLongClickListener {
            hide()
            true
        }

        val bg = GradientDrawable()
        bg.setColor(0xF2050508.toInt())
        bg.setStroke(dp(1), 0x33FFFFFF)
        bg.cornerRadius = min(startW, startH) / 2f

        val b = FrameLayout(context)
        b.background = bg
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
        shape = bg
        params = lp
        closing = false
        progress = 0f
        p.alpha = 0f

        anim?.cancel()
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 750L
        a.interpolator = OvershootInterpolator(1.4f)
        a.addUpdateListener { update(it.animatedValue as Float) }
        anim = a
        a.start()
    }

    fun hide() {
        if (box == null || closing) return
        closing = true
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
        shape?.cornerRadius = min(lp.width, lp.height) / 2f
        val fade = ((e - 0.35f) / 0.65f).coerceIn(0f, 1f)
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
        box?.let {
            try {
                wm.removeView(it)
            } catch (ex: Exception) {
            }
        }
        box = null
        orb = null
        shape = null
        params = null
        closing = false
        progress = 0f
    }
}
