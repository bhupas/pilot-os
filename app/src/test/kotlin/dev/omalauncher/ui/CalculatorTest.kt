package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalculatorTest {
    private fun eval(s: String) = Calculator.evaluate(s)

    @Test fun typedOperators() {
        assertEquals(756.0, eval("42 x 18")!!, 0.0)
        assertEquals(756.0, eval("42*18")!!, 0.0)
        assertEquals(756.0, eval("42 × 18")!!, 0.0)
        assertEquals(240.0, eval("1920 ÷ 8")!!, 0.0)
        assertEquals(2.5, eval("10/4")!!, 0.0)
    }

    @Test fun precedenceAndBrackets() {
        assertEquals(14.0, eval("2+3*4")!!, 0.0)
        assertEquals(14.0, eval("(3+4)*2")!!, 0.0)
        assertEquals(1024.0, eval("2^10")!!, 0.0)
        assertEquals(-4.0, eval("-2^2")!!, 0.0)
        assertEquals(512.0, eval("2^3^2")!!, 0.0)
        assertEquals(-1.0, eval("2 - 3")!!, 0.0)
    }

    @Test fun percent() {
        assertEquals(0.5, eval("50%")!!, 0.0)
        assertEquals(12.0, eval("15% * 80")!!, 1e-12)
    }

    @Test fun wordsAndNumbersAreNotSums() {
        assertFalse(Calculator.isSum("firefox"))
        assertFalse(Calculator.isSum("42"))
        assertFalse(Calculator.isSum("-5"))
        assertFalse(Calculator.isSum("x"))
        assertFalse(Calculator.isSum("max 4"))
        assertTrue(Calculator.isSum("4 + 4"))
    }

    @Test fun noAnswer() {
        assertNull(eval("1/0"))
        assertNull(eval("4+"))
        assertNull(eval("(1+2"))
        assertNull(eval("1.2.3+1"))
    }

    @Test fun format() {
        assertEquals("756", Calculator.format(756.0))
        assertEquals("2.5", Calculator.format(2.5))
        assertEquals("0.3", Calculator.format(0.1 + 0.2))
        assertEquals("0.3333333333", Calculator.format(1.0 / 3))
        assertEquals("1e+20", Calculator.format(1e20))
        assertEquals("0", Calculator.format(-0.0))
        // A whole part longer than ten digits keeps every one.
        assertEquals("12193230605", Calculator.format(123457.0 * 98765))
    }

    @Test fun pretty() {
        assertEquals("42 × 18", Calculator.pretty("42x18"))
        assertEquals("(3 + 4) × 2", Calculator.pretty("(3+4)*2"))
        assertEquals("5 - 3", Calculator.pretty("5-3"))
        assertEquals("1920 ÷ 8", Calculator.pretty("1920/8"))
    }
}
