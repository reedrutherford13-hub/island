package com.example.island

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import java.util.Locale

// small shared notes between the wake word service and the assistant
object WakeBus {
    @Volatile var running = false
    @Volatile var orbActive = false
    @Volatile var holdUntil = 0L
    @Volatile var pendingCommand = ""
}

// listens for the name "Jarvis" and opens the orb
class WakeService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var listening = false
    private var startedAt = 0L
    private var resumeAt = 0L
    private var fails = 0
    private var muted = false
    private val names = listOf("jarvis", "jarvas", "jervis", "jarvus", "gervas")

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        goForeground()
        mute(false)
        if (!WakeBus.running) {
            WakeBus.running = true
            h.post(loop)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        WakeBus.running = false
        h.removeCallbacksAndMessages(null)
        killRec()
        mute(false)
        super.onDestroy()
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!WakeBus.running) return
            val now = System.currentTimeMillis()
            val busy = WakeBus.orbActive || now < WakeBus.holdUntil
            if (busy) {
                killRec()
                mute(false)
            } else {
                if (muted && isMusicPlaying()) mute(false)
                if (listening && now - startedAt > 15000L) {
                    killRec()
                } else if (!listening && now >= resumeAt) {
                    mute(true)
                    startRec()
                }
            }
            h.postDelayed(this, 300)
        }
    }

    private fun isMusicPlaying(): Boolean {
        return try {
            (getSystemService(AUDIO_SERVICE) as AudioManager).isMusicActive
        } catch (e: Exception) {
            false
        }
    }

    // hides the little start-up beep of the speech recognizer while it listens for the name
    private fun mute(on: Boolean) {
        if (on == muted) return
        if (on && isMusicPlaying()) return
        muted = on
        try {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            val dir = if (on) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            for (st in intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM)) {
                try {
                    am.adjustStreamVolume(st, dir, 0)
                } catch (e: Exception) {
                }
            }
        } catch (e: Exception) {
        }
    }

    private fun goForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("wake", "Jarvis listening", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, "wake")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Jarvis is listening for his name")
            .setContentText("Say Jarvis, sir. Turn this off in the Island app with the orb icon.")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(2, n)
        }
    }

    private fun killRec() {
        val r = rec
        rec = null
        listening = false
        if (r != null) {
            try {
                r.cancel()
            } catch (e: Exception) {
            }
            try {
                r.destroy()
            } catch (e: Exception) {
            }
        }
    }

    private fun startRec() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            resumeAt = System.currentTimeMillis() + 10000L
            return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        rec = r
        listening = true
        startedAt = System.currentTimeMillis()
        var done = false
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {}

            override fun onError(error: Int) {
                if (done) return
                done = true
                // 6 = heard nothing, 7 = no match. Those are normal.
                val bad = error != 6 && error != 7
                finish(r, bad)
            }

            override fun onResults(results: Bundle?) {
                if (done) return
                done = true
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                finish(r, false)
                if (list != null) heard(list)
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        r.startListening(i)
    }

    private fun finish(r: SpeechRecognizer, bad: Boolean) {
        if (bad) {
            fails++
            resumeAt = System.currentTimeMillis() + minOf(fails, 6) * 1000L
        } else {
            fails = 0
            resumeAt = System.currentTimeMillis() + 100L
        }
        h.post {
            if (rec === r) {
                rec = null
                listening = false
            }
            try {
                r.cancel()
            } catch (e: Exception) {
            }
            try {
                r.destroy()
            } catch (e: Exception) {
            }
        }
    }

    private fun heard(list: List<String>) {
        for (t in list) {
            val low = t.lowercase(Locale.ROOT)
            for (n in names) {
                val idx = low.indexOf(n)
                if (idx >= 0) {
                    val from = minOf(t.length, idx + n.length)
                    val cmd = t.substring(from).trim().trimStart(',', '.', '!', '?', ' ')
                    wakeUp(cmd)
                    return
                }
            }
        }
    }

    private fun wakeUp(cmd: String) {
        val svc = IslandService.instance
        if (svc == null) {
            try {
                Toast.makeText(this, "Start the island first, sir.", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
            }
            resumeAt = System.currentTimeMillis() + 5000L
            return
        }
        mute(false)
        WakeBus.pendingCommand = cmd
        WakeBus.holdUntil = System.currentTimeMillis() + 20000L
        svc.orbOverlay.show(true)
    }
}
