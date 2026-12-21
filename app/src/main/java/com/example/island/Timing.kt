package com.example.island

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

// Stopwatch for every request: when each stage happened, in milliseconds from the start.
// The last 20 requests are kept on the phone (never sent anywhere) and shown on the hidden debug screen.
object Timing {
    // stage keys in the order they normally happen, with the words shown on the debug screen
    val STAGES = listOf(
        "wake" to "Wake word heard",
        "orb" to "Orb visible",
        "listen" to "Listening",
        "speech_end" to "You stopped talking",
        "transcript" to "Transcript ready",
        "ai_sent" to "Sent to AI",
        "first_token" to "First AI reply",
        "answer" to "Answer text ready",
        "first_audio" to "First audio out",
        "done" to "Finished speaking"
    )
    private const val KEY = "timing_log"
    private const val KEEP = 20

    private var app: Context? = null
    private var cur: JSONObject? = null
    private var t0 = 0L
    private val lock = Any()

    fun init(c: Context) {
        if (app == null) app = c.applicationContext
    }

    fun now(): Long = SystemClock.elapsedRealtime()

    // starts a new request. source: wake, tap, typed, announce. at: when it really began (elapsedRealtime)
    fun start(source: String, at: Long = now()) = synchronized(lock) {
        save()
        t0 = at
        cur = JSONObject().put("at", System.currentTimeMillis() - (now() - at)).put("source", source).put("marks", JSONObject())
        if (source == "wake") mark("wake", at)
    }

    // records a stage once per request (the first time counts)
    fun mark(stage: String, at: Long = now()) = synchronized(lock) {
        val c = cur ?: return@synchronized
        val m = c.getJSONObject("marks")
        if (!m.has(stage)) m.put(stage, (at - t0).coerceAtLeast(0L))
    }

    fun note(key: String, value: String) = synchronized(lock) {
        cur?.put(key, value.take(120))
    }

    fun active(): Boolean = synchronized(lock) { cur != null }

    // closes the current request and stores it
    fun finish() = synchronized(lock) {
        val c = cur ?: return@synchronized
        if (!c.getJSONObject("marks").has("done")) mark("done")
        save()
    }

    private fun save() {
        val c = cur ?: return
        cur = null
        val ctx = app ?: return
        if (c.getJSONObject("marks").length() == 0) return
        try {
            val p = ctx.getSharedPreferences("orb", Context.MODE_PRIVATE)
            val a = JSONArray(p.getString(KEY, "[]") ?: "[]")
            a.put(c)
            while (a.length() > KEEP) a.remove(0)
            p.edit().putString(KEY, a.toString()).apply()
        } catch (e: Exception) {
        }
    }

    // newest first
    fun all(c: Context): List<JSONObject> {
        val a = try {
            JSONArray(c.getSharedPreferences("orb", Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]")
        } catch (e: Exception) {
            JSONArray()
        }
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.reversed()
    }

    fun clear(c: Context) {
        c.getSharedPreferences("orb", Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    // the numbers that matter, matching the speed targets
    fun headline(r: JSONObject): List<Pair<String, Long?>> {
        val m = r.optJSONObject("marks") ?: JSONObject()
        fun d(a: String, b: String): Long? = if (m.has(a) && m.has(b)) m.getLong(b) - m.getLong(a) else null
        return listOf(
            "Wake to orb" to d("wake", "orb"),
            "Stop talking to transcript" to d("speech_end", "transcript"),
            "Transcript to first AI reply" to d("transcript", "first_token"),
            "Stop talking to first audio" to d("speech_end", "first_audio")
        )
    }

    fun asText(c: Context): String {
        val sb = StringBuilder()
        val fmt = java.text.SimpleDateFormat("MMM d h:mm:ss a", java.util.Locale.US)
        for (r in all(c)) {
            sb.append(fmt.format(java.util.Date(r.optLong("at")))).append("  ").append(r.optString("source"))
            if (r.has("route")) sb.append(" / ").append(r.optString("route"))
            if (r.has("engine")) sb.append(" / ").append(r.optString("engine"))
            sb.append('\n')
            if (r.has("heard")) sb.append("  heard: ").append(r.optString("heard")).append('\n')
            val m = r.optJSONObject("marks") ?: JSONObject()
            for ((k, label) in STAGES) if (m.has(k)) sb.append("  ").append(label).append(": ").append(m.getLong(k)).append(" ms\n")
            for ((label, v) in headline(r)) if (v != null) sb.append("  = ").append(label).append(": ").append(v).append(" ms\n")
            sb.append('\n')
        }
        return sb.toString()
    }
}
