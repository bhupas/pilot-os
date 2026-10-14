package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlainTextTest {
    @Test fun markdownBecomesPlainLines() {
        assertEquals("Done\nI set an alarm for 7:30 in Clock.", plainText("## Done\nI set an **alarm** for `7:30` in [Clock](https://clock)."))
        assertEquals("quoted\n\nnext", plainText("> quoted\n\n\n\nnext"))
    }
}
