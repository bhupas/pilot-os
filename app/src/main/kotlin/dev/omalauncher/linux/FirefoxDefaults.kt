package dev.omalauncher.linux

import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import java.io.File

/**
 * Firefox's defaults for a phone, where Firefox is installed (setup's browser-1): touch on rather than guessed, a
 * toolbar sized for fingers, and taps that find the small link they were meant for. A defaults file applies to every
 * profile and pacman's upgrades leave it alone; settings the user changes in Firefox win over it. Firefox reads only
 * channel-prefs.js from defaults/pref, so it goes beside Arch's vendor.js.
 *
 * Its page processes also run without Firefox's sandbox: under proot, one with its system call filter on (any level
 * above 0) crashes as it starts ("no fonts"), and every page stays blank. Linux as a whole is still inside Android's
 * app sandbox; Firefox shows a warning bar about it.
 */
fun firefoxDefaults(proot: Proot): List<Managed> {
    if (!File(proot.rootfs, "usr/lib/firefox").isDirectory) return emptyList()
    return listOf(Managed.text(File(proot.rootfs, "usr/lib/firefox/browser/defaults/preferences/pilot-os.js"), Policy.Owned) { PREFS })
}

private const val PREFS =
    "// Pilot OS (see FirefoxDefaults.kt)\n" +
        "pref(\"dom.w3c_touch_events.enabled\", 1);\n" +
        "pref(\"browser.uidensity\", 2);\n" +
        "pref(\"ui.touch.radius.enabled\", true);\n" +
        "pref(\"security.sandbox.content.level\", 0);\n"
