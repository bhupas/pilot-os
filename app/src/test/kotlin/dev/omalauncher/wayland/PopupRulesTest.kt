package dev.omalauncher.wayland

import android.view.PointerIcon
import org.junit.Assert.assertEquals
import org.junit.Test

class PopupRulesTest {
    private val window = Geometry(0, 0, 800, 600)

    /** A 200x300 menu below a button at (x, y), 100x30, as GTK and Qt ask: bottom-left anchor, growing down-right. */
    private fun menu(
        x: Int,
        y: Int,
        constraints: Int = PopupRules.FLIP_X or PopupRules.FLIP_Y or PopupRules.SLIDE_X or PopupRules.SLIDE_Y,
    ) = PopupRules(Geometry(x, y, 100, 30), 200, 300, anchor = 6, gravity = 8, constraints = constraints)

    @Test
    fun opensBelowWhereThereIsRoom() = assertEquals(Geometry(10, 40, 200, 300), menu(10, 10).place(window))

    @Test
    fun opensUpwardNearTheBottom() = assertEquals(Geometry(10, 200, 200, 300), menu(10, 500).place(window))

    @Test
    fun slidesBackFromTheRightEdge() = assertEquals(Geometry(600, 40, 200, 300), menu(750, 10).place(window))

    @Test
    fun staysPutWhenTheAppAllowsNothing() = assertEquals(Geometry(10, 530, 200, 300), menu(10, 500, constraints = 0).place(window))

    @Test
    fun withoutBoundsItIsWhereTheRulesSay() = assertEquals(Geometry(10, 530, 200, 300), menu(10, 500).place(null))

    @Test
    fun submenuFlipsToTheLeft() {
        // A submenu beside its item at the right edge: anchored top-right, growing down-right.
        val sub = PopupRules(Geometry(700, 100, 100, 30), 150, 200, anchor = 7, gravity = 8, constraints = PopupRules.FLIP_X)
        assertEquals(Geometry(550, 100, 150, 200), sub.place(window))
    }

    @Test
    fun resizesWhenNothingElseFits() {
        val tall = PopupRules(Geometry(10, 10, 100, 30), 200, 900, anchor = 6, gravity = 8, constraints = PopupRules.RESIZE_Y)
        assertEquals(Geometry(10, 40, 200, 560), tall.place(window))
    }

    @Test
    fun cursorShapesBecomeAndroidPointers() {
        assertEquals(PointerIcon.TYPE_TEXT, CursorShapes.icon(9))
        assertEquals(PointerIcon.TYPE_HAND, CursorShapes.icon(4))
        assertEquals(PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW, CursorShapes.icon(26))
        assertEquals(PointerIcon.TYPE_ARROW, CursorShapes.icon(1))
        assertEquals(PointerIcon.TYPE_ARROW, CursorShapes.icon(999))
    }
}
