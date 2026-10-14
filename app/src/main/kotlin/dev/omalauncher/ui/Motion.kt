package dev.omalauncher.ui

import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.CompositionLocalProvider
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import androidx.compose.ui.layout.layout
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pilot OS's motion: one set of durations, easings and springs for everything that moves, so opening, closing and
 * pressing feel alike on home, in search, sheets, dialogs and the chat (../docs/DESIGN_SYSTEM.md). Material 3
 * Expressive's: springs for what moves, short tweens for what fades. Leaving is quicker than arriving.
 */
internal object Motion {
    /** A fade or a color change. */
    const val SHORT = 150

    /** Something arriving: a sheet, a dialog, a panel. */
    const val MEDIUM = 260

    /** Something leaving. */
    const val EXIT = 200

    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    fun <T> enter(): FiniteAnimationSpec<T> = tween(MEDIUM, easing = EmphasizedDecelerate)

    fun <T> exit(): FiniteAnimationSpec<T> = tween(EXIT, easing = EmphasizedAccelerate)

    fun <T> fade(): FiniteAnimationSpec<T> = tween(SHORT)

    /** Positions and sizes: settles with the slightest overshoot. */
    fun <T> spatial(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = 380f)

    /** Small, quick moves: a press, a toggle's knob. */
    fun <T> fastSpatial(): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = 1400f)
}

/**
 * A full-screen page (settings, the store, a mini app) arriving over home and leaving it, as all of Pilot OS's pages
 * do: it fades in, rising a little and growing from just under its size, and leaves the same way, quicker.
 */
@Composable
internal fun PageTransition(
    visible: Boolean,
    /** The page's name in Back's order ([BackSwipe.target]), so it follows a predictive back swipe. */
    back: String? = null,
    content: @Composable () -> Unit,
) = AnimatedVisibility(visible, enter = PageEnter, exit = PageExit, label = "page") {
    // A page covers the bar: its sheets rise from the bottom rather than standing on it.
    Box(Modifier.backSwipe(back, this)) { CompositionLocalProvider(LocalSheetDock provides null) { content() } }
}

/** [PageTransition] for a page shown while [value] isn't null: the last value stays on screen while the page leaves. */
@Composable
internal fun <T : Any> PageTransitionFor(
    value: T?,
    back: String? = null,
    enter: EnterTransition = PageEnter,
    exit: ExitTransition = PageExit,
    content: @Composable (T) -> Unit,
) {
    val last = remember { arrayOfNulls<Any>(1) }
    if (value != null) last[0] = value
    AnimatedVisibility(value != null, enter = enter, exit = exit, label = "page") {
        Box(Modifier.backSwipe(back, this)) {
            CompositionLocalProvider(LocalSheetDock provides null) {
                @Suppress("UNCHECKED_CAST")
                (last[0] as T?)?.let { content(it) }
            }
        }
    }
}

/**
 * A predictive back swipe going on (Android 14 and newer): how far it has come, 0 to 1, from which edge, and the page
 * it would close, by its name in Back's order. That page shrinks and leans away from the edge as the system's own
 * pages do, springs back if the swipe is let go of, and leaves from where it got to if it's finished.
 */
internal object BackSwipe {
    var target by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(0f)
    var fromLeft by mutableStateOf(true)
}

/** Follows [BackSwipe] while it's on the page named [back]; once the page is leaving, it stays as the swipe left it. */
@Composable
private fun Modifier.backSwipe(
    back: String?,
    scope: AnimatedVisibilityScope,
): Modifier {
    if (back == null) return this
    // Progress and side, as last drawn: plain values, written while drawing.
    val held = remember { floatArrayOf(0f, 1f) }
    return graphicsLayer {
        if (scope.transition.targetState != EnterExitState.PostExit) {
            held[0] = if (BackSwipe.target == back) BackSwipe.progress else 0f
            held[1] = if (BackSwipe.fromLeft) 1f else -1f
        }
        val p = held[0]
        if (p > 0f) {
            scaleX = 1f - BACK_SHRINK * p
            scaleY = scaleX
            translationX = held[1] * p * (size.width / 20f - 8.dp.toPx()).coerceAtLeast(0f)
            shape = RoundedCornerShape(BACK_CORNER * p)
            clip = true
        }
    }
}

private const val BACK_SHRINK = 0.1f
private val BACK_CORNER = 32.dp

private val PageEnter get() = fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.94f) + slideInVertically(Motion.enter()) { it / 24 }
private val PageExit get() = fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.96f)

/**
 * How things rise out of the bar's card, the one motion for all of them (the app list, the sheets on home): the spring
 * they open with, the one they close with, and [riseFromBar], the slide out from behind the bar.
 */
internal object BarRise {
    fun <T> open(): SpringSpec<T> = spring(dampingRatio = 0.85f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)

    fun <T> close(): SpringSpec<T> = spring(stiffness = 700f)
}

/**
 * Comes up out of the bar's card as [progress] goes from 0 to 1: slid down by what's left to come, and cut off at its
 * own bottom (where the bar's top is), so it comes from behind the bar with its rounded top whole.
 */
internal fun Modifier.riseFromBar(progress: () -> Float): Modifier =
    // Placed, not just drawn, lower: glass inside samples the wallpaper where it really is, as it moves.
    layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        layout(p.width, p.height) { p.place(0, ((1f - progress().coerceIn(0f, 1f)) * p.height).roundToInt()) }
    }.drawWithContent {
        val left = (1f - progress().coerceIn(0f, 1f)) * size.height
        clipRect(bottom = size.height - left + 1.dp.toPx()) { this@drawWithContent.drawContent() }
    }

/** How small a pressed tile or button gets: enough to feel it go down, not to look like it moved. */
private const val PRESSED_SCALE = 0.96f

/** Shrinks a little while [interaction] is pressed and springs back on release: the press state of tiles, cards and buttons. */
@Composable
internal fun Modifier.pressScale(
    interaction: InteractionSource,
    to: Float = PRESSED_SCALE,
): Modifier = pressScale(interaction.collectIsPressedAsState().value, to)

/**
 * [pressScale] for taps handled by hand (detectTapGestures' onPress sets [pressed]). Big things, like a wide widget,
 * shrink less ([to]), so they don't look like they moved.
 */
@Composable
internal fun Modifier.pressScale(
    pressed: Boolean,
    to: Float = PRESSED_SCALE,
): Modifier {
    val scale by animateFloatAsState(if (pressed) to else 1f, Motion.fastSpatial(), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Comes in once, when first composed: fades in, growing from [from] and rising by [rise], as sheets and dialogs arrive. */
@Composable
internal fun Modifier.entrance(
    from: Float = 0.94f,
    rise: Dp = 0.dp,
): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, Motion.enter()) }
    return graphicsLayer {
        val p = progress.value
        alpha = p
        scaleX = from + (1f - from) * p
        scaleY = scaleX
        translationY = (1f - p) * rise.toPx()
    }
}

/**
 * Pilot OS's haptics: a few named moments, each a light system effect, so a touch is answered the same way
 * everywhere and the phone never buzzes for nothing. Android plays them as the user's touch-feedback setting says;
 * an effect older Android lacks falls back to a near one, and a phone without a vibrator ignores them.
 */
internal class Haptics(
    private val view: View,
) {
    /** Something opens: an app, a result, a mini app. */
    fun open() = perform(HapticFeedbackConstants.CONTEXT_CLICK)

    /** A small step: a glance page, a tab. */
    fun tick() = perform(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK, small = true)

    /** Something worked: added, made, copied, sent. */
    fun confirm() = perform(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CONTEXT_CLICK)

    /** Something stopped or was taken away. */
    fun reject() = perform(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)

    /** A switch turned [on] or off. */
    fun toggle(on: Boolean) =
        perform(
            when {
                Build.VERSION.SDK_INT < 34 -> HapticFeedbackConstants.CLOCK_TICK
                on -> HapticFeedbackConstants.TOGGLE_ON
                else -> HapticFeedbackConstants.TOGGLE_OFF
            },
            small = true,
        )

    /** Something dragged was let go where it now stays. */
    fun drop() = perform(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_END else HapticFeedbackConstants.CONTEXT_CLICK)

    /** Plays [effect] if settings › gestures › haptics allow it: [small] steps only at Full. */
    private fun perform(
        effect: Int,
        small: Boolean = false,
    ) {
        // Two moments at once (the bar focused as the app list opens) answer once.
        val now = SystemClock.uptimeMillis()
        if (!allowed(small) || now - lastAt < TOGETHER_MS) return
        lastAt = now
        view.performHapticFeedback(effect)
    }

    companion object {
        private const val TOGETHER_MS = 120
        private var lastAt = 0L

        /** Whether a haptic plays now: none when off, [small] ones only at full. */
        fun allowed(small: Boolean) =
            when (LauncherStyle.haptics) {
                HapticLevel.Off -> false
                HapticLevel.Subtle -> !small
                HapticLevel.Full -> true
            }
    }
}

/**
 * Compose's own haptics (long presses, the A–Z strip, a dragged tile turning the page) through the same setting:
 * a long press is a moment that matters, the rest are small steps.
 */
internal class SettingHapticFeedback(
    private val system: HapticFeedback,
) : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        if (Haptics.allowed(small = hapticFeedbackType != HapticFeedbackType.LongPress)) system.performHapticFeedback(hapticFeedbackType)
    }
}

@Composable
internal fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}
