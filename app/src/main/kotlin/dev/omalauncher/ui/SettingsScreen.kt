package dev.omalauncher.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectDragGestures
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableFloatStateOf
import dev.omalauncher.IconPack
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.offset
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import dev.omalauncher.BuildConfig
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Image
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxState

/** Settings' categories, each a page of its own off the top one, as Android's Settings app has them. */
enum class SettingsPage(
    val title: String,
    /** The page Back goes to: a category's own page for one inside it, else the top. */
    val parent: SettingsPage? = null,
) {
    Home("home screen"),
    AppList("app list"),
    Style("wallpaper & style"),
    Gestures("gestures"),
    Making("assistant & making"),
    Linux("linux"),
    About("about"),

    /** Inside Home: the glance card's pages, and the search bar's shortcuts. */
    Glance("glance card", Home),
    Search("search shortcuts", Home),
}

/**
 * The launcher's settings, opened from the gear next to the drawer's search, structured as Android's Settings
 * app: a top page of categories, each with what's in it, and a page per category ([page]; null is the top).
 */
@Composable
fun SettingsScreen(
    runtime: Runtime,
    page: SettingsPage?,
    /** Opens a category's page, or the top page again with null. */
    onPage: (SettingsPage?) -> Unit,
    onDismiss: () -> Unit,
    onStyle: () -> Unit,
    onPackages: () -> Unit,
    onStore: () -> Unit,
    /** Asks what to make, then has the agent make the widget or tool. */
    onNewWidget: () -> Unit,
    /** Asks what to build, then has the agent build the Linux app. */
    onNewApp: () -> Unit,
    onLinux: () -> Unit,
    onLicenses: () -> Unit,
    onHiddenApps: () -> Unit,
    onAgents: () -> Unit,
    onPermissions: () -> Unit,
) {
    val context = LocalContext.current
    val linux by runtime.bootstrap.state.collectAsState()
    val installed = linux == LinuxState.Installed
    val linuxStatus =
        when (val l = linux) {
            LinuxState.Installed -> "installed · remove"
            is LinuxState.Installing -> "installing" + (l.progress?.let { " ${(it * 100).toInt()}%" } ?: "") + " · ${l.stage.label}"
            is LinuxState.Failed -> "setup stopped · retry"
            LinuxState.Removing -> "removing…"
            // Linux starting up: saying "not installed" here made users think it was gone.
            LinuxState.Checking -> "checking…"
            LinuxState.NotInstalled -> "not installed · install Linux for terminal apps and agents"
        }
    val store = runtime.themes
    val apps = runtime.androidApps
    val theme = if (store.usesDevice) "device default" else store.current?.title ?: "theme"
    if (installed) LaunchedEffect(Unit) { runtime.updates.check() }
    // Kept while a category is open, so Back lands where the user was.
    val topScroll = rememberScrollState()
    // Kept too: Back from a result's page comes back to the results, as Pixel's settings search does.
    var search by remember { mutableStateOf("") }

    fun open(entry: SettingEntry) = entry.page?.let(onPage) ?: onPermissions()

    // A category slides in from the end and Back slides it out the way it came, following a back swipe, as
    // Android's settings do, rather than the one page cut to the other.
    PageSwitch(page?.let { it.parent ?: it }, back = "settings page") { top ->
        if (top == null) {
            OverlayPanel("settings", onDismiss, contentWidth = ReadingWidth) {
                Column(Modifier.verticalScroll(topScroll).padding(bottom = 24.dp)) {
                    val results = remember(search) { searchSettingEntries(search) }
                    SearchField(search, { search = it }, onGo = { results.firstOrNull()?.let(::open) }, "Search settings", Modifier.padding(top = 4.dp, bottom = 8.dp))
                    if (search.isNotBlank()) {
                        // Every matching row across the pages; a tap opens its page.
                        if (results.isEmpty()) {
                            // Not Pilot OS's: maybe the phone's, which its own settings pages answer.
                            val phone = remember(search) { searchSettings(search) }
                            BasicText("No Pilot OS settings match", Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 12.dp), style = Mono.copy(color = Palette.muted, textAlign = TextAlign.Center))
                            if (phone.isNotEmpty()) {
                                SettingsCard(phone, onDone = {})
                            } else {
                                GroupCard({ NavRow(Icons.Gear, "android settings", "look for it in the phone's own") { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
                            }
                        } else {
                            Spacer(Modifier.height(4.dp))
                            GroupCard(*results.map { entry -> @Composable { NavRow(pageIcon(entry.page), entry.title, entry.page?.title ?: "permissions") { open(entry) } } }.toTypedArray())
                        }
                    } else {
                        TopPageRows(runtime, installed, linuxStatus, theme, onPage, onPermissions)
                    }
                }
            }
            return@PageSwitch
        }

        // A page inside a category's (Home's glance card) comes over it the same way, and Back takes it off again.
        PageSwitch(page?.takeIf { it.parent == top }, back = "settings subpage") { sub ->
        val page = sub ?: top
        OverlayPanel(page.title, onDismiss = { onPage(page.parent) }, contentWidth = ReadingWidth) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                when (page) {
                    SettingsPage.Home -> {
                        // The home styles setup offered, one tap apart.
                        GroupTitle("home style")
                        HomeStyleGrid(store, store.wallpaper)
                        Group(
                            "layout",
                            { ChoiceRow(Icons.Copy, "pages", listOf("automatic", "1", "2", "3", "4", "5"), LauncherStyle.pageCount.coerceIn(0, 5)) { store.setPageCount(it) } },
                            { SwitchRow(Icons.Info, "status bar", LauncherStyle.statusBar, store::setStatusBar) },
                        )
                        // The two lists of things to pick and order, each on its own page, so this one stays short.
                        val glancePages = LauncherStyle.glanceOrder.filter { it !in LauncherStyle.glanceHidden }
                        val shortcuts = LauncherStyle.shortcutOrder.filter { it !in LauncherStyle.shortcutHidden }
                        Group(
                            "above the bar",
                            { NavRow(Icons.Agent, "glance card", if (glancePages.size == 1) "today" else "today and ${glancePages.size - 1} more pages") { onPage(SettingsPage.Glance) } },
                            {
                                NavRow(Icons.Search, "search shortcuts", if (LauncherStyle.shortcuts) "${shortcuts.size} above the field while searching" else "off") { onPage(SettingsPage.Search) }
                            },
                        )
                    }
                    SettingsPage.Glance -> {
                        // What the card above search swipes through, and in what order; a page with settings has a gear. Today's
                        // is always there and first: it's where the assistant, the time and the weather are.
                        val order = LauncherStyle.glanceOrder
                        var clockSettings by remember { mutableStateOf(false) }
                        var editingPlace by remember { mutableStateOf<Int?>(null) }
                        val places = LauncherStyle.weatherPlaces
                        if (clockSettings) {
                            TileSheet("World clock", "Its two places; the weather page shows the first one's", onDismiss = { clockSettings = false }) {
                                SheetRow(Icons.Globe, "Here · " + places[0].ifBlank { "where you are" }) {
                                    clockSettings = false
                                    editingPlace = 0
                                }
                                SheetRow(Icons.Globe, "Second · " + places[1].ifBlank { "none" }) {
                                    clockSettings = false
                                    editingPlace = 1
                                }
                            }
                        }
                        editingPlace?.let { i ->
                            TextDialog(
                                if (i == 0) "Your place" else "Second place",
                                places[i],
                                "save",
                                hint = if (i == 0) "A city, or empty for where you are" else "A city for the world clock, or empty for none",
                                allowBlank = true,
                                onDismiss = { editingPlace = null },
                            ) { place ->
                                editingPlace = null
                                store.setWeatherPlace(i, place)
                            }
                        }
                        // Its rows go in order by dragging them by their handles.
                        GroupTitle("pages, in order")
                        DragGroupCard(
                            order.size,
                            onMove = { from, to -> store.setGlancePages(order.moved(from, to), LauncherStyle.glanceHidden) },
                            movable = { order[it] != GlancePage.Date },
                        ) { i, handle ->
                            val page = order[i]
                            PickRow(
                                page.icon,
                                page.label,
                                on = page !in LauncherStyle.glanceHidden,
                                onToggle = { on -> store.setGlancePages(order, if (on) LauncherStyle.glanceHidden - page else LauncherStyle.glanceHidden + page) },
                                handle = handle.takeIf { page != GlancePage.Date },
                                onSettings = if (page == GlancePage.Clock) ({ clockSettings = true }) else null,
                                locked = page == GlancePage.Date,
                            )
                        }
                    }
                    SettingsPage.Search -> {
                        // The bar's shortcuts while searching, as the glance card's pages: which, and in what order.
                        val shortcutOrder = LauncherStyle.shortcutOrder
                        val shortcutHidden = LauncherStyle.shortcutHidden
                        GroupTitle("above the field, in order")
                        DragGroupCard(
                            if (LauncherStyle.shortcuts) shortcutOrder.size else 0,
                            onMove = { from, to -> store.setShortcutOrder(shortcutOrder.moved(from, to), shortcutHidden) },
                            header = { SwitchRow(Icons.Search, "shortcuts while searching", LauncherStyle.shortcuts, store::setShortcuts) },
                        ) { i, handle ->
                            val shortcut = shortcutOrder[i]
                            PickRow(
                                shortcut.icon,
                                shortcut.label,
                                on = shortcut !in shortcutHidden,
                                onToggle = { on -> store.setShortcutOrder(shortcutOrder, if (on) shortcutHidden - shortcut else shortcutHidden + shortcut) },
                                handle = handle,
                            )
                        }
                        // Which apps "search in apps" holds: at most MAX_IN_APP_SEARCH, the others wait until one is off.
                        val choices = inAppSearchChoices(runtime)
                        if (LauncherStyle.shortcuts && BarShortcut.Apps !in shortcutHidden && choices.isNotEmpty()) {
                            val picked = inAppSearches(runtime).map { it.first.pkg }
                            // The picked ones in their order, which dragging changes, then the rest.
                            val listed = picked.mapNotNull { pkg -> choices.firstOrNull { it.first.pkg == pkg } } + choices.filter { it.first.pkg !in picked }
                            GroupTitle("search in apps")
                            DragGroupCard(
                                listed.size,
                                onMove = { from, to -> runtime.themes.setInAppSearch(picked.moved(from, to)) },
                                movable = { it < picked.size },
                            ) { i, handle ->
                                val (search, app) = listed[i]
                                val on = search.pkg in picked
                                PickRow(
                                    Icons.Search,
                                    app.label,
                                    on = on,
                                    onToggle = { turnOn -> runtime.themes.setInAppSearch(if (turnOn) picked + search.pkg else picked - search.pkg) },
                                    handle = handle,
                                    enabled = on || picked.size < MAX_IN_APP_SEARCH,
                                )
                            }
                        }
                                        }
                    SettingsPage.AppList -> {
                        Group(
                            "look",
                            { ChoiceRow(Icons.TextFile, "style", listOf("text", "icons"), if (LauncherStyle.textAppList) 0 else 1) { store.setTextAppList(it == 0) } },
                        )
                        // Folders are made by hand from an app's menu (or by an agent, android folder); this files the rest at once.
                        Group(
                            "folders",
                            {
                                NavRow(Icons.Folder, "sort into folders", "files apps that aren't in one; yours stay put") {
                                    val filed = runtime.folders.sort(apps.apps.map { it.listKey to apps.autoFolderOf(it) })
                                    android.widget.Toast.makeText(context, if (filed == 0) "Nothing new to sort" else "Sorted $filed apps into folders", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            },
                        )
                        Group(
                            "finding apps",
                            { SwitchRow(Icons.Forward, "open single match", LauncherStyle.openSingleMatch, store::setOpenSingleMatch) },
                            {
                                NavRow(Icons.Hidden, "hidden apps", (apps.hidden.size + runtime.hiddenApps.all.size).let { if (it == 0) "none · long-press an app to hide it" else "$it hidden from the app list" }, onHiddenApps)
                            },
                        )
                    }
                    SettingsPage.Style -> {
                        // Asked of the package manager off the main thread, so the page opens without a stall; blank until then.
                        val packs by produceState(emptyList<Pair<String?, String>>()) {
                            value = listOf<Pair<String?, String>>(null to "none") + withContext(Dispatchers.IO) { IconPack.installed(context) }
                        }
                        Group("theme", { NavRow(Icons.Appearance, "wallpaper and themes", "$theme · launcher, widgets, Linux and Android", onStyle) })
                        Group(
                            "icons",
                            { ChoiceRow(Icons.Apps, "icon pack", packs.map { it.second }, packs.indexOfFirst { it.first == apps.iconPack }.coerceAtLeast(0)) { runtime.useIconPack(packs[it].first) } },
                            { SwitchRow(Icons.Image, "monochrome icons", LauncherStyle.monochromeIcons, store::setMonochromeIcons) },
                        )
                        Group(
                            "effects",
                            { ChoiceRow(Icons.Appearance, "dim wallpaper", DIM_LEVELS.map { if (it == 0) "off" else "$it%" }, DIM_LEVELS.indexOf(LauncherStyle.wallpaperDim).coerceAtLeast(0)) { store.setWallpaperDim(DIM_LEVELS[it]) } },
                            { ChoiceRow(Icons.Image, "transparency", Transparency.entries.map { it.label }, LauncherStyle.drawerTransparency.ordinal) { store.setDrawerTransparency(Transparency.entries[it]) } },
                            { SwitchRow(Icons.Appearance, "blur", LauncherStyle.drawerBlur != Blur.Off) { store.setDrawerBlur(if (it) Blur.Strong else Blur.Off) } },
                        )
                    }
                    SettingsPage.Gestures -> {
                        Group(
                            "on empty space",
                            { ChoiceRow(Icons.Search, "swipe up", SWIPE_UP.map { it.label }, SWIPE_UP.indexOf(LauncherStyle.swipeUp).coerceAtLeast(0)) { store.setSwipeUp(SWIPE_UP[it]) } },
                            { ChoiceRow(Icons.Chevron, "swipe down", GESTURES.map { it.label }, GESTURES.indexOf(LauncherStyle.swipeDown)) { store.setSwipeDown(GESTURES[it]) } },
                            { ChoiceRow(Icons.Check, "double tap", GESTURES.map { it.label }, GESTURES.indexOf(LauncherStyle.doubleTap)) { store.setDoubleTap(GESTURES[it]) } },
                            { ChoiceRow(Icons.Gear, "long press", LONG_PRESS.map { it.label }, LONG_PRESS.indexOf(LauncherStyle.longPress).coerceAtLeast(0)) { store.setLongPress(LONG_PRESS[it]) } },
                        )
                        BasicText(
                            "Locking the screen needs Pilot OS on in accessibility settings.",
                            Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                        Group(
                            "feel",
                            { ChoiceRow(Icons.Touch, "haptic feedback", HapticLevel.entries.map { it.label }, HapticLevel.entries.indexOf(LauncherStyle.haptics)) { store.setHaptics(HapticLevel.entries[it]) } },
                        )
                        BasicText(
                            "Subtle: only when something happens. Full: small steps too.",
                            Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                    }
                    SettingsPage.Making -> {
                        Group(
                            "make",
                            { NavRow(Icons.Agent, "make a widget", "a tile for home that opens as a mini app", onNewWidget) },
                            { NavRow(Icons.Terminal, "make an app", "a web app the assistant builds", onNewApp) },
                        )
                        Group(
                            "stores",
                            { NavRow(Icons.Toolbox, "Widget Store", "widgets and mini apps to add", onStore) },
                            { NavRow(Icons.Folder, "Linux apps", if (installed) "from Arch Linux and the AUR" else "needs Linux: set it up first", if (installed) onPackages else onLinux) },
                        )
                        // Letting agents use the phone is in Permissions, with the rest of what Android has to allow.
                        Group("assistants", { NavRow(Icons.Search, "assistants and search", "install assistants, pick a search engine", onAgents) }, { PhoneAssistantRow() })
                    }
                    SettingsPage.Linux -> {
                        if (installed) {
                            GroupTitle("updates")
                            UpdatesRow(runtime)
                            SetupUpdates(runtime)
                        }
                        Group("system", { NavRow(Icons.Terminal, "linux", linuxStatus, onLinux) })
                    }
                    SettingsPage.About -> {
                        // The page is About already: no section label over its one card.
                        Spacer(Modifier.height(8.dp))
                        GroupCard(
                            { NavRow(Icons.TextFile, "licenses", "open source software in Pilot OS", onLicenses) },
                            {
                                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RowIcon(Icons.Info)
                                    BasicText("Version", Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
                                    BasicText(BuildConfig.VERSION_NAME, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Item))
                                }
                            },
                        )
                    }
                }
            }
        }
        }
    }
}

/** A top-level settings row, as Android's Settings app has them: an icon in a tonal circle, the name, and what's inside. */
@Composable
private fun CategoryRow(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon, Palette.tonal)
        Column(Modifier.weight(1f)) {
            BasicText(sentenceCase(title), style = Mono.copy(fontSize = TextSize.Large))
            BasicText(sentenceCase(summary), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Settings' top page without a search: the suggestion cards while there's something to do, then the categories. */
@Composable
private fun TopPageRows(
    runtime: Runtime,
    installed: Boolean,
    linuxStatus: String,
    theme: String,
    onPage: (SettingsPage?) -> Unit,
    onPermissions: () -> Unit,
) {
    val context = LocalContext.current
    // A suggestion card at the top, as Android's, only while there's something to do.
    if (installed) {
        val updates = runtime.updates
        if ((updates.pending?.count ?: 0) > 0 || updates.job is JobState.Working) UpdatesRow(runtime)
        SetupUpdates(runtime)
    }
    Spacer(Modifier.height(4.dp))
    GroupCard(
        { CategoryRow(Icons.Apps, SettingsPage.Home, "${LauncherStyle.home.label} home, glance card, search shortcuts", onPage) },
        { CategoryRow(Icons.TextFile, SettingsPage.AppList, "${if (LauncherStyle.textAppList) "text" else "icons"}, folders, hidden apps", onPage) },
        { CategoryRow(Icons.Appearance, SettingsPage.Style, "$theme, icon pack, blur", onPage) },
        { CategoryRow(Icons.Touch, SettingsPage.Gestures, "swipe down, double tap, long press, haptics", onPage) },
    )
    Spacer(Modifier.height(12.dp))
    GroupCard(
        { CategoryRow(Icons.Agent, SettingsPage.Making, listOfNotNull(runtime.agents.default?.let { ASSISTANT }, "make widgets and apps, stores").joinToString(), onPage) },
        { CategoryRow(Icons.Terminal, SettingsPage.Linux, if (installed) "installed, system updates" else linuxStatus, onPage) },
    )
    Spacer(Modifier.height(12.dp))
    GroupCard(
        { CategoryRow(Icons.Shield, "permissions", if (BuildConfig.FULL_CONTROL) "microphone, phone control, notifications and more" else "microphone, contacts, notifications and more", onPermissions) },
        { CategoryRow(Icons.Gear, "android settings", "the phone's system settings") { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
        { CategoryRow(Icons.Info, SettingsPage.About, "version ${BuildConfig.VERSION_NAME}, licenses", onPage) },
    )
}

/** A category's icon, as its row on the top page has it; null is the permissions screen. */
private fun pageIcon(page: SettingsPage?): ImageVector =
    when (page) {
        SettingsPage.Home -> Icons.Apps
        SettingsPage.Glance -> Icons.Agent
        SettingsPage.Search -> Icons.Search
        SettingsPage.AppList -> Icons.TextFile
        SettingsPage.Style -> Icons.Appearance
        SettingsPage.Gestures -> Icons.Touch
        SettingsPage.Making -> Icons.Agent
        SettingsPage.Linux -> Icons.Terminal
        SettingsPage.About -> Icons.Info
        null -> Icons.Shield
    }

/** A top-level row opening [page]. */
@Composable
private fun CategoryRow(
    icon: ImageVector,
    page: SettingsPage,
    summary: String,
    onPage: (SettingsPage?) -> Unit,
) = CategoryRow(icon, page.title, summary) { onPage(page) }

/** What a swipe up can open: the app list either way, ready to type or to browse. */
private val SWIPE_UP = listOf(Gesture.Apps, Gesture.Search)

/** The gestures a swipe down or a double tap can do; the app list has its own swipe (up). */
private val GESTURES = listOf(Gesture.None, Gesture.Notifications, Gesture.Lock, Gesture.Search, Gesture.Apps)

/** A long press opens these settings unless set otherwise. */
private val LONG_PRESS = listOf(Gesture.Menu, Gesture.Settings) + GESTURES

/** How much darker the wallpaper can be drawn, in percent. */
private val DIM_LEVELS = listOf(0, 20, 35, 50)

/** A GNOME preferences group: a bold title over its rows on one card, a hairline between them. */
@Composable
internal fun Group(
    title: String,
    vararg rows: @Composable () -> Unit,
) {
    GroupTitle(title)
    GroupCard(*rows)
}

/** Something a list picks and orders (the glance card's pages, the search shortcuts): on or off, and an arrow moving it a place earlier (the first has none). */
@Composable
private fun PickRow(
    icon: ImageVector,
    label: String,
    on: Boolean,
    onToggle: (Boolean) -> Unit,
    /** Where a drag moves it ([DragGroupCard]'s handle); null when it can't move. */
    handle: Modifier?,
    /** False dims it and takes no taps: the list has all it can hold. */
    enabled: Boolean = true,
    /** Its own settings (the world clock's places), behind a gear beside it; null when it has none. */
    onSettings: (() -> Unit)? = null,
    /** Always on, where it is: no switch and no taps (today's glance page). */
    locked: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled && !locked) { onToggle(!on) }.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        BasicText(sentenceCase(label), Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item, color = if (on) Palette.foreground else Palette.muted))
        if (onSettings != null) IconButton(Icons.Gear, "$label settings", onClick = onSettings)
        Spacer(Modifier.width(4.dp))
        if (!locked) Switch(on)
        // A handle to drag it up or down the list by, rather than arrows.
        Box(Modifier.size(48.dp).then(handle ?: Modifier), contentAlignment = Alignment.Center) {
            if (handle != null) Image(Icons.Menu, "drag $label", Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.muted))
        }
    }
}

/** A section's label: accent, sentence case, above its card. */
@Composable
internal fun GroupTitle(title: String) =
    BasicText(
        sentenceCase(title),
        Modifier.padding(start = 8.dp, top = 24.dp, bottom = 8.dp),
        style = Mono.copy(color = Palette.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    )

/** A group's rows on one rounded card with a hairline edge, a hairline between them. */
@Composable
internal fun GroupCard(vararg rows: @Composable () -> Unit) {
    // Rows that come and go with a setting (a switch showing its options) open and close the card on a spring, its
    // rounded foot going with it, rather than the card jumping to its new height.
    Column(Modifier.fillMaxWidth().clip(LauncherStyle.shape(28.dp)).background(Palette.surface).animateContentSize(Motion.spatial())) {
        rows.forEachIndexed { i, row ->
            if (i > 0) Box(Modifier.padding(start = 64.dp).fillMaxWidth().height(1.dp).background(Palette.border))
            row()
        }
    }
}

/**
 * A [GroupCard] whose [count] rows are put in order by dragging: a row's handle (the modifier [row] is given) picks it
 * up, it follows the finger over the others, which make room for it, a tick for each place passed, and it's put down
 * where it was let go ([onMove], from and to). [header] goes on top, staying put; [movable] says which rows can move,
 * and where to (a row moves only among movable ones).
 */
@Composable
internal fun DragGroupCard(
    count: Int,
    onMove: (from: Int, to: Int) -> Unit,
    header: (@Composable () -> Unit)? = null,
    movable: (Int) -> Boolean = { true },
    row: @Composable (index: Int, handle: Modifier?) -> Unit,
) {
    val haptics = rememberHaptics()
    var dragging by remember { mutableStateOf<Int?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Int, Int>() }
    // The latest of these, for a drag outliving the composition it started in: after a move, the next one moves the
    // list as it is now, not as it was.
    val currentCount by rememberUpdatedState(count)
    val currentMovable by rememberUpdatedState(movable)
    val currentOnMove by rememberUpdatedState(onMove)
    // Where it would go now: past half of a neighbour, it takes that one's place.
    val target by remember {
        derivedStateOf {
            val from = dragging ?: return@derivedStateOf null
            var t = from
            var left = offset
            while (left > 0 && t + 1 < currentCount && currentMovable(t + 1)) {
                val h = heights[t + 1] ?: break
                if (left > h / 2f) {
                    left -= h
                    t++
                } else {
                    break
                }
            }
            while (left < 0 && t - 1 >= 0 && currentMovable(t - 1)) {
                val h = heights[t - 1] ?: break
                if (-left > h / 2f) {
                    left += h
                    t--
                } else {
                    break
                }
            }
            t
        }
    }
    LaunchedEffect(Unit) { snapshotFlow { target }.drop(1).collect { if (it != null) haptics.tick() } }
    Column(Modifier.fillMaxWidth().clip(LauncherStyle.shape(28.dp)).background(Palette.surface)) {
        if (header != null) header()
        for (i in 0 until count) {
            val from = dragging
            val to = target
            // The others make room: a row between where it was and where it's going moves by its height.
            val shift =
                when {
                    from == null || to == null || i == from -> 0f
                    from < to && i in (from + 1)..to -> -(heights[from] ?: 0).toFloat()
                    from > to && i in to until from -> (heights[from] ?: 0).toFloat()
                    else -> 0f
                }
            val room by animateFloatAsState(shift, Motion.fastSpatial(), label = "room")
            val held = i == from
            val lift by animateFloatAsState(if (held) 1f else 0f, Motion.fastSpatial(), label = "lift")
            Box(
                Modifier
                    .onSizeChanged { heights[i] = it.height }
                    .zIndex(if (held) 1f else 0f)
                    .graphicsLayer {
                        // Put down, the list is in its new order at once: no row slides back from where it made room.
                        translationY = if (held) offset else if (from == null) 0f else room
                        scaleX = 1f + lift * 0.02f
                        scaleY = scaleX
                        shadowElevation = lift * 8.dp.toPx()
                        shape = LauncherStyle.shape(16.dp)
                    }.background(Palette.surface),
            ) {
                Column {
                    if (i > 0 || header != null) Box(Modifier.padding(start = 64.dp).fillMaxWidth().height(1.dp).background(if (lift > 0f) Color.Transparent else Palette.border))
                    val handle =
                        if (movable(i)) {
                            Modifier.pointerInput(i, count) {
                                detectDragGestures(
                                    onDragStart = {
                                        dragging = i
                                        offset = 0f
                                        haptics.lift()
                                    },
                                    onDragEnd = {
                                        val t = target
                                        dragging = null
                                        offset = 0f
                                        if (t != null && t != i) {
                                            haptics.drop()
                                            currentOnMove(i, t)
                                        }
                                    },
                                    onDragCancel = {
                                        dragging = null
                                        offset = 0f
                                    },
                                ) { change, amount ->
                                    change.consume()
                                    offset += amount.y
                                }
                            }
                        } else {
                            null
                        }
                    row(i, handle)
                }
            }
        }
    }
}

/** [this] list with the item at [from] moved to [to]. */
internal fun <T> List<T>.moved(
    from: Int,
    to: Int,
): List<T> = toMutableList().apply { add(to, removeAt(from)) }

/**
 * A row of a [GroupCard] that a lazy list draws one item at a time: the [first] rounds the card's top, the [last]
 * its bottom, and a hairline from [inset] goes above every other one, as between a group card's rows.
 */
internal fun Modifier.groupedRow(
    first: Boolean,
    last: Boolean,
    inset: Dp = 64.dp,
    /** Tonal for a picked row (../docs/DESIGN_SYSTEM.md). */
    fill: Color = Palette.surface,
): Modifier {
    val top = if (first) 28.dp else 0.dp
    val bottom = if (last) 28.dp else 0.dp
    return clip(RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom))
        .background(fill)
        .drawBehind { if (!first) drawLine(Palette.border, Offset(inset.toPx(), 0f), Offset(size.width, 0f), 1.dp.toPx()) }
}

/** A row's icon, in a soft circle; settings' top page has it in a tonal one. */
@Composable
internal fun RowIcon(
    icon: ImageVector,
    circle: Color = Palette.foreground.copy(alpha = 0.07f),
) {
    Box(Modifier.padding(end = 14.dp).size(36.dp).clip(CircleShape).background(circle), contentAlignment = Alignment.Center) {
        Image(icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.foreground))
    }
}

/** An on/off row, as libadwaita's switch rows: the switch white on its track when on. */
@Composable
internal fun SwitchRow(
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        BasicText(sentenceCase(title), Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
        Switch(checked)
    }
}

@Composable
/** Material's switch: off, an outlined track with a small muted knob; on, the accent track with a large knob. */
internal fun Switch(checked: Boolean) {
    val knob by animateDpAsState(if (checked) 24.dp else 16.dp, Motion.fastSpatial(), label = "switch")
    val x by animateDpAsState(if (checked) 24.dp else 6.dp, Motion.spatial(), label = "switch")
    // Felt as it flips (not when first shown): on and off feel different where the phone can tell them apart.
    val haptics = rememberHaptics()
    val shown = remember { mutableStateOf(checked) }
    LaunchedEffect(checked) {
        if (checked != shown.value) haptics.toggle(checked)
        shown.value = checked
    }
    Box(
        Modifier
            .size(width = 52.dp, height = 32.dp)
            .clip(CircleShape)
            .background(if (checked) Palette.accent else Palette.surface)
            .border(2.dp, if (checked) Palette.accent else Palette.muted, CircleShape),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.offset(x = x - (knob - 16.dp) / 2).size(knob).clip(CircleShape).background(if (checked) Palette.onAccent else Palette.muted))
    }
}

/** A row that opens a page, as libadwaita's action rows with a chevron. */
@Composable
internal fun NavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Column(Modifier.weight(1f)) {
            BasicText(sentenceCase(title), style = Mono.copy(fontSize = TextSize.Item))
            BasicText(sentenceCase(subtitle), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
        Image(Icons.Forward, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.muted))
    }
}

/** More choices than this, and their sheet has a search field. */
private const val LONG_CHOICE = 10

/** A row picking one of [options], as libadwaita's combo rows: the choice at its end, the others in a popover. */
@Composable
internal fun ChoiceRow(
    icon: ImageVector,
    title: String,
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = true }.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        BasicText(sentenceCase(title), Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
        BasicText(sentenceCase(options.getOrElse(selected) { "" }), Modifier.padding(end = 6.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Item))
        Image(Icons.Forward, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.muted))
        // The choices in a sheet from the bottom, as the widget sheets: a radio dot each, the current one filled.
        if (open) {
            // A long list (an agent's models) is found by typing, as the app list is.
            var query by remember { mutableStateOf("") }
            TileSheet(sentenceCase(title), null, onDismiss = { open = false }) {
                if (options.size > LONG_CHOICE) SearchField(query, { query = it }, onGo = {}, "Search", Modifier.padding(bottom = 8.dp))
                options.forEachIndexed { i, option ->
                    if (query.isBlank() || query.trim().lowercase() in option.lowercase()) {
                        SheetOption(option, i == selected) {
                            onSelect(i)
                            open = false
                        }
                    }
                }
            }
        }
    }
}

/** Rootfs updates from a new app version that need the network; they run in the background and show here. */
@Composable
private fun SetupUpdates(runtime: Runtime) {
    val state by runtime.bootstrap.updates.collectAsState()
    val failed = state as? JobState.Failed
    val working = state as? JobState.Working
    if (failed == null && working == null) return
    UpdateCard(state) {
        BasicText(
            if (working != null) "Updating the system: ${working.action.lowercase()}…" else "A system update didn't finish",
            Modifier.weight(1f),
            style = Mono.copy(color = if (failed != null) Palette.red else Palette.muted),
        )
        if (failed != null) ActionButton("retry", Palette.accent, runtime::retryUpdates)
    }
}

/** Pending pacman and agent updates, from the last check; "update all" runs them as one job. */
@Composable
private fun UpdatesRow(runtime: Runtime) {
    val updates = runtime.updates
    val pending = updates.pending
    val job = updates.job
    val working = job is JobState.Working
    val status =
        when {
            working -> "updating…"
            updates.checking -> "checking…"
            pending == null -> "not checked yet"
            pending.error != null -> pending.error
            pending.count == 0 -> "up to date · checked ${ago(pending.checkedAt)}"
            else ->
                listOfNotNull(
                    pending.packages.size.takeIf { it > 0 }?.let { "$it package${if (it == 1) "" else "s"}" },
                    pending.tools.takeIf { it.isNotEmpty() }?.joinToString { "${it.name} ${it.current} → ${it.latest}" },
                ).joinToString(" · ")
        }
    UpdateCard(job) {
        Column(Modifier.weight(1f)) {
            BasicText("System updates", style = Mono.copy(fontSize = TextSize.Item))
            BasicText(
                sentenceCase(status),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                maxLines = 3,
            )
        }
        when {
            working || updates.checking -> {}
            (pending?.count ?: 0) > 0 -> ActionButton("update all", Palette.accent, runtime::updateSystem)
            else -> {
                val scope = rememberCoroutineScope()
                ActionButton("check", Palette.muted) { scope.launch { updates.check(force = true) } }
            }
        }
    }
}

/** An update's card, above a page's rows: [content] (what's going on, then its button) over the last lines of [job]. */
@Composable
private fun UpdateCard(
    job: JobState,
    content: @Composable RowScope.() -> Unit,
) = Column(
    Modifier
        .fillMaxWidth()
        .padding(bottom = 8.dp)
        .clip(LauncherStyle.shape(28.dp))
        .background(Palette.surface)
        .padding(horizontal = 20.dp, vertical = 16.dp),
) {
    Row(verticalAlignment = Alignment.CenterVertically, content = content)
    JobLog(job)
}

private fun ago(millis: Long): String {
    val minutes = (System.currentTimeMillis() - millis) / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        minutes < 48 * 60 -> "${minutes / 60}h ago"
        else -> "${minutes / (24 * 60)}d ago"
    }
}

