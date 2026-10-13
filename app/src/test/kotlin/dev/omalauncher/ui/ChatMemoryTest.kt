package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMemoryTest {
    @Test
    fun addsChangesAndForgetsEntriesKeepingOtherLines() {
        val first = withMemory("", null, "likes tea")
        assertEquals(listOf("likes tea"), memoryEntries(first))
        val handWritten = first + "Use metric units.\n"
        val changed = withMemory(handWritten, "likes tea", "likes green tea")
        assertEquals(listOf("likes green tea"), memoryEntries(changed))
        val forgotten = withMemory(changed, "likes green tea", null)
        assertEquals(emptyList<String>(), memoryEntries(forgotten))
        assert("Use metric units." in forgotten.lines())
    }
}
