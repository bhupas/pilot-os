package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidCommandsTest {
    @Test fun clockTimesAsTyped() {
        assertEquals(7 to 30, clockOf("7:30"))
        assertEquals(7 to 30, clockOf("0730"))
        assertEquals(9 to 30, clockOf("930"))
        assertEquals(18 to 0, clockOf("18"))
        assertNull(clockOf("24:00"))
        assertNull(clockOf("7:5"))
        assertNull(clockOf("seven"))
    }

    @Test fun timerDurations() {
        assertEquals(90, durationOf("90"))
        assertEquals(300, durationOf("5m"))
        assertEquals(5400, durationOf("1h30m"))
        assertEquals(150, durationOf("2m 30s"))
        assertNull(durationOf("5 minutes"))
        assertNull(durationOf("0"))
        assertNull(durationOf("2d"))
    }
}
