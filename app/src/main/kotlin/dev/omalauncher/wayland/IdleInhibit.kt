package dev.omalauncher.wayland

/**
 * zwp_idle_inhibit_manager_v1: a video player (mpv, Firefox, Chromium) asks for the screen to stay on while it plays.
 * Each inhibitor counts on its surface's window ([XdgToplevel.idleInhibitors]), whose activity keeps the screen on
 * while it's shown; Android ignores that once the window is hidden, as the protocol asks.
 */
class IdleInhibitManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_idle_inhibit_manager_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                val newId = args.newId()
                val surface = client.get<Surface>(args.obj()) ?: return
                client.register(IdleInhibitor(client, newId, version, surface))
            }
        }
    }
}

class IdleInhibitor(
    client: Client,
    id: Int,
    version: Int,
    surface: Surface,
) : Resource(client, id, version) {
    override val iface = "zwp_idle_inhibitor_v1"

    /** Players inhibit on a mapped window's surface (or a subsurface of it); one that isn't part of a window yet does nothing. */
    private val window = client.server.toplevelOf(surface)?.also { it.idleInhibitors++ }

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        if (opcode == 0) destroy()
    }

    override fun onDestroy() {
        window?.let { it.idleInhibitors-- }
    }
}
