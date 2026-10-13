package dev.omalauncher

import dev.omalauncher.ui.Scheduled
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduledAskTest {
    private val day = 24 * 60 * 60 * 1000L

    @Test
    fun missedOneOffsGoAndDailyOnesMoveToTheirNextTime() {
        val now = 10 * day + 500
        val tasks =
            listOf(
                Scheduled(1, "later", now + 1000),
                Scheduled(2, "missed", now - 1000),
                Scheduled(3, "every day", now - 3 * day - 100, daily = true),
            )
        assertEquals(
            listOf(Scheduled(1, "later", now + 1000), Scheduled(3, "every day", now + day - 100, daily = true)),
            ScheduledAsk.upcoming(tasks, now),
        )
    }

    @Test
    fun nextAtIsAlwaysAfterNow() {
        assertEquals(5 * day, ScheduledAsk.nextAt(4 * day, 4 * day))
        assertEquals(9 * day, ScheduledAsk.nextAt(9 * day, 0))
    }
}
