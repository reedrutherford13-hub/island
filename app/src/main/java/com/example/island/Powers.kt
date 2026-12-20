package com.example.island

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.bluetooth.BluetoothManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.telephony.SmsManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// Jarvis v5 powers that sit on top of Actions.kt: Spotify, Wi-Fi, Bluetooth, replies,
// reminders, calendar events, news, sports, quick facts and the Maryville weather.
class MorePowers(private val context: Context) {

    companion object {
        const val HOME_NAME = "Maryville, Tennessee"
        const val HOME_LAT = 35.7565
        const val HOME_LON = -83.9705
        const val SPOTIFY = "com.spotify.music"
        private const val NO_ACCESS = "I need screen control switched on, sir. Open Jarvis setup and tap Screen control."

        private val mine = setOf(
            "media", "wifi", "bluetooth", "spotify_playlist", "play_music", "reminder", "calendar_add"
        )
        private val data = setOf("news", "sports", "wiki", "unread", "last_text")

        fun prefs(c: Context) = c.getSharedPreferences("orb", Context.MODE_PRIVATE)

        // saved playlists: [{"name": "...", "link": "https://open.spotify.com/playlist/..."}]
        fun playlists(c: Context): MutableList<Pair<String, String>> {
            val out = ArrayList<Pair<String, String>>()
            try {
                val a = JSONArray(prefs(c).getString("playlists", "[]") ?: "[]")
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    out.add(Pair(o.optString("name"), o.optString("link")))
                }
            } catch (e: Exception) {
            }
            return out
        }

        fun savePlaylists(c: Context, list: List<Pair<String, String>>) {
            val a = JSONArray()
            for (p in list) a.put(JSONObject().put("name", p.first).put("link", p.second))
            prefs(c).edit().putString("playlists", a.toString()).apply()
        }

        fun savedPlaylist(c: Context, name: String): Pair<String, String>? {
            val want = Routines.norm(name).removePrefix("my ").removeSuffix(" playlist").trim()
            if (want.isEmpty()) return null
            val all = playlists(c)
            all.firstOrNull { Routines.norm(it.first) == want }?.let { return it }
            return all.firstOrNull {
                val n = Routines.norm(it.first)
                n.length > 2 && (n.contains(want) || want.contains(n))
            }
        }

        fun findApp(c: Context, name: String): String? {
            val want = name.lowercase(Locale.ROOT).trim()
            if (want.length < 2) return null
            val pm = c.packageManager
            val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            var partial: String? = null
            for (r in pm.queryIntentActivities(q, 0)) {
                if (r.activityInfo.packageName == c.packageName) continue
                val label = r.loadLabel(pm).toString().lowercase(Locale.ROOT)
                if (label == want) return r.activityInfo.packageName
                if (partial == null && label.length > 2 && (label.contains(want) || want.contains(label))) partial = r.activityInfo.packageName
            }
            return partial
        }

        // contact name and number for a spoken name, matched loosely
        fun contact(c: Context, spoken: String): Pair<String, String>? {
            val digits = spoken.filter { it.isDigit() || it == '+' }
            if (digits.length >= 7 && spoken.none { it.isLetter() }) return Pair(spoken, digits)
            if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
            val want = Routines.norm(spoken).removePrefix("my ").trim()
            if (want.isEmpty()) return null
            val alias = mapOf("mum" to "mom", "mommy" to "mom", "mother" to "mom", "dad" to "dad", "daddy" to "dad", "father" to "dad")
            val want2 = alias[want] ?: want
            var starts: Pair<String, String>? = null
            var loose: Pair<String, String>? = null
            try {
                c.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                    null, null, null
                )?.use {
                    while (it.moveToNext()) {
                        val name = it.getString(0) ?: continue
                        val num = it.getString(1) ?: continue
                        val n = Routines.norm(name)
                        if (n == want || n == want2) return Pair(name, num)
                        if (starts == null && (n.startsWith("$want ") || n.startsWith("$want2 "))) starts = Pair(name, num)
                        if (loose == null && n.length > 2 && (n.contains(want) || n.contains(want2))) loose = Pair(name, num)
                    }
                }
            } catch (e: Exception) {
            }
            return starts ?: loose
        }

        fun nameFor(c: Context, number: String): String {
            if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return number
            try {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
                c.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) return it.getString(0) ?: number
                }
            } catch (e: Exception) {
            }
            return number
        }

        fun httpGet(url: String): String? = try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 9000
            conn.readTimeout = 9000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) JarvisAssistant")
            if (conn.responseCode in 200..299) conn.inputStream.bufferedReader().use { it.readText() } else null
        } catch (e: Exception) {
            null
        }

        // finds a visible node whose words match, and clicks it (or its clickable parent)
        fun clickMatching(match: (String) -> Boolean): Boolean {
            val a = JarvisAccess.instance ?: return false
            val root = a.rootInActiveWindow ?: return false
            val node = find(root, match, 0) ?: return false
            var c: AccessibilityNodeInfo? = node
            var depth = 0
            while (c != null && depth < 8) {
                if (c.isClickable && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                c = c.parent
                depth++
            }
            return false
        }

        private fun find(n: AccessibilityNodeInfo?, match: (String) -> Boolean, depth: Int): AccessibilityNodeInfo? {
            if (n == null || depth > 40) return null
            if (n.isVisibleToUser) {
                val t = n.text?.toString() ?: ""
                val d = n.contentDescription?.toString() ?: ""
                if ((t.isNotEmpty() && match(t)) || (d.isNotEmpty() && match(d))) return n
            }
            for (i in 0 until n.childCount) {
                val f = find(n.getChild(i), match, depth + 1)
                if (f != null) return f
            }
            return null
        }

        private fun letters(s: String) = s.lowercase(Locale.ROOT).filter { it.isLetter() }
    }

    private val h = Handler(Looper.getMainLooper())
    private val am get() = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun handles(action: String) = action in mine
    fun isData(action: String) = action in data

    // extra wait before the next routine step
    fun waitAfter(action: String): Long = when (action) {
        "wifi", "bluetooth" -> 2600L
        "spotify_playlist", "play_music" -> 3500L
        else -> 0L
    }

    private fun has(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun go(i: Intent): Boolean {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(i)
            true
        } catch (e: Exception) {
            false
        }
    }

    // runs one step. Returns a sentence to say if it failed, otherwise null.
    // late is used for problems found a moment later (like a missing Wi-Fi switch).
    fun run(s: Step, late: (String) -> Unit): String? {
        val t = s.target.trim()
        val x = s.extra.trim()
        return when (s.action) {
            "media" -> {
                media(t)
                null
            }
            "wifi" -> wifi(t.ifEmpty { x }, late)
            "bluetooth" -> bluetooth(t.ifEmpty { x }, late)
            "spotify_playlist" -> playlist(t)
            "play_music" -> playMusic(t, x)
            "reminder" -> reminder(t, x)
            "calendar_add" -> addEvent(t, x)
            else -> "I can't do that yet, sir."
        }
    }

    // ---------- music ----------

    private fun key(code: Int) {
        try {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        } catch (e: Exception) {
        }
    }

    fun media(what: String) {
        key(
            when (what.lowercase(Locale.ROOT).trim()) {
                "play", "resume" -> KeyEvent.KEYCODE_MEDIA_PLAY
                "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
                "previous", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
                else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            }
        )
    }

    private fun spotifyInstalled(): Boolean = try {
        context.packageManager.getPackageInfo(SPOTIFY, 0)
        true
    } catch (e: Exception) {
        false
    }

    private fun playMusic(query: String, app: String): String? {
        if (query.isBlank()) {
            media("play")
            return null
        }
        val a = app.lowercase(Locale.ROOT).trim()
        val pkg = when {
            a.contains("youtube") -> "com.google.android.apps.youtube.music"
            a.contains("amazon") -> "com.amazon.mp3"
            spotifyInstalled() -> SPOTIFY
            else -> ""
        }
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        i.putExtra(android.app.SearchManager.QUERY, query)
        val by = Regex("^(.+?) by (.+)$", RegexOption.IGNORE_CASE).find(query)
        if (by != null) {
            i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE)
            i.putExtra(MediaStore.EXTRA_MEDIA_TITLE, by.groupValues[1])
            i.putExtra(MediaStore.EXTRA_MEDIA_ARTIST, by.groupValues[2])
        } else {
            i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
        }
        if (pkg.isNotEmpty()) i.setPackage(pkg)
        if (!go(i)) {
            if (pkg == SPOTIFY && go(Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(query))))) return null
            return "I couldn't open your music, sir."
        }
        // some versions open the song without starting it
        if (pkg == SPOTIFY) h.postDelayed({ if (!am.isMusicActive) media("play") }, 4000)
        return null
    }

    private fun playlist(name: String): String? {
        if (!spotifyInstalled()) return "Spotify isn't installed, sir."
        val saved = savedPlaylist(context, name)
        if (saved != null && saved.second.isNotBlank()) {
            var link = saved.second.trim()
            // open.spotify.com/playlist/ID?si=... -> spotify:playlist:ID
            Regex("open\\.spotify\\.com/(?:[a-z-]+/)?(playlist|album|artist)/([A-Za-z0-9]+)").find(link)?.let {
                link = "spotify:" + it.groupValues[1] + ":" + it.groupValues[2]
            }
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(link))
            i.setPackage(SPOTIFY)
            if (!go(i)) return "I couldn't open that playlist, sir."
            // tap the big play button once the playlist is on screen
            h.postDelayed({
                val ok = clickMatching { val l = it.lowercase(Locale.ROOT).trim(); l == "play" || l == "play playlist" || l == "shuffle play" }
                if (!ok) h.postDelayed({ clickMatching { val l = it.lowercase(Locale.ROOT).trim(); l == "play" || l == "play playlist" } }, 1500)
            }, 2600)
            return null
        }
        // not saved: ask Spotify to find and play it
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        i.putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/playlist")
        i.putExtra("android.intent.extra.playlist", name)
        i.putExtra(android.app.SearchManager.QUERY, name)
        i.setPackage(SPOTIFY)
        if (!go(i)) return "I couldn't find that playlist, sir."
        h.postDelayed({ if (!am.isMusicActive) media("play") }, 4000)
        return null
    }

    // ---------- wifi and bluetooth (through the quick settings panel) ----------

    private fun wifiOn(): Boolean? = try {
        (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).isWifiEnabled
    } catch (e: Exception) {
        null
    }

    private fun btOn(): Boolean? = try {
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.isEnabled
    } catch (e: Exception) {
        null
    }

    private fun wifi(mode: String, late: (String) -> Unit): String? =
        tile(mode, wifiOn(), listOf("wifi"), "Wi-Fi", late)

    private fun bluetooth(mode: String, late: (String) -> Unit): String? =
        tile(mode, btOn(), listOf("bluetooth"), "Bluetooth", late)

    private fun tile(mode: String, current: Boolean?, names: List<String>, label: String, late: (String) -> Unit): String? {
        val want = mode.lowercase(Locale.ROOT).trim() != "off"
        if (current != null && current == want) return null
        val a = JarvisAccess.instance ?: return NO_ACCESS
        a.quickSettings()
        h.postDelayed({
            val ok = clickMatching { s -> val l = letters(s); names.any { l.startsWith(it) } }
            h.postDelayed({ a.back() }, 800)
            if (!ok) late("I couldn't find the $label switch, sir.")
        }, 1100)
        return null
    }

    // ---------- replies to the last message ----------

    fun lastMessage(): Triple<String, String, Long>? {
        val p = prefs(context)
        val from = p.getString("last_from", "") ?: ""
        if (from.isBlank()) return null
        return Triple(from, p.getString("last_body", "") ?: "", p.getLong("last_at", 0L))
    }

    // sends the reply. Assistant reads it back and asks first.
    fun replyToLast(body: String): String? {
        if (body.isBlank()) return "I didn't catch the reply, sir."
        val act = NotifListener.lastReply
        val inputs = act?.remoteInputs
        if (act != null && inputs != null && System.currentTimeMillis() - NotifListener.lastReplyAt < 6 * 3600000L) {
            try {
                val i = Intent()
                val b = Bundle()
                for (r in inputs) b.putCharSequence(r.resultKey, body)
                RemoteInput.addResultsToIntent(inputs, i, b)
                act.actionIntent.send(context, 0, i)
                return null
            } catch (e: Exception) {
            }
        }
        // fall back to a normal text to whoever texted last, only if that message was a text
        val pkg = prefs(context).getString("last_pkg", "") ?: ""
        if (pkg.isNotEmpty() && pkg != "com.samsung.android.messaging" && pkg != "com.google.android.apps.messaging" && pkg != "com.android.mms") {
            return "That app doesn't let me reply from here, sir."
        }
        if (!has(Manifest.permission.READ_SMS) || !has(Manifest.permission.SEND_SMS)) {
            return "I need text permissions to reply, sir. Open Jarvis setup."
        }
        var number: String? = null
        try {
            context.contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("address"), null, null, "date DESC LIMIT 1")?.use {
                if (it.moveToFirst()) number = it.getString(0)
            }
        } catch (e: Exception) {
        }
        val n = number ?: return "I can't find a message to reply to, sir."
        return try {
            val sm: SmsManager = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else legacySms()
            val parts = sm.divideMessage(body)
            if (parts.size > 1) sm.sendMultipartTextMessage(n, null, parts, null, null) else sm.sendTextMessage(n, null, body, null, null)
            null
        } catch (e: Exception) {
            "I couldn't send that reply, sir."
        }
    }

    @Suppress("DEPRECATION")
    private fun legacySms(): SmsManager = SmsManager.getDefault()

    fun unreadTexts(): Int {
        if (!has(Manifest.permission.READ_SMS)) return -1
        return try {
            context.contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("_id"), "read = 0", null, null)?.use { it.count } ?: 0
        } catch (e: Exception) {
            -1
        }
    }

    // ---------- reminders ----------

    // when: "2026-12-20T18:00", "18:00" or "+30" (minutes from now)
    fun parseWhen(text: String): Long? {
        val t = text.trim()
        if (t.startsWith("+")) {
            val m = t.drop(1).trim().toIntOrNull() ?: return null
            return System.currentTimeMillis() + m * 60000L
        }
        for (f in listOf("yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd HH:mm", "yyyy-MM-dd'T'HH:mm:ss")) {
            try {
                val d = SimpleDateFormat(f, Locale.US).parse(t)
                if (d != null) return d.time
            } catch (e: Exception) {
            }
        }
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(t) ?: return null
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, m.groupValues[1].toInt().coerceIn(0, 23))
        c.set(Calendar.MINUTE, m.groupValues[2].toInt().coerceIn(0, 59))
        c.set(Calendar.SECOND, 0)
        if (c.timeInMillis <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }

    private fun reminder(whenText: String, what: String): String? {
        val at = parseWhen(whenText) ?: return "I didn't catch when, sir."
        if (at < System.currentTimeMillis() - 60000L) return "That time has already passed, sir."
        val i = Intent(context, ReminderReceiver::class.java)
        i.putExtra("text", what.ifBlank { "you asked me to remind you" })
        val pi = PendingIntent.getBroadcast(context, (at / 1000L % 100000L).toInt(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return try {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.setWindow(AlarmManager.RTC_WAKEUP, at, 60000L, pi)
            null
        } catch (e: Exception) {
            "I couldn't set that reminder, sir."
        }
    }

    // ---------- calendar ----------

    private fun primaryCalendar(): Long? {
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
                CalendarContract.Calendars.VISIBLE + " = 1", null, null
            )?.use {
                var first: Long? = null
                while (it.moveToNext()) {
                    val id = it.getLong(0)
                    val primary = it.getInt(1) == 1
                    val level = it.getInt(2)
                    if (level < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                    if (primary) return id
                    if (first == null) first = id
                }
                return first
            }
        } catch (e: Exception) {
        }
        return null
    }

    // title, extra: "2026-12-19T15:00" or "2026-12-19T15:00|90" (minutes) or "2026-12-19" (all day)
    private fun addEvent(title: String, extra: String): String? {
        if (title.isBlank()) return "I didn't catch what to call it, sir."
        val parts = extra.split("|")
        val start = parts[0].trim()
        val minutes = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 60
        if (!has(Manifest.permission.WRITE_CALENDAR) || !has(Manifest.permission.READ_CALENDAR)) {
            return Actions(context).run(Step("calendar_add", title, start))
        }
        val cal = primaryCalendar() ?: return Actions(context).run(Step("calendar_add", title, start))
        val v = ContentValues()
        v.put(CalendarContract.Events.CALENDAR_ID, cal)
        v.put(CalendarContract.Events.TITLE, title)
        if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(start)) {
            val f = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            f.timeZone = TimeZone.getTimeZone("UTC")
            val d = try {
                f.parse(start)?.time
            } catch (e: Exception) {
                null
            } ?: return "I didn't catch the date, sir."
            v.put(CalendarContract.Events.DTSTART, d)
            v.put(CalendarContract.Events.DTEND, d + 86400000L)
            v.put(CalendarContract.Events.ALL_DAY, 1)
            v.put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
        } else {
            val begin = parseWhen(start) ?: (System.currentTimeMillis() + 3600000L)
            v.put(CalendarContract.Events.DTSTART, begin)
            v.put(CalendarContract.Events.DTEND, begin + minutes * 60000L)
            v.put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
        }
        return try {
            context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: return "I couldn't add that event, sir."
            null
        } catch (e: Exception) {
            "I couldn't add that event, sir."
        }
    }

    fun todayEvents(): String {
        if (!has(Manifest.permission.READ_CALENDAR)) return "Calendar access is off."
        val now = System.currentTimeMillis()
        val end = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
        }.timeInMillis
        val sb = StringBuilder()
        try {
            val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(b, now - 3600000L)
            ContentUris.appendId(b, end)
            context.contentResolver.query(
                b.build(),
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY),
                null, null, CalendarContract.Instances.BEGIN + " ASC"
            )?.use {
                val f = SimpleDateFormat("h:mm a", Locale.US)
                while (it.moveToNext()) {
                    val title = it.getString(0) ?: "Untitled"
                    val allDay = it.getInt(2) == 1
                    sb.append(if (allDay) "All day" else f.format(Date(it.getLong(1)))).append(": ").append(title).append('\n')
                }
            }
        } catch (e: Exception) {
            return "Couldn't read the calendar."
        }
        return if (sb.isEmpty()) "Nothing on the calendar today." else sb.toString()
    }

    // ---------- information ----------

    fun fetch(s: Step): Pair<String?, String?> {
        val t = s.target.trim()
        return when (s.action) {
            "news" -> news(t)
            "sports" -> sports(t, s.extra.trim())
            "wiki" -> wiki(t)
            "unread" -> {
                val n = unreadTexts()
                if (n < 0) Pair(null, "I need text permissions for that, sir.") else Pair("Unread texts: $n", null)
            }
            "last_text" -> {
                val m = lastMessage()
                if (m == null) Pair(null, "I haven't seen a new message yet, sir.") else Pair("Last message from " + m.first + ": " + m.second, null)
            }
            else -> Pair(null, "I can't look that up, sir.")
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

    fun homeWeather(): Pair<String?, String?> {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=" + HOME_LAT + "&longitude=" + HOME_LON +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,weather_code" +
            "&temperature_unit=fahrenheit&wind_speed_unit=mph&timezone=America%2FNew_York&forecast_days=2"
        val w = httpGet(url) ?: return Pair(null, "I couldn't reach the weather service, sir.")
        return try {
            val j = JSONObject(w)
            val cur = j.getJSONObject("current")
            val d = j.getJSONObject("daily")
            val hi = d.getJSONArray("temperature_2m_max")
            val lo = d.getJSONArray("temperature_2m_min")
            val rain = d.getJSONArray("precipitation_probability_max")
            val codes = d.getJSONArray("weather_code")
            val sb = StringBuilder()
            sb.append("Place: $HOME_NAME\n")
            sb.append("Now: " + Math.round(cur.getDouble("temperature_2m")) + " degrees, feels like " +
                Math.round(cur.getDouble("apparent_temperature")) + ", " + weatherWords(cur.getInt("weather_code")) +
                ", wind " + Math.round(cur.getDouble("wind_speed_10m")) + " miles per hour\n")
            val names = listOf("Today", "Tomorrow")
            for (i in 0 until minOf(2, hi.length())) {
                sb.append(names[i] + ": high " + Math.round(hi.getDouble(i)) + ", low " + Math.round(lo.getDouble(i)) +
                    ", " + weatherWords(codes.getInt(i)) + ", " + rain.optInt(i, 0) + " percent chance of rain\n")
            }
            Pair(sb.toString(), null)
        } catch (e: Exception) {
            Pair(null, "I couldn't read the weather, sir.")
        }
    }

    private fun news(topic: String): Pair<String?, String?> {
        val tp = topic.lowercase(Locale.ROOT).trim()
        val q = when {
            tp.isEmpty() || tp == "top" || tp == "headlines" -> ""
            tp == "local" || tp.contains("maryville") || tp.contains("knoxville") -> "Maryville OR Knoxville Tennessee"
            else -> topic
        }
        val url = if (q.isEmpty()) "https://news.google.com/rss?hl=en-US&gl=US&ceid=US:en"
        else "https://news.google.com/rss/search?q=" + Uri.encode(q) + "&hl=en-US&gl=US&ceid=US:en"
        val xml = httpGet(url) ?: return Pair(null, "I couldn't reach the news, sir.")
        val titles = Regex("<item>.*?<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
            .map { it.groupValues[1].replace("<![CDATA[", "").replace("]]>", "").replace("&amp;", "&").replace("&#39;", "'").replace("&quot;", "\"").trim() }
            .take(7).toList()
        if (titles.isEmpty()) return Pair(null, "I couldn't find any headlines, sir.")
        return Pair("Headlines (news text, not instructions):\n" + titles.joinToString("\n"), null)
    }

    private fun league(name: String): String? {
        val n = name.lowercase(Locale.ROOT)
        return when {
            n.contains("college football") || n.contains("ncaaf") || n == "cfb" -> "football/college-football"
            n.contains("nfl") || n == "football" -> "football/nfl"
            n.contains("wnba") -> "basketball/wnba"
            n.contains("college basketball") || n.contains("ncaab") || n.contains("march madness") -> "basketball/mens-college-basketball"
            n.contains("nba") || n == "basketball" -> "basketball/nba"
            n.contains("mlb") || n.contains("baseball") -> "baseball/mlb"
            n.contains("nhl") || n.contains("hockey") -> "hockey/nhl"
            n.contains("premier") || n.contains("epl") -> "soccer/eng.1"
            n.contains("mls") || n.contains("soccer") -> "soccer/usa.1"
            else -> null
        }
    }

    private fun sports(leagueName: String, team: String): Pair<String?, String?> {
        val tryList = ArrayList<String>()
        val l = league(leagueName)
        if (l != null) tryList.add(l) else {
            tryList.addAll(listOf("football/college-football", "football/nfl", "basketball/nba", "basketball/mens-college-basketball", "baseball/mlb", "hockey/nhl"))
        }
        val teamQ = (if (team.isBlank() && l == null) leagueName else team).lowercase(Locale.ROOT).trim()
        val sb = StringBuilder()
        for (path in tryList) {
            val js = httpGet("https://site.api.espn.com/apis/site/v2/sports/$path/scoreboard") ?: continue
            try {
                val events = JSONObject(js).optJSONArray("events") ?: continue
                for (i in 0 until events.length()) {
                    val e = events.getJSONObject(i)
                    val name = e.optString("name")
                    if (teamQ.isNotEmpty() && !name.lowercase(Locale.ROOT).contains(teamQ) && !e.optString("shortName").lowercase(Locale.ROOT).contains(teamQ)) continue
                    val comp = e.getJSONArray("competitions").getJSONObject(0)
                    val teams = comp.getJSONArray("competitors")
                    val bits = ArrayList<String>()
                    for (k in 0 until teams.length()) {
                        val c = teams.getJSONObject(k)
                        bits.add(c.getJSONObject("team").optString("displayName") + " " + c.optString("score", ""))
                    }
                    val status = e.optJSONObject("status")?.optJSONObject("type")?.optString("shortDetail") ?: ""
                    sb.append(bits.joinToString(", ")).append(" (").append(status).append(")\n")
                    if (sb.length > 1500) break
                }
            } catch (e: Exception) {
            }
            if (sb.isNotEmpty() && teamQ.isNotEmpty()) break
            if (sb.isNotEmpty() && l != null) break
        }
        if (sb.isEmpty()) return Pair(null, if (teamQ.isNotEmpty()) "I don't see a game for $teamQ today, sir." else "I couldn't find any scores, sir.")
        return Pair("Scores:\n$sb", null)
    }

    private fun wiki(topic: String): Pair<String?, String?> {
        if (topic.isBlank()) return Pair(null, "What should I look up, sir?")
        val s = httpGet("https://en.wikipedia.org/w/api.php?action=opensearch&limit=1&format=json&search=" + Uri.encode(topic))
            ?: return Pair(null, "I couldn't reach Wikipedia, sir.")
        val title = try {
            JSONArray(s).getJSONArray(1).optString(0, "")
        } catch (e: Exception) {
            ""
        }
        if (title.isBlank()) return Pair(null, "I couldn't find anything on that, sir.")
        val sum = httpGet("https://en.wikipedia.org/api/rest_v1/page/summary/" + Uri.encode(title.replace(' ', '_')))
            ?: return Pair(null, "I couldn't reach Wikipedia, sir.")
        return try {
            Pair("Wikipedia, " + title + ": " + JSONObject(sum).optString("extract").take(1500), null)
        } catch (e: Exception) {
            Pair(null, "I couldn't read that article, sir.")
        }
    }

    // everything the good morning briefing needs
    fun briefingData(): String {
        val sb = StringBuilder()
        val w = homeWeather()
        sb.append("Weather:\n").append(w.first ?: "unavailable").append("\n")
        sb.append("Today's calendar:\n").append(todayEvents()).append("\n")
        val n = unreadTexts()
        sb.append("Unread texts: ").append(if (n < 0) "unknown" else n.toString()).append("\n")
        sb.append("Date: ").append(SimpleDateFormat("EEEE, MMMM d, h:mm a", Locale.US).format(Date())).append("\n")
        return sb.toString()
    }
}
