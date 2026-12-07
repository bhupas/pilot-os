package dev.omalauncher.wayland

/**
 * The primary selection: the text last selected in any Linux app, pasted with the middle button, as on other Linux
 * desktops (foot, GTK and Qt apps, Firefox). It works like [Selection] without Android's clipboard, which has no such
 * thing: the selecting app's [PrimarySource] serves every paste, and the app with keyboard focus is offered it. All
 * methods run with the server locked.
 */
class PrimarySelection(
    private val server: WaylandServer,
) {
    private var source: PrimarySource? = null

    fun set(source: PrimarySource?) {
        if (source === this.source) return
        this.source?.cancel()
        this.source = source
        offerToFocus()
    }

    fun sourceDestroyed(source: PrimarySource) {
        if (this.source !== source) return
        this.source = null
        offerToFocus()
    }

    private fun offerToFocus() {
        server.input.keyboardFocus?.let { offer(it.client) }
    }

    /** Sends the selection to [client], which has or is about to get keyboard focus. */
    fun offer(client: Client) {
        val src = source
        for (d in client.all(PrimaryDevice::class.java)) {
            if (src == null) {
                d.send(d.event(1).obj(0))
                continue
            }
            val offer = client.register(PrimaryOffer(client, client.newServerId(), d.version, src))
            d.send(d.event(0).int(offer.id))
            for (m in src.mimes) offer.send(offer.event(0).string(m))
            d.send(d.event(1).obj(offer.id))
        }
    }
}

class PrimarySelectionDeviceManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_primary_selection_device_manager_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> client.register(PrimarySource(client, args.newId(), version))
            1 -> {
                client.register(PrimaryDevice(client, args.newId(), version))
                // A device made while its client has focus gets the selection right away.
                if (client.server.input.keyboardFocus?.client === client) client.server.primarySelection.offer(client)
            }
            2 -> destroy()
        }
    }
}

class PrimarySource(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_primary_selection_source_v1"

    val mimes = LinkedHashSet<String>()

    /** No longer the selection, or gone: offers made from it serve nothing. */
    var cancelled = false
        private set

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> args.string()?.let { mimes += it }
            1 -> destroy()
        }
    }

    fun cancel() {
        if (cancelled) return
        cancelled = true
        send(event(1))
    }

    override fun onDestroy() {
        cancelled = true
        client.server.primarySelection.sourceDestroyed(this)
    }
}

class PrimaryDevice(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_primary_selection_device_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> {
                val source = args.obj().takeIf { it != 0 }?.let { client.get<PrimarySource>(it) ?: return }
                client.server.primarySelection.set(source)
            }
            1 -> destroy()
        }
    }
}

/** The primary selection as offered to one client: a paste reads it straight from [source]'s app. */
class PrimaryOffer(
    client: Client,
    id: Int,
    version: Int,
    private val source: PrimarySource,
) : Resource(client, id, version) {
    override val iface = "zwp_primary_selection_offer_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> {
                val mime = args.string()
                val fd = args.fd()
                if (fd < 0) return
                if (source.cancelled) Native.close(fd) else source.send(source.event(0).string(mime).fd(fd, close = true))
            }
            1 -> destroy()
        }
    }
}
