package com.example.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HearingTest {
    @Test
    fun commandAfterNameKeepsTheCommand() {
        assertEquals("what's the time", WakeWords.commandAfter("Jarvis what's the time", 1))
        assertEquals("set a timer for 5 minutes", WakeWords.commandAfter("hey Jarvis, set a timer for 5 minutes", 1))
        // the recognizer gets a little audio from before the name: anything before it is dropped
        assertEquals("play music", WakeWords.commandAfter("so Jarvis play music", 1))
        assertNull(WakeWords.commandAfter("what's the time", 1))
    }

    @Test
    fun nameAloneLeavesNothing() {
        assertEquals("", WakeWords.commandAfter("Jarvis", 1))
        assertEquals("", WakeWords.commandAfter("hey Jarvis.", 1))
    }

    @Test
    fun stripLeadingOnlyRemovesAGreeting() {
        assertEquals("turn on the torch", WakeWords.stripLeading("Jarvis, turn on the torch"))
        assertEquals("turn on the torch", WakeWords.stripLeading("Hey Jarvis turn on the torch"))
        // the name in the middle of a sentence is part of the sentence
        assertEquals("tell mum Jarvis says hi", WakeWords.stripLeading("tell mum Jarvis says hi"))
    }

    @Test
    fun sensitivityMapsToEngineNumbers() {
        assertEquals(0.40f, WakeEngine.threshold(0), 1e-4f)
        assertEquals(0.25f, WakeEngine.threshold(50), 1e-4f)
        assertEquals(0.10f, WakeEngine.threshold(100), 1e-4f)
        assertEquals(2.0f, WakeEngine.boost(50), 1e-4f)
        // more sensitive always means a lower threshold and a higher boost
        for (s in 0 until 100) {
            assertTrue(WakeEngine.threshold(s + 1) < WakeEngine.threshold(s))
            assertTrue(WakeEngine.boost(s + 1) > WakeEngine.boost(s))
        }
    }

    @Test
    fun duckLowersButNeverMutesOrRaises() {
        assertEquals(3, Duck.quiet(12, 15))
        assertEquals(1, Duck.quiet(1, 15))
        assertEquals(2, Duck.quiet(2, 15))
        assertEquals(1, Duck.quiet(5, 4))
        assertFalse(Duck.quiet(10, 15) > 10)
    }
}
