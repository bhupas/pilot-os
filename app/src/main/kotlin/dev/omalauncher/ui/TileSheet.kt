package dev.omalauncher.ui

import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberUpdatedState
import kotlin.math.roundToInt
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.DisposableEffect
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
    content: @Composable ColumnScope.() -> Unit,
) {
    // It rises with its dim as it opens and sinks away as it's dismissed (a tap beside it, Back), so a long press
    // opens it rather than cutting to it (Motion). A row's action closes it at once: what it opens takes over.
    val shown = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // The app list's own motion (BarRise): docked on the bar, a sheet comes and goes as the list does.
    LaunchedEffect(Unit) { shown.animateTo(1f, BarRise.open()) }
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
    var sheetHeight by remember { mutableIntStateOf(1) }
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
                    if (available.y > SHEET_FLING || pull > sheetHeight * SHEET_CLOSE) {
                        leaving = true
                        animate(pull, sheetHeight.toFloat(), available.y, Motion.exit()) { v, _ -> pull = v }
                        currentOnDismiss()
                    } else {
                        animate(pull, 0f, available.y, Motion.spatial()) { v, _ -> pull = v }
                    }
                    return available
                }
            }
        }
    // On home, it stands on the bar's card as the app list does: out of its top edge, as wide, one card with it (the
    // bar squares its top to meet it), the bar left clear. Over a full-screen page, with no bar, it rises from the bottom.
    // Through derivedStateOf: the bar's top moves with the keyboard every frame, and only whether it's laid out matters here.
    val bar = LocalSheetDock.current
    val dock = remember(bar) { derivedStateOf { bar?.takeIf { it.barTop > 0 } } }.value
    DisposableEffect(dock) {
        dock?.let { it.docked++ }
        onDispose {
            dock?.let {
                it.docked--
                it.sheetRisen = 0f
            }
        }
    }
    // How far it has come out of the bar, for the bar's corners to follow, as they follow the list.
    if (dock != null) {
        LaunchedEffect(dock) { snapshotFlow { (shown.value * sheetHeight - pull).coerceAtLeast(0f) }.collect { dock.sheetRisen = it } }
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
                                val h = (dock.barTop - popupTop).coerceIn(0, constraints.maxHeight)
                                val p = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
                                layout(p.width, h) { p.place(0, 0) }
                            }.clipToBounds()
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
                    .then(if (dock != null) Modifier.padding(horizontal = EdgeGap) else Modifier)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    // The bar's card's own glass and outline, open at the bottom: where it meets the bar, or the screen's edge.
                    .drawWithContent {
                        drawContent()
                        drawPath(openOutline(size, BarCorner.toPx(), 1.dp.toPx(), openTop = false), border, style = Stroke(1.dp.toPx()))
                    }
                    // Taps on the sheet stay on it.
                    .clickable(interactionSource = null, indication = null) {}
                    // Over a screen, above the keyboard too, for a form in it (a mini app's Sheet).
                    .then(if (dock == null) Modifier.navigationBarsPadding() else Modifier),
            ) {
                // Blurred and as clear as settings › appearance says, as the list and the bar are.
                Glass()
            Column(
                Modifier
                    .heightIn(max = 560.dp)
                    .nestedScroll(pullDown)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 16.dp),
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
private object WindowTop : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: androidx.compose.ui.unit.IntRect,
        windowSize: androidx.compose.ui.unit.IntSize,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        popupContentSize: androidx.compose.ui.unit.IntSize,
    ) = androidx.compose.ui.unit.IntOffset.Zero
}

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
    Row(
        Modifier
            .fillMaxWidth()
            .clip(LauncherStyle.shape(16.dp))
            .then(if (selected) Modifier.background(Palette.tonal) else Modifier)
            .clickable(onClick = onClick)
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
        BasicText(sentenceCase(label), Modifier.weight(1f), style = Mono.copy(color = color, fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Image(Icons.Forward, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.muted))
    }
}
