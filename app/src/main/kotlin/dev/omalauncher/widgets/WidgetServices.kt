package dev.omalauncher.widgets

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.ui.graphics.ImageBitmap
import dev.omalauncher.BuildConfig
import android.os.Process
import kotlinx.coroutines.flow.MutableStateFlow
import dev.omalauncher.widgets.lang.Lst
import android.provider.CalendarContract
import android.database.ContentObserver
import android.content.pm.PackageManager
import android.content.ContentUris
import android.Manifest
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import android.widget.Toast
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.GuestShell
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.ShellPool
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WidgetError
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.androidAppKey
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.widgets.runtime.Alarm
import dev.omalauncher.widgets.runtime.Media
import dev.omalauncher.widgets.runtime.Modes
import dev.omalauncher.widgets.runtime.Notifications
import dev.omalauncher.widgets.runtime.PhoneCalls
import dev.omalauncher.widgets.runtime.PhoneSms
import dev.omalauncher.widgets.runtime.SecretBox
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.Streams
import dev.omalauncher.widgets.runtime.Volume
import dev.omalauncher.widgets.runtime.onBroadcast
import dev.omalauncher.widgets.runtime.readAtMost
import dev.omalauncher.widgets.runtime.watchFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import dev.omalauncher.WebSocket
import dev.omalauncher.pin
import dev.omalauncher.widgets.lang.Pins

private const val MAX_HTTP_BYTES = 1 shl 20
private const val MAX_REDIRECTS = 5

/** Open at once, all widgets together. */
private const val MAX_WEBSOCKETS = 8
private val REDIRECTS = setOf(301, 302, 303, 307, 308)
private const val NOTIFY_CHANNEL = "widgets"

/** Actions that leave the widget's sources as they were, so no refresh follows them. */
private val UNCHANGING = setOf("haptic", "copy", "notify", "share", "calls", "sms")

/** The phone's calendars an event can be added to. */
private val WRITABLE = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR} AND ${CalendarContract.Calendars.VISIBLE} = 1"

/**
 * What widgets can reach: guest commands (in shared shells, never with
 * Android permissions), HTTP, a few Android facts and actions.
 */
class WidgetServices(
    private val context: Context,
    private val proot: Proot,
    private val runtime: Runtime,
    private val scope: CoroutineScope,
) : Services {
    /** Sources share a few shells, so one slow command doesn't stall the rest. */
    val shells = ShellPool(proot, 3)

    /** Actions get their own shell: a long run(...) never delays widget updates. */
    private val actionShell = GuestShell(proot)
    private val streams = Streams(proot, scope)

    /** What's playing on the phone. */
    private val media = Media(context)
    private val notifications = Notifications(context, media, ::profileKind)
    private val volume = Volume(context)
    private val alarm = Alarm(context)
    private val modes = Modes(context)
    private val calls = PhoneCalls(context)
    private val sms = PhoneSms(context)

    /** Asks Android for leave to read the contacts, for calls("request") and sms("request"); set by the UI. */
    var askContacts: (() -> Unit)? = null

    /** Opens launcher screens ("style" or "themes", "agents", "drawer"); set by the UI. */
    var launcherAction: ((String) -> Unit)? = null

    /** The home screen's view, for haptic(): View haptics follow the user's touch feedback setting and need no permission; set by the UI. */
    var view: View? = null

    private val recent = HashMap<String, Pair<Long, Deferred<ShellResult>>>()

    /** Identical commands from several widgets within a second run once. */
    override suspend fun cmd(
        command: String,
        timeoutSeconds: Int,
    ): ShellResult {
        val now = SystemClock.elapsedRealtime()
        val job =
            synchronized(recent) {
                // Every time, not past a size: a finished result holds its whole output.
                recent.entries.removeAll { now - it.value.first > 1000 }
                recent[command]?.takeIf { now - it.first < 1000 }?.second
                    ?: scope.async(Dispatchers.IO) { shells.run(command, timeoutSeconds) }.also { recent[command] = now to it }
            }
        return job.await()
    }

    override suspend fun stream(
        command: String,
        onLine: (String) -> Unit,
    ) = streams.collect(command, onLine)

    override fun android(name: String): Value =
        when (name) {
            "battery" -> battery()
            "device" -> device()
            "system" -> system()
            "media" -> media.value()
            "notifications" -> notifications.value()
            "volume" -> volume.value()
            "alarm" -> alarm.value()
            "modes" -> modes.value()
            "calendar" -> calendar()
            "calls" -> calls.value()
            "sms" -> sms.value()
            else -> throw WidgetError("unknown android source $name")
        }

    override fun androidUpdates(name: String): Flow<Value>? =
        when (name) {
            "media" -> media.updates()
            "notifications" -> notifications.updates()
            "volume" -> volume.updates()
            "alarm" -> alarm.updates()
            "modes" -> modes.updates()
            // Again when an event changes, when access is granted, and every few minutes, as events start and end.
            "calendar" ->
                callbackFlow {
                    val observer =
                        object : ContentObserver(null) {
                            override fun onChange(selfChange: Boolean) {
                                trySend(calendar())
                            }
                        }
                    runCatching { context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer) }
                    val ticks = launch { calendarAccess.collect { trySend(calendar()) } }
                    val poll =
                        launch {
                            while (true) {
                                delay(5 * 60_000L)
                                trySend(calendar())
                            }
                        }
                    awaitClose {
                        ticks.cancel()
                        poll.cancel()
                        context.contentResolver.unregisterContentObserver(observer)
                    }
                }
                    // Two months of events is too slow a query for the main thread: the page would stutter as it comes on screen.
                    .flowOn(Dispatchers.IO)
                    .distinctUntilChanged()
            // Again when a contact changes and when leave to read them is given.
            "calls", "sms" ->
                callbackFlow {
                    val read = { trySend(if (name == "calls") calls.value() else sms.value()) }
                    val observer =
                        object : ContentObserver(null) {
                            override fun onChange(selfChange: Boolean) {
                                read()
                            }
                        }
                    // Android on some phones refuses to observe the contacts without the permission.
                    runCatching { context.contentResolver.registerContentObserver(android.provider.ContactsContract.Contacts.CONTENT_URI, true, observer) }
                    val asked = launch { contactsAccess.collect { read() } }
                    awaitClose {
                        asked.cancel()
                        context.contentResolver.unregisterContentObserver(observer)
                    }
                }
                    // Thousands of contacts are too slow a query for the main thread.
                    .flowOn(Dispatchers.IO)
                    .distinctUntilChanged()
            "battery" ->
                callbackFlow {
                    // The broadcast is sticky: registering delivers the current state at once.
                    val receiver = context.onBroadcast(IntentFilter(Intent.ACTION_BATTERY_CHANGED)) { trySend(battery()) }
                    awaitClose { context.unregisterReceiver(receiver) }
                }.distinctUntilChanged()
            else -> null
        }

    override fun androidImage(src: String) = media.art(src)

    /** "work" or "clone" for an app in a profile beside the launcher's own, as the drawer marks it; null for its own. */
    private fun profileKind(user: UserHandle): String? {
        if (user == Process.myUserHandle()) return null
        val serial = context.getSystemService(UserManager::class.java).getSerialNumberForUser(user)
        return if (runtime.androidApps.cloned(serial)) "clone" else "work"
    }

    /**
     * An app's icon as the drawer shows it (its silhouette with monochrome icons), badge included. By package, the launcher's
     * own profile first; `pkg@work` and `pkg@clone` ask for the copy in a work profile or a clone profile, and nothing else.
     */
    override fun appIcon(pkg: String): ImageBitmap? {
        val apps = runtime.androidApps
        val name = pkg.substringBefore('@')
        val app =
            when (pkg.substringAfter('@', "")) {
                "work" -> apps.apps.firstOrNull { it.component.packageName == name && it.work }
                "clone" -> apps.apps.firstOrNull { it.component.packageName == name && it.clone }
                "" -> apps.apps.firstOrNull { it.component.packageName == name && it.profile == null } ?: apps.apps.firstOrNull { it.component.packageName == name }
                else -> null
            } ?: return null
        val key = androidAppKey(app.component, app.profile)
        return if (LauncherStyle.monochromeIcons) apps.masks[key] else apps.icons[key]
    }

    override fun terminal(
        command: String?,
        fontSize: Double?,
    ) = runtime.terminals.create(command, fontSize)

    // Resolved again for every read, so a folder swapped for a link out of Linux isn't followed.
    override fun fileUpdates(path: String) = watchFile { guestFile(path) }

    override fun guestFile(path: String): File? {
        val p = if (path.startsWith("~/")) Proot.GUEST_HOME + "/" + path.removePrefix("~/") else path
        return proot.guestFile(p)
    }

    /** The phone itself, which the guest can't identify: it has no DMI tables, and /system isn't mounted. */
    private fun device(): Value =
        Obj(
            mapOf(
                "model" to Str(Build.MODEL),
                "maker" to Str(Build.MANUFACTURER.replaceFirstChar { it.uppercase() }),
                "android" to Str(Build.VERSION.RELEASE),
                "sdk" to Num(Build.VERSION.SDK_INT.toDouble()),
                "soc" to Str(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeUnless { it == Build.UNKNOWN }.orEmpty() else ""),
            ),
        )

    /**
     * What a fetch shows about the phone, all from Android, so it works without Linux:
     * kernel, uptime, memory, storage, CPU, display, build, locale and the launcher itself.
     */
    private fun system(): Value {
        val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val data = StatFs(Environment.getDataDirectory().path)
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val mode = display?.mode
        // Max clock per core in kHz; some phones don't let apps read it.
        val maxFreq =
            (0 until java.lang.Runtime.getRuntime().availableProcessors()).mapNotNull { i ->
                runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrNull()
            }.maxOrNull()
        fun num(v: Long) = Num(v.toDouble())
        return Obj(
            mapOf(
                "kernel" to Str(System.getProperty("os.version").orEmpty()),
                "uptime" to num(SystemClock.elapsedRealtime() / 1000),
                "memory" to Obj(mapOf("total" to num(memory.totalMem), "used" to num(memory.totalMem - memory.availMem), "available" to num(memory.availMem))),
                "storage" to Obj(mapOf("total" to num(data.totalBytes), "used" to num(data.totalBytes - data.availableBytes), "free" to num(data.availableBytes))),
                "cpu" to
                    Obj(
                        mapOf(
                            "soc" to Str(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeUnless { it == Build.UNKNOWN }.orEmpty() else ""),
                            "maker" to Str(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER.takeUnless { it == Build.UNKNOWN }.orEmpty() else ""),
                            "hardware" to Str(Build.HARDWARE),
                            "cores" to num(java.lang.Runtime.getRuntime().availableProcessors().toLong()),
                            "abi" to Str(Build.SUPPORTED_ABIS.firstOrNull().orEmpty()),
                            "maxMhz" to (maxFreq?.let { num(it / 1000) } ?: Null),
                        ),
                    ),
                "display" to
                    Obj(
                        mapOf(
                            "width" to (mode?.let { num(it.physicalWidth.toLong()) } ?: Null),
                            "height" to (mode?.let { num(it.physicalHeight.toLong()) } ?: Null),
                            "hz" to (mode?.let { Num(Math.round(it.refreshRate).toDouble()) } ?: Null),
                            "dpi" to num(context.resources.displayMetrics.densityDpi.toLong()),
                        ),
                    ),
                "build" to Str(Build.DISPLAY),
                "codename" to Str(Build.DEVICE),
                "patch" to Str(Build.VERSION.SECURITY_PATCH),
                "locale" to Str(java.util.Locale.getDefault().toLanguageTag()),
                "timezone" to Str(java.util.TimeZone.getDefault().id),
                "launcher" to Str(BuildConfig.VERSION_NAME),
                "theme" to (runtime.themes.current?.title?.let(::Str) ?: Null),
                "apps" to num(runtime.androidApps.apps.size.toLong()),
            ),
        )
    }

    /**
     * The next two months of events from the phone's calendars, soonest first, and the calendars an event can be added
     * to: `{allowed, canWrite, events: [{id, title, start, end, allDay, location, calendar, calendarId, recurring}], calendars:
     * [{id, name, account, kind}]}`, times in Unix seconds, `kind` google, local (on the phone only) or other. Without
     * calendar access, `allowed` is false; without leave to add to it, `canWrite`.
     */
    private fun calendar(): Value {
        val allowed = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        val canWrite = context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED
        if (!allowed) return Obj(mapOf("allowed" to bool(false), "canWrite" to bool(canWrite), "events" to Lst(emptyList()), "calendars" to Lst(emptyList())))
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, now - 12 * 3_600_000L); ContentUris.appendId(it, now + 62 * 86_400_000L) }.build()
        val columns =
            arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.EVENT_LOCATION,
                CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
                CalendarContract.Instances.EVENT_ID,
                CalendarContract.Instances.CALENDAR_ID,
                CalendarContract.Instances.RRULE,
            )
        val events = ArrayList<Value>()
        runCatching {
            context.contentResolver.query(uri, columns, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
                while (c.moveToNext() && events.size < 200) {
                    val end = c.getLong(2)
                    // Over already: only today's past events are any use, and not those.
                    if (end < now) continue
                    events +=
                        Obj(
                            mapOf(
                                "title" to Str(c.getString(0) ?: ""),
                                "start" to Num(c.getLong(1) / 1000.0),
                                "end" to Num(end / 1000.0),
                                "allDay" to bool(c.getInt(3) != 0),
                                "location" to (c.getString(4)?.takeIf { it.isNotBlank() }?.let(::Str) ?: Null),
                                "calendar" to (c.getString(5)?.let(::Str) ?: Null),
                                "id" to Num(c.getLong(6).toDouble()),
                                "calendarId" to Num(c.getLong(7).toDouble()),
                                // One of a series: changing it here would change them all.
                                "recurring" to bool(!c.getString(8).isNullOrEmpty()),
                            ),
                        )
                }
            }
        }.onFailure { Log.w("widgets", "cannot read the calendar", it) }
        val calendars = ArrayList<Value>()
        runCatching {
            val cols = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE)
            context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, cols, WRITABLE, null, "${CalendarContract.Calendars.ACCOUNT_NAME} ASC")?.use { c ->
                while (c.moveToNext()) {
                    val kind =
                        when (c.getString(3)) {
                            "com.google" -> "google"
                            CalendarContract.ACCOUNT_TYPE_LOCAL -> "local"
                            else -> "other"
                        }
                    calendars +=
                        Obj(mapOf("id" to Num(c.getLong(0).toDouble()), "name" to Str(c.getString(1) ?: ""), "account" to Str(c.getString(2) ?: ""), "kind" to Str(kind)))
                }
            }
        }.onFailure { Log.w("widgets", "cannot list the calendars", it) }
        return Obj(mapOf("allowed" to bool(true), "canWrite" to bool(canWrite), "events" to Lst(events), "calendars" to Lst(calendars)))
    }

    /**
     * Adds an event to the phone's calendar [calendarId] (from the calendar source's `calendars`; the primary one when
     * left out): [start] and [end] in Unix seconds (an hour, or the day, when [end] is left out).
     */
    private fun addEvent(
        title: String,
        start: Value?,
        end: Value?,
        allDay: Value?,
        calendarId: Value?,
    ) {
        val event = eventValues(title, start, end, allDay) ?: return
        (calendarId as? Num)?.v?.toLong()?.takeIf { it > 0 }?.let { event.put(CalendarContract.Events.CALENDAR_ID, it) }
        writeCalendar { insertEvent(it, event) }
    }

    /** Changes the phone's event [id] (an event's `id` from the calendar source) to [title] at [start]. */
    private fun editEvent(args: List<Value>) {
        val id = (args[0] as? Num)?.v?.toLong() ?: return
        val event = eventValues(args.getOrNull(1)?.toString() ?: return, args.getOrNull(2), args.getOrNull(3), args.getOrNull(4)) ?: return
        writeCalendar { it.contentResolver.update(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), event, null, null) }
    }

    /** Deletes the phone's event [id]. */
    private fun deleteEvent(id: Value) {
        val event = (id as? Num)?.v?.toLong() ?: return
        writeCalendar { it.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event), null, null) }
    }

    /** [calendarEvent] from a widget's values: Unix seconds, and an all-day flag. */
    private fun eventValues(
        title: String,
        start: Value?,
        end: Value?,
        allDay: Value?,
    ): android.content.ContentValues? {
        val begin = ((start as? Num)?.v ?: return null).times(1000).toLong()
        return calendarEvent(title, begin, (end as? Num)?.v?.times(1000)?.toLong(), allDay?.truthy == true)
    }

    /** Writes to the calendar now, or, without leave yet, asks and writes once it's given. */
    private fun writeCalendar(write: (Context) -> Unit) {
        if (context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
            runCatching { write(context) }.onFailure { Log.w("widgets", "cannot change the calendar", it) }
        } else {
            pendingWrite = write
            launcherAction?.invoke(CALENDAR_WRITE)
        }
    }

    /** Android hides the battery from the guest (/sys/class/power_supply), so expose it here. */
    private fun battery(): Value {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        // Some builds report no scale (0); dividing by it would throw inside the battery receiver.
        val scale = (intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).takeIf { it > 0 } ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        fun extra(name: String) = intent?.getIntExtra(name, -1)?.takeIf { it >= 0 }
        val health =
            when (extra(BatteryManager.EXTRA_HEALTH)) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "good"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheating"
                BatteryManager.BATTERY_HEALTH_DEAD -> "dead"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "over voltage"
                BatteryManager.BATTERY_HEALTH_COLD -> "cold"
                BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "failing"
                else -> null
            }
        val plugged =
            when (extra(BatteryManager.EXTRA_PLUGGED)) {
                BatteryManager.BATTERY_PLUGGED_AC -> "ac"
                BatteryManager.BATTERY_PLUGGED_USB -> "usb"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
                BatteryManager.BATTERY_PLUGGED_DOCK -> "dock"
                else -> null
            }
        return Obj(
            mapOf(
                "level" to Num(if (level >= 0) (level * 100 / scale).toDouble() else 0.0),
                "charging" to bool(charging),
                "status" to Str(if (charging) "charging" else "on battery"),
                // Reported in tenths of a degree and in millivolts.
                "temp" to (extra(BatteryManager.EXTRA_TEMPERATURE)?.let { Num(it / 10.0) } ?: Null),
                "voltage" to (extra(BatteryManager.EXTRA_VOLTAGE)?.let { Num(it / 1000.0) } ?: Null),
                "health" to (health?.let(::Str) ?: Null),
                "plugged" to (plugged?.let(::Str) ?: Null),
                "technology" to (intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?.takeIf { it.isNotBlank() }?.let(::Str) ?: Null),
                "cycles" to ((if (Build.VERSION.SDK_INT >= 34) extra(BatteryManager.EXTRA_CYCLE_COUNT) else null)?.let { Num(it.toDouble()) } ?: Null),
            ),
        )
    }

    /** Runs a widget action: terminal, app, run, url, launcher, media, volume, notification, ... */
    override fun act(
        name: String,
        args: List<Value>,
        done: () -> Unit,
    ) {
        // A value still loading (…) would otherwise open, copy or run the text "null".
        if (args.firstOrNull() == Null) return
        val arg = args.firstOrNull()?.toString().orEmpty()
        if (name == "run") return run(arg) { done() }
        when (name) {
            // Named after the command (btop, dua, ...) unless the widget passes a name.
            "terminal" -> runtime.terminal("$arg; exec bash", args.getOrNull(1)?.toString() ?: arg.substringBefore(' '))
            "app" -> runtime.launchApp(arg)
            // Any scheme an app handles: tel:, geo:, mailto:, ... One nothing handles mustn't crash the launcher.
            "url" ->
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(arg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(context, "no app opens $arg", Toast.LENGTH_SHORT).show()
                }
            "launcher" -> launcherAction?.invoke(arg)
            "media" -> media.control(arg)
            "volume" -> volume.control(args[0])
            "notification" -> args.getOrNull(1)?.takeIf { it != Null }?.let { notifications.control(arg, it.toString()) }
            "androidApp" -> context.packageManager.getLaunchIntentForPackage(arg)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "copy" -> copy(arg)
            "notify" -> notify(arg, args.getOrNull(1)?.takeIf { it != Null }?.toString())
            "torch" -> modes.torch(args[0])
            "share" -> share(arg)
            "addEvent" -> addEvent(arg, args.getOrNull(1), args.getOrNull(2), args.getOrNull(3), args.getOrNull(4))
            "editEvent" -> editEvent(args)
            "deleteEvent" -> deleteEvent(args[0])
            // Only what the user finishes: the dialer with the number in, the messaging app with the text in.
            "calls" ->
                when (arg) {
                    "request" -> askContacts()
                    "call", "open" -> calls.call(args.getOrNull(1))
                    "contact" -> calls.contact(args.getOrNull(1))
                }
            "sms" ->
                when (arg) {
                    "request" -> askContacts()
                    "send" -> sms.compose(args.getOrNull(1), args.getOrNull(2))
                    "open" -> sms.compose(args.getOrNull(1), null)
                }
            // A widget's own taps are small steps (settings › gestures › haptics).
            "haptic" -> if (dev.omalauncher.ui.Haptics.allowed(small = true)) view?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        }
        // Anything the action changed should show up without waiting for the next interval. These change nothing a
        // source reads: a tap that only buzzes or copies mustn't run every command and request of the widget again.
        if (name in UNCHANGING) return
        scope.launch {
            delay(500)
            done()
        }
    }

    override fun run(
        command: String,
        done: (ShellResult?) -> Unit,
    ) {
        // Never retried: a shell dying mid-command must not run a side effect twice.
        scope.launch { done(runCatching { actionShell.run(command, 30, retry = false) }.getOrNull()) }
    }

    override suspend fun http(
        url: String,
        headers: Map<String, String>,
        timeoutSeconds: Int,
        body: ByteArray?,
        method: String,
        pin: String?,
    ): ShellResult =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://") && !url.startsWith("http://")) return@withContext ShellResult("", "not an http(s) URL: $url", -1)
            val pinned =
                pin?.let {
                    if (!url.startsWith("https://")) return@withContext ShellResult("", "pin: needs an https:// URL: $url", -1)
                    Pins.normalize(it) ?: return@withContext ShellResult("", "pin: isn't a SHA-256 (64 hex digits): $it", -1)
                }
            try {
                val start = URL(url)
                var target = start
                var sendMethod = if (body != null) method else "GET"
                var sendBody = body
                // Followed here rather than by HttpURLConnection, which would take the widget's headers (an API key, a
                // secret) along to whatever server a redirect names: they go only to the server the widget wrote out.
                repeat(MAX_REDIRECTS + 1) {
                    val connection = target.openConnection() as HttpURLConnection
                    try {
                        connection.instanceFollowRedirects = false
                        if (pinned != null) (connection as HttpsURLConnection).pin(pinned)
                        connection.connectTimeout = timeoutSeconds * 1000
                        connection.readTimeout = timeoutSeconds * 1000
                        connection.setRequestProperty("User-Agent", "pilot-os-widgets")
                        if (origin(target) == origin(start)) headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
                        connection.requestMethod = sendMethod
                        // A DELETE usually has no body, and some servers refuse one.
                        sendBody?.takeIf { sendMethod != "DELETE" || it.isNotEmpty() }?.let { bytes ->
                            connection.doOutput = true
                            connection.setFixedLengthStreamingMode(bytes.size)
                            connection.outputStream.use { it.write(bytes) }
                        }
                        val code = connection.responseCode
                        val location = connection.getHeaderField("Location")
                        if (code in REDIRECTS && location != null) {
                            // The pin is for this one server; wherever else it points isn't known to be it.
                            if (pinned != null) return@withContext ShellResult("", "a pinned request was redirected (to $location), not followed", -1)
                            val next = redirect(code, target, URL(target, location), sendMethod, sendBody)
                            target = next.url
                            sendMethod = next.method
                            sendBody = next.body
                            return@repeat
                        }
                        val stream = if (code >= 400) connection.errorStream else connection.inputStream
                        // Widgets show a few values; a runaway response mustn't fill memory.
                        val body = stream?.use { String(readAtMost(it, MAX_HTTP_BYTES), Charsets.UTF_8) }.orEmpty()
                        return@withContext if (code in 200..299) ShellResult(body.trimEnd(), "", code) else ShellResult(body.trimEnd(), connection.responseMessage.orEmpty(), code)
                    } finally {
                        connection.disconnect()
                    }
                }
                ShellResult("", "too many redirects", -1)
            } catch (e: IOException) {
                ShellResult("", e.message ?: e.toString(), -1)
            } catch (e: IllegalArgumentException) {
                // A header Android won't send: an empty name, a line break or a control character in one.
                ShellResult("", "a header can't be sent: ${e.message ?: e}", -1)
            }
        }

    override suspend fun webSocket(
        url: String,
        headers: Map<String, String>,
        pin: String?,
        opened: ((String) -> Boolean) -> Unit,
        onText: (String) -> Unit,
        onBinary: () -> Unit,
    ) {
        val pinned = pin?.let { Pins.normalize(it) ?: throw IOException("pin: isn't a SHA-256 (64 hex digits): $it") }
        // Each holds a thread and a connection.
        if (webSockets.incrementAndGet() > MAX_WEBSOCKETS) {
            webSockets.decrementAndGet()
            throw IOException("over $MAX_WEBSOCKETS WebSockets are open at once on the pages around this one")
        }
        try {
            val socket = AtomicReference<WebSocket?>()
            val gone = AtomicBoolean()
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation {
                    gone.set(true)
                    socket.get()?.close(1001)
                }
                thread(name = "owl-ws", isDaemon = true) {
                    try {
                        val ws = WebSocket.connect(url, headers, pinned)
                        socket.set(ws)
                        if (gone.get()) return@thread ws.cancel()
                        // Handlers send on the main thread; WebSocket writes on a thread of its own.
                        opened(ws::send)
                        val closed = ws.listen(onText) { onBinary() }
                        // Going away (a server restarting) or no code is how a connection ends; anything else says why.
                        if (closed.code !in setOf(1000, 1001, 1005)) {
                            throw IOException("the server closed it with ${closed.code}" + closed.reason.ifEmpty { null }?.let { ": $it" }.orEmpty())
                        }
                        cont.resume(Unit)
                    } catch (e: Exception) {
                        cont.resumeWithException(e as? IOException ?: IOException(e.message ?: e.toString(), e))
                    }
                }
            }
        } finally {
            webSockets.decrementAndGet()
        }
    }

    private val webSockets = AtomicInteger()

    /** Android's question, unless the contacts may be read already. */
    private fun askContacts() {
        if (dev.omalauncher.Contacts.granted(context)) contactsAccess.value++ else askContacts?.invoke()
    }

    override fun seal(plain: ByteArray) = SecretBox.seal(plain)

    override fun unseal(sealed: ByteArray) = SecretBox.unseal(sealed)

    private fun copy(text: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("widget", text))
        // Android 13+ confirms copies itself.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "copied", Toast.LENGTH_SHORT).show()
    }

    /** share(text): Android's share sheet, to send the text to any app. */
    private fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private var notificationId = 1000

    /** notify(title, text): an Android notification that opens the home screen. Needs the notification permission. */
    private fun notify(
        title: String,
        text: String?,
    ) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) {
            Log.w("widgets", "notify: notifications are off for the launcher")
            return
        }
        nm.createNotificationChannel(NotificationChannel(NOTIFY_CHANNEL, "Widgets", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n =
            Notification
                .Builder(context, NOTIFY_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        nm.notify(notificationId++, n)
    }

    companion object {
        /** Bumped when calendar access is granted, so calendar widgets read the events right away. */
        val calendarAccess = MutableStateFlow(0)

        /** Bumped when leave to read the contacts is given, so android.calls and android.sms read them right away. */
        val contactsAccess = MutableStateFlow(0)

        /** The launcher action that asks to write to the calendar, then adds the event waiting for it. */
        const val CALENDAR_WRITE = "calendar:write"

        /** A change a widget made before the calendar could be written to; made once it can. */
        private var pendingWrite: ((Context) -> Unit)? = null

        /** Leave to write to the calendar given (or not): makes the waiting change, if any. */
        fun calendarWritable(context: Context, granted: Boolean) {
            if (granted) calendarAccess.value++
            val write = pendingWrite ?: return
            pendingWrite = null
            if (granted) runCatching { write(context) }.onFailure { Log.w("widgets", "cannot change the calendar", it) }
        }

        /** An event's title and times (ms) as the calendar stores them: all-day ones from midnight UTC of their day. */
        internal fun calendarEvent(
            title: String,
            start: Long,
            end: Long?,
            allDay: Boolean,
        ) = android.content.ContentValues().apply {
            put(CalendarContract.Events.TITLE, title)
            if (allDay) {
                val day = java.time.Instant.ofEpochMilli(start).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                val midnight = day.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                put(CalendarContract.Events.DTSTART, midnight)
                put(CalendarContract.Events.DTEND, midnight + 86_400_000L)
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
            } else {
                put(CalendarContract.Events.DTSTART, start)
                put(CalendarContract.Events.DTEND, end ?: (start + 3_600_000L))
                put(CalendarContract.Events.ALL_DAY, 0)
                put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
            }
        }

        /** Into the calendar it names, else the phone's primary one or the first visible one it may add to; says so when there's none. */
        internal fun insertEvent(
            context: Context,
            event: android.content.ContentValues,
        ) {
            runCatching {
                if (event.containsKey(CalendarContract.Events.CALENDAR_ID)) {
                    context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, event)
                    return
                }
                val calendars = CalendarContract.Calendars.CONTENT_URI
                val id =
                    context.contentResolver.query(calendars, arrayOf(CalendarContract.Calendars._ID), WRITABLE, null, "${CalendarContract.Calendars.IS_PRIMARY} DESC")?.use { c ->
                        if (c.moveToFirst()) c.getLong(0) else null
                    }
                if (id == null) {
                    Toast.makeText(context, "No calendar on the phone to add it to", Toast.LENGTH_SHORT).show()
                    return
                }
                context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, android.content.ContentValues(event).apply { put(CalendarContract.Events.CALENDAR_ID, id) })
            }.onFailure { Log.w("widgets", "cannot add to the calendar", it) }
        }
    }
}

/** A URL's scheme, host and port: a redirect that keeps them keeps the widget's headers. */
internal fun origin(u: URL) = Triple(u.protocol, u.host.lowercase(), if (u.port == -1) u.defaultPort else u.port)

internal class Redirect(
    val url: URL,
    val method: String,
    val body: ByteArray?,
)

/**
 * Where a [code] redirect from [from] to [to] goes, and what's sent there: as browsers do, 303 asks for a GET, as 301
 * and 302 do for a POST; the others send the same again. Throws when it isn't followed: to a URL that isn't http(s),
 * from https down to http, or a body (a secret in it, say) to another server than the one the widget wrote out.
 */
internal fun redirect(
    code: Int,
    from: URL,
    to: URL,
    method: String = "GET",
    body: ByteArray? = null,
): Redirect {
    if (to.protocol != "https" && to.protocol != "http") throw IOException("redirected to a URL that isn't http(s), not followed")
    if (from.protocol == "https" && to.protocol == "http") throw IOException("redirected from https to http (${to.host}), not followed")
    if (code == 303 || (code == 301 || code == 302) && method == "POST") return Redirect(to, "GET", null)
    if (body != null && body.isNotEmpty() && origin(to) != origin(from)) throw IOException("redirected to another server (${to.host}), which would get the request's body: not followed")
    return Redirect(to, method, body)
}
