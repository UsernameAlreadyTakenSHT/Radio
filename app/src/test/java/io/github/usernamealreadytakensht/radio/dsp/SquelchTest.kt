package io.github.usernamealreadytakensht.radio.dsp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SquelchTest {
    private fun block() = FloatArray(200) { 1f }

    @Test
    fun withoutThresholdEverythingPasses() {
        val s = Squelch()
        val out = block()
        repeat(50) { s.apply(-90f, out, 100) }
        assertTrue(s.open)
        assertEquals(1f, out[0], 0f)
    }

    @Test
    fun closesAfterTheHoldAndFadesOut() {
        val s = Squelch(holdBlocks = 3)
        s.thresholdDb = -40f
        repeat(2) {
            val out = block()
            s.apply(-60f, out, 100)
            assertTrue(s.open)
            assertEquals(1f, out[199], 0f)
        }
        val fade = block()
        s.apply(-60f, fade, 100)
        assertFalse(s.open)
        assertTrue(fade[0] > 0.9f)
        assertEquals(0f, fade[199], 1e-6f)
        val silent = block()
        s.apply(-60f, silent, 100)
        assertTrue(silent.all { it == 0f })
    }

    @Test
    fun opensAtOnceAndFadesIn() {
        val s = Squelch(holdBlocks = 1)
        s.thresholdDb = -40f
        s.apply(-60f, block(), 100)
        assertFalse(s.open)
        val out = block()
        s.apply(-30f, out, 100)
        assertTrue(s.open)
        assertTrue(out[0] < 0.1f)
        assertEquals(1f, out[199], 1e-6f)
    }

    @Test
    fun aLevelJustUnderTheThresholdDoesNotClose() {
        val s = Squelch(holdBlocks = 2, hysteresisDb = 3f)
        s.thresholdDb = -40f
        repeat(20) { s.apply(-42f, block(), 100) }
        assertTrue(s.open)
    }

    @Test
    fun aShortFadeDoesNotClose() {
        val s = Squelch(holdBlocks = 5)
        s.thresholdDb = -40f
        repeat(10) {
            repeat(4) { s.apply(-60f, block(), 100) }
            s.apply(-30f, block(), 100)
        }
        assertTrue(s.open)
    }

    @Test
    fun turnedOffItOpensAgain() {
        val s = Squelch(holdBlocks = 1)
        s.thresholdDb = -40f
        s.apply(-60f, block(), 100)
        assertFalse(s.open)
        s.thresholdDb = null
        s.apply(-60f, block(), 100)
        assertTrue(s.open)
    }
}
