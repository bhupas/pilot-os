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

    @Test fun anythingElseIsNot() {
        assertNull(makeShortcut("/"))
        assertNull(makeShortcut("/wifi"))
        assertNull(makeShortcut("/widgets"))
        assertNull(makeShortcut("/tool water"))
        assertNull(makeShortcut("widget water"))
    }
}
