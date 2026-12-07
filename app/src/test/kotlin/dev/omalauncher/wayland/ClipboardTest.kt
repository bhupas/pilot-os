package dev.omalauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Test

class ClipboardTest {
    @Test
    fun readsAFileManagersCopy() =
        assertEquals(
            listOf("/root/My Photos/a b.png", "/sdcard/Download/x.pdf"),
            parseUriList("# comment\r\nfile:///root/My%20Photos/a%20b.png\r\nfile:///sdcard/Download/x.pdf\r\nhttps://example.com/\r\n"),
        )

    @Test
    fun readsNautilusCopy() = assertEquals(listOf("/tmp/a.txt"), parseUriList("copy\nfile:///tmp/a.txt"))

    @Test
    fun writesAUriList() = assertEquals("file:///tmp/clipboard/x/a%20b.png\r\n", uriList(listOf("/tmp/clipboard/x/a b.png")))

    @Test
    fun writesNautilusCopy() = assertEquals("copy\nfile:///tmp/a.txt\nfile:///tmp/b.txt", uriList(listOf("/tmp/a.txt", "/tmp/b.txt"), gnome = true))

    @Test
    fun roundTrips() {
        val paths = listOf("/root/ä ö/#1.txt", "/root/100%.png")
        assertEquals(paths, parseUriList(uriList(paths)))
    }
}
