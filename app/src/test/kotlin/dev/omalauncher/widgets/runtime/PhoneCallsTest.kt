package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneCallsTest {
    @Test fun numbersFromAnEntryOrAsTheyAre() {
        assertEquals("+49 30 1234", PhoneCalls.numberOf(Str(" +49 30 1234 ")))
        assertEquals("0176 555", PhoneCalls.numberOf(Obj(mapOf("numbers" to Lst(listOf(Str("0176 555"), Str("030 1")))))))
        assertEquals("112", PhoneCalls.numberOf(Obj(mapOf("number" to Str("112")))))
        assertNull(PhoneCalls.numberOf(Null))
        assertNull(PhoneCalls.numberOf(Str("mum")))
    }

    @Test fun dialableKeepsTheCountryCode() {
        assertEquals("+493012345", PhoneCalls.dialable("+49 (30) 123-45"))
        assertEquals("+493012345", PhoneCalls.dialable("0049 30 12345"))
        assertEquals("*100#", PhoneCalls.dialable("*100#"))
        assertEquals(PhoneCalls.numberKey("+49 176 1234 5678"), PhoneCalls.numberKey("0176 12345678"))
    }
}
