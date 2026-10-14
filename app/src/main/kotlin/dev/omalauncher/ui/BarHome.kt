package dev.omalauncher.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.sp
import dev.omalauncher.Runtime
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

/**
 * Home with only Linux's terminal (or the clock in its place, see [HomeHero]) on the wallpaper, and the bar
 * DesktopScreen draws below: every app, contact and answer is a few letters away. A tap starts typing, a swipe up opens the app list and a long press
 * does what settings › gestures says, as on the pages.
 */
@Composable
internal fun BarHome(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
) {
    // Near the middle of the screen, or low above the glance card; the rest is left to the wallpaper.
    Column(modifier.fillMaxSize().homeGestures(state).padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val low = LauncherStyle.heroLow
        // Near the middle, a little above it.
        Spacer(Modifier.weight(0.7f))
        if (!low) HomeHero(runtime, state, 96.sp, 240.dp)
        Spacer(Modifier.weight(1f))
        if (low) HomeHero(runtime, state, 96.sp, 240.dp, Modifier.padding(bottom = 12.dp))
    }
}

/**
 * Home's gestures where there are no pages to take them: a tap starts typing, a swipe up opens the app list, and a
 * double tap or long press does what settings › gestures says.
 */
@Composable
internal fun Modifier.homeGestures(state: LauncherState): Modifier {
    val haptics = LocalHapticFeedback.current
    val context = androidx.compose.ui.platform.LocalContext.current
    // Without a double tap set, a tap types at once rather than after the wait for a second one.
    val doubleTap = LauncherStyle.doubleTap != Gesture.None
    return pointerInput(state, doubleTap) {
        detectTapGestures(
            onTap = { state.promptRequest = PromptRequest.Type },
            onDoubleTap = if (doubleTap) ({ state.perform(LauncherStyle.doubleTap, context) }) else null,
            onLongPress = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                state.perform(LauncherStyle.longPress, context)
            },
        )
    }.draggable(
        orientation = Orientation.Vertical,
        state = rememberDraggableState { dy -> state.dragBy(-dy / state.heightPx) },
        onDragStopped = { velocity -> state.release(velocity, context) },
    )
}
