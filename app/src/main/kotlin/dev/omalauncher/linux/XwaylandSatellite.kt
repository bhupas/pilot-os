package dev.omalauncher.linux

/** The X display X11 apps open, DISPLAY in every guest command (see [Proot]). */
const val X_DISPLAY = ":0"

/**
 * X11 apps (Java's, Wine, older and Tk ones, many games), each in a window of its own like any Linux app's: Xwayland
 * without a root window, and xwayland-satellite, which makes each X11 window a Wayland one, so the launcher's
 * compositor needs no X11 of its own. Runs for as long as Linux does once xwayland-satellite is installed (pacman -S
 * xwayland-satellite, which brings Xwayland); until then it waits for it.
 */
class XwaylandSatellite(
    proot: Proot,
) {
    private val daemon =
        GuestDaemon(
            proot,
            "xwayland",
            "until command -v xwayland-satellite >/dev/null; do sleep 30; done; exec xwayland-satellite $X_DISPLAY",
        )

    fun start() = daemon.start()

    /** Stops restarting it; the caller ends the running one along with the other guest processes. */
    fun stop() = daemon.stop()
}
