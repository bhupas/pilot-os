package dev.omalauncher.wayland

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class ViewportTest {
    @Test fun noSourceShowsTheWholeBuffer() {
        assertArrayEquals(intArrayOf(0, 0, 1620, 3270), viewportSource(null, 1, 1620, 3270))
    }

    @Test fun sourceIsInSurfaceUnitsSoItScalesToBufferPixels() {
        assertArrayEquals(intArrayOf(30, 60, 300, 600), viewportSource(floatArrayOf(10f, 20f, 100f, 200f), 3, 1620, 3270))
    }

    @Test fun aSourcePastTheBufferIsClampedToIt() {
        assertArrayEquals(intArrayOf(100, 0, 100, 50), viewportSource(floatArrayOf(100f, 0f, 500f, 500f), 1, 200, 50))
        assertArrayEquals(intArrayOf(199, 49, 1, 1), viewportSource(floatArrayOf(900f, 900f, 10f, 10f), 1, 200, 50))
    }
}
