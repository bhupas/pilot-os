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

    @Test fun scheduleReadsWhenAndWhat() {
        val now = java.time.ZonedDateTime.of(2026, 10, 14, 9, 0, 0, 0, java.time.ZoneId.of("Europe/Copenhagen"))
        fun at(args: List<String>) = scheduleOf(args, now)?.let { (ms, daily, task) -> Triple(java.time.Instant.ofEpochMilli(ms).atZone(now.zone).toLocalDateTime().toString(), daily, task) }
        // Later today, or tomorrow once the time has passed.
        assertEquals(Triple("2026-10-14T18:30", false, "check the weather"), at(listOf("18:30", "check the weather")))
        assertEquals(Triple("2026-10-15T08:00", true, "news"), at(listOf("daily", "8:00", "news")))
        assertEquals(Triple("2026-10-14T09:20", false, "tea"), at(listOf("20m", "tea")))
        assertEquals(Triple("2026-10-20T15:00", false, "a b"), at(listOf("2026-10-20 15:00", "a", "b")))
        // No task, a time gone by, or a daily one without a clock time.
        assertNull(at(listOf("18:30")))
        assertNull(at(listOf("2026-10-01 15:00", "late")))
        assertNull(at(listOf("daily", "20m", "x")))
    }
}
