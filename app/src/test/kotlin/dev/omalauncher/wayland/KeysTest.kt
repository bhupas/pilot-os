package dev.omalauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeysTest {
    @Test fun typesUsCharactersOnUsKeys() {
        assertEquals(Keys.KEY_SLASH to false, Keys.forChar('/'))
        assertEquals(Keys.KEY_MINUS to false, Keys.forChar('-'))
        assertEquals(3 to true, Keys.forChar('@'))
        assertNull(Keys.forChar('æ'))
    }

    @Test fun typesDanishCharactersOnDanishKeys() {
        val dk = KeyLayout.DK
        assertEquals(39 to false, Keys.forChar('æ', dk))
        assertEquals(40 to true, Keys.forChar('Ø', dk))
        assertEquals(26 to false, Keys.forChar('å', dk))
        // / is Shift+7 and - is where US has /.
        assertEquals(8 to true, Keys.forChar('/', dk))
        assertEquals(Keys.KEY_SLASH to false, Keys.forChar('-', dk))
        assertEquals(Keys.KEY_102ND to false, Keys.forChar('<', dk))
        assertEquals(Keys.KEY_102ND to true, Keys.forChar('>', dk))
    }

    @Test fun leavesAltGrAndDeadKeysToSpareKeys() {
        val dk = KeyLayout.DK
        for (c in "@\${}[]\\|~^`´¨€") assertNull("$c", Keys.forChar(c, dk))
        assertNull(Keys.forChar(Keys.NONE, dk))
    }

    @Test fun everyLayoutHasACharacterForEachKey() {
        for (layout in KeyLayout.entries) {
            assertEquals(layout.id, layout.unshifted.length, layout.shifted.length)
            assertEquals(layout.id, Keys.forChar(' ', layout)?.first, 57)
        }
    }

    @Test fun unknownLayoutsAreUs() {
        assertEquals(KeyLayout.US, KeyLayout.of("xx"))
        assertEquals(KeyLayout.US, KeyLayout.of(null))
        assertEquals(KeyLayout.DK, KeyLayout.of("dk"))
    }

    @Test
    fun autoFollowsTheKeyboardThenTheLanguage() {
        org.junit.Assert.assertEquals(KeyLayout.DK, KeyLayout.auto(listOf("da-DK"), "en"))
        org.junit.Assert.assertEquals(KeyLayout.US, KeyLayout.auto(listOf("en-US"), "da"))
        org.junit.Assert.assertEquals(KeyLayout.DK, KeyLayout.auto(emptyList(), "da"))
        org.junit.Assert.assertEquals(KeyLayout.US, KeyLayout.auto(emptyList(), "de"))
    }
}
