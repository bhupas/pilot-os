package dev.omalauncher.ui

import android.content.Context
import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

// Keys and gamepads in the launcher's own screens, for DeX and desktop use (from upstream Omalauncher). Compose's
// clickables already take keys' focus once keys are in use, the arrows or Tab (a gamepad's D-pad) move it, and Enter or
// the D-pad's center (a gamepad's A, which Android sends as the center where nothing takes A) presses; Android turns a
// B nothing took into Back. This is the rest: home's tiles, which take taps by their own gestures; pages, panels and
// sheets that keep the keys while they're open; somewhere for an arrow with nothing focused to start; and the ring
// that shows where keys are.

/**
 * A key held on a focused node: it taps as it lifts, or long-presses once as it repeats (held) and then doesn't tap.
 * Only a press seen here counts: the Enter that opened a screen lifts on whatever has focus there.
 */
internal class KeyHold {
    private var down = false
    private var longed = false

    /** A press, or its [repeat] as it's held: whether to long-press now, which only one that [longPresses] does, once. */
    fun press(
        repeat: Int,
        longPresses: Boolean,
    ): Boolean {
        if (repeat == 0) {
            down = true
            longed = false
            return false
        }
        if (!down || longed || !longPresses) return false
        longed = true
        return true
    }

    /** The lift: null if its press wasn't seen here, else whether it taps. */
    fun lift(): Boolean? {
        val ours = down
        down = false
        return if (ours) !longed else null
    }

    /** Focus went: a lift that comes after isn't this node's. */
    fun cancel() {
        down = false
    }
}

/** Keys that tap a focused node: a gamepad's A comes as itself, or as the D-pad's center where nothing takes it. */
private val activateKeys = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar, Key.ButtonA)

/**
 * Lets a keyboard or a gamepad reach something that takes taps by its own gestures, like a home tile: it takes focus
 * once keys are in use (not while touching, like Compose's clickable), so Tab and the arrows move to it. Enter, Space,
 * A or the D-pad's center taps it as the key lifts; holding one, or Menu (a gamepad's Select), long-presses it.
 * [onFocus] follows its focus, for it to show.
 */
@Composable
fun Modifier.keyActivated(
    onTap: (() -> Unit)?,
    onLongPress: (() -> Unit)?,
    onFocus: (Boolean) -> Unit = {},
): Modifier {
    val inputMode = LocalInputModeManager.current
    val hold = remember { KeyHold() }
    return this
        .focusProperties { canFocus = inputMode.inputMode == InputMode.Keyboard }
        .onFocusChanged {
            if (!it.isFocused) hold.cancel()
            onFocus(it.isFocused)
        }.onKeyEvent { e ->
            when {
                e.key in activateKeys ->
                    when (e.type) {
                        KeyEventType.KeyDown -> {
                            if (hold.press(e.nativeKeyEvent.repeatCount, longPresses = onTap != null && onLongPress != null)) onLongPress?.invoke()
                            true
                        }
                        // Without a tap of its own, Enter long-presses it.
                        KeyEventType.KeyUp ->
                            when (hold.lift()) {
                                null -> false
                                true -> true.also { (onTap ?: onLongPress)?.invoke() }
                                false -> true
                            }
                        else -> false
                    }
                e.key == Key.Menu && onLongPress != null -> {
                    if (e.type == KeyEventType.KeyUp) onLongPress()
                    true
                }
                else -> false
            }
        }.focusable()
}

/**
 * For something that covers home in its window, like a full-screen page or an open folder, or a sheet in its own:
 * keys' focus goes into it as it appears, while keys are in use (a touch shouldn't focus a text field in it, raising
 * the keyboard), and stays in it, so the arrows can't reach what's behind. It starts on its first node, unless
 * something in it took focus by itself already. An arrow with nothing focused in the window, as after a tap, starts
 * there again ([keysStartAgain]), back where it was in it. When one over it closes, like a sheet, keys go back into
 * the newest one left on the same screen that keeps them.
 *
 * The app list only wants the last: it opens from the bar, which keeps focus to type in, and the bar is outside it,
 * so [enters] and [traps] are false there.
 */
@Composable
fun Modifier.holdsKeys(
    enters: Boolean = true,
    traps: Boolean = true,
): Modifier {
    val inputMode = LocalInputModeManager.current
    val view = LocalView.current
    // The activity, as a popup's content has it too: a sheet closing gives keys back on its own screen only.
    val screen = LocalContext.current
    val window = LocalWindowInfo.current
    val entry = remember { FocusRequester() }
    val holder = remember(view, screen, traps) { KeyHolder(view, screen, entry, traps) }
    DisposableEffect(holder) {
        holders += holder
        onDispose {
            val newest = holders.lastOrNull() === holder
            holders -= holder
            // What's under it gets the keys back: a page gone from the window leaves nothing focused, and a sheet's
            // own window gives focus back to none in particular. Not the app list: the bar may have them, to type in.
            val under = holders.lastOrNull { it.screen === holder.screen && it.traps }
            if (newest && under != null && keysInUse && inputMode.inputMode == InputMode.Keyboard) under.view.post { under.enter() }
        }
    }
    LaunchedEffect(holder) {
        if (!enters) return@LaunchedEffect
        // A new window, like a sheet's, knows whether keys are in use once it has focus.
        snapshotFlow { window.isWindowFocused }.first { it }
        if (!keysInUse || inputMode.inputMode != InputMode.Keyboard) return@LaunchedEffect
        // Content that isn't laid out yet takes it a frame later.
        if (!holder.enter()) withFrameNanos {}.also { holder.enter() }
    }
    return focusRequester(entry)
        .onFocusChanged { holder.focused = it.hasFocus }
        .focusProperties {
            onExit = {
                // Only the keys' moves stay in: focus asked for elsewhere, like a text field tapped behind it, goes.
                if (traps && requestedFocusDirection in keyMoves) cancelFocusChange() else entry.saveFocusedChild()
            }
        }.focusGroup()
}

/** A [holdsKeys] showing in [view]'s window on [screen], and how keys go into it: back where they were, else at its start. */
private class KeyHolder(
    val view: View,
    val screen: Context,
    private val entry: FocusRequester,
    val traps: Boolean,
) {
    var focused = false

    /** Whether keys are in it now; where they are in it already, they stay. */
    fun enter(): Boolean = focused || entry.restoreFocusedChild() || entry.requestFocus()
}

/** The [holdsKeys] showing, newest last. */
private val holders = mutableListOf<KeyHolder>()

/**
 * Whether the last press on home was a key's, not a finger's or the mouse's (MainActivity says which). Compose goes by
 * Android's touch mode, which a mouse's click leaves too, in DeX: a page or a sheet a click opened would start with the
 * ring on its first node.
 */
var keysInUse = false

/**
 * A key that moves focus, with nothing [focused] in [window], has nowhere to move from, as after a tap: it starts in
 * the newest [holdsKeys] there. So does one with focus left behind one that keeps the keys, as when a tap opened it.
 * Whether one took it.
 */
fun keysStartAgain(
    window: View,
    focused: Boolean,
): Boolean {
    val holder = holders.lastOrNull { it.view.rootView === window.rootView } ?: return false
    return (!focused || holder.traps && !holder.focused) && holder.enter()
}

/**
 * For a one-line text field, like settings' search: Up and Down move keys' focus on, where there's something that way,
 * rather than the cursor to the start or the end, so keys don't get stuck in it on their way down a page.
 */
@Composable
fun Modifier.leavesUpDown(): Modifier {
    val focusManager = LocalFocusManager.current
    return onPreviewKeyEvent { e ->
        val direction =
            when (e.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                else -> return@onPreviewKeyEvent false
            }
        e.type == KeyEventType.KeyDown && focusManager.moveFocus(direction)
    }
}

/** Whether [keyCode] moves keys' focus: the arrows (a gamepad's D-pad), and Tab. */
fun movesFocus(keyCode: Int) = keyCode in arrowKeys || keyCode == KeyEvent.KEYCODE_TAB

private val arrowKeys = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

private val keyMoves = setOf(FocusDirection.Up, FocusDirection.Down, FocusDirection.Left, FocusDirection.Right, FocusDirection.Next, FocusDirection.Previous)

/**
 * Where keys are: a ring in the accent, and a line of the background inside it, so it stays apart from what it rings,
 * even a button filled with the accent. What it rings is cut to a shape the ring can't know (a 16dp corner, a circle,
 * a 28dp card), so it's rounded as much as a pill, at most as a card's corner: that stays whole inside every one.
 */
fun DrawScope.drawKeyFocus() {
    val ring = 3.dp.toPx()
    val gap = 2.dp.toPx()
    val edge = 1.dp.toPx()
    val outer = minOf(size.minDimension / 2, 28.dp.toPx())
    // Strokes are drawn on their middle line: each is a rounded rect inset by that much, its corner inset with it.
    fun line(
        inset: Float,
        width: Float,
        color: Color,
    ) {
        val r = (outer - inset).coerceAtLeast(0f)
        drawRoundRect(color, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), CornerRadius(r), style = Stroke(width))
    }
    line(edge + ring / 2, ring, Palette.accent)
    line(edge + ring + gap / 2, gap, Palette.background)
}
