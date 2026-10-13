package dev.omalauncher.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalWindowInfo
import android.app.WallpaperManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.widgets.AppWidgetItem
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import dev.omalauncher.Runtime
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Image
import dev.omalauncher.widgets.WidgetServices
import androidx.compose.ui.platform.LocalContext
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.content.pm.PackageManager
import android.content.Intent
import android.Manifest
import kotlinx.coroutines.launch
import dev.omalauncher.widgets.editWidgetCommand
import dev.omalauncher.widgets.fixDependenciesCommand

/** Home pages of JSON widgets on a snap grid, bordered and gapped like Omarchy windows. */
@Composable
fun HomeScreen(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
) {
    val engine = runtime.widgets
    val linuxState by runtime.bootstrap.state.collectAsState()
    val arrange = remember { Arrange() }

    /** The tile picked for "move & resize". Kept here: the grid takes the sheet away while a finger holds the tile. */
    var resizing by remember { mutableStateOf<String?>(null) }
    // Pages only exist while they hold something: one emptied goes. An empty page waits after the last only while a
    // tile is carried, to drop it on, and becomes a real page once it's dropped there; widgets that don't fit where
    // they're added go to the next page with room, or a new one (onNoRoom).
    // Unfolded, pages show in pairs: the pager counts pairs, and an odd last page gets an empty partner.
    val per = if (showsTwoPages(LocalWindowInfo.current.containerSize)) 2 else 1
    // A set number of pages (settings › home screen) shows exactly those, and any later page a tile is still on.
    val fixed = LauncherStyle.pageCount
    val carrying = arrange.carry != null
    val pageNumbers =
        (if (fixed > 0) (1..maxOf(fixed, engine.pages.max())).toList() else engine.pages.let { if (carrying && engine.itemsOn(it.last()).isNotEmpty()) it + (it.last() + 1) else it })
            .let { if (it.size % per == 0) it else it + (it.last() + 1) }
    val pager = rememberPagerState { pageNumbers.size / per }
    // A tile dropped on another page: show that page once the page list has caught up.
    var showPage by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(showPage, pageNumbers) {
        val i = showPage?.let(pageNumbers::indexOf) ?: return@LaunchedEffect
        if (i >= 0) pager.scrollToPage(i / per)
        showPage = null
    }

    val terminals = runtime.terminals
    BackHandler(enabled = state.editing != null) { state.editing = null }
    BackHandler(enabled = arrange.folder != null) { arrange.folder = null }
    // launcher("calendar"): the phone's calendar app once events may be read; before that, Android's question.
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) WidgetServices.calendarAccess.value++ }
    val activity = LocalContext.current
    LaunchedEffect(engine) {
        engine.launcherAction = { action ->
            when (action) {
                // "themes" from before the screen was style; widgets still send it.
                "style", "themes" -> state.styleOpen = true
                "agents" -> state.agentsOpen = true
                "store" -> state.storeOpen = true
                "linux" -> state.linuxOpen = true
                "drawer" -> state.open()
                "chat" -> runtime.openChat()
                // The Cal tool once events may be read (it shows them); before that, Android's question.
                "calendar" ->
                    if (activity.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
                        openCalendar(runtime, activity)
                    } else {
                        askCalendar.launch(Manifest.permission.READ_CALENDAR)
                    }
                // A tool by its file name: launcher("tool:pomo").
                else ->
                    if (action.startsWith("tool:")) {
                        engine.tools.firstOrNull { it.file.nameWithoutExtension == action.removePrefix("tool:") }?.let(engine::openTool)
                    }
            }
        }
    }
    // Folding or unfolding keeps the page that was showing: unfolded, the pair it's in; folded, the left one of the pair.
    var shownPer by remember { mutableIntStateOf(per) }
    LaunchedEffect(per) {
        if (per == shownPer) return@LaunchedEffect
        val i = pageNumbers.indexOf(state.currentPage)
        shownPer = per
        if (i >= 0) pager.scrollToPage(i / per)
    }
    // The drawer pins apps to whichever page is showing (the left one of a pair).
    LaunchedEffect(pager.currentPage, pageNumbers) {
        state.currentPage = pageNumbers.getOrElse(pager.currentPage * per) { 1 }
        engine.activePage = state.currentPage
    }
    // The background slides with the pages, like stock launchers. Our live wallpaper gets it through Android.
    val view = LocalView.current
    DisposableEffect(engine, view) {
        engine.view = view
        onDispose { if (engine.view === view) engine.view = null }
    }
    LaunchedEffect(pager, view) {
        val wallpapers = WallpaperManager.getInstance(view.context)
        snapshotFlow {
            val last = pager.pageCount - 1
            val offset = if (last <= 0) 0.5f else ((pager.currentPage + pager.currentPageOffsetFraction) / last).coerceIn(0f, 1f)
            // Also resent when our live wallpaper is picked, which starts out centered.
            offset to runtime.themes.liveWallpaperActive
        }.collect { (offset, live) ->
            state.wallpaperOffset = offset
            if (live) {
                view.windowToken?.let {
                    wallpapers.setWallpaperOffsetSteps(if (pager.pageCount > 1) 1f / (pager.pageCount - 1) else 1f, 1f)
                    wallpapers.setWallpaperOffsets(it, offset, 0.5f)
                }
            }
        }
    }
    // A terminal tile keeps the keyboard only while its page shows.
    LaunchedEffect(pager.currentPage) { terminals.deactivate() }
    // Its shell exited, or the app lost focus: the soft keyboard goes too.
    val typing = terminals.active != null
    LaunchedEffect(typing) { if (!typing) terminals.keyboard?.hide() }
    LaunchedEffect(state.requestedPage) {
        state.requestedPage?.let { if (it < pageNumbers.size) pager.animateScrollToPage(it / per) }
        state.requestedPage = null
    }

    fun remove(item: HomeItem) {
        state.editing = null
        engine.removeFromHome(item)
    }

    val scope = rememberCoroutineScope()

    /** Takes [item] off home and puts the shipped widget at [path] in its place, at its size. */
    fun replace(
        item: HomeItem,
        path: String,
    ) {
        val cell = engine.layout.cell(item.key)
        val page = item.page
        remove(item)
        scope.launch { engine.addBundled(path, page, cell) }
    }

    /** Opens the default agent on the widget's file; with no agent installed, the agents screen instead. */
    fun edit(item: WidgetItem) {
        state.editing = null
        val agent = runtime.agents.default
        if (agent == null) state.agentsOpen = true else runtime.terminal(editWidgetCommand(agent.bin, item.spec), "Edit ${item.spec.name}", agent)
    }

    // Overlays below are siblings of the pager inside this Box, so they never change the page's size.
    val density = LocalDensity.current
    val side = homeSide()
    val turned = homeTurned()
    val sideRoom = sideWidth()
    val barRoom = with(density) { state.barHeight.takeIf { it > 0 }?.toDp() ?: (PromptBarHeight + HomeGap + EdgeGap) }
    // Searcho's card sits between the pages and the bar.
    val dashRoom = with(density) { state.cardHeight.toDp() }
    val screenHeight = with(density) { LocalWindowInfo.current.containerSize.height.toFloat() }
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(
        modifier
            // A swipe up opens the apps.
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { dy -> state.dragBy(-dy / screenHeight) },
                onDragStopped = { velocity -> state.release(velocity, context) },
            ),
    ) {
        TerminalKeyboard(runtime)
    Column(
        Modifier
            .fillMaxSize()
            // Room for the bar, which DesktopScreen draws over the pages (so the keyboard lifts it without shrinking
            // the grid). The grid ends with a gap between tiles; below it the strip, another gap, the bar and the gap
            // to the edge: the bar as measured, since a large font makes it taller. In a phone's landscape they stand beside it instead, on
            // the side portrait's bottom turned to.
            .padding(
                start = if (side == HomeSide.Left) sideRoom else 0.dp,
                end = if (side == HomeSide.Right) sideRoom else 0.dp,
                bottom = if (side != null) 0.dp else barRoom,
            ),
    ) {
        // A pill per page, the one showing wider, along the top of the pages: the bottom is the card's and the bar's.
        if (side == null && pager.pageCount > 1) {
            Row(
                Modifier.fillMaxWidth().height(PageDotsHeight).graphicsLayer { alpha = if (terminals.active == null) 1f else 0f },
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(pager.pageCount) { i ->
                    val shown = i == pager.currentPage
                    Box(Modifier.height(6.dp).width(if (shown) 22.dp else 6.dp).clip(CircleShape).background(Palette.wallpaperText.copy(alpha = if (shown) 0.9f else 0.45f)))
                }
            }
        }
        HomeGrid(
            pager = pager,
            pages = pageNumbers,
            itemsOn = engine::itemsOn,
            layout = engine.layout,
            arrange = arrange,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            selected = state.editing,
            onSelect = {
                state.editing = it
                resizing = null
            },
            actions = { item ->
                // A long press opens the tile's sheet; "Move and resize" goes back to its handles, with a bar to finish.
                var replacing by remember(item.key) { mutableStateOf(false) }
                var deleting by remember(item.key) { mutableStateOf(false) }
                val done = { state.editing = null }
                if (deleting && item is WidgetItem) {
                    ConfirmDialog(
                        "Delete ${tileTitle(item, context)}?",
                        "It goes from home and the app list, with what it saved. This can't be undone.",
                        "delete",
                        onDismiss = { deleting = false },
                    ) {
                        deleting = false
                        done()
                        engine.layout.remove(item.key)
                        engine.deleteOwn(item.spec)
                    }
                }
                when {
                    resizing == item.key -> EditBar { EditAction("Done", Palette.accent, onClick = done) }
                    replacing ->
                        TileSheet("Replace with", "Pick a widget that comes with the app; it takes this one's place and size", onDismiss = done) {
                            // Each as it will look, so the pick isn't a guess.
                            for (path in engine.bundled.filterNot(engine::hasBundled)) {
                                val preview by produceState<ImageBitmap?>(null, path) { value = engine.shippedPreview(path) }
                                PreviewOption(builtInName(path), preview) { replace(item, path) }
                            }
                            SheetRow(Icons.Apps, "More in the widget store") {
                                done()
                                state.storeOpen = true
                            }
                        }
                    else -> {
                        val app = (item as? Shortcut)?.let { s -> runtime.androidApps.apps.firstOrNull { it.component == s.component && it.profile == s.profile } }
                        // As Pixel's: what the tile is at the top, then the app's own shortcuts, then the launcher's
                        // actions, the ones that take it away last and in red.
                        TileSheet(tileTitle(item, context), tileSubtitle(item), onDismiss = done, icon = { TileSheetIcon(runtime, item) }) {
                            val shortcuts = remember(app) { app?.let(runtime.androidApps::shortcuts).orEmpty() }
                            for (shortcut in shortcuts) {
                                SheetRow(Icons.Open, (shortcut.shortLabel ?: shortcut.longLabel ?: shortcut.id).toString()) {
                                    done()
                                    runtime.androidApps.startShortcut(shortcut)
                                }
                            }
                            if (shortcuts.isNotEmpty()) SheetDivider()
                            if (item is WidgetItem && (item.spec.program?.screen != null || engine.isTool(item.spec))) {
                                SheetRow(Icons.Expand, "Open full screen") {
                                    done()
                                    engine.openScreen = item.spec.file.name
                                }
                            }
                            if (item is Folder) SheetRow(Icons.Folder, "Open") {
                                done()
                                arrange.folder = item.key
                            }
                            SheetRow(Icons.Move, if (item.resizable) "Move and resize" else "Move") { resizing = item.key }
                            if (item is WidgetItem) SheetRow(Icons.Edit, "Edit with ${runtime.agents.default?.name ?: "an assistant"}") { edit(item) }
                            if (item is WidgetItem || item is AppWidgetItem) SheetRow(Icons.Refresh, "Replace with another widget") { replacing = true }
                            // As a QR code or link, or (your own) to the store. An agent's tile is a terminal, not a widget to pass on.
                            if (item is WidgetItem && !item.spec.file.name.startsWith("agent-")) {
                                SheetRow(Icons.Share, "Share") {
                                    done()
                                    state.sharing = item.spec
                                }
                            }
                            if (app != null) {
                                SheetRow(Icons.Info, "App info") {
                                    done()
                                    runtime.androidApps.openInfo(app)
                                }
                            }
                            SheetRow(Icons.Close, "Remove from home", Palette.red) { remove(item) }
                            // What the user (or their agent) made can go for good, not just off home.
                            if (item is WidgetItem && engine.isDeletable(item.spec)) SheetRow(Icons.Delete, "Delete widget", Palette.red) { deleting = true }
                        }
                    }
                }
            },
            render = { item, tile, highlighted ->
                when (item) {
                    is WidgetItem -> {
                        WidgetTile(
                            spec = item.spec,
                            instance = engine.instance(item.spec),
                            // As shown: on its side in landscape.
                            cells = engine.layout.cell(item.key)?.let { if (turned) it.h to it.w else it.w to it.h },
                            focused = highlighted,
                            modifier = tile,
                            onTap = { engine.tap(item.spec) },
                            needs = engine.missing[item.spec.file.name].orEmpty(),
                            install = engine.installs[item.spec.file.name],
                            onInstall = { engine.installDependencies(item.spec) },
                            waitsForLinux = if (engine.waitsForLinux(item.spec)) linuxState else null,
                            onInstallLinux = { state.linuxOpen = true },
                            opens = item.spec.program?.screen != null || engine.isTool(item.spec),
                            onFix = { log ->
                                val agent = runtime.agents.default
                                if (agent == null) {
                                    state.agentsOpen = true
                                } else {
                                    runtime.terminal(fixDependenciesCommand(agent.bin, item.spec, log), "Fix ${item.spec.name}", agent)
                                }
                            },
                        )
                    }
                    is Shortcut ->
                        ShortcutTile(
                            shortcut = item,
                            icon = runtime.shortcutIcon(item, LauncherStyle.monochromeIcons),
                            focused = highlighted,
                            modifier = tile,
                            onTap = {
                                // Opening an app from a folder closes the folder, like Android.
                                arrange.folder = null
                                runtime.open(item)
                            },
                            paused = runtime.androidApps.paused(item.profile),
                            clone = runtime.androidApps.cloned(item.profile),
                        )
                    is AppWidgetItem -> AppWidgetTile(engine.appWidgets, item, highlighted, tile)
                    is Folder ->
                        FolderTile(
                            folder = item,
                            icons = item.apps.take(4).map { runtime.shortcutIcon(it, LauncherStyle.monochromeIcons) },
                            focused = highlighted,
                            modifier = tile,
                            onTap = { arrange.folder = item.key },
                        )
                }
            },
            // The glance card's room: home's to swipe and long-press where the card doesn't take the touch.
            room = if (side == null) dashRoom else 0.dp,
            turned = turned,
            side = side,
            per = per,
            onLongPressEmpty = { state.perform(LauncherStyle.longPress, context) },
            onDoubleTapEmpty = { state.perform(LauncherStyle.doubleTap, context) },
            onNoRoom = { item -> showPage = engine.moveToFreePage(item) },
            onMove = { item, page ->
                engine.moveToPage(item, page)
                showPage = page
            },
            onGroup = { app, target -> engine.shortcuts.group(app, target) },
            onReorder = { app, before -> engine.shortcuts.moveBefore(app.key, before) },
            onRenameFolder = engine.shortcuts::rename,
        )
    }

    }
}


/** The name a tile's sheet is titled with: an Android widget's as its app names it, not its class. */
private fun tileTitle(
    item: HomeItem,
    context: android.content.Context,
): String =
    when (item) {
        is WidgetItem -> sentenceCase(item.spec.name)
        is Shortcut -> item.label
        is Folder -> item.name.ifBlank { "Folder" }
        is AppWidgetItem -> runCatching { item.info.loadLabel(context.packageManager) }.getOrNull() ?: item.info.provider.className.substringAfterLast('.')
    }

/** What a tile's sheet says under its name; an app's needs nothing, as Pixel's menus show it. */
private fun tileSubtitle(item: HomeItem): String? =
    when (item) {
        is WidgetItem -> item.spec.program?.meta?.get("description")?.text() ?: "Widget"
        is Shortcut -> if (item.linux != null) "Linux app" else null
        is Folder -> "${item.apps.size} apps"
        is AppWidgetItem -> "Android widget"
    }

/** The tile's picture at the top of its sheet: an app's own icon, otherwise a glyph in a tonal circle. */
@Composable
private fun TileSheetIcon(
    runtime: Runtime,
    item: HomeItem,
) {
    val icon = (item as? Shortcut)?.let { runtime.shortcutIcon(it, false) }
    if (icon != null) {
        Image(icon, null, Modifier.size(40.dp))
    } else {
        val glyph =
            when (item) {
                is Folder -> Icons.Folder
                is Shortcut -> Icons.Apps
                is WidgetItem -> if (runtime.widgets.isTool(item.spec)) toolGlyph(item.spec) else Icons.Toolbox
                is AppWidgetItem -> Icons.Toolbox
            }
        Box(Modifier.size(40.dp).clip(CircleShape).background(Palette.tonal), contentAlignment = Alignment.Center) {
            Image(glyph, null, Modifier.size(20.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Palette.foreground))
        }
    }
}

/** A widget to pick, as its tile will look, with its name under it. */
@Composable
private fun PreviewOption(
    name: String,
    preview: ImageBitmap?,
    onClick: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(LauncherStyle.shape(28.dp)).background(Palette.background).clickable(onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (preview != null) Image(preview, null, Modifier.fillMaxWidth().heightIn(max = 150.dp), contentScale = ContentScale.Fit)
        BasicText(sentenceCase(name), Modifier.padding(start = 4.dp), style = Mono.copy(fontSize = TextSize.Item, fontWeight = FontWeight.SemiBold))
    }
}
