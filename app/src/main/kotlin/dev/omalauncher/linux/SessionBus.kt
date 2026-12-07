package dev.omalauncher.linux

import android.os.SystemClock
import android.util.Log
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import java.io.File
import kotlin.concurrent.thread

private const val TAG = "session-bus"

/** Restarts of a crashing dbus-daemon back off up to this. */
private const val MAX_BACKOFF_MS = 60_000L

/** Where [CONFIG] goes in the guest. */
private const val CONFIG_PATH = "/usr/local/share/pilot-os/session-bus.conf"

/**
 * The bus, and with it the keyring where it's installed (setup's keyring-1), unlocked as a desktop's login would. Linux
 * has no login, so the password is a fixed one, no secret: the keyring's file is in the app's private storage, which is
 * what keeps it. (An empty one makes it ask in a window instead.) Both end with the bus.
 */
private const val BUS_SCRIPT =
    "dbus-daemon --config-file=$CONFIG_PATH --nofork --nopidfile & bus=\$!; " +
        "command -v gnome-keyring-daemon >/dev/null && { sleep 1; printf pilot-os | gnome-keyring-daemon --unlock --components=secrets >/dev/null; }; " +
        "wait \$bus"

/**
 * The guest's D-Bus session bus, which a desktop's login starts and the guest has no login for. Without one,
 * notifications, the keyring (VS Code's and git's saved sign-ins) and the portals had nothing to talk to. One
 * dbus-daemon runs for as long as Linux does, at the address [Proot] puts into every guest command's environment;
 * services start on it on demand, as their packages register them.
 */
class SessionBus(
    private val proot: Proot,
) {
    /** Whether the bus should run; off while Linux is stopped or being removed. Guarded by [runLock]. */
    private var running = false
    private val runLock = Object()
    private var started = false

    /** Starts the bus, or resumes it after [stop]. */
    fun start() {
        synchronized(runLock) {
            running = true
            runLock.notify()
        }
        if (started) return
        started = true
        thread(name = "session-bus", isDaemon = true) { supervise() }
    }

    /** Stops restarting the bus; the caller ends the running one along with the other guest processes. */
    fun stop() = synchronized(runLock) { running = false }

    /** Keeps dbus-daemon running. It replaces a socket file an earlier one left behind. */
    private fun supervise() {
        var backoff = 1000L
        while (true) {
            synchronized(runLock) { while (!running) runLock.wait() }
            val started = SystemClock.elapsedRealtime()
            val code =
                runCatching {
                    proot.run(BUS_SCRIPT) { Log.i(TAG, "[dbus-daemon] $it") }
                }.getOrElse { -1 }
            if (SystemClock.elapsedRealtime() - started > MAX_BACKOFF_MS) backoff = 1000L
            Log.w(TAG, "dbus-daemon exited $code; restarting in ${backoff / 1000} s")
            Thread.sleep(backoff)
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    fun managed() = listOf(Managed.text(File(proot.rootfs, CONFIG_PATH.removePrefix("/")), Policy.Owned) { CONFIG })

    companion object {
        /** DBUS_SESSION_BUS_ADDRESS in the guest: where systemd puts a user's bus, so what looks there without asking finds it too. */
        const val ADDRESS = "unix:path=${Proot.GUEST_RUNTIME_DIR}/bus"

        /**
         * The stock session bus, but signing in anonymously. Each Linux command runs in its own proot, and across
         * them a socket's other end shows the app's real Android user id while the guest claims root, so the
         * standard EXTERNAL sign-in fails, and a bus lets in only its own user. The socket is in the app's private
         * storage, which nothing else on the phone can open.
         * shortcut: anonymous sign-in, until proot passes root as the peer across proots (upstream's
         * 0005-peer-credentials-across-proots patch); then the stock session.conf does.
         */
        private val CONFIG =
            """
            <!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN"
             "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
            <!-- Pilot OS (see SessionBus.kt): /usr/share/dbus-1/session.conf, signing in anonymously. -->
            <busconfig>
              <type>session</type>
              <keep_umask/>
              <listen>$ADDRESS</listen>
              <auth>ANONYMOUS</auth>
              <allow_anonymous/>
              <standard_session_servicedirs/>
              <policy context="default">
                <allow send_destination="*" eavesdrop="true"/>
                <allow eavesdrop="true"/>
                <allow own="*"/>
                <allow user="*"/>
              </policy>
              <includedir>/etc/dbus-1/session.d</includedir>
              <limit name="max_incoming_bytes">1000000000</limit>
              <limit name="max_outgoing_bytes">1000000000</limit>
              <limit name="max_message_size">1000000000</limit>
              <limit name="service_start_timeout">120000</limit>
              <limit name="max_connections_per_user">100000</limit>
              <limit name="max_completed_connections">100000</limit>
            </busconfig>
            """.trimIndent() + "\n"
    }
}
