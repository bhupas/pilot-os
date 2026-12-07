package dev.omalauncher.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.wayland.Keys
import dev.omalauncher.wayland.Surface
import dev.omalauncher.wayland.SurfaceHit
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.WindowManagerHooks
import dev.omalauncher.wayland.XdgToplevel
import kotlin.math.abs

/**
 * Window state for Linux toplevels. Every toplevel is shown as its own Android
 * task (LinuxWindowActivity), which draws it with a [dev.omalauncher.wayland.WindowRenderer];
 * the home screen holds widgets, not windows, except the terminals widgets
 * embed, which [claim] takes instead (see [TerminalTiles]). Lives on the main thread;
 * protocol callbacks are posted over.
 */
class WindowManager : WindowManagerHooks {
    lateinit var server: WaylandServer
    private val main = Handler(Looper.getMainLooper())

    var focused by mutableStateOf<XdgToplevel?>(null)
        private set

    /** Toplevels that have (or are getting) their own Android task. */
    val appWindows = mutableStateListOf<XdgToplevel>()

    /** Each window's size in pixels, as its activity lays it out. */
    private val sizes = HashMap<XdgToplevel, Pair<Int, Int>>()

    /** Windows that keep their screen's scale however narrow it is: terminals, set by the runtime. */
    var keepsScale: (XdgToplevel) -> Boolean = { false }

    /** The scale of each window's screen, as its activity reports it; the window may draw lower, see [fitScale]. */
    private val screenScales = HashMap<XdgToplevel, Int>()

    /** Starts the activity for an app window; set by the runtime. */
    var openAppWindow: (handle: String) -> Unit = {}

    /** Takes a new toplevel for a home-screen tile instead of its own task; see [TerminalTiles]. */
    var claim: (XdgToplevel) -> Boolean = { false }

    /** A claimed toplevel went away. */
    var release: (XdgToplevel) -> Unit = {}

    /** A toplevel showed up, before it's claimed or opened. */
    var created: (XdgToplevel) -> Unit = {}

    /** A window got the keyboard (again); set by the runtime, which catches terminals up on the text size. */
    var focusGained: (XdgToplevel) -> Unit = {}

    /** Brings a window's task to the front; set by the runtime (see [activate]). */
    var bringToFront: (XdgToplevel) -> Unit = {}

    /** Shows or hides a window's soft keyboard; set by its activity while it's open (see [keyboardWanted]). */
    val keyboards = HashMap<XdgToplevel, (Boolean) -> Unit>()

    /** Where each app window is on screen, as its activity reads it; set while the activity exists. */
    val screenBounds = HashMap<XdgToplevel, () -> android.graphics.Rect>()

    /**
     * Where a dialog (a toplevel with a parent: Open File, Preferences, Save changes?) opens: centered over its
     * parent at the size it asked for at least, as a desktop opens it, rather than a full window of its own.
     * Null when the parent's place isn't known (no DeX or freeform windows): Android places it then.
     */
    fun dialogBounds(window: XdgToplevel): android.graphics.Rect? {
        val parent = window.parent ?: return null
        val over = screenBounds[parent]?.invoke() ?: return null
        val (minW, minH) = window.minSize
        val s = scaleOf(parent)
        val w = (maxOf(minW, DIALOG_WIDTH) * s).coerceAtMost(over.width())
        val h = (maxOf(minH, DIALOG_HEIGHT) * s).coerceAtMost(over.height())
        val left = over.centerX() - w / 2
        val top = over.centerY() - h / 2
        return android.graphics.Rect(left, top, left + w, top + h)
    }

    /** Toplevels shown inside tiles. */
    private val embedded = HashSet<XdgToplevel>()

    /**
     * Handles tie Recents cards to windows. Cards outlive this process, so handles
     * carry a per-process session prefix: a stale card must never resolve to a
     * different window that happens to reuse its number after a restart.
     */
    private val handles = HashMap<String, XdgToplevel>()
    private val session = System.currentTimeMillis().toString(36)
    private var nextHandle = 1

    private companion object {
        /** A dialog's size when it asks for less, logical pixels: room for a file chooser. */
        const val DIALOG_WIDTH = 720
        const val DIALOG_HEIGHT = 520
    }

    fun windowByHandle(handle: String?) = handle?.let(handles::get)

    fun handleOf(window: XdgToplevel) = handles.entries.firstOrNull { it.value === window }?.key

    /** Pixels per logical pixel (the wl_output scale). */
    val scale get() = server.output.scale

    override fun toplevelCreated(toplevel: XdgToplevel) {
        main.post {
            created(toplevel)
            if (claim(toplevel)) {
                embedded += toplevel
                return@post
            }
            appWindows += toplevel
            val handle = "$session-${nextHandle++}"
            handles[handle] = toplevel
            openAppWindow(handle)
        }
    }

    override fun toplevelDestroyed(toplevel: XdgToplevel) {
        main.post {
            if (embedded.remove(toplevel)) release(toplevel)
            appWindows -= toplevel
            handles.values.remove(toplevel)
            sizes -= toplevel
            screenScales -= toplevel
            if (focused === toplevel) focus(null)
        }
    }

    override fun keyboardWanted(
        toplevel: XdgToplevel,
        show: Boolean,
    ) {
        main.post { keyboards[toplevel]?.invoke(show) }
    }

    override fun activate(toplevel: XdgToplevel) {
        main.post { bringToFront(toplevel) }
    }

    /** Sizes an app window to its activity; called when that activity's view gets its size. */
    fun applyAppLayout(
        window: XdgToplevel,
        width: Int,
        height: Int,
    ) {
        sizes[window] = width to height
        synchronized(server) {
            applyScale(window)
            configure(window)
        }
    }

    fun close(window: XdgToplevel) = synchronized(server) { window.close() }

    /** Sends [window] its configure again if its state changed, like going full screen at the same size. */
    fun reconfigure(window: XdgToplevel) = synchronized(server) { configure(window) }

    /** [window]'s activity lost focus (another window was clicked): its menus close, as on a desktop. */
    fun focusLost(window: XdgToplevel) {
        if (window.renderer?.hasPopups == true) dismissPopups(window)
    }

    /** Sizes every window again, at a new [scale]: moving into or out of DeX changes it under open windows. */
    fun reconfigureAll() = synchronized(server) { sizes.keys.toList().forEach(::configure) }

    fun focus(toplevel: XdgToplevel?) {
        val previous = focused
        focused = toplevel
        synchronized(server) {
            server.input.setKeyboardFocus(toplevel?.surface)
            // Refresh the "activated" state on both windows.
            listOfNotNull(previous, toplevel).distinct().forEach { configure(it) }
        }
        toplevel?.let(focusGained)
    }

    /**
     * Zooms the focused [window] [steps] times with Ctrl and the keypad's + or -: zoom in VS Code, Firefox and
     * Chromium, font-increase and font-decrease in foot. The keypad's keys are the same in every layout, where = and
     * - move (Danish has + and ´ there). Only the focused window gets keys.
     */
    fun zoom(
        window: XdgToplevel,
        steps: Int,
    ) {
        if (window !== focused || steps == 0) return
        val code = if (steps > 0) Keys.KEY_KPPLUS else Keys.KEY_KPMINUS
        server.postInput {
            key(Keys.KEY_LEFTCTRL, true)
            repeat(abs(steps)) {
                key(code, true)
                key(code, false)
            }
            key(Keys.KEY_LEFTCTRL, false)
        }
    }

    private fun configure(window: XdgToplevel) {
        val (w, h) = sizes[window] ?: return
        val s = scaleOf(window)
        window.configure(w / s, h / s, window === focused)
    }

    /** Pixels per logical pixel in [window]: its screen's scale, which can differ from the phone's in DeX. */
    fun scaleOf(window: XdgToplevel) = window.scale.takeIf { it > 0 } ?: scale

    /**
     * [window] is on a screen of [scale] (opened there, or dragged to another display): the app draws at it from its
     * next frame, and gets the logical size that keeps its pixels.
     */
    fun setScale(
        window: XdgToplevel,
        scale: Int,
    ) = synchronized(server) {
        screenScales[window] = scale
        applyScale(window)
    }

    /** Draws [window] at its screen's scale, or lower if its app doesn't fit there; call with the server locked. */
    private fun applyScale(window: XdgToplevel) {
        val screen = screenScales[window] ?: return
        // Desktop apps lay out for a desktop's width and cut off on a phone's 360 (Firefox's toolbar and menus), often
        // without saying how wide they need: they get at least APP_MIN_WIDTH. Terminals keep the screen's scale.
        val minW = if (keepsScale(window)) window.minSize.first else maxOf(window.minSize.first, APP_MIN_WIDTH)
        val minH = window.minSize.second
        val scale = sizes[window]?.let { (w, h) -> fitScale(screen, w, h, minW, minH) } ?: screen
        if (window.scale == scale) return
        window.scale = scale
        window.surface.preferScale(scale)
        configure(window)
        window.renderer?.requestFrame()
    }

    fun pointerMove(hit: SurfaceHit?) = server.postInput { pointerMotion(hit?.surface, hit?.x ?: 0f, hit?.y ?: 0f) }

    fun pointerButton(
        button: Int,
        pressed: Boolean,
    ) = server.postInput { pointerButton(button, pressed) }

    fun click(
        hit: SurfaceHit,
        button: Int,
    ) = server.postInput {
        pointerMotion(hit.surface, hit.x, hit.y)
        pointerButton(button, true)
        pointerButton(button, false)
    }

    fun scroll(
        dx: Float,
        dy: Float,
        source: Int,
        steps: Int = 0,
        stepsX: Int = 0,
    ) = server.postInput { pointerAxis(dx, dy, source, steps, stepsX) }

    fun wantsTouch(surface: Surface) = synchronized(server) { server.input.wantsTouch(surface) }

    fun touchDown(
        hit: SurfaceHit,
        id: Int,
    ) = server.postInput { touchDown(hit.surface, id, hit.x, hit.y) }

    fun touchMotion(
        id: Int,
        x: Float,
        y: Float,
    ) = server.postInput { touchMotion(id, x, y) }

    fun touchUp(id: Int) = server.postInput { touchUp(id) }

    fun scrollStop() = server.postInput { pointerAxisStop() }

    /** Closes [window]'s popups, newest first. */
    private fun dismissPopups(window: XdgToplevel) =
        synchronized(server) {
            server.popups.filter { server.toplevelOf(it.surface) === window }.asReversed().forEach { it.dismiss() }
        }

    /** Focus handling for a press at [hit] in [window]; returns false if the press only dismissed popups. */
    fun onPress(
        window: XdgToplevel,
        hit: SurfaceHit?,
    ): Boolean {
        if (window.renderer?.hasPopups == true && hit?.inPopup != true) {
            dismissPopups(window)
            return false
        }
        if (window !== focused) focus(window)
        return hit != null
    }
}

/** The narrowest a desktop app is laid out, in logical pixels: a phone in portrait gets 540 at scale 2 rather than 360. */
internal const val APP_MIN_WIDTH = 480

/**
 * The scale a window of [width] x [height] pixels draws at on a screen of [screen]: lower when its app can't lay
 * itself out smaller than [minWidth] x [minHeight] logical pixels there, so none of it is cut off. VS Code is at least
 * 400 wide and a phone at scale 3 is 360: at 2 it gets 540, smaller but whole and still sharp. One step down at most:
 * at 1 a phone's apps are too small to touch, and an app that still doesn't fit (GNOME Calculator is 616 tall, more
 * than a phone in landscape or above its keyboard) is drawn a little smaller instead
 * ([dev.omalauncher.wayland.shrinkToFit]).
 */
internal fun fitScale(
    screen: Int,
    width: Int,
    height: Int,
    minWidth: Int,
    minHeight: Int,
): Int {
    val lowest = maxOf(1, screen - 1)
    return (screen downTo lowest).firstOrNull { width / it >= minWidth && height / it >= minHeight } ?: lowest
}
