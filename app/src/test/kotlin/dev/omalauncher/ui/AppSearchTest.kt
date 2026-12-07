package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSearchTest {
    private val apps = listOf("Firefox", "Visual Studio Code", "Files", "Claude Code", "Settings", "btop", "Calculator", "Calendar")

    private fun top(query: String) = rankMatches(apps, query, { it }).firstOrNull()

    private fun opensApp(query: String) = top(query)?.let { isStrongMatch(it.second, query) } == true

    @Test fun prefixOpensApp() {
        assertEquals("Firefox", top("fire")?.first)
        assertTrue(opensApp("fire"))
    }

    @Test fun initialsOpenApp() {
        assertEquals("Visual Studio Code", top("vsc")?.first)
        assertTrue(opensApp("vsc"))
    }

    @Test fun wordPrefixOpensApp() {
        assertEquals("Visual Studio Code", top("studio")?.first)
        assertTrue(opensApp("claude code"))
    }

    @Test fun sentencesGoToTheAgent() {
        assertFalse(opensApp("fix my wifi"))
        assertFalse(opensApp("why is the build failing"))
    }

    @Test fun weakMatchesShowButDontOpen() {
        // A subsequence still lists Firefox, but Enter asks the agent.
        assertEquals("Firefox", top("ffx")?.first)
        assertFalse(opensApp("ffx"))
    }

    @Test fun exactBeatsPrefixAndShorterWins() {
        assertEquals("Files", top("fi")?.first)
        assertEquals("Files", top("files")?.first)
        assertEquals("Calendar", rankMatches(apps + "Cal", "calendar", { it }).first().first)
    }

    @Test fun boostReordersWithinATier() {
        val ranked = rankMatches(apps, "cal", { it }, boost = { if (it == "Calendar") 50 else 0 })
        assertEquals("Calendar", ranked.first().first)
    }

    @Test fun boostNeverCrossesTiers() {
        // "co" starts a word of both Code apps but is only a subsequence of Calculator.
        val ranked = rankMatches(apps, "co", { it }, boost = { if (it == "Calculator") 99 else 0 })
        assertEquals("Calculator", ranked.last().first)
    }

    @Test fun aliasFindsWorkCopy() {
        // The same app in the personal and the work profile; only the work one has the alias.
        val copies = listOf("WhatsApp" to null, "WhatsApp" to "WhatsApp work")
        val ranked = { q: String, boost: (Pair<String, String?>) -> Int -> rankMatches(copies, q, { it.first }, boost, alias = { it.second }) }
        assertEquals(2, ranked("whatsapp") { 0 }.size)
        // Both match the plain name equally, so recent use decides which Enter opens.
        assertEquals("WhatsApp work", ranked("whatsapp") { if (it.second != null) 50 else 0 }.first().first.second)
        assertEquals(listOf("WhatsApp work"), ranked("work") { 0 }.map { it.first.second })
        assertEquals(listOf("WhatsApp work"), ranked("whatsapp work") { 0 }.map { it.first.second })
    }

    @Test fun oneTypoStillFinds() {
        val more = apps + "Spotify"
        assertEquals("Spotify", rankMatches(more, "spotfy", { it }).first().first)
        assertEquals("Firefox", rankMatches(more, "fierfox", { it }).first().first)
        assertEquals("Calculator", rankMatches(more, "calcualtor", { it }).first().first)
        // Short words would match too much, and a typo never opens on Enter.
        assertTrue(rankMatches(more, "fxe", { it }).none { it.first == "Firefox" })
        assertFalse(opensApp("calcualtor"))
    }

    @Test fun keywordsFindByTypeBelowNames() {
        val items = listOf("Webull" to listOf("app"), "Notes" to listOf("mini app", "widget"), "Groceries" to listOf("web app"))
        val ranked = { q: String -> rankMatches(items, q, { it.first }, keywords = { it.second }).map { it.first.first } }
        assertEquals(listOf("Notes"), ranked("mini"))
        assertEquals(listOf("Notes"), ranked("widgets"))
        // The name Webull starts with "web": it comes before the web app found by its type.
        assertEquals(listOf("Webull", "Groceries"), ranked("web"))
        // One letter is a name to start, not a type.
        assertEquals(listOf("Webull"), ranked("w"))
        // Punctuation alone names no type.
        assertTrue(ranked("??").isEmpty())
    }

    @Test fun descriptionsFindBelowNamesAndKeywords() {
        val items = listOf("Maps" to "Maps & navigation", "Navigator" to null, "Weather" to "Forecast for your city", "Notes" to "To-do and journal")
        val ranked = { q: String -> rankMatches(items, q, { it.first }, keywords = { if (it.first == "Notes") listOf("mini app") else emptyList() }, description = { it.second }).map { it.first.first } }
        // The name first, then what only its description says.
        assertEquals(listOf("Navigator", "Maps"), ranked("navi"))
        assertEquals(listOf("Weather"), ranked("forecast city"))
        // Every word must be there, and common or short words alone find nothing.
        assertTrue(ranked("forecast tomorrow").isEmpty())
        assertTrue(ranked("for").isEmpty())
        // A description never opens the app on Enter.
        assertFalse(isStrongMatch(rankMatches(items, "journal", { it.first }, description = { it.second }).first().second, "journal"))
    }

    @Test fun noMatchIsEmpty() {
        assertTrue(rankMatches(apps, "zzz", { it }).isEmpty())
        assertTrue(rankMatches(apps, "  ", { it }).isEmpty())
    }

    @Test fun accentsMatchWithoutThem() {
        assertEquals("cafe", fold("Café"))
        val named = listOf("Café", "Calendar")
        assertEquals("Café", rankMatches(named, "cafe", { it }).first().first)
        assertEquals("Café", rankMatches(named, "Café", { it }).first().first)
        assertEquals("Café Deluxe", rankMatches(listOf("Café Deluxe"), "cafe", { it }).first().first)
        // "cal" is still Calendar: folding does not invent letters.
        assertEquals("Calendar", rankMatches(named, "cal", { it }).first().first)
    }
}
