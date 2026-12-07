package dev.omalauncher.linux

import android.util.Log
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.wayland.KeyLayout

/**
 * The XKB keymap Linux windows get, [Proot.keymap], in the [KeyLayout] style.toml's
 * keyboard.layout names, compiled by the guest's xkbcli. [Proot.keymapLayout] says
 * which layout it's in, so a change made while Linux was off is caught up on next start.
 */
class KeymapFiles(
    private val proot: Proot,
) {
    /** The layout the keymap is in; null without one. Before layouts were a setting, every keymap was US. */
    fun compiled(): KeyLayout? {
        if (!proot.keymap.exists()) return null
        val id = runCatching { proot.keymapLayout.readText().trim() }.getOrNull()
        return KeyLayout.of(id)
    }

    /** Compiles the keymap in [layout] and puts it in place; throws if the guest couldn't. Blocks: IO. */
    fun compile(
        layout: KeyLayout,
        run: (String) -> Unit = ::guest,
    ) {
        // The layout is one of KeyLayout's ids, never text from the file, so it's safe in a command.
        val out = "/tmp/keymap-${layout.id}.xkb"
        run(
            "xkbcli compile-keymap --layout ${layout.id} > $out || " +
                "/usr/lib/xkbcommon/xkbcli-compile-keymap --layout ${layout.id} > $out",
        )
        val compiled = proot.hostFile(out)
        try {
            val bytes = compiled.readBytes()
            check(bytes.isNotEmpty()) { "xkbcli wrote an empty keymap for ${layout.id}" }
            // Clients mmap the keymap and parse it as a C string.
            writeAtomically(proot.keymap, bytes + 0)
            // After the keymap: a run stopped between the two compiles again next time.
            writeAtomically(proot.keymapLayout, layout.id.toByteArray())
        } finally {
            compiled.delete()
        }
    }

    private fun guest(script: String) {
        val code = proot.run(script) { Log.i(TAG, it) }
        check(code == 0) { "the keymap didn't compile (exit $code)" }
    }

    private companion object {
        const val TAG = "keymap"
    }
}
