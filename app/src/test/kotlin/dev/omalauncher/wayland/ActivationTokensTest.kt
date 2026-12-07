package dev.omalauncher.wayland

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivationTokensTest {
    @Test
    fun aTokenHandedOutWorksOnce() {
        val tokens = ActivationTokens()
        val token = tokens.issue()
        assertTrue(tokens.use(token))
        assertFalse(tokens.use(token))
    }

    @Test
    fun unknownTokensDoNothing() {
        val tokens = ActivationTokens()
        tokens.issue()
        assertFalse(tokens.use("made-up"))
        assertFalse(tokens.use(null))
    }

    @Test
    fun eachTokenIsNew() {
        val tokens = ActivationTokens()
        assertNotEquals(tokens.issue(), tokens.issue())
    }

    @Test
    fun onlyRecentTokensAreKept() {
        val tokens = ActivationTokens()
        val first = tokens.issue()
        val recent = (1..32).map { tokens.issue() }
        assertFalse(tokens.use(first))
        assertTrue(recent.all(tokens::use))
    }
}
