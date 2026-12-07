package dev.omalauncher.wayland

import android.view.PointerIcon

/**
 * wp_cursor_shape_manager_v1: apps name the pointer they want (a text beam over text, arrows on a split, a hand on
 * a link) and Android draws its own of that kind over the window, as a desktop's cursor changes. GTK 4, Qt 6,
 * Firefox and foot use it; older apps keep the arrow.
 */
class CursorShapeManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wp_cursor_shape_manager_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            // get_pointer, and get_tablet_tool_v2 (no tablets here, but a device must exist for the id).
            1, 2 -> {
                val newId = args.newId()
                args.obj()
                client.register(CursorShapeDevice(client, newId, version))
            }
        }
    }
}

class CursorShapeDevice(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wp_cursor_shape_device_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                args.uint() // serial: only the client under the pointer gets to change it, checked below
                client.server.input.setCursor(client, CursorShapes.icon(args.uint()))
            }
        }
    }
}

object CursorShapes {
    /** Android's pointer icon type for a wp_cursor_shape_device_v1 shape; Android has no exact match for some. */
    fun icon(shape: Int): Int =
        when (shape) {
            2 -> PointerIcon.TYPE_CONTEXT_MENU
            3 -> PointerIcon.TYPE_HELP
            4 -> PointerIcon.TYPE_HAND
            5, 6 -> PointerIcon.TYPE_WAIT // progress, wait
            7 -> PointerIcon.TYPE_CELL
            8 -> PointerIcon.TYPE_CROSSHAIR
            9 -> PointerIcon.TYPE_TEXT
            10 -> PointerIcon.TYPE_VERTICAL_TEXT
            11 -> PointerIcon.TYPE_ALIAS
            12 -> PointerIcon.TYPE_COPY
            13, 32 -> PointerIcon.TYPE_ALL_SCROLL // move, all_scroll
            14, 15 -> PointerIcon.TYPE_NO_DROP // no_drop, not_allowed
            16 -> PointerIcon.TYPE_GRAB
            17 -> PointerIcon.TYPE_GRABBING
            18, 25, 26, 30 -> PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW // e, w, ew, col resize
            19, 22, 27, 31 -> PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW // n, s, ns, row resize
            20, 24, 28 -> PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW // ne, sw, nesw
            21, 23, 29 -> PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW // nw, se, nwse
            33 -> PointerIcon.TYPE_ZOOM_IN
            34 -> PointerIcon.TYPE_ZOOM_OUT
            36 -> PointerIcon.TYPE_ALL_SCROLL // all_resize
            else -> PointerIcon.TYPE_ARROW // default, and shapes newer than this list
        }
}
