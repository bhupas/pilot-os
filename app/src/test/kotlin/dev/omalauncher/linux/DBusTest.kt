package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Test

class DBusTest {
    @Test fun aMessageReadsBackAsWritten() {
        val sent =
            DBusMessage(
                DBusMessage.RETURN, 0, 42, replySerial = 7, destination = ":1.3",
                signature = "ssssuas", args = listOf("Pilot OS", "Pilot OS", "1", "1.2", 9L, listOf("body", "actions")),
            )
        val bytes = sent.encode()
        val got = decodeMessage(readMessage(bytes.inputStream()))!!
        assertEquals(DBusMessage.RETURN, got.type)
        assertEquals(42L, got.serial)
        assertEquals(7L, got.replySerial)
        assertEquals(":1.3", got.destination)
        assertEquals(sent.args, got.args)
    }

    /** As notify-send and Firefox send it: hints of several types, an image among them, which is skipped over whole. */
    @Test fun readsANotifyCall() {
        val body =
            DBusOut().apply {
                str("Firefox")
                u32(0)
                str("")
                str("Download finished")
                str("file.zip")
                array(4) {
                    str("default")
                    str("Open")
                }
                array(8) {
                    pad(8)
                    str("urgency")
                    sig("y")
                    byte(1)
                    pad(8)
                    str("image-data")
                    sig("(iiibiiay)")
                    pad(8)
                    listOf(2L, 1L, 8L, 1L, 8L, 4L).forEach(::u32)
                    array(1) { repeat(8) { byte(it) } }
                    pad(8)
                    str("desktop-entry")
                    sig("s")
                    str("firefox")
                }
                u32(0xffffffffL)
            }
        val args = DBusIn(body.bytes(), 0).values("susssasa{sv}i")
        assertEquals("Firefox", args[0])
        assertEquals(0L, args[1])
        assertEquals("Download finished", args[3])
        assertEquals(listOf("default", "Open"), args[5])
        val hints = args[6] as Map<*, *>
        assertEquals(1, hints["urgency"])
        assertEquals("firefox", hints["desktop-entry"])
        assertEquals(listOf(2, 1, 8, true, 8, 4, (0..7).toList()), hints["image-data"])
        assertEquals(-1, args[7])
    }
}
