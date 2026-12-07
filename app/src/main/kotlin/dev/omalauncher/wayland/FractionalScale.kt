package dev.omalauncher.wayland

/**
 * wp_fractional_scale_manager_v1: each surface's scale for apps that ignore preferred_buffer_scale and draw at
 * wl_output's (Firefox, Chromium, so Electron's VS Code). Scales stay whole, the window's ([Surface.preferScale]); the
 * app draws at it and sizes the buffer with [Viewporter]. Without it a window at scale 2 on a phone at 3 got buffers
 * drawn at 3 and shrunk: more than twice the pixels to draw, and less sharp.
 */
class FractionalScaleManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wp_fractional_scale_manager_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                val newId = args.newId()
                val surface = client.get<Surface>(args.obj()) ?: return
                if (surface.fractionalScale != null) return client.postError(id, 0, "surface already has a fractional scale")
                val scale = FractionalScale(client, newId, version, surface)
                client.register(scale)
                surface.fractionalScale = scale
                scale.prefer(surface.preferredScale)
            }
        }
    }
}

class FractionalScale(
    client: Client,
    id: Int,
    version: Int,
    private val surface: Surface,
) : Resource(client, id, version) {
    override val iface = "wp_fractional_scale_v1"

    /** preferred_scale, in 120ths; 0 is no preference yet, which the surface's first commit brings. */
    fun prefer(scale: Int) {
        if (scale > 0) send(event(0).uint(scale * 120))
    }

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        if (opcode == 0) destroy()
    }

    override fun onDestroy() {
        if (surface.fractionalScale === this) surface.fractionalScale = null
    }
}
