package dev.omalauncher.ui

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import kotlin.math.roundToInt
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Size
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.animate
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.withFrameNanos

/**
 * A sheet from the bottom of the screen over a dimmed home, as MINIMAA's long-press sheets are: a handle,
 * [title] and [subtitle] after an optional [icon] (an app's, as Pixel's app menus show it), then [content] (usually
 * [SheetRow]s). A tap on the dimmed part, or back, dismisses it.
 */
@Composable
internal fun TileSheet(
    title: String,
    subtitle: String?,
    onDismiss: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
    /** False when [content] scrolls itself: a long list, lazily, so opening doesn't first build every row. */
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    // It rises with its dim as it opens and sinks away as it's dismissed (a tap beside it, Back), so a long press
    // opens it rather than cutting to it (Motion). A row's action closes it at once: what it opens takes over.
    val shown = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var sheetHeight by remember { mutableIntStateOf(1) }
    // The app list's own motion (BarRise): docked on the bar, a sheet comes and goes as the list does. It sets off once
    // its window is up and it's laid out and drawn: started at once, the spring ran on through those first long frames,
    // and the sheet showed first part of the way up, then stuttered.
    LaunchedEffect(Unit) {
        // Not waiting for ever: a sheet that never laid out would stay an invisible window taking every touch.
        withTimeoutOrNull(SHEET_WAIT_MS) {
            snapshotFlow { sheetHeight > 1 }.first { it }
            withFrameNanos { }
        }
        shown.animateTo(1f, BarRise.open())
    }
    var leaving by remember { mutableStateOf(false) }

    fun dismiss() {
        if (leaving) return
        leaving = true
        scope.launch {
            shown.animateTo(0f, BarRise.close())
            onDismiss()
        }
    }
    // Dragged down (past its scroll's top), it follows the finger: let go far enough, or flung, it closes; else it
    // springs back. The connection is kept, so it calls the caller's latest onDismiss, not the first one's.
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var pull by remember { mutableFloatStateOf(0f) }

    /** Let go after a pull: far enough down, or flung, it closes; else it springs back. */
    suspend fun release(velocity: Float) {
        if (velocity > SHEET_FLING || pull > sheetHeight * SHEET_CLOSE) {
            leaving = true
            animate(pull, sheetHeight.toFloat(), velocity, Motion.exit()) { v, _ -> pull = v }
            currentOnDismiss()
        } else {
            animate(pull, 0f, velocity, Motion.spatial()) { v, _ -> pull = v }
        }
    }
    val pullDown =
        remember {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    // Pulled down and moving back up: the sheet rises before its content scrolls.
                    if (source != NestedScrollSource.UserInput || available.y >= 0f || pull <= 0f) return Offset.Zero
                    val used = maxOf(available.y, -pull)
                    pull += used
                    return Offset(0f, used)
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                    pull += available.y
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    // Already going (a tap beside it): it's dismissed once.
                    if (pull <= 0f || leaving) return Velocity.Zero
                    release(available.y)
                    return available
                }
            }
        }
    // Over content that scrolls itself (scroll = false), the handle and the title drag it as the list's top does.
    val headerDrag = rememberDraggableState { dy -> if (!leaving) pull = (pull + dy).coerceAtLeast(0f) }
    // On home, it comes out from behind the bar's card as a card stacked behind it, a little narrower, its foot tucked
    // behind the card, then comes forward as it rises, widening to the card's width as the card's top corners square, and
    // ends one card with it ([LauncherState.sheetJoin]); going, the other way. The bar left clear. Over a full-screen
    // page, with no bar, it rises from the bottom. Through derivedStateOf: the bar's top moves with the keyboard every
    // frame, and only whether it's laid out matters here.
    val bar = LocalSheetDock.current
    val dock = remember(bar) { derivedStateOf { bar?.takeIf { it.barTop > 0 } } }.value
    // Behind for most of the way up, joined over the last of it: first it widens to the card's width, then the card's
    // corners square under it. Together, the card's squared corners stood out past the narrower sheet as shoulders.
    val rise = remember { { shown.value - pull / sheetHeight } }
    // Only changing over the last of the way up: read through derivedStateOf, the bar's cut-out isn't drawn again
    // every frame before that.
    val squaredNow = remember { derivedStateOf { BarRise.squared(rise()) } }
    val squared = remember { { squaredNow.value } }
    if (dock != null) {
        LaunchedEffect(dock) { snapshotFlow { squared() }.collect { dock.sheetJoin = it } }
        DisposableEffect(dock) { onDispose { dock.sheetJoin = 0f } }
    }
    val border = Palette.border
    // The keyboard as the launcher's own window has it: a popup's window can keep the height of a keyboard that has
    // gone (a field was typing as the sheet opened), which left the sheet standing on nothing, the screen showing under it.
    val keyboard = WindowInsets.ime
    Popup(popupPositionProvider = WindowTop, onDismissRequest = ::dismiss, properties = PopupProperties(focusable = true)) {
        // Docked: from the popup's top on the screen down to the bar's card's top, both measured on the screen (a popup's
        // window needn't start at the screen's top).
        var popupTop by remember { mutableIntStateOf(0) }
        Box(
            Modifier
                .fillMaxWidth()
                .then(
                    if (dock != null) {
                        Modifier
                            .onGloballyPositioned { popupTop = it.positionOnScreen().y.roundToInt() }
                            .layout { measurable, constraints ->
                                // Down to the bar's card's top, and a corner's height behind it for the sheet's foot.
                                val h = (dock.barTop - popupTop + BarCorner.roundToPx()).coerceIn(0, constraints.maxHeight)
                                val p = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                                layout(p.width, h) { p.place(0, 0) }
                            }.clipToBounds()
                            // The bar's card, as it's drawn now, cut out, so what's drawn here goes behind it: the sheet,
                            // and the dim.
                            .drawWithContent {
                                val side = EdgeGap.toPx()
                                val card = barOutlinePath(Size(size.width - 2 * side, 4 * BarCorner.toPx()), BarCorner.toPx(), squared() * BarCorner.toPx())
                                card.translate(Offset(side, (dock.barTop - popupTop).toFloat()))
                                clipPath(card, ClipOp.Difference) { this@drawWithContent.drawContent() }
                            }
                    } else {
                        // Over a screen, it rides up on the keyboard whole (a mini app's Sheet with a field in it),
                        // rather than growing under it frame by frame.
                        Modifier.fillMaxSize().layout { measurable, constraints ->
                            val lift = keyboard.getBottom(this).coerceAtMost(constraints.maxHeight)
                            val p = measurable.measure(constraints.offset(vertical = -lift))
                            layout(p.width, p.height + lift) { p.place(0, 0) }
                        }
                    },
                ),
        ) {
            // The dim, over everything but the bar it stands on; a tap on it closes the sheet.
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = shown.value * (1f - (pull / sheetHeight).coerceIn(0f, 1f) * 0.6f) }
                    // The app list's own shade, so what's behind steps back the same way for either.
                    .background(if (dock != null) Palette.background.copy(alpha = 0.7f) else Color.Black.copy(alpha = 0.4f))
                    // Keys move between the sheet's rows, not to the dim.
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = null, indication = null, onClick = ::dismiss),
            )
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    // Docked, it comes out from behind the bar as the list does (riseFromBar); else up from the bottom
                    // edge, as Google's sheets do. Placed, not just drawn, lower, so its glass follows it.
                    .then(
                        if (dock != null) {
                            Modifier.riseFromBar { shown.value - pull / sheetHeight }
                        } else {
                            Modifier.layout { measurable, constraints ->
                                val p = measurable.measure(constraints)
                                layout(p.width, p.height) { p.place(0, ((1f - shown.value.coerceAtMost(1f)) * p.height + pull).roundToInt()) }
                            }
                        },
                    ).onSizeChanged { sheetHeight = it.height.coerceAtLeast(1) }
                    .then(
                        if (dock != null) {
                            // Narrower while behind the card, its width as it joins: set as it's laid out, frame by frame.
                            // And clear until it's up a couple of corners' height: a sliver of it over the card, too thin
                            // for its rounded top, read as a broken edge on the card.
                            Modifier.graphicsLayer {
                                // How far it shows above the card's top, its foot (a corner's height) being behind it.
                                val above = (shown.value - pull / sheetHeight) * sheetHeight - BarCorner.toPx()
                                alpha = ((above - BarCorner.toPx()) / (1.5f * BarCorner.toPx())).coerceIn(0f, 1f)
                            }
                                .padding(horizontal = EdgeGap).stackedOnBar(rise)
                        } else {
                            Modifier
                        },
                    )
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .clip(if (dock != null) RoundedCornerShape(BarCorner) else RoundedCornerShape(topStart = BarCorner, topEnd = BarCorner))
                    // The bar's card's own glass and outline: all round behind the card, open at the screen's bottom edge.
                    .drawWithContent {
                        drawContent()
                        if (dock != null) {
                            drawRoundRect(border, cornerRadius = CornerRadius(BarCorner.toPx()), style = Stroke(1.dp.toPx()))
                        } else {
                            drawPath(openOutline(size, BarCorner.toPx(), 1.dp.toPx(), openTop = false), border, style = Stroke(1.dp.toPx()))
                        }
                    }
                    // Taps on the sheet stay on it. Keys go into it as it opens, to its rows.
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = null, indication = null) {}
                    .holdsKeys()
                    // Over a screen, above the keyboard too, for a form in it (a mini app's Sheet).
                    .then(if (dock == null) Modifier.navigationBarsPadding() else Modifier),
            ) {
                // On home, glass, as the list and the bar are. Over a page, the page's own solid surface: the wallpaper
                // blurred there showed through as a second, different background.
                // Its glass is the blur under where it comes to rest, sliding up with it (riseFromBar's offset).
                if (dock != null) {
                    Glass(drift = { Offset(0f, ((1f - rise().coerceIn(0f, 1f)) * sheetHeight).roundToInt().toFloat()) })
                } else {
                    Box(Modifier.matchParentSize().background(Palette.surface))
                }
            Column(
                Modifier
                    .heightIn(max = 560.dp)
                    .nestedScroll(pullDown)
                    .then(
                        if (scroll) {
                            Modifier.verticalScroll(rememberScrollState())
                        } else {
                            Modifier.draggable(headerDrag, Orientation.Vertical, onDragStopped = { v -> if (pull > 0f && !leaving) release(v) })
                        },
                    )
                    // Behind the bar's card, its foot is out of sight: the last row stands above the card.
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 16.dp + if (dock != null) BarCorner else 0.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Palette.muted))
                if (title.isNotEmpty() || icon != null) Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) Box(Modifier.padding(end = 14.dp)) { icon() }
                    Column {
                        // As given: callers write it in sentence case, and names keep their owners' case ("eBay").
                        BasicText(title, style = Mono.copy(fontSize = TextSize.Title, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle != null) BasicText(sentenceCase(subtitle), Modifier.padding(top = 2.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
            }
            }
        }
    }
}

/** The launcher's state where sheets can stand on the bar's card (home, the app list); null over full-screen pages. */
internal val LocalSheetDock = androidx.compose.runtime.staticCompositionLocalOf<LauncherState?> { null }

/** Puts a sheet's popup at the window's top left, wherever it was opened from: it lays itself out over the screen. */
internal object WindowTop : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: androidx.compose.ui.unit.IntRect,
        windowSize: androidx.compose.ui.unit.IntSize,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        popupContentSize: androidx.compose.ui.unit.IntSize,
    ) = androidx.compose.ui.unit.IntOffset.Zero
}

/** Longest a sheet waits for its window and first layout before it rises anyway, in ms. */
private const val SHEET_WAIT_MS = 300L

/** A fling down this fast (px/s) closes a sheet, wherever it was let go. */
private const val SHEET_FLING = 1200f

/** Pulled down past this share of its height, a sheet closes when let go. */
private const val SHEET_CLOSE = 0.3f

/** One option of a choice in a sheet: a radio dot, filled for the [selected] one, and its name. */
@Composable
internal fun SheetOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    // A new choice is felt, as a step; picking the one already chosen isn't.
    val haptics = rememberHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .clip(LauncherStyle.shape(16.dp))
            .then(if (selected) Modifier.background(Palette.tonal) else Modifier)
            .clickable {
                if (!selected) haptics.tick()
                onClick()
            }
            .padding(vertical = 12.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (selected) Palette.accent else Palette.muted, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Box(Modifier.size(11.dp).clip(CircleShape).background(Palette.accent))
        }
        BasicText(
            sentenceCase(label),
            Modifier.padding(start = 14.dp),
            style = Mono.copy(fontSize = TextSize.Item, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
        )
    }
}

/** A hairline between a sheet's groups of rows: an app's own shortcuts above, the launcher's actions below. */
@Composable
internal fun SheetDivider() = Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(1.dp).background(Palette.border))

/** One of a sheet's actions: its icon in a circle, its name in sentence case, a chevron. */
@Composable
internal fun SheetRow(
    icon: ImageVector,
    label: String,
    color: Color = Palette.foreground,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(LauncherStyle.shape(16.dp)).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(end = 14.dp).size(36.dp).clip(CircleShape).background(color.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            Image(icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(color))
        }
        // No chevron: a sheet's rows are actions, and an arrow on every one of them is only noise.
        BasicText(sentenceCase(label), Modifier.weight(1f), style = Mono.copy(color = color, fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
