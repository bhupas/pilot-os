package dev.omalauncher.wayland

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * wp_viewporter: a surface shows part of its buffer ([Surface.source]) at a size of its own ([Surface.destination]).
 * Firefox and Chromium draw a window's content into a subsurface at the screen's pixels and size it with this; without
 * it Firefox shows that subsurface at buffer scale 1, three times too big on a phone.
 */
class Viewporter(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wp_viewporter"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                val newId = args.newId()
                val surface = client.get<Surface>(args.obj()) ?: return
                if (surface.viewport != null) return client.postError(id, 0, "surface already has a viewport")
                client.register(Viewport(client, newId, version, surface).also { surface.viewport = it })
            }
        }
    }
}

class Viewport(
    client: Client,
    id: Int,
    version: Int,
    private val surface: Surface,
) : Resource(client, id, version) {
    override val iface = "wp_viewport"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        if (opcode == 0) return destroy()
        if (surface.destroyed) return client.postError(id, NO_SURFACE, "its surface is gone")
        when (opcode) {
            1 -> {
                val r = FloatArray(4) { args.int() / 256f }
                surface.pendingSource =
                    when {
                        r.all { it == -1f } -> null
                        r[0] < 0 || r[1] < 0 || r[2] <= 0 || r[3] <= 0 -> return client.postError(id, BAD_VALUE, "bad source")
                        else -> r
                    }
            }
            2 -> {
                val w = args.int()
                val h = args.int()
                surface.pendingDestination =
                    when {
                        w == -1 && h == -1 -> null
                        w <= 0 || h <= 0 -> return client.postError(id, BAD_VALUE, "bad destination")
                        else -> intArrayOf(w, h)
                    }
            }
        }
    }

    /** Its surface goes back to showing the whole buffer from its next commit. */
    override fun onDestroy() {
        surface.pendingSource = null
        surface.pendingDestination = null
        if (surface.viewport === this) surface.viewport = null
    }

    private companion object {
        const val BAD_VALUE = 0
        const val NO_SURFACE = 3
    }
}

/**
 * [source] (x, y, width, height in surface units, before the viewport) as buffer pixels inside a
 * [bufferWidth] x [bufferHeight] buffer at [scale]; the whole buffer without one.
 */
internal fun viewportSource(
    source: FloatArray?,
    scale: Int,
    bufferWidth: Int,
    bufferHeight: Int,
): IntArray {
    if (source == null || bufferWidth <= 0 || bufferHeight <= 0) return intArrayOf(0, 0, bufferWidth, bufferHeight)
    val x = floor(source[0] * scale).toInt().coerceIn(0, bufferWidth - 1)
    val y = floor(source[1] * scale).toInt().coerceIn(0, bufferHeight - 1)
    val w = (source[2] * scale).roundToInt().coerceIn(1, bufferWidth - x)
    val h = (source[3] * scale).roundToInt().coerceIn(1, bufferHeight - y)
    return intArrayOf(x, y, w, h)
}
