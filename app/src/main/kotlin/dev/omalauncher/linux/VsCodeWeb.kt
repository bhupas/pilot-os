package dev.omalauncher.linux

import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import java.io.File

/** The guest command that starts VS Code's web server and opens it in [dev.omalauncher.LocalWebActivity]. */
const val CODE_WEB_COMMAND = "code-web"

/** VS Code's own command-line tool, with `serve-web`; in the visual-studio-code-bin package. */
private const val CODE_TUNNEL = "/usr/share/code/bin/code-tunnel"

/**
 * VS Code drawn by Android's web view, which draws on the GPU. VS Code's Electron window in Linux can only draw on the
 * CPU here: Chromium needs GPU buffers Android doesn't hand to apps. Its own server runs in Linux with the extensions,
 * terminals and files, and the launcher only shows it. The script always; the app list's entry only where VS Code is
 * installed, as of the last sync.
 */
fun vsCodeWeb(proot: Proot): List<Managed> {
    val script = Managed.text(File(proot.rootfs, "usr/local/bin/$CODE_WEB_COMMAND"), Policy.Owned, executable = true) { SCRIPT }
    if (!File(proot.rootfs, CODE_TUNNEL.removePrefix("/")).exists()) return listOf(script)
    return listOf(script, Managed.text(File(proot.applications, "$CODE_WEB_COMMAND.desktop"), Policy.Seeded) { ENTRY })
}

private const val ENTRY =
    "[Desktop Entry]\nType=Application\nName=VS Code Web\nComment=VS Code drawn on the GPU, smoother than its own window\n" +
        "Exec=$CODE_WEB_COMMAND\nTerminal=false\nIcon=vscode\n"

/**
 * Starts the server once, on the phone's loopback behind a token in Linux's private runtime directory (any app on the
 * phone can reach the loopback, and the server runs commands), then opens it. The server keeps running, as a
 * background service does, until Linux is stopped; the first start downloads it.
 */
private val SCRIPT =
    """
    #!/bin/sh
    # Pilot OS: VS Code in a window Android draws on the GPU (see VsCodeWeb.kt).
    port=8765
    dir="${'$'}{XDG_RUNTIME_DIR:-/tmp}/code-web"
    mkdir -p "${'$'}dir" && chmod 700 "${'$'}dir"
    [ -s "${'$'}dir/token" ] || head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n' > "${'$'}dir/token"
    token=${'$'}(cat "${'$'}dir/token")
    up() { curl -fs -o /dev/null --max-time 2 "http://127.0.0.1:${'$'}port/?tkn=${'$'}token"; }
    if ! up; then
      echo "Starting VS Code's server (the first time, it downloads it)…"
      setsid $CODE_TUNNEL serve-web --host 127.0.0.1 --port "${'$'}port" --connection-token-file "${'$'}dir/token" \
        --accept-server-license-terms </dev/null >"${'$'}dir/log" 2>&1 &
      i=0
      until up; do
        i=${'$'}((i + 1))
        [ "${'$'}i" -gt 360 ] && { echo "code-web: the server didn't start; see ${'$'}dir/log" >&2; exit 1; }
        sleep 0.5
      done
    fi
    folder=${'$'}(printf %s "${'$'}{1:-${'$'}HOME}" | sed 's/ /%20/g')
    exec android web "http://127.0.0.1:${'$'}port/?tkn=${'$'}token&folder=${'$'}folder" VS Code
    """.trimIndent() + "\n"
