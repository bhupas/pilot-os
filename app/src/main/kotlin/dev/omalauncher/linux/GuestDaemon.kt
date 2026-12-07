package dev.omalauncher.linux

import android.os.SystemClock
import android.util.Log
import kotlin.concurrent.thread

/** Restarts of a crashing daemon back off up to this. */
private const val MAX_BACKOFF_MS = 60_000L

/**
 * A guest program that runs for as long as Linux does, as a desktop's login would start it ([SessionBus],
 * [XwaylandSatellite]): [script] runs in the guest, and runs again, with a growing pause, whenever it ends.
 */
class GuestDaemon(
    private val proot: Proot,
    private val name: String,
    private val script: String,
) {
    /** Whether it should run; off while Linux is stopped or being removed. Guarded by [runLock]. */
    private var running = false
    private val runLock = Object()
    private var started = false

    /** Starts it, or resumes it after [stop]. */
    fun start() {
        synchronized(runLock) {
            running = true
            runLock.notify()
        }
        if (started) return
        started = true
        thread(name = name, isDaemon = true) { supervise() }
    }

    /** Stops restarting it; the caller ends the running one along with the other guest processes. */
    fun stop() = synchronized(runLock) { running = false }

    private fun supervise() {
        var backoff = 1000L
        while (true) {
            synchronized(runLock) { while (!running) runLock.wait() }
            val started = SystemClock.elapsedRealtime()
            val code =
                runCatching {
                    proot.run(script) { Log.i(name, it) }
                }.getOrElse { -1 }
            if (SystemClock.elapsedRealtime() - started > MAX_BACKOFF_MS) backoff = 1000L
            Log.w(name, "exited $code; restarting in ${backoff / 1000} s")
            Thread.sleep(backoff)
            backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
        }
    }
}
