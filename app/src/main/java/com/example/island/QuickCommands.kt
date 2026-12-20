package com.example.island

import android.content.Context
import android.media.AudioManager
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// what a quick command does: the words to say and the steps to run
data class Quick(val say: String, val steps: List<Step>, val close: Boolean = false)

// common commands handled right on the phone, with no trip to the brain. Instant and reliable.
object QuickCommands {
    private val units = mapOf(
        "a" to 1, "an" to 1, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6,
        "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12, "thirteen" to 13,
        "fourteen" to 14, "fifteen" to 15, "sixteen" to 16, "seventeen" to 17, "eighteen" to 18, "nineteen" to 19,
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "ninety" to 90, "couple" to 2
    )
    private val videoApps = setOf(
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.instagram.android",
        "com.google.android.youtube", "com.facebook.katana", "com.snapchat.android"
    )
    private val oks = listOf("Done, sir.", "Right away, sir.", "Very good, sir.", "Of course, sir.")

    private fun ok(): String = oks[(System.nanoTime() / 1000 % oks.size).toInt()]

    fun num(s: String): Int? {
        val t = s.trim().lowercase(Locale.ROOT)
        t.toIntOrNull()?.let { return it }
        var words = t.split(Regex("[ -]+")).filter { it.isNotEmpty() }
        // "a couple" is 2, not 1 + 2
        if (words.size > 1 && (words[0] == "a" || words[0] == "an")) words = words.drop(1)
        if (words.isEmpty()) return null
        var total = 0
        var any = false
        for (w in words) {
            val v = units[w] ?: return if (any) total else null
            total += v
            any = true
        }
        return if (any) total else null
    }

    // "5 minutes", "an hour and a half", "90 seconds" -> seconds
    fun duration(text: String): Int? {
        var t = " " + text.lowercase(Locale.ROOT) + " "
        t = t.replace("half an hour", "30 minutes").replace("half a minute", "30 seconds")
            .replace("an hour and a half", "90 minutes").replace("one hour and a half", "90 minutes")
            .replace("a minute and a half", "90 seconds").replace("quarter of an hour", "15 minutes")
        val re = Regex("(\\d+|(?:[a-z]+[ -])?[a-z]+)\\s+(seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b")
        var total = 0
        var found = false
        for (m in re.findAll(t)) {
            val raw = m.groupValues[1]
            val n = num(raw) ?: num(raw.split(Regex("[ -]")).last()) ?: continue
            val u = m.groupValues[2]
            total += when {
                u.startsWith("h") -> n * 3600
                u.startsWith("m") -> n * 60
                else -> n
            }
            found = true
        }
        if (Regex("\\band a half\\b").containsMatchIn(t) && found && !t.contains("90")) {
            if (t.contains("hour")) total += 1800 else if (t.contains("minute")) total += 30
        }
        return if (found && total > 0) total else null
    }

    private fun spokenLength(sec: Int): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        val parts = ArrayList<String>()
        if (h > 0) parts.add(h.toString() + if (h == 1) " hour" else " hours")
        if (m > 0) parts.add(m.toString() + if (m == 1) " minute" else " minutes")
        if (s > 0) parts.add(s.toString() + if (s == 1) " second" else " seconds")
        return parts.joinToString(" and ")
    }

    private fun onOff(t: String): String? {
        if (Regex("\\b(off|disable|deactivate|kill)\\b").containsMatchIn(t)) return "off"
        if (Regex("\\b(on|enable|activate)\\b").containsMatchIn(t)) return "on"
        return null
    }

    private fun foregroundPkg(): String = try {
        JarvisAccess.instance?.rootInActiveWindow?.packageName?.toString() ?: ""
    } catch (e: Exception) {
        ""
    }

    // 24 hour "HH:mm" for "7", "7:30", "7 30 pm", "6 in the morning"
    fun clock(h0: Int, m: Int, mer: String): String? {
        if (h0 !in 0..23 || m !in 0..59) return null
        var h = h0
        val me = mer.lowercase(Locale.ROOT)
        val pm = me.startsWith("p") || me.contains("evening") || me.contains("night") || me.contains("afternoon") || me.contains("tonight")
        val am = me.startsWith("a") || me.contains("morning")
        if (pm && h < 12) h += 12
        if (am && h == 12) h = 0
        if (!pm && !am && h in 1..12) {
            // no am or pm: pick the next time that hour comes around
            val now = Calendar.getInstance()
            val cur = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            val a = (h % 12) * 60 + m
            val b = a + 12 * 60
            h = if (a > cur) h % 12 else if (b > cur) (h % 12) + 12 else h % 12
        }
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    fun parse(c: Context, raw: String): Quick? {
        val t = Routines.norm(WakeWords.stripLeading(raw)).replace("wi fi", "wifi")
        if (t.isEmpty()) return null

        // ----- time, date, battery -----
        if (Regex("^(what s |whats |what is )?(the )?time( is it)?( now| right now)?$|^what time is it.*").matches(t)) {
            return Quick("It's " + SimpleDateFormat("h:mm a", Locale.US).format(Date()) + ", sir.", emptyList())
        }
        if (Regex("^(what s |whats |what is )?(the |today s )?date( today)?$|^what day is (it|today).*").matches(t)) {
            return Quick("It's " + SimpleDateFormat("EEEE, MMMM d", Locale.US).format(Date()) + ", sir.", emptyList())
        }
        if (Regex("^(how much |what s my |whats my |what is my |check )?(the )?battery( level| left| life)?$|^how s my battery$").matches(t)) {
            return try {
                val bm = c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                Quick("Battery is at " + bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + " percent, sir.", emptyList())
            } catch (e: Exception) {
                null
            }
        }

        // ----- timers and alarms -----
        if (t.contains("timer") && !t.contains("cancel") && !t.contains("stop")) {
            val sec = duration(t)
            if (sec != null) return Quick("Timer set for " + spokenLength(sec) + ", sir.", listOf(Step("timer", sec.toString(), "")))
        }
        if ((t.contains("alarm") || t.startsWith("wake me")) && !Regex("\\b(minutes?|hours?|cancel|delete|stop|off)\\b").containsMatchIn(t)) {
            val m = Regex("(\\d{1,2})(?: (\\d{2}))?\\s*(a m|p m|am|pm|in the morning|in the evening|at night|tonight|in the afternoon)?").find(t)
            if (m != null) {
                val h = m.groupValues[1].toIntOrNull()
                val mm = m.groupValues[2].toIntOrNull() ?: 0
                val hh = if (h != null) clock(h, mm, m.groupValues[3].replace(" ", "")) else null
                if (hh != null) {
                    val p = hh.split(":")
                    val shown = SimpleDateFormat("h:mm a", Locale.US).format(
                        Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, p[0].toInt())
                            set(Calendar.MINUTE, p[1].toInt())
                        }.time
                    )
                    return Quick("Alarm set for $shown, sir.", listOf(Step("alarm", hh, "")))
                }
            }
        }

        // ----- flashlight, wifi, bluetooth, do not disturb -----
        if (Regex("\\b(flashlight|flash light|torch)\\b").containsMatchIn(t)) {
            val o = onOff(t) ?: return null
            return Quick(if (o == "on") "Torch on, sir." else "Torch off, sir.", listOf(Step(if (o == "on") "flashlight_on" else "flashlight_off", "", "")))
        }
        if (Regex("\\bwifi\\b").containsMatchIn(t)) {
            val o = onOff(t) ?: return null
            return Quick("Wi-Fi $o, sir.", listOf(Step("wifi", o, "")))
        }
        if (t.contains("bluetooth")) {
            val o = onOff(t) ?: return null
            return Quick("Bluetooth $o, sir.", listOf(Step("bluetooth", o, "")))
        }
        if (t.contains("do not disturb") || t.contains("dnd")) {
            val o = onOff(t) ?: return null
            return Quick(if (o == "on") "Do Not Disturb is on. I'll keep quiet, sir." else "Do Not Disturb is off, sir.", listOf(Step("dnd", o, "")))
        }

        // ----- brightness and volume -----
        Regex("brightness(?: to| at)? (\\d{1,3})|(\\d{1,3})(?: percent| %)? brightness").find(t)?.let {
            val v = (it.groupValues[1].ifEmpty { it.groupValues[2] }).toIntOrNull()
            if (v != null) return Quick("Brightness at $v percent, sir.", listOf(Step("brightness", v.toString(), "")))
        }
        if (t.contains("brightness") && Regex("\\b(max|maximum|full|all the way up)\\b").containsMatchIn(t)) {
            return Quick("Full brightness, sir.", listOf(Step("brightness", "100", "")))
        }
        Regex("^(?:set |turn )?(?:the )?volume(?: to| at)? (\\d{1,3})(?: percent)?$").find(t)?.let {
            return Quick(ok(), listOf(Step("volume_set", it.groupValues[1], "")))
        }
        if (Regex("^(volume up|turn it up|turn up the volume|turn the volume up|louder|raise the volume)$").matches(t)) {
            return Quick(ok(), listOf(Step("volume_up", "", "")))
        }
        if (Regex("^(volume down|turn it down|turn down the volume|turn the volume down|quieter|lower the volume)$").matches(t)) {
            return Quick(ok(), listOf(Step("volume_down", "", "")))
        }
        if (Regex("^mute( the)?( volume| sound| media| it)?$").matches(t)) {
            return Quick("Muted, sir.", listOf(Step("volume_set", "0", "")))
        }

        // ----- music -----
        if (Regex("^(pause|pause it|pause the music|pause music|pause the song|pause spotify|stop the music|stop music)$").matches(t)) {
            return Quick("", listOf(Step("media", "pause", "")))
        }
        if (Regex("^(resume|unpause|play|resume the music|resume music|play music|play the music|continue the music|resume spotify)$").matches(t)) {
            return Quick("", listOf(Step("media", "play", "")))
        }
        if (Regex("^(next song|next track|skip|skip it|skip this|skip this song|skip song|skip the song|skip track)$").matches(t)) {
            return Quick("", listOf(Step("media", "next", "")))
        }
        if (Regex("^(previous song|previous track|last song|go back a song|play the last song|back a song|previous)$").matches(t)) {
            return Quick("", listOf(Step("media", "previous", "")))
        }
        Regex("^play (?:my )?(?:playlist )?(.+?)(?: playlist)?(?: on spotify)?$").find(t)?.let {
            val playlist = t.contains("playlist")
            val q = it.groupValues[1].trim()
            if (q.isEmpty() || q == "some music" || q == "music" || q == "something") return Quick("", listOf(Step("media", "play", "")))
            if (playlist) return Quick("Playing your $q playlist, sir.", listOf(Step("spotify_playlist", q, "")))
            // "play my gym mix" could be one of sir's saved playlists
            if (MorePowers.savedPlaylist(c, q) != null) return Quick("Playing $q, sir.", listOf(Step("spotify_playlist", q, "")))
            return Quick("Playing $q, sir.", listOf(Step("play_music", q, "spotify")))
        }

        // ----- scrolling and liking in apps -----
        if (Regex("^next( video| reel| tiktok| short| post| one)?$").matches(t)) {
            val pkg = foregroundPkg()
            val music = try {
                (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive
            } catch (e: Exception) {
                false
            }
            if (t == "next" && pkg !in videoApps && music) return Quick("", listOf(Step("media", "next", "")))
            return Quick("", listOf(Step("swipe", "up", "")))
        }
        if (Regex("^(scroll|scroll down|swipe|swipe up|keep scrolling)$").matches(t)) return Quick("", listOf(Step("swipe", "up", "")))
        if (Regex("^(scroll up|swipe down|go back up|previous video|previous reel|last video)$").matches(t)) return Quick("", listOf(Step("swipe", "down", "")))
        if (Regex("^(like|heart|double tap)( this| it| that)?( post| video| reel| tiktok| one)?$").matches(t)) {
            return Quick("Liked, sir.", listOf(Step("double_tap", "", "")))
        }
        if (Regex("^(go back|back)$").matches(t)) return Quick("", listOf(Step("back", "", "")))
        if (Regex("^(go home|home|home screen|go to the home screen)$").matches(t)) return Quick("", listOf(Step("home", "", "")))
        if (Regex("^(take a |take )?screenshot$").matches(t)) return Quick("", listOf(Step("screenshot", "", "")))

        // ----- open an app, call someone -----
        Regex("^(?:open|launch|start|pull up) (?:the )?(.+?)(?: app)?$").find(t)?.let {
            val name = it.groupValues[1]
            if (MorePowers.findApp(c, name) != null) return Quick("Opening $name, sir.", listOf(Step("open_app", name, "")))
        }
        Regex("^(?:call|phone|ring|dial) (.+?)(?: please)?$").find(t)?.let {
            val who = it.groupValues[1]
            val found = MorePowers.contact(c, who)
            if (found != null) return Quick("Calling " + found.first + ", sir.", listOf(Step("call", found.second, "")))
        }

        // ----- goodbyes -----
        if (Regex("^(thanks|thank you|cheers|thank you sir|thanks mate)$").matches(t)) {
            return Quick("Always a pleasure, sir.", emptyList(), true)
        }
        if (Regex("^(that s all|thats all|that is all|that ll be all|thatll be all|goodbye|bye|good bye|dismissed|go away|never mind|nevermind|cancel|nothing|no thanks|no thank you|all done|i m good|im good)$").matches(t)) {
            return Quick("Very good, sir.", emptyList(), true)
        }
        return null
    }
}
