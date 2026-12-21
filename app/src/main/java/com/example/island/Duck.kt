package com.example.island

import android.content.Context
import android.media.AudioManager

// Turns music and video down while the orb is open so Jarvis can hear, then puts it back.
// It only restores the volume if sir didn't change it himself in the meantime.
object Duck {
    private var saved = -1
    private var ducked = -1

    fun down(c: Context) {
        if (!c.getSharedPreferences("orb", Context.MODE_PRIVATE).getBoolean("duck", true)) return
        try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (!am.isMusicActive) return
            val now = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = quiet(now, max)
            if (target >= now) return
            if (saved < 0) saved = now
            ducked = target
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        } catch (e: Exception) {
        }
    }

    fun up(c: Context) {
        if (saved < 0) return
        try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == ducked) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0)
            }
        } catch (e: Exception) {
        }
        saved = -1
        ducked = -1
    }

    // about a fifth of the volume, never below 1 step
    fun quiet(now: Int, max: Int): Int = maxOf(1, minOf(now, max / 5))
}
