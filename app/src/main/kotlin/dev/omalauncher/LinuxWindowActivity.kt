package dev.omalauncher

import android.app.ActivityManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.ExtraKeys
import dev.omalauncher.ui.KeyboardSink
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.extraKeysWanted
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.linuxWindowInput
import dev.omalauncher.ui.applySystemBars
import dev.omalauncher.ui.capturedMouse
import dev.omalauncher.ui.rememberHaptics
import dev.omalauncher.ui.terminal.NativeTerminalView
import dev.omalauncher.ui.terminal.TerminalColors
import dev.omalauncher.ui.terminal.TerminalWindows
import dev.omalauncher.wayland.LockedPointer
import dev.omalauncher.wayland.WindowRenderer
import dev.omalauncher.wayland.XdgToplevel
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/**
 * Shows a single Linux window as its own Android task, so it gets its own
 * Recents card and behaves like a separate app; or a built-in terminal's
 * window ([TerminalWindows]), the same way.
 */
class LinuxWindowActivity : ComponentActivity() {
    private companion object {
        /** After focus, before Android lets this window read the clipboard. */
        const val CLIPBOARD_SETTLE_MS = 250L
    }

    private val runtime get() = (application as App).runtime
    private var window: XdgToplevel? = null
    private var surfaceView: WindowSurfaceView? = null

    /** The built-in terminal's window this shows instead of a Linux one, and its view once made. */
    private var terminal: TerminalWindows.Window? = null
    private var terminalView: NativeTerminalView? = null

    /** Whether the terminal's font has loaded: its program starts once the grid is measured in it. */
    private var facesLoaded = false
    private val closeWhenEnded = { finishAndRemoveTask() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, the process has a plain Application and no runtime, and Android
        // can still start this screen in it: close until the process restarts as itself.
        if (application !is App) {
            finish()
            return
        }
        if (intent.data?.host == TerminalWindows.HOST) return createTerminal()
        val window = runtime.wm.windowByHandle(intent.data?.lastPathSegment)
        if (window == null) {
            // The window is gone, e.g. the process restarted since Recents was built.
            finishAndRemoveTask()
            return
        }
        this.window = window
        // Where this window is on screen, for its dialogs to open over it (DeX, freeform windows).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runtime.wm.screenBounds[window] = { windowManager.currentWindowMetrics.bounds }
        applySystemBars(this, Palette.isLight)
        // Before the first frame: DeX's taskbar takes the window's icon and name as it opens, else it shows Pilot OS's.
        val firstLabel = runtime.displayName(window.appId, window.title)
        describeTask(firstLabel, runtime.iconNamed(runtime.agentOf(window.appId, firstLabel)?.name ?: firstLabel)?.asAndroidBitmap())
        setContent {
            LaunchedEffect(Palette.isLight) { applySystemBars(this@LinuxWindowActivity, Palette.isLight) }
            AppWindow(runtime, window) { surfaceView = it }
            BackHandler { moveTaskToBack(true) }
            LaunchedEffect(window.fullscreen) {
                showFullscreen(window.fullscreen)
                // Its state changes even where the size doesn't (a DeX window keeps its frame).
                runtime.wm.reconfigure(window)
            }
            LaunchedEffect(window) { snapshotFlow { window.minimizeRequests }.drop(1).collect { moveTaskToBack(true) } }
            // This window's screen's scale: in DeX the monitor's, while the phone's own windows keep theirs.
            val config = LocalConfiguration.current
            val density = LocalDensity.current.density
            LaunchedEffect(window, config, density) { runtime.wm.setScale(window, linuxScale(density, isDesktopMode(config))) }
            LaunchedEffect(window) {
                snapshotFlow { window in runtime.wm.appWindows }.first { !it }
                finishAndRemoveTask()
            }
            // Terminals retitle constantly; only a new label changes the Recents card.
            val label = runtime.displayName(window.appId, window.title)
            val appIcon = runtime.iconNamed(runtime.agentOf(window.appId, label)?.name ?: label)
            LaunchedEffect(label, appIcon, Palette.accent) { describeTask(label, appIcon?.asAndroidBitmap()) }
        }
    }

    private fun createTerminal() {
        val terminal = runtime.terminalWindows[intent.data?.lastPathSegment]
        if (terminal == null) {
            // The process restarted since Recents was built: its program is gone.
            finishAndRemoveTask()
            return
        }
        this.terminal = terminal
        terminal.onEnd = closeWhenEnded
        applySystemBars(this, Palette.isLight)
        val font = runtime.terminalFont
        describeTask(terminal.name, runtime.iconNamed(terminal.agent?.name ?: terminal.name)?.asAndroidBitmap())
        setContent {
            LaunchedEffect(Palette.isLight) { applySystemBars(this@LinuxWindowActivity, Palette.isLight) }
            TerminalWindow(terminal)
            BackHandler { moveTaskToBack(true) }
            // The theme, text size and font follow the Style menu live, as foot's colors do.
            val theme = runtime.themes.current
            LaunchedEffect(theme) { terminalView?.colors = TerminalColors.from(theme?.colors.orEmpty()) }
            LaunchedEffect(font.size) {
                terminalView?.let {
                    it.emPx = font.emPx(terminal.ownSize ?: font.size)
                    it.padPx = font.padPx
                }
            }
            LaunchedEffect(font.family) {
                val faces = runtime.terminalWindows.faces(font.family)
                terminalView?.let {
                    it.faces = faces
                    facesLoaded = true
                    startTerminal(it)
                }
            }
            val appIcon = runtime.iconNamed(terminal.agent?.name ?: terminal.name)
            LaunchedEffect(appIcon, Palette.accent) { describeTask(terminal.name, appIcon?.asAndroidBitmap()) }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun TerminalWindow(terminal: TerminalWindows.Window) {
        var sink by remember { mutableStateOf<KeyboardSink?>(null) }
        // The keyboard's final height, not each frame of its slide: the program is told its size once.
        val density = LocalDensity.current
        val keyboard = (WindowInsets.imeAnimationTarget.getBottom(density) - WindowInsets.navigationBars.getBottom(density)).coerceAtLeast(0)
        Box(Modifier.fillMaxSize().background(Palette.background).systemBarsPadding()) {
            AndroidView(factory = { KeyboardSink(it, runtime.keyboard).also { v -> sink = v } }, modifier = Modifier.size(1.dp))
            Column(Modifier.fillMaxSize().padding(bottom = with(density) { keyboard.toDp() })) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        factory = { context ->
                            NativeTerminalView(context).also { v ->
                                terminalView = v
                                val font = runtime.terminalFont
                                v.emPx = font.emPx(terminal.ownSize ?: font.size)
                                v.padPx = font.padPx
                                v.colors = TerminalColors.from(runtime.themes.current?.colors.orEmpty())
                                v.onTap = { sink?.takeUnless { it.showing }?.show() }
                                v.onGrid = { _, _, _, _ -> startTerminal(v) }
                                v.onNotify = { title, body -> runtime.linuxNotifications.post(terminal.name, title, body) }
                                terminal.session?.let { v.session = it }
                                if (hasWindowFocus()) takeKeyboard()
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    KeyboardButton { sink?.toggle() }
                }
                if (keyboard > 0) ExtraKeys(runtime.keyboard)
            }
        }
    }

    /** Starts its program once the font has loaded and the grid is measured: Claude Code doesn't redraw its first frame whole after a resize. */
    private fun startTerminal(v: NativeTerminalView) {
        val terminal = terminal ?: return
        if (terminal.session != null || !facesLoaded || v.columns == 0) return
        v.session =
            runCatching { runtime.terminalWindows.start(terminal, v.columns, v.rows, v.cellWidth, v.cellHeight) }.getOrElse {
                Log.w("terminal", "can't start the terminal", it)
                runtime.terminalWindows.close(terminal)
                finishAndRemoveTask()
                return
            }
    }

    private fun takeKeyboard() {
        val v = terminalView ?: return
        runtime.keyboard.target = v
        v.keyboardFocus = true
    }

    /** The task's name and icon in Recents and DeX's taskbar, and the caption's title: the Linux app's, not Pilot OS's. */
    private fun describeTask(
        label: String,
        appIcon: Bitmap?,
    ) {
        val icon = appIcon ?: taskIcon(label, Palette.background.toArgb(), Palette.accent.toArgb())
        val description =
            if (Build.VERSION.SDK_INT >= 37) {
                ActivityManager.TaskDescription
                    .Builder()
                    .setLabel(label)
                    .setIcon(Icon.createWithBitmap(icon))
                    .setPrimaryColor(Palette.background.toArgb())
                    .build()
            } else {
                // Builder.setIcon(Icon) is API 37+; the bitmap constructor still works before that.
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(label, icon, Palette.background.toArgb())
            }
        setTaskDescription(description)
        // DeX's caption bar and taskbar show the activity's title, not the task's label.
        title = label
    }

    override fun onStart() {
        super.onStart()
        runtime.screenStarted()
    }

    override fun onResume() {
        super.onResume()
        window?.let(runtime.wm::focus)
        if (terminal != null) takeKeyboard()
    }

    /**
     * In DeX several windows are resumed at once; the one Android gives the keys to is the top resumed one.
     * Clicking its caption, the taskbar or Alt+Tab focuses it without a resume or a press inside it.
     */
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (isTopResumedActivity) focusThis()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        terminalView?.let { v ->
            if (hasFocus) {
                takeKeyboard()
            } else {
                if (runtime.keyboard.target === v) runtime.keyboard.target = null
                v.keyboardFocus = false
            }
        }
        if (hasFocus) focusThis() else window?.let(runtime.wm::focusLost)
    }

    /** The app's full screen (F11, a video's button): the system bars go, a swipe brings them back for a while. */
    private fun showFullscreen(full: Boolean) {
        val bars = WindowCompat.getInsetsController(getWindow(), getWindow().decorView)
        if (full) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun focusThis() {
        val w = window ?: return
        // Keys go to this window now, not to a built-in terminal that had them.
        runtime.keyboard.target = null
        if (runtime.wm.focused !== w && w in runtime.wm.appWindows) runtime.wm.focus(w)
        // Android only shows the clipboard to the focused window: offer it again now that it's ours, with what it
        // holds (an image, files), not just text.
        getWindow().decorView.postDelayed({ runtime.server.clipboardChanged() }, CLIPBOARD_SETTLE_MS)
    }

    override fun onStop() {
        super.onStop()
        runtime.screenStopped()
    }

    /** Swiping the card away in Recents closes the Linux window, like closing an app. */
    override fun onDestroy() {
        super.onDestroy()
        terminal?.let { t ->
            if (runtime.keyboard.target === terminalView) runtime.keyboard.target = null
            if (t.onEnd === closeWhenEnded) t.onEnd = null
            // Hangs its program up, as closing foot's window does; Android remaking the activity keeps it.
            if (isFinishing) runtime.terminalWindows.close(t)
        }
        val w = window ?: return
        runtime.wm.screenBounds.remove(w)
        if (isFinishing && w in runtime.wm.appWindows) runtime.wm.close(w)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // DeX turns a right-click nobody took into Back; the click already reached Linux as a button.
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.isFromSource(InputDevice.SOURCE_MOUSE)) return true
        // Esc lets go of the mouse a game took (Android has no key of its own for it); the game still gets the key.
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE) surfaceView?.run { if (hasPointerCapture()) releasePointerCapture() }
        if (terminal != null) {
            // Super+W closes it, as it does a Linux window (Runtime's shortcuts close the focused one).
            if (event.keyCode == KeyEvent.KEYCODE_W && event.isMetaPressed && event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) finishAndRemoveTask()
                return true
            }
            if (runtime.keyboard.target === terminalView && runtime.keyboard.handle(event)) return true
            return super.dispatchKeyEvent(event)
        }
        // Keys Android gives this window go to its Linux window, whichever had them last.
        focusThis()
        if (runtime.keyboard.handle(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // A click takes the mouse again for a lock Esc let go of, as a browser's pointer lock does.
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.isFromSource(InputDevice.SOURCE_MOUSE)) surfaceView?.capture()
        return super.dispatchTouchEvent(event)
    }
}

/**
 * Recents shows the manifest label ("Linux", or an alias's), but it does use the
 * task icon: the app's drawer icon, else its initials in the theme colors.
 */
private fun taskIcon(
    name: String,
    background: Int,
    accent: Int,
): Bitmap {
    val size = 192
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.drawColor(background)
    val words = name.split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }
    val initials =
        when {
            words.size >= 2 -> "${words[0][0]}${words[1][0]}".uppercase()
            words.isNotEmpty() -> words[0].take(2).replaceFirstChar(Char::uppercase)
            else -> "◆"
        }
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = size * 0.42f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    val y = size / 2f - (paint.descent() + paint.ascent()) / 2
    canvas.drawText(initials, size / 2f, y, paint)
    return bmp
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppWindow(
    runtime: Runtime,
    window: XdgToplevel,
    onSurfaceView: (WindowSurfaceView) -> Unit,
) {
    var sink by remember { mutableStateOf<KeyboardSink?>(null) }
    // A tapped text field opens the keyboard, and closes it when it loses focus.
    DisposableEffect(window, sink) {
        val s = sink
        if (s != null) runtime.wm.keyboards[window] = { show -> if (show) s.show() else s.hide() }
        onDispose { runtime.wm.keyboards.remove(window) }
    }
    val background = Palette.surface.toArgb()
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.background)
            .systemBarsPadding()
            // Sized once for where the keyboard will be, not frame by frame as it slides: each size is the Linux
            // window resized and redrawn, which flickered the whole window.
            .windowInsetsPadding(WindowInsets.imeAnimationTarget),
    ) {
        AndroidView(
            factory = { KeyboardSink(it, runtime.keyboard).also { v -> sink = v } },
            modifier = Modifier.size(1.dp),
        )
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { context -> WindowSurfaceView(context, runtime, window).also(onSurfaceView) },
                    update = {
                        it.background = background
                        // A video playing; Android lets the screen sleep again once this window is hidden.
                        it.keepScreenOn = window.idleInhibitors > 0
                        it.lock = window.pointerLock
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                // Over the SurfaceView, which Compose's pointer input doesn't reach.
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon(window.cursor))
                        .linuxWindowInput(runtime.wm, window),
                )
                KeyboardButton { sink?.toggle() }
            }
            // Below the window rather than over it, so the window shrinks and nothing hides behind the keys.
            if (extraKeysWanted()) ExtraKeys(runtime.keyboard)
        }
    }
}

/**
 * The soft keyboard's button over a window; a hardware keyboard (DeX, a keyboard cover) needs none. It drags anywhere
 * over the window, off an app's own button below it (GNOME Calculator's "="), and stays there in every window: kept
 * as a fraction of the room it has, so it keeps its corner after rotating and on another screen.
 */
@Composable
private fun KeyboardButton(onClick: () -> Unit) {
    val config = LocalConfiguration.current
    val hardKeyboard = config.keyboard != Configuration.KEYBOARD_NOKEYS && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    // A hardware keyboard (DeX, a keyboard cover) needs no button over the window; Style can hide it too.
    if (hardKeyboard || !LauncherStyle.style[Style.KEYBOARD_BUTTON]) return
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    // 0 to 1 across the room the button has; it starts in the bottom-right corner.
    var place by remember { mutableStateOf(Offset(prefs.getFloat(KEYBOARD_BUTTON_X, 1f), prefs.getFloat(KEYBOARD_BUTTON_Y, 1f))) }
    val haptics = rememberHaptics()
    BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
        val room = with(LocalDensity.current) { Offset((maxWidth - 48.dp).toPx().coerceAtLeast(1f), (maxHeight - 48.dp).toPx().coerceAtLeast(1f)) }
        Box(
            Modifier
                .offset { IntOffset((place.x * room.x).roundToInt(), (place.y * room.y).roundToInt()) }
                .size(48.dp)
                .background(Palette.overlay, CircleShape)
                .pointerInput(room) {
                    detectDragGestures(
                        onDragStart = { haptics.lift() },
                        onDragEnd = {
                            haptics.drop()
                            prefs.edit().putFloat(KEYBOARD_BUTTON_X, place.x).putFloat(KEYBOARD_BUTTON_Y, place.y).apply()
                        },
                    ) { change, drag ->
                        change.consume()
                        place = Offset((place.x + drag.x / room.x).coerceIn(0f, 1f), (place.y + drag.y / room.y).coerceIn(0f, 1f))
                    }
                }.clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Image(dev.omalauncher.ui.Icons.Keyboard, "show or hide the keyboard", Modifier.size(22.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Palette.foreground))
        }
    }
}

/** Where the keyboard button was dragged to (see [KeyboardButton]). */
private const val KEYBOARD_BUTTON_X = "keyboard_button_x"
private const val KEYBOARD_BUTTON_Y = "keyboard_button_y"

/**
 * The window's pixels: a [WindowRenderer] draws the Linux surfaces straight
 * into this view's surface, without Compose or bitmaps in between. Its size
 * is the window's size.
 */
private class WindowSurfaceView(
    context: Context,
    private val runtime: Runtime,
    private val window: XdgToplevel,
) : SurfaceView(context),
    SurfaceHolder.Callback {
    private val renderer = WindowRenderer(runtime.server, window)

    var background by renderer::background

    /** A game or 3D app's lock on the pointer ([XdgToplevel.pointerLock]): Android holds the mouse for it while this window has focus. */
    var lock: LockedPointer? = null
        set(value) {
            if (field === value) return
            field = value
            when {
                value == null -> releasePointerCapture()
                hasPointerCapture() -> lockFor(value)
                else -> capture()
            }
        }

    /** The lock the server was told Android holds the mouse for. */
    private var locked: LockedPointer? = null

    /** Mouse buttons down while captured; see [capturedMouse]. */
    private var buttons = 0

    init {
        holder.addCallback(this)
    }

    /** Takes the mouse for [lock], if there is one: when it's made, when this window gets focus, and on a click after Esc. */
    fun capture() {
        if (lock == null || hasPointerCapture() || !hasWindowFocus()) return
        // Android sends the captured mouse to the focused view.
        isFocusable = true
        isFocusableInTouchMode = true
        requestFocus()
        requestPointerCapture()
    }

    private fun lockFor(lock: LockedPointer) {
        locked = lock
        runtime.server.postInput { lockPointer(lock) }
    }

    /** Android no longer holds the mouse: the pointer moves again, here and in other windows. */
    private fun unlock() {
        val lock = locked ?: return
        locked = null
        runtime.server.postInput { unlockPointer(lock) }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) capture()
    }

    override fun onPointerCaptureChange(hasCapture: Boolean) {
        super.onPointerCaptureChange(hasCapture)
        val lock = lock
        when {
            !hasCapture -> unlock()
            lock != null -> {
                buttons = -1
                lockFor(lock)
            }
            else -> releasePointerCapture()
        }
    }

    override fun onCapturedPointerEvent(event: MotionEvent): Boolean {
        buttons = capturedMouse(runtime.wm, event, buttons)
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        window.renderer = renderer
    }

    override fun onDetachedFromWindow() {
        // A window that goes while it holds the mouse may not hear it let go.
        unlock()
        if (window.renderer === renderer) window.renderer = null
        renderer.release()
        super.onDetachedFromWindow()
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(
        holder: SurfaceHolder,
        format: Int,
        width: Int,
        height: Int,
    ) {
        renderer.attach(holder.surface, width, height)
        runtime.wm.applyAppLayout(window, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = renderer.detach()
}
