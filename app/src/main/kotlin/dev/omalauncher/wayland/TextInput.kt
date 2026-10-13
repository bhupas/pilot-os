package dev.omalauncher.wayland

/**
 * text-input-unstable-v3, only so apps can ask for the soft keyboard: GTK 4 sends show_input_panel when a
 * text field is tapped, and disables its text input when the field loses focus. Typing still arrives as
 * wl_keyboard keys (see KeyboardBridge); no preedit or commit_string is sent.
 */
class TextInputManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_text_input_manager_v3"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                val input = client.register(TextInput(client, args.newId(), version))
                // Made while its client has focus: it's entered right away, as keyboards are.
                client.server.input.keyboardFocus
                    ?.takeIf { it.client === client }
                    ?.let(input::enter)
            }
        }
    }
}

class TextInput(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "zwp_text_input_v3"

    /** Disable, double-buffered until commit. */
    private var pendingDisable = false

    /** Whether this text input showed the keyboard, so it hides only a keyboard it asked for, not one opened with ⌨. */
    private var shown = false

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> pendingDisable = false // enable
            2 -> pendingDisable = true // disable
            7 -> { // commit
                if (pendingDisable) panel(false)
                pendingDisable = false
            }
            9 -> panel(true) // show_input_panel
            10 -> panel(false) // hide_input_panel
            // set_surrounding_text, set_text_change_cause, set_content_type, set_cursor_rectangle and
            // set_available_actions only matter to an input method, which Android's keyboard isn't here.
        }
    }

    fun enter(surface: Surface) = send(event(0).obj(surface.id))

    fun leave(surface: Surface) = send(event(1).obj(surface.id))

    /** Asks the focused window's activity to show or hide the keyboard; only the client with focus may. */
    private fun panel(show: Boolean) {
        if (!show && !shown) return
        val focus = client.server.input.keyboardFocus?.takeIf { it.client === client } ?: return
        val window = client.server.toplevelOf(focus) ?: return
        shown = show
        client.server.windowManager.keyboardWanted(window, show)
    }

    override fun onDestroy() = panel(false)
}
