package com.example.island

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

// Jarvis's voice: the phone's own text-to-speech, tuned to a calm British male.
// Long replies are split into sentences so the first one starts right away.
class Voice(context: Context) {
    companion object {
        // Google's British male voices, best first
        private val BRITISH_MALE = listOf("en-gb-x-rjs", "en-gb-x-gbd", "en-gb-x-gbb")
        private val BRITISH_FEMALE = listOf("en-gb-x-gba", "en-gb-x-gbc", "en-gb-x-gbg")
        private val OTHER_MALE = listOf("en-us-x-iom", "en-us-x-iol", "en-us-x-tpd", "en-au-x-aub", "en-au-x-aud")

        fun isMale(v: android.speech.tts.Voice): Boolean {
            val n = v.name.lowercase(Locale.ROOT)
            if (BRITISH_MALE.any { n.contains(it) } || OTHER_MALE.any { n.contains(it) }) return true
            if (BRITISH_FEMALE.any { n.contains(it) }) return false
            return n.contains("male") && !n.contains("female")
        }

        fun isBritish(v: android.speech.tts.Voice): Boolean =
            v.locale.language == "en" && (v.locale.country == "GB" || v.name.lowercase(Locale.ROOT).contains("en-gb"))

        private fun score(v: android.speech.tts.Voice): Int {
            val n = v.name.lowercase(Locale.ROOT)
            var s = 0
            if (isBritish(v)) s += 1000
            val bi = BRITISH_MALE.indexOfFirst { n.contains(it) }
            if (bi >= 0) s += 600 - bi * 50 else if (isMale(v)) s += 300
            if (n.contains("female")) s -= 500
            if (!v.isNetworkConnectionRequired) s += 80 // starts faster
            s += v.quality / 10
            return s
        }

        fun installed(t: TextToSpeech): List<android.speech.tts.Voice> = try {
            t.voices?.filter { it.locale.language == "en" && !it.features.contains("notInstalled") } ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }

        fun best(t: TextToSpeech): android.speech.tts.Voice? = installed(t).maxByOrNull { score(it) }

        // British voices first, then other male voices, then the rest
        fun forPicker(t: TextToSpeech): List<android.speech.tts.Voice> = installed(t).sortedByDescending { score(it) }

        fun describe(v: android.speech.tts.Voice): String {
            val n = v.name.lowercase(Locale.ROOT)
            val code = Regex("x-([a-z]{3})").find(n)?.groupValues?.get(1)?.uppercase(Locale.ROOT) ?: v.name.take(14)
            val region = when (v.locale.country) {
                "GB" -> "British"
                "US" -> "American"
                "AU" -> "Australian"
                "IN" -> "Indian"
                else -> v.locale.displayCountry
            }
            val sex = if (isMale(v)) "male" else if (BRITISH_FEMALE.any { n.contains(it) } || n.contains("female")) "female" else "voice"
            val net = if (v.isNetworkConnectionRequired) " · online" else ""
            return region + " " + sex + " · " + code + net
        }

        // what can safely be read aloud: no markdown, no emojis
        fun clean(text: String): String {
            var s = text
            s = s.replace(Regex("[*_#`~>|\\[\\]]"), "")
            s = s.replace(Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}\\x{200D}]"), "")
            s = s.replace("°F", " degrees").replace("°", " degrees").replace("&", " and ")
            s = s.replace(Regex("\\s+"), " ")
            s = s.replace(Regex("\\s+([.,!?;:])"), "$1")
            return s.trim()
        }

        fun sentences(text: String): List<String> {
            val raw = text.split(Regex("(?<=[.!?])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }
            val out = ArrayList<String>()
            val sb = StringBuilder()
            for (r in raw) {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(r)
                // keep very short bits together so it doesn't sound choppy
                if (sb.length >= 28) {
                    out.add(sb.toString())
                    sb.setLength(0)
                }
            }
            if (sb.isNotEmpty()) {
                if (out.isNotEmpty() && sb.length < 14) out[out.size - 1] = out[out.size - 1] + " " + sb else out.add(sb.toString())
            }
            return out
        }
    }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("orb", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var waiting = ArrayList<() -> Unit>()
    private var batch = 0
    private var lastId = ""
    private var appliedVoice = "?"
    private var focus: AudioFocusRequest? = null
    var ready = false
        private set
    var speaking = false
        private set

    var onStart: (() -> Unit)? = null
    var onDone: (() -> Unit)? = null
    var onWord: (() -> Unit)? = null

    init {
        tts = TextToSpeech(app) { status ->
            main.post {
                if (status == TextToSpeech.SUCCESS) setup()
            }
        }
    }

    private fun setup() {
        val t = tts ?: return
        try {
            t.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        } catch (e: Exception) {
        }
        try {
            t.language = Locale.UK
        } catch (e: Exception) {
        }
        applyVoice(t)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val id = utteranceId ?: return
                main.post {
                    if (id == "b" + batch + "_0") {
                        speaking = true
                        onStart?.invoke()
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                val id = utteranceId ?: return
                main.post { if (id == lastId) finished() }
            }

            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onError(utteranceId: String?) {
                val id = utteranceId ?: return
                main.post { if (id == lastId) finished() }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                val id = utteranceId ?: return
                main.post { if (id == lastId) finished() }
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                main.post { onWord?.invoke() }
            }
        })
        ready = true
        val w = waiting
        waiting = ArrayList()
        for (f in w) f()
    }

    private fun finished() {
        if (!speaking && lastId.isEmpty()) return
        speaking = false
        lastId = ""
        dropFocus()
        onDone?.invoke()
    }

    // music ducks while he talks
    private fun takeFocus() {
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val f = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                ).build()
            focus = f
            am.requestAudioFocus(f)
        } catch (e: Exception) {
        }
    }

    private fun dropFocus() {
        try {
            val f = focus ?: return
            (app.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(f)
        } catch (e: Exception) {
        }
    }

    private fun applyVoice(t: TextToSpeech) {
        val want = prefs.getString("voice", "") ?: ""
        if (want == appliedVoice) return
        appliedVoice = want
        try {
            var v: android.speech.tts.Voice? = null
            if (want.isNotBlank()) v = t.voices?.firstOrNull { it.name == want }
            if (v == null) v = best(t)
            if (v != null) t.voice = v
        } catch (e: Exception) {
        }
    }

    fun whenReady(f: () -> Unit) {
        if (ready) f() else waiting.add(f)
    }

    fun engine(): TextToSpeech? = tts

    fun speak(text: String) {
        val t = tts
        if (t == null || !ready) {
            whenReady { speak(text) }
            return
        }
        val parts = sentences(clean(text))
        if (parts.isEmpty()) {
            main.post { onDone?.invoke() }
            return
        }
        applyVoice(t)
        try {
            t.setPitch(prefs.getFloat("pitch", 0.88f))
            t.setSpeechRate(prefs.getFloat("rate", 0.98f))
        } catch (e: Exception) {
        }
        batch++
        lastId = "b" + batch + "_" + (parts.size - 1)
        speaking = true
        takeFocus()
        for ((i, p) in parts.withIndex()) {
            val mode = if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            t.speak(p, mode, Bundle(), "b" + batch + "_" + i)
        }
    }

    fun stop() {
        batch++
        lastId = ""
        speaking = false
        dropFocus()
        try {
            tts?.stop()
        } catch (e: Exception) {
        }
    }

    fun shutdown() {
        stop()
        try {
            tts?.shutdown()
        } catch (e: Exception) {
        }
        tts = null
        ready = false
    }
}
