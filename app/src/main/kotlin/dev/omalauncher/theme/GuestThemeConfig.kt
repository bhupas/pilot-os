package dev.omalauncher.theme

import dev.omalauncher.ui.TerminalTiles
import android.system.Os
import dev.omalauncher.LauncherData
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.TerminalFont
import dev.omalauncher.linux.run
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import java.io.File
import kotlin.math.pow

/**
 * What omarchy-theme-set would write inside the guest: the current theme's
 * rendered templates, plus configs for Omarchy's terminal apps that pick
 * them up. The configs are defaults the user may edit (see [Policy.Seeded]).
 */
class GuestThemeConfig(
    private val proot: Proot,
    private val omarchyDir: File,
) {
    private val home = proot.home
    private val templatesDir = File(omarchyDir, "default/themed")
    private val currentDir = File(home, ".local/state/omarchy/current")

    /**
     * Renders [theme] into current/theme, which foot, btop and the rest
     * include. A file the theme ships wins over the template's.
     */
    fun render(theme: OmarchyTheme) {
        val themeDir = File(currentDir, "theme")
        // In the guest's home: a link put in there is removed, not followed.
        LauncherData.deleteTree(themeDir)
        themeDir.mkdirs()
        theme.guestFiles().forEach { (name, file) -> file.copyTo(File(themeDir, name)) }
        File(currentDir, "theme.name").writeText(theme.name + "\n")
        templatesDir.listFiles { f -> f.extension == "tpl" }.orEmpty().forEach { tpl ->
            val out = File(themeDir, tpl.nameWithoutExtension)
            val colors = if (tpl.name == "foot.ini.tpl") footColors(theme.colors) else theme.colors
            if (!out.exists()) out.writeText(Templates.render(tpl.readText(), colors))
        }
        symlink("${Proot.GUEST_HOME}/.local/state/omarchy/current/theme/btop.theme", File(home, ".config/btop/themes/current.theme"))
    }

    /** Mirrors Omarchy's ~/.local/state/omarchy/current/background symlink. */
    fun linkBackground(file: File) {
        proot.guestPath(file)?.let { symlink(it, File(currentDir, "background")) }
    }

    private fun symlink(
        target: String,
        link: File,
    ) {
        link.parentFile?.mkdirs()
        link.delete()
        runCatching { Os.symlink(target, link.path) }
    }

    /** Configs for Omarchy's terminal apps and GTK, the latter in [theme]'s colors. */
    fun managed(theme: OmarchyTheme?): List<Managed> {
        val files = ArrayList<Managed>()
        fun seed(
            path: String,
            content: () -> String,
        ) = files.add(Managed.text(File(home, path), Policy.Seeded, content = content))

        /** Omarchy's own config for an app, as its installer seeds it. */
        fun copy(
            from: String,
            to: String,
        ) {
            val src = File(omarchyDir, from)
            if (src.isFile) files.add(Managed(File(home, to), Policy.Seeded) { src.readBytes() })
        }

        seed(".config/foot/foot.ini") { FOOT_INI }
        // Omarchy's bash setup (aliases, starship, zoxide, fzf) reads everything from $OMARCHY_PATH.
        seed(".bashrc") { BASHRC }
        File(omarchyDir, "etc/fastfetch/config.jsonc").takeIf { it.isFile }?.let { src ->
            // In portrait the side-by-side logo leaves ~20 columns for the info; stack it on top.
            seed(".config/fastfetch/config.jsonc") { src.readText().replaceFirst("\"type\": \"file\",", "\"type\": \"file\",\n    \"position\": \"top\",") }
        }
        // btop rewrites its config on exit; from then on it's the user's.
        copy("config/btop/btop.conf", ".config/btop/btop.conf")
        files.add(Managed.text(File(proot.rootfs, "usr/local/bin/btop"), Policy.Owned, executable = true) { BTOP })
        // fastfetch's logo in Omarchy's config: Pilot OS's mark rather than Omarchy's.
        seed(".config/omarchy/branding/about.txt") { PILOT_LOGO }
        copy("config/starship.toml", ".config/starship.toml")
        copy("config/lazygit/config.yml", ".config/lazygit/config.yml")
        copy("config/tmux/tmux.conf", ".config/tmux/tmux.conf")
        if (theme != null) {
            val dark = !theme.isLight
            for (gtk in listOf("gtk-3.0", "gtk-4.0")) {
                // Windows are always full screen, so minimize and maximize do nothing: only close, as GNOME on phones.
                seed(".config/$gtk/settings.ini") {
                    "[Settings]\ngtk-application-prefer-dark-theme=${if (dark) 1 else 0}\ngtk-theme-name=Adwaita${if (dark) "-dark" else ""}\n" +
                        "gtk-decoration-layout=:close\n"
                }
                seed(".config/$gtk/gtk.css") { gtkCss(theme.colors) }
            }
        }
        return files
    }

    /** Live-recolors running foot terminals with OSC sequences, like omarchy-theme-set-foot. Blocking. */
    fun recolorTerminals(theme: OmarchyTheme) {
        val c = footColors(theme.colors)
        val osc =
            buildString {
                fun emit(
                    code: String,
                    key: String,
                ) = c[key]?.let { append("\u001b]$code;$it\u0007") }
                emit("10", "foreground")
                emit("11", "background")
                emit("12", "cursor")
                emit("17", "selection_background")
                emit("19", "selection_foreground")
                for (i in 0..15) c["color$i"]?.let { append("\u001b]4;$i;$it\u0007") }
            }
        proot.hostFile("/tmp/omarchy-osc").writeText(osc)
        // Home's terminal tiles keep the widgets' card color (TerminalTiles.tileBackground), in the new theme.
        proot.hostFile("/tmp/omarchy-osc-tile").writeText(osc + "\u001b]11;#${TerminalTiles.tileBackground()}\u0007")
        val script =
            "for p in \$(pgrep -x foot); do f=/tmp/omarchy-osc; grep -q ${TerminalTiles.APP_ID_PREFIX} /proc/\$p/cmdline && f=/tmp/omarchy-osc-tile; " +
                "for c in \$(pgrep -P \$p); do " +
                "t=\$(readlink /proc/\$c/fd/1); case \$t in /dev/pts/*) cat \$f > \$t;; esac; done; done; " +
                // Like omarchy-restart-btop: btop reloads its theme on SIGUSR2.
                "pkill -SIGUSR2 btop; true"
        runCatching { proot.run(script) }
    }

    private companion object {
        /**
         * Themes pick a selection a shade off the background, made for a mouse on a big screen;
         * on a phone it's barely visible. foot selects in the accent instead, as inverted text.
         */
        fun footColors(c: Map<String, String>): Map<String, String> {
            val accent = c["accent"] ?: c["blue"] ?: return c
            val background = c["background"] ?: return c
            return c + mapOf("selection_background" to accent, "selection_foreground" to background)
        }

        /**
         * Omarchy's foot.ini, sized for a phone: the font comes from [TerminalFont], which
         * follows the screen and Android's font size. Nerd glyphs come via fontconfig fallback.
         */
        val FOOT_INI =
            """
            [main]
            include=~/.local/state/omarchy/current/theme/foot.ini
            term=xterm-256color
            include=${TerminalFont.PATH}
            pad=8x8
            workers=0
            # Copy on select: on a phone a selection is a deliberate long press, and Android shows what was copied.
            selection-target=both

            [scrollback]
            lines=10000
            multiplier=7.0

            [cursor]
            style=block
            blink=no

            [key-bindings]
            clipboard-copy=Control+Insert Control+Shift+c XF86Copy
            primary-paste=none
            clipboard-paste=Shift+Insert Control+Shift+v XF86Paste

            [mouse-bindings]
            # A mouse's right-click (DeX) pastes, as in most terminals on a desktop, instead of extending the selection.
            select-extend=none
            clipboard-paste=BTN_RIGHT
            """.trimIndent() + "\n"

        /**
         * btop's full layout needs 80 columns, more than a terminal on a phone in
         * portrait has at a readable size, and btop then draws nothing: it opens
         * with less instead. Its first preset, cpu and processes, needs 60; under
         * that only the process list fits (44), from a copy of the config.
         * /usr/local/bin precedes /usr/bin.
         */
        val BTOP =
            """
            #!/bin/sh
            # Pilot OS: btop with fewer boxes in a narrow terminal (see GuestThemeConfig.kt)
            [ ${'$'}# -eq 0 ] || exec /usr/bin/btop "${'$'}@"
            cols=${'$'}(stty size 2>/dev/null | cut -d' ' -f2)
            cols=${'$'}{cols:-80}
            [ "${'$'}cols" -ge 80 ] && exec /usr/bin/btop
            [ "${'$'}cols" -ge 60 ] && exec /usr/bin/btop -p 1
            conf=${'$'}{XDG_CONFIG_HOME:-${'$'}HOME/.config}/btop/btop.conf
            narrow=/tmp/pilot-os-btop-narrow.conf
            { grep -v -e '^shown_boxes' -e '^presets' "${'$'}conf" 2>/dev/null; echo 'shown_boxes = "proc"'; echo 'presets = "proc:0:default"'; } > "${'$'}narrow"
            exec /usr/bin/btop -c "${'$'}narrow"
            """.trimIndent() + "\n"

        /** Pilot OS's mark, a P whose bowl holds the pilot light, for fastfetch. */
        val PILOT_LOGO =
            """
            ▄▄▄▄▄▄▄▄▄▄▄
            ███▀▀▀▀▀▀▀███▄
            ███   ▄▄    ███
            ███  ████   ███
            ███   ▀▀    ███
            ███▄▄▄▄▄▄▄███▀
            ███
            ███
            ▀▀▀
            """.trimIndent() + "\n"

        val BASHRC =
            """
            export OMARCHY_PATH=/root/.local/share/omarchy
            export EDITOR=micro
            [[ $- != *i* ]] && return
            [[ -f ${'$'}OMARCHY_PATH/default/bash/rc ]] && source "${'$'}OMARCHY_PATH/default/bash/rc"
            """.trimIndent() + "\n"
    }
}

private val HEX = Regex("#[0-9a-fA-F]{6}")

/**
 * gtk.css that gives libadwaita the theme's colors in place of its own greys, laid out as Android's
 * surfaces: the window, views and header bar (the top app bar) in the background, cards and sidebars
 * a step towards the foreground, dialogs and menus, which float above them, two steps. Fills
 * (suggested and destructive buttons, banners) are the accent, red, green and yellow, with text that
 * reads on them. libadwaita derives the rest from these (accent_color, borders). A color that isn't
 * #rrggbb, as a theme from someone's repo could have, falls back to Adwaita's rather than reach the CSS.
 */
internal fun gtkCss(c: Map<String, String>): String {
    fun hex(key: String) = c[key]?.trim()?.takeIf { HEX.matches(it) }
    val light = c["mode"] == "light"
    val bg = hex("background") ?: if (light) "#fafafb" else "#222226"
    val fg = hex("foreground") ?: if (light) "#323235" else "#ffffff"
    val card = ThemeColors.mix(bg, fg, 0.08)
    val raised = ThemeColors.mix(bg, fg, 0.14)
    val shade = if (light) "rgba(0,0,6,0.07)" else "rgba(0,0,6,0.36)"
    val accent = hex("accent") ?: hex("blue") ?: "#3584e4"
    val red = hex("red") ?: "#e01b24"
    val named = LinkedHashMap<String, String>()
    val surfaces = listOf("window" to bg, "view" to bg, "headerbar" to bg, "card" to card, "sidebar" to card, "secondary_sidebar" to card, "dialog" to raised, "popover" to raised, "thumbnail" to raised)
    for ((role, color) in surfaces) {
        named["${role}_bg_color"] = color
        named["${role}_fg_color"] = fg
    }
    val fills = listOf("accent" to accent, "destructive" to red, "error" to red, "success" to (hex("green") ?: "#2ec27e"), "warning" to (hex("yellow") ?: "#e5a50a"))
    for ((role, color) in fills) {
        named["${role}_bg_color"] = color
        named["${role}_fg_color"] = textOn(color)
    }
    for (role in listOf("headerbar", "sidebar", "secondary_sidebar", "card", "popover")) named["${role}_shade_color"] = shade
    named += listOf("shade_color" to shade, "headerbar_border_color" to fg, "sidebar_border_color" to shade, "secondary_sidebar_border_color" to shade)
    named += listOf("sidebar_backdrop_color" to card, "secondary_sidebar_backdrop_color" to card)
    // GTK 3 apps' names; libadwaita derives the same from the ones above.
    named += listOf("theme_bg_color" to bg, "theme_fg_color" to fg, "theme_base_color" to bg, "theme_text_color" to fg, "theme_selected_bg_color" to accent, "theme_selected_fg_color" to textOn(accent))
    return "/* The launcher's theme, rewritten when it changes. Once you edit this file, it's yours and stays as it is. */\n" +
        named.entries.joinToString("") { (name, color) -> "@define-color $name $color;\n" }
}

/** Black or white, whichever contrasts more with [fill] (at least 4.5:1). They tie at a relative luminance of 0.179. */
private fun textOn(fill: String): String {
    val (r, g, b) = ThemeColors.rgb(fill).map { (it / 255.0).let { v -> if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) } }
    return if (0.2126 * r + 0.7152 * g + 0.0722 * b > 0.179) "#000000" else "#ffffff"
}
