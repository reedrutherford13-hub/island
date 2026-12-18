package com.example.island

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class Reply(val say: String, val action: String, val target: String, val raw: String)

// talks to Groq. Swap MODEL or the address to change the brain later.
object Brain {
    private const val MODEL = "openai/gpt-oss-20b"
    private const val CHAT_URL = "https://api.groq.com/openai/v1/chat/completions"
    private const val SYSTEM = """You are Jarvis, a loyal personal AI assistant living on your owner's phone. Always address your owner as "sir". Speak in one or two short sentences, in plain words, with no markdown and no emojis, because your words are read aloud. You only serve your owner. You can control the phone with one action per reply. Reply with JSON only, in this exact shape: {"say": "what you say out loud", "action": "none", "target": ""}. Allowed actions: "none", "open_app" (put the app name in target), "flashlight_on", "flashlight_off", "volume_up", "volume_down". Use an action only when sir clearly asks for it. If you are unsure, use "none" and ask a short question."""

    fun ask(key: String, history: JSONArray, userText: String): Reply {
        if (key.isBlank()) return Reply("I need my key first, sir.", "none", "", "")
        try {
            val msgs = JSONArray()
            msgs.put(JSONObject().put("role", "system").put("content", SYSTEM))
            for (i in 0 until history.length()) msgs.put(history.getJSONObject(i))
            msgs.put(JSONObject().put("role", "user").put("content", userText))

            val body = JSONObject()
            body.put("model", MODEL)
            body.put("messages", msgs)
            body.put("temperature", 0.6)
            body.put("max_tokens", 900)
            body.put("reasoning_effort", "low")
            body.put("response_format", JSONObject().put("type", "json_object"))

            val conn = URL(CHAT_URL).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer " + key.trim())
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            if (code == 401) return Reply("I can't get in, sir. The key looks wrong.", "none", "", "")
            if (code == 429) return Reply("I've hit my limit for now, sir. Try again a bit later.", "none", "", "")
            if (code < 200 || code > 299) return Reply("My brain returned error " + code + ", sir.", "none", "", "")

            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val content = JSONObject(text).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")

            var say = content
            var action = "none"
            var target = ""
            try {
                val j = JSONObject(content)
                say = j.optString("say", "At your service, sir.")
                action = j.optString("action", "none")
                target = j.optString("target", "")
            } catch (e: Exception) {
            }
            if (say.isBlank()) say = "At your service, sir."
            return Reply(say, action, target, content)
        } catch (e: java.net.UnknownHostException) {
            return Reply("I can't reach the internet, sir.", "none", "", "")
        } catch (e: Exception) {
            return Reply("Something went wrong with my brain, sir.", "none", "", "")
        }
    }
}

class Assistant(private val context: Context, private val onState: (OrbState) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("orb", Context.MODE_PRIVATE)
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var wantWake = false
    private var listenAfterSpeech = false
    private var thinking = false
    private var listening = false
    private var speaking = false
    private var gen = 0
    private val history = JSONArray()

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val t = tts
                if (t != null) {
                    t.language = Locale.US
                    pickVoice(t)
                    t.setPitch(0.9f)
                    t.setSpeechRate(1.0f)
                    t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            main.post {
                                speaking = true
                                onState(OrbState.SPEAKING)
                            }
                        }

                        override fun onDone(utteranceId: String?) {
                            main.post { finishedSpeaking() }
                        }

                        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
                        override fun onError(utteranceId: String?) {
                            main.post { finishedSpeaking() }
                        }
                    })
                    ttsReady = true
                    if (wantWake) {
                        wantWake = false
                        main.post { wake() }
                    }
                }
            }
        }
    }

    private fun key(): String = prefs.getString("groq_key", "") ?: ""

    private fun notice(msg: String) {
        try {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
        }
        speak(msg)
    }

    private fun speak(text: String) {
        val t = tts
        if (t == null || !ttsReady) {
            onState(OrbState.IDLE)
            return
        }
        speaking = true
        onState(OrbState.SPEAKING)
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "sir")
    }

    // picks the best-sounding male English voice the phone has
    private fun pickVoice(t: TextToSpeech) {
        try {
            val all = t.voices
            if (all == null) return
            val maleCodes = listOf("-iom-", "-iol-", "-tpd-", "-rjs-")
            val en = all.filter { it.locale.language == "en" && !it.features.contains("notInstalled") }
            var best = en.filter { v -> maleCodes.any { v.name.contains(it) } }.maxByOrNull { it.quality }
            if (best == null) {
                best = en.filter { it.name.contains("male", true) && !it.name.contains("female", true) }
                    .maxByOrNull { it.quality }
            }
            if (best != null) t.voice = best
        } catch (e: Exception) {
        }
    }

    private fun finishedSpeaking() {
        speaking = false
        onState(OrbState.IDLE)
        if (listenAfterSpeech) {
            listenAfterSpeech = false
            listen()
        }
    }

    // called when the orb has opened
    fun wake() {
        if (key().isBlank()) {
            notice("I need my brain key first, sir. Open the Island app with the orb icon and paste it in.")
            return
        }
        if (!ttsReady) {
            wantWake = true
            return
        }
        listenAfterSpeech = true
        speak("Yes, sir?")
    }

    // called when the orb is tapped
    fun tap() {
        if (listening) {
            listening = false
            destroyRecognizer()
            onState(OrbState.IDLE)
        } else if (thinking) {
            return
        } else if (speaking) {
            listenAfterSpeech = false
            speaking = false
            try {
                tts?.stop()
            } catch (e: Exception) {
            }
            onState(OrbState.IDLE)
        } else {
            listenAfterSpeech = false
            listen()
        }
    }

    // called when the orb closes
    fun stop() {
        gen++
        thinking = false
        listening = false
        speaking = false
        listenAfterSpeech = false
        wantWake = false
        try {
            tts?.stop()
        } catch (e: Exception) {
        }
        destroyRecognizer()
        onState(OrbState.IDLE)
    }

    private fun listen() {
        if (listening || thinking) return
        if (key().isBlank()) {
            notice("I need my brain key first, sir. Open the Island app with the orb icon and paste it in.")
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            notice("I need the microphone, sir. Open the Island app with the orb icon and tap Allow microphone.")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            notice("Speech recognition isn't available on this phone, sir.")
            return
        }
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                listening = false
                destroyRecognizer()
                onState(OrbState.IDLE)
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    notice("I need the microphone, sir. Open the Island app with the orb icon and tap Allow microphone.")
                }
            }

            override fun onResults(results: Bundle?) {
                listening = false
                val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                destroyRecognizer()
                if (said.isNullOrBlank()) {
                    onState(OrbState.IDLE)
                } else {
                    think(said)
                }
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        listening = true
        onState(OrbState.LISTENING)
        r.startListening(i)
    }

    private fun think(said: String) {
        thinking = true
        onState(OrbState.IDLE)
        val k = key()
        val snapshot = JSONArray(history.toString())
        val myGen = gen
        Thread {
            val reply = Brain.ask(k, snapshot, said)
            main.post {
                if (myGen == gen) {
                    thinking = false
                    if (reply.raw.isNotEmpty()) remember(said, reply.raw)
                    val problem = runAction(reply.action, reply.target)
                    speak(problem ?: reply.say)
                }
            }
        }.start()
    }

    private fun remember(user: String, assistant: String) {
        history.put(JSONObject().put("role", "user").put("content", user))
        history.put(JSONObject().put("role", "assistant").put("content", assistant))
        while (history.length() > 8) history.remove(0)
    }

    private fun runAction(action: String, target: String): String? {
        when (action) {
            "open_app" -> if (!openApp(target)) return "I couldn't find " + target + ", sir."
            "flashlight_on" -> torch(true)
            "flashlight_off" -> torch(false)
            "volume_up" -> volume(true)
            "volume_down" -> volume(false)
        }
        return null
    }

    private fun openApp(name: String): Boolean {
        val pm = context.packageManager
        val query = Intent(Intent.ACTION_MAIN)
        query.addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(query, 0)
        val want = name.lowercase(Locale.ROOT).trim()
        if (want.isEmpty()) return false
        var best: ResolveInfo? = null
        for (r in apps) {
            if (r.activityInfo.packageName == context.packageName) continue
            val label = r.loadLabel(pm).toString().lowercase(Locale.ROOT)
            if (label == want) {
                best = r
                break
            }
            if (best == null && label.length > 2 && (label.contains(want) || want.contains(label))) best = r
        }
        val found = best ?: return false
        val launch = pm.getLaunchIntentForPackage(found.activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launch)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun torch(on: Boolean) {
        try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            cm.setTorchMode(id, on)
        } catch (e: Exception) {
        }
    }

    private fun volume(up: Boolean) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val dir = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0)
        } catch (e: Exception) {
        }
    }

    private fun destroyRecognizer() {
        val r = recognizer
        recognizer = null
        if (r != null) {
            main.post {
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
}
