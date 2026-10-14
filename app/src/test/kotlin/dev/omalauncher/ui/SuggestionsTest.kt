package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SuggestionsTest {
    private val quiet = SuggestionContext(hour = 14, battery = 80, charging = false, message = null, event = null, alarmSoon = true)

    @Test fun aWaitingMessageComesFirst() {
        val c = quiet.copy(hour = 8, battery = 10, message = Triple("Anna", "WhatsApp", "Are you coming?"), event = "Dentist" to 20L)
        assertEquals("Reply to Anna", pickSuggestion(c)?.title)
    }

    @Test fun anEventWithinTheHourBeforeTheBattery() {
        val c = quiet.copy(battery = 10, event = "Dentist" to 20L, eventTime = "15:00")
        assertEquals("Get ready for Dentist", pickSuggestion(c)?.title)
    }

    @Test fun aLaterEventIsNoReason() {
        assertNull(pickSuggestion(quiet.copy(event = "Dentist" to 90L)))
    }

    @Test fun lowBatteryOnlyWhileNotCharging() {
        assertEquals("Battery at 15%", pickSuggestion(quiet.copy(battery = 15))?.title)
        assertNull(pickSuggestion(quiet.copy(battery = 15, charging = true)))
    }

    @Test fun theTimeOfDayLast() {
        assertEquals("Brief me on my day", pickSuggestion(quiet.copy(hour = 7))?.title)
        assertEquals("No alarm for tomorrow", pickSuggestion(quiet.copy(hour = 22, alarmSoon = false))?.title)
        assertNull(pickSuggestion(quiet.copy(hour = 22)))
    }
}
