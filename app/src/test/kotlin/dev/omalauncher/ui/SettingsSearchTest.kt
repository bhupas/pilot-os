package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private fun titles(query: String) = searchSettingEntries(query).map { it.title }

    @Test fun titleStartFirstThenInside() {
        assertEquals("Blur", titles("blur").first())
        // "Dim wallpaper" has it inside its title, "Wallpaper and themes" starts with it.
        assertEquals(listOf("Wallpaper and themes", "Dim wallpaper"), titles("wallpaper").take(2))
    }

    @Test fun otherWordsAndPagesFindRows() {
        assertTrue("Wallpaper and themes" in titles("font"))
        assertTrue("Hidden apps" in titles("unhide"))
        assertEquals(listOf("Swipe down", "Double tap", "Long press", "Haptic feedback"), titles("gestures"))
        assertEquals(listOf("Haptic feedback"), titles("vibration"))
    }

    @Test fun eachResultOpensItsPage() {
        assertEquals(SettingsPage.Gestures, searchSettingEntries("long press").single().page)
        assertEquals(null, searchSettingEntries("permissions").single().page)
    }

    @Test fun nothingForBlankOrUnknown() {
        assertEquals(emptyList<String>(), titles("  "))
        assertEquals(emptyList<String>(), titles("zzz"))
    }
}
