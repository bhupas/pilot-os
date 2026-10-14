package dev.omalauncher.ui

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.omalauncher.BuildConfig
import dev.omalauncher.ScheduledAsk
import dev.omalauncher.linux.AndroidBridge
import dev.omalauncher.linux.openAccessibilitySettings
import dev.omalauncher.linux.switchOnControl
import dev.omalauncher.widgets.WidgetServices
import dev.omalauncher.widgets.runtime.Media

/** Set once the launcher has asked to be the home app (MainActivity asks on arriving home, unless this list did). */
internal const val HOME_ROLE_ASKED = "home_role_asked"

/** The runtime permissions the launcher has asked for before: asked again without "allow", Android only says no. */
private const val PERMISSIONS_ASKED = "permissions_asked"

/**
 * A permission or special access the launcher uses and what it's for, in the order "allow all" asks: Android's
 * own questions first, then its settings pages, the home app last.
 */
internal enum class Permission(
    val title: String,
    val why: String,
    /** The permission Android asks about itself; null for access the user turns on in a settings page. */
    val runtime: String? = null,
    /** The first Android version that has it. */
    val since: Int = 29,
) {
    Microphone("Microphone", "Talk to search and to your assistant", Manifest.permission.RECORD_AUDIO),
    Notifications("Notifications", "Know when setup is done and when your assistant replies", Manifest.permission.POST_NOTIFICATIONS, since = 33),
    Contacts("Contacts", "Find people in search, to call or text them", Manifest.permission.READ_CONTACTS),
    Calendar("Calendar", "Show your events in widgets", Manifest.permission.READ_CALENDAR),
    NotificationAccess("Notification access", "Show what's playing and your notifications in widgets"),
    Alarms("Alarms and reminders", "Send messages you schedule for your assistant on time", since = 31),
    // Banking apps refuse to open while a service that can read the screen is on: it's never asked for in setup, and
    // it turns itself off once the assistant is done with it (AgentService).
    PhoneControl("Phone control", "Your assistant taps and types for you. Turns off when done, so banking apps work"),
    Home("Home app", "Open Pilot OS when you press home"),
    ;

    companion object {
        /** The ones this phone and build have: some came after Android 10, and only builds outside Play let the assistant use the phone. */
        fun available(
            sdk: Int,
            fullControl: Boolean,
            homeRole: Boolean,
        ) = entries.filter { sdk >= it.since && (it != PhoneControl || fullControl) && (it != Home || homeRole) }
    }
}

/**
 * Which [Permission]s are allowed, and asking for them: Android's question, or its settings page for special
 * access. [allowed] is checked again each time the launcher comes back to the front, from a settings page too.
 */
@Stable
internal class PermissionsState(
    private val activity: Activity,
    val list: List<Permission>,
) {
    /** Bumped on each return to the launcher; [allowed] reads it, so the rows check again. */
    private var checks by mutableIntStateOf(0)

    /** What "allow all" has still to ask, in order; null while it isn't going. */
    private var queue: MutableList<Permission>? = null

    /** A settings page is open for "allow all": the next one is asked once the launcher is back. */
    private var away = false

    /**
     * The launcher went out of sight since that page was opened. The launcher also comes back to the front for a
     * moment as Android's permission question closes, before the page just opened covers it: that isn't a return.
     */
    private var hidden = false

    /** "Allow all" went through the list; what's still not allowed was declined. */
    var askedAll by mutableStateOf(false)
        private set

    lateinit var askRuntime: ActivityResultLauncher<Array<String>>
    lateinit var askHome: ActivityResultLauncher<Intent>

    private val media by lazy { Media(activity.applicationContext) }
    private val roles get() = activity.getSystemService(RoleManager::class.java)
    private val prefs = activity.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    fun allowed(p: Permission): Boolean {
        checks
        return when (p) {
            Permission.NotificationAccess -> media.granted
            Permission.Alarms -> ScheduledAsk.exact(activity)
            Permission.PhoneControl -> AndroidBridge.controlOn.value
            Permission.Home -> roles.isRoleHeld(RoleManager.ROLE_HOME)
            else -> activity.checkSelfPermission(p.runtime!!) == PackageManager.PERMISSION_GRANTED
        }
    }

    val missing get() = list.filterNot(::allowed)

    /** One row's "allow". */
    fun ask(p: Permission) {
        queue = null
        request(p)
    }

    /** Goes through every one not allowed yet: Android's questions together, then each settings page in turn. */
    fun askAll() {
        val left = missing
        // One said no to for good isn't asked again: Android answers no at once, showing nothing, and "allow all"
        // looked like it did nothing. The app's page instead, once for all such, after the ones it can still ask.
        val (refused, askable) = left.filter { it.runtime != null }.partition { refused(it.runtime!!) }
        queue = (refused.take(1) + left.filter { it.runtime == null }).toMutableList()
        val runtime = askable.mapNotNull { it.runtime }
        if (runtime.isEmpty()) return next()
        launchRuntime(runtime)
    }

    /** When Android's question was last asked for, to tell an answer nobody gave (see [answered]). */
    private var askedAt = 0L

    private fun launchRuntime(runtime: List<String>) {
        noteAsked(runtime)
        askedAt = android.os.SystemClock.uptimeMillis()
        askRuntime.launch(runtime.toTypedArray())
    }

    /** Android's answer to its question, or the home app chooser closing. */
    fun answered(result: Map<String, Boolean>) {
        if (result[Manifest.permission.READ_CALENDAR] == true) WidgetServices.calendarAccess.value++
        checks++
        // Answered no before anyone could have read a question: Android didn't ask, as the permission was refused for
        // good (in its settings, or before the launcher noted what it asked). The app's page then, where it still can be.
        val unasked = android.os.SystemClock.uptimeMillis() - askedAt < UNASKED_MS && result.any { (p, ok) -> !ok && !activity.shouldShowRequestPermissionRationale(p) }
        if (unasked) open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))) else next()
    }

    fun resumed() {
        checks++
        if (away && hidden) {
            away = false
            next()
        }
    }

    fun stopped() {
        hidden = true
    }

    private fun next() {
        val q = queue ?: return
        val p = q.removeFirstOrNull()
        if (p == null) {
            queue = null
            askedAll = true
        } else if (allowed(p)) {
            next()
        } else {
            request(p)
        }
    }

    private fun request(p: Permission) {
        val runtime = p.runtime
        when {
            // Once said no to for good, Android doesn't ask again: the app's page, where it can still be allowed.
            runtime != null && refused(runtime) ->
                open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
            runtime != null -> launchRuntime(listOf(runtime))
            p == Permission.NotificationAccess -> away { media.openAccessSettings() }
            p == Permission.Alarms -> away { ScheduledAsk.askExact(activity) }
            p == Permission.PhoneControl && switchOnControl(activity) -> {
                checks++
                next()
            }
            p == Permission.PhoneControl -> away { openAccessibilitySettings(activity, AndroidBridge.AGENT_SERVICE) }
            // Android's chooser the first time, as MainActivity asks; after that its default apps page.
            prefs.getBoolean(HOME_ROLE_ASKED, false) -> open(Intent(Settings.ACTION_HOME_SETTINGS))
            else -> {
                prefs.edit().putBoolean(HOME_ROLE_ASKED, true).apply()
                askHome.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
            }
        }
    }

    private fun open(intent: Intent) = away { activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    /** Opens a settings page; "allow all" goes on when the launcher is back, or right away if it didn't open. */
    private fun away(open: () -> Unit) {
        hidden = false
        away = runCatching(open).isSuccess
        if (!away) next()
    }

    private fun asked() = prefs.getStringSet(PERMISSIONS_ASKED, null).orEmpty()

    /** Said no to for good: asked before, and Android won't ask again. */
    private fun refused(runtime: String) = runtime in asked() && !activity.shouldShowRequestPermissionRationale(runtime)

    private fun noteAsked(runtime: List<String>) = prefs.edit().putStringSet(PERMISSIONS_ASKED, asked() + runtime).apply()
}

/** The permissions this phone and build have, checked again whenever the launcher comes back to the front. */
@Composable
internal fun rememberPermissions(setup: Boolean = false): PermissionsState {
    val activity = checkNotNull(LocalActivity.current)
    val state =
        remember {
            val homeRole = activity.getSystemService(RoleManager::class.java).isRoleAvailable(RoleManager.ROLE_HOME)
            // Setup leaves phone control out: the assistant asks for it when it first needs the phone.
            PermissionsState(activity, Permission.available(android.os.Build.VERSION.SDK_INT, BuildConfig.FULL_CONTROL && !setup, homeRole))
        }
    state.askRuntime = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions(), state::answered)
    state.askHome = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { state.answered(emptyMap()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { state.resumed() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { state.stopped() }
    return state
}

/** The permissions on one card: what each is for, and "allow" or a check. The welcome and settings › permissions show it. */
@Composable
internal fun PermissionList(state: PermissionsState) {
    GroupCard(*state.list.map { p -> @Composable { PermissionRow(p, state.allowed(p)) { state.ask(p) } } }.toTypedArray())
}

@Composable
private fun PermissionRow(
    permission: Permission,
    allowed: Boolean,
    onAllow: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = !allowed, onClick = onAllow).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(permission.icon)
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            BasicText(permission.title, style = Mono.copy(fontSize = TextSize.Item))
            // Android's switch for it is in accessibility settings, under its own name: say so until it's on.
            val why = if (permission == Permission.PhoneControl && !allowed) "${permission.why}. Turn on Pilot OS" else permission.why
            BasicText(why, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
        if (allowed) {
            // Done is success, not the main action: the accent stays for "allow all".
            Image(Icons.Check, "Allowed", Modifier.padding(horizontal = 12.dp).size(24.dp), colorFilter = ColorFilter.tint(Palette.green))
        } else {
            ActionButton("allow", Palette.accent, onAllow)
        }
    }
}

private val Permission.icon
    get() =
        when (this) {
            Permission.Microphone -> Icons.Mic
            Permission.Notifications -> Icons.Message
            Permission.Contacts -> Icons.Phone
            Permission.Calendar -> Icons.Calendar
            Permission.NotificationAccess -> Icons.Play
            Permission.Alarms -> Icons.Timer
            Permission.PhoneControl -> Icons.Agent
            Permission.Home -> Icons.Apps
        }

/** Settings › permissions: the welcome's list again, for anything skipped then. */
@Composable
internal fun PermissionsScreen(onDismiss: () -> Unit) {
    val permissions = rememberPermissions()
    OverlayPanel("permissions", onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            BasicText(
                "What Pilot OS can use, and what for. Allow anything you skipped when you set it up.",
                Modifier.padding(start = 8.dp, end = 8.dp),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
            // As Android's own permissions page: what's still to allow first, with the one button for all of it.
            val missing = permissions.missing
            if (missing.isNotEmpty()) {
                Group("not allowed yet", *missing.map { p -> @Composable { PermissionRow(p, false) { permissions.ask(p) } } }.toTypedArray())
                Spacer(Modifier.height(16.dp))
                PrimaryButton("allow all", onClick = permissions::askAll)
            }
            val allowed = permissions.list.filter { it !in missing }
            if (allowed.isNotEmpty()) Group("allowed", *allowed.map { p -> @Composable { PermissionRow(p, true) { permissions.ask(p) } } }.toTypedArray())
        }
    }
}

/** Quicker than anyone answers a question: Android answered for itself, without showing one. */
private const val UNASKED_MS = 400L
