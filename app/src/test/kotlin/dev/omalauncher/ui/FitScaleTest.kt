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
    }

    @Test fun oneStepDownAtMost() {
        // Too wide even at 2: still 2, drawn a little smaller, rather than too small to touch at 1.
        assertEquals(2, fitScale(3, 1080, 2316, 600, 270))
        // GNOME Calculator (616 tall) above the keyboard, and in landscape.
        assertEquals(2, fitScale(3, 1080, 1200, 480, 616))
        assertEquals(2, fitScale(3, 2316, 954, 480, 616))
    }

    @Test fun neverBelowOne() {
        assertEquals(1, fitScale(2, 300, 300, 400, 400))
    }
}
