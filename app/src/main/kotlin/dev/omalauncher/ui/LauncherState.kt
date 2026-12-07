package dev.omalauncher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.focus.FocusRequester
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import android.content.Context
import dev.omalauncher.GestureService

/** App panel position (above the bar): 0 = closed, 1 = open. Follows the finger while dragging. */
class LauncherState {
    val drawer = Animatable(0f)
    var styleOpen by mutableStateOf(false)
    var agentsOpen by mutableStateOf(false)
    var storeOpen by mutableStateOf(false)


    /** Asking what a new widget or tool should do, before an agent makes it. */
    var describing by mutableStateOf(false)

    /** Asking what a new Linux app should do, before an agent builds it. */
    var describingApp by mutableStateOf(false)
    var settingsOpen by mutableStateOf(false)

    /** The long press menu on home (wallpaper and style, widgets, settings), as stock launchers have. */
    var homeMenuOpen by mutableStateOf(false)

    /** Home's pages to add or remove (see PagesSheet), from the long press menu. */
    var pagesOpen by mutableStateOf(false)

    /** The settings category open over settings' top page; null for the top page. Back returns to the top. */
    var settingsPage by mutableStateOf<SettingsPage?>(null)
    var packagesOpen by mutableStateOf(false)
    var licensesOpen by mutableStateOf(false)

    /** Settings › hidden apps: the apps taken out of the drawer, to bring back. */
    var hiddenAppsOpen by mutableStateOf(false)

    /** Settings › permissions: what the welcome asked for, for anything skipped there. */
    var permissionsOpen by mutableStateOf(false)

    /** The Linux sheet: install, progress, remove. Opened by anything that needs Linux. */
    var linuxOpen by mutableStateOf(false)

    /** The widget whose share panel is open: a QR code and link, or the store. */
    var sharing by mutableStateOf<dev.omalauncher.widgets.WidgetSpec?>(null)

    /** A widget link that was opened (scanned from a QR code), waiting for the user to read it and add it. */
    var shared by mutableStateOf<String?>(null)


    /** The open drawer or a full-screen panel hides the home screen; animated widgets stop ticking under it. */
    val homeCovered: Boolean
        get() =
            drawer.value > 0.99f || settingsOpen || styleOpen || agentsOpen || storeOpen || packagesOpen || linuxOpen || licensesOpen ||
                hiddenAppsOpen || permissionsOpen || shared != null || sharing != null

    /** Closes every overlay screen (settings and what it opens). */
    fun closeScreens() {
        styleOpen = false
        agentsOpen = false
        storeOpen = false
        packagesOpen = false
        linuxOpen = false
        licensesOpen = false
        hiddenAppsOpen = false
        permissionsOpen = false
        settingsPage = null
        settingsOpen = false
        homeMenuOpen = false
        pagesOpen = false
        shared = null
        sharing = null
    }

    /** Key of the home tile in edit mode (handles and action bar shown), if any. */
    var editing by mutableStateOf<String?>(null)

    /** Whether anything in the launcher's window has keys' focus: a tile, the bar, an app in the app list. */
    var keysFocused = false

    /** Home, as keys enter it: requesting focus here gives it to its first tile or app. */
    val homeEntry = FocusRequester()

    /** Gives home's first tile or app keys' focus while home shows, for an arrow with nothing focused to start from. Whether one took it. */
    fun focusHome() = drawer.value == 0f && homeEntry.requestFocus()

    /** How far the home pages are scrolled, 0 (first) to 1 (last); the background slides along. */
    var wallpaperOffset by mutableFloatStateOf(0.5f)

    /**
     * The bar's height in px with its gaps above and below, as last laid out over home (0 until then). A large
     * system font makes it taller than [PromptBarHeight]; home ends its grid above what it really takes.
     */
    var barHeight by mutableIntStateOf(0)

    /** The glance card's height above the bar, with its gap, in pixels; 0 while it isn't shown. */
    var cardHeight by mutableIntStateOf(0)

    /**
     * How far a sheet coming out from behind the bar's card has come to join it, 0 to 1 (TileSheet): it starts as a card
     * stacked behind and ends as one card with it, the bar's top corners squaring to meet it.
     */
    var sheetJoin by mutableFloatStateOf(0f)

    /** The app list's card's height, in pixels, for the bar's corners to meet it as it comes out; 0 until laid out. */
    var panelHeight by mutableIntStateOf(0)

    /** The bar's card's top edge on the screen, in pixels, for sheets to stand on (TileSheet); 0 until laid out. */
    var barTop by mutableIntStateOf(0)

    /** Home page currently showing (1-based); the drawer pins apps there. */
    var currentPage by mutableStateOf(1)

    /** The drawer's tab; it stays picked the next time the drawer opens. */
    var tab by mutableStateOf(DrawerTab.Personal)

    private var typed by mutableStateOf("")

    /** What's in the bar: an app to find, or a prompt for the agent. */
    var query: String
        get() = typed
        set(value) {
            if (value != typed) picked = null
            typed = value
        }

    /** The result chosen with Tab or the arrow keys (-1 = ask the agent); null follows the ranking. Reset by typing. */
    var picked by mutableStateOf<Int?>(null)

    /** An app that searches itself (its package), tapped before typing: Enter searches in it. Until the bar closes. */
    var appSearch by mutableStateOf<String?>(null)

    /** Asks the prompt bar to start typing (Super+A) or to send (the ask row); consumed by the bar. */
    var promptRequest by mutableStateOf<PromptRequest?>(null)

    /** The chat shown full screen now; set when it's opened, cleared on Back (the session in Runtime.chat lives on). */
    var chatOpen by mutableStateOf<dev.omalauncher.ui.AgentSession?>(null)

    /** Home page to scroll to (e.g. from Super+number); consumed by the pager. */
    var requestedPage by mutableStateOf<Int?>(null)

    /** A composition scope: animations need its frame clock. Null until the UI is composed. */
    private var composeScope: CoroutineScope? = null
    private val scope get() = composeScope ?: CoroutineScope(Dispatchers.Main)

    @Composable
    fun bindScope() {
        val s = rememberCoroutineScope()
        SideEffect { composeScope = s }
    }

    /** The screen's height in px, so a fling's speed carries into the panel's spring; set by the launcher's layout. */
    var heightPx = 1f

    /**
     * Animates when composed; before that (e.g. Home pressed during startup) just jumps. [velocity], in panels per
     * second, carries a fling on, so the panel doesn't stop and start again as the finger lets go.
     */
    private fun animate(
        target: Float,
        spec: androidx.compose.animation.core.SpringSpec<Float>,
        velocity: Float = 0f,
    ) = composeScope?.launch { drawer.animateTo(target, spec, initialVelocity = velocity) }
        ?: scope.launch { drawer.snapTo(target) }

    /** Opens with the slightest settle; closes without one, a little quicker. */
    fun open(velocity: Float = 0f) = animate(1f, BarRise.open(), velocity)

    /** Home settling back into place on the way back from an app: 0 just back, 1 settled. */
    val arrival = Animatable(1f)

    /** Back on home from an app (or the screen turned on): home grows back into place, as stock launchers' closing animation ends. */
    fun arrived() = composeScope?.launch(start = CoroutineStart.UNDISPATCHED) {
        // At once, before the first frame back, so home never shows settled and then jumps.
        arrival.snapTo(0f)
        arrival.animateTo(1f, Motion.enter())
    }

    fun close(velocity: Float = 0f) = animate(0f, BarRise.close(), velocity)

    /**
     * Closes without animating. Used when leaving the launcher: animations pause
     * while it's in the background and could leave an invisible drawer catching touches.
     */
    fun closeNow() = scope.launch { drawer.snapTo(0f) }

    fun toggle() = if (drawer.targetValue > 0.5f) close() else open()

    /** Does what the user set for a gesture on empty home space. */
    fun perform(
        gesture: Gesture,
        context: Context,
    ) {
        when (gesture) {
            Gesture.None -> {}
            Gesture.Notifications -> GestureService.notifications(context)
            Gesture.Lock -> GestureService.lock(context)
            Gesture.Search -> promptRequest = PromptRequest.Type
            Gesture.Apps -> open()
            Gesture.Settings -> settingsOpen = true
            Gesture.Menu -> homeMenuOpen = true
        }
    }

    /** A drag on home let go: a fling down is the swipe-down gesture, anything else opens or closes the apps. */
    fun release(
        velocity: Float,
        context: Context,
    ) {
        if (velocity > 1500f && drawer.value < 0.05f) {
            // A sliver of the list pulled up before the fling goes back, or its clear shade would stay over home, taking taps.
            close()
            perform(LauncherStyle.swipeDown, context)
        } else {
            settle(velocity)
        }
    }

    /** Direction of the most recent drag step; a fallback when no fling velocity is reported. */
    private var lastDragUp = false

    // Undispatched: the panel moves in the same frame as the finger, not one behind it.
    fun dragBy(fraction: Float) = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        if (fraction != 0f) lastDragUp = fraction > 0
        drawer.snapTo((drawer.value + fraction).coerceIn(0f, 1f)) }

    /**
     * Settles after a drag; [velocity] is in px/s, negative = upwards. A fling goes its way; a slow let-go goes the way
     * the finger last moved, unless it barely left where it started, so pausing mid-swipe never turns it back.
     */
    fun settle(velocity: Float) {
        // Upwards opens: as a share of the panel per second.
        val speed = -velocity / heightPx
        when {
            velocity < -800f -> open(speed)
            velocity > 800f -> close(speed)
            lastDragUp -> if (drawer.value > 0.1f) open(speed) else close(speed)
            else -> if (drawer.value < 0.9f) close(speed) else open(speed)
        }
    }
}
