package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyHoldTest {
    @Test fun aPressAndLiftTaps() {
        val hold = KeyHold()
        assertFalse(hold.press(0, longPresses = true))
        assertEquals(true, hold.lift())
    }

    @Test fun holdingLongPressesOnceAndThenDoesntTap() {
        val hold = KeyHold()
        hold.press(0, longPresses = true)
        assertTrue(hold.press(1, longPresses = true))
        assertFalse(hold.press(2, longPresses = true))
        assertEquals(false, hold.lift())
    }

    @Test fun holdingWithoutALongPressStillTaps() {
        val hold = KeyHold()
        hold.press(0, longPresses = false)
        assertFalse(hold.press(1, longPresses = false))
        assertEquals(true, hold.lift())
    }

    @Test fun aLiftWhosePressWentElsewhereIsntOurs() {
        // The Enter that opened a screen lifts on whatever has focus there.
        assertNull(KeyHold().lift())
        val hold = KeyHold()
        hold.press(0, longPresses = true)
        hold.cancel()
        assertNull(hold.lift())
        assertFalse(KeyHold().press(1, longPresses = true))
    }

    @Test fun aNewPressStartsOver() {
        val hold = KeyHold()
        hold.press(0, longPresses = true)
        hold.press(1, longPresses = true)
        hold.lift()
        hold.press(0, longPresses = true)
        assertEquals(true, hold.lift())
    }
}
