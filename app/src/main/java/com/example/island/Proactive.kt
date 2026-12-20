package com.example.island

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.PowerManager
import android.provider.Settings

// things Jarvis says without being asked. He stays silent when Do Not Disturb is on.
object Proactive {
    private var lastBatteryWarn = 101

    fun dndOn(c: Context): Boolean = try {
        val f = c.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        f != NotificationManager.INTERRUPTION_FILTER_ALL && f != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    } catch (e: Exception) {
        false
    }

    fun screenOn(c: Context): Boolean = try {
        (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
    } catch (e: Exception) {
        true
    }

    fun inCall(c: Context): Boolean = try {
        val m = (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
        m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION || m == AudioManager.MODE_RINGTONE
    } catch (e: Exception) {
        false
    }

    private fun prefs(c: Context) = c.getSharedPreferences("orb", Context.MODE_PRIVATE)

    // opens the orb and has him say something. Returns false if he must stay quiet.
    fun announce(c: Context, kind: String, text: String, needScreen: Boolean): Boolean {
        if (dndOn(c) || inCall(c)) return false
        if (needScreen && !screenOn(c)) return false
        if (WakeBus.orbActive) return false
        if (!Settings.canDrawOverlays(c)) return false
        WakeBus.announce = text
        WakeBus.announceKind = kind
        WakeBus.pendingCommand = ""
        WakeBus.holdUntil = System.currentTimeMillis() + 20000L
        val svc = JarvisService.instance
        if (svc != null) svc.orb.show(true) else JarvisService.start(c, true)
        return true
    }

    fun onNewText(c: Context, from: String, body: String, pkg: String) {
        prefs(c).edit()
            .putString("last_from", from)
            .putString("last_body", body.take(1000))
            .putString("last_pkg", pkg)
            .putLong("last_at", System.currentTimeMillis())
            .apply()
        if (!prefs(c).getBoolean("pro_texts", true)) return
        // sir is already looking at that chat
        val front = try {
            JarvisAccess.instance?.rootInActiveWindow?.packageName?.toString() ?: ""
        } catch (e: Exception) {
            ""
        }
        if (front == pkg) return
        announce(c, "text", "New message from $from, sir. Shall I read it?", true)
    }

    fun onBattery(c: Context, pct: Int, charging: Boolean) {
        if (charging) {
            lastBatteryWarn = 101
            return
        }
        if (!prefs(c).getBoolean("pro_battery", true)) return
        val mark = when {
            pct <= 5 -> 5
            pct <= 10 -> 10
            pct <= 20 -> 20
            else -> return
        }
        if (mark >= lastBatteryWarn) return
        val words = when (mark) {
            5 -> "Sir, the battery is at $pct percent. We're running on fumes."
            10 -> "Battery is down to $pct percent, sir. I'd find a charger."
            else -> "Battery is at $pct percent, sir. You may want to charge soon."
        }
        if (announce(c, "battery", words, true)) lastBatteryWarn = mark
    }
}

// fires when a reminder is due: a silent notification, and Jarvis says it if he may speak
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val text = i.getStringExtra("text") ?: "you asked me to remind you"
        try {
            val nm = c.getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel("reminders", "Jarvis reminders", NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            nm.createNotificationChannel(ch)
            val n = Notification.Builder(c, "reminders")
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("Reminder")
                .setContentText(text)
                .setAutoCancel(true)
                .build()
            nm.notify((System.currentTimeMillis() % 100000).toInt(), n)
        } catch (e: Exception) {
        }
        Proactive.announce(c, "reminder", "Sir, a reminder: $text.", false)
    }
}
