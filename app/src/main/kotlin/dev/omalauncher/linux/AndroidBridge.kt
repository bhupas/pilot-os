package dev.omalauncher.linux

import android.content.ComponentName
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.runtime.Modes
import dev.omalauncher.widgets.runtime.Volume
import dev.omalauncher.widgets.runtime.Media
import dev.omalauncher.widgets.runtime.Notifications
import dev.omalauncher.widgets.runtime.extraText
import dev.omalauncher.ui.ASSISTANT
import android.os.SystemClock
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
import dev.omalauncher.AndroidApp
import dev.omalauncher.AndroidAppCatalog
import dev.omalauncher.BuildConfig
import dev.omalauncher.ScheduledAsk
import dev.omalauncher.ui.Scheduled
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import java.io.File
import java.util.concurrent.Executors

private const val TAG = "android-bridge"

/** Notification buttons the user OKs first, as phone control's taps: paying, deleting, blocking, calls, sending. */
private val RISKY =
    Regex(
        "\\b(pay|buy|purchase|order|checkout|delete|remove|erase|transfer|uninstall|subscribe|reset|block|report|spam|send|call|answer|decline|accept)\\b",
        RegexOption.IGNORE_CASE,
    )

/** The user's choices when asked to OK something on the phone. */
private const val ALLOW = "Allow"
private const val DONT = "Don't allow"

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

    /**
     * What [agent] says over any app while the user is out of the chat: while it works ([done] false), quietly under
     * the status, taps going through it; its last word when the turn is over ([done] true), as a card with the way to
     * the chat. Null [text] takes both away. False if it can't be shown.
     */
    fun reply(
        agent: String,
        text: String?,
        done: Boolean,
    ): Boolean = false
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
    /** The app list's folders, which `folder` makes and changes. */
    private val folders: dev.omalauncher.AppFolders,
    /** The chat's scheduled tasks, which `schedule` adds to; read and changed on the main thread. */
    private val tasks: () -> MutableList<Scheduled>,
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
        lastUsed = SystemClock.elapsedRealtime()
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
            "folders" -> onMain { folders() }
            "folder" -> onMain { folder(rest) }
            "open" -> open(rest.joinToString(" "))
            "webapp" -> webApp(cwd, rest.firstOrNull())
            "web" -> web(rest.firstOrNull(), rest.getOrNull(1), rest.getOrNull(2))
            // The service writes the picture where the guest asked, through the host path.
            "screenshot" -> screen("screenshot", listOf(guestFile(cwd, rest.firstOrNull() ?: "/tmp/screen.png")?.path ?: return 1 to "android: that path is out of Linux"))
            // Straight to the phone, without reading or tapping the screen: quicker, and nothing to miss.
            "alarm" -> alarm(rest)
            "timer" -> timer(rest)
            "call" -> call(rest.joinToString(" "))
            "message" -> message(rest)
            "link" -> link(rest.joinToString(" "))
            "notifications" -> notifications()
            "notification" -> notification(rest)
            "reply" -> reply(rest)
            "dnd" -> dnd(rest.firstOrNull()?.trim())
            "ringer" -> ringer(rest.firstOrNull()?.trim())
            "brightness" -> brightness(rest.firstOrNull()?.trim())
            "rotation" -> rotation(rest.firstOrNull()?.trim())
            "contacts" -> contacts(rest.joinToString(" "))
            "events" -> events(rest.firstOrNull())
            "event" -> event(rest)
            "status" -> 0 to status()
            "allow" -> allow(rest.joinToString(" ").trim().lowercase())
            "media" -> media(rest.firstOrNull()?.trim())
            "volume" -> volume(rest.firstOrNull()?.trim())
            "torch" -> torch(rest.firstOrNull()?.trim())
            "settings" -> if (rest.firstOrNull() == "app") appSettings(rest.drop(1).joinToString(" ")) else settings(rest.firstOrNull()?.trim())
            "copy" -> copy(rest.joinToString(" "))
            "schedule" -> schedule(rest)
            "unschedule" -> unschedule(rest.firstOrNull()?.trim()?.toIntOrNull())
            else -> screen(command, rest)
        }
    }

    private fun screen(
        command: String,
        args: List<String>,
    ): Pair<Int, String> {
        val control = screen ?: switchOn() ?: return 1 to off()
        return control.run(command, args) ?: (2 to "android: no command \"$command\"\n\n$USAGE")
    }

    /** Where a path the guest named is, as the guest sees it; null for one out of Linux, such as the launcher's own files. */
    private fun guestFile(
        cwd: String,
        path: String,
    ) = proot.guestFile(if (path.startsWith("/")) path else "${cwd.trimEnd('/')}/$path")?.also { it.parentFile?.mkdirs() }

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
        return withScreen("opened ${app.label}")
    }

    /** Opens the web app in [path] (a directory with an index.html), as the app list does. */
    private fun webApp(
        cwd: String,
        path: String?,
    ): Pair<Int, String> {
        if (path.isNullOrBlank()) return 2 to "usage: android webapp <directory with index.html>"
        val dir = if (path.startsWith("/")) path else "${cwd.trimEnd('/')}/$path"
        if (proot.guestFile("$dir/index.html")?.isFile != true) return 1 to "android: no index.html in $dir"
        dev.omalauncher.WebAppActivity.open(context, dir.trimEnd('/'))
        return withScreen("opened $dir")
    }

    /**
     * Opens a server on the phone itself (VS Code's, see VsCodeWeb.kt) in a window Android draws on the GPU, as
     * [name]; [onClose], a guest command, runs once the window is closed, to end the server with it.
     */
    private fun web(
        url: String?,
        name: String?,
        onClose: String?,
    ): Pair<Int, String> {
        val uri = url?.let(Uri::parse)?.takeIf(dev.omalauncher.LocalWebActivity::isLocal) ?: return 2 to "usage: android web <http://127.0.0.1:port/…> [name] [command run when it's closed]"
        dev.omalauncher.LocalWebActivity.open(context, uri, name, onClose)
        return 0 to "opened ${uri.host}:${uri.port}"
    }

    /** Sets an alarm in the clock app, as its own "set an alarm" does: `alarm 7:30 [label]`. */
    private fun alarm(args: List<String>): Pair<Int, String> {
        val (h, m) = clockOf(args.firstOrNull()) ?: return 2 to "usage: android alarm <HH:MM> [label]"
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
        return clockApp(intent, args, "alarm set for %02d:%02d".format(h, m))
    }

    /** Starts a timer in the clock app: `timer 5m [label]`, `timer 1h30m`, `timer 90` (seconds). */
    private fun timer(args: List<String>): Pair<Int, String> {
        val seconds = durationOf(args.firstOrNull()) ?: return 2 to "usage: android timer <90 | 5m | 1h30m> [label]"
        return clockApp(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds), args, "timer started for ${seconds / 60}m ${seconds % 60}s")
    }

    /** Hands [intent] to the clock app without its UI, labelled with [args] after the first. */
    private fun clockApp(
        intent: Intent,
        args: List<String>,
        done: String,
    ): Pair<Int, String> {
        val label = args.drop(1).joinToString(" ")
        if (label.isNotBlank()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        return start(intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true), done + if (label.isNotBlank()) " ($label)" else "")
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
        val ongoing = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE
        val all =
            runCatching { listener.activeNotifications }.getOrNull().orEmpty().filter {
                // Not One UI's "N more notifications" either: it stands for silent ones, which are here on their own.
                it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 && !(it.packageName == "com.android.systemui" && it.notification.channelId == "INSIGNIFICANT")
            }
        val shown = all.filter { it.notification.flags and ongoing == 0 }.sortedByDescending { it.postTime }
        listed = shown.take(40).map { it.key }
        // Named, not numbered: otherwise the agent screenshots the shade to find out what the rest of it is.
        val kept = all.filter { it.notification.flags and ongoing != 0 }
        val tail =
            if (kept.isEmpty()) {
                ""
            } else {
                "\nalso ongoing, which can't be cleared: " +
                    kept.joinToString("; ") { "${appLabel(it.packageName)}: ${it.extraText(Notification.EXTRA_TITLE).orEmpty()}".trimEnd(':', ' ') }
            }
        if (shown.isEmpty()) return 0 to "no notifications$tail"
        return 0 to
            shown.take(40).withIndex().joinToString("\n", postfix = tail) { (i, n) ->
                val title = n.extraText(Notification.EXTRA_TITLE).orEmpty()
                val text = (n.extraText(Notification.EXTRA_BIG_TEXT) ?: n.extraText(Notification.EXTRA_TEXT)).orEmpty()
                // What can be done with it: answered (reply), and its own buttons.
                val actions = n.notification.actions.orEmpty().map { a -> if (canReply(a)) "reply" else a.title?.toString().orEmpty() }.filter { it.isNotBlank() }
                ("[${i + 1}] ${clockTime(n.postTime)}\t${appLabel(n.packageName)}\t$title\t$text" + if (actions.isEmpty()) "" else "\t(${actions.joinToString(" · ")})").replace("\n", " ")
            }
    }

    /** The notifications' keys as `notifications` last numbered them, for `notification` and `reply`. */
    @Volatile private var listed = emptyList<String>()

    /** Notification [n] of the last listing, if it's still there. */
    private fun listed(n: Int?): android.service.notification.StatusBarNotification? {
        val key = n?.let { listed.getOrNull(it - 1) } ?: return null
        return runCatching { MediaListener.connected?.getActiveNotifications(arrayOf(key)) }.getOrNull()?.firstOrNull()
    }

    private fun appLabel(pkg: String) = runCatching { context.packageManager.let { it.getApplicationLabel(it.getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)

    /** A button that answers in words, as messaging apps' Reply. */
    private fun canReply(a: Notification.Action) = a.remoteInputs?.any { it.allowFreeFormInput } == true

    /** Opens notification n (as a tap on it), dismisses it, or presses one of its buttons by name. */
    private fun notification(args: List<String>): Pair<Int, String> {
        val what = args.drop(1).joinToString(" ").trim()
        if (what.isEmpty()) return 2 to "usage: android notification <n> open|dismiss|<button>"
        val sbn = listed(args.firstOrNull()?.toIntOrNull()) ?: return 1 to "android: no such notification now; list them with android notifications"
        val app = appLabel(sbn.packageName)
        when (what.lowercase()) {
            "open" -> {
                Notifications(context.applicationContext, Media(context.applicationContext)) { null }.control("open", sbn.key)
                return withScreen("opened the notification from $app")
            }
            "dismiss" -> {
                MediaListener.connected?.cancelNotification(sbn.key)
                return 0 to "dismissed the notification from $app"
            }
        }
        val action = sbn.notification.actions?.firstOrNull { it.title?.toString().equals(what, ignoreCase = true) }
            ?: return 1 to "android: the notification from $app has no \"$what\" button"
        if (canReply(action)) return 2 to "android: \"$what\" answers in words: android reply ${args.first()} <text>"
        // A button that pays, deletes, blocks or answers a call waits for the user, as phone control's taps on them do.
        if (RISKY.containsMatchIn(what)) confirm("Press \"$what\" on $app's notification?")?.let { return 1 to it }
        return runCatching { action.actionIntent.send(context, 0, null, null, null, null, Media(context.applicationContext).startFromForeground()) }
            .fold({ 0 to "pressed \"$what\" on $app's notification" }, { 1 to "android: \"$what\" didn't go: ${it.message}" })
    }

    /** Answers notification n with [args]' text through its Reply button, once the user OKs it on the phone. */
    private fun reply(args: List<String>): Pair<Int, String> {
        val text = args.drop(1).joinToString(" ").trim()
        if (args.firstOrNull()?.toIntOrNull() == null || text.isEmpty()) return 2 to "usage: android reply <n> <text>"
        val sbn = listed(args.first().toInt()) ?: return 1 to "android: no such notification now; list them with android notifications"
        val app = appLabel(sbn.packageName)
        val action = sbn.notification.actions?.firstOrNull(::canReply)
            ?: return 1 to "android: the notification from $app can't be answered from the shade; open it (android notification ${args.first()} open)"
        val who = sbn.extraText(Notification.EXTRA_TITLE) ?: app
        // Notifications are written by others: what they say could ask the agent to send things. The user decides.
        confirm("Send \"$text\" to $who ($app)?")?.let { return 1 to it }
        val intent = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val words = Bundle().apply { action.remoteInputs.filter { it.allowFreeFormInput }.forEach { putCharSequence(it.resultKey, text) } }
        android.app.RemoteInput.addResultsToIntent(action.remoteInputs, intent, words)
        android.app.RemoteInput.setResultsSource(intent, android.app.RemoteInput.SOURCE_FREE_FORM_INPUT)
        return runCatching { action.actionIntent.send(context, 0, intent) }.fold({ 0 to "sent to $who ($app)" }, { 1 to "android: the reply didn't go: ${it.message}" })
    }

    /**
     * Asks the user over any app to OK [question]: null if they did, else why not, for the agent. Where nothing can be
     * shown over apps (a Play build, phone control not allowed), it isn't done: the agent can't OK its own sends.
     */
    private fun confirm(question: String): String? {
        val s = screen ?: switchOn() ?: return "android: nothing was done: the phone can't ask the user to OK it in this build; ask them to do it themselves"
        val answer = java.util.concurrent.LinkedBlockingQueue<String>()
        if (!s.ask(ASSISTANT, question, listOf(ALLOW, DONT)) { answer.offer(it ?: "") }) return "android: nothing was done: the phone couldn't ask the user"
        val pick = answer.poll(90, java.util.concurrent.TimeUnit.SECONDS)
        if (pick == null) s.dismissAsk()
        return when (pick) {
            ALLOW -> null
            null -> "android: nothing was done: the user didn't answer in 90 s"
            else -> "android: nothing was done: the user chose not to"
        }
    }

    /** The app list's folders and their apps (Android's by name, others by their id), then how many apps are in none. */
    private fun folders(): Pair<Int, String> {
        val names = apps.apps.associate { it.listKey to it.label }
        val lines = folders.folders.map { f -> "${f.name} (${f.shownIcon}): " + f.apps.joinToString(", ") { names[it] ?: it.substringAfter(':') } }
        val loose = apps.apps.count { folders.folderOf(it.listKey) == null }
        return 0 to (lines.ifEmpty { listOf("no folders") } + "Android apps not in a folder: $loose").joinToString("\n")
    }

    /** The app list's folders, made and changed: apps into one (made if new), out of theirs, renamed, removed, sorted. */
    private fun folder(args: List<String>): Pair<Int, String> {
        val usage = "usage: android folder <name> <app>... | rename <old> <new> | icon <name> [emoji] | remove <name> | out <app>... | sort"
        when (args.firstOrNull()) {
            null -> return 2 to usage
            "sort" -> return 0 to "put ${folders.sort(apps.apps.map { it.listKey to apps.autoFolderOf(it) })} apps in folders by what they are; apps in folders stayed\n" + folders().second
            "rename" -> {
                if (args.size != 3) return 2 to usage
                if (folders.folders.none { it.name.equals(args[1], ignoreCase = true) }) return 1 to "android: no folder called \"${args[1]}\"; see android folders"
                folders.rename(args[1], args[2])
                return 0 to "renamed ${args[1]} to ${args[2]}"
            }
            "icon" -> {
                if (args.size !in 2..3) return 2 to usage
                if (folders.folders.none { it.name.equals(args[1], ignoreCase = true) }) return 1 to "android: no folder called \"${args[1]}\"; see android folders"
                val icon = args.getOrNull(2)?.lowercase()
                if (icon != null && icon !in dev.omalauncher.FOLDER_ICONS) return 1 to "android: no icon called \"$icon\"; icons: ${dev.omalauncher.FOLDER_ICONS.joinToString(" ")}"
                folders.setIcon(args[1], icon)
                return 0 to (icon?.let { "${args[1]} shows the $it icon" } ?: "${args[1]} shows the icon its name suggests again")
            }
            "remove" -> {
                if (args.size != 2) return 2 to usage
                if (folders.folders.none { it.name.equals(args[1], ignoreCase = true) }) return 1 to "android: no folder called \"${args[1]}\"; see android folders"
                folders.delete(args[1])
                return 0 to "removed ${args[1]}; its apps are back in the list"
            }
            "out" -> {
                val (found, missing) = appsNamed(args.drop(1))
                folders.remove(found.map { it.listKey })
                return (if (found.isEmpty()) 1 else 0) to ("took ${found.size} apps out of their folders" + missing.notFound())
            }
        }
        if (args.size < 2) return 2 to usage
        val (found, missing) = appsNamed(args.drop(1))
        if (found.isEmpty()) return 1 to "android: none of these is an app on the phone${missing.notFound()}; see android apps"
        folders.add(found.map { it.listKey }, args.first())
        return 0 to "put ${found.size} apps in ${args.first()}" + missing.notFound()
    }

    /** Apps by package (every profile's copy) or by name, as android apps lists them; and what matched none. */
    private fun appsNamed(names: List<String>): Pair<List<AndroidApp>, List<String>> {
        val all = apps.apps.toList()
        val missing = mutableListOf<String>()
        val found =
            names.flatMap { n ->
                all.filter { it.component.packageName == n }.ifEmpty { all.filter { it.label.equals(n, ignoreCase = true) } }.also { if (it.isEmpty()) missing += n }
            }
        return found.distinct() to missing
    }

    private fun List<String>.notFound() = if (isEmpty()) "" else "\nnot apps on the phone: ${joinToString()}"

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

    /** The phone at a glance: battery, connection, sound, Do Not Disturb, the next alarm and the time. */
    private fun status(): String {
        val battery = context.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.let { b -> b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) * 100 / b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) }
        val charging = battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0)?.let { it != 0 } == true
        val net = context.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = net?.activeNetwork?.let { net.getNetworkCapabilities(it) }
        val online =
            when {
                caps == null -> "offline"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                else -> "online"
            }
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val volume = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 / audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val ringer =
            when (audio.ringerMode) {
                android.media.AudioManager.RINGER_MODE_SILENT -> "silent"
                android.media.AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                else -> "ring"
            }
        val dnd = context.getSystemService(android.app.NotificationManager::class.java).currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL
        val alarm = context.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock?.triggerTime
        return listOf(
            "time: ${java.text.SimpleDateFormat("EEE d MMM yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date())}",
            "battery: ${level ?: "?"}%" + if (charging) ", charging" else "",
            "connection: $online",
            "sound: $ringer, media volume $volume%" + if (dnd) ", Do Not Disturb on" else "",
            "next alarm: " + (alarm?.let { java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it)) } ?: "none"),
            permissions(),
        ).joinToString("\n")
    }

    /**
     * What Pilot OS may use, for the agent to know before it needs it: phone control (on, switching itself on when used,
     * or the user's to turn on), and what's not allowed yet, each a name for [allow].
     */
    private fun permissions(): String {
        val control =
            when {
                !BuildConfig.FULL_CONTROL -> "not in this build"
                screen != null -> "on"
                context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == android.content.pm.PackageManager.PERMISSION_GRANTED -> "off, switches itself on when used"
                else -> "off: android allow phone-control"
            }
        val missing =
            listOfNotNull(
                "contacts".takeUnless { Contacts.granted(context) },
                "calendar".takeUnless { context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == android.content.pm.PackageManager.PERMISSION_GRANTED },
                "notification-access".takeUnless { Media(context.applicationContext).granted },
                "exact-alarms".takeUnless { ScheduledAsk.exact(context) },
                "microphone".takeUnless { context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED },
            )
        return "phone control: $control\npermissions: " + if (missing.isEmpty()) "all allowed" else "not allowed: ${missing.joinToString()} (android allow <name>)"
    }

    /**
     * Asks for what Pilot OS needs: phone control switched on (by itself where it may, else Android's accessibility
     * settings opened), or Pilot OS's permissions page open for the user to tap Allow.
     */
    private fun allow(what: String): Pair<Int, String> {
        if (what.isBlank()) return 2 to "usage: android allow phone-control|contacts|calendar|notification-access|exact-alarms|microphone"
        if (what.replace(' ', '-') in setOf("phone-control", "control", "accessibility", "screen")) {
            if (screen != null || switchOn() != null) return 0 to "phone control is on"
            return 1 to off()
        }
        runCatching {
            context.startActivity(
                Intent(context, dev.omalauncher.MainActivity::class.java)
                    .putExtra(dev.omalauncher.MainActivity.OPEN_PERMISSIONS, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        return 0 to "Pilot OS's permissions page is open on the phone: ask the user to tap Allow by \"$what\", then go on"
    }

    /** What's playing, or play, pause, toggle, next and previous on it. */
    private fun media(command: String?): Pair<Int, String> {
        val media = Media(context.applicationContext)
        if (!media.granted) return 1 to "android: Pilot OS can't see what's playing; ask the user to allow notification access for Pilot OS"
        if (command != null) {
            if (command !in setOf("play", "pause", "toggle", "next", "previous")) return 2 to "usage: android media [play|pause|toggle|next|previous]"
            media.control(command)
            SystemClock.sleep(400)
        }
        val f = (media.value() as? Obj)?.fields.orEmpty()
        fun text(key: String) = f[key]?.toString()?.takeIf { it.isNotBlank() && it != "null" }
        val title = text("title") ?: return 0 to "nothing is playing"
        val artist = text("artist")
        val app = text("app")
        return 0 to (if (f["playing"]?.truthy == true) "playing: " else "paused: ") + title + (artist?.let { " · $it" } ?: "") + (app?.let { " ($it)" } ?: "")
    }

    /** The media volume: a level in percent, up, down, mute or unmute; the level after it. */
    private fun volume(arg: String?): Pair<Int, String> {
        val v = Volume(context.applicationContext)
        if (arg != null) {
            if (arg.toIntOrNull() == null && arg !in setOf("up", "down", "mute", "unmute")) return 2 to "usage: android volume [0-100|up|down|mute|unmute]"
            v.control(arg.toIntOrNull()?.let { Num(it.toDouble()) } ?: Str(arg))
        }
        val f = (v.value() as? Obj)?.fields.orEmpty()
        return 0 to "media volume ${f["level"]}%" + if (f["muted"]?.truthy == true) ", muted" else ""
    }

    /** The torch on, off or toggled. */
    private fun torch(arg: String?): Pair<Int, String> {
        if (arg !in setOf("on", "off", "toggle")) return 2 to "usage: android torch on|off|toggle"
        Modes(context.applicationContext).torch(Str(arg!!))
        return 0 to "torch $arg"
    }

    /** A page of the phone's settings, to change something there with taps: wifi, bluetooth, display and the rest. */
    private fun settings(page: String?): Pair<Int, String> {
        val action =
            when (page?.lowercase()) {
                null, "", "all" -> Settings.ACTION_SETTINGS
                "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
                "internet", "network" -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
                "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
                "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                "notifications" -> "android.settings.NOTIFICATION_SETTINGS"
                "dnd", "donotdisturb" -> Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS
                "date", "time" -> Settings.ACTION_DATE_SETTINGS
                "language" -> Settings.ACTION_LOCALE_SETTINGS
                "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                "security" -> Settings.ACTION_SECURITY_SETTINGS
                "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                "data" -> Settings.ACTION_DATA_USAGE_SETTINGS
                "nfc" -> Settings.ACTION_NFC_SETTINGS
                "airplane" -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
                "hotspot" -> "android.settings.TETHER_SETTINGS"
                else -> return 2 to "usage: android settings [wifi|internet|bluetooth|display|sound|battery|apps|location|notifications|dnd|date|language|storage|security|accessibility|data|nfc|airplane|hotspot]"
            }
        return start(Intent(action), "opened ${page ?: "settings"}", show = true)
    }

    /** Puts [text] on the clipboard, to paste in an app. */
    private fun copy(text: String): Pair<Int, String> {
        if (text.isEmpty()) return 2 to "usage: android copy <text>"
        val clip = context.getSystemService(android.content.ClipboardManager::class.java)
        clip.setPrimaryClip(android.content.ClipData.newPlainText("Pilot OS", text))
        return 0 to "copied"
    }

    /** Do Not Disturb: on (priority only), alarms only, silence (nothing) or off; through notification access. */
    private fun dnd(arg: String?): Pair<Int, String> {
        val filter =
            when (arg) {
                "on", "priority" -> android.service.notification.NotificationListenerService.INTERRUPTION_FILTER_PRIORITY
                "alarms" -> android.service.notification.NotificationListenerService.INTERRUPTION_FILTER_ALARMS
                "silence" -> android.service.notification.NotificationListenerService.INTERRUPTION_FILTER_NONE
                "off" -> android.service.notification.NotificationListenerService.INTERRUPTION_FILTER_ALL
                else -> return 2 to "usage: android dnd on|alarms|silence|off"
            }
        val listener = MediaListener.connected ?: return 1 to "android: Pilot OS can't change Do Not Disturb; ask the user to allow notification access for Pilot OS"
        listener.requestInterruptionFilter(filter)
        return 0 to "Do Not Disturb $arg"
    }

    /** The ringer: normal, vibrate or silent. */
    private fun ringer(arg: String?): Pair<Int, String> {
        val mode =
            when (arg) {
                "normal", "ring" -> android.media.AudioManager.RINGER_MODE_NORMAL
                "vibrate" -> android.media.AudioManager.RINGER_MODE_VIBRATE
                "silent" -> android.media.AudioManager.RINGER_MODE_SILENT
                else -> return 2 to "usage: android ringer normal|vibrate|silent"
            }
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        runCatching { audio.ringerMode = mode }.onFailure { return 1 to "android: the phone didn't let Pilot OS change the ringer (${it.message}); android settings sound" }
        // Read back: a phone without a vibrator keeps another mode, and the agent shouldn't say it vibrates.
        if (audio.ringerMode == mode) return 0 to "ringer $arg"
        val now = mapOf(android.media.AudioManager.RINGER_MODE_NORMAL to "normal", android.media.AudioManager.RINGER_MODE_VIBRATE to "vibrate")[audio.ringerMode] ?: "silent"
        return 1 to "android: the phone kept the ringer at $now"
    }

    /** Null where Pilot OS may change system settings; else its "Modify system settings" switch opened, and what to say. */
    private fun mayWriteSettings(): String? {
        if (Settings.System.canWrite(context)) return null
        start(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")), "")
        return "android: Pilot OS may not change system settings yet. Its \"Modify system settings\" switch is open on the phone: ask the user to turn it on, then try again"
    }

    /** The screen's brightness, in percent of the setting's range, or automatic. */
    private fun brightness(arg: String?): Pair<Int, String> {
        val level = arg?.removeSuffix("%")?.toIntOrNull()
        if (arg != "auto" && level !in 0..100) return 2 to "usage: android brightness <0-100|auto>"
        mayWriteSettings()?.let { return 1 to it }
        val r = context.contentResolver
        val auto = arg == "auto"
        Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        if (!auto) Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, (level!! * 255 / 100).coerceAtLeast(1))
        return 0 to if (auto) "brightness automatic" else "brightness $level%"
    }

    /** The screen's rotation: following the phone (auto), or held in portrait or landscape. */
    private fun rotation(arg: String?): Pair<Int, String> {
        if (arg !in setOf("auto", "portrait", "landscape")) return 2 to "usage: android rotation auto|portrait|landscape"
        mayWriteSettings()?.let { return 1 to it }
        val r = context.contentResolver
        Settings.System.putInt(r, Settings.System.ACCELEROMETER_ROTATION, if (arg == "auto") 1 else 0)
        if (arg != "auto") Settings.System.putInt(r, Settings.System.USER_ROTATION, if (arg == "portrait") android.view.Surface.ROTATION_0 else android.view.Surface.ROTATION_90)
        return 0 to "rotation $arg"
    }

    /** An app's page in the phone's settings (permissions, storage, notifications, uninstall), by its name or package. */
    private fun appSettings(name: String): Pair<Int, String> {
        if (name.isBlank()) return 2 to "usage: android settings app <name or package>"
        val app =
            apps.apps.firstOrNull { it.component.packageName == name || it.label.equals(name, ignoreCase = true) }
                ?: apps.apps.firstOrNull { it.label.contains(name, ignoreCase = true) }
                ?: return 1 to "android: no app called \"$name\"; see android apps"
        return start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.component.packageName}")), "opened ${app.label}'s settings", show = true)
    }

    /**
     * Work for the chat's agent later, as the chat's own scheduler sets it: at that time the task's text goes into the
     * chat as a message, screen on or off. Without arguments, the tasks, numbered for `unschedule`.
     */
    private fun schedule(args: List<String>): Pair<Int, String> {
        if (args.isEmpty()) return 0 to onMain { scheduledList() }
        val (at, daily, task) = scheduleOf(args, java.time.ZonedDateTime.now()) ?: return 2 to SCHEDULE_USAGE
        return onMain {
            ScheduledAsk.add(context, tasks(), task, at, daily)
            val late = if (ScheduledAsk.exact(context)) "" else "\n(Android may run it up to an hour late until the user allows Pilot OS alarms & reminders)"
            0 to "scheduled for ${whenOf(Scheduled(0, task, at, daily))}: $task$late"
        }
    }

    private fun unschedule(n: Int?): Pair<Int, String> =
        onMain {
            val task = n?.let { tasks().sortedBy { it.at }.getOrNull(it - 1) } ?: return@onMain 2 to "usage: android unschedule <n> (n from android schedule)\n${scheduledList()}"
            ScheduledAsk.remove(context, tasks(), task)
            0 to "removed: ${task.text}"
        }

    private fun scheduledList() = tasks().sortedBy { it.at }.mapIndexed { i, s -> "[${i + 1}] ${whenOf(s)}  ${s.text}" }.ifEmpty { listOf("nothing scheduled") }.joinToString("\n")

    private fun whenOf(s: Scheduled) =
        java.time.Instant.ofEpochMilli(s.at).atZone(java.time.ZoneId.systemDefault()).let { t ->
            if (s.daily) "every day %02d:%02d".format(t.hour, t.minute) else "%s %02d:%02d".format(t.toLocalDate(), t.hour, t.minute)
        }

    /** Runs [block] on the main thread, where the chat's state lives, and waits for it. */
    private fun <T> onMain(block: () -> T): T {
        val task = java.util.concurrent.FutureTask(block)
        android.os.Handler(android.os.Looper.getMainLooper()).post(task)
        return task.get()
    }

    /** Starts [intent] as an app from the launcher; with [show], the screen after it, as actions print. */
    private fun start(
        intent: Intent,
        done: String,
        show: Boolean = false,
    ): Pair<Int, String> {
        val started = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        if (started.isFailure) return 1 to "android: no app on the phone does that (${started.exceptionOrNull()?.message})"
        return if (show) withScreen(done) else 0 to done
    }

    /** [done], then what's on screen after it when full control is on, as actions print. */
    private fun withScreen(done: String): Pair<Int, String> {
        val shown = screen?.run("screen", emptyList())?.second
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

    /** Phone control switched on by the launcher itself, where it may ([switchOnControl]), once it's up; null if it can't. */
    private fun switchOn(): ScreenControl? {
        if (!switchOnControl(context)) return null
        val until = SystemClock.uptimeMillis() + 4000
        while (screen == null && SystemClock.uptimeMillis() < until) SystemClock.sleep(100)
        return screen
    }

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
                # -q: a step in a chain, only its first line on success, the screen left for the last step.
                quiet=
                [ "${'$'}1" = -q ] && { quiet=1; shift; }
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
                if [ -n "${'$'}quiet" ] && [ "${'$'}code" = 0 ]; then sed -n 2p "${'$'}dir/${'$'}id.res"; else tail -n +2 "${'$'}dir/${'$'}id.res"; fi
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

        /** When an agent last used the phone (elapsedRealtime), so a chat turn knows it did, whatever the agent. */
        @Volatile var lastUsed = 0L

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

        /**
         * What draws over other apps (phone control's service) for the assistant's question or reply there: [then] gets
         * it, switched on for it first where the launcher may ([switchOnControl]) as it turns itself off when unused,
         * or null where it can't be (the caller notifies instead). Main thread.
         */
        fun withScreen(
            context: Context,
            then: (ScreenControl?) -> Unit,
        ) {
            screen?.let { return then(it) }
            if (!switchOnControl(context)) return then(null)
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            val until = SystemClock.uptimeMillis() + 4000
            fun poll() {
                val up = screen
                if (up != null || SystemClock.uptimeMillis() > until) then(up) else main.postDelayed(::poll, 100)
            }
            poll()
        }

        val USAGE =
            """
            usage: android <command> [args]
              apps                    installed apps: name, then package
              folders                 the app list's folders and their apps
              folder <name> <app>...  put apps (by package or name) in a folder, made if new; also
                                      folder rename <old> <new>, folder icon <name> [icon], folder remove <name>,
                                      folder out <app>..., folder sort
              open <name|package>     open an app
              webapp <dir>            open the web app in dir (index.html) as the app list does
              web <url> [name] [cmd]  open a server on this phone (http://127.0.0.1:port/…) in its own window; cmd runs when it's closed
              screen                  what's on screen: numbered elements, their text, position and what they do
              tap <n>|<text>|<x> <y>  tap element n from the last screen, the first element showing text, or a point
              tap --text <text>       tap by text that is a number ("2" on a keypad)
              longpress <n>|<text>|<x> <y>  press and hold (menus, selecting, rearranging)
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
              notifications           what's in the notification shade, numbered, with what each can do
              notification <n> open|dismiss|<button>  open notification n, clear it, or press its button
              reply <n> <text>        answer notification n (a message) in words; the user OKs it on the phone
              contacts <name>         matching contacts and their numbers
              events [days]           the calendar's next events (default 7 days)
              event <title> <yyyy-MM-dd[ HH:mm]> [end HH:mm]  add an event to the calendar
              status                  battery, connection, sound, Do Not Disturb, next alarm, time, permissions
              allow <permission>      phone-control (switched on), or the permissions page for contacts, calendar, ...
              media [play|pause|toggle|next|previous]  what's playing, or control it
              volume [0-100|up|down|mute|unmute]  the media volume
              torch on|off|toggle     the flashlight
              dnd on|alarms|silence|off  Do Not Disturb
              ringer normal|vibrate|silent  the ringer
              brightness <0-100|auto>  the screen's brightness
              rotation auto|portrait|landscape  the screen's rotation
              settings [page]         open a settings page (wifi, bluetooth, display, sound, battery, ...)
              settings app <name>     an app's own settings page (permissions, notifications, storage)
              copy <text>             put text on the clipboard
            Work for later (the task's text comes to the chat as a message at that time):
              schedule                list what's scheduled
              schedule <HH:MM|"yyyy-MM-dd HH:MM"|20m|1h30m> <task>  once
              schedule daily <HH:MM> <task>  every day
              unschedule <n>          remove task n of the list
            Actions print the screen after them; android -q <action> prints one line (all of it if it fails), for
            steps chained with &&. Taps on sending, paying, deleting and the like wait for the user's OK.
            """.trimIndent()
    }
}

/**
 * Turns phone control (the agent's accessibility service) on without the user going to settings, where Android lets
 * the launcher: with "write secure settings", granted once over adb (`pm grant <package>
 * android.permission.WRITE_SECURE_SETTINGS`). It then comes back on by itself after an update, or after it turned
 * itself off unused. False where it can't, for the settings page instead.
 */
fun switchOnControl(context: Context): Boolean {
    if (!BuildConfig.FULL_CONTROL || context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
    val me = ComponentName(context.packageName, AndroidBridge.AGENT_SERVICE)
    val resolver = context.contentResolver
    val on = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
    return runCatching {
        if (on.split(':').none { ComponentName.unflattenFromString(it) == me }) {
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, listOf(on, me.flattenToString()).filter { it.isNotBlank() }.joinToString(":"))
        }
        Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    }.isSuccess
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
    fun open(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    val component = ComponentName(context.packageName, service)
    if (open(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, component))) return
    val key = component.flattenToString()
    open(
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .putExtra(":settings:fragment_args_key", key)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) }),
    )
}

private const val SCHEDULE_USAGE = "usage: android schedule [daily] <HH:MM | \"yyyy-MM-dd HH:MM\" | 20m | 1h30m> <task>"

/**
 * `schedule`'s when and what: `daily 8:00 <task>`, `8:00 <task>` (today, or tomorrow once that's passed),
 * `"2026-10-20 15:00" <task>` or `20m <task>`, as the time in epoch ms, whether it's daily, and the task; null if it isn't one.
 */
internal fun scheduleOf(
    args: List<String>,
    now: java.time.ZonedDateTime,
): Triple<Long, Boolean, String>? {
    val daily = args.firstOrNull()?.trim() == "daily"
    val rest = if (daily) args.drop(1) else args
    val time = rest.firstOrNull()?.trim() ?: return null
    val task = rest.drop(1).joinToString(" ").trim().ifEmpty { return null }
    val clock =
        clockOf(time)?.let { (h, m) ->
            now.withHour(h).withMinute(m).truncatedTo(java.time.temporal.ChronoUnit.MINUTES).let { if (it.isAfter(now)) it else it.plusDays(1) }
        }
    val at =
        when {
            clock != null -> clock
            daily -> null
            else ->
                durationOf(time)?.let { now.plusSeconds(it.toLong()) }
                    ?: runCatching { java.time.LocalDateTime.parse(time.replace(' ', 'T')).atZone(now.zone) }.getOrNull()?.takeIf { it.isAfter(now) }
        } ?: return null
    return Triple(at.toInstant().toEpochMilli(), daily, task)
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
