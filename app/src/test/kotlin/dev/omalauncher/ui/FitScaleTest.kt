package dev.omalauncher.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FitScaleTest {
    @Test fun keepsTheScreensScaleWhenTheAppFits() {
        assertEquals(3, fitScale(3, 1080, 2316, 0, 0))
        assertEquals(3, fitScale(3, 1080, 2316, 360, 270))
    }

    @Test fun drawsLowerWhenTheAppIsWiderThanTheScreen() {
        // VS Code on a phone: 400 logical pixels at least, 360 at scale 3.
        assertEquals(2, fitScale(3, 1080, 2316, 400, 270))
        assertEquals(1, fitScale(3, 1080, 2316, 600, 270))
    }

    @Test fun neverBelowOne() {
        assertEquals(1, fitScale(2, 300, 300, 400, 400))
    }
}
