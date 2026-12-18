package com.example.island

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.Locale

// lets Jarvis read the screen and tap, swipe and type for you. It only acts when you give a command.
class JarvisAccess : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccess? = null
        private val notifs = ArrayList<String>()

        // words Jarvis will never tap by himself. You do those yourself.
        private val blocked = listOf(
            "buy", "pay", "purchase", "place order", "order now", "checkout", "check out",
            "delete", "remove", "transfer", "send money", "subscribe", "install", "uninstall",
            "factory reset", "erase", "confirm payment", "withdraw"
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null || e.eventType != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return
        val txt = e.text.joinToString(" ") { it.toString() }.trim()
        if (txt.isEmpty()) return
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (x: Exception) {
            pkg
        }
        synchronized(notifs) {
            notifs.add(0, label + ": " + txt)
            while (notifs.size > 15) notifs.removeAt(notifs.size - 1)
        }
    }

    fun recentNotifications(): String {
        synchronized(notifs) {
            return notifs.joinToString("\n")
        }
    }

    // ---------- reading ----------

    fun screenText(): String {
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        collect(root, sb, 0)
        return sb.toString().take(6000)
    }

    private fun collect(n: AccessibilityNodeInfo?, sb: StringBuilder, depth: Int) {
        if (n == null || depth > 40 || sb.length > 6000) return
        if (n.isVisibleToUser && !n.isPassword) {
            val t = n.text?.toString()?.trim() ?: ""
            val d = n.contentDescription?.toString()?.trim() ?: ""
            if (t.isNotEmpty()) {
                sb.append(t).append('\n')
            } else if (d.isNotEmpty()) {
                sb.append(d).append('\n')
            }
        }
        for (i in 0 until n.childCount) collect(n.getChild(i), sb, depth + 1)
    }

    // takes a picture of the screen and hands it back as a small base64 jpeg, or null
    fun screenshotBase64(done: (String?) -> Unit) {
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    var out: String? = null
                    try {
                        val hw = result.hardwareBuffer
                        val hwBmp = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                        val soft0 = hwBmp?.copy(Bitmap.Config.ARGB_8888, false)
                        hw.close()
                        if (soft0 != null) {
                            val soft = soft0
                            val big = maxOf(soft.width, soft.height)
                            val scale = if (big > 1000) 1000f / big else 1f
                            val small = Bitmap.createScaledBitmap(
                                soft,
                                (soft.width * scale).toInt().coerceAtLeast(1),
                                (soft.height * scale).toInt().coerceAtLeast(1),
                                true
                            )
                            val bos = ByteArrayOutputStream()
                            small.compress(Bitmap.CompressFormat.JPEG, 65, bos)
                            out = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
                        }
                    } catch (x: Exception) {
                        out = null
                    }
                    done(out)
                }

                override fun onFailure(errorCode: Int) {
                    done(null)
                }
            })
        } catch (x: Exception) {
            done(null)
        }
    }

    // ---------- tapping ----------

    fun tapText(query: String): String? {
        val q = query.lowercase(Locale.ROOT).trim()
        if (q.isEmpty()) return "I didn't catch what to tap, sir."
        for (w in blocked) {
            if (q.contains(w)) return "I won't tap " + query + " for you, sir. That one is yours to press."
        }
        val root = rootInActiveWindow ?: return "I can't see the screen right now, sir."
        val node = findNode(root, q, 0) ?: return "I couldn't find " + query + " on the screen, sir."
        var c: AccessibilityNodeInfo? = node
        var depth = 0
        while (c != null && depth < 8) {
            if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return null
            c = c.parent
            depth++
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        tap(r.centerX().toFloat(), r.centerY().toFloat(), 1)
        return null
    }

    private fun findNode(n: AccessibilityNodeInfo?, q: String, depth: Int): AccessibilityNodeInfo? {
        if (n == null || depth > 40) return null
        if (n.isVisibleToUser && !n.isPassword) {
            val t = n.text?.toString()?.lowercase(Locale.ROOT) ?: ""
            val d = n.contentDescription?.toString()?.lowercase(Locale.ROOT) ?: ""
            if (t == q || d == q) return n
        }
        var loose: AccessibilityNodeInfo? = null
        for (i in 0 until n.childCount) {
            val f = findNode(n.getChild(i), q, depth + 1)
            if (f != null) return f
        }
        if (n.isVisibleToUser && !n.isPassword) {
            val t = n.text?.toString()?.lowercase(Locale.ROOT) ?: ""
            val d = n.contentDescription?.toString()?.lowercase(Locale.ROOT) ?: ""
            if (t.contains(q) || d.contains(q)) loose = n
        }
        return loose
    }

    fun typeText(text: String): String? {
        val root = rootInActiveWindow ?: return "I can't see the screen right now, sir."
        var node: AccessibilityNodeInfo? = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (node == null) node = firstEditable(root, 0)
        if (node == null) return "I don't see a place to type, sir."
        if (node.isPassword) return "That's a password box, sir. I won't type in it."
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return "I couldn't type that, sir."
        return null
    }

    private fun firstEditable(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (n == null || depth > 40) return null
        if (n.isEditable && n.isVisibleToUser) return n
        for (i in 0 until n.childCount) {
            val f = firstEditable(n.getChild(i), depth + 1)
            if (f != null) return f
        }
        return null
    }

    // ---------- gestures ----------

    private fun tap(x: Float, y: Float, times: Int) {
        val p = Path()
        p.moveTo(x, y)
        val b = GestureDescription.Builder()
        b.addStroke(GestureDescription.StrokeDescription(p, 0L, 40L))
        if (times > 1) b.addStroke(GestureDescription.StrokeDescription(p, 130L, 40L))
        dispatchGesture(b.build(), null, null)
    }

    fun doubleTapCenter() {
        val m = resources.displayMetrics
        tap(m.widthPixels / 2f, m.heightPixels / 2f, 2)
    }

    // direction is where your finger moves: up, down, left or right
    fun swipe(direction: String) {
        val m = resources.displayMetrics
        val w = m.widthPixels.toFloat()
        val h = m.heightPixels.toFloat()
        var x1 = w / 2f
        var y1 = h / 2f
        var x2 = x1
        var y2 = y1
        when (direction.lowercase(Locale.ROOT).trim()) {
            "up" -> {
                y1 = h * 0.75f
                y2 = h * 0.25f
            }
            "down" -> {
                y1 = h * 0.25f
                y2 = h * 0.75f
            }
            "left" -> {
                x1 = w * 0.8f
                x2 = w * 0.2f
            }
            "right" -> {
                x1 = w * 0.2f
                x2 = w * 0.8f
            }
            else -> return
        }
        val p = Path()
        p.moveTo(x1, y1)
        p.lineTo(x2, y2)
        val b = GestureDescription.Builder()
        b.addStroke(GestureDescription.StrokeDescription(p, 0L, 260L))
        dispatchGesture(b.build(), null, null)
    }

    // ---------- buttons ----------

    fun back() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun home() {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    fun recents() {
        performGlobalAction(GLOBAL_ACTION_RECENTS)
    }

    fun notificationsPanel() {
        performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    }

    fun quickSettings() {
        performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    }

    fun lockScreen() {
        performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
    }

    fun screenshotToGallery() {
        performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
    }
}
