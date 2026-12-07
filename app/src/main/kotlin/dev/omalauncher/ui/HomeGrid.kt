package dev.omalauncher.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.widgets.render.LocalHomeCovered
import kotlinx.coroutines.flow.first
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.round
import androidx.compose.runtime.Stable
import androidx.compose.foundation.pager.PagerState
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.zIndex
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.GRID_COLUMNS
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.WidgetLayout
import kotlin.math.roundToInt
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import kotlinx.coroutines.launch

/**
 * Pixel geometry of the home grid: cells separated by Omarchy-style gaps, as many rows of
 * square-ish cells as fit, but never fewer than the [used] rows tiles were placed on. A layout
 * made on a tall screen keeps its arrangement on a squarer one (a foldable's inner screen) with
 * shorter cells, rather than tiles stacking. [turned] (landscape) lays portrait's grid on its
 * side: the same cells, [rows] of them across and [cols] down, so tiles keep their place and
 * shape. Everything else here works in those portrait cells.
 *
 * [per] pages stand side by side, each [width] wide (two on a foldable's inner screen); a page's
 * cells are in its own coordinates, [local] and [screen] convert.
 *
 * [gap] is between tiles; [pad] is around them on each side of a page: the gap to the screen's
 * edge, or the gap between tiles below, where the strip and the bar follow.
 */
@Immutable
private class Grid(
    val width: Int,
    height: Int,
    val gap: Int,
    val pad: GridPad,
    val turned: Boolean = false,
    portraitRows: Int? = null,
    used: Int = 0,
    val per: Int = 1,
) {
    val cols = GRID_COLUMNS
    val height = height

    /** The room the cells share across and down: a cell is a tile and the gap after it, so the last gap is the pad's. */
    private val across = width - pad.left - pad.right + gap
    private val down = height - pad.top - pad.bottom + gap

    val rows = maxOf(if (turned) portraitRows ?: squareRows(down, across) else squareRows(across, down), used)

    /** A screen cell's width and height, the gap after it included. */
    val cellW = across / (if (turned) rows else cols).toFloat()
    val cellH = down / (if (turned) cols else rows).toFloat()

    // Rounded, not truncated: rows * cellH can come out a hair under the grid's height, which would leave the
    // bottom row a pixel short of the strip below.
    fun rect(c: Cell) =
        if (turned) {
            rect(c.y, c.x, c.bottom, c.right)
        } else {
            rect(c.x, c.y, c.right, c.bottom)
        }

    /** Screen cells [x0] to [x1] across and [y0] to [y1] down, less the gap after the last. */
    private fun rect(
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
    ) = IntRect(
        (pad.left + x0 * cellW).roundToInt(),
        (pad.top + y0 * cellH).roundToInt(),
        (pad.left + x1 * cellW - gap).roundToInt(),
        (pad.top + y1 * cellH - gap).roundToInt(),
    )

    /** A saved cell as shown on this grid; only affects display, the saved cell stays as it is. */
    fun fit(
        c: Cell,
        item: HomeItem,
    ): Cell {
        val w = if (item.resizable) c.w.coerceIn(1, cols) else 1
        val h = if (item.resizable) c.h.coerceIn(1, rows) else 1
        return Cell(c.x.coerceIn(0, cols - w), c.y.coerceIn(0, rows - h), w, h)
    }

    /** Nearest column line to a point on screen. */
    fun colLine(p: Offset) = (if (turned) line(p.y, pad.top, cellH) else line(p.x, pad.left, cellW)).coerceIn(0, cols)

    fun rowLine(p: Offset) = (if (turned) line(p.x, pad.left, cellW) else line(p.y, pad.top, cellH)).coerceIn(0, rows)

    /** Lines run down the middle of the gaps between cells. */
    private fun line(
        px: Float,
        start: Int,
        cell: Float,
    ) = ((px - start + gap / 2f) / cell).roundToInt()

    /** The tile edges under the screen edges a press grabbed. */
    fun edges(e: Edges) = if (turned) Edges(left = e.top, top = e.left, right = e.bottom, bottom = e.right) else e

    /** Which of the pages on screen, left to right, a point is over. */
    fun side(p: Offset) = (p.x / width).toInt().coerceIn(0, per - 1)

    /** A point on screen in the coordinates of the page at [side]. */
    fun local(
        p: Offset,
        side: Int,
    ) = p - Offset((side * width).toFloat(), 0f)

    /** A rect on the page at [side] in screen coordinates. */
    fun screen(
        r: IntRect,
        side: Int,
    ) = r.translate(side * width, 0)
}

/**
 * How many rows of square-ish cells fit [long] beside [GRID_COLUMNS] of them across [short]. A window narrower than
 * the gaps around it leaves no room across: one row then, and never more than [MAX_SQUARE_ROWS], or a sliver would
 * make millions of them.
 */
private fun squareRows(
    short: Int,
    long: Int,
) = if (short <= 0) 1 else (long / (short / GRID_COLUMNS.toFloat())).toInt().coerceIn(1, MAX_SQUARE_ROWS)

/** Cells four times as tall as wide: far past any phone's shape (20:9 makes 13 rows). */
private const val MAX_SQUARE_ROWS = 4 * GRID_COLUMNS

/** Room around a page's tiles, in pixels; see [Grid]. */
@Immutable
private data class GridPad(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

internal fun IntRect.has(p: Offset) = p.x >= left && p.x < right && p.y >= top && p.y < bottom

/** Which edges of the selected tile a press grabs; a corner grabs two. */
private data class Edges(
    val left: Boolean,
    val top: Boolean,
    val right: Boolean,
    val bottom: Boolean,
) {
    val any get() = left || top || right || bottom
}

/**
 * Edges within [grab] of the frame, inside or just outside it (the handles sit on the border).
 * Side edges reach [sideGrab] inward: at the screen edge there's no outside to grab, and the
 * system back gesture claims the outermost strip.
 */
private fun edgesAt(
    rect: IntRect,
    p: Offset,
    grab: Int,
    sideGrab: Int,
): Edges {
    val inY = p.y > rect.top - grab && p.y < rect.bottom + grab
    val inX = p.x > rect.left - grab && p.x < rect.right + grab
    // Small tiles keep a movable middle: the grab zone reaches at most a third into the tile.
    val gx = minOf(sideGrab, rect.width / 3)
    val gy = minOf(grab, rect.height / 3)
    return Edges(
        left = inY && p.x > rect.left - grab && p.x < rect.left + gx,
        top = inX && p.y > rect.top - grab && p.y < rect.top + gy,
        right = inY && p.x < rect.right + grab && p.x > rect.right - gx,
        bottom = inX && p.y < rect.bottom + grab && p.y > rect.bottom - gy,
    )
}

/** A tile a finger is carrying, possibly across pages. [grab] is where the finger holds it, from its top-left corner. */
internal class Carry(
    val item: HomeItem,
    val from: Int,
    val cell: Cell,
    val grab: Offset,
)

/** An app let go of over a folder (or an app, making one), flying from [from] into the folder [into] at [to], in the grid's pixels. */
internal class Flight(
    val item: HomeItem,
    val from: IntRect,
    val to: IntRect,
    val into: String,
)

/** Arranging state shared by the pages, since a carried tile outlives the page it came from. */
@Stable
internal class Arrange {
    var carry by mutableStateOf<Carry?>(null)

    /** The finger, in page coordinates. */
    var finger by mutableStateOf(Offset.Zero)

    /** The page the finger is over, where [preview] and [swapWith] apply. */
    var page by mutableStateOf(0)
    var preview by mutableStateOf<Cell?>(null)
    var swapWith by mutableStateOf<String?>(null)

    /** Dropping now puts the carried app into a folder with [swapWith], rather than swapping. */
    var grouping by mutableStateOf(false)

    /** The open folder's key; its panel covers the grid until a tap outside, Back, or an app lifted out of it. */
    var folder by mutableStateOf<String?>(null)

    /** Where the selected tile's action bar is, in page coordinates; taps there go to the bar, not the editor. */
    var bar by mutableStateOf<IntRect?>(null)

    /** A finger is holding a tile (lifted, dragging or resizing); the action bar waits for release. */
    var holding by mutableStateOf(false)

    /** Tiles shrinking away before they're taken off home. */
    var leaving by mutableStateOf(emptySet<String>())

    /** The tile just let go of, where it was then (in its page's pixels, or the grid's for an open folder's app) and when. */
    private var landing: Triple<String, IntOffset, Long>? = null

    fun land(
        key: String,
        at: IntOffset,
    ) {
        landing = Triple(key, at, SystemClock.uptimeMillis())
    }

    /**
     * Where the tile [key] was let go of, once: it settles from there into its place rather than jumping. Only right
     * after, so one shown much later (an app that stayed in its closed folder) doesn't fly in from there.
     */
    fun landed(key: String): IntOffset? =
        landing?.takeIf { it.first == key && SystemClock.uptimeMillis() - it.third < LANDING_MS }?.second.also { if (landing?.first == key) landing = null }

    /** An app let go of over a folder or another app, on its way into the folder there. */
    var flight by mutableStateOf<Flight?>(null)

    /** How many times each tile has popped, taking an app in or giving one up: each one more pops it again. */
    val pops = mutableStateMapOf<String, Int>()

    fun pop(key: String) {
        pops[key] = (pops[key] ?: 0) + 1
    }

    fun drop() {
        carry = null
        preview = null
        swapWith = null
        grouping = false
    }
}

/**
 * The home pages, edited like a stock Android home screen: long-press a tile to
 * lift it and drag it right away, or release to select it. A selected widget
 * shows resize handles; drag them (or the frame) to resize, drag the tile to
 * move it, tap outside or press Back to finish. Hold a carried tile against a
 * side edge to turn the page; the last page is always an empty one. Drop an app
 * on another app to put both in a folder, or on a folder to add it; tap a folder
 * to open it, and long-press an app in it to drag it to another place in it,
 * or back out.
 *
 * Gestures live here, around the pager, rather than on each page: a drag that
 * turns the page has to survive leaving the page it started on. [room] at the
 * bottom has no tiles but takes swipes and long-presses like empty space; what's
 * drawn over it (the glance card) can take them first. [turned] lays
 * portrait's grid on its side, for landscape.
 *
 * With [per] of 2 (an unfolded foldable) each pager slot shows two of [pages]
 * side by side, so every tile keeps the size it has folded; [pages] then holds
 * an even number, and the pager counts slots.
 */
@Composable
internal fun HomeGrid(
    pager: PagerState,
    pages: List<Int>,
    itemsOn: (Int) -> List<HomeItem>,
    layout: WidgetLayout,
    arrange: Arrange,
    selected: String?,
    onSelect: (String?) -> Unit,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    actions: @Composable (HomeItem) -> Unit,
    onLongPressEmpty: () -> Unit,
    /** Two quick taps on empty space. */
    onDoubleTapEmpty: () -> Unit = {},
    onNoRoom: (HomeItem) -> Unit,
    onMove: (HomeItem, Int) -> Unit,
    /** Puts an app into the folder dropped on, or a new one with the app dropped on; returns the folder's key. */
    onGroup: (Shortcut, HomeItem) -> String?,
    /** Moves an app within its folder to just before another of its apps, or with null to the end. */
    onReorder: (Shortcut, String?) -> Unit,
    /** Names a folder (its key, the name), typed on the open folder's title. */
    onRenameFolder: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    room: Dp = 0.dp,
    turned: Boolean = false,
    per: Int = 1,
) {
    val haptics = LocalHapticFeedback.current
    val feel = rememberHaptics()
    val scope = rememberCoroutineScope()

    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val gap = with(density) { HomeGap.roundToPx() }
        val outer = with(density) { EdgeGap.roundToPx() }
        // The screen's edge on every side but the bottom, which the strip and the bar follow: the gap between tiles.
        val pad = GridPad(left = outer, top = outer, right = outer, bottom = gap)
        // The grid stops [room] short of the bottom; the pages and their gestures go on below it.
        val height = constraints.maxHeight - with(density) { room.roundToPx() }
        val width = constraints.maxWidth / per
        // Landscape turns portrait's grid on its side; the window's size (short side first, so both orientations
        // share it) remembers how many rows portrait had.
        val window = LocalWindowInfo.current.containerSize
        val windowSize = "${minOf(window.width, window.height)}x${maxOf(window.width, window.height)}"
        // Rows the tiles on every page reach down to (apps show as 1x1); the pages share one grid.
        // Derived, so moving or resizing a tile recomposes only its page, unless it changes how far down they reach.
        val used by remember(pages, itemsOn, layout) {
            derivedStateOf { pages.flatMap(itemsOn).maxOfOrNull { item -> layout.cell(item.key)?.let { if (item.resizable) it.bottom else it.y + 1 } ?: 0 } ?: 0 }
        }
        val grid =
            remember(width, height, gap, pad, turned, windowSize, used, per) {
                // Not seen in portrait yet: square cells across.
                Grid(width, height, gap, pad, turned, if (turned) layout.portraitRows(windowSize) else null, used, per)
            }
        if (!turned) SideEffect { layout.setPortraitRows(windowSize, grid.rows) }
        // Previews draw tiles at the size they have here.
        SideEffect {
            layout.geometry = Triple(grid.cellW, grid.cellH, gap)
            layout.turned = turned
        }
        val grab = with(density) { 20.dp.roundToPx() }
        val sideGrab = with(density) { 36.dp.roundToPx() }
        val edge = with(density) { 28.dp.roundToPx() }
        val current by rememberUpdatedState(Triple(pages, grid, selected))

        fun placedOn(
            page: Int,
            g: Grid,
        ) = itemsOn(page).mapNotNull { item -> layout.cell(item.key)?.let { item to g.fit(it, item) } }

        /** The pages a pager slot shows, left to right. */
        fun pagesAt(
            slot: Int,
            pages: List<Int>,
            g: Grid,
        ) = (0 until g.per).map { pages.getOrElse(slot * g.per + it) { 1 } }

        /** Which of [shown] holds [key], or -1. */
        fun sideOf(
            key: String?,
            shown: List<Int>,
        ) = if (key == null) -1 else shown.indexOfFirst { page -> itemsOn(page).any { it.key == key } }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    /**
                     * Follows the finger, carrying [item] from [cell] on page [from]; returns whether it moved.
                     * [origin] is where the tile is on screen: its cell, or for an app lifted out of a folder,
                     * its place in the open folder. Such an app sorts the folder (laid out by [folder]) while the
                     * finger stays over its panel; resting outside it closes the folder and carries the app on.
                     */
                    suspend fun AwaitPointerEventScope.moveDrag(
                        downId: PointerId,
                        start: Offset,
                        item: HomeItem,
                        cell: Cell,
                        from: Int,
                        origin: IntRect,
                        folder: FolderGeometry? = null,
                    ): Boolean {
                        val inFolder = (item as? Shortcut)?.folder != null
                        val hold = start - Offset(origin.left.toFloat(), origin.top.toFloat())
                        var moved = false
                        var position = start
                        // When the finger reached a side edge; the page turns after it rests there a moment.
                        var atEdgeSince = 0L
                        // Sorting the open folder: the place the finger is over and since when, and since when it's off the panel.
                        var sorting = folder
                        var aim = -1
                        var aimSince = 0L
                        var outSince = 0L
                        while (true) {
                            val waiting = atEdgeSince > 0 || aimSince > 0 || outSince > 0
                            val event = withTimeoutOrNull(if (waiting) 50L else Long.MAX_VALUE) { awaitPointerEvent(PointerEventPass.Initial) }
                            if (event != null) {
                                val c = event.changes.firstOrNull { it.id == downId } ?: break
                                c.consume()
                                if (!c.pressed) break
                                position = c.position
                            }
                            if (!moved && (position - start).getDistance() > viewConfiguration.touchSlop) {
                                moved = true
                                arrange.carry = Carry(item, from, cell, hold)
                                feel.lift()
                            }
                            if (!moved) continue
                            arrange.finger = position
                            val now = SystemClock.uptimeMillis()
                            val fg = sorting
                            if (fg != null) {
                                if (fg.panel.has(position)) {
                                    outSince = 0L
                                    val apps = (itemsOn(from).firstOrNull { it.key == (item as Shortcut).folder } as? Folder)?.apps.orEmpty()
                                    val to = apps.indices.minByOrNull { (fg.app(it).center.toOffset() - position).getDistanceSquared() } ?: continue
                                    when {
                                        to == apps.indexOfFirst { it.key == item.key } -> aimSince = 0L
                                        to != aim || aimSince == 0L -> aimSince = now
                                        // Like Android, the other apps make way once the finger rests over a place a moment.
                                        now - aimSince > REORDER_MS -> {
                                            onReorder(item as Shortcut, apps.filter { it.key != item.key }.getOrNull(to)?.key)
                                            feel.tick()
                                            aimSince = 0L
                                        }
                                    }
                                    aim = to
                                    continue
                                }
                                aimSince = 0L
                                if (outSince == 0L) outSince = now
                                if (now - outSince <= FOLDER_EXIT_MS) continue
                                // Like Android, the folder closes once the app rests outside it, and the app goes on to the grid.
                                arrange.folder = null
                                sorting = null
                                outSince = 0L
                                feel.tick()
                            }
                            val edgeSide = if (position.x < edge) -1 else if (position.x > size.width - edge) 1 else 0
                            when {
                                edgeSide == 0 -> atEdgeSince = 0L
                                atEdgeSince == 0L -> atEdgeSince = now
                                now - atEdgeSince > PAGE_TURN_MS && !pager.isScrollInProgress -> {
                                    val next = pager.currentPage + edgeSide
                                    if (next in 0 until pager.pageCount) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        scope.launch { pager.animateScrollToPage(next) }
                                    }
                                    // Turning again takes a longer rest, so the page just reached can be looked at.
                                    atEdgeSince = now + PAGE_TURN_MS
                                }
                            }
                            val (pages, g) = current
                            // Side by side, the finger picks the page; the drop preview works in its coordinates.
                            val side = g.side(position)
                            val at = g.local(position, side)
                            val page = pages.getOrElse(pager.targetPage * g.per + side) { from }
                            arrange.page = page
                            val others = placedOn(page, g).filter { it.first.key != item.key }
                            val over = others.lastOrNull { (_, r) -> g.rect(r).has(at) }
                            // Apps group with apps and folders; anything else swaps, except an app from a folder, which has no cell to trade.
                            val groups = item is Shortcut && (over?.first is Shortcut || over?.first is Folder)
                            val target = over?.takeIf { groups || !inFolder }
                            arrange.grouping = groups
                            // Over a new folder or tile to drop on: felt as it changes.
                            if (target != null && target.first.key != arrange.swapWith) feel.tick()
                            arrange.swapWith = target?.first?.key
                            arrange.preview =
                                if (over != null) {
                                    target?.second
                                } else {
                                    val x = g.colLine(at - hold).coerceIn(0, (g.cols - cell.w).coerceAtLeast(0))
                                    val y = g.rowLine(at - hold).coerceIn(0, (g.rows - cell.h).coerceAtLeast(0))
                                    Cell(x, y, cell.w, cell.h).takeIf { n -> others.none { it.second.overlaps(n) } }
                                }
                        }
                        val page = arrange.page
                        val target = arrange.swapWith?.let { key -> itemsOn(page).firstOrNull { it.key == key } }
                        val drop = arrange.preview
                        val grouping = target != null && arrange.grouping && moved
                        arrange.drop()
                        val g = current.second
                        val side = g.side(position)
                        // Where the carried tile is as it's let go of, in the grid's pixels.
                        val top = position - hold
                        when {
                            grouping -> {
                                val to = layout.cell(target.key)?.let { g.rect(g.fit(it, target)) }
                                val into = onGroup(item as Shortcut, target)
                                if (into != null && to != null) {
                                    // A new folder takes the app's place as it is there, rather than growing in.
                                    if (into != target.key) arrange.land(into, to.topLeft)
                                    arrange.flight = Flight(item, IntRect(top.round(), g.rect(cell).size), g.screen(to, side), into)
                                }
                            }
                            // Swapping trades places and sizes, like swapping windows in Hyprland; across pages it trades pages too.
                            target != null ->
                                layout.cell(target.key)?.let { other ->
                                    layout.set(target.key, cell)
                                    layout.set(item.key, other)
                                    if (page != from) {
                                        onMove(target, from)
                                        onMove(item, page)
                                    }
                                }
                            drop != null && moved -> {
                                layout.set(item.key, drop)
                                if (page != from || inFolder) onMove(item, page)
                            }
                        }
                        layout.save()
                        if (moved && !grouping) {
                            // It settles from where it was let go of, into its new place or back to its old one: on its
                            // page, or in the open folder it was sorting.
                            arrange.land(item.key, (if (sorting != null) top else g.local(top, side)).round())
                            // Taken out of its folder, the folder gives a little as it lets go of it.
                            if (inFolder && sorting == null && drop != null) (item as Shortcut).folder?.let(arrange::pop)
                            // Set down where it now stays; into a folder, it's felt as it lands there (Flight).
                            feel.drop()
                        }
                        return moved
                    }

                    /** Waits out a long press without taking the touch, so a tap still reaches the tile; false if it ended or moved first. */
                    // When the last tap on the grid let go, for double taps.
                    var tappedAt = 0L
                    suspend fun AwaitPointerEventScope.awaitLongPress(
                        downId: PointerId,
                        start: Offset,
                    ) = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == downId } ?: return@withTimeoutOrNull
                            val moved = (c.position - start).getDistance() > viewConfiguration.touchSlop
                            if (!c.pressed && !moved) tappedAt = c.uptimeMillis
                            if (!c.pressed || moved) return@withTimeoutOrNull
                        }
                    } == null

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val start = down.position
                        val (pages, g, sel) = current
                        val shown = pagesAt(pager.currentPage, pages, g)
                        val side = g.side(start)
                        val page = shown[side]
                        val at = g.local(start, side)
                        val placed = placedOn(page, g)

                        // An open folder takes every touch: a tap on an app opens it (the tile gets the tap),
                        // a long-press lifts it to sort it in or drag it out, a tap outside closes the folder. Its panel is centered on
                        // the whole screen, even with two pages showing.
                        val folderPage = shown.getOrNull(sideOf(arrange.folder, shown))
                        val open = folderPage?.let { p -> itemsOn(p).firstOrNull { it.key == arrange.folder } as? Folder }
                        if (open == null) arrange.folder = null
                        if (open != null && folderPage != null) {
                            val fg = FolderGeometry(size.width, g.height, g.cellW, g.cellH, g.gap, open.apps.size, this)
                            val hit = open.apps.indices.firstOrNull { fg.app(it).has(start) }
                            // The name: left to its field, as the action bar's taps are.
                            if (hit == null && fg.title.has(start)) return@awaitEachGesture
                            if (hit == null) {
                                down.consume()
                                if (!fg.panel.has(start)) arrange.folder = null
                                consumeUntilUp(down.id)
                                return@awaitEachGesture
                            }
                            if (!awaitLongPress(down.id, start)) return@awaitEachGesture
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            arrange.holding = true
                            try {
                                moveDrag(down.id, start, open.apps[hit], Cell(0, 0, 1, 1), folderPage, fg.app(hit), fg)
                            } finally {
                                arrange.holding = false
                            }
                            return@awaitEachGesture
                        }

                        // Edit mode: every touch belongs to the editor, nothing reaches the tiles. The selected
                        // tile may be on the other page of a pair; the editor works in its page's coordinates.
                        val selSide = sideOf(sel, shown)
                        val selectedItem = shown.getOrNull(selSide)?.let { p -> placedOn(p, g).firstOrNull { it.first.key == sel } }
                        val selAt = g.local(start, selSide.coerceAtLeast(0))
                        // Except the action bar: leave its taps unconsumed so its buttons get them.
                        if (selectedItem != null && arrange.bar?.has(selAt) == true) return@awaitEachGesture
                        if (selectedItem != null) {
                            down.consume()
                            val (item, cell) = selectedItem
                            arrange.holding = true
                            try {
                                val rect = g.rect(cell)
                                val edges = if (item.resizable) g.edges(edgesAt(rect, selAt, grab, sideGrab)) else Edges(false, false, false, false)
                                when {
                                    edges.any -> {
                                        val others = placed.filter { it.first.key != item.key }.map { it.second }
                                        while (true) {
                                            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                                            c.consume()
                                            if (!c.pressed) break
                                            val (minW, minH) = item.minSize
                                            val p = g.local(c.position, selSide)
                                            val x0 = if (edges.left) g.colLine(p).coerceAtMost(cell.right - minW) else cell.x
                                            val x1 = if (edges.right) g.colLine(p).coerceAtLeast(cell.x + minW) else cell.right
                                            val y0 = if (edges.top) g.rowLine(p).coerceAtMost(cell.bottom - minH) else cell.y
                                            val y1 = if (edges.bottom) g.rowLine(p).coerceAtLeast(cell.y + minH) else cell.bottom
                                            val next = Cell(x0, y0, x1 - x0, y1 - y0)
                                            // Growing into another tile is refused; the frame just stops there.
                                            if (others.none { it.overlaps(next) }) layout.set(item.key, next)
                                        }
                                        layout.save()
                                    }
                                    rect.has(selAt) -> moveDrag(down.id, start, item, cell, shown[selSide], g.screen(rect, selSide))
                                    else -> {
                                        // Tap outside finishes editing; a drag outside does nothing.
                                        onSelect(null)
                                        consumeUntilUp(down.id)
                                    }
                                }
                            } finally {
                                arrange.holding = false
                            }
                            return@awaitEachGesture
                        }

                        val hit = placed.lastOrNull { (_, c) -> g.rect(c).has(at) }
                        val lastTap = tappedAt
                        tappedAt = 0L
                        if (!awaitLongPress(down.id, start)) {
                            // A second tap on empty space soon after the first is a double tap.
                            if (hit == null && tappedAt > 0L && tappedAt - lastTap < viewConfiguration.doubleTapTimeoutMillis) {
                                tappedAt = 0L
                                onDoubleTapEmpty()
                            } else if (hit != null) {
                                // A tap on a tile doesn't start a double tap.
                                tappedAt = 0L
                            }
                            return@awaitEachGesture
                        }
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (hit == null) {
                            onLongPressEmpty()
                            return@awaitEachGesture
                        }
                        // Lifted: select it, and let the same finger drag it without letting go.
                        onSelect(hit.first.key)
                        arrange.holding = true
                        val moved =
                            try {
                                moveDrag(down.id, start, hit.first, hit.second, page, g.screen(g.rect(hit.second), side))
                            } finally {
                                arrange.holding = false
                            }
                        // Like Android, a drag drops and finishes; a plain long-press stays in edit mode.
                        if (moved) onSelect(null)
                    }
                },
        ) {
            HorizontalPager(pager, Modifier.fillMaxSize(), key = { pages.getOrElse(it * grid.per) { -it } }) { slot ->
                Row(Modifier.fillMaxSize()) {
                    for (page in pagesAt(slot, pages, grid)) {
                        Box(Modifier.width(with(density) { grid.width.toDp() }).fillMaxHeight()) {
                            TiledPage(page, itemsOn(page), layout, grid, arrange, selected, render, actions, onNoRoom)
                        }
                    }
                }
            }

            // The open folder, over the page it's on: it grows out of its tile and goes back into it.
            val shown = pagesAt(pager.currentPage, pages, grid)
            val openFolder = arrange.folder?.let { key -> shown.firstNotNullOfOrNull { p -> itemsOn(p).firstOrNull { it.key == key } as? Folder } }
            val folderOpen = remember { Animatable(0f) }
            LaunchedEffect(openFolder != null) { folderOpen.animateTo(if (openFolder != null) 1f else 0f, if (openFolder != null) Motion.spatial() else Motion.spatialExit()) }
            val showing by remember { derivedStateOf { folderOpen.value > 0f } }
            // The last one open stays while it closes, with the tile it goes back into.
            val lastFolder = remember { arrayOfNulls<Pair<Folder, IntRect?>>(1) }
            if (openFolder != null) lastFolder[0] = openFolder to layout.cell(openFolder.key)?.let { grid.screen(grid.rect(grid.fit(it, openFolder)), sideOf(openFolder.key, shown)) }
            lastFolder[0]?.takeIf { openFolder != null || showing }?.let { (folder, tile) ->
                val fg = FolderGeometry(width * per, grid.height, grid.cellW, grid.cellH, gap, folder.apps.size, density)
                FolderPanel(
                    folder,
                    fg,
                    render,
                    onRename = { onRenameFolder(folder.key, it) },
                    tile = tile,
                    progress = { folderOpen.value },
                    open = openFolder != null,
                    carried = arrange.carry?.item?.key,
                    landed = arrange::landed,
                )
            }

            // The carried tile floats above the pager, so it stays put while pages turn, and above an open folder it's sorting.
            arrange.carry?.let { carry ->
                val r = grid.rect(carry.cell)
                androidx.compose.runtime.key(carry.item.key) {
                    render(
                        carry.item,
                        Modifier
                            // The finger is read while placing, so following it doesn't recompose the pages.
                            .offset {
                                val at = arrange.finger - carry.grab
                                IntOffset(at.x.roundToInt(), at.y.roundToInt())
                            }
                            .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
                            .zIndex(5f)
                            .graphicsLayer {
                                scaleX = 0.96f
                                scaleY = 0.96f
                                alpha = 0.85f
                            },
                        true,
                    )
                }
            }

            // An app let go of over a folder (or an app, making one) shrinks into it, and the folder pops as it lands.
            arrange.flight?.let { flight ->
                androidx.compose.runtime.key(flight) {
                    val p = remember { Animatable(0f) }
                    LaunchedEffect(Unit) {
                        var landed = false

                        fun land() {
                            if (landed) return
                            landed = true
                            arrange.pop(flight.into)
                            feel.confirm()
                        }
                        try {
                            p.animateTo(1f, Motion.spatialExit()) { if (value > 0.9f) land() }
                        } finally {
                            land()
                            if (arrange.flight === flight) arrange.flight = null
                        }
                    }
                    val to = flight.to.center - IntOffset(flight.from.width / 2, flight.from.height / 2)
                    render(
                        flight.item,
                        Modifier
                            .offset { lerp(flight.from.topLeft, to, p.value) }
                            .size(with(density) { flight.from.width.toDp() }, with(density) { flight.from.height.toDp() })
                            .zIndex(5f)
                            .graphicsLayer {
                                // From the carried tile's look down into the folder's middle.
                                val t = p.value
                                scaleX = 0.96f - 0.76f * t
                                scaleY = scaleX
                                alpha = 0.85f * (1f - t * t)
                            }
                            // Only drawn: a tap on it as it lands doesn't open the app.
                            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } } },
                        true,
                    )
                }
            }
        }
    }
}

/**
 * Where a carried tile would land on [page]. Its own scope: the preview follows the finger from cell to
 * cell, and reading it in the page would recompose every tile on it each time.
 */
@Composable
private fun DropPreview(
    page: Int,
    grid: Grid,
    arrange: Arrange,
) {
    if (arrange.page != page) return
    val cell = arrange.preview ?: return
    val density = LocalDensity.current
    val r = grid.rect(cell)
    // It slides from cell to cell after the finger rather than jumping.
    val at by animateIntOffsetAsState(IntOffset(r.left, r.top), Motion.fastSpatial(), label = "drop preview")
    Box(
        Modifier
            .offset { at }
            .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() })
            // Grouping fills more, so it reads as "into" rather than "in place of".
            .frame(2.dp, Palette.accent, Palette.accent.copy(alpha = if (arrange.grouping) 0.35f else 0.12f)),
    )
}

/** Takes the pointer [id]'s every move until it's lifted, so nothing under the grid gets them. */
private suspend fun AwaitPointerEventScope.consumeUntilUp(id: PointerId) {
    while (true) {
        val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == id } ?: return
        c.consume()
        if (!c.pressed) return
    }
}

/**
 * Where the tile [key] at [rect] is drawn, and how it comes and goes. One that wasn't on its page when the page first
 * showed ([known]) grows in once home shows; one let go of settles from where the finger left it ([Arrange.landed]);
 * one moved slides to its new place (resized, it's just there, as its size can't slide); one being taken off home
 * ([Arrange.leaving]) shrinks away; and one taking an app in ([Arrange.pop]) pops.
 */
@Composable
private fun Modifier.tileMotion(
    key: String,
    rect: IntRect,
    known: MutableSet<String>,
    arrange: Arrange,
): Modifier {
    val landed = remember { arrange.landed(key) }
    val fresh = remember { known.add(key) && landed == null }
    val at = remember { Animatable(landed ?: rect.topLeft, IntOffset.VectorConverter, IntOffset.VisibilityThreshold) }
    val size = remember { arrayOf(rect.size) }
    val resized = size[0] != rect.size
    LaunchedEffect(rect) {
        if (size[0] != rect.size) {
            size[0] = rect.size
            at.snapTo(rect.topLeft)
        } else {
            at.animateTo(rect.topLeft, Motion.spatial())
        }
    }
    val shown = remember { Animatable(if (fresh) 0f else 1f) }
    val leaving = key in arrange.leaving
    val covered = LocalHomeCovered.current
    LaunchedEffect(leaving) {
        if (leaving) {
            shown.animateTo(0f, Motion.exit())
        } else if (shown.value < 1f) {
            // Added from the app list or a page over home: it grows in as home comes back, where it's seen.
            snapshotFlow { covered() }.first { !it }
            shown.animateTo(1f, Motion.spatial())
        }
    }
    val pops = arrange.pops[key] ?: 0
    val popped = remember { intArrayOf(pops) }
    val bump = remember { Animatable(0f) }
    LaunchedEffect(pops) {
        if (pops > popped[0]) {
            popped[0] = pops
            bump.pop()
        }
    }
    return offset { if (resized) rect.topLeft else at.value }.graphicsLayer {
        val s = shown.value
        alpha = s.coerceIn(0f, 1f)
        scaleX = (TILE_FROM + (1f - TILE_FROM) * s) * (1f + POP * bump.value)
        scaleY = scaleX
    }
}

/** How small a tile starts out as it grows in, and shrinks to as it goes. */
private const val TILE_FROM = 0.8f

/** How long a carried tile rests against a side edge before the page turns. */
private const val PAGE_TURN_MS = 600L

/** How soon after it's let go of a tile must show to settle from there. */
private const val LANDING_MS = 500L

/** How long an app dragged in its open folder rests over another place before the apps make way; Launcher3's REORDER_DELAY. */
private const val REORDER_MS = 250L

/** How long it rests outside the folder's panel before the folder closes; Launcher3's ON_EXIT_CLOSE_DELAY. */
private const val FOLDER_EXIT_MS = 400L

/** One home page: its tiles, and while arranging the grid guides, drop preview and selection frame. */
@Composable
private fun TiledPage(
    page: Int,
    items: List<HomeItem>,
    layout: WidgetLayout,
    grid: Grid,
    arrange: Arrange,
    selected: String?,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    actions: @Composable (HomeItem) -> Unit,
    onNoRoom: (HomeItem) -> Unit,
) {
    val density = LocalDensity.current
    val carried = arrange.carry?.item?.key
    // Tiles there when the page first showed just are; one that comes later grows in (tileMotion).
    val known = remember { items.mapTo(HashSet()) { it.key } }
    SideEffect { known.retainAll(items.mapTo(HashSet()) { it.key }) }
    LaunchedEffect(items.map { it.key }, grid.cols, grid.rows) {
        layout.place(items, grid.cols, grid.rows).forEach(onNoRoom)
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pageWidth = constraints.maxWidth
        if (selected != null || (carried != null && arrange.folder == null)) {
            // Grid guides while arranging; not while sorting an open folder, which covers the grid.
            Canvas(Modifier.fillMaxSize()) {
                for (x in 0 until grid.cols) {
                    for (y in 0 until grid.rows) {
                        val r = grid.rect(Cell(x, y, 1, 1))
                        drawRect(
                            Palette.border.copy(alpha = 0.35f),
                            topLeft = Offset(r.left.toFloat(), r.top.toFloat()),
                            size = androidx.compose.ui.geometry.Size(r.width.toFloat(), r.height.toFloat()),
                            style = Stroke(1.dp.toPx()),
                        )
                    }
                }
            }
        }
        // An empty page is just the wallpaper; only a tile being carried there gets a word.
        if (carried != null && items.none { it.key != carried }) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                BasicText(
                    "Drop here",
                    Modifier.clip(CircleShape).background(Palette.popover).padding(horizontal = 16.dp, vertical = 10.dp),
                    style = Mono.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
        if (carried != null) DropPreview(page, grid, arrange)
        for (item in items) {
            // The carried tile is drawn above the pager instead.
            if (item.key == carried) continue
            val cell = layout.cell(item.key)?.let { grid.fit(it, item) } ?: continue
            val rect = grid.rect(cell)
            androidx.compose.runtime.key(item.key) {
                render(
                    item,
                    Modifier
                        .tileMotion(item.key, rect, known, arrange)
                        .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() }),
                    selected == item.key || arrange.swapWith == item.key,
                )
            }
        }
        // Selection frame: handles on each edge for widgets, plus the action bar.
        val sel = items.firstOrNull { it.key == selected }
        val selCell = sel?.let { layout.cell(it.key)?.let { c -> grid.fit(c, it) } }
        if (sel != null && selCell != null && carried == null) {
            val r = grid.rect(selCell)
            val handle = with(density) { 14.dp.roundToPx() }
            if (sel.resizable) {
                Canvas(Modifier.fillMaxSize().zIndex(2f)) {
                    drawRect(
                        Palette.accent,
                        topLeft = Offset(r.left.toFloat(), r.top.toFloat()),
                        size = androidx.compose.ui.geometry.Size(r.width.toFloat(), r.height.toFloat()),
                        style = Stroke(3.dp.toPx()),
                    )
                    for (p in listOf(
                        Offset(r.center.x.toFloat(), r.top.toFloat()),
                        Offset(r.center.x.toFloat(), r.bottom.toFloat()),
                        Offset(r.left.toFloat(), r.center.y.toFloat()),
                        Offset(r.right.toFloat(), r.center.y.toFloat()),
                    )) {
                        drawCircle(Palette.background, handle / 2f + 2.dp.toPx(), p)
                        drawCircle(Palette.accent, handle / 2f, p)
                    }
                }
                // Keep the back gesture off the side handles, so a tile against the screen edge can be resized.
                // Android honours at most 200dp of exclusion per edge.
                val zoneW = with(density) { 48.dp.roundToPx() }
                val zoneH = minOf(r.height, with(density) { 160.dp.roundToPx() })
                for (x in listOf(r.left, r.right)) {
                    Box(
                        Modifier
                            .offset { IntOffset(x - zoneW / 2, r.center.y - zoneH / 2) }
                            .size(with(density) { zoneW.toDp() }, with(density) { zoneH.toDp() })
                            .systemGestureExclusion(),
                    )
                }
            }
            // Action bar above the tile, or below it when the tile is at the top.
            val barAbove = r.top > with(density) { 64.dp.roundToPx() }
            if (!arrange.holding) {
                // Lined up with the tile's left edge, pulled in by however wide the bar turned out when that would
                // run off the page: a lone "Done" for an app at the edge stays next to it.
                val y = with(density) { if (barAbove) r.top - 56.dp.roundToPx() else r.bottom + 8.dp.roundToPx() }
                fun at(width: Int) = IntOffset(r.left.coerceAtMost(pageWidth - width).coerceAtLeast(0), y)
                DisposableEffect(Unit) { onDispose { arrange.bar = null } }
                Box(
                    Modifier
                        .zIndex(3f)
                        .layout { measurable, constraints ->
                            val bar = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                            layout(bar.width, bar.height) { bar.place(at(bar.width)) }
                        }
                        .onSizeChanged { arrange.bar = IntRect(at(it.width), it) },
                ) { actions(sel) }
            }
        }
    }
}
