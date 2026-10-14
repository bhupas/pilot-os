package dev.omalauncher.linux

import android.content.ComponentName
import dev.omalauncher.widgets.runtime.MediaListener
import dev.omalauncher.widgets.WidgetServices
import dev.omalauncher.Contacts
import android.Manifest
import android.provider.CalendarContract
import android.provider.AlarmClock
import android.net.Uri
import android.content.pm.PackageManager
import android.content.ContentUris
import android.app.Notification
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
            // Straight to the phone, without reading or tapping the screen: quicker, and nothing to miss.
            "alarm" -> alarm(rest)
            "timer" -> timer(rest)
            "call" -> call(rest.joinToString(" "))
            "message" -> message(rest)
            "link" -> link(rest.joinToString(" "))
            "notifications" -> notifications()
            "contacts" -> contacts(rest.joinToString(" "))
            "events" -> events(rest.firstOrNull())
            "event" -> event(rest)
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

    /** Sets an alarm in the clock app, as its own "set an alarm" does: `alarm 7:30 [label]`. */
    private fun alarm(args: List<String>): Pair<Int, String> {
        val (h, m) = clockOf(args.firstOrNull()) ?: return 2 to "usage: android alarm <HH:MM> [label]"
        val label = args.drop(1).joinToString(" ")
        val intent =
            Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, h)
                .putExtra(AlarmClock.EXTRA_MINUTES, m)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .apply { if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label) }
        return start(intent, "alarm set for %02d:%02d".format(h, m) + label.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty())
    }

    /** Starts a timer in the clock app: `timer 5m [label]`, `timer 1h30m`, `timer 90` (seconds). */
    private fun timer(args: List<String>): Pair<Int, String> {
        val seconds = durationOf(args.firstOrNull()) ?: return 2 to "usage: android timer <90 | 5m | 1h30m> [label]"
        val label = args.drop(1).joinToString(" ")
        val intent =
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .apply { if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label) }
        return start(intent, "timer started for ${seconds / 60}m ${seconds % 60}s" + label.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty())
    }

    /** The dialer with [who]'s number in it (a number, or a contact's name): one tap on Call calls, as the user would. */
    private fun call(who: String): Pair<Int, String> {
        val number = number(who) ?: return 1 to "android: no number for \"$who\"; see android contacts"
        return start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))), "the dialer has $number; tap Call (android tap \"Call\") to call", show = true)
    }

    /** The messages app with a message to [args]'s first (a number or a contact's name) written: send it with a tap on Send. */
    private fun message(args: List<String>): Pair<Int, String> {
        if (args.size < 2) return 2 to "usage: android message <number|name> <text>"
        val number = number(args[0]) ?: return 1 to "android: no number for \"${args[0]}\"; see android contacts"
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))).putExtra("sms_body", args.drop(1).joinToString(" "))
        return start(intent, "the message to $number is written; send it with android tap \"Send\"", show = true)
    }

    /** Opens a link in the app for it: a web page, a map (geo:), an email (mailto:). */
    private fun link(url: String): Pair<Int, String> {
        if (url.isBlank()) return 2 to "usage: android link <url>"
        return start(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE), "opened $url", show = true)
    }

    /** The notifications in the shade, newest first: when, app, title and text. Private: quote only what was asked for. */
    private fun notifications(): Pair<Int, String> {
        val listener = MediaListener.connected ?: return 1 to "android: Pilot OS can't see notifications; ask the user to allow notification access for Pilot OS"
        val hidden = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_GROUP_SUMMARY
        val shown =
            runCatching { listener.activeNotifications }.getOrNull().orEmpty()
                .filter { it.notification.flags and hidden == 0 }
                .sortedByDescending { it.postTime }
        if (shown.isEmpty()) return 0 to "no notifications"
        val pm = context.packageManager
        return 0 to
            shown.take(40).joinToString("\n") { n ->
                val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(n.packageName, 0)).toString() }.getOrDefault(n.packageName)
                val extras = n.notification.extras
                val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                "${clockTime(n.postTime)}\t$app\t$title\t$text".replace("\n", " ")
            }
    }

    /** Contacts matching [name]: their name, number and its kind. */
    private fun contacts(name: String): Pair<Int, String> {
        if (name.isBlank()) return 2 to "usage: android contacts <name>"
        if (!Contacts.granted(context)) return 1 to "android: Pilot OS may not read contacts; ask the user to allow it (type a name in Pilot OS's search, then Allow)"
        val found = Contacts.search(context, name, 10)
        return 0 to if (found.isEmpty()) "no contact matches \"$name\"" else found.joinToString("\n") { "${it.name}\t${it.number}\t${it.kind}" }
    }

    /** The phone's events for the next [days] (7 if not given), soonest first: when, title, calendar. */
    private fun events(days: String?): Pair<Int, String> {
        if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return 1 to "android: Pilot OS may not read the calendar; ask the user to open the Cal mini app and allow it"
        }
        val now = System.currentTimeMillis()
        val until = now + (days?.toIntOrNull()?.coerceIn(1, 90) ?: 7) * 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, now - 12 * 3_600_000L); ContentUris.appendId(it, until) }.build()
        val columns = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
        val lines = ArrayList<String>()
        context.contentResolver.query(uri, columns, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext() && lines.size < 100) {
                if (c.getLong(2) < now) continue
                val allDay = c.getInt(3) != 0
                // All-day events are stored from midnight UTC: their day is the UTC one.
                val day = java.time.Instant.ofEpochMilli(c.getLong(1)).atZone(if (allDay) java.time.ZoneOffset.UTC else java.time.ZoneId.systemDefault())
                val whenText = day.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")) + if (allDay) " all day" else " ${clockTime(c.getLong(1))}–${clockTime(c.getLong(2))}"
                lines += "$whenText\t${c.getString(0).orEmpty()}\t${c.getString(4).orEmpty()}"
            }
        }
        return 0 to if (lines.isEmpty()) "no events" else lines.joinToString("\n")
    }

    /** Adds an event to the phone's calendar: `event <title> <yyyy-MM-dd[ HH:mm]> [<HH:mm end>]`. */
    private fun event(args: List<String>): Pair<Int, String> {
        val usage = "usage: android event <title> <yyyy-MM-dd> | <\"yyyy-MM-dd HH:mm\"> [end HH:mm]"
        if (args.size < 2) return 2 to usage
        if (context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return 1 to "android: Pilot OS may not add to the calendar; ask the user to open the Cal mini app, tap Sync and pick a calendar"
        }
        val zone = java.time.ZoneId.systemDefault()
        val at = args[1].trim()
        val allDay = at.length == 10
        val start =
            runCatching {
                if (allDay) java.time.LocalDate.parse(at).atStartOfDay(zone) else java.time.LocalDateTime.parse(at.replace(' ', 'T')).atZone(zone)
            }.getOrNull() ?: return 2 to usage
        val end = args.getOrNull(2)?.let { e -> clockOf(e)?.let { (h, m) -> start.withHour(h).withMinute(m) } }?.takeIf { it.isAfter(start) }
        WidgetServices.insertEvent(context, WidgetServices.calendarEvent(args[0], start.toInstant().toEpochMilli(), end?.toInstant()?.toEpochMilli(), allDay))
        return 0 to "added \"${args[0]}\" on $at" + (end?.let { "–%02d:%02d".format(it.hour, it.minute) } ?: "")
    }

    /** Starts [intent] as an app from the launcher; with [show], the screen after it, as actions print. */
    private fun start(
        intent: Intent,
        done: String,
        show: Boolean = false,
    ): Pair<Int, String> {
        val started = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        if (started.isFailure) return 1 to "android: no app on the phone does that (${started.exceptionOrNull()?.message})"
        val shown = if (show) screen?.run("screen", emptyList())?.second else null
        return 0 to done + (shown?.let { "\n$it" } ?: "")
    }

    /** A number as given, or the first number of the contact called [who]. */
    private fun number(who: String): String? {
        if (who.isBlank()) return null
        if (who.all { it.isDigit() || it in "+-() " }) return who.filter { !it.isWhitespace() }
        if (!Contacts.granted(context)) return null
        return Contacts.search(context, who, 1).firstOrNull()?.number
    }

    private fun clockTime(ms: Long) = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

    /** Why the screen can't be used, with Android's accessibility settings opened when the user can turn it on. */
    private fun off(): String {
        if (!BuildConfig.FULL_CONTROL) return "android: this build can't read or use the screen; that needs Pilot OS's agent build."
        openAccessibilitySettings(context, AGENT_SERVICE)
        return "android: full control is off. Android's accessibility settings are open on the phone: ask the user to " +
            "turn on \"Pilot OS\" there, then try again. It turns itself off after five minutes unused."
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
            Straight to the phone, no screen reading needed (use these first):
              alarm <HH:MM> [label]   set an alarm
              timer <5m|1h30m|90> [label]  start a timer
              call <number|name>      the dialer with the number in; then tap Call
              message <number|name> <text>  a text message written; then tap Send
              link <url>              open a web page, map (geo:) or email (mailto:)
              notifications           what's in the notification shade
              contacts <name>         matching contacts and their numbers
              events [days]           the calendar's next events (default 7 days)
              event <title> <yyyy-MM-dd[ HH:mm]> [end HH:mm]  add an event to the calendar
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

/** "7:30", "07:30", "730" or "7" as an hour and minute, or null. */
internal fun clockOf(text: String?): Pair<Int, Int>? {
    val m = Regex("^(\\d{1,2})(?::?(\\d{2}))?$").find(text?.trim().orEmpty()) ?: return null
    val h = m.groupValues[1].toInt()
    val min = m.groupValues[2].ifEmpty { "0" }.toInt()
    return if (h in 0..23 && min in 0..59) h to min else null
}

/** "90" (seconds), "5m", "1h30m", "2m30s" in seconds, at most a day; null if it isn't one. */
internal fun durationOf(text: String?): Int? {
    val t = text?.trim()?.lowercase().orEmpty()
    t.toIntOrNull()?.let { return it.takeIf { s -> s in 1..86_400 } }
    val parts = Regex("(\\d+)\\s*(h|m|s)").findAll(t).toList()
    if (parts.isEmpty() || parts.joinToString("") { it.value.replace(" ", "") } != t.replace(" ", "")) return null
    val seconds = parts.sumOf { p -> p.groupValues[1].toInt() * when (p.groupValues[2]) { "h" -> 3600; "m" -> 60; else -> 1 } }
    return seconds.takeIf { it in 1..86_400 }
}
