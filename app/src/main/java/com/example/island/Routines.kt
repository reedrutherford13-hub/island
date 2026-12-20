package com.example.island

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

// a routine: say the phrase and every step runs in order
class Routine(var phrase: String, val steps: MutableList<Step>)

// one kind of step the routine editor offers
data class StepKind(val action: String, val label: String, val targetHint: String, val extraHint: String, val choices: List<String> = emptyList())

object Routines {
    val kinds = listOf(
        StepKind("say", "Say something", "What he says", ""),
        StepKind("wait", "Wait", "Seconds", ""),
        StepKind("open_app", "Open an app", "App name", ""),
        StepKind("spotify_playlist", "Play my playlist", "Playlist name", ""),
        StepKind("play_music", "Play a song or artist", "Song or artist", "App (blank for Spotify)"),
        StepKind("media", "Music control", "", "", listOf("play", "pause", "next", "previous")),
        StepKind("volume_set", "Set volume", "0 to 100", ""),
        StepKind("brightness", "Set brightness", "1 to 100, or auto", ""),
        StepKind("flashlight_on", "Flashlight on", "", ""),
        StepKind("flashlight_off", "Flashlight off", "", ""),
        StepKind("wifi", "Wi-Fi", "", "", listOf("on", "off")),
        StepKind("bluetooth", "Bluetooth", "", "", listOf("on", "off")),
        StepKind("dnd", "Do Not Disturb", "", "", listOf("on", "off")),
        StepKind("timer", "Timer", "Seconds", "Label"),
        StepKind("alarm", "Alarm", "Time like 07:30", "Label"),
        StepKind("weather", "Weather report", "City (blank for Maryville)", ""),
        StepKind("news", "News headlines", "Topic (blank for top news)", ""),
        StepKind("sports", "Sports scores", "League like nfl or nba", "Team (optional)"),
        StepKind("calendar_today", "Today's calendar", "Days ahead (1)", ""),
        StepKind("navigate", "Directions", "Place", ""),
        StepKind("open_url", "Open a website", "Web address", ""),
        StepKind("call", "Call someone", "Contact name", ""),
        StepKind("text", "Text someone (asks first)", "Contact name", "Message"),
        StepKind("tap_text", "Tap a button", "Words on the button", ""),
        StepKind("swipe", "Swipe", "", "", listOf("up", "down", "left", "right")),
        StepKind("double_tap", "Double tap (like)", "", ""),
        StepKind("type_text", "Type text", "Text", ""),
        StepKind("back", "Back button", "", ""),
        StepKind("home", "Home button", "", "")
    )

    fun kind(action: String): StepKind? = kinds.firstOrNull { it.action == action }

    fun label(s: Step): String {
        val k = kind(s.action)
        val name = k?.label ?: s.action
        val bits = listOf(s.target, s.extra).filter { it.isNotBlank() }
        return if (bits.isEmpty()) name else name + ": " + bits.joinToString(" · ")
    }

    fun load(c: Context): MutableList<Routine> {
        val out = ArrayList<Routine>()
        try {
            val a = JSONArray(c.getSharedPreferences("orb", Context.MODE_PRIVATE).getString("routines", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val steps = ArrayList<Step>()
                val sa = o.optJSONArray("steps") ?: JSONArray()
                for (j in 0 until sa.length()) {
                    val so = sa.getJSONObject(j)
                    steps.add(Step(so.optString("action"), so.optString("target"), so.optString("extra")))
                }
                out.add(Routine(o.optString("phrase"), steps))
            }
        } catch (e: Exception) {
        }
        return out
    }

    fun save(c: Context, list: List<Routine>) {
        val a = JSONArray()
        for (r in list) {
            val sa = JSONArray()
            for (s in r.steps) sa.put(JSONObject().put("action", s.action).put("target", s.target).put("extra", s.extra))
            a.put(JSONObject().put("phrase", r.phrase).put("steps", sa))
        }
        c.getSharedPreferences("orb", Context.MODE_PRIVATE).edit().putString("routines", a.toString()).apply()
    }

    fun norm(s: String): String =
        s.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()

    // the routine whose phrase sir just said, if any
    fun match(c: Context, said: String): Routine? {
        val s = norm(WakeWords.stripLeading(said))
        if (s.isEmpty()) return null
        val all = load(c).filter { norm(it.phrase).isNotEmpty() && it.steps.isNotEmpty() }
        all.firstOrNull { norm(it.phrase) == s }?.let { return it }
        // a phrase of two or more words said inside a slightly longer sentence
        return all.filter { val p = norm(it.phrase); p.contains(' ') && (" $s ").contains(" $p ") && s.length <= p.length + 14 }
            .maxByOrNull { it.phrase.length }
    }
}
