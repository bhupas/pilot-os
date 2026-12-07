package dev.omalauncher.wayland

import java.util.UUID

/**
 * xdg_activation_v1: one app brings another's window forward, as opening a link in foot brings up the Firefox already
 * running. The launching app asks for a token and hands it over; the app it launched activates its window with it,
 * and that window's task comes to the front ([WindowManagerHooks.activate]).
 */
class XdgActivation(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "xdg_activation_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> client.register(ActivationToken(client, args.newId(), version))
            2 -> {
                val token = args.string()
                val surface = client.get<Surface>(args.obj()) ?: return
                // Unknown tokens are ignored, as the protocol allows: an app can't come forward on its own.
                if (!client.server.activationTokens.use(token)) return
                client.server.toplevelOf(surface)?.let(client.server.windowManager::activate)
            }
        }
    }
}

/** A token being asked for; what it's for (a serial, an app id, a surface) doesn't change what it gets. */
class ActivationToken(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "xdg_activation_token_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            3 -> send(event(0).string(client.server.activationTokens.issue()))
            4 -> destroy()
        }
    }
}

/**
 * The activation tokens handed out and not used yet. Like other small compositors this checks little: any app may
 * have one, without proof the user just did something in it, and each brings a window forward once.
 */
class ActivationTokens {
    private val tokens = LinkedHashSet<String>()

    fun issue(): String {
        val token = UUID.randomUUID().toString()
        tokens += token
        // Apps ask for one each time they launch something, and most are never used; recent ones are enough.
        if (tokens.size > MAX_TOKENS) tokens.remove(tokens.first())
        return token
    }

    /** Whether [token] was handed out and not used yet; it can't be used again. */
    fun use(token: String?): Boolean = token != null && tokens.remove(token)

    private companion object {
        const val MAX_TOKENS = 32
    }
}
