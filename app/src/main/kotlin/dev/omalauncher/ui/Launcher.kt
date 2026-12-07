package dev.omalauncher.ui

import androidx.compose.foundation.LocalIndication

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContent
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.animation.fadeOut
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.pm.PackageManager
import android.Manifest
import dev.omalauncher.widgets.WidgetServices
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalView
import android.view.View
import android.provider.Settings
import android.os.Build
import android.content.Intent
import android.app.Activity
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.newAppCommand
import dev.omalauncher.widgets.newWidgetCommand
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import kotlinx.coroutines.NonCancellable
import kotlin.coroutines.cancellation.CancellationException
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import dev.omalauncher.WEBAPP_COMMAND
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import dev.omalauncher.AndroidApp
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.widgets.checkSecretsCommand
import dev.omalauncher.widgets.editWidgetCommand
import dev.omalauncher.widgets.guestPath
import dev.omalauncher.widgets.publishWidgetCommand
import dev.omalauncher.widgets.reviewSharedWidgetCommand
import dev.omalauncher.widgets.render.LocalHomeCovered
import dev.omalauncher.widgets.render.LocalInputFocus

@Composable
fun LauncherRoot(
    runtime: Runtime,
    state: LauncherState,
) {
    state.bindScope()
    val ready = runtime.launcherReady
    // With our live wallpaper active, or no theme, the window is transparent and Android draws the wallpaper behind it.
    val showOwnBackground = !ready || !(runtime.themes.liveWallpaperActive || runtime.themes.usesDevice)
    Box(
        Modifier
            .fillMaxSize()
            .then(if (showOwnBackground) Modifier.background(Palette.background) else Modifier)
            .onFocusChanged { state.keysFocused = it.hasFocus },
    ) {
        // Glass anywhere on home (cards, the bar, tools' screens) blurs the wallpaper we draw; Android's own
        // (a live one, the device's) it can't.
        val wallpaper = runtime.themes.wallpaper.takeIf { !runtime.themes.liveWallpaperActive && !runtime.themes.usesDevice }
        // shortcut: home's window is taken to start at the screen's top left, as a launcher's full-screen one does.
        val window = LocalWindowInfo.current.containerSize
        val backdrop = remember(wallpaper, window) { wallpaper?.let { Backdrop(it, window) { state.wallpaperOffset } } }
        val system = LocalHapticFeedback.current
        val haptics = remember(system) { SettingHapticFeedback(system) }
        CompositionLocalProvider(
            LocalBackdrop provides backdrop,
            LocalHapticFeedback provides haptics,
            LocalIconPlate provides runtime.androidApps.packPlate,
            LocalSheetDock provides state,
            LocalIndication provides DefaultStateLayer,
        ) {
            if (ready) DesktopScreen(runtime, state) else SetupScreen(runtime)
        }
    }
}

@Composable
private fun DesktopScreen(
    runtime: Runtime,
    state: LauncherState,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    // Something that needs Linux was asked for (a terminal, Super+Enter): offer to install it.
    LaunchedEffect(runtime.linuxWanted) {
        if (runtime.linuxWanted) {
            runtime.linuxWanted = false
            state.close()
            state.linuxOpen = true
        }
    }
    WidgetRequests(runtime, state)
    // What Back closes now, by the page's name (PageTransition's back) so it can follow a predictive back swipe.
    fun backStep(): Pair<String, () -> Unit> =
        when {
            // Screens opened from settings return to it; settings itself is last.
            state.shared != null -> "shared" to { state.shared = null }
            state.sharing != null -> "sharing" to { state.sharing = null }
            state.linuxOpen -> "linux" to { state.linuxOpen = false }
            state.licensesOpen -> "licenses" to { state.licensesOpen = false }
            state.hiddenAppsOpen -> "hidden apps" to { state.hiddenAppsOpen = false }
            state.permissionsOpen -> "permissions" to { state.permissionsOpen = false }
            state.agentsOpen -> "agents" to { state.agentsOpen = false }
            state.storeOpen -> "store" to { state.storeOpen = false }
            state.styleOpen -> "style" to { state.styleOpen = false }
            state.packagesOpen -> "packages" to { state.packagesOpen = false }
            // Only while settings shows: a page left over from settings closed another way mustn't swallow a Back.
            state.settingsOpen && state.settingsPage?.parent != null -> "settings subpage" to { state.settingsPage = state.settingsPage?.parent }
            state.settingsOpen && state.settingsPage != null -> "settings page" to { state.settingsPage = null }
            state.settingsOpen -> "settings" to { state.settingsOpen = false }
            runtime.widgets.openScreen != null -> "mini app" to { runtime.widgets.openScreen = null }
            state.chatOpen != null -> "chat" to { state.chatOpen = null }
            // Search, as Google's: the keyboard takes the first Back, the next one closes the panel (and clears it, below).
            else -> PANEL to {
                focusManager.clearFocus()
                state.close()
            }
        }
    // Full-screen pages open over home: home sits a little back behind them, as Android's screens do behind the one in
    // front, and comes forward as the last one goes (under a back swipe, with the finger).
    val openPages =
        listOf(
            state.settingsOpen, state.storeOpen, state.styleOpen, state.packagesOpen, state.agentsOpen, state.permissionsOpen,
            state.hiddenAppsOpen, state.licensesOpen, state.linuxOpen, state.shared != null, state.sharing != null, runtime.widgets.openScreen != null,
        ).count { it }
    val pageDepth = remember { Animatable(0f) }
    LaunchedEffect(openPages > 0) { pageDepth.animateTo(if (openPages > 0) 1f else 0f, depthMotion()) }
    // Under a back swipe on the last page, with the finger; let go of for Back, on from there as the page goes.
    val pagesOpen = rememberUpdatedState(openPages)
    LaunchedEffect(Unit) {
        snapshotFlow { if (BackSwipe.swiping && pagesOpen.value == 1 && BackSwipe.target in PAGE_NAMES) 1f - backEased(BackSwipe.progress) else null }
            .collect { v -> v?.let { pageDepth.snapTo(it) } }
    }
    PredictiveBackHandler { swipe ->
        val (page, close) = backStep()
        // The app list sinks a little as the swipe goes, as Pixel's does, and closes from there.
        val panel = page == PANEL && state.drawer.value > 0f
        BackSwipe.reset()
        BackSwipe.target = page
        BackSwipe.swiping = true
        var startY = Float.NaN
        try {
            swipe.collect { e ->
                BackSwipe.fromLeft = e.swipeEdge == BackEventCompat.EDGE_LEFT
                BackSwipe.progress = e.progress
                if (startY.isNaN()) startY = e.touchY
                BackSwipe.lift = e.touchY - startY
                if (panel) state.drawer.snapTo(1f - e.progress * PANEL_BACK)
            }
            // Let go of for Back: the page leaves from where it got to (its page clears BackSwipe once it's gone).
            BackSwipe.swiping = false
            close()
            if (page !in PAGE_NAMES && page != "settings page" && page != "settings subpage") BackSwipe.reset()
        } catch (e: CancellationException) {
            // Let go of: back into place.
            withContext(NonCancellable) {
                if (panel) state.open()
                // Back into place, the lift with it.
                val from = BackSwipe.progress
                val lift = BackSwipe.lift
                animate(from, 0f, animationSpec = Motion.fastSpatial()) { v, _ ->
                    BackSwipe.progress = v
                    BackSwipe.lift = if (from > 0f) lift * v / from else 0f
                }
                BackSwipe.reset()
            }
            throw e
        }
    }

    val haptics = rememberHaptics()
    // The app list answers as it opens: let go of a swipe up, or the bar tapped.
    LaunchedEffect(state) { snapshotFlow { state.drawer.targetValue >= 1f }.drop(1).filter { it }.collect { haptics.open() } }

    fun launch(hit: AppHit) {
        haptics.open()
        runtime.usage.record(hit.key)
        state.query = ""
        state.closeNow()
        when (hit) {
            is AppHit.Linux -> runtime.launch(hit.app)
            is AppHit.Android -> runtime.androidApps.open(hit.app)
            is AppHit.Builtin ->
                when {
                    hit.id.startsWith(TOOL) -> runtime.widgets.tools.firstOrNull { it.file.name == hit.id.removePrefix(TOOL) }?.let(runtime.widgets::openTool)
                    hit.id.startsWith(SCREEN) -> runtime.widgets.openScreen = hit.id.removePrefix(SCREEN)
                    hit.id == "settings" -> state.settingsOpen = true
                    hit.id == "chat" -> state.chatOpen = runtime.chatSession()
                    hit.id == "store" -> state.storeOpen = true
                    // Linux's app store; without Linux, its install sheet.
                    hit.id == "packages" -> if (runtime.bootstrap.state.value == LinuxState.Installed) state.packagesOpen = true else state.linuxOpen = true
                    // Agents live in Linux: without it, its install sheet.
                    else -> state.agentsOpen = true
                }
            // A widget found by name: home turns to its page.
            is AppHit.Widget -> state.requestedPage = shownPages(runtime.widgets).indexOf(hit.spec.page).takeIf { it >= 0 }
        }
    }

    if (!runtime.themes.liveWallpaperActive) {
        runtime.themes.wallpaper?.let { bmp ->
            // Read while drawing, so swiping pages only redraws this. Blurs as the app grid opens, as GNOME's overview does.
            Canvas(
                Modifier.fillMaxSize().graphicsLayer {
                    val radius = state.drawer.value * LauncherStyle.drawerBlur.radius.toPx()
                    renderEffect = if (radius > 1f) BlurEffect(radius, radius) else null
                },
            ) {
                val src = wallpaperCrop(bmp.width, bmp.height, size.width.toInt(), size.height.toInt(), state.wallpaperOffset)
                drawImage(
                    bmp,
                    srcOffset = IntOffset(src.left, src.top),
                    srcSize = IntSize(src.width(), src.height()),
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    filterQuality = FilterQuality.Medium,
                )
            }
        }
    }
    // Settings › appearance: the wallpaper, ours or Android's, a little darker under home.
    if (LauncherStyle.wallpaperDim > 0) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = LauncherStyle.wallpaperDim / 100f)))
    SystemBarFrames()
    // In DeX or a window of its own (split screen, a tablet's pop-up view), hiding the bars would take the screen over.
    val windowed = dev.omalauncher.isDesktopMode(LocalConfiguration.current) || (LocalView.current.context as? Activity)?.isInMultiWindowMode == true
    StatusBar(LauncherStyle.statusBar || windowed)
    val covered = remember(state) { { state.homeCovered || runtime.widgets.openScreen != null } }
    // Only the pages home shows widgets.
    val pages = LauncherStyle.home == HomeLayout.Pages
    // Widgets on hidden pages pause; with only the bar on home, every one does.
    LaunchedEffect(pages) { runtime.widgets.pagesShown = pages }
    LaunchedEffect(pages, LauncherStyle.hero) { runtime.widgets.heroWidget = LauncherStyle.hero.takeIf { !pages && it.endsWith(".owl") } }
    CompositionLocalProvider(LocalHomeCovered provides covered) {
        // Home fades out as the app list comes up, so only the (blurred) wallpaper shows through it, as in GNOME's overview,
        // and settles back into place on the way back from an app.
        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val back = state.arrival.value
                    val open = state.drawer.value.coerceIn(0f, 1f)
                    alpha = (1f - open) * (0.5f + back * 0.5f)
                    // Sinks a little as the app list or a page comes over it, for depth, and rises back as it goes.
                    scaleX = (0.95f + back * 0.05f) * (1f - open * 0.06f) * (1f - pageDepth.value * PAGE_DEPTH)
                    scaleY = scaleX
                }.safePadding()
                // Faded out under the app list, it's still there: keys stay in the list rather than reaching it.
                .focusProperties { onEnter = { if (state.drawer.value > 0f) cancelFocusChange() } }
                .focusGroup(),
        ) {
            // Linux setup while it runs, or why it stopped: above every home style and page, until it's done.
            SetupCard(runtime, onOpen = { state.linuxOpen = true }, Modifier.padding(horizontal = 12.dp).padding(top = 8.dp, bottom = 4.dp))
            // The bar and the glance card are drawn over home's bottom: the pages leave room for them (HomeScreen), and
            // so do the other styles, so nothing of theirs sits behind the card. Those keep the bar at the bottom in a
            // phone's landscape too: only the pages fold it into a rail.
            val below = with(LocalDensity.current) { (state.barHeight.takeIf { it > 0 }?.toDp() ?: (PromptBarHeight + 12.dp)) + state.cardHeight.toDp() }
            when (LauncherStyle.home) {
                HomeLayout.Pages -> HomeScreen(runtime, state, Modifier.weight(1f))
                HomeLayout.Minimal -> MinimalHome(runtime, state, ::launch, Modifier.weight(1f).padding(bottom = below))
                HomeLayout.Bar -> BarHome(runtime, state, Modifier.weight(1f).padding(bottom = below))
            }
        }
    }

    // Only whether it shows is read here; the animation itself runs in the layer, without recomposing.
    val panelShown by remember(state) { derivedStateOf { state.drawer.value > 0.01f } }
    // The bar's card turns from the glance to the shortcuts once the list is well on its way (a third up), or at once
    // when it's opening by itself (a tap on the bar), not at the first pixel of a swipe.
    val searching by remember(state) { derivedStateOf { state.drawer.value > 0.35f || (state.drawer.isRunning && state.drawer.targetValue >= 1f) } }
    // Closed (Back, a tap beside it, a swipe down), search starts over next time, as Google's does.
    LaunchedEffect(panelShown) {
        if (!panelShown) {
            state.query = ""
            state.appSearch = null
        }
    }
    val search by remember(runtime, state) { derivedStateOf { searchApps(runtime, state.query) } }
    val highlighted = search.highlighted(state.picked)

    val renaming = remember { mutableStateOf<AndroidApp?>(null) }
    val folderPicking = remember { mutableStateOf<AppHit?>(null) }
    // Linux apps and widgets the user asked to uninstall or delete, waiting on their yes.
    val uninstalling = remember { mutableStateOf<dev.omalauncher.linux.LinuxApp?>(null) }
    val deleting = remember { mutableStateOf<dev.omalauncher.widgets.WidgetSpec?>(null) }
    val scope = rememberCoroutineScope()
    val handlers =
        remember(runtime, state, context) {
            AppHandlers(
                launch = ::launch,
                pin = { hit ->
                    haptics.confirm()
                    // The minimal home is a list of names: the app joins it, at its end. Elsewhere it's a tile on the
                    // page that's showing.
                    if (LauncherStyle.home == HomeLayout.Minimal) {
                        val keys = minimalApps(runtime, context).map { it.key }
                        if (keys.size >= MINIMAL_APPS) {
                            android.widget.Toast.makeText(context, "Home holds $MINIMAL_APPS apps: long-press one there to remove it", android.widget.Toast.LENGTH_LONG).show()
                        } else {
                            runtime.homeApps.set(keys + hit.key)
                        }
                    } else {
                        when (hit) {
                            is AppHit.Linux -> runtime.widgets.shortcuts.addLinux(hit.app, state.currentPage)
                            is AppHit.Android -> runtime.widgets.shortcuts.addAndroid(hit.app, state.currentPage)
                            is AppHit.Builtin -> runtime.widgets.tools.firstOrNull { TOOL + it.file.name == hit.id }?.let { runtime.widgets.pinTool(it, state.currentPage) }
                            is AppHit.Widget -> {}
                        }
                    }
                    state.close()
                },
                info = { app ->
                    state.closeNow()
                    runtime.androidApps.openInfo(app)
                },
                uninstall = { app -> runtime.androidApps.uninstall(app) },
                hide = { app -> runtime.androidApps.hide(app) },
                rename = { app -> renaming.value = app },
                folderOf = { hit -> runtime.folders.folderOf(hit.key)?.name },
                toFolder = { hit -> folderPicking.value = hit },
                unfolder = { hit ->
                    haptics.tick()
                    runtime.folders.remove(listOf(hit.key))
                },
                shortcuts = { app ->
                    runtime.androidApps.shortcuts(app).map { shortcut ->
                        (shortcut.shortLabel ?: shortcut.longLabel ?: shortcut.id).toString() to {
                            state.query = ""
                            state.closeNow()
                            runtime.androidApps.startShortcut(shortcut)
                        }
                    }
                },
                screenTime = { app ->
                    state.closeNow()
                    // Digital Wellbeing's page for the app; phones without it get the app's info instead.
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APP_USAGE_SETTINGS)
                                .putExtra(Intent.EXTRA_PACKAGE_NAME, app.component.packageName)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.onFailure { runtime.androidApps.openInfo(app) }
                },
                pinned = { hit ->
                    if (LauncherStyle.home == HomeLayout.Minimal) minimalApps(runtime, context).any { it.key == hit.key } else homeShortcut(runtime, hit) != null
                },
                unpin = { hit ->
                    haptics.tick()
                    if (LauncherStyle.home == HomeLayout.Minimal) {
                        runtime.homeApps.set(minimalApps(runtime, context).map { it.key } - hit.key)
                    } else {
                        homeShortcut(runtime, hit)?.let(runtime.widgets::removeFromHome)
                    }
                },
                assistant = { if (chatApp(runtime).isNotEmpty()) ASSISTANT else null },
                ask = { hit ->
                    state.query = ""
                    state.closeNow()
                    // Only a start: the user says what to do in it, and sends it.
                    state.chatOpen = runtime.chatSession().also { it.draft = "In ${hit.label}, " }
                },
                hideOther = { hit -> runtime.hiddenApps.hide(hit.key, hit.label) },
                uninstallLinux = { app -> uninstalling.value = app },
                pinToSystem =
                    if (dev.omalauncher.SystemShortcuts.canPin(context)) {
                        { app -> if (!runtime.pinToSystemHome(app)) android.widget.Toast.makeText(context, "The phone's home screen didn't take ${app.name}", android.widget.Toast.LENGTH_SHORT).show() }
                    } else {
                        null
                    },
                // A web app goes with its folder; a Linux app with its package.
                packaged = { app -> app.isWebApp || linuxPackageFiles(runtime, app).any { java.io.File(runtime.proot.rootfs, it.removePrefix("/")).exists() } },
                widget = { hit ->
                    val file = hit.id.removePrefix(TOOL).removePrefix(SCREEN)
                    runtime.widgets.specs.firstOrNull { it.file.name == file }
                },
                removeWidget = { spec -> runtime.widgets.removeFromHome(dev.omalauncher.widgets.WidgetItem(spec)) },
                widgetOnHome = { spec -> runtime.widgets.isOnHome(spec) },
                uninstallable = { spec -> !runtime.widgets.isShippedTool(spec) },
                uninstallWidget = { spec -> deleting.value = spec },
            )
        }
    // Settings › app list: once what's typed matches a single app, it opens, a moment later in case more is typed.
    LaunchedEffect(search) {
        val only = search.hits.singleOrNull() ?: return@LaunchedEffect
        if (!LauncherStyle.openSingleMatch || Calculator.isSum(state.query)) return@LaunchedEffect
        delay(350)
        handlers.launch(only)
    }

    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    SideEffect { state.heightPx = screenHeight }
    if (panelShown) {
        // GNOME's overview: the blurred wallpaper under the apps, as clear and blurred as settings › app list says.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = state.drawer.value.coerceAtMost(1f) }
                .background(Palette.background.copy(alpha = LauncherStyle.drawerTransparency.alpha))
                // No press layer: the whole screen would flash as the list goes. Keys move between the apps, not to it.
                .focusProperties { canFocus = false }
                .clickable(interactionSource = null, indication = null) { state.close() }
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { dy -> state.dragBy(-dy / screenHeight) },
                    onDragStopped = { velocity -> state.settle(velocity) },
                )
                // Sideways between the personal and work tabs, when there's a work profile.
                .swipeTabs(runtime, state),
        )
    }
    // The bar and the panel above it; the keyboard lifts both. Nothing here takes touches while the panel is closed,
    // except the bar. At the bottom in every orientation, as in portrait; a phone on its side, too short for the glance
    // card, shows the bar alone and narrower.
    val compact = pages && phoneLandscape()
    Column(
        Modifier
            .fillMaxSize()
            .safePadding()
            .imePadding()
            .then(if (compact) Modifier.wrapContentWidth().widthIn(max = ReadingWidth) else Modifier),
    ) {
        // As Searcho's home: the glance card's pages on the bar's own card, over the field. The pages keep room for
        // them (cardHeight, kept while searching), so home's widgets stay put as the panel opens and closes.
        if (compact) SideEffect { state.cardHeight = 0 }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            if (panelShown) {
                AppPanel(
                    runtime = runtime,
                    state = state,
                    search = search,
                    highlighted = highlighted,
                    handlers = handlers,
                    // It rises out of the bar's card, under the finger: slid down by what's left to open, and cut off
                    // at the bar's top edge so it comes from behind it, its rounded top whole all the way.
                    // Solid all the way, and as wide as the bar it comes out of, so the two stay one card.
                    // An arrow with nothing focused, as after a tap in it, starts in the list.
                    modifier = Modifier.onSizeChanged { state.panelHeight = it.height }.riseFromBar(foot = BarCorner) { state.drawer.value }.holdsKeys(enters = false, traps = false),
                )
            }
        }
        // Hidden while a terminal tile types: it would sit on the keyboard, over the tile. The chat has the bar's card
        // to itself while it's open, its own line in the field's place.
        if (runtime.terminals.active == null && state.chatOpen == null) {
            // Insets itself by the grid gap, so it lines up with the tiles and the gap still takes taps.
            PromptBar(
                runtime,
                state,
                search = search,
                highlighted = highlighted,
                onLaunch = handlers.launch,
                // On the bar's card: the glance card's pages while home shows, the shortcuts while searching, one
                // turning into the other as the panel opens.
                top = {
                    // The glance on home; with the list open, the shortcuts until typing starts, then nothing, so
                    // what's found has their room too.
                    val top = if (!searching) BarTop.Glance else if (state.query.isBlank()) BarTop.Shortcuts else BarTop.None
                    AnimatedContent(
                        top,
                        // The old one goes quickly first, so the two never show over each other; the card's height follows,
                        // the field under them staying where it is.
                        transitionSpec = {
                            (fadeIn(tween(Motion.MEDIUM, delayMillis = BAR_SWAP_OUT)) + slideInVertically(Motion.spatial()) { it / 4 }) togetherWith
                                fadeOut(tween(BAR_SWAP_OUT)) using SizeTransform(clip = true) { _, _ -> Motion.spatial() }
                        },
                        label = "bar top",
                    ) { shown ->
                        when {
                            // Only as tall as the row, so the list and what's found sit right on it, with no gap left over.
                            shown == BarTop.Shortcuts && LauncherStyle.barShortcuts.isNotEmpty() ->
                                Box(Modifier.height(ShortcutsHeight), contentAlignment = Alignment.Center) {
                                    BarShortcuts(runtime, state, onAsk = { state.promptRequest = PromptRequest.Send })
                                }
                            shown == BarTop.Glance && !compact ->
                                Box(Modifier.onSizeChanged { state.cardHeight = it.height }) { SearchCard(runtime, framed = false) }
                            else -> Spacer(Modifier.fillMaxWidth())
                        }
                    }
                },
            )
        }
    }

    // Full-screen panels draw over the bar.
    ThemesOverlay(runtime, state)
    StyleErrors(runtime.style)

    uninstalling.value?.let { app ->
        ConfirmDialog(
            "Uninstall ${app.name}?",
            if (app.isWebApp) "The app and what it saved go for good." else "Its Linux package goes, with what only it needed.",
            "uninstall",
            onDismiss = { uninstalling.value = null },
        ) {
            uninstalling.value = null
            scope.launch {
                if (app.isWebApp) {
                    withContext(Dispatchers.IO) { uninstallWebApp(runtime, app) }
                } else {
                    val owner = linuxPackageFiles(runtime, app).firstNotNullOfOrNull { runtime.pacman.owner(it) }
                    if (owner != null && runtime.pacman.remove(owner)) {
                        // The launcher's own entry for it (Lazygit's) would stay behind, running nothing.
                        java.io.File(runtime.proot.applications, "${app.id}.desktop").delete()
                    }
                }
                runtime.refreshApps()
            }
        }
    }
    deleting.value?.let { spec ->
        ConfirmDialog(
            "Uninstall ${sentenceCase(spec.name)}?",
            "It leaves home and the app list for good, with what it saved.",
            "uninstall",
            onDismiss = { deleting.value = null },
        ) {
            deleting.value = null
            runtime.widgets.uninstall(spec)
        }
    }
    renaming.value?.let { app ->
        TextDialog(
            "rename",
            app.label,
            "rename",
            hint = "Leave it empty for ${runtime.androidApps.originalLabel(app)}.",
            allowBlank = true,
            onDismiss = { renaming.value = null },
        ) { name ->
            renaming.value = null
            runtime.androidApps.rename(app, name)
        }
    }
    folderPicking.value?.let { hit -> FolderPicker(runtime, hit) { folderPicking.value = null } }
}

/**
 * What widgets and mini apps ask of the launcher (launcher("store"), the calendar, haptic()), on every home style:
 * set here rather than by the pages, which the minimal and bar homes don't show.
 */
@Composable
private fun WidgetRequests(
    runtime: Runtime,
    state: LauncherState,
) {
    val engine = runtime.widgets
    val activity = LocalContext.current
    // launcher("calendar"): the phone's calendar app once events may be read; before that, Android's question.
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) WidgetServices.calendarAccess.value++ }
    val askCalendarWrite = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> WidgetServices.calendarWritable(activity, granted) }
    // A widget's calls("request") or sms("request"), from a tap: its contacts' names and numbers.
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) WidgetServices.contactsAccess.value++ }
    // Cleared with home, as the view below is: the engine outlives the activity these capture.
    DisposableEffect(engine) {
        val handle: (String) -> Unit = { action ->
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
                // Leave to add events to the phone's calendar: asked by a widget picking one to sync with, or by addEvent.
                WidgetServices.CALENDAR_WRITE -> askCalendarWrite.launch(Manifest.permission.WRITE_CALENDAR)
                // A tool by its file name: launcher("tool:pomo").
                else ->
                    if (action.startsWith("tool:")) {
                        engine.tools.firstOrNull { it.file.nameWithoutExtension == action.removePrefix("tool:") }?.let(engine::openTool)
                    }
            }
        }
        engine.launcherAction = handle
        val contacts = { askContacts.launch(Manifest.permission.READ_CONTACTS) }
        engine.askContacts = contacts
        onDispose {
            if (engine.launcherAction === handle) engine.launcherAction = null
            if (engine.askContacts === contacts) engine.askContacts = null
        }
    }
    // The home screen's view, for widgets' haptic(): View haptics follow the user's touch feedback setting.
    val view = LocalView.current
    DisposableEffect(engine, view) {
        engine.view = view
        onDispose { if (engine.view === view) engine.view = null }
    }
}

/**
 * Deletes a web app: its folder, only if it's one of ~/apps (agents make them there; anything else could be the
 * user's), and its desktop entry, which takes it out of the list. Blocking.
 */
private fun uninstallWebApp(
    runtime: Runtime,
    app: dev.omalauncher.linux.LinuxApp,
) {
    val dir = app.exec.removePrefix("$WEBAPP_COMMAND ").trim().trim('"', '\'').replaceFirst(Regex("^~"), "/root")
    val apps = java.io.File(runtime.proot.home, "apps")
    val folder = runtime.proot.hostFile(dir).canonicalFile
    if (folder.parentFile == apps.canonicalFile) folder.deleteRecursively()
    java.io.File(runtime.proot.applications, "${app.id}.desktop").delete()
}

/** Linux apps that can't be uninstalled from the list: the terminal, home's fetch and Files, which the launcher needs. */
private val ESSENTIAL_LINUX = setOf("foot", "fastfetch", "pilot-files")

/**
 * Guest paths a package would own if [app] comes from one: its own entry, or the program the launcher's entry for it
 * runs (Lazygit's). None for the launcher's essentials and the assistants, which their own screen installs.
 */
private fun linuxPackageFiles(
    runtime: Runtime,
    app: dev.omalauncher.linux.LinuxApp,
): List<String> {
    val program = app.exec.substringBefore(' ').takeIf { it.isNotEmpty() && '/' !in it && it != "bash" }
    if (app.id in ESSENTIAL_LINUX || runtime.agents.installed.any { it.bin == program }) return emptyList()
    return listOfNotNull("/usr/share/applications/${app.id}.desktop", program?.let { "/usr/bin/$it" })
}

/**
 * What style.toml got wrong, at the top over everything, like Hyprland's bar for config errors: errors.txt is out
 * of sight without a terminal. A tap hides the problems shown; new ones show again.
 */
@Composable
private fun StyleErrors(style: StyleStore) {
    var hidden by remember { mutableStateOf(emptySet<String>()) }
    val shown = style.errors.filterNot { it in hidden }
    if (shown.isEmpty()) return
    Box(Modifier.fillMaxSize().safePadding().padding(PanelGap), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = ReadingWidth)
                .fillMaxWidth()
                .clip(LauncherStyle.shape(28.dp))
                .background(Palette.surface)
                .clickable { hidden = hidden + shown }
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            BasicText("style.toml: ${if (shown.size == 1) "1 problem" else "${shown.size} problems"}", style = Mono.copy(color = Palette.red, fontWeight = FontWeight.SemiBold))
            for (line in shown.take(MAX_ERRORS)) BasicText(line, style = Mono.copy(fontSize = TextSize.Small))
            val more = if (shown.size > MAX_ERRORS) "${shown.size - MAX_ERRORS} more in errors.txt · " else ""
            BasicText("${more}Tap to hide", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
    }
}

private const val MAX_ERRORS = 3

/** How long the bar card's top takes to fade out before the other one comes in, in ms. */
internal const val BAR_SWAP_OUT = 90

/** What's on the bar's card over the field. */
private enum class BarTop { Glance, Shortcuts, None }

/** The bar's shortcuts' row while the list is open: their 44dp circles and a little room. */
private val ShortcutsHeight = 56.dp

/** Back's name for the app list and search ([BackSwipe]). */
private const val PANEL = "panel"

/** How far a full back swipe lowers the app list before it's let go. */
private const val PANEL_BACK = 0.15f

@Composable
private fun ThemesOverlay(
    runtime: Runtime,
    state: LauncherState,
) {
    // A widget's screen first: what it opens (themes, agents) draws on top of it.
    // Tools and widgets' screens are glass over the wallpaper, as home's cards; one may raise the keyboard as it opens.
    // Every full-screen page arrives and leaves the same way (PageTransition).
    PageTransitionFor(runtime.widgets.screenInstance(), back = "mini app") { (spec, inst) ->
        CompositionLocalProvider(LocalInputFocus provides true) {
            WidgetScreenPanel(spec, inst, onDismiss = { runtime.widgets.openScreen = null })
        }
    }
    // A terminal tile that was tapped, full screen; Back (home's) puts it back.
    // It comes as pages do; it goes at once, as its window is drawn back in the tile then.
    PageTransitionFor(runtime.terminals.active, exit = ExitTransition.None) { term ->
        val widget = runtime.widgets.specs.firstOrNull { runtime.widgets.instance(it)?.owns(term) == true }
        FullScreenTerminal(term, widget?.name?.let(::sentenceCase) ?: "Terminal", runtime.keyboard)
    }
    // Claude Code's chat, in the launcher's own UI; closing it keeps the session running for next time.
    // The chat rises by itself as it opens; closed with Back, it sinks away as a swipe down sends it.
    // The chat comes out of the bar and goes back into it by itself (AgentChatScreen); closed from outside, it fades.
    PageTransitionFor(state.chatOpen, enter = EnterTransition.None, exit = fadeOut(tween(Motion.SHORT))) { session ->
        AgentChatScreen(
            runtime,
            session,
            onDismiss = { state.chatOpen = null },
            onSwitch = { agent ->
                runtime.agents.choose(agent)
                runtime.themes.setSearchEngine(null)
                state.chatOpen = runtime.chatSession()
            },
            onAgents = { state.agentsOpen = true },
        )
    }
    // A long press on home: what stock launchers offer there, each one tap away.
    if (state.homeMenuOpen) {
        TileSheet("Home", null, onDismiss = { state.homeMenuOpen = false }) {
            // Each row closes the menu for what it opens.
            fun closing(open: () -> Unit): () -> Unit = {
                state.homeMenuOpen = false
                open()
            }
            SheetRow(Icons.Appearance, "Wallpaper & style", onClick = closing { state.styleOpen = true })
            SheetRow(Icons.Toolbox, "Widget Store", onClick = closing { state.storeOpen = true })
            SheetRow(Icons.Agent, "Make a widget", onClick = closing { make(runtime, state, Making.Widget, "") })
            SheetRow(Icons.Apps, "Pages", onClick = closing { state.pagesOpen = true })
            SheetRow(Icons.Gear, "Settings", onClick = closing { state.settingsOpen = true })
        }
    }
    if (state.pagesOpen) PagesSheet(runtime, state, onDismiss = { state.pagesOpen = false })
    // Settings first so the screens it opens draw on top of it.
    PageTransition(state.settingsOpen, back = "settings") {
        SettingsScreen(
            runtime,
            page = state.settingsPage,
            onPage = { state.settingsPage = it },
            onDismiss = { state.settingsOpen = false },
            onStyle = { state.styleOpen = true },
            onPackages = { state.packagesOpen = true },
            onStore = { state.storeOpen = true },
            onNewWidget = { state.describing = true },
            onNewApp = { state.describingApp = true },
            onLinux = { state.linuxOpen = true },
            onLicenses = { state.licensesOpen = true },
            onHiddenApps = { state.hiddenAppsOpen = true },
            onAgents = { state.agentsOpen = true },
            onPermissions = { state.permissionsOpen = true },
        )
    }
    PageTransition(state.hiddenAppsOpen, back = "hidden apps") { HiddenAppsScreen(runtime, onDismiss = { state.hiddenAppsOpen = false }) }
    PageTransition(state.permissionsOpen, back = "permissions") { PermissionsScreen(onDismiss = { state.permissionsOpen = false }) }
    PageTransition(state.packagesOpen, back = "packages") { PackagesScreen(runtime, onDismiss = { state.packagesOpen = false }) }
    PageTransition(state.styleOpen, back = "style") { StyleScreen(runtime, onDismiss = { state.styleOpen = false }) }
    if (state.describingApp) {
        // As for widgets: what to build first, so the agent can build it without asking.
        TextDialog(
            "new app",
            "",
            "build it",
            hint = "What should it do? \"A tip calculator\", \"a markdown notes app\", \"a pomodoro timer\"…",
            onDismiss = { state.describingApp = false },
        ) { description ->
            state.describingApp = false
            make(runtime, state, Making.App, description)
        }
    }
    if (state.describing) {
        // What it should do comes first, so the agent can build it without asking.
        TextDialog(
            "make a widget",
            "",
            "make it",
            hint = "What should it do? \"A water tracker with a daily goal of 8\", \"a tip calculator\", \"bitcoin price\"…",
            onDismiss = { state.describing = false },
        ) { description ->
            state.describing = false
            make(runtime, state, null, description)
        }
    }
    PageTransition(state.storeOpen, back = "store") {
        StoreScreen(
            runtime.widgets,
            runtime.agents.installed,
            state.currentPage,
            runtime.themes.picked,
            onMake = { make(runtime, state, Making.Widget, it) },
            // Home, with the new tile on the page that was showing.
            onAdded = { state.closeScreens() },
            onDismiss = { state.storeOpen = false },
        )
    }
    PageTransition(state.licensesOpen, back = "licenses") { LicensesScreen(onDismiss = { state.licensesOpen = false }) }
    PageTransition(state.linuxOpen, back = "linux") { LinuxScreen(runtime, onDismiss = { state.linuxOpen = false }) }
    PageTransitionFor(state.shared, back = "shared") { link ->
        SharedWidgetScreen(
            runtime.widgets,
            link,
            state.currentPage,
            // Stays open underneath, to add it once the agent has had its say.
            onReview = { path ->
                val agent = runtime.agents.default
                if (agent == null) state.agentsOpen = true else runtime.terminal(reviewSharedWidgetCommand(agent.bin, path), "Review widget", agent)
            },
            onDismiss = { state.shared = null },
        )
    }
    PageTransitionFor(state.sharing, back = "sharing") { spec ->
        ShareWidgetScreen(
            spec,
            // Only your own: a widget from the store or from someone else isn't yours to submit.
            onPublish =
                if (!runtime.widgets.isOwnWidget(spec)) {
                    null
                } else {
                    {
                        state.sharing = null
                        // The default agent opens a pull request (or an issue) on the store repo.
                        val agent = runtime.agents.default
                        if (agent == null) state.agentsOpen = true else runtime.terminal(publishWidgetCommand(agent.bin, spec), "Publish ${spec.name}", agent)
                    }
                },
            // Closes the screen: what the agent changes would be shared from a fresh one.
            onCheck = {
                state.sharing = null
                val agent = runtime.agents.default
                if (agent == null) state.agentsOpen = true else runtime.terminal(checkSecretsCommand(agent.bin, spec), "Check ${spec.name}", agent)
            },
            onDismiss = { state.sharing = null },
        )
    }
    PageTransition(state.agentsOpen, back = "agents") {
        AgentsScreen(
            runtime,
            onDismiss = { state.agentsOpen = false },
            onOpen = { agent ->
                state.agentsOpen = false
                runtime.terminal(agent.bin, agent.name, agent)
            },
        )
    }
}

/** [hit]'s shortcut on home (maybe in a folder), or null if it isn't there; tools aren't shortcuts. */
private fun homeShortcut(
    runtime: Runtime,
    hit: AppHit,
): dev.omalauncher.widgets.Shortcut? {
    val key =
        when (hit) {
            is AppHit.Android -> dev.omalauncher.widgets.androidShortcutKey(hit.app)
            is AppHit.Linux -> dev.omalauncher.widgets.linuxShortcutKey(hit.app)
            is AppHit.Builtin, is AppHit.Widget -> return null
        }
    return runtime.widgets.shortcuts.items.firstOrNull { it.key == key }
}

/**
 * Edits a widget with the agent, in the chat (../docs/WIDGETS.md): it opens with a draft naming the widget and its file,
 * for the user to say what to change; with a [problem] (its packages didn't install) the fix is asked for at once.
 * An agent the chat can't run gets a terminal on the widget instead; without Linux or an agent, their setup.
 */
internal fun editWidget(
    runtime: Runtime,
    state: LauncherState,
    spec: dev.omalauncher.widgets.WidgetSpec,
    problem: String? = null,
) {
    val agent = runtime.agents.default
    state.editing = null
    when {
        !runtime.bootstrap.isInstalled -> state.linuxOpen = true
        agent == null -> state.agentsOpen = true
        agent.bin in CHAT_AGENTS -> {
            state.closeScreens()
            val chat = runtime.chatSession()
            val about = "my \"${sentenceCase(spec.name)}\" widget (${spec.guestPath()})"
            if (problem != null) chat.send("Fix $about: $problem") else chat.draft = "Change $about: "
            state.chatOpen = chat
        }
        problem != null -> runtime.terminal(editWidgetCommand(agent.bin, spec, problem), "Fix ${spec.name}", agent)
        else -> runtime.terminal(editWidgetCommand(agent.bin, spec), "Edit ${spec.name}", agent)
    }
}

/**
 * Has the default agent make [making] (null: a widget or tool, as the dialog asks) that does [description]: in the
 * chat for Claude Code, in a terminal for the others. With nothing described yet, asks what it should do first;
 * agents run in Linux, so without it, or without an agent, opens the way to get them.
 */
internal fun make(
    runtime: Runtime,
    state: LauncherState,
    making: Making?,
    description: String,
) {
    if (description.isBlank()) {
        if (making == Making.App) state.describingApp = true else state.describing = true
        return
    }
    val agent = runtime.agents.default
    when {
        !runtime.bootstrap.isInstalled -> state.linuxOpen = true
        agent == null -> state.agentsOpen = true
        agent.bin in CHAT_AGENTS -> {
            state.closeScreens()
            val chat = runtime.chatSession()
            chat.send(if (making == Making.App) "Make me an app: $description" else "Make me a widget: $description")
            state.chatOpen = chat
        }
        else -> {
            state.closeScreens()
            if (making == Making.App) {
                runtime.terminal(newAppCommand(agent.bin, description), "New app", agent)
            } else {
                runtime.terminal(newWidgetCommand(agent.bin, description), "New widget", agent)
            }
        }
    }
}

/** Clear of the system bars and of the camera cutout, which landscape puts at a side. */
@Composable
private fun Modifier.safePadding() = windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))

/**
 * Bands behind Android's status bar and navigation bar, so its clock, notification icons and gesture handle sit on
 * the same glass as home's tiles rather than on the wallpaper. Each fills its bar out to the screen's edges, with the
 * tiles' border only along the side facing them, a gap away. Under the drawer and full-screen panels, which cover the
 * bars themselves.
 */
@Composable
private fun SystemBarFrames() {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val status = WindowInsets.statusBars
    val nav = WindowInsets.navigationBars
    with(density) {
        val top = status.getTop(density).toDp()
        val bottom = nav.getBottom(density).toDp()
        // Three-button navigation stands at a side in a phone's landscape.
        val left = nav.getLeft(density, direction).toDp()
        val right = nav.getRight(density, direction).toDp()
        val status = Style.STATUS_BAR
        val navigation = Style.NAVIGATION_BAR
        Box(Modifier.fillMaxSize()) {
            // Thinner than that leaves no room for a band: a gesture bar hidden in the system's settings, say.
            fun Dp.band() = takeIf { it >= 8.dp }
            val across = Modifier.fillMaxWidth()
            top.band()?.let { Band(across.align(Alignment.TopCenter).height(it), status) { w -> Rect(0f, size.height - w, size.width, size.height) } }
            bottom.band()?.let { Band(across.align(Alignment.BottomCenter).height(it), navigation) { w -> Rect(0f, 0f, size.width, w) } }
            // Between the top and bottom ones, a gap from each. Left and right of the screen, whichever way text runs.
            val between = Modifier.fillMaxSize().padding(top = top + EdgeGap, bottom = bottom + EdgeGap)
            left.band()?.let { Band(between.wrapContentWidth(AbsoluteAlignment.Left).width(it), navigation) { w -> Rect(size.width - w, 0f, size.width, size.height) } }
            right.band()?.let { Band(between.wrapContentWidth(AbsoluteAlignment.Right).width(it), navigation) { w -> Rect(0f, 0f, w, size.height) } }
        }
    }
}

/**
 * [bar]'s band, the tiles' glass unless style.toml says otherwise, and its border only where [line]
 * says: the side facing the tiles. Nothing when the bar isn't framed.
 */
@Composable
private fun Band(
    modifier: Modifier,
    bar: Style.Bar,
    line: DrawScope.(width: Float) -> Rect,
) {
    val fill = LauncherStyle.barFill(bar) ?: return
    val border = LauncherStyle.barLine(bar)
    val width = LauncherStyle.barLineWidth(bar)
    Box(
        modifier.background(fill).drawBehind {
            if (border == null || width == 0.dp) return@drawBehind
            val r = line(width.toPx())
            drawRect(border, r.topLeft, r.size)
        },
    )
}

/** Shows or hides Android's status bar over the launcher; hidden, a swipe down from the top edge shows it for a moment. */
@Composable
private fun StatusBar(shown: Boolean) {
    val view = LocalView.current
    LaunchedEffect(shown) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = window.insetsController ?: return@LaunchedEffect
            if (shown) {
                bars.show(android.view.WindowInsets.Type.statusBars())
            } else {
                bars.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                bars.hide(android.view.WindowInsets.Type.statusBars())
            }
        } else {
            @Suppress("DEPRECATION")
            view.systemUiVisibility = if (shown) 0 else View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }
}
