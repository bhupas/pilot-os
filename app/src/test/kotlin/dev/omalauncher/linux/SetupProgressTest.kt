package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupProgressTest {
    /** pacman's output without a terminal: databases, the list, downloads, then installs and hooks. */
    @Test fun followsAPacmanTransaction() {
        val p = PacmanProgress()
        assertNull(p.read(":: Synchronizing package databases..."))
        assertNull(p.read(" core downloading..."))
        assertEquals(0f, p.read("Packages (4) foot-1.21-1  git-2.47-1  jq-1.7-1  nodejs-23.1-1")!!, 0f)
        assertEquals(0.125f, p.read(" foot-1.21-1-aarch64 downloading...")!!, 1e-6f)
        assertEquals(0.25f, p.read(" git-2.47-1-aarch64 downloading...")!!, 1e-6f)
        // Two were cached: the install half starts anyway.
        assertEquals(0.625f, p.read("installing foot...")!!, 1e-6f)
        assertEquals(0.75f, p.read("upgrading git...")!!, 1e-6f)
        assertEquals(0.75f, p.read("(1/3) Arming ConditionNeedsUpdate...")!!, 1e-6f)
        p.read("installing jq...")
        assertEquals(1f, p.read("installing nodejs...")!!, 1e-6f)
        assertEquals(1f, p.read("removing old-thing...")!!, 1e-6f)
        // A second transaction in the same command starts over.
        assertEquals(0f, p.read("Packages (2) a-1  b-1")!!, 0f)
    }

    @Test fun otherOutputHasNoProgress() {
        val p = PacmanProgress()
        assertNull(p.read("mise claude@2.1.0 ✓ installed"))
        assertNull(p.read("installing claude..."))
    }

    @Test fun estimatesOnlyOnceThePaceIsKnown() {
        assertNull(timeLeft(done = 100, left = 900, elapsedMs = 5_000))
        assertNull(timeLeft(done = 0, left = 900, elapsedMs = 60_000))
        assertEquals("about a minute left", timeLeft(done = 500, left = 500, elapsedMs = 30_000))
        // 100 MB in 1 min, 700 MB to go: 7 min.
        assertEquals("about 7 min left", timeLeft(done = 100L shl 20, left = 700L shl 20, elapsedMs = 60_000))
    }
}
