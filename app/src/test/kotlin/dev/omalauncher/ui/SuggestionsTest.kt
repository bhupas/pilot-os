package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestionsTest {
    private val quiet = SuggestionContext(hour = 14, battery = 80, charging = false, message = null, alarmSoon = true)

    private fun titles(c: SuggestionContext) = suggestions(c).map { it.title }

    private fun event(
        title: String,
        startsIn: Long,
        tomorrow: Boolean = false,
    ) = Coming(title, startsIn, startsIn + 60, "15:00", "16:00", tomorrow = tomorrow)

    @Test fun mostPressingFirst() {
        val c = quiet.copy(hour = 8, battery = 10, message = Triple("Anna", "WhatsApp", "Are you coming?"), events = listOf(event("Dentist", 20)))
        assertEquals(listOf("Reply to Anna", "Get ready for Dentist", "Battery at 10%", "Brief me on my day"), titles(c).take(4))
    }

    @Test fun anEventOnNowCanBeQuiet() {
        assertEquals("Quiet until 16:00", titles(quiet.copy(events = listOf(event("Standup", -10)))).first())
    }

    @Test fun laterTodayIsToPrepareFor() {
        assertEquals(listOf("Prepare for Review", "What's left today"), titles(quiet.copy(events = listOf(event("Review", 120)))).take(2))
        assertEquals("What's left today", titles(quiet.copy(events = listOf(event("Review", 500)))).first())
    }

    @Test fun tomorrowOnlyInTheEvening() {
        val tomorrow = listOf(event("Flight", 900, tomorrow = true))
        assertEquals("What's left today", titles(quiet.copy(events = tomorrow)).first())
        assertEquals("Tomorrow: Flight", titles(quiet.copy(hour = 19, events = tomorrow)).first())
    }

    @Test fun rainCallsAndAFullShade() {
        assertEquals("Rain coming", titles(quiet.copy(rain = 70)).first())
        assertEquals("Call back Mum", titles(quiet.copy(missedCall = "Mum")).first())
        assertEquals("Catch up on 4 notifications", titles(quiet.copy(waiting = 4)).first())
        assertEquals("Tidy my notifications", titles(quiet.copy(waiting = 2, rain = 30)).first())
    }

    @Test fun lowBatteryOnlyWhileNotCharging() {
        assertEquals("Battery at 15%", titles(quiet.copy(battery = 15)).first())
        assertEquals("What's left today", titles(quiet.copy(battery = 15, charging = true)).first())
    }

    @Test fun everyHourHasAFew() {
        assertEquals(listOf("Plan my day", "What to wear"), titles(quiet.copy(hour = 7)))
        assertEquals(listOf("Prepare for Gym", "Brief me on my day"), titles(quiet.copy(hour = 7, events = listOf(event("Gym", 300)))).take(2))
        assertEquals(listOf("What's left today", "Take a break"), titles(quiet))
        assertEquals(listOf("Plan tomorrow", "Wind down"), titles(quiet.copy(hour = 19)))
        assertEquals("No alarm for tomorrow", titles(quiet.copy(hour = 19, alarmSoon = false)).first())
        assertEquals(listOf("Quiet the phone for the night"), titles(quiet.copy(hour = 23)))
        assertEquals(listOf("Quiet the phone for the night", "No alarm for tomorrow"), titles(quiet.copy(hour = 2, alarmSoon = false)))
    }
}
