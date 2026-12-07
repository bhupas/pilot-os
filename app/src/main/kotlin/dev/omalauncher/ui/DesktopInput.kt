package dev.omalauncher.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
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
