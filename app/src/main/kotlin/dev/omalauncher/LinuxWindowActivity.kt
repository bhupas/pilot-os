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
import android.view.InputDevice
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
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
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.ui.ExtraKeys
import dev.omalauncher.ui.KeyboardSink
import dev.omalauncher.ui.extraKeysWanted
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.linuxWindowInput
import dev.omalauncher.ui.applySystemBars
import dev.omalauncher.wayland.WindowRenderer
import dev.omalauncher.wayland.XdgToplevel
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first

/**
 * Shows a single Linux window as its own Android task, so it gets its own
 * Recents card and behaves like a separate app.
 */
class LinuxWindowActivity : ComponentActivity() {
    private companion object {
        /** After focus, before Android lets this window read the clipboard. */
        const val CLIPBOARD_SETTLE_MS = 250L
    }

    private val runtime get() = (application as App).runtime
    private var window: XdgToplevel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, the process has a plain Application and no runtime, and Android
        // can still start this screen in it: close until the process restarts as itself.
        if (application !is App) {
            finish()
            return
        }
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
            AppWindow(runtime, window)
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
        val w = window ?: return
        runtime.wm.screenBounds.remove(w)
        if (isFinishing && w in runtime.wm.appWindows) runtime.wm.close(w)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // DeX turns a right-click nobody took into Back; the click already reached Linux as a button.
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.isFromSource(InputDevice.SOURCE_MOUSE)) return true
        // Keys Android gives this window go to its Linux window, whichever had them last.
        focusThis()
        if (runtime.keyboard.handle(event)) return true
        return super.dispatchKeyEvent(event)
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

@Composable
private fun AppWindow(
    runtime: Runtime,
    window: XdgToplevel,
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
            .imePadding(),
    ) {
        AndroidView(
            factory = { KeyboardSink(it, runtime.keyboard).also { v -> sink = v } },
            modifier = Modifier.size(1.dp),
        )
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { context -> WindowSurfaceView(context, runtime, window) },
                    update = {
                        it.background = background
                        // A video playing; Android lets the screen sleep again once this window is hidden.
                        it.keepScreenOn = window.idleInhibitors > 0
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
                // A hardware keyboard (DeX, a keyboard cover) needs no button over the window's corner.
                val config = LocalConfiguration.current
                val hardKeyboard = config.keyboard != Configuration.KEYBOARD_NOKEYS && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
                if (!hardKeyboard) Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .size(48.dp)
                        .background(Palette.overlay, CircleShape)
                        .clickable { sink?.toggle() },
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.foundation.Image(dev.omalauncher.ui.Icons.Keyboard, "show or hide the keyboard", Modifier.size(22.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Palette.foreground))
                }
            }
            // Below the window rather than over it, so the window shrinks and nothing hides behind the keys.
            if (extraKeysWanted()) ExtraKeys(runtime.keyboard)
        }
    }
}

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

    init {
        holder.addCallback(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        window.renderer = renderer
    }

    override fun onDetachedFromWindow() {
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
