package dev.omalauncher.wayland

import android.view.KeyEvent

/**
 * The layouts Linux windows can get keys in, by their XKB name: style.toml's keyboard.layout. The
 * keymap is compiled in it ([dev.omalauncher.linux.KeymapFiles]), and the soft keyboard's text is typed
 * with its keys ([Keys.forChar]). [unshifted] and [shifted] are what each of [Keys]'s typing keys
 * gives, with [Keys.NONE] for a dead key, which would wait for the next one instead of typing.
 */
enum class KeyLayout(
    val id: String,
    internal val unshifted: String,
    internal val shifted: String,
) {
    US(
        "us",
        "1234567890-=qwertyuiop[]asdfghjkl;'`\\zxcvbnm,./ ${Keys.NONE}",
        "!@#$%^&*()_+QWERTYUIOP{}ASDFGHJKL:\"~|ZXCVBNM<>? ${Keys.NONE}",
    ),

    /** Danish: æ, ø and å on their own keys, AltGr for @, $, {, [, ], } and the backslash. */
    DK(
        "dk",
        "1234567890+${Keys.NONE}qwertyuiopå${Keys.NONE}asdfghjklæø½'zxcvbnm,.- <",
        "!\"#¤%&/()=?${Keys.NONE}QWERTYUIOPÅ${Keys.NONE}ASDFGHJKLÆØ§*ZXCVBNM;:_ >",
    ),
    ;

    companion object {
        /** The layout named [id]; one this launcher doesn't know is US, what the keymap was before it was a setting. */
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: US

        val IDS = entries.map { it.id }

        /** keyboard.layout's default: the layout of [auto]. */
        const val AUTO = "auto"

        /**
         * The layout for a keyboard whose layout Android knows ([keyboardLanguages]: a hardware keyboard's language
         * tags, as Android 14 reports them) or, without one, for the phone's [language]: Danish for "da", else US.
         */
        fun auto(
            keyboardLanguages: List<String>,
            language: String,
        ): KeyLayout {
            val tag = keyboardLanguages.firstOrNull { it.isNotBlank() } ?: language
            return if (tag.lowercase().substringBefore('-').substringBefore('_') == "da") DK else US
        }
    }
}

/** Maps Android key codes and characters to Linux evdev codes. */
object Keys {
    const val KEY_LEFTSHIFT = 42
    const val KEY_BACKSPACE = 14
    const val KEY_ENTER = 28
    const val KEY_ESC = 1
    const val KEY_TAB = 15
    const val KEY_MINUS = 12
    const val KEY_EQUAL = 13
    const val KEY_SLASH = 53
    const val KEY_KPMINUS = 74
    const val KEY_KPPLUS = 78
    const val KEY_LEFTCTRL = 29
    const val KEY_LEFTALT = 56
    const val KEY_HOME = 102
    const val KEY_UP = 103
    const val KEY_PAGEUP = 104
    const val KEY_LEFT = 105
    const val KEY_RIGHT = 106
    const val KEY_END = 107
    const val KEY_DOWN = 108
    const val KEY_PAGEDOWN = 109
    const val KEY_INSERT = 110
    const val KEY_RIGHTSHIFT = 54
    const val KEY_CAPSLOCK = 58
    const val KEY_RIGHTCTRL = 97
    const val KEY_RIGHTALT = 100
    const val KEY_LEFTMETA = 125
    const val KEY_RIGHTMETA = 126

    /** The extra key left of Z on ISO keyboards, like the Danish one's < and >. */
    const val KEY_102ND = 86

    /** The highest evdev key code; the keymap's spare keys sit above it (see [Keymap]). */
    const val KEY_MAX = 0x2ff

    /** In a [KeyLayout]'s table: a dead key, which types nothing by itself. A non-character, so no text has it. */
    const val NONE = '\uffff'

    private val byKeyCode =
        buildMap {
            val letters = "qwertyuiop" to 16
            val row2 = "asdfghjkl" to 30
            val row3 = "zxcvbnm" to 44
            for ((row, start) in listOf(letters, row2, row3)) {
                row.forEachIndexed { i, c -> put(KeyEvent.KEYCODE_A + (c - 'a'), start + i) }
            }
            put(KeyEvent.KEYCODE_0, 11)
            for (d in 1..9) put(KeyEvent.KEYCODE_0 + d, 1 + d)
            put(KeyEvent.KEYCODE_ESCAPE, 1)
            put(KeyEvent.KEYCODE_MINUS, 12)
            put(KeyEvent.KEYCODE_EQUALS, 13)
            put(KeyEvent.KEYCODE_DEL, 14)
            put(KeyEvent.KEYCODE_TAB, 15)
            put(KeyEvent.KEYCODE_LEFT_BRACKET, 26)
            put(KeyEvent.KEYCODE_RIGHT_BRACKET, 27)
            put(KeyEvent.KEYCODE_ENTER, 28)
            put(KeyEvent.KEYCODE_NUMPAD_ENTER, 96)
            put(KeyEvent.KEYCODE_CTRL_LEFT, 29)
            put(KeyEvent.KEYCODE_SEMICOLON, 39)
            put(KeyEvent.KEYCODE_APOSTROPHE, 40)
            put(KeyEvent.KEYCODE_GRAVE, 41)
            put(KeyEvent.KEYCODE_SHIFT_LEFT, 42)
            put(KeyEvent.KEYCODE_BACKSLASH, 43)
            put(KeyEvent.KEYCODE_COMMA, 51)
            put(KeyEvent.KEYCODE_PERIOD, 52)
            put(KeyEvent.KEYCODE_SLASH, 53)
            put(KeyEvent.KEYCODE_SHIFT_RIGHT, 54)
            put(KeyEvent.KEYCODE_ALT_LEFT, 56)
            put(KeyEvent.KEYCODE_SPACE, 57)
            put(KeyEvent.KEYCODE_CAPS_LOCK, 58)
            for (f in 0..9) put(KeyEvent.KEYCODE_F1 + f, 59 + f)
            put(KeyEvent.KEYCODE_F11, 87)
            put(KeyEvent.KEYCODE_F12, 88)
            put(KeyEvent.KEYCODE_CTRL_RIGHT, 97)
            put(KeyEvent.KEYCODE_ALT_RIGHT, 100)
            put(KeyEvent.KEYCODE_MOVE_HOME, 102)
            put(KeyEvent.KEYCODE_DPAD_UP, 103)
            put(KeyEvent.KEYCODE_PAGE_UP, 104)
            put(KeyEvent.KEYCODE_DPAD_LEFT, 105)
            put(KeyEvent.KEYCODE_DPAD_RIGHT, 106)
            put(KeyEvent.KEYCODE_MOVE_END, 107)
            put(KeyEvent.KEYCODE_DPAD_DOWN, 108)
            put(KeyEvent.KEYCODE_PAGE_DOWN, 109)
            put(KeyEvent.KEYCODE_INSERT, 110)
            put(KeyEvent.KEYCODE_FORWARD_DEL, 111)
            put(KeyEvent.KEYCODE_META_LEFT, 125)
            put(KeyEvent.KEYCODE_META_RIGHT, 126)
        }

    /**
     * A hardware keyboard's key by its place, its scan code, which the keymap's [KeyLayout] gives its
     * meaning, as on a PC. Android's key code follows Android's own layout instead, and has none for some
     * keys, like [KEY_102ND]. The soft keyboard's events (a virtual device, no scan code) go by key code.
     */
    fun evdev(event: KeyEvent): Int? {
        val scan = event.scanCode
        if (scan in 1..KEY_MAX && event.device?.isVirtual == false) return scan
        return byKeyCode[event.keyCode]
    }

    /** Shift, Ctrl, Alt, Super and Caps Lock, which a latched modifier shouldn't fold into. */
    fun isModifier(code: Int) = code in setOf(29, 42, 54, 56, 58, 97, 100, 125, 126)

    private val CODES =
        intArrayOf(
            2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13,
            16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27,
            30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 43,
            44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 57, KEY_102ND,
        )

    /**
     * Returns (evdev code, needs shift) for a character typed via the soft keyboard, on [layout]'s keys;
     * null for one they don't have without AltGr, which the keymap then grows a key for.
     */
    fun forChar(
        c: Char,
        layout: KeyLayout = KeyLayout.US,
    ): Pair<Int, Boolean>? {
        if (c == '\n') return KEY_ENTER to false
        if (c == '\t') return 15 to false
        if (c == NONE) return null
        layout.unshifted.indexOf(c).takeIf { it >= 0 }?.let { return CODES[it] to false }
        layout.shifted.indexOf(c).takeIf { it >= 0 }?.let { return CODES[it] to true }
        return null
    }
}
