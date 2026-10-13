package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Test

class AppWidgetsTest {
    /** Cells of 100 px with 10 px gaps: one cell is 90 px long, two 190. */
    @Test fun cellsForFitsTheGaps() {
        assertEquals(1, cellsFor(0, 90, 190))
        assertEquals(1, cellsFor(90, 90, 190))
        assertEquals(2, cellsFor(91, 90, 190))
        assertEquals(2, cellsFor(190, 90, 190))
        assertEquals(3, cellsFor(191, 90, 190))
    }
}
