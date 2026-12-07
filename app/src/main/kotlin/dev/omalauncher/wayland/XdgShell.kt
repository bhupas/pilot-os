package dev.omalauncher.wayland

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class Geometry(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

class XdgWmBase(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "xdg_wm_base"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> client.register(XdgPositioner(client, args.newId(), version))
            2 -> {
                val newId = args.newId()
                val surface = client.get<Surface>(args.obj()) ?: return
                client.register(XdgSurface(client, newId, version, surface))
            }
            3 -> Unit // pong
        }
    }
}

class XdgPositioner(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "xdg_positioner"

    var width = 1
    var height = 1
    var anchorRect = Geometry(0, 0, 1, 1)
    var anchor = 0
    var gravity = 0
    var offsetX = 0
    var offsetY = 0

    /** set_constraint_adjustment's flags: slide 1|2, flip 4|8, resize 16|32 (x|y). */
    var constraints = 0

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                width = args.int()
                height = args.int()
            }
            2 -> anchorRect = Geometry(args.int(), args.int(), args.int(), args.int())
            3 -> anchor = args.uint()
            4 -> gravity = args.uint()
            5 -> constraints = args.uint()
            6 -> {
                offsetX = args.int()
                offsetY = args.int()
            }
        }
    }

    /** Popup position relative to the parent's window geometry, kept inside [bounds] as the app allows; see [PopupRules]. */
    fun position(bounds: Geometry? = null): Geometry =
        PopupRules(anchorRect, width, height, anchor, gravity, offsetX, offsetY, constraints).place(bounds)
}

/** Where an xdg_positioner puts a popup: its anchor rectangle, size, anchor and gravity edges, offset and constraint flags. */
data class PopupRules(
    val anchorRect: Geometry,
    val width: Int,
    val height: Int,
    val anchor: Int,
    val gravity: Int,
    val offsetX: Int = 0,
    val offsetY: Int = 0,
    val constraints: Int = 0,
) {
    /**
     * Popup position relative to the parent's window geometry, kept inside [bounds] (the window, in the same
     * coordinates) as the app allows: flipped to the other side of its anchor first, as a menu near the bottom
     * opens upward, then slid along the edge. Without [bounds] it's where the rules put it.
     */
    fun place(bounds: Geometry? = null): Geometry {
        var p = at(anchor, gravity, offsetX, offsetY)
        if (bounds == null) return p
        if (constraints and FLIP_X != 0 && outX(p, bounds)) {
            val flipped = at(flipX(anchor), flipX(gravity), -offsetX, offsetY)
            if (!outX(flipped, bounds)) p = p.copy(x = flipped.x)
        }
        if (constraints and FLIP_Y != 0 && outY(p, bounds)) {
            val flipped = at(flipY(anchor), flipY(gravity), offsetX, -offsetY)
            if (!outY(flipped, bounds)) p = p.copy(y = flipped.y)
        }
        if (constraints and SLIDE_X != 0 && outX(p, bounds)) {
            p = p.copy(x = p.x.coerceAtMost(bounds.x + bounds.width - p.width).coerceAtLeast(bounds.x))
        }
        if (constraints and SLIDE_Y != 0 && outY(p, bounds)) {
            p = p.copy(y = p.y.coerceAtMost(bounds.y + bounds.height - p.height).coerceAtLeast(bounds.y))
        }
        if (constraints and RESIZE_X != 0 && outX(p, bounds)) {
            val left = maxOf(p.x, bounds.x)
            p = p.copy(x = left, width = (minOf(p.x + p.width, bounds.x + bounds.width) - left).coerceAtLeast(1))
        }
        if (constraints and RESIZE_Y != 0 && outY(p, bounds)) {
            val top = maxOf(p.y, bounds.y)
            p = p.copy(y = top, height = (minOf(p.y + p.height, bounds.y + bounds.height) - top).coerceAtLeast(1))
        }
        return p
    }

    private fun at(
        anchor: Int,
        gravity: Int,
        offsetX: Int,
        offsetY: Int,
    ): Geometry {
        val r = anchorRect
        val ax =
            when (anchor) {
                3, 5, 6 -> r.x
                4, 7, 8 -> r.x + r.width
                else -> r.x + r.width / 2
            }
        val ay =
            when (anchor) {
                1, 5, 7 -> r.y
                2, 6, 8 -> r.y + r.height
                else -> r.y + r.height / 2
            }
        val x =
            when (gravity) {
                3, 5, 6 -> ax - width
                4, 7, 8 -> ax
                else -> ax - width / 2
            }
        val y =
            when (gravity) {
                1, 5, 7 -> ay - height
                2, 6, 8 -> ay
                else -> ay - height / 2
            }
        return Geometry(x + offsetX, y + offsetY, width, height)
    }

    companion object {
        const val SLIDE_X = 1
        const val SLIDE_Y = 2
        const val FLIP_X = 4
        const val FLIP_Y = 8
        const val RESIZE_X = 16
        const val RESIZE_Y = 32

        private fun outX(
            p: Geometry,
            b: Geometry,
        ) = p.x < b.x || p.x + p.width > b.x + b.width

        private fun outY(
            p: Geometry,
            b: Geometry,
        ) = p.y < b.y || p.y + p.height > b.y + b.height

        /** Left and right swapped, in xdg_positioner's anchor and gravity values. */
        fun flipX(edge: Int) =
            when (edge) {
                3 -> 4
                4 -> 3
                5 -> 7
                7 -> 5
                6 -> 8
                8 -> 6
                else -> edge
            }

        /** Top and bottom swapped. */
        fun flipY(edge: Int) =
            when (edge) {
                1 -> 2
                2 -> 1
                5 -> 6
                6 -> 5
                7 -> 8
                8 -> 7
                else -> edge
            }
    }
}

class XdgSurface(
    client: Client,
    id: Int,
    version: Int,
    val surface: Surface,
) : Resource(client, id, version),
    SurfaceRole {
    override val iface = "xdg_surface"

    var toplevel: XdgToplevel? = null
    var popup: XdgPopup? = null

    /** Window geometry in surface coordinates; defaults to the whole surface. */
    var geometry: Geometry? = null
        private set
    private var pendingGeometry: Geometry? = null

    var initialCommitDone = false
    var mapped = false

    init {
        surface.role = this
    }

    val effectiveGeometry: Geometry
        get() = geometry ?: Geometry(0, 0, surface.width, surface.height)

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> toplevel = client.register(XdgToplevel(client, args.newId(), version, this))
            2 -> {
                val newId = args.newId()
                val parent = client.get<XdgSurface>(args.obj())
                val positioner = client.get<XdgPositioner>(args.obj()) ?: return
                popup = client.register(XdgPopup(client, newId, version, this, parent, positioner.position(parent?.popupBounds())))
            }
            3 -> pendingGeometry = Geometry(args.int(), args.int(), args.int(), args.int())
            4 -> Unit // ack_configure
        }
    }

    fun sendConfigure() = send(event(0).uint(client.server.nextSerial()))

    /**
     * The window a popup of this surface must stay inside, relative to this surface's window geometry: the
     * toplevel's whole area, as its activity shows it. Null before the toplevel has a size.
     */
    fun popupBounds(): Geometry? {
        var x = 0
        var y = 0
        var xdg: XdgSurface = this
        repeat(MAX_NESTING) {
            xdg.toplevel?.let { top ->
                val (w, h) = top.size ?: return null
                return Geometry(-x, -y, w, h)
            }
            val popup = xdg.popup ?: return null
            x += popup.position.x
            y += popup.position.y
            xdg = popup.parent ?: return null
        }
        return null
    }

    override fun onCommit() {
        pendingGeometry?.let { geometry = it }
        if (!initialCommitDone) {
            initialCommitDone = true
            toplevel?.let { client.server.windowManager.toplevelCreated(it) }
            popup?.configure()
            return
        }
        val hasContent = surface.hasContent
        if (hasContent && !mapped) {
            mapped = true
            popup?.let { client.server.popups += it }
        } else if (!hasContent && mapped) {
            // Unmapped by attaching a null buffer; the client must start over.
            mapped = false
            initialCommitDone = false
            // It waits for a configure before mapping again, even one with the same size.
            toplevel?.forgetConfigure()
            toplevel?.let { client.server.windowManager.toplevelDestroyed(it) }
            popup?.let { client.server.popups -= it }
        }
    }

    override fun onDestroy() {
        if (surface.role === this) surface.role = null
    }
}

class XdgToplevel(
    client: Client,
    id: Int,
    version: Int,
    val xdg: XdgSurface,
) : Resource(client, id, version) {
    override val iface = "xdg_toplevel"

    var title by mutableStateOf("")
        private set
    var appId by mutableStateOf("")
        private set

    private var configuredWidth = -1
    private var configuredHeight = -1
    private var configuredActive = false
    private var configuredFullscreen = false

    /** The app asked to fill the screen (F11, a video's full screen button); its activity hides the system bars. */
    var fullscreen by mutableStateOf(false)
        private set

    /** Bumped each time the app asks to be minimized; its activity moves its task back. */
    var minimizeRequests by mutableIntStateOf(0)
        private set

    /** Video players asking for the screen to stay on in this window ([IdleInhibitor]); its activity keeps it on while there are any. */
    var idleInhibitors by mutableIntStateOf(0)

    /** A game or 3D app's lock on the pointer in this window ([LockedPointer]); its activity captures the mouse for it. */
    var pointerLock by mutableStateOf<LockedPointer?>(null)

    /** Pixels per logical pixel on the screen this window is on, set by its activity; 0 until then (the output's). */
    @Volatile
    var scale = 0

    /** The pointer over this window, an Android [android.view.PointerIcon] type the app chose; see [CursorShapeManager]. */
    var cursor by mutableIntStateOf(android.view.PointerIcon.TYPE_ARROW)

    /** The window this one belongs to (a dialog's), from set_parent; it opens over that one. */
    @Volatile
    var parent: XdgToplevel? = null
        private set

    /** The smallest size the app can lay itself out in, logical pixels; 0 when it didn't say. */
    @Volatile
    var minSize = 0 to 0
        private set

    /** Draws this window and its popups while it's on screen; set by its activity. */
    @Volatile
    var renderer: WindowRenderer? = null

    val surface get() = xdg.surface

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> parent = client.get<XdgToplevel>(args.obj())?.takeIf { it !== this }
            2 -> title = args.string().orEmpty()
            3 -> appId = args.string().orEmpty()
            // The size follows from the activity's bars going away; reconfigured with the fullscreen state then.
            11 -> fullscreen = true
            12 -> fullscreen = false
            13 -> minimizeRequests++
            8 -> minSize = args.int() to args.int()
            else -> Unit // move/resize/maximize/etc.: every window fills its Android task
        }
    }

    /** Sends a configure if anything changed; sizes are in logical pixels. */
    fun configure(
        width: Int,
        height: Int,
        active: Boolean,
    ) {
        val full = fullscreen
        if (width == configuredWidth && height == configuredHeight && active == configuredActive && full == configuredFullscreen) return
        configuredWidth = width
        configuredHeight = height
        configuredActive = active
        configuredFullscreen = full
        val states =
            buildList {
                if (full) add(2) // fullscreen
                if (active) add(4) // activated
                if (version >= 2) addAll(listOf(5, 6, 7, 8)) // tiled on all edges
                else add(1) // maximized: best "don't draw shadows" hint for v1 clients
            }
        send(event(0).int(width).int(height).ints(states.toIntArray()))
        xdg.sendConfigure()
    }

    /** The size last sent, logical pixels; null before the first configure. */
    val size: Pair<Int, Int>? get() = if (configuredWidth < 0) null else configuredWidth to configuredHeight

    fun forgetConfigure() {
        configuredWidth = -1
    }

    fun close() = send(event(1))

    override fun onDestroy() {
        client.server.windowManager.toplevelDestroyed(this)
        if (xdg.toplevel === this) xdg.toplevel = null
    }
}

class XdgPopup(
    client: Client,
    id: Int,
    version: Int,
    val xdg: XdgSurface,
    val parent: XdgSurface?,
    initial: Geometry,
) : Resource(client, id, version) {
    override val iface = "xdg_popup"

    /** Position relative to the parent's window geometry. */
    var position = initial
        private set

    val surface get() = xdg.surface

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> Unit // grab: we dismiss popups on outside taps anyway
            2 -> {
                val positioner = client.get<XdgPositioner>(args.obj()) ?: return
                val token = args.uint()
                position = positioner.position(parent?.popupBounds())
                send(event(2).uint(token))
                configure()
            }
        }
    }

    fun configure() {
        val p = position
        send(event(0).int(p.x).int(p.y).int(p.width).int(p.height))
        xdg.sendConfigure()
    }

    fun dismiss() = send(event(1))

    override fun onDestroy() {
        // Found through the parent: once this is gone, the surface no longer leads to its window.
        val window = parent?.let { client.server.toplevelOf(it.surface) }
        client.server.popups -= this
        if (xdg.popup === this) xdg.popup = null
        window?.renderer?.requestFrame()
    }
}

class DecorationManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zxdg_decoration_manager_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                val deco = client.register(ToplevelDecoration(client, args.newId()))
                deco.sendMode()
            }
        }
    }
}

/** Always server-side: windows fill their task, so clients draw no decorations. */
class ToplevelDecoration(
    client: Client,
    id: Int,
) : Resource(client, id, 1) {
    override val iface = "zxdg_toplevel_decoration_v1"

    fun sendMode() = send(event(0).uint(2))

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1, 2 -> sendMode()
        }
    }
}
