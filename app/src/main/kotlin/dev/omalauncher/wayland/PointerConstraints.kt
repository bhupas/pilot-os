package dev.omalauncher.wayland

/**
 * zwp_pointer_constraints_v1: a game or 3D app takes the mouse, so moving it turns the view rather than leaving the
 * window. A [LockedPointer] holds the pointer where it is; its window's activity asks Android for pointer capture
 * while it has focus, and the app gets the mouse's movement through [RelativePointer]. Esc, or leaving the window,
 * lets it go. Android can't keep a pointer inside part of a window, so a confinement is only acknowledged: the
 * pointer moves and reports as usual.
 */
class PointerConstraints(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_pointer_constraints_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1, 2 -> {
                val newId = args.newId()
                val surface = client.get<Surface>(args.obj()) ?: return
                args.obj() // pointer: the seat has one
                args.obj() // region: the whole surface, whatever it says
                val oneshot = args.uint() == 1
                if (opcode == 1) {
                    client.register(LockedPointer(client, newId, version, surface, oneshot))
                } else {
                    val confined = client.register(StubResource(client, newId, version, "zwp_confined_pointer_v1"))
                    confined.send(confined.event(0))
                }
            }
        }
    }
}

/** A lock on the pointer over [surface]; Android captures the mouse for it ([XdgToplevel.pointerLock]). */
class LockedPointer(
    client: Client,
    id: Int,
    version: Int,
    val surface: Surface,
    private val oneshot: Boolean,
) : Resource(client, id, version) {
    override val iface = "zwp_locked_pointer_v1"

    /** The window whose activity captures the mouse for this lock; the first lock in a window wins. */
    private val window = client.server.toplevelOf(surface)?.also { if (it.pointerLock == null) it.pointerLock = this }

    /** Destroyed, or a oneshot lock let go of: it never locks again. */
    var done = false
        private set

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        // set_cursor_position_hint and set_region: Android puts the pointer back where it was captured.
        if (opcode == 0) destroy()
    }

    fun locked() = send(event(0))

    fun unlocked() {
        if (done) return
        send(event(1))
        if (oneshot) finish()
    }

    private fun finish() {
        done = true
        if (window != null && window.pointerLock === this) window.pointerLock = null
    }

    override fun onDestroy() {
        finish()
        client.server.input.unlockPointer(this)
    }
}

class RelativePointerManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_relative_pointer_manager_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> client.register(RelativePointer(client, args.newId(), version))
        }
    }
}

/** Where the mouse's movement goes while a [LockedPointer] holds the pointer; see [Input.relativeMotion]. */
class RelativePointer(
    client: Client,
    id: Int,
    version: Int,
) : StubResource(client, id, version, "zwp_relative_pointer_v1")
