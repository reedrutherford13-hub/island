package com.example.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsBackupTest {
    @Test
    fun everyTypeSurvivesARoundTrip() {
        val prefs = mapOf<String, Any>(
            "size" to 1.35f,
            "hue2" to 205,
            "specks" to 3500,
            "wake_on" to true,
            "last_seen" to 1766300000000L,
            "voice" to "en-gb-x-rjs-local",
            "playlists" to setOf("Focus", "Gym"),
        )
        val back = SettingsBackup.decode(SettingsBackup.encode(prefs, 1L))!!
        assertEquals(prefs, back)
    }

    @Test
    fun keysAndLogsAreNeverWritten() {
        val text = SettingsBackup.encode(mapOf("groq_key" to "gsk_secret", "chat" to "[...]", "timing_log" to "[]", "sens" to 1), 1L)
        assertFalse(text.contains("gsk_secret"))
        assertEquals(mapOf<String, Any>("sens" to 1), SettingsBackup.decode(text))
    }

    @Test
    fun otherFilesAreRefused() {
        assertNull(SettingsBackup.decode("not json"))
        assertNull(SettingsBackup.decode("{\"app\":\"something else\",\"settings\":{}}"))
    }
}
