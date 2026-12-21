package com.example.island

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// one section of the app (Chat, Look, Routines, Powers, Setup)
abstract class Page(val act: OrbActivity) {
    val ui: Ui get() = act.ui
    val prefs: SharedPreferences get() = act.prefs
    abstract val title: String
    abstract val code: String
    abstract fun build(): View
    open fun onShow() {}
    open fun onResume() {}
    open fun onBack(): Boolean = false
    open fun onHide() {}
    open fun onDestroy() {}
    var scroll: ScrollView? = null
    private var built: View? = null
    val view: View
        get() {
            val v = built ?: build()
            built = v
            return v
        }

    fun reset() {
        built = null
        scroll = null
    }
}

// The Jarvis app: a home dashboard with the big live orb, and glass tiles into each section
class OrbActivity : Activity() {
    lateinit var prefs: SharedPreferences
    lateinit var ui: Ui
    private lateinit var root: FrameLayout
    private lateinit var home: View
    private lateinit var section: FrameLayout
    lateinit var homeOrb: OrbView
    private lateinit var status: TextView
    private lateinit var statusSub: TextView
    private lateinit var setupTileSub: TextView
    private val tileSubs = HashMap<Int, TextView>()
    var assistant: Assistant? = null
    private var current = -1
    private var state = OrbState.IDLE

    lateinit var chat: ChatPage
    lateinit var look: LookPage
    lateinit var powers: PowersPage
    lateinit var setup: SetupPage
    lateinit var routines: RoutinesPage
    lateinit var wakeTest: WakeTestPage
    lateinit var debug: DebugPage

    // tab numbers kept from the old app: 0 chat, 1 look, 2 powers, 3 setup, 4 routines; new: 5 wake word test, 6 timing (hidden)
    private fun page(i: Int): Page = when (i) {
        0 -> chat
        1 -> look
        2 -> powers
        3 -> setup
        4 -> routines
        5 -> wakeTest
        else -> debug
    }

    fun ok(p: String): Boolean = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    fun open(i: Intent) {
        try {
            startActivity(i)
        } catch (e: Exception) {
            Toast.makeText(this, "I couldn't open that screen.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("orb", Context.MODE_PRIVATE)
        ui = Ui(this)
        Hud.accent = Hud.accentFrom(this)
        window.statusBarColor = Hud.BG
        window.navigationBarColor = Hud.BG
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        chat = ChatPage(this)
        look = LookPage(this)
        powers = PowersPage(this)
        setup = SetupPage(this)
        routines = RoutinesPage(this)
        wakeTest = WakeTestPage(this)
        debug = DebugPage(this)

        root = FrameLayout(this)
        setContentView(root)
        build()

        val a = Assistant(this) { s -> runOnUiThread { setState(s) } }
        a.onLevel = { lv -> runOnUiThread { homeOrb.level = lv; chat.setLevel(lv) } }
        a.onWord = { runOnUiThread { homeOrb.pulse(); chat.pulse() } }
        a.onLine = { who, t -> runOnUiThread { showLine(who, t) } }
        assistant = a

        homeOrb.popIn()
        rearmIfDeaf(intent)
        val start = intent?.getIntExtra("tab", -1) ?: -1
        if (start in 0..PAGES) openSection(start, null, false)
        else if (!Secrets.has(this, Secrets.GROQ)) openSection(3, null, false)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        rearmIfDeaf(intent)
        val t = intent?.getIntExtra("tab", -1) ?: -1
        if (t in 0..PAGES) openSection(t, null, false)
    }

    private fun build() {
        root.removeAllViews()
        root.addView(HudBackground(this), FrameLayout.LayoutParams(-1, -1))
        home = buildHome()
        root.addView(home, FrameLayout.LayoutParams(-1, -1))
        section = FrameLayout(this)
        section.visibility = View.GONE
        root.addView(section, FrameLayout.LayoutParams(-1, -1))
    }

    // the orb color changed: rebuild everything in the new color, keeping your place
    fun retheme() {
        Hud.accent = Hud.accentFrom(this)
        val keep = current
        val y = if (keep >= 0) page(keep).scroll?.scrollY ?: 0 else 0
        for (i in 0..PAGES) page(i).reset()
        build()
        applyLook(homeOrb, this)
        homeOrb.reveal = 1f
        if (keep >= 0) {
            current = -1
            openSection(keep, null, false)
            page(keep).scroll?.post { page(keep).scroll?.scrollTo(0, y) }
        }
        setState(state)
        refresh()
    }

    // ---------- home dashboard ----------

    private fun buildHome(): View {
        val col = ui.column()
        col.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(28))

        // top bar
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        val titles = ui.column()
        val name = ui.heading("J.A.R.V.I.S.", 24f)
        // hidden: hold the title to see how long each step of the last 20 requests took
        name.setOnLongClickListener {
            openSection(6, null, true)
            true
        }
        titles.addView(name)
        titles.addView(ui.mono("Just a rather very intelligent system", 9f, Hud.DIM))
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        val clock = ui.mono(SimpleDateFormat("h:mm a", Locale.US).format(Date()), 12f)
        clock.gravity = Gravity.END
        top.addView(clock)
        col.addView(top)

        // the hero orb
        homeOrb = OrbView(this)
        applyLook(homeOrb, this)
        homeOrb.setOnClickListener { talk() }
        homeOrb.setOnLongClickListener {
            popNow()
            true
        }
        val h = (resources.displayMetrics.heightPixels * 0.44f).toInt().coerceIn(ui.dp(280), ui.dp(460))
        col.addView(homeOrb, LinearLayout.LayoutParams(-1, h))

        status = ui.heading("Standing by", 15f)
        status.gravity = Gravity.CENTER
        col.addView(status, LinearLayout.LayoutParams(-1, -2))
        statusSub = ui.mono("Tap to talk  ·  drag to look around  ·  hold to pop up", 10f, Hud.DIM)
        statusSub.gravity = Gravity.CENTER
        statusSub.maxLines = 2
        statusSub.setPadding(0, ui.dp(6), 0, ui.dp(18))
        col.addView(statusSub, LinearLayout.LayoutParams(-1, -2))

        // the glass tiles
        val row1 = LinearLayout(this)
        row1.orientation = LinearLayout.HORIZONTAL
        row1.addView(tile(0, Glyph.CHAT, "Chat", "Type or talk"), LinearLayout.LayoutParams(0, ui.dp(118), 1f).apply { rightMargin = ui.dp(6) })
        row1.addView(tile(1, Glyph.EYE, "Look", "Orb and voice"), LinearLayout.LayoutParams(0, ui.dp(118), 1f).apply { leftMargin = ui.dp(6) })
        col.addView(row1)
        val row2 = LinearLayout(this)
        row2.orientation = LinearLayout.HORIZONTAL
        row2.setPadding(0, ui.dp(12), 0, 0)
        row2.addView(tile(4, Glyph.FLOW, "Routines", ""), LinearLayout.LayoutParams(0, ui.dp(118), 1f).apply { rightMargin = ui.dp(6) })
        row2.addView(tile(2, Glyph.BOLT, "Powers", "Launch and wake"), LinearLayout.LayoutParams(0, ui.dp(118), 1f).apply { leftMargin = ui.dp(6) })
        col.addView(row2)
        val s = tile(3, Glyph.GEAR, "Setup", "")
        col.addView(s, LinearLayout.LayoutParams(-1, ui.dp(92)).apply { topMargin = ui.dp(12) })
        setupTileSub = tileSubs[3]!!

        val sv = ScrollView(this)
        sv.isVerticalScrollBarEnabled = false
        sv.overScrollMode = View.OVER_SCROLL_NEVER
        sv.addView(col)
        return sv
    }

    private fun tile(index: Int, g: Glyph, title: String, sub: String): View {
        val t = HudButtonFrame(this)
        t.background = ui.glass(22f, true, true)
        t.isClickable = true
        val inner = ui.column()
        inner.setPadding(ui.dp(18), ui.dp(16), ui.dp(16), ui.dp(14))
        inner.addView(ui.icon(g, 26))
        val tt = ui.heading(title, 17f)
        tt.setPadding(0, ui.dp(10), 0, 0)
        inner.addView(tt)
        val st = ui.mono(sub, 9f, Hud.DIM)
        st.setPadding(0, ui.dp(3), 0, 0)
        inner.addView(st)
        tileSubs[index] = st
        t.addView(inner, FrameLayout.LayoutParams(-1, -1))
        t.setOnClickListener { openSection(index, t, true) }
        return t
    }

    // ---------- moving between home and the sections ----------

    fun openSection(i: Int, from: View?, animate: Boolean) {
        if (current == i) return
        if (current >= 0) page(current).onHide()
        val p = page(i)
        current = i
        section.removeAllViews()
        val frame = ui.column()
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(ui.dp(12), ui.dp(14), ui.dp(16), ui.dp(8))
        bar.addView(ui.iconButton(Glyph.BACK, 42) { back() })
        val tcol = ui.column()
        tcol.setPadding(ui.dp(14), 0, 0, 0)
        tcol.addView(ui.mono(p.code, 9f))
        tcol.addView(ui.heading(p.title, 22f))
        bar.addView(tcol, LinearLayout.LayoutParams(0, -2, 1f))
        frame.addView(bar)
        val v = p.view
        (v.parent as? ViewGroup)?.removeView(v)
        frame.addView(v, LinearLayout.LayoutParams(-1, 0, 1f))
        section.addView(frame, FrameLayout.LayoutParams(-1, -1))
        section.visibility = View.VISIBLE
        p.onShow()
        if (!animate) {
            home.visibility = View.GONE
            section.alpha = 1f
            section.translationY = 0f
            section.scaleX = 1f
            section.scaleY = 1f
            return
        }
        // grow out of the tile you tapped
        if (from != null) {
            val loc = IntArray(2)
            from.getLocationOnScreen(loc)
            section.pivotX = loc[0] + from.width / 2f
            section.pivotY = loc[1] + from.height / 2f
        }
        section.alpha = 0f
        section.scaleX = 0.88f
        section.scaleY = 0.88f
        section.translationY = ui.dpf(30f)
        section.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(340).setInterpolator(DecelerateInterpolator(2f)).start()
        home.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(260)
            .withEndAction { if (current >= 0) home.visibility = View.GONE }.start()
    }

    fun goHome() {
        if (current < 0) return
        page(current).onHide()
        current = -1
        home.visibility = View.VISIBLE
        home.alpha = 0f
        home.scaleX = 0.94f
        home.scaleY = 0.94f
        home.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(DecelerateInterpolator(2f)).start()
        section.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).translationY(ui.dpf(30f)).setDuration(240)
            .withEndAction {
                if (current < 0) {
                    section.visibility = View.GONE
                    section.removeAllViews()
                }
            }.start()
        homeOrb.invalidate()
        refresh()
    }

    private fun back() {
        if (current >= 0 && page(current).onBack()) return
        goHome()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (current >= 0) back() else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    // ---------- talking ----------

    fun talk() {
        if (!ok(Manifest.permission.RECORD_AUDIO)) {
            openSection(3, null, true)
            Toast.makeText(this, "Allow the microphone first.", Toast.LENGTH_LONG).show()
            return
        }
        assistant?.tap()
    }

    fun popNow() {
        if (!Settings.canDrawOverlays(this)) {
            openSection(3, null, true)
            return
        }
        val svc = JarvisService.instance
        if (svc != null) svc.orb.show(false) else JarvisService.start(this, true)
    }

    private fun setState(s: OrbState) {
        state = s
        homeOrb.state = s
        chat.setState(s)
        status.text = when (s) {
            OrbState.LISTENING -> "LISTENING"
            OrbState.THINKING -> "THINKING"
            OrbState.SPEAKING -> "SPEAKING"
            OrbState.IDLE -> "STANDING BY"
        }
        if (s == OrbState.IDLE) statusSub.text = "TAP TO TALK  ·  DRAG TO LOOK AROUND  ·  HOLD TO POP UP"
    }

    private fun showLine(who: String, t: String) {
        chat.showLine(who, t)
        if (current < 0) {
            statusSub.text = when (who) {
                "live" -> t.uppercase(Locale.US)
                "you" -> "\u201C" + t.uppercase(Locale.US) + "\u201D"
                else -> t.uppercase(Locale.US)
            }
        }
    }

    // ---------- lifecycle ----------

    override fun onResume() {
        super.onResume()
        // the wake word pauses while the app is open so the two don't fight over the mic
        WakeBus.orbActive = true
        assistant?.speakOut = prefs.getBoolean("speak_chat", true)
        if (prefs.getBoolean("service_on", true) && Settings.canDrawOverlays(this) && JarvisService.instance == null) {
            JarvisService.start(this, false)
        }
        if (prefs.getBoolean("wake_on", false) && !WakeBus.running && ok(Manifest.permission.RECORD_AUDIO)) {
            try {
                startForegroundService(Intent(this, WakeService::class.java))
            } catch (e: Exception) {
            }
        }
        if (current >= 0) page(current).onResume()
        refresh()
    }

    // Android restarted the wake service in the background, where its microphone only hears silence.
    // Now that the app is in front, restart it so the mic works again.
    private fun rearmIfDeaf(i: Intent?) {
        val asked = i?.getBooleanExtra("rearm", false) == true
        if (!asked && !WakeEngine.micSilent && !WakeBus.restartedInBackground) return
        if (!WakeBus.running || !ok(Manifest.permission.RECORD_AUDIO)) return
        WakeBus.restartedInBackground = false
        try {
            stopService(Intent(this, WakeService::class.java))
            window.decorView.postDelayed({
                try {
                    startForegroundService(Intent(this, WakeService::class.java))
                } catch (e: Exception) {
                }
            }, 600)
        } catch (e: Exception) {
        }
    }

    override fun onPause() {
        super.onPause()
        if (current >= 0) page(current).onHide()
        assistant?.stop()
        WakeBus.orbActive = false
    }

    override fun onDestroy() {
        assistant?.shutdown()
        for (i in 0..PAGES) page(i).onDestroy()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
        if (current >= 0) page(current).onResume()
    }

    // what still needs doing, for the Setup tile
    fun missing(): Int {
        var n = 0
        if (!Secrets.has(this, Secrets.GROQ)) n++
        if (!ok(Manifest.permission.RECORD_AUDIO)) n++
        if (!Settings.canDrawOverlays(this)) n++
        if (JarvisAccess.instance == null) n++
        return n
    }

    fun refresh() {
        if (!::setupTileSub.isInitialized) return
        val n = missing()
        setupTileSub.text = if (n == 0) "ALL SYSTEMS ONLINE" else "$n ITEM" + (if (n == 1) "" else "S") + " NEED YOU"
        setupTileSub.setTextColor(if (n == 0) Hud.GOOD else Hud.WARN)
        val r = Routines.load(this).size
        tileSubs[4]?.text = if (r == 0) "BUILD YOUR OWN" else "$r SAVED"
        val bat = try {
            (getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        } catch (e: Exception) {
            -1
        }
        tileSubs[2]?.text = (if (WakeBus.running) "WAKE WORD ON" else "WAKE WORD OFF") + (if (bat > 0) "  ·  PWR $bat%" else "")
        tileSubs[0]?.text = "TYPE OR TALK"
        tileSubs[1]?.text = "ORB AND VOICE"
    }

    fun toast(t: String) {
        Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    }

    // ---------- settings backup ----------

    fun backupSettings() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, "jarvis-settings.json")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_BACKUP)
        } catch (e: Exception) {
            toast("No file picker found.")
        }
    }

    fun restoreSettings() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_RESTORE)
        } catch (e: Exception) {
            toast("No file picker found.")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQ_BACKUP -> toast(if (SettingsBackup.write(this, uri)) "Settings saved." else "Couldn't save settings.")
            REQ_RESTORE -> {
                val n = SettingsBackup.read(this, uri)
                if (n < 0) toast("That isn't a Jarvis settings file.") else {
                    toast("Restored $n settings.")
                    JarvisService.instance?.refreshBubble()
                    retheme()
                }
            }
        }
    }

    companion object {
        const val PAGES = 6
        private const val REQ_BACKUP = 41
        private const val REQ_RESTORE = 42
    }
}

// a frame that shrinks a touch when pressed, used for the home tiles
class HudButtonFrame(context: Context) : FrameLayout(context) {
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start()
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        return super.onTouchEvent(e)
    }
}
