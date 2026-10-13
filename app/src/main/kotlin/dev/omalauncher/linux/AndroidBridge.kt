package dev.omalauncher.linux

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.FileObserver
import android.provider.Settings
import android.util.Log
import dev.omalauncher.AndroidAppCatalog
import dev.omalauncher.BuildConfig
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import java.io.File
import java.util.concurrent.Executors

private const val TAG = "android-bridge"

/** Reads and drives the phone's screen for agents; see the agent build's AgentService. */
fun interface ScreenControl {
    /** Runs a screen command (`screen`, `tap` ...); null if [command] isn't one. Blocking. */
    fun run(
        command: String,
        args: List<String>,
    ): Pair<Int, String>?

    /**
     * Says over any app what the agent is doing ("opening Messages…"), so its taps are never a mystery; null hides it.
     * [fade] hides it a moment later, for the end of a turn.
     */
    fun status(
        text: String?,
        fade: Boolean = false,
    ) {}

    /**
     * Shows the agent's [question] over any app, [options] as taps, for when the user isn't in the chat; [onAnswer] gets
     * the pick, or null if they'd rather answer in the chat (which it opens). False if it can't be shown.
     */
    fun ask(
        title: String,
        question: String,
        options: List<String>,
        onAnswer: (String?) -> Unit,
    ): Boolean = false

    /** Takes the question away, answered elsewhere. */
    fun dismissAsk() {}
}

/**
 * `android` for the guest: lets agents in Linux use the phone. The shim drops a request, the caller's directory
 * and its arguments NUL-separated, in the shared runtime dir; the reply goes next to it, exit code first.
 * Listing and opening apps works in every build. Reading and driving the screen needs [screen], which only builds
 * that aren't for Play have (Play forbids the Accessibility API for agents), and only while the user has it on.
 */
class AndroidBridge(
    private val context: Context,
    private val proot: Proot,
    private val apps: AndroidAppCatalog,
) {
    private val dir = File(proot.runtimeDir, "android")

    /** One request at a time: an agent's actions on one screen have to happen in order. */
    private val worker = Executors.newSingleThreadExecutor { Thread(it, TAG) }
    private var observer: FileObserver? = null

    fun start() {
        if (observer != null) return
        dir.mkdirs()
        // Callers of requests from before a restart have given up.
        dir.listFiles()?.forEach { it.delete() }
        observer =
            object : FileObserver(dir, MOVED_TO) {
                override fun onEvent(
                    event: Int,
                    path: String?,
                ) {
                    if (path?.endsWith(".req") == true) worker.execute { answer(File(dir, path)) }
                }
            }.also { it.startWatching() }
    }

    private fun answer(req: File) {
        // printf '%s\0' ends every field with a NUL.
        val fields = runCatching { req.readText().split('\u0000').dropLast(1) }.getOrNull() ?: return
        req.delete()
        val (code, out) =
            try {
                run(fields.firstOrNull() ?: "/", fields.drop(1))
            } catch (e: Exception) {
                Log.w(TAG, "android ${fields.drop(1)} failed", e)
                1 to "error: ${e.message}"
            }
        val res = File(dir, req.name.removeSuffix(".req") + ".res")
        val tmp = File(dir, res.name + ".tmp")
        tmp.writeText("$code\n${out.trimEnd()}\n")
        tmp.renameTo(res)
    }

    private fun run(
        cwd: String,
        args: List<String>,
    ): Pair<Int, String> {
        val command = args.firstOrNull() ?: "help"
        val rest = args.drop(1)
        return when (command) {
            "help", "-h", "--help" -> 0 to USAGE
            "apps" -> 0 to apps.apps.sortedBy { it.label.lowercase() }.joinToString("\n") { "${it.label}\t${it.component.packageName}" }
            "open" -> open(rest.joinToString(" "))
            "webapp" -> webApp(cwd, rest.firstOrNull())
            // The service writes the picture where the guest asked, through the host path.
            "screenshot" -> screen("screenshot", listOf(guestFile(cwd, rest.firstOrNull() ?: "/tmp/screen.png").path))
            else -> screen(command, rest)
        }
    }

    private fun screen(
        command: String,
        args: List<String>,
    ): Pair<Int, String> {
        val control = screen ?: return 1 to off()
        return control.run(command, args) ?: (2 to "android: no command \"$command\"\n\n$USAGE")
    }

    private fun guestFile(
        cwd: String,
        path: String,
    ) = proot.hostFile(if (path.startsWith("/")) path else "${cwd.trimEnd('/')}/$path").also { it.parentFile?.mkdirs() }

    private fun open(name: String): Pair<Int, String> {
        if (name.isBlank()) return 2 to "usage: android open <app name or package>"
        val all = apps.apps
        val app =
            all.firstOrNull { it.component.packageName == name }
                ?: all.firstOrNull { it.label.equals(name, ignoreCase = true) }
                ?: all.firstOrNull { it.label.contains(name, ignoreCase = true) }
                ?: return 1 to "android: no app called \"$name\"; see android apps"
        screen?.status("opening ${app.label}…")
        apps.open(app)
        // With full control on, show what opened, as the actions do.
        val shown = screen?.run("screen", emptyList())?.second
        return 0 to "opened ${app.label}" + (shown?.let { "\n$it" } ?: "")
    }

    /** Opens the web app in [path] (a directory with an index.html), as the app list does. */
    private fun webApp(
        cwd: String,
        path: String?,
    ): Pair<Int, String> {
        if (path.isNullOrBlank()) return 2 to "usage: android webapp <directory with index.html>"
        val dir = if (path.startsWith("/")) path else "${cwd.trimEnd('/')}/$path"
        if (!proot.hostFile("$dir/index.html").isFile) return 1 to "android: no index.html in $dir"
        dev.omalauncher.WebAppActivity.open(context, dir.trimEnd('/'))
        val shown = screen?.run("screen", emptyList())?.second
        return 0 to "opened $dir" + (shown?.let { "\n$it" } ?: "")
    }

    /** Why the screen can't be used, with Android's accessibility settings opened when the user can turn it on. */
    private fun off(): String {
        if (!BuildConfig.FULL_CONTROL) return "android: this build can't read or use the screen; that needs Pilot OS's agent build."
        openAccessibilitySettings(context, AGENT_SERVICE)
        return "android: full control is off. Android's accessibility settings are open on the phone: ask the user to " +
            "turn on \"Pilot OS phone control\" there, then try again. It turns itself off after five minutes unused."
    }

    /** The shim: /usr/local/bin precedes /usr/bin. */
    fun managed(): List<Managed> =
        listOf(
            Managed.text(File(proot.rootfs, "usr/local/bin/android"), Policy.Owned, executable = true) {
                """
                #!/bin/sh
                # Pilot OS: use the phone from Linux; run `android help` (see AndroidBridge.kt)
                [ ${'$'}# -eq 0 ] && set -- help
                dir=${Proot.GUEST_RUNTIME_DIR}/android
                id=${'$'}${'$'}.${'$'}(date +%s%N)
                { printf '%s\0' "${'$'}PWD"; printf '%s\0' "${'$'}@"; } > "${'$'}dir/${'$'}id.tmp" && mv "${'$'}dir/${'$'}id.tmp" "${'$'}dir/${'$'}id.req" || exit 1
                # Up to two minutes: a tap may wait for the user to allow it.
                i=0
                while [ ! -e "${'$'}dir/${'$'}id.res" ]; do
                  i=${'$'}((i + 1))
                  if [ ${'$'}i -gt 2400 ]; then rm -f "${'$'}dir/${'$'}id.req"; echo "android: the launcher didn't answer" >&2; exit 1; fi
                  sleep 0.05
                done
                code=${'$'}(head -n 1 "${'$'}dir/${'$'}id.res")
                tail -n +2 "${'$'}dir/${'$'}id.res"
                rm -f "${'$'}dir/${'$'}id.res"
                exit "${'$'}code"
                """.trimIndent() + "\n"
            },
            // What web apps' desktop entries run; the launcher opens them itself, this is for a terminal.
            Managed.text(File(proot.rootfs, "usr/local/bin/${dev.omalauncher.WEBAPP_COMMAND}"), Policy.Owned, executable = true) {
                "#!/bin/sh\n# Pilot OS: open a web app (a directory with index.html) on the phone; see WebAppActivity.kt\nexec android webapp \"${'$'}{1:-.}\"\n"
            },
            // Agents start apps from this template with pilot-new-app (see the pilot-os-apps skill).
            Managed(File(proot.rootfs, "usr/local/bin/pilot-new-app"), Policy.Owned, executable = true) { context.assets.open("pilot-new-app.sh").use { it.readBytes() } },
            // What home's terminal tiles show first (HOME_TERMINAL): fastfetch, sized for a tile.
            Managed(File(proot.rootfs, "usr/local/share/pilot-os/fastfetch.jsonc"), Policy.Owned) { context.assets.open("fastfetch-home.jsonc").use { it.readBytes() } },
        ) +
            assetFiles(APP_TEMPLATE).map { path ->
                Managed(File(proot.rootfs, "usr/local/share/pilot-os/app-template/" + path.removePrefix("$APP_TEMPLATE/")), Policy.Owned) {
                    context.assets.open(path).use { it.readBytes() }
                }
            }

    /** Every file under the asset directory [dir], as asset paths. */
    private fun assetFiles(dir: String): List<String> =
        context.assets.list(dir).orEmpty().flatMap { name ->
            val path = "$dir/$name"
            if (context.assets.list(path).isNullOrEmpty()) listOf(path) else assetFiles(path)
        }

    companion object {
        /** The agent's accessibility service, in the agent build's own source set. */
        const val AGENT_SERVICE = "dev.omalauncher.agent.AgentService"

        /** The app template's asset directory: a React + Tailwind + shadcn/ui project, without its packages. */
        private const val APP_TEMPLATE = "webapp-template"

        /** The accessibility service, set while the user has it on; also mirrored to [controlOn] for the UI. */
        @Volatile var screen: ScreenControl? = null
            set(value) {
                field = value
                controlOn.value = value != null
            }

        /** Whether agents can read and use the phone's screen (the service is on), for the settings toggle. */
        val controlOn = androidx.compose.runtime.mutableStateOf(false)

        val USAGE =
            """
            usage: android <command> [args]
              apps                    installed apps: name, then package
              open <name|package>     open an app
              webapp <dir>            open the web app in dir (index.html) as the app list does
              screen                  what's on screen: numbered elements, their text, position and what they do
              tap <n>|<text>|<x> <y>  tap element n from the last screen, the first element showing text, or a point
              tap --text <text>       tap by text that is a number ("2" on a keypad)
              type [<n>] <text>       put text in the focused field (or element n)
              key back|home|recents|notifications|quicksettings|enter
              swipe up|down|left|right
              scroll <n> up|down      scroll element n
              wait <text> [seconds]   wait until text shows (default 10 s)
              screenshot [file.png]   save the screen as a picture (default /tmp/screen.png)
            Actions print the screen after them. Taps on sending, paying, deleting and the like wait for the user's OK.
            """.trimIndent()
    }
}

/**
 * Android's page with the switch for this app's accessibility [service] (a class name). That page is kept from other
 * apps on most phones, so then the accessibility list opens scrolled to the service and highlighted, as Settings'
 * own search does; a phone that ignores that shows the list.
 */
fun openAccessibilitySettings(
    context: Context,
    service: String,
) {
    val component = ComponentName(context.packageName, service)
    val details =
        Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(details) }.isSuccess) return
    val key = component.flattenToString()
    val list =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", key)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) })
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(list) }
}
