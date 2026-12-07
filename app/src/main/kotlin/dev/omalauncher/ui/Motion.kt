package dev.omalauncher.ui

import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.CompositionLocalProvider
import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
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
import androidx.compose.animation.slideInHorizontally
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import androidx.compose.ui.layout.layout
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

    /** Positions and sizes as something goes back where it came from: quicker than [spatial], with no overshoot. */
    fun <T> spatialExit(): SpringSpec<T> = spring(stiffness = 700f)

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
) = PageTransitionFor(Unit.takeIf { visible }, back) { content() }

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
    // Opened again while it was still leaving a back swipe: whole again.
    LaunchedEffect(value != null) { if (value != null && BackSwipe.target == back && !BackSwipe.swiping) BackSwipe.reset() }
    AnimatedVisibility(value != null, enter = enter, exit = exit, label = "page") {
        // Keys go into it as it opens and stay in it, rather than reaching home behind it.
        Box(Modifier.backSwipe(back).holdsKeys()) {
            // A page covers the bar: its sheets rise from the bottom rather than standing on it.
            CompositionLocalProvider(LocalSheetDock provides null) {
                @Suppress("UNCHECKED_CAST")
                (last[0] as T?)?.let { content(it) }
            }
        }
    }
}

/**
 * Pages within one screen: a top page ([content] of null, settings' list) and pages further in ([page]). One further in
 * comes over the top page from the end, and the top page sinks a little behind it, as home does behind full pages. Back
 * peels it off from where a predictive back swipe on [back] got it to, with the top page already there behind it,
 * coming forward with the finger, as Android's own screens do. The top page is only kept while it shows.
 */
@Composable
internal fun <T : Any> PageSwitch(
    page: T?,
    back: String,
    content: @Composable (T?) -> Unit,
) {
    val front = remember { MutableTransitionState(page != null) }
    front.targetState = page != null
    val last = remember { arrayOfNulls<Any>(1) }
    if (page != null) last[0] = page
    LaunchedEffect(page != null) { if (page != null && BackSwipe.target == back && !BackSwipe.swiping) BackSwipe.reset() }
    // How far the top page has sunk: 1 under a page, 0 on its own; with the finger under a back swipe.
    val depth = remember { Animatable(if (page != null) 1f else 0f) }
    LaunchedEffect(page != null) { depth.animateTo(if (page != null) 1f else 0f, depthMotion()) }
    LaunchedEffect(back) {
        snapshotFlow { if (BackSwipe.swiping && BackSwipe.target == back) 1f - backEased(BackSwipe.progress) else null }.collect { v -> v?.let { depth.snapTo(it) } }
    }
    Box {
        if (page == null || !front.isIdle || BackSwipe.target == back) {
            Box(
                Modifier.graphicsLayer {
                    scaleX = 1f - PAGE_DEPTH * depth.value
                    scaleY = scaleX
                },
            ) { content(null) }
        }
        AnimatedVisibility(front, enter = SubPageEnter, exit = PageExit, label = "page") {
            Box(Modifier.backSwipe(back)) {
                @Suppress("UNCHECKED_CAST")
                (last[0] as T?)?.let { content(it) }
            }
        }
    }
}

/** How much smaller what's behind a page is drawn: home behind full pages, a screen's top page behind its others. */
internal const val PAGE_DEPTH = 0.05f

/**
 * A predictive back swipe going on (Android 14 and newer): how far it has come, 0 to 1, from which edge, and the page
 * it would close, by its name in Back's order. That page shrinks and leans away from the edge as the system's own
 * pages do, springs back if the swipe is let go of, and leaves from where it got to if it's finished.
 */
internal object BackSwipe {
    var target by mutableStateOf<String?>(null)
    var progress by mutableFloatStateOf(0f)
    var fromLeft by mutableStateOf(true)

    /** How far the finger has moved up or down since the swipe began, in px: the page follows it a little. */
    var lift by mutableFloatStateOf(0f)

    /**
     * The finger is on it (or it's springing back): what's behind follows. Let go of for Back, the rest stays as it was
     * until the page has gone, so it leaves from there: cleared at once, the page was drawn whole and square for a
     * frame before it left, a flicker.
     */
    var swiping by mutableStateOf(false)

    fun reset() {
        target = null
        progress = 0f
        lift = 0f
        swiping = false
    }
}

/** The full-screen pages by their names in Back's order: home comes forward as the last of them goes. */
internal val PAGE_NAMES = setOf("settings", "store", "style", "packages", "agents", "permissions", "hidden apps", "licenses", "linux", "shared", "sharing", "mini app")

/** A back swipe's progress as Android's own pages follow it: quick at first, settling as the finger goes further. */
internal fun backEased(progress: Float) = BackEasing.transform(progress.coerceIn(0f, 1f))

private val BackEasing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

/** Follows [BackSwipe] while it's on the page named [back], and holds where it got to as the page leaves after Back. */
@Composable
private fun Modifier.backSwipe(back: String?): Modifier {
    if (back == null) return this
    DisposableEffect(back) { onDispose { if (BackSwipe.target == back && !BackSwipe.swiping) BackSwipe.reset() } }
    return graphicsLayer {
        if (BackSwipe.target != back) return@graphicsLayer
        val p = backEased(BackSwipe.progress)
        if (p > 0f) {
            // As Android's own pages: smaller, leaning away from the edge swiped from, following the finger up or down
            // a little (less the further it goes), its corners rounding as soon as it moves.
            scaleX = 1f - BACK_SHRINK * p
            scaleY = scaleX
            val margin = 8.dp.toPx()
            translationX = (if (BackSwipe.fromLeft) 1f else -1f) * p * (size.width / 20f - margin).coerceAtLeast(0f)
            val lift = BackSwipe.lift
            val reach = (kotlin.math.abs(lift) / (size.height / 2f)).coerceAtMost(1f)
            translationY = kotlin.math.sign(lift) * (1f - (1f - reach) * (1f - reach)) * (size.height / 20f - margin).coerceAtLeast(0f)
            shape = RoundedCornerShape(BACK_CORNER * (p * 4f).coerceAtMost(1f))
            clip = true
        }
    }
}

private const val BACK_SHRINK = 0.1f
private val BACK_CORNER = 32.dp

/**
 * Pages come and go as Android's screens: growing in from a little smaller as they fade in, and shrinking away as they
 * fade out, while home behind moves the other way on the same curve ([depthMotion]). Leaving decelerates too, so after a
 * back swipe the page goes on from where the finger let go of it rather than stopping first; and it's gone quickly.
 */
private val PageEnter get() = fadeIn(tween(PAGE_MS - AXIS_OUT_MS, easing = LinearOutSlowInEasing)) + scaleIn(tween(PAGE_MS, easing = Motion.EmphasizedDecelerate), initialScale = 0.92f)
/** A page further in, over its screen's top page (which sinks behind it): a short step from the end as it fades in. */
internal val SubPageEnter get() = slideInHorizontally(tween(PAGE_MS, easing = Motion.EmphasizedDecelerate)) { it / 14 } + fadeIn(tween(PAGE_MS - AXIS_OUT_MS, easing = LinearOutSlowInEasing))
internal val PageExit get() = fadeOut(tween(PAGE_FADE_OUT_MS, easing = LinearOutSlowInEasing)) + scaleOut(tween(PAGE_MS, easing = Motion.EmphasizedDecelerate), targetScale = 0.9f)

/**
 * Pages further in over a screen (the chat's settings, memory, past chats), [pages] deep with the last on top, moving as
 * [PageSwitch]'s do: one further in comes from the end over the one before, which sinks a little behind it, and Back
 * sends it away shrinking as it fades, the one before coming forward. Nothing shows while [pages] is empty.
 */
@Composable
internal fun <T : Any> PageStack(
    pages: List<T>,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) = AnimatedContent(
    pages,
    modifier,
    transitionSpec = {
        if (targetState.size > initialState.size) {
            SubPageEnter togetherWith scaleOut(depthMotion(), targetScale = 1f - PAGE_DEPTH)
        } else {
            // The page going is drawn over the one coming back.
            (scaleIn(depthMotion(), initialScale = 1f - PAGE_DEPTH) togetherWith PageExit).apply { targetContentZIndex = -1f }
        }
    },
    contentKey = { it.lastOrNull() },
    label = "pages",
) { stack -> stack.lastOrNull()?.let { content(it) } }

/** How long a page takes to come or go, how long the old one takes to fade under a new one, and a page to fade away, in ms. */
private const val PAGE_MS = 300
private const val AXIS_OUT_MS = 90
private const val PAGE_FADE_OUT_MS = 180

/** Home's depth behind pages, as they come and go: their own curve and time, and no overshoot. */
internal fun <T> depthMotion(): FiniteAnimationSpec<T> = tween(PAGE_MS, easing = Motion.EmphasizedDecelerate)

/**
 * How things rise out of the bar's card, the one motion for all of them (the app list, the sheets on home): the spring
 * they open with, the one they close with, and [riseFromBar], the slide out from behind the bar.
 */
internal object BarRise {
    fun <T> open(): SpringSpec<T> = spring(dampingRatio = 0.85f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)

    fun <T> close(): SpringSpec<T> = spring(stiffness = 700f)

    /** How much narrower each side a card is while it's still a card stacked behind the bar's ([stackedOnBar]). */
    val STACK_INSET = 10.dp

    /** Behind the bar until this much of the way up, joining it over the rest. */
    private const val JOIN_FROM = 0.55f

    /** How far a card [progress] of the way up has joined the bar's: 0 stacked behind it, 1 one card with it. */
    fun join(progress: Float) = ((progress - JOIN_FROM) / (1f - JOIN_FROM)).coerceIn(0f, 1f)

    /** Joining, first it widens to the bar's width... */
    fun widened(progress: Float) = (join(progress) * 2).coerceAtMost(1f)

    /** ...then the corners where the two meet square: together, the squared corners stood out past the narrower card. */
    fun squared(progress: Float) = (join(progress) * 2 - 1).coerceAtLeast(0f)
}

/** Narrower by [BarRise.STACK_INSET] each side while stacked behind the bar, its full width once it has joined it. */
internal fun Modifier.stackedOnBar(progress: () -> Float): Modifier =
    layout { measurable, constraints ->
        val inset = (BarRise.STACK_INSET.toPx() * (1f - BarRise.widened(progress()))).roundToInt()
        val p = measurable.measure(constraints.offset(horizontal = -2 * inset))
        layout(p.width + 2 * inset, p.height) { p.place(inset, 0) }
    }

/**
 * Comes up out of the bar's card as [progress] goes from 0 to 1: slid down by what's left to come, and cut off at its
 * own bottom (where the bar's top is), [foot] below it for what reaches behind the bar, so it comes from behind the bar
 * with its rounded top whole.
 */
internal fun Modifier.riseFromBar(
    foot: Dp = 0.dp,
    progress: () -> Float,
): Modifier =
    // Placed, not just drawn, lower: glass inside samples the wallpaper where it really is, as it moves.
    layout { measurable, constraints ->
        val p = measurable.measure(constraints)
        layout(p.width, p.height) { p.place(0, ((1f - progress().coerceIn(0f, 1f)) * p.height).roundToInt()) }
    }.drawWithContent {
        val left = (1f - progress().coerceIn(0f, 1f)) * size.height
        clipRect(bottom = size.height - left + 1.dp.toPx() + foot.toPx()) { this@drawWithContent.drawContent() }
    }

/** How much bigger something gets at the height of a [pop]. */
internal const val POP = 0.08f

/**
 * A short pop, out and back with a little give, as a folder does taking an app in: from wherever it is, this goes out
 * to about 1 and settles at 0. Scale by `1 + POP * value`.
 */
internal suspend fun Animatable<Float, AnimationVector1D>.pop() = animateTo(0f, spring(dampingRatio = 0.4f, stiffness = 600f), initialVelocity = 40f)

/** [pop]s each time [count] grows: a folder taking an app in. */
@Composable
internal fun Modifier.popOnGrowth(count: Int): Modifier {
    val seen = remember { intArrayOf(count) }
    val bump = remember { Animatable(0f) }
    LaunchedEffect(count) {
        val grew = count > seen[0]
        seen[0] = count
        if (grew) bump.pop()
    }
    return graphicsLayer {
        scaleX = 1f + POP * bump.value
        scaleY = scaleX
    }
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

/** How far a pressed row or pill gives, whatever its size: a wide row as much as a small pill, never more than [PRESSED_SCALE]. */
private val PRESS_GIVE = 5.dp

/** [pressScale] by a few dp rather than a fraction, for things of any size (a mini app's rows, cards and pills). */
@Composable
internal fun Modifier.pressGive(interaction: InteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val p by animateFloatAsState(if (pressed) 1f else 0f, Motion.fastSpatial(), label = "press")
    return graphicsLayer {
        val scale = 1f - p * (PRESS_GIVE.toPx() / size.maxDimension.coerceAtLeast(1f)).coerceAtMost(1f - PRESSED_SCALE)
        scaleX = scale
        scaleY = scale
    }
}

/**
 * What a press looks like on everything that can be tapped: Material 3's state layer, the foreground laid over it
 * faintly, quick to come and slow to go, and held long enough that a quick tap still shows. It replaces Compose's flat
 * grey flash. [radius] rounds it where the pressed thing isn't clipped to its shape (a mini app's pill).
 */
internal class StateLayer(
    private val radius: Dp = 0.dp,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = StateLayerNode(interactionSource, radius)

    override fun equals(other: Any?) = other is StateLayer && other.radius == radius

    override fun hashCode() = radius.hashCode()
}

private class StateLayerNode(
    private val source: InteractionSource,
    private val radius: Dp,
) : Modifier.Node(),
    DrawModifierNode {
    private val alpha = Animatable(0f)

    /** Keys' focus is here, as a keyboard or a gamepad moves it (KeyFocus.kt): ringed, so they can see where it is. */
    private var keyFocused = false

    override fun onAttach() {
        coroutineScope.launch {
            var pressed = 0
            var focused = 0
            var hovered = 0
            var shownAt = 0L
            var change: Job? = null
            source.interactions.collect { i ->
                when (i) {
                    is PressInteraction.Press -> pressed++
                    is PressInteraction.Release, is PressInteraction.Cancel -> pressed = (pressed - 1).coerceAtLeast(0)
                    is FocusInteraction.Focus -> focused++
                    is FocusInteraction.Unfocus -> focused = (focused - 1).coerceAtLeast(0)
                    is HoverInteraction.Enter -> hovered++
                    is HoverInteraction.Exit -> hovered = (hovered - 1).coerceAtLeast(0)
                }
                if (keyFocused != focused > 0) {
                    keyFocused = focused > 0
                    invalidateDraw()
                }
                val target =
                    when {
                        pressed > 0 -> PRESSED_LAYER
                        focused > 0 -> FOCUSED_LAYER
                        hovered > 0 -> HOVERED_LAYER
                        else -> 0f
                    }
                if (target > 0f) shownAt = SystemClock.uptimeMillis()
                change?.cancel()
                change =
                    launch {
                        // A quick tap's press shows in full before it goes.
                        if (target == 0f) delay(LAYER_IN_MS - (SystemClock.uptimeMillis() - shownAt))
                        alpha.animateTo(target, tween(if (target > alpha.value) LAYER_IN_MS.toInt() else LAYER_OUT_MS))
                    }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (keyFocused) drawKeyFocus()
        val a = alpha.value
        if (a <= 0f) return
        val color = Palette.foreground.copy(alpha = a)
        if (radius > 0.dp) drawRoundRect(color, cornerRadius = CornerRadius(radius.toPx())) else drawRect(color)
    }
}

private const val PRESSED_LAYER = 0.12f
private const val FOCUSED_LAYER = 0.10f
private const val HOVERED_LAYER = 0.06f
private const val LAYER_IN_MS = 90L
private const val LAYER_OUT_MS = 260

/** Every press in Pilot OS, as [StateLayer] draws it. */
internal val DefaultStateLayer = StateLayer()

/**
 * Comes in once, when first composed: fades in, growing from [from] and rising by [rise], as sheets and dialogs arrive.
 * [delay] staggers things that come together, one after another.
 */
@Composable
internal fun Modifier.entrance(
    from: Float = 0.94f,
    rise: Dp = 0.dp,
    delay: Int = 0,
): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(Motion.MEDIUM, delayMillis = delay, easing = Motion.EmphasizedDecelerate)) }
    return graphicsLayer {
        val p = progress.value
        alpha = p
        scaleX = from + (1f - from) * p
        scaleY = scaleX
        translationY = (1f - p) * rise.toPx()
    }
}

/**
 * Pilot OS's haptics: a few named moments, so a touch is answered the same way everywhere and the phone never buzzes
 * for nothing. Opening and confirming are firm clicks from the vibrator's own effects (the system's lightest touch
 * effect was hardly felt); the small steps are the system's ticks. Android plays them as touch feedback, so its
 * setting for that applies; an effect older Android lacks falls back to a near one, a phone without a vibrator ignores them.
 */
internal class Haptics(
    private val view: View,
) {
    /** Something opens: the app list, an app, a result, a mini app. */
    fun open() = click(android.os.VibrationEffect.EFFECT_HEAVY_CLICK)

    /** A small step: a glance page, a tab. */
    fun tick() = perform(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK, small = true)

    /** Something worked: added, made, copied, sent. */
    fun confirm() = click(android.os.VibrationEffect.EFFECT_DOUBLE_CLICK)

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

    /** Something held starts to move with the finger: a tile lifted off home, a row picked up to reorder. */
    fun lift() = perform(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.GESTURE_START else HapticFeedbackConstants.CLOCK_TICK, small = true)

    /** A long press took: a menu or sheet opens, a tile is picked up. */
    fun longPress() = perform(HapticFeedbackConstants.LONG_PRESS)

    /** A key of the launcher's own pressed (the extra keys over the keyboard): every press, however quick. */
    fun key() = perform(HapticFeedbackConstants.KEYBOARD_TAP, small = true, alone = false)

    /** The vibrator's [effect] (a VibrationEffect.EFFECT_*), as touch feedback, if settings › gestures › haptics allow it. */
    private fun click(effect: Int) {
        val now = SystemClock.uptimeMillis()
        if (!allowed(small = false) || now - lastAt < TOGETHER_MS) return
        lastAt = now
        val context = view.context
        val vibrator =
            if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(android.os.Vibrator::class.java)
            }
        if (vibrator?.hasVibrator() != true) return
        val played =
            runCatching {
                val wave = android.os.VibrationEffect.createPredefined(effect)
                if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(wave, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_TOUCH)) else vibrator.vibrate(wave)
            }.isSuccess
        if (!played) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    /** Plays [effect] if settings › gestures › haptics allow it: [small] steps only at Full. */
    private fun perform(
        effect: Int,
        small: Boolean = false,
        /** Whether it stands for one moment, so it's dropped right after another: keys are each felt. */
        alone: Boolean = true,
    ) {
        // Two moments at once (the bar focused as the app list opens) answer once.
        val now = SystemClock.uptimeMillis()
        if (!allowed(small) || (alone && now - lastAt < TOGETHER_MS)) return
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
