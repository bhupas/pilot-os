package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GtkCssTest {
    private fun named(css: String) =
        Regex("""@define-color (\w+) ([^;]+);""").findAll(css).associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun darkThemeColorsEverySurface() {
        val c = named(gtkCss(mapOf("mode" to "dark", "background" to "#1a1b26", "foreground" to "#a9b1d6", "accent" to "#7aa2f7", "red" to "#f7768e")))
        assertEquals("#1a1b26", c["window_bg_color"])
        // The header bar is the top app bar: flush with the window, as on Android.
        assertEquals("#1a1b26", c["headerbar_bg_color"])
        assertEquals("#a9b1d6", c["card_fg_color"])
        // Cards a step towards the foreground, menus and dialogs two.
        assertEquals(ThemeColors.mix("#1a1b26", "#a9b1d6", 0.08), c["card_bg_color"])
        assertEquals(ThemeColors.mix("#1a1b26", "#a9b1d6", 0.14), c["popover_bg_color"])
        assertEquals("#7aa2f7", c["accent_bg_color"])
        // A light accent takes black text, a dark one white.
        assertEquals("#000000", c["accent_fg_color"])
        assertEquals("#f7768e", c["destructive_bg_color"])
        assertEquals("rgba(0,0,6,0.36)", c["card_shade_color"])
    }

    @Test fun lightThemeWithDarkAccent() {
        val c = named(gtkCss(mapOf("mode" to "light", "background" to "#eff1f5", "foreground" to "#4c4f69", "accent" to "#1e66f5", "red" to "#d20f39")))
        assertEquals("#ffffff", c["accent_fg_color"])
        assertEquals("#ffffff", c["destructive_fg_color"])
        assertEquals("rgba(0,0,6,0.07)", c["card_shade_color"])
    }

    @Test fun keepsAnythingButHexOutOfTheCss() {
        val css = gtkCss(mapOf("background" to "#000000; } window { background: url('/x')", "blue" to "#7aa2f7"))
        assertFalse("url" in css)
        val c = named(css)
        assertEquals("#222226", c["window_bg_color"])
        assertEquals("#7aa2f7", c["accent_bg_color"])
    }
}
