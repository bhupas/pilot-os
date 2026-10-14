package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MakeShortcutTest {
    @Test fun wordThenWhatItDoes() {
        assertEquals(Making.Widget to "water tracker, 8 glasses", makeShortcut("/widget water tracker, 8 glasses"))
        assertEquals(Making.App to "a markdown notes app", makeShortcut("  /APP a markdown notes app "))
        assertEquals(Making.Widget to "", makeShortcut("/widget"))
        // Two letters do it too.
        assertEquals(Making.Widget to "water tracker", makeShortcut("/wi water tracker"))
        assertEquals(Making.App to "", makeShortcut("/AP"))
    }

    @Test fun createMakeAndNewToo() {
        assertEquals(Making.Widget to "water tracker", makeShortcut("/create widget water tracker"))
        assertEquals(Making.App to "notes", makeShortcut("/make app notes"))
        assertEquals(Making.Widget to "", makeShortcut("/new  widget"))
        assertNull(makeShortcut("/create"))
        assertNull(makeShortcut("/create widgets"))
    }

    @Test fun miniAppsAreWidgetsAndWebAppsAreApps() {
        assertEquals(Making.Widget to "water tracker", makeShortcut("/create mini app water tracker"))
        assertEquals(Making.Widget to "", makeShortcut("/mini-app"))
        assertEquals(Making.App to "notes", makeShortcut("/new web app notes"))
        assertNull(makeShortcut("/create mini"))
    }

    @Test fun searchCommandsScopeWhatsFound() {
        assertEquals(SearchScope.Linux to "", searchScope("/linux"))
        assertEquals(SearchScope.Contacts to "anna b", searchScope(" /Contacts  anna b "))
        assertEquals(SearchScope.Mini to "po", searchScope("/mini po"))
        assertEquals(SearchScope.Linux to "cl", searchScope("/li cl"))
        assertEquals(SearchScope.Contacts to "", searchScope("/co"))
        assertNull(searchScope("/lin"))
        assertNull(searchScope("linux"))
        // Making one wins: "/mini app" is a mini app to make.
        assertNull(searchScope("/mini app water"))
    }

    @Test fun searchCommandsNarrowAsYouType() {
        assertEquals(SearchScope.entries, scopeCommands("/"))
        assertEquals(listOf(SearchScope.Contacts), scopeCommands("/c"))
        assertEquals(listOf(SearchScope.Linux), scopeCommands("/L"))
        assertEquals(emptyList<SearchScope>(), scopeCommands("/co"))
        assertEquals(emptyList<SearchScope>(), scopeCommands("/linux"))
        assertEquals(emptyList<SearchScope>(), scopeCommands("/x"))
        assertEquals(EnterAction.Scope(SearchScope.Mini), enterAction("/m", linux = true))
        assertEquals(EnterAction.Stay, enterAction("/mi", linux = true))
        assertEquals(EnterAction.Stay, enterAction("/mini po", linux = true))
    }

    @Test fun commandsNarrowAsYouType() {
        assertEquals(Making.entries, makeCommands("/"))
        assertEquals(Making.entries, makeCommands("/cre"))
        assertEquals(listOf(Making.Widget), makeCommands("/create wi"))
        // "w" could still be a widget or a web app.
        assertEquals(Making.entries, makeCommands("/create w"))
        assertEquals(listOf(Making.Widget), makeCommands("/create mini"))
        assertEquals(listOf(Making.App), makeCommands("/a"))
        assertEquals(emptyList<Making>(), makeCommands("/create widget water"))
        assertEquals(emptyList<Making>(), makeCommands("create"))
    }

    @Test fun anythingElseIsNot() {
        assertNull(makeShortcut("/"))
        assertNull(makeShortcut("/wifi"))
        assertNull(makeShortcut("/widgets"))
        assertNull(makeShortcut("/tool water"))
        assertNull(makeShortcut("widget water"))
    }

    @Test
    fun webAddressesOpenAndSumsAndWordsDont() {
        assertEquals("https://github.com", webAddress("github.com"))
        assertEquals("https://en.wikipedia.org/wiki/Pilot", webAddress(" en.wikipedia.org/wiki/Pilot "))
        assertEquals("http://localhost:3000", webAddress("http://localhost:3000"))
        assertNull(webAddress("1.5"))
        assertNull(webAddress("2.5*3"))
        assertNull(webAddress("github"))
        assertNull(webAddress("open github.com"))
    }
}
