package com.example.island

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.SpeechRecognizer
import android.app.PendingIntent

// small shared notes between the wake word service, the orb and the assistant
object WakeBus {
    @Volatile var running = false
    @Volatile var orbActive = false
    @Volatile var holdUntil = 0L
    @Volatile var pendingCommand = ""
    @Volatile var announce = ""
    @Volatile var announceKind = ""
    @Volatile var paused = false
    // elapsedRealtime when the wake word was heard, 0 if the orb was opened another way
    @Volatile var wakeAt = 0L
    // the wake came from the on-device engine, so its audio can be handed to the recognizer
    @Volatile var fromEngine = false
    @Volatile var restartedInBackground = false
}

// listens for "Jarvis" while the screen is on, pauses when it turns off.
// Also watches the battery so Jarvis can warn you when it runs low.
class WakeService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private var ear: Ear? = null
    private var listening = false
    private var startedAt = 0L
    private var resumeAt = 0L
    private var fails = 0
    private var screenOn = true
    private var registered = false

    private val prefs by lazy { getSharedPreferences("orb", Context.MODE_PRIVATE) }
    private var engineMode = false
    private var warnedSilent = false
    private val onHit: (WakeHit) -> Unit = { hit -> h.post { heardWakeWord(hit) } }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    stopEar()
                    Hush.unmute(c)
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    if (!screenOn) resumeAt = System.currentTimeMillis() + 700L
                    screenOn = true
                }
            }
        }
    }

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level < 0 || scale <= 0) return
            val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            Proactive.onBattery(c, level * 100 / scale, charging)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        Timing.init(this)
        goForeground()
        // i == null means Android restarted us in the background after killing us. A microphone service
        // started that way only hears silence, so watch for it and ask sir to tap to fix it.
        WakeBus.restartedInBackground = i == null
        if (!registered) {
            registered = true
            val sf = IntentFilter()
            sf.addAction(Intent.ACTION_SCREEN_OFF)
            sf.addAction(Intent.ACTION_SCREEN_ON)
            sf.addAction(Intent.ACTION_USER_PRESENT)
            registerReceiver(screen, sf)
            registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }
        screenOn = Proactive.screenOn(this)
        if (!WakeBus.running) {
            WakeBus.running = true
            h.post(loop)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        WakeBus.running = false
        WakeBus.paused = false
        h.removeCallbacksAndMessages(null)
        stopEar()
        stopEngine()
        if (registered) {
            try {
                unregisterReceiver(screen)
            } catch (e: Exception) {
            }
            try {
                unregisterReceiver(battery)
            } catch (e: Exception) {
            }
            registered = false
        }
        Hush.unmute(this)
        super.onDestroy()
    }

    // somebody else is using the mic (voice note, video call): stay out of the way
    private fun micBusy(): Boolean = try {
        // 1999 is the phone's own hotword listener (like Bixby), which is always on
        (getSystemService(AUDIO_SERVICE) as AudioManager).activeRecordingConfigurations.any { it.clientAudioSource != 1999 }
    } catch (e: Exception) {
        false
    }

    private fun startEngine(): Boolean {
        if (!WakeEngine.available(this)) return false
        if (!WakeEngine.listeners.contains(onHit)) WakeEngine.listeners.add(onHit)
        return WakeEngine.start(this)
    }

    private fun stopEngine() {
        WakeEngine.listeners.remove(onHit)
        if (WakeEngine.running) WakeEngine.stop()
    }

    // the on-device engine heard "Jarvis" or "Hey Jarvis"
    private fun heardWakeWord(hit: WakeHit) {
        val svc = JarvisService.instance
        if (svc != null && svc.orb.isOpen) {
            // the orb is already up: this is sir talking over him or calling him again
            svc.orb.wakeWordAgain()
            return
        }
        if (WakeBus.orbActive && svc?.orb?.isOpen != true) return // the Jarvis app is open and handles its own listening
        if (Proactive.inCall(this)) return
        WakeBus.wakeAt = hit.at
        WakeBus.fromEngine = true
        WakeBus.pendingCommand = ""
        WakeBus.holdUntil = System.currentTimeMillis() + 20000L
        if (svc != null) svc.orb.show(true) else JarvisService.start(this, true)
    }

    private fun warnSilent() {
        if (warnedSilent) return
        warnedSilent = true
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("wake_fix", "Jarvis hearing problems", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(
                this, 7, Intent(this, OrbActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("rearm", true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = Notification.Builder(this, "wake_fix")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Jarvis can't hear you")
                .setContentText("Android restarted him in the background, so the mic is silent. Tap to fix.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(8, n)
        } catch (e: Exception) {
        }
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!WakeBus.running) return
            val now = System.currentTimeMillis()
            // ----- on-device engine: one stream, no gaps -----
            if (WakeEngine.available(this@WakeService)) {
                if (!engineMode) {
                    engineMode = true
                    stopEar()
                }
                val off = !screenOn || Proactive.inCall(this@WakeService)
                WakeBus.paused = !screenOn
                if (off) {
                    if (WakeEngine.running) stopEngine()
                } else if (!WakeEngine.running) {
                    startEngine()
                }
                if (WakeEngine.running && WakeEngine.micSilent) warnSilent() else if (!WakeEngine.micSilent) warnedSilent = false
                h.postDelayed(this, 400)
                return
            }
            if (engineMode) {
                engineMode = false
                stopEngine()
            }
            val busy = WakeBus.orbActive || now < WakeBus.holdUntil || !screenOn || Proactive.inCall(this@WakeService)
            WakeBus.paused = !screenOn
            if (busy) {
                if (listening) stopEar()
            } else {
                Hush.check(this@WakeService)
                if (listening && now - startedAt > 30000L) {
                    stopEar()
                    resumeAt = now + 150L
                } else if (!listening && now >= resumeAt) {
                    if (micBusy()) resumeAt = now + 3000L else startEar()
                }
            }
            h.postDelayed(this, 350)
        }
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("wake", "Jarvis listening", NotificationManager.IMPORTANCE_MIN))
        val n = Notification.Builder(this, "wake")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis is listening for his name")
            .setContentText("Only while the screen is on. Turn it off in Jarvis > Powers.")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(3, n)
        }
    }

    private fun stopEar() {
        ear?.cancel()
        ear = null
        listening = false
    }

    private fun sens(): Int = prefs.getInt("sens", 1)

    private fun startEar() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return
        }
        val e = Ear(this)
        e.useOnDevice = prefs.getBoolean("ondevice_wake", true)
        // the on-device listener makes no start-up ding, so it needs no muting
        e.mute = !e.usingOnDevice
        e.preferOffline = true
        e.silenceMs = prefs.getInt("pause_ms", 1300).toLong()
        e.maxResults = 5
        e.maxMs = 28000L
        e.onPartial = null
        e.onFinal = { list ->
            listening = false
            ear = null
            fails = 0
            resumeAt = System.currentTimeMillis() + 120L
            check(list)
        }
        e.onFail = { code, partial ->
            listening = false
            ear = null
            if (partial.isNotBlank() && WakeWords.find(partial, sens()) >= 0) {
                fails = 0
                resumeAt = System.currentTimeMillis() + 120L
                check(listOf(partial))
            } else if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                // heard nothing, normal: go again right away
                fails = 0
                resumeAt = System.currentTimeMillis() + 120L
            } else {
                // busy or broken: back off a little more each time
                fails++
                resumeAt = System.currentTimeMillis() + minOf(fails, 8) * 900L
            }
        }
        ear = e
        listening = true
        startedAt = System.currentTimeMillis()
        if (!e.start()) {
            listening = false
            ear = null
            fails++
            resumeAt = System.currentTimeMillis() + 8000L
        }
    }

    private fun check(list: List<String>) {
        val s = sens()
        for (t in list.take(5)) {
            val cmd = WakeWords.commandAfter(t, s) ?: continue
            wakeUp(cmd)
            return
        }
    }

    private fun wakeUp(cmd: String) {
        WakeBus.wakeAt = Timing.now()
        Hush.unmute(this)
        WakeBus.pendingCommand = cmd
        WakeBus.holdUntil = System.currentTimeMillis() + 20000L
        val svc = JarvisService.instance
        if (svc != null) {
            if (svc.orb.isOpen) {
                // already open: the orb's own listener takes it from here
                return
            }
            svc.orb.show(true)
        } else {
            JarvisService.start(this, true)
        }
    }
}
