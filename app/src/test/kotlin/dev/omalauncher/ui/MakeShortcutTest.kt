package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MakeShortcutTest {
    @Test fun wordThenWhatItDoes() {
        assertEquals(Making.Widget to "water tracker, 8 glasses", makeShortcut("/widget water tracker, 8 glasses"))
        assertEquals(Making.App to "a markdown notes app", makeShortcut("  /APP a markdown notes app "))
        assertEquals(Making.Widget to "", makeShortcut("/widget"))
    }

    @Test fun createMakeAndNewToo() {
        assertEquals(Making.Widget to "water tracker", makeShortcut("/create widget water tracker"))
        assertEquals(Making.App to "notes", makeShortcut("/make app notes"))
        assertEquals(Making.Widget to "", makeShortcut("/new  widget"))
        assertNull(makeShortcut("/create"))
        assertNull(makeShortcut("/create widgets"))
    }

    @Test fun commandsNarrowAsYouType() {
        assertEquals(Making.entries, makeCommands("/"))
        assertEquals(Making.entries, makeCommands("/cre"))
        assertEquals(listOf(Making.Widget), makeCommands("/create w"))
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
}
