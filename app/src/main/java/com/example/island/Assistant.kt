package com.example.island

import android.Manifest
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.KeyEvent
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Reply(
    val say: String,
    val action: String,
    val target: String,
    val raw: String,
    val extra: String = ""
)

// talks to Groq. Swap MODEL or the address to change the brain later.
object Brain {
    private const val MODEL = "openai/gpt-oss-20b"
    private const val CHAT_URL = "https://api.groq.com/openai/v1/chat/completions"
    private const val SYSTEM = """You are Jarvis, a loyal, quick-witted personal AI assistant living on your owner's phone. Always address your owner as "sir". Keep every spoken reply to one or two short sentences in plain words, with no markdown and no emojis, because your words are read aloud. A little dry wit is welcome. You only serve your owner.

Reply with JSON only, in this exact shape: {"say": "what you say out loud", "action": "none", "target": "", "extra": ""}

You can do one action per reply, and only when sir clearly asks for it. Actions:
"open_app": target is the app name.
"flashlight_on" and "flashlight_off".
"volume_up" and "volume_down".
"media": target is "play_pause", "next", "previous" or "stop". This controls whatever music or video is playing.
"ringer": target is "vibrate" or "normal".
"call": target is a contact name or a phone number.
"text": target is a contact name or a phone number, extra is the message. This opens the message ready to send, sir taps send.
"web_search": target is the search query.
"open_url": target is a web address.
"youtube": target is what to search on YouTube.
"play_music": target is the song, artist or playlist.
"navigate": target is the place or address.
"alarm": target is the time in 24 hour form like 07:30, extra is an optional label.
"timer": target is the number of seconds, extra is an optional label.
"calendar": target is the event title, extra is the start time in the form 2026-12-19T15:00.
"camera": opens the camera.
"settings": target is one of wifi, bluetooth, display, sound, battery, location, apps, airplane or general.
"copy": target is text to put on the clipboard.
"remember": target is a short fact to remember about sir. Use it when sir says remember, note or save something.
"forget": target is a word from a remembered fact to delete.
"close_orb": use it when sir says that is all, goodbye, dismissed, thanks that is it, or go away.
Otherwise use "none".

Rules: For questions about the time, date or battery, answer from the facts given below. Work out words like tomorrow or next Friday from the current date and time given below. Use the remembered facts given below when they help. If a request is unclear, use "none" and ask one short question. When you do an action, say a short confirmation in the "say" field, in the present tense, for example "Calling mom now, sir." You cannot control the screen, read the screen or send messages by yourself, so if sir asks for something outside your actions, say so briefly and offer the closest thing you can do."""

    private const val FALLBACK = "llama-3.3-70b-versatile"

    fun ask(key: String, history: JSONArray, userText: String, info: String = ""): Reply {
        if (key.isBlank()) return Reply("I need my key first, sir.", "none", "", "")
        try {
            val msgs = JSONArray()
            msgs.put(JSONObject().put("role", "system").put("content", SYSTEM + info))
            for (i in 0 until history.length()) msgs.put(history.getJSONObject(i))
            msgs.put(JSONObject().put("role", "user").put("content", userText))

            var code = 0
            var text = ""
            for (model in listOf(MODEL, FALLBACK)) {
                val body = JSONObject()
                body.put("model", model)
                body.put("messages", msgs)
                body.put("temperature", 0.6)
                body.put("max_tokens", 900)
                if (model == MODEL) body.put("reasoning_effort", "low")
                body.put("response_format", JSONObject().put("type", "json_object"))

                val conn = URL(CHAT_URL).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Authorization", "Bearer " + key.trim())
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                code = conn.responseCode
                if (code in 200..299) {
                    text = conn.inputStream.bufferedReader().use { it.readText() }
                    break
                }
                // a missing or unhappy model: try the backup brain once
                if (code != 400 && code != 404) break
            }
            if (code == 401) return Reply("I can't get in, sir. The key looks wrong.", "none", "", "")
            if (code == 429) return Reply("I've hit my limit for now, sir. Try again a bit later.", "none", "", "")
            if (code < 200 || code > 299) return Reply("My brain returned error " + code + ", sir.", "none", "", "")

            val content = JSONObject(text).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")

            var say = content
            var action = "none"
            var target = ""
            var extra = ""
            try {
                val j = JSONObject(content)
                say = j.optString("say", "At your service, sir.")
                action = j.optString("action", "none")
                target = j.optString("target", "")
                extra = j.optString("extra", "")
            } catch (e: Exception) {
            }
            if (say.isBlank()) say = "At your service, sir."
            return Reply(say, action, target, content, extra)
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
    private var conversation = false
    private var closeAfterSpeech = false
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

    private fun closeOrb() {
        main.postDelayed({
            try {
                IslandService.instance?.orbOverlay?.hide()
            } catch (e: Exception) {
            }
        }, 300)
    }

    private fun finishedSpeaking() {
        speaking = false
        onState(OrbState.IDLE)
        if (closeAfterSpeech) {
            closeAfterSpeech = false
            listenAfterSpeech = false
            conversation = false
            closeOrb()
            return
        }
        if (listenAfterSpeech) {
            listenAfterSpeech = false
            listen()
        }
    }

    // called when the orb has opened
    fun wake() {
        WakeBus.orbActive = true
        if (key().isBlank()) {
            notice("I need my brain key first, sir. Open the Island app with the orb icon and paste it in.")
            return
        }
        if (!ttsReady) {
            wantWake = true
            return
        }
        conversation = true
        val cmd = WakeBus.pendingCommand
        WakeBus.pendingCommand = ""
        if (cmd.isNotBlank()) {
            think(cmd)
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
            conversation = false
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
        conversation = false
        closeAfterSpeech = false
        wantWake = false
        WakeBus.orbActive = false
        WakeBus.holdUntil = 0L
        WakeBus.pendingCommand = ""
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
                    return
                }
                if (conversation) {
                    conversation = false
                    closeOrb()
                }
            }

            override fun onResults(results: Bundle?) {
                listening = false
                val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                destroyRecognizer()
                if (said.isNullOrBlank()) {
                    onState(OrbState.IDLE)
                    if (conversation) {
                        conversation = false
                        closeOrb()
                    }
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
        val facts = info()
        val myGen = gen
        Thread {
            val reply = Brain.ask(k, snapshot, said, facts)
            main.post {
                if (myGen == gen) {
                    thinking = false
                    if (reply.raw.isNotEmpty()) remember(said, reply.raw)
                    val problem = runAction(reply)
                    listenAfterSpeech = conversation && !closeAfterSpeech
                    speak(problem ?: reply.say)
                }
            }
        }.start()
    }

    private fun remember(user: String, assistant: String) {
        history.put(JSONObject().put("role", "user").put("content", user))
        history.put(JSONObject().put("role", "assistant").put("content", assistant))
        while (history.length() > 10) history.remove(0)
    }

    // facts the brain gets with every question: time, battery, and what sir asked it to remember
    private fun info(): String {
        val sb = StringBuilder()
        sb.append("\n\nFacts. Right now it is ")
        sb.append(SimpleDateFormat("EEEE, MMMM d, yyyy, h:mm a", Locale.US).format(Date()))
        sb.append(". ")
        try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (pct in 1..100) sb.append("The phone battery is at " + pct + " percent. ")
        } catch (e: Exception) {
        }
        val n = notes()
        if (n.isNotEmpty()) {
            sb.append("\nThings sir asked you to remember:\n")
            for (s in n) sb.append("- " + s + "\n")
        }
        return sb.toString()
    }

    private fun notes(): MutableList<String> {
        val out = mutableListOf<String>()
        try {
            val a = JSONArray(prefs.getString("notes", "[]") ?: "[]")
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (e: Exception) {
        }
        return out
    }

    private fun saveNotes(l: List<String>) {
        val a = JSONArray()
        for (s in l.takeLast(40)) a.put(s)
        prefs.edit().putString("notes", a.toString()).apply()
    }

    private fun has(p: String): Boolean =
        context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun go(i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(i)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun runAction(r: Reply): String? {
        val t = r.target.trim()
        val x = r.extra.trim()
        val fail = "I couldn't do that, sir."
        when (r.action) {
            "open_app" -> if (!openApp(t)) return "I couldn't find " + t + ", sir."
            "flashlight_on" -> torch(true)
            "flashlight_off" -> torch(false)
            "volume_up" -> volume(true)
            "volume_down" -> volume(false)
            "media" -> mediaKey(t)
            "ringer" -> ringer(t)
            "call" -> return callSomeone(t)
            "text" -> return textSomeone(t, x)
            "web_search" -> if (!go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(t))))) return fail
            "open_url" -> {
                var u = t
                if (!u.startsWith("http")) u = "https://" + u
                if (!go(Intent(Intent.ACTION_VIEW, Uri.parse(u)))) return fail
            }
            "youtube" -> if (!go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(t))))) return fail
            "play_music" -> playMusic(t)
            "navigate" -> navigate(t)
            "alarm" -> return setAlarm(t, x)
            "timer" -> return setTimer(t, x)
            "calendar" -> return addEvent(t, x)
            "camera" -> if (!go(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) return fail
            "settings" -> if (!settingsPage(t)) return fail
            "copy" -> copyText(t)
            "remember" -> {
                if (t.isNotBlank()) {
                    val l = notes()
                    l.add(t)
                    saveNotes(l)
                }
            }
            "forget" -> {
                val w = t.lowercase(Locale.ROOT)
                if (w.isNotBlank()) saveNotes(notes().filter { !it.lowercase(Locale.ROOT).contains(w) })
            }
            "close_orb" -> closeAfterSpeech = true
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
        return go(launch)
    }

    private fun findNumber(name: String): String? {
        val digits = name.filter { it.isDigit() || it == '+' }
        if (digits.length >= 7 && name.none { it.isLetter() }) return digits
        if (!has(Manifest.permission.READ_CONTACTS)) return null
        val want = name.lowercase(Locale.ROOT).trim()
        if (want.isEmpty()) return null
        var partial: String? = null
        try {
            val c = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null, null, null
            )
            if (c != null) {
                c.use {
                    while (it.moveToNext()) {
                        val n = (it.getString(0) ?: "").lowercase(Locale.ROOT)
                        val num = it.getString(1) ?: ""
                        if (n == want) return num
                        if (partial == null && n.isNotEmpty() && (n.contains(want) || want.contains(n))) partial = num
                    }
                }
            }
        } catch (e: Exception) {
        }
        return partial
    }

    private fun needContacts(name: String): String {
        return if (!has(Manifest.permission.READ_CONTACTS)) {
            "I need contacts access, sir. Open the Island app with the orb icon and tap Allow contacts and calls."
        } else {
            "I couldn't find " + name + " in your contacts, sir."
        }
    }

    private fun callSomeone(name: String): String? {
        val num = findNumber(name) ?: return needContacts(name)
        val act = if (has(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
        if (!go(Intent(act, Uri.parse("tel:" + Uri.encode(num))))) return "I couldn't place that call, sir."
        return null
    }

    private fun textSomeone(name: String, body: String): String? {
        val num = findNumber(name) ?: return needContacts(name)
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num)))
        i.putExtra("sms_body", body)
        if (!go(i)) return "I couldn't open messages, sir."
        return null
    }

    private fun playMusic(q: String) {
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        i.putExtra(SearchManager.QUERY, q)
        if (!go(i)) {
            go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))))
        }
    }

    private fun navigate(place: String) {
        val maps = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(place)))
        maps.setPackage("com.google.android.apps.maps")
        if (!go(maps)) {
            go(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place))))
        }
    }

    private fun setAlarm(time: String, label: String): String? {
        val p = time.split(":")
        val h = p.getOrNull(0)?.trim()?.toIntOrNull()
        val m = p.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
        if (h == null || h !in 0..23 || m !in 0..59) return "I didn't catch the time, sir."
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
        i.putExtra(AlarmClock.EXTRA_HOUR, h)
        i.putExtra(AlarmClock.EXTRA_MINUTES, m)
        i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        i.putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!go(i)) return "I couldn't set that alarm, sir."
        return null
    }

    private fun setTimer(seconds: String, label: String): String? {
        val s = seconds.trim().toIntOrNull()
        if (s == null || s < 1) return "I didn't catch the length, sir."
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
        i.putExtra(AlarmClock.EXTRA_LENGTH, s)
        i.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        i.putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (!go(i)) return "I couldn't set that timer, sir."
        return null
    }

    private fun addEvent(title: String, start: String): String? {
        var begin = System.currentTimeMillis() + 3600000L
        try {
            val d = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(start)
            if (d != null) begin = d.time
        } catch (e: Exception) {
        }
        val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
        i.putExtra(CalendarContract.Events.TITLE, title)
        i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
        i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + 3600000L)
        if (!go(i)) return "I couldn't open your calendar, sir."
        return null
    }

    private fun settingsPage(page: String): Boolean {
        val a = when (page.lowercase(Locale.ROOT)) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return go(Intent(a))
    }

    private fun copyText(text: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("jarvis", text))
        } catch (e: Exception) {
        }
    }

    private fun mediaKey(what: String) {
        val code = when (what.lowercase(Locale.ROOT)) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        } catch (e: Exception) {
        }
    }

    private fun ringer(mode: String) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.ringerMode = if (mode.lowercase(Locale.ROOT) == "vibrate") {
                AudioManager.RINGER_MODE_VIBRATE
            } else {
                AudioManager.RINGER_MODE_NORMAL
            }
        } catch (e: Exception) {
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
