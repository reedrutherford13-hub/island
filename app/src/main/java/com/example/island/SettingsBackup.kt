package com.example.island

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

// Saves every setting (look, voice, hearing, routines, playlists, notes) to a file you pick, and loads it back.
// API keys are never included: they live in encrypted storage that stays on this phone.
object SettingsBackup {
    private const val PREFS = "orb"
    // things that are not settings: the chat log and timing logs stay out of the file
    private val skip = setOf("chat", "timing_log", "groq_key")

    fun toJson(c: Context): String = encode(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all, System.currentTimeMillis())

    // returns how many settings were restored, or -1 if the file isn't a Jarvis backup
    fun fromJson(c: Context, text: String): Int {
        val vals = decode(text) ?: return -1
        val ed = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        for ((k, v) in vals) {
            @Suppress("UNCHECKED_CAST")
            when (v) {
                is Boolean -> ed.putBoolean(k, v)
                is Int -> ed.putInt(k, v)
                is Long -> ed.putLong(k, v)
                is Float -> ed.putFloat(k, v)
                is String -> ed.putString(k, v)
                is Set<*> -> ed.putStringSet(k, v as Set<String>)
            }
        }
        ed.apply()
        return vals.size
    }

    fun encode(all: Map<String, *>, savedAt: Long): String {
        val vals = JSONObject()
        for ((k, v) in all) {
            if (k in skip || v == null) continue
            val o = JSONObject()
            when (v) {
                is Boolean -> o.put("t", "b").put("v", v)
                is Int -> o.put("t", "i").put("v", v)
                is Long -> o.put("t", "l").put("v", v)
                is Float -> o.put("t", "f").put("v", v.toDouble())
                is String -> o.put("t", "s").put("v", v)
                is Set<*> -> o.put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
                else -> continue
            }
            vals.put(k, o)
        }
        return JSONObject().put("app", "jarvis").put("format", 1).put("savedAt", savedAt)
            .put("settings", vals).toString(2)
    }

    // null if the text isn't a Jarvis backup
    fun decode(text: String): Map<String, Any>? {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            return null
        }
        if (root.optString("app") != "jarvis") return null
        val vals = root.optJSONObject("settings") ?: return null
        val out = LinkedHashMap<String, Any>()
        for (k in vals.keys()) {
            if (k in skip) continue
            val o = vals.optJSONObject(k) ?: continue
            out[k] = when (o.optString("t")) {
                "b" -> o.optBoolean("v")
                "i" -> o.optInt("v")
                "l" -> o.optLong("v")
                "f" -> o.optDouble("v").toFloat()
                "s" -> o.optString("v")
                "ss" -> {
                    val a = o.optJSONArray("v") ?: JSONArray()
                    (0 until a.length()).map { a.optString(it) }.toSet()
                }
                else -> continue
            }
        }
        return out
    }

    fun write(c: Context, uri: Uri): Boolean = try {
        c.contentResolver.openOutputStream(uri, "wt")?.use { it.write(toJson(c).toByteArray(Charsets.UTF_8)) }
        true
    } catch (e: Exception) {
        false
    }

    fun read(c: Context, uri: Uri): Int = try {
        val text = c.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        fromJson(c, text)
    } catch (e: Exception) {
        -1
    }
}
