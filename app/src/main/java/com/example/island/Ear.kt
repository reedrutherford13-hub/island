package com.example.island

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.media.AudioFormat
import android.os.ParcelFileDescriptor
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

// silences the speech recognizer's start-up ding by muting media and system sounds while it listens
object Hush {
    private var muted = false

    private fun am(c: Context): AudioManager = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun mute(c: Context) {
        if (muted) return
        try {
            val a = am(c)
            if (a.isMusicActive) return
            muted = true
            for (st in intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM)) {
                try {
                    a.adjustStreamVolume(st, AudioManager.ADJUST_MUTE, 0)
                } catch (e: Exception) {
                }
            }
        } catch (e: Exception) {
        }
    }

    fun unmute(c: Context) {
        if (!muted) return
        muted = false
        try {
            val a = am(c)
            for (st in intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM)) {
                try {
                    a.adjustStreamVolume(st, AudioManager.ADJUST_UNMUTE, 0)
                } catch (e: Exception) {
                }
            }
        } catch (e: Exception) {
        }
    }

    // if a video or song starts while muted, give the sound back
    fun check(c: Context) {
        if (!muted) return
        try {
            if (am(c).isMusicActive) unmute(c)
        } catch (e: Exception) {
        }
    }
}

// finds the name "Jarvis" in what the recognizer heard, including common mishearings
object WakeWords {
    private val strict = setOf("jarvis", "jarvas", "jervis", "jarvus", "javis", "jarviss", "jarvi", "jarves", "jarvys", "jarvis's")
    private val normal = setOf(
        "garvis", "gervis", "jarbis", "jarvish", "jardis", "jarvies", "charvis", "jervais", "jarvice",
        "jervas", "jarviz", "jaavis", "jarrvis", "jarvisa", "javis's", "jarvie", "jarbas", "jervice", "chavis"
    )
    private val loose = setOf("travis", "davis", "jarvik", "java", "jarred", "service", "jobs", "jervois", "harvest")
    private val pairs = setOf("jarvis", "jarvice", "jarviz", "jarvies", "jervis", "javis")

    private fun edit1(a: String, b: String): Boolean {
        if (a == b) return true
        val la = a.length
        val lb = b.length
        if (kotlin.math.abs(la - lb) > 1) return false
        var i = 0
        var j = 0
        var diff = 0
        while (i < la && j < lb) {
            if (a[i] == b[j]) {
                i++
                j++
            } else {
                diff++
                if (diff > 1) return false
                if (la > lb) i++ else if (lb > la) j++ else {
                    i++
                    j++
                }
            }
        }
        return diff + (la - i) + (lb - j) <= 1
    }

    private fun isName(w: String, sens: Int): Boolean {
        if (w in strict) return true
        if (sens >= 1) {
            if (w in normal) return true
            if (w.length in 5..7 && (w[0] == 'j' || w[0] == 'g') && edit1(w, "jarvis")) return true
        }
        if (sens >= 2 && w in loose) return true
        return false
    }

    // returns where the command starts in the original text, or -1 if the name isn't there.
    // sens: 0 strict, 1 normal, 2 loose
    fun find(text: String, sens: Int): Int {
        val low = text.lowercase(Locale.ROOT)
        val m = Regex("[a-z']+").findAll(low).toList()
        for ((k, w) in m.withIndex()) {
            val word = w.value.trim('\'')
            if (isName(word, sens)) return w.range.last + 1
            // "jar vis" heard as two words
            if (sens >= 1 && k + 1 < m.size) {
                val joined = word + m[k + 1].value
                if (joined in pairs) return m[k + 1].range.last + 1
            }
        }
        return -1
    }

    fun commandAfter(text: String, sens: Int): String? {
        val at = find(text, sens)
        if (at < 0) return null
        return text.substring(minOf(at, text.length)).trim().trimStart(',', '.', '!', '?', ':', ' ').trim()
    }

    // strips "Jarvis," from the front of a command heard during a conversation
    fun stripLeading(text: String): String {
        val t = text.trim()
        val at = find(t, 1)
        if (at < 0) return t
        val before = t.substring(0, Regex("[A-Za-z']+").findAll(t).firstOrNull { it.range.last + 1 >= at }?.range?.first ?: 0)
        val lead = before.lowercase(Locale.ROOT).replace(Regex("[^a-z ]"), "").trim()
        if (lead.isEmpty() || lead == "hey" || lead == "ok" || lead == "okay" || lead == "hi" || lead == "yo") {
            return t.substring(minOf(at, t.length)).trim().trimStart(',', '.', '!', '?', ':', ' ').trim()
        }
        return t
    }
}

// one listening session with the phone's speech recognizer
class Ear(private val ctx: Context) {
    companion object {
        @Volatile var onDeviceBroken = false
        // the phone's recognizer refused audio handed to it by Jarvis (remembered in settings)
        @Volatile var pipeBroken: Boolean? = null

        fun pipeOk(c: Context): Boolean {
            if (Build.VERSION.SDK_INT < 33) return false
            val b = pipeBroken ?: c.getSharedPreferences("orb", Context.MODE_PRIVATE).getBoolean("pipe_broken", false)
            pipeBroken = b
            return !b
        }

        fun markPipeBroken(c: Context) {
            pipeBroken = true
            c.getSharedPreferences("orb", Context.MODE_PRIVATE).edit().putBoolean("pipe_broken", true).apply()
        }

        fun onDeviceAvailable(c: Context): Boolean {
            if (Build.VERSION.SDK_INT < 31 || onDeviceBroken) return false
            return try {
                SpeechRecognizer.isOnDeviceRecognitionAvailable(c)
            } catch (e: Exception) {
                false
            }
        }
    }

    private val h = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var session = 0
    private var done = true
    private var lastPartial = ""
    private var startedAt = 0L

    var silenceMs = 1300L
    var useOnDevice = false
    var mute = true
    var preferOffline = false
    var maxResults = 5
    var maxMs = 20000L
    // hand the recognizer the wake engine's audio, starting this many ms back, instead of opening the mic again.
    // 0 = normal mic. Keeps the words said right after "Jarvis".
    var feedBackMs = 0
    // true while this session is getting its audio from the wake engine
    var piped = false
        private set
    private var pipeOut: ParcelFileDescriptor.AutoCloseOutputStream? = null
    private var pipeSink: ((ShortArray, Int) -> Unit)? = null
    private var pipeQueue: LinkedBlockingQueue<ByteArray>? = null
    private var heldMic = false
    private var gotSpeech = false

    var onReady: (() -> Unit)? = null
    var onLevel: ((Float) -> Unit)? = null
    var onPartial: ((String) -> Unit)? = null
    var onFinal: ((List<String>) -> Unit)? = null
    var onFail: ((Int, String) -> Unit)? = null
    var onSpeechEnd: (() -> Unit)? = null

    val active: Boolean get() = !done
    val usingOnDevice: Boolean get() = useOnDevice && onDeviceAvailable(ctx)

    private val endpoint = Runnable {
        // he stopped talking for long enough: ask for the final words now
        if (!done) {
            onSpeechEnd?.invoke()
            try {
                rec?.stopListening()
            } catch (e: Exception) {
            }
        }
    }

    private val tooLong = Runnable {
        if (!done) {
            try {
                rec?.stopListening()
            } catch (e: Exception) {
            }
        }
    }

    fun start(): Boolean {
        cancel()
        if (!SpeechRecognizer.isRecognitionAvailable(ctx) && !onDeviceAvailable(ctx)) return false
        val my = ++session
        done = false
        lastPartial = ""
        startedAt = System.currentTimeMillis()
        val onDevice = usingOnDevice
        val r = try {
            if (onDevice && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
            else SpeechRecognizer.createSpeechRecognizer(ctx)
        } catch (e: Exception) {
            done = true
            return false
        }
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (my == session) onReady?.invoke()
            }

            override fun onBeginningOfSpeech() {
                gotSpeech = true
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (my == session) onLevel?.invoke(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (my == session) {
                    onLevel?.invoke(0f)
                    onSpeechEnd?.invoke()
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (my != session || done) return
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!p.isNullOrBlank() && p != lastPartial) {
                    lastPartial = p
                    onPartial?.invoke(p)
                    h.removeCallbacks(endpoint)
                    h.postDelayed(endpoint, silenceMs)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                if (my != session || done) return
                // on-device hearing without the language pack: fall back to normal hearing
                if (onDevice && (error == 12 || error == 13)) onDeviceBroken = true
                // it wouldn't take our audio: remember that and use the normal mic from now on
                if (piped && !gotSpeech && lastPartial.isBlank() &&
                    (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_AUDIO || error == 12 || error == 13 ||
                        System.currentTimeMillis() - startedAt < 1500L)
                ) markPipeBroken(ctx)
                finish()
                onFail?.invoke(error, lastPartial)
            }

            override fun onResults(results: Bundle?) {
                if (my != session || done) return
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.filter { it.isNotBlank() } ?: emptyList()
                finish()
                if (list.isEmpty() && lastPartial.isBlank()) {
                    onFail?.invoke(SpeechRecognizer.ERROR_NO_MATCH, "")
                } else if (list.isEmpty()) {
                    onFinal?.invoke(listOf(lastPartial))
                } else {
                    onFinal?.invoke(list)
                }
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, maxResults)
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, silenceMs)
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, silenceMs)
        if (preferOffline) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        gotSpeech = false
        piped = false
        var readEnd: ParcelFileDescriptor? = null
        if (feedBackMs > 0 && WakeEngine.running && pipeOk(ctx)) {
            try {
                val p = ParcelFileDescriptor.createPipe()
                readEnd = p[0]
                startPipe(p[1])
                i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, p[0])
                i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                i.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, WakeEngine.RATE)
                piped = true
            } catch (e: Exception) {
                stopPipe()
                readEnd = null
            }
        }
        if (!piped && WakeEngine.running) {
            // the recognizer opens the mic itself: the wake engine steps aside until it's done
            WakeEngine.holdMic(true)
            heldMic = true
        }
        if (mute && !onDevice && !piped) Hush.mute(ctx)
        try {
            r.startListening(i)
        } catch (e: Exception) {
            finish()
            return false
        } finally {
            try {
                readEnd?.close()
            } catch (e: Exception) {
            }
        }
        h.postDelayed(tooLong, maxMs)
        return true
    }

    // feeds the recognizer: first the last moments of audio (so "Jarvis, what's..." keeps its words), then live audio
    private fun startPipe(write: ParcelFileDescriptor) {
        val out = ParcelFileDescriptor.AutoCloseOutputStream(write)
        val q = LinkedBlockingQueue<ByteArray>()
        pipeOut = out
        pipeQueue = q
        val back = WakeEngine.recent(feedBackMs)
        q.put(toBytes(back, back.size))
        val sink: (ShortArray, Int) -> Unit = { b, n -> q.offer(toBytes(b, n)) }
        pipeSink = sink
        WakeEngine.sinks.add(sink)
        Thread({
            try {
                while (true) {
                    val chunk = q.poll(2, TimeUnit.SECONDS) ?: continue
                    if (chunk.isEmpty()) break
                    out.write(chunk)
                }
            } catch (e: Exception) {
            }
            try {
                out.close()
            } catch (e: Exception) {
            }
        }, "jarvis-pipe").start()
    }

    private fun toBytes(s: ShortArray, n: Int): ByteArray {
        val b = ByteArray(n * 2)
        for (i in 0 until n) {
            b[i * 2] = (s[i].toInt() and 0xff).toByte()
            b[i * 2 + 1] = ((s[i].toInt() shr 8) and 0xff).toByte()
        }
        return b
    }

    private fun stopPipe() {
        pipeSink?.let { WakeEngine.sinks.remove(it) }
        pipeSink = null
        pipeQueue?.offer(ByteArray(0))
        pipeQueue = null
        pipeOut = null
    }

    private fun finish() {
        done = true
        stopPipe()
        if (heldMic) {
            heldMic = false
            WakeEngine.holdMic(false)
        }
        h.removeCallbacks(endpoint)
        h.removeCallbacks(tooLong)
        val r = rec
        rec = null
        if (mute) Hush.unmute(ctx)
        if (r != null) {
            h.post {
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
    }

    // ask for the words heard so far
    fun stop() {
        if (done) return
        try {
            rec?.stopListening()
        } catch (e: Exception) {
        }
    }

    // drop everything, no callbacks
    fun cancel() {
        session++
        if (!done) finish()
        done = true
    }

    fun heardSoFar(): String = lastPartial
}
