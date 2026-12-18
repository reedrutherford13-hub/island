package com.example.island

import android.Manifest
import android.app.NotificationManager
import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// one thing Jarvis can do
data class Step(val action: String, val target: String, val extra: String)

// everything Jarvis can do on the phone
class Actions(private val context: Context) {

    private val noAccess = "I need screen control switched on, sir. Open Jarvis setup and tap Open accessibility settings."
    private val noContacts = "I need contacts access, sir. Open Jarvis setup and tap Allow contacts, calls and texts."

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

    private fun acc(): JarvisAccess? = JarvisAccess.instance

    fun isData(action: String): Boolean =
        action == "read_texts" || action == "calendar_today" || action == "weather" ||
            action == "look" || action == "see" || action == "notifications"

    // actions that open another screen, so the next step should wait a bit longer
    fun isSlow(action: String): Boolean =
        action == "open_app" || action == "open_url" || action == "youtube" || action == "play_music" ||
            action == "navigate" || action == "whatsapp" || action == "email" || action == "camera" ||
            action == "settings" || action == "web_search" || action == "calendar_add" ||
            action == "notifications_panel" || action == "quick_settings" || action == "home" ||
            action == "recents" || action == "screenshot"

    // runs one step. Returns a sentence to say if something went wrong, otherwise null.
    fun run(s: Step): String? {
        val t = s.target.trim()
        val x = s.extra.trim()
        val fail = "I couldn't do that, sir."
        when (s.action) {
            "open_app" -> if (!openApp(t)) return "I couldn't find " + t + ", sir."
            "flashlight_on" -> torch(true)
            "flashlight_off" -> torch(false)
            "volume_up" -> volume(true)
            "volume_down" -> volume(false)
            "volume_set" -> return volumeSet(t)
            "media" -> mediaKey(t)
            "ringer" -> ringer(t)
            "brightness" -> return brightness(t)
            "dnd" -> return dnd(t)
            "call" -> return callSomeone(t)
            "text" -> return textSomeone(t, x)
            "whatsapp" -> return whatsapp(t, x)
            "email" -> return email(t, x)
            "web_search" -> if (!go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(t))))) return fail
            "open_url" -> {
                var u = t
                if (!u.startsWith("http")) u = "https://" + u
                if (!go(Intent(Intent.ACTION_VIEW, Uri.parse(u)))) return fail
            }
            "youtube" -> if (!go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(t))))) return fail
            "play_music" -> playMusic(t, x)
            "navigate" -> navigate(t)
            "alarm" -> return setAlarm(t, x)
            "timer" -> return setTimer(t, x)
            "calendar_add" -> return addEvent(t, x)
            "camera" -> if (!go(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) return fail
            "settings" -> if (!settingsPage(t)) return fail
            "copy" -> copyText(t)
            "remember" -> remember(t)
            "forget" -> forget(t)
            "tap_text" -> {
                val a = acc() ?: return noAccess
                return a.tapText(t)
            }
            "double_tap" -> {
                val a = acc() ?: return noAccess
                a.doubleTapCenter()
            }
            "swipe" -> {
                val a = acc() ?: return noAccess
                a.swipe(t)
            }
            "type_text" -> {
                val a = acc() ?: return noAccess
                return a.typeText(t)
            }
            "back" -> {
                val a = acc() ?: return noAccess
                a.back()
            }
            "home" -> {
                val a = acc() ?: return noAccess
                a.home()
            }
            "recents" -> {
                val a = acc() ?: return noAccess
                a.recents()
            }
            "notifications_panel" -> {
                val a = acc() ?: return noAccess
                a.notificationsPanel()
            }
            "quick_settings" -> {
                val a = acc() ?: return noAccess
                a.quickSettings()
            }
            "lock_screen" -> {
                val a = acc() ?: return noAccess
                a.lockScreen()
            }
            "screenshot" -> {
                val a = acc() ?: return noAccess
                a.screenshotToGallery()
            }
        }
        return null
    }

    // data Jarvis reads out. First is the data, second is an error sentence if it failed.
    fun fetch(s: Step): Pair<String?, String?> {
        val t = s.target.trim()
        return when (s.action) {
            "read_texts" -> readTexts()
            "calendar_today" -> readCalendar(t)
            "weather" -> readWeather(t)
            "look" -> {
                val a = acc()
                if (a == null) {
                    Pair(null, noAccess)
                } else {
                    val txt = a.screenText()
                    if (txt.isBlank()) Pair(null, "I can't read anything on this screen, sir.") else Pair(txt, null)
                }
            }
            "notifications" -> {
                val a = acc()
                if (a == null) {
                    Pair(null, noAccess)
                } else {
                    val list = a.recentNotifications()
                    if (list.isBlank()) Pair(null, "You have no new notifications that I saw, sir.") else Pair(list, null)
                }
            }
            else -> Pair(null, "I can't read that, sir.")
        }
    }

    // ---------- apps ----------

    fun openApp(name: String): Boolean {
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

    // ---------- contacts, calls, texts ----------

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

    private fun findEmail(name: String): String? {
        if (name.contains("@")) return name
        if (!has(Manifest.permission.READ_CONTACTS)) return null
        val want = name.lowercase(Locale.ROOT).trim()
        if (want.isEmpty()) return null
        var partial: String? = null
        try {
            val c = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Email.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Email.ADDRESS
                ),
                null, null, null
            )
            if (c != null) {
                c.use {
                    while (it.moveToNext()) {
                        val n = (it.getString(0) ?: "").lowercase(Locale.ROOT)
                        val addr = it.getString(1) ?: ""
                        if (n == want) return addr
                        if (partial == null && n.isNotEmpty() && (n.contains(want) || want.contains(n))) partial = addr
                    }
                }
            }
        } catch (e: Exception) {
        }
        return partial
    }

    // turns a phone number into a contact name when it can
    private fun nameFor(number: String): String {
        if (!has(Manifest.permission.READ_CONTACTS)) return number
        try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            val c = context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
            if (c != null) {
                c.use {
                    if (it.moveToFirst()) return it.getString(0) ?: number
                }
            }
        } catch (e: Exception) {
        }
        return number
    }

    private fun needContacts(name: String): String {
        return if (!has(Manifest.permission.READ_CONTACTS)) noContacts else "I couldn't find " + name + " in your contacts, sir."
    }

    private fun callSomeone(name: String): String? {
        val num = findNumber(name) ?: return needContacts(name)
        val act = if (has(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
        if (!go(Intent(act, Uri.parse("tel:" + Uri.encode(num))))) return "I couldn't place that call, sir."
        return null
    }

    // sends the text by itself. Assistant asks sir to confirm before this runs.
    private fun textSomeone(name: String, body: String): String? {
        val num = findNumber(name) ?: return needContacts(name)
        if (body.isBlank()) return "I didn't catch what to say, sir."
        if (!has(Manifest.permission.SEND_SMS)) {
            return "I need permission to send texts, sir. Open Jarvis setup and tap Allow contacts, calls and texts."
        }
        return try {
            val sm: SmsManager = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(SmsManager::class.java)
            } else {
                getLegacySms()
            }
            val parts = sm.divideMessage(body)
            if (parts.size > 1) {
                sm.sendMultipartTextMessage(num, null, parts, null, null)
            } else {
                sm.sendTextMessage(num, null, body, null, null)
            }
            null
        } catch (e: Exception) {
            "I couldn't send that text, sir."
        }
    }

    @Suppress("DEPRECATION")
    private fun getLegacySms(): SmsManager = SmsManager.getDefault()

    private fun whatsapp(name: String, message: String): String? {
        val num = findNumber(name) ?: return needContacts(name)
        var d = num.filter { it.isDigit() }
        if (d.length == 10) d = "1" + d
        val uri = Uri.parse("https://wa.me/" + d + "?text=" + Uri.encode(message))
        val i = Intent(Intent.ACTION_VIEW, uri)
        i.setPackage("com.whatsapp")
        if (!go(i)) {
            if (!go(Intent(Intent.ACTION_VIEW, uri))) return "I couldn't open WhatsApp, sir."
        }
        return null
    }

    private fun email(to: String, extra: String): String? {
        val addr = findEmail(to) ?: return needContacts(to)
        val parts = extra.split("|")
        val subject = parts.getOrNull(0)?.trim() ?: ""
        val body = if (parts.size > 1) parts.drop(1).joinToString("|").trim() else ""
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + addr))
        i.putExtra(Intent.EXTRA_SUBJECT, subject)
        i.putExtra(Intent.EXTRA_TEXT, body)
        if (!go(i)) return "I couldn't open your email, sir."
        return null
    }

    // ---------- music, maps, time ----------

    private fun playMusic(q: String, app: String) {
        val pkg = when (app.lowercase(Locale.ROOT).trim()) {
            "spotify" -> "com.spotify.music"
            "youtube music" -> "com.google.android.apps.youtube.music"
            "amazon music" -> "com.amazon.mp3"
            else -> ""
        }
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        i.putExtra(SearchManager.QUERY, q)
        if (pkg.isNotEmpty()) i.setPackage(pkg)
        if (!go(i)) {
            val j = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            j.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            j.putExtra(SearchManager.QUERY, q)
            if (!go(j)) {
                go(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))))
            }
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

    // ---------- what sir asked Jarvis to remember ----------

    private fun notes(): MutableList<String> {
        val out = mutableListOf<String>()
        try {
            val p = context.getSharedPreferences("orb", Context.MODE_PRIVATE)
            val a = JSONArray(p.getString("notes", "[]") ?: "[]")
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (e: Exception) {
        }
        return out
    }

    private fun saveNotes(l: List<String>) {
        val a = JSONArray()
        for (s in l.takeLast(40)) a.put(s)
        context.getSharedPreferences("orb", Context.MODE_PRIVATE).edit().putString("notes", a.toString()).apply()
    }

    private fun remember(fact: String) {
        if (fact.isBlank()) return
        val l = notes()
        l.add(fact)
        saveNotes(l)
    }

    private fun forget(word: String) {
        val w = word.lowercase(Locale.ROOT).trim()
        if (w.isEmpty()) return
        saveNotes(notes().filter { !it.lowercase(Locale.ROOT).contains(w) })
    }

    // ---------- sound, light, modes ----------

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

    private fun brightness(level: String): String? {
        if (!Settings.System.canWrite(context)) {
            return "I need permission to change brightness, sir. Open Jarvis setup and tap Allow brightness."
        }
        return try {
            val cr = context.contentResolver
            if (level.lowercase(Locale.ROOT).trim() == "auto") {
                Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
                null
            } else {
                val pct = level.filter { it.isDigit() }.toIntOrNull()
                if (pct == null) {
                    "I didn't catch the brightness, sir."
                } else {
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                    Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, pct.coerceIn(1, 100) * 255 / 100)
                    null
                }
            }
        } catch (e: Exception) {
            "I couldn't change the brightness, sir."
        }
    }

    private fun dnd(mode: String): String? {
        return try {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (!nm.isNotificationPolicyAccessGranted) {
                "I need Do Not Disturb access, sir. Open Jarvis setup and tap Allow Do Not Disturb."
            } else {
                val on = mode.lowercase(Locale.ROOT).trim() == "on"
                nm.setInterruptionFilter(
                    if (on) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL
                )
                null
            }
        } catch (e: Exception) {
            "I couldn't change Do Not Disturb, sir."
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

    private fun volumeSet(level: String): String? {
        val pct = level.filter { it.isDigit() }.toIntOrNull() ?: return "I didn't catch the volume, sir."
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, pct.coerceIn(0, 100) * max / 100, AudioManager.FLAG_SHOW_UI)
        } catch (e: Exception) {
        }
        return null
    }

    // ---------- things Jarvis reads out ----------

    private fun readTexts(): Pair<String?, String?> {
        if (!has(Manifest.permission.READ_SMS)) {
            return Pair(null, "I need permission to read texts, sir. Open Jarvis setup and tap Allow contacts, calls and texts.")
        }
        val sb = StringBuilder()
        try {
            val c = context.contentResolver.query(
                Uri.parse("content://sms/inbox"),
                arrayOf("address", "body", "date"),
                null, null, "date DESC LIMIT 8"
            )
            if (c != null) {
                c.use {
                    val fmt = SimpleDateFormat("EEE h:mm a", Locale.US)
                    while (it.moveToNext()) {
                        val from = nameFor(it.getString(0) ?: "unknown")
                        val body = (it.getString(1) ?: "").take(300)
                        val at = fmt.format(Date(it.getLong(2)))
                        sb.append(at + " from " + from + ": " + body + "\n")
                    }
                }
            }
        } catch (e: Exception) {
            return Pair(null, "I couldn't read your texts, sir.")
        }
        if (sb.isEmpty()) return Pair(null, "You have no texts, sir.")
        return Pair(sb.toString(), null)
    }

    private fun readCalendar(daysText: String): Pair<String?, String?> {
        if (!has(Manifest.permission.READ_CALENDAR)) {
            return Pair(null, "I need calendar access, sir. Open Jarvis setup and tap Allow contacts, calls and texts.")
        }
        val days = daysText.filter { it.isDigit() }.toIntOrNull()?.coerceIn(1, 14) ?: 2
        val now = System.currentTimeMillis()
        val end = now + days * 24L * 3600000L
        val sb = StringBuilder()
        try {
            val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(b, now)
            ContentUris.appendId(b, end)
            val c = context.contentResolver.query(
                b.build(),
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
                null, null, CalendarContract.Instances.BEGIN + " ASC"
            )
            if (c != null) {
                c.use {
                    val fmt = SimpleDateFormat("EEE MMM d, h:mm a", Locale.US)
                    val dayFmt = SimpleDateFormat("EEE MMM d", Locale.US)
                    var n = 0
                    while (it.moveToNext() && n < 15) {
                        val title = it.getString(0) ?: "Untitled"
                        val begin = it.getLong(1)
                        val allDay = it.getInt(2) == 1
                        val whenText = if (allDay) dayFmt.format(Date(begin)) + " all day" else fmt.format(Date(begin))
                        sb.append(whenText + ": " + title + "\n")
                        n++
                    }
                }
            }
        } catch (e: Exception) {
            return Pair(null, "I couldn't read your calendar, sir.")
        }
        if (sb.isEmpty()) return Pair(null, "Your calendar is clear, sir.")
        return Pair(sb.toString(), null)
    }

    private fun httpGet(url: String): String? {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.setRequestProperty("User-Agent", "Jarvis")
            if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
        } catch (e: Exception) {
            null
        }
    }

    private fun weatherWords(code: Int): String = when (code) {
        0 -> "clear"
        1 -> "mostly clear"
        2 -> "partly cloudy"
        3 -> "overcast"
        45, 48 -> "foggy"
        51, 53, 55, 56, 57 -> "drizzle"
        61, 63, 65, 66, 67 -> "rain"
        71, 73, 75, 77 -> "snow"
        80, 81, 82 -> "rain showers"
        85, 86 -> "snow showers"
        95, 96, 99 -> "thunderstorms"
        else -> "mixed weather"
    }

    private fun readWeather(city: String): Pair<String?, String?> {
        try {
            var lat = 0.0
            var lon = 0.0
            var place = city.trim()
            if (place.isEmpty()) {
                val ip = httpGet("https://ipapi.co/json/") ?: return Pair(null, "I couldn't find where you are, sir. Tell me a city.")
                val j = JSONObject(ip)
                lat = j.getDouble("latitude")
                lon = j.getDouble("longitude")
                place = j.optString("city", "your area")
            } else {
                val g = httpGet("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + Uri.encode(place))
                    ?: return Pair(null, "I couldn't reach the weather service, sir.")
                val arr = JSONObject(g).optJSONArray("results")
                if (arr == null || arr.length() == 0) return Pair(null, "I couldn't find " + place + ", sir.")
                val r = arr.getJSONObject(0)
                lat = r.getDouble("latitude")
                lon = r.getDouble("longitude")
                place = r.optString("name", place)
            }
            val url = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon +
                "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
                "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,weather_code" +
                "&temperature_unit=fahrenheit&wind_speed_unit=mph&timezone=auto&forecast_days=3"
            val w = httpGet(url) ?: return Pair(null, "I couldn't reach the weather service, sir.")
            val j = JSONObject(w)
            val cur = j.getJSONObject("current")
            val daily = j.getJSONObject("daily")
            val sb = StringBuilder()
            sb.append("Place: " + place + "\n")
            sb.append("Now: " + Math.round(cur.getDouble("temperature_2m")) + " degrees Fahrenheit, feels like " +
                Math.round(cur.getDouble("apparent_temperature")) + ", " + weatherWords(cur.getInt("weather_code")) +
                ", wind " + Math.round(cur.getDouble("wind_speed_10m")) + " miles per hour\n")
            val names = listOf("Today", "Tomorrow", "The day after")
            val hi = daily.getJSONArray("temperature_2m_max")
            val lo = daily.getJSONArray("temperature_2m_min")
            val rain = daily.getJSONArray("precipitation_probability_max")
            val codes = daily.getJSONArray("weather_code")
            for (i in 0 until minOf(3, hi.length())) {
                sb.append(names[i] + ": high " + Math.round(hi.getDouble(i)) + ", low " + Math.round(lo.getDouble(i)) +
                    ", " + weatherWords(codes.getInt(i)) + ", " + rain.optInt(i, 0) + " percent chance of rain\n")
            }
            return Pair(sb.toString(), null)
        } catch (e: Exception) {
            return Pair(null, "I couldn't get the weather, sir.")
        }
    }
}
