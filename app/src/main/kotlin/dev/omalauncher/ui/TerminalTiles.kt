package dev.omalauncher.ui

import kotlinx.coroutines.delay
import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.TerminalFont
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.wayland.WindowRenderer
import dev.omalauncher.wayland.XdgToplevel

/**
 * Terminals that live inside home-screen tiles (the widgets' `Terminal` node)
 * instead of their own Android task. Each runs its own foot with a unique
 * app_id, and the window manager hands that toplevel to the tile rather than
 * opening an activity for it.
 *
 * A tile is inert until tapped, so swipes still turn pages and open the
 * drawer; tapping it opens it full screen ([FullScreenTerminal]) with the
 * keyboard, until Back or leaving the page. Main thread only.
 */
class TerminalTiles(
    private val runtime: Runtime,
) {
    private val wm get() = runtime.wm
    private val sessions = mutableStateListOf<EmbeddedTerminal>()
    private var nextId = 1

    /** The home screen's soft-keyboard owner; set while the home screen is up. */
    var keyboard: KeyboardSink? = null

    init {
        wm.claim = { window -> sessions.firstOrNull { it.appId == window.appId }?.attach(window) != null }
        wm.release = { window -> sessions.firstOrNull { it.window === window }?.detach() }
    }

    /** Whether [appId] is a tile's terminal at a size of the widget's own, which foot.ini's doesn't change. */
    fun hasOwnFont(appId: String) = sessions.any { it.appId == appId && it.fontSize != null }

    /** The tile whose terminal is open full screen, with the keyboard, if any. */
    val active: EmbeddedTerminal?
        get() {
            val focused = wm.focused ?: return null
            return sessions.firstOrNull { it.window === focused }
        }

    fun create(
        command: String?,
        fontSize: Double?,
    ): EmbeddedTerminal = EmbeddedTerminal(this, "$APP_ID_PREFIX${nextId++}", command, fontSize).also { sessions += it }

    internal fun forget(term: EmbeddedTerminal) {
        sessions -= term
    }

    /** Opens [term] full screen, with the keyboard. */
    fun activate(term: EmbeddedTerminal) {
        val window = term.window ?: return
        wm.focus(window)
        keyboard?.show()
    }

    fun deactivate() {
        if (active != null) wm.focus(null)
        keyboard?.hide()
    }

    internal fun launch(
        term: EmbeddedTerminal,
        onExit: () -> Unit,
    ) {
        val font = term.fontSize?.let { " -o " + shellQuote("main.font=${runtime.terminalFont.family}:size=${TerminalFont.format(it)}") }.orEmpty()
        val command = term.command?.let { " -e bash -c " + shellQuote(it) }.orEmpty()
        // On the widgets' card color, not the theme's terminal background, so it sits among them as one of them.
        runtime.launch("foot --app-id=${term.appId}$font -o colors-dark.background=${tileBackground()}$command", onExit)
    }

    internal fun close(window: XdgToplevel) = wm.close(window)

    internal val server get() = runtime.server
    internal val windowManager get() = wm

    companion object {
        /** Tiles' foot app_ids, numbered on. */
        const val APP_ID_PREFIX = "omarchy.tile-"

        /** The background tiles' terminals have, as foot writes it: the widgets' card color. */
        fun tileBackground() = "%06x".format(Palette.surface.toArgb() and 0xFFFFFF)
    }
}

/** One tile's terminal. Its foot starts when the tile first shows and runs until the widget goes away. */
class EmbeddedTerminal internal constructor(
    internal val tiles: TerminalTiles,
    val appId: String,
    val command: String?,
    val fontSize: Double?,
) {
    private val main = Handler(Looper.getMainLooper())

    var window by mutableStateOf<XdgToplevel?>(null)
        private set

    /** foot is starting or running. */
    var running by mutableStateOf(false)
        private set

    private var closed = false

    /** It was closed to start again, with the theme's new colors. */
    private var restarting = false

    fun start() {
        if (running || closed) return
        running = true
        tiles.launch(this) {
            main.post {
                running = false
                window = null
                if (restarting) {
                    restarting = false
                    start()
                }
            }
        }
    }

    /** Starts foot again, as it reads the theme's colors only as it starts: the theme changed. */
    fun restart() {
        if (closed) return
        val w = window ?: return start()
        restarting = true
        tiles.close(w)
    }

    /** Ends the terminal (the widget was removed or changed); foot closes its shell. */
    fun close() {
        closed = true
        tiles.forget(this)
        window?.let(tiles::close)
    }

    internal fun attach(w: XdgToplevel) {
        // Closed while foot was still starting: it goes as soon as it shows up.
        if (closed) tiles.close(w) else window = w
    }

    internal fun detach() {
        window = null
    }
}

/** How long a terminal waits after a theme change before starting again, for Linux's config to have the new colors. */
private const val THEME_SETTLE_MS = 800L

/** The tile's content: the terminal's pixels; a tap opens it full screen, if it's [interactive]. */
@Composable
fun TerminalView(
    term: EmbeddedTerminal,
    modifier: Modifier,
    interactive: Boolean = true,
    /** A long press on the terminal, where its home has no grid to take it (see [HomeTerminal]). */
    onLongPress: (() -> Unit)? = null,
) {
    val tiles = term.tiles
    val window = term.window
    LaunchedEffect(term) { term.start() }
    val background = Palette.surface.toArgb()
    // A new theme: foot starts again to take its colors, once Linux's own config has them (a moment later).
    val startedOn = remember(term) { intArrayOf(background) }
    LaunchedEffect(term, background) {
        if (background == startedOn[0]) return@LaunchedEffect
        delay(THEME_SETTLE_MS)
        startedOn[0] = background
        term.restart()
    }
    Box(modifier) {
        WindowPixels(tiles, window, background)
        when {
            window == null ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(term) { detectTapGestures { term.start() } },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(if (term.running) "starting…" else "exited · tap to restart", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                }
            interactive && tiles.active !== term ->
                Box(Modifier.fillMaxSize().pointerInput(term, onLongPress) { detectTapGestures(onLongPress = onLongPress?.let { hold -> { hold() } }) { tiles.activate(term) } })
        }
    }
}

/** Owns the soft keyboard for home's terminals, which type full screen (see [FullScreenTerminal]); one per home. */
@Composable
internal fun TerminalKeyboard(runtime: Runtime) {
    val terminals = runtime.terminals
    AndroidView(
        factory = { KeyboardSink(it, runtime.keyboard).also { sink -> terminals.keyboard = sink } },
        onRelease = { if (terminals.keyboard === it) terminals.keyboard = null },
        modifier = Modifier.size(1.dp),
    )
}

/** What home's terminals run: fastfetch, so it's plain this is Linux, then a shell. */
internal const val HOME_TERMINAL = "fastfetch -c /usr/local/share/pilot-os/fastfetch.jsonc; exec bash"

/**
 * The live terminal on the minimal and search homes, as the pages home has its terminal tile: fastfetch, then a shell,
 * a tap away from typing full screen. Before Linux, what a Linux tile shows instead. A long press offers to move it
 * (high on the screen or low, above the glance card) or show something else in its place: HomeHero's [actions].
 */
@Composable
internal fun HomeTerminal(
    runtime: Runtime,
    onSetUp: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable (done: () -> Unit) -> Unit,
) {
    val linux by runtime.bootstrap.state.collectAsState()
    val haptics = LocalHapticFeedback.current
    var selected by remember { mutableStateOf(false) }
    val hold = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        selected = true
    }
    BackHandler(enabled = selected) { selected = false }
    val shape = LauncherStyle.shape(28.dp)
    Box(modifier.fillMaxWidth().then(if (selected) Modifier.border(2.dp, Palette.accent, shape) else Modifier).clip(shape).background(Palette.surface)) {
        // Installed, or coming up after an app update: the terminal, which starts once Linux is up ("starting…" till then).
        if (linux == LinuxState.Installed || runtime.bootstrap.comingUp) {
            val term = remember { runtime.terminals.create(HOME_TERMINAL, null) }
            DisposableEffect(term) { onDispose { term.close() } }
            TerminalView(term, Modifier.fillMaxSize(), onLongPress = hold)
            TerminalKeyboard(runtime)
        } else {
            Box(Modifier.fillMaxSize().combinedClickable(interactionSource = null, indication = null, onLongClick = hold, onClick = onSetUp)) {
                LinuxPlaceholder("terminal", installing = linux is LinuxState.Installing, onSetUp)
            }
        }
        if (selected) {
            Popup(popupPositionProvider = EditBarPosition, onDismissRequest = { selected = false }, properties = PopupProperties(focusable = true)) {
                EditBar { actions { selected = false } }
            }
        }
    }
}

/** [window]'s pixels, filling the parent, on [background] where the window draws nothing. */
@Composable
private fun WindowPixels(
    tiles: TerminalTiles,
    window: XdgToplevel?,
    background: Int,
) = AndroidView(
    factory = { EmbeddedWindowView(it, tiles) },
    update = {
        it.background = background
        it.window = window
    },
    onRelease = { it.window = null },
    modifier = Modifier.fillMaxSize(),
)

/**
 * Draws an embedded window with a [WindowRenderer], like LinuxWindowActivity's
 * SurfaceView, but into a TextureView: it moves, clips and lifts with the
 * Compose tile around it (a SurfaceView would stay behind on its own layer).
 */
private class EmbeddedWindowView(
    context: Context,
    private val tiles: TerminalTiles,
) : TextureView(context),
    TextureView.SurfaceTextureListener {
    private var surface: Surface? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var renderer: WindowRenderer? = null

    var background = 0
        set(value) {
            field = value
            renderer?.background = value
        }

    var window: XdgToplevel? = null
        set(value) {
            if (value === field) return
            unbind()
            field = value
            bind()
        }

    init {
        surfaceTextureListener = this
        isOpaque = true
    }

    private fun bind() {
        val w = window ?: return
        if (renderer != null || !isAttachedToWindow) return
        val r = WindowRenderer(tiles.server, w).also { it.background = background }
        renderer = r
        showing.getOrPut(w) { ArrayList() } += this
        w.renderer = r
        surface?.let { attachSurface(it) }
    }

    private fun unbind() {
        val r = renderer ?: return
        window?.let { w ->
            val others = showing[w]?.apply { remove(this@EmbeddedWindowView) }
            if (others.isNullOrEmpty()) showing -= w
            // Drawn twice (a tile carried while arranging, or full screen over its tile): the view that stays takes
            // the frames back, at its own size.
            if (w.renderer === r) others?.lastOrNull()?.takeBack(w)
            // Nobody took it back: the window lets go of the released renderer and its layers, as LinuxWindowActivity's does.
            if (w.renderer === r) w.renderer = null
        }
        r.release()
        renderer = null
    }

    private fun takeBack(w: XdgToplevel) {
        val r = renderer ?: return
        w.renderer = r
        if (surface != null) tiles.windowManager.applyAppLayout(w, surfaceWidth, surfaceHeight)
        r.requestFrame()
    }

    companion object {
        /** Views drawing each window, oldest first. */
        private val showing = HashMap<XdgToplevel, ArrayList<EmbeddedWindowView>>()
    }

    private fun attachSurface(s: Surface) {
        renderer?.attach(s, surfaceWidth, surfaceHeight)
        window?.let { tiles.windowManager.applyAppLayout(it, surfaceWidth, surfaceHeight) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        bind()
    }

    override fun onDetachedFromWindow() {
        unbind()
        super.onDetachedFromWindow()
    }

    override fun onSurfaceTextureAvailable(
        st: SurfaceTexture,
        width: Int,
        height: Int,
    ) {
        surfaceWidth = width
        surfaceHeight = height
        attachSurface(Surface(st).also { surface = it })
    }

    override fun onSurfaceTextureSizeChanged(
        st: SurfaceTexture,
        width: Int,
        height: Int,
    ) {
        surfaceWidth = width
        surfaceHeight = height
        surface?.let(::attachSurface)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        renderer?.detach()
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
}

/**
 * The tapped tile's terminal full screen: the same window and shell, drawn here at the screen's size above the
 * keyboard and the keys a phone keyboard lacks. Back or the arrow puts it back in its tile.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullScreenTerminal(
    term: EmbeddedTerminal,
    title: String,
    bridge: KeyboardBridge,
) {
    val tiles = term.tiles
    val window = term.window
    val background = Palette.surface.toArgb()
    // Back puts it back in its tile, whichever home it's on.
    BackHandler { tiles.deactivate() }
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.background)
            // Touches stay here, off the home screen behind.
            .pointerInput(Unit) { detectTapGestures { } }
            .systemBarsPadding()
            // Sized once for where the keyboard will be, not frame by frame as it slides: each size is the Linux
            // window resized and redrawn, which made the terminal jump the whole way.
            .windowInsetsPadding(WindowInsets.imeAnimationTarget),
    ) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.Back, "back to the tile") { tiles.deactivate() }
            BasicText(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = Mono.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(Icons.Keyboard, "show or hide the keyboard") { tiles.keyboard?.toggle() }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            WindowPixels(tiles, window, background)
            // Over the TextureView, which Compose's pointer input doesn't reach.
            if (window != null) Box(Modifier.fillMaxSize().linuxWindowInput(tiles.windowManager, window))
        }
        if (extraKeysWanted()) ExtraKeys(bridge)
    }
}
