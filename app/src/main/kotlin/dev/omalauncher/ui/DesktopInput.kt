package dev.omalauncher.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/**
 * A mouse in the launcher's own screens (DeX, a tablet's trackpad): what a finger does by holding, a right-click
 * does, as on a desktop. The launcher's menus (an app's, a widget's, a file's) and arranging home all open on a
 * long press, so a right-click becomes one: a press held just past the long-press timeout, at the same place.
 * Linux windows aren't the launcher's screens: they get the real right button.
 */
class RightClickAsLongPress(
    /** The activity's own dispatch, past this filter. */
    private val dispatch: (MotionEvent) -> Boolean,
) {
    private val main = Handler(Looper.getMainLooper())

    /** A right-click is being played as a long press; the real button's events are dropped until it ends. */
    private var playing = false

    /** Handles [event] if it's a right-click's; false lets it through. */
    fun onTouch(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.buttonState and MotionEvent.BUTTON_SECONDARY != 0) {
            if (!playing) play(event.x, event.y)
            return true
        }
        // The rest of the real right-click (moves, the release) while the press plays: Compose saw no down for it.
        return playing
    }

    /** Drops the right button's own press and release, which DeX would otherwise turn into Back. */
    fun onGeneric(event: MotionEvent): Boolean {
        val button = event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS || event.actionMasked == MotionEvent.ACTION_BUTTON_RELEASE
        return button && event.isFromSource(InputDevice.SOURCE_MOUSE) && event.actionButton == MotionEvent.BUTTON_SECONDARY
    }

    private fun play(
        x: Float,
        y: Float,
    ) {
        playing = true
        val downTime = SystemClock.uptimeMillis()
        send(MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0))
        main.postDelayed({
            send(MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0))
            playing = false
        }, ViewConfiguration.getLongPressTimeout() + HOLD_PAST_TIMEOUT_MS)
    }

    private fun send(event: MotionEvent) {
        // Touch, as a finger's press would be: that's what the long-press detectors time.
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            dispatch(event)
        } finally {
            event.recycle()
        }
    }

    private companion object {
        const val HOLD_PAST_TIMEOUT_MS = 80L
    }
}

/** Esc on a hardware keyboard closes what's open, as Back does: panels, the drawer, a file's menu. */
fun isEscapeUp(event: KeyEvent) = event.keyCode == KeyEvent.KEYCODE_ESCAPE && event.action == KeyEvent.ACTION_UP

fun isEscape(event: KeyEvent) = event.keyCode == KeyEvent.KEYCODE_ESCAPE

/**
 * Scrolling the launcher's own screens with keys, as on a desktop: Page Up and Page Down by most of a screen, the
 * arrows by a wheel notch, Home and End all the way. Played as mouse-wheel turns under the pointer (or mid-screen
 * before the mouse moved), so whatever list is there scrolls, as it would under the wheel, and nothing else needs
 * to know about keys. Not while a text field has focus: there the keys move the cursor.
 */
class KeyboardScroll(
    /** The activity's own generic-motion dispatch, past its filters. */
    private val dispatch: (MotionEvent) -> Boolean,
) {
    private var x = Float.NaN
    private var y = Float.NaN

    /** Follows the mouse, so the keys scroll what's under it. */
    fun track(event: MotionEvent) {
        val hover = event.actionMasked == MotionEvent.ACTION_HOVER_MOVE || event.actionMasked == MotionEvent.ACTION_HOVER_ENTER
        if (hover && event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            x = event.x
            y = event.y
        }
    }

    /** Scrolls for a scrolling key; true if [event] was one, its release included. */
    fun onKey(
        event: KeyEvent,
        root: View,
    ): Boolean {
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
        if (root.findFocus()?.onCheckIsTextEditor() == true) return false
        val step = ViewConfiguration.get(root.context).scaledVerticalScrollFactor.takeIf { it > 0f } ?: return false
        // AXIS_VSCROLL is positive toward the top, as a wheel turned away.
        val notches =
            when (event.keyCode) {
                KeyEvent.KEYCODE_PAGE_DOWN -> -root.height * PAGE / step
                KeyEvent.KEYCODE_PAGE_UP -> root.height * PAGE / step
                KeyEvent.KEYCODE_DPAD_DOWN -> -1f
                KeyEvent.KEYCODE_DPAD_UP -> 1f
                KeyEvent.KEYCODE_MOVE_END -> -ALL
                KeyEvent.KEYCODE_MOVE_HOME -> ALL
                else -> return false
            }
        if (event.action == KeyEvent.ACTION_DOWN) scroll(root, notches)
        return true
    }

    private fun scroll(
        root: View,
        notches: Float,
    ) {
        val px = if (x.isNaN()) root.width / 2f else x
        val py = if (y.isNaN()) root.height / 2f else y
        val props =
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            }
        val coords =
            MotionEvent.PointerCoords().apply {
                this.x = px
                this.y = py
                setAxisValue(MotionEvent.AXIS_VSCROLL, notches)
            }
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        try {
            dispatch(event)
        } finally {
            event.recycle()
        }
    }

    private companion object {
        /** Page Up and Down move this much of the screen, leaving a little in view to read on from. */
        const val PAGE = 0.85f

        /** Home and End: more than any list holds. */
        const val ALL = 400f
    }
}
