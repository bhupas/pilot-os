package dev.omalauncher.ui

import android.app.Activity
import android.appwidget.AppWidgetProviderInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.linux.Agent
import dev.omalauncher.widgets.AppWidgets
import dev.omalauncher.widgets.Market
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.market.Catalog
import dev.omalauncher.widgets.market.CatalogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The widget picker, laid out as Pixel's: one search over everything, then making a widget (describe it and the
 * assistant builds it), then one list of sections: the user's own, the ones built in, reviewed ones from the store
 * (with its categories), the phone's apps' widgets by app, and terminal tiles: a plain shell, and one per assistant.
 * Every widget is the same card: its preview, its name, one line and Add, or that it's on home. A store widget opens
 * its page first, which shows what it installs and runs, on a wide screen beside the list; the others go on [page] in
 * one tap.
 */
@Composable
fun StoreScreen(
    engine: WidgetEngine,
    agents: List<Agent>,
    page: Int,
    /** The Omarchy theme in use, so previews show widgets in its colors. */
    theme: String?,
    /** Has the agent make a widget: this one (what was searched for and isn't here), or "" to ask what first. */
    onMake: (String) -> Unit,
    /** Something was added to home: back there, to see it. */
    onAdded: () -> Unit,
    onDismiss: () -> Unit,
) {
    val market = engine.market
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val context = LocalContext.current
    var open by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(ALL) }
    // Long sections show their first few until asked for the rest.
    var showAll by remember { mutableStateOf(setOf<String>()) }
    // The Android apps whose widgets are showing.
    var openApps by remember { mutableStateOf(setOf<String>()) }
    val keyboard = LocalSoftwareKeyboardController.current
    // Kept while a widget's page covers the list, so back returns to where it was.
    val listState = rememberLazyListState()
    // Side by side on a wide screen: the list, and the picked store widget's page beside it.
    val width = LocalConfiguration.current.screenWidthDp.dp
    val wide = width >= 720.dp
    /** A widget or tool of the user's to delete, once they confirm: a [WidgetSpec], or a [File] in .removed/. */
    var deleting by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var deletions by remember { mutableStateOf(0) }
    // The user's widgets in .removed/, listed again whenever home's widgets change or one is deleted.
    val removed by produceState(emptyList<File>(), engine.specs.size, deletions) { value = engine.removedOwn() }
    val apps by produceState<List<AndroidApp>?>(null) { value = withContext(Dispatchers.IO) { androidApps(engine.appWidgets, context.packageManager) } }
    val addAndroid = rememberAndroidAdder(engine.appWidgets, page, onAdded)
    // What the built-in widgets call themselves and say they do, from their files, for their cards and for search.
    // Read off the main thread: about 30 files, which would make the screen hitch as it opens.
    val shipped by produceState(mapOf<String, Pair<String?, String?>>()) {
        value =
            withContext(Dispatchers.IO) {
                (engine.bundledTools + engine.bundled).associateWith { path ->
                    val text = engine.bundledText(path)
                    declaredName(text) to DESCRIPTION.find(text)?.groupValues?.get(1)
                }
            }
    }
    fun label(path: String) = builtInLabel(path, shipped[path]?.first, engine)
    fun about(path: String) = shipped[path]?.second
    deleting?.let { (name, delete) ->
        ConfirmDialog(
            "Delete $name?",
            "It goes from home and the app list, with what it saved. This can't be undone.",
            "delete",
            onDismiss = { deleting = null },
        ) {
            deleting = null
            delete()
            deletions++
        }
    }
    LaunchedEffect(market) { market.refresh() }
    val detail = open?.let { id -> market.entries.firstOrNull { it.id == id } }
    fun closeDetail() {
        open = null
        message = null
    }
    val showDetail = @Composable { e: CatalogEntry, modifier: Modifier ->
        Detail(
            market = market,
            e = e,
            theme = theme,
            linux = engine.linux,
            page = page,
            message = message,
            showName = wide,
            modifier = modifier,
            onInstall = {
                scope.launch {
                    message = market.install(e, page)
                    if (message == null) {
                        haptics.confirm()
                        onAdded()
                    } else {
                        haptics.reject()
                    }
                }
            },
        )
    }
    // A widget's page is a page of its own: its name as the title, and the bar's back, as the system's, goes to the list.
    // It comes over the list from the end and Back sends it away, as settings' pages (PageSwitch). Beside the list, the
    // list stays, and back leaves the store.
    val covering = detail?.takeUnless { wide }
    PageSwitch(covering, back = "store widget") { widget ->
    if (widget != null) {
        OverlayPanel(widget.name, onDismiss = { closeDetail() }) {
            BackHandler { closeDetail() }
            showDetail(widget, Modifier)
        }
        return@PageSwitch
    }
    OverlayPanel(
        "Widget Store",
        onDismiss = onDismiss,
        actions = { IconButton(Icons.Refresh, "refresh", onClick = { scope.launch { market.refresh() } }) },
    ) {
        val q = query.trim().lowercase()

        fun matches(vararg texts: String?) = q.isEmpty() || texts.any { it != null && q in it.lowercase() }

        fun description(spec: WidgetSpec) = spec.program?.meta?.get("description")?.text()
        val own = engine.specs.filter { engine.isOwnWidget(it) && !engine.isShippedTool(it) && matches(it.name, description(it)) }
        val ownRemoved = removed.filter { matches(it.nameWithoutExtension) }
        val builtIn = (engine.bundled + engine.bundledTools).filter { matches(label(it), about(it)) }

        val installed = market.entries.filter { market.installedVersion(it) != null }
        val updates = installed.count { market.hasUpdate(it) }
        val categories =
            buildList {
                add(ALL)
                for (c in Catalog.CATEGORIES) if (market.entries.any { it.category == c }) add(c)
                if (market.entries.any { it.category == null }) add(OTHER)
                if (installed.isNotEmpty()) add(INSTALLED)
            }
        val picked = category.takeIf { it in categories } ?: ALL
        // In the catalog's order, which the store repo sets in order.txt. A search looks through every category.
        val store =
            market.entries.filter { e ->
                if (q.isNotEmpty()) {
                    matches(e.name, e.description, e.author, e.category)
                } else {
                    when (picked) {
                        ALL -> true
                        INSTALLED -> e in installed
                        OTHER -> e.category == null
                        else -> e.category == picked
                    }
                }
            }
        // An app whose name matches shows all its widgets; otherwise only the ones that match.
        val shownApps = apps?.mapNotNull { app -> if (matches(app.name)) app else app.copy(widgets = app.widgets.filter { matches(it.second) }).takeIf { it.widgets.isNotEmpty() } }
        val shell = matches("terminal", "shell")
        val terminals = agents.filter { matches(it.name, it.description) }

        Row(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f)) {
                SearchField(query, { query = it }, onGo = { keyboard?.hide() }, placeholder = "Search widgets")
                LazyColumn(Modifier.fillMaxSize(), listState, contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)) {
                    // Making one comes first: describe it, and the assistant builds a tile with its own screen.
                    if (q.isEmpty()) item(key = "make") { MakeCard(ASSISTANT.takeIf { agents.isNotEmpty() }) { onMake("") } }

                    // What the user (or their agent) made: tools and widgets, on home or taken off it and kept.
                    if (q.isEmpty() || own.isNotEmpty() || ownRemoved.isNotEmpty()) {
                        item(key = "own") { GroupTitle("yours") }
                        if (own.isEmpty() && ownRemoved.isEmpty()) item(key = "own:none") { Note("What you and your assistant make shows up here.") }
                        items(own, key = { "own:" + it.file.name }) { spec ->
                            // A tool can go on home, or already is; a widget is there by being one.
                            WidgetCard(
                                sentenceCase(spec.name),
                                description(spec),
                                onHome = engine.isOnHome(spec),
                                preview = null,
                                onDelete = {
                                    deleting = spec.name to {
                                        engine.layout.remove(spec.file.name)
                                        engine.deleteOwn(spec)
                                    }
                                },
                            ) {
                                engine.pinTool(spec, page)
                                onAdded()
                            }
                        }
                        items(ownRemoved, key = { "removed:" + it.name }) { file ->
                            WidgetCard(
                                file.nameWithoutExtension,
                                "Taken off home, kept here",
                                onHome = false,
                                preview = null,
                                onDelete = { deleting = file.nameWithoutExtension to { engine.deleteRemoved(file) } },
                            ) {
                                scope.launch {
                                    engine.restore(file, page)
                                    onAdded()
                                }
                            }
                        }
                    }

                    // What the app ships: the widgets (removed defaults come back from here), then the tools.
                    if (builtIn.isNotEmpty()) {
                        item(key = "builtin") { GroupTitle("built in") }
                        val few = q.isEmpty() && BUILT_IN !in showAll
                        items(if (few) builtIn.take(FEW) else builtIn, key = { "builtin:$it" }) { path ->
                            val preview by produceState<ImageBitmap?>(null, path) { value = engine.shippedPreview(path) }
                            when {
                                // Added (and on home) in one tap, or put on home if it's only in the app list.
                                path in engine.bundledTools -> {
                                    val tool = engine.tools.firstOrNull { it.file.name == path.substringAfterLast('/') }
                                    WidgetCard(label(path), about(path), tool != null && engine.isOnHome(tool), preview, icon = Icons.Tool) {
                                        scope.launch {
                                            if (tool != null) engine.pinTool(tool, page) else engine.addTool(path, page)
                                            onAdded()
                                        }
                                    }
                                }
                                else -> {
                                    WidgetCard(label(path), about(path), engine.hasBundled(path), preview) {
                                        scope.launch {
                                            engine.addBundled(path, page)
                                            onAdded()
                                        }
                                    }
                                }
                            }
                        }
                        if (few && builtIn.size > FEW) item(key = "builtin:all") { ShowAll(builtIn.size) { showAll += BUILT_IN } }
                    }

                    // Reviewed widgets from the store repo, filtered by its categories.
                    if (q.isEmpty() || store.isNotEmpty()) {
                        item(key = "store") {
                            Column {
                                GroupTitle("from the store")
                                Note("Reviewed widgets from github.com/${Market.REPO}. Tap one to see what it installs and runs before you add it.")
                                if (q.isEmpty() && market.entries.isNotEmpty()) {
                                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        for (c in categories) {
                                            Chip(if (c == INSTALLED && updates > 0) "$c · $updates to update" else c, selected = c == picked) { category = c }
                                        }
                                    }
                                }
                            }
                        }
                        when {
                            market.loading && market.entries.isEmpty() -> item(key = "store:state") { Note("Loading the store…") }
                            market.error != null && market.entries.isEmpty() ->
                                item(key = "store:state") {
                                    Column(Modifier.padding(bottom = 12.dp)) {
                                        Note("Couldn't reach the store. Check your connection and try again.", Palette.red)
                                        ActionButton("try again", Palette.accent) { scope.launch { market.refresh() } }
                                    }
                                }
                            market.entries.isEmpty() -> item(key = "store:state") { Note("The store has no widgets yet.") }
                            store.isEmpty() -> item(key = "store:state") { Note("Nothing here yet.") }
                        }
                        val few = q.isEmpty() && STORE !in showAll
                        items(if (few) store.take(FEW) else store, key = { "store:" + it.id }) { e ->
                            StoreCard(market, e, theme, engine.linux, selected = wide && e.id == open) {
                                open = e.id
                                message = null
                            }
                        }
                        if (few && store.size > FEW) item(key = "store:all") { ShowAll(store.size) { showAll += STORE } }
                    }

                    // The phone's apps' own widgets, one row per app that opens to its widgets, as Pixel's picker has them.
                    if (q.isEmpty() || !shownApps.isNullOrEmpty()) {
                        item(key = "android") { GroupTitle("Android apps") }
                        when {
                            shownApps == null -> item(key = "android:state") { Note("Loading the apps' widgets…") }
                            shownApps.isEmpty() -> item(key = "android:state") { Note("No app on this phone offers widgets.") }
                        }
                        val appList = shownApps.orEmpty()

                        // A search shows the matching widgets right away.
                        fun expanded(a: AndroidApp) = q.isNotEmpty() || a.name in openApps
                        appList.forEachIndexed { i, app ->
                            val expanded = expanded(app)
                            // Each open app ends its card, its widgets below it, and the next app starts a new one.
                            item(key = "app:" + app.name) {
                                AppRow(
                                    app,
                                    expanded,
                                    Modifier
                                        .padding(bottom = if (expanded) 12.dp else 0.dp)
                                        .groupedRow(first = i == 0 || expanded(appList[i - 1]), last = i == appList.lastIndex || expanded),
                                ) { openApps = if (app.name in openApps) openApps - app.name else openApps + app.name }
                            }
                            if (expanded) {
                                items(app.widgets, key = { (info, _) -> "aw:" + info.provider.flattenToString() + ":" + info.profile.hashCode() }) { (info, label) ->
                                    AndroidWidgetCard(info, label) { addAndroid(info) }
                                }
                            }
                        }
                    }

                    // A plain shell, as many as wanted, and each installed assistant in a terminal tile on home.
                    if (shell || terminals.isNotEmpty()) {
                        item(key = "terminals") {
                            Column {
                                GroupTitle("terminals")
                                GroupCard(
                                    *buildList<@Composable () -> Unit> {
                                        if (shell) {
                                            add {
                                                TerminalRow("Terminal", "A shell in ~, on home; add as many as you like", added = false) {
                                                    scope.launch {
                                                        engine.addTerminalWidget(page)
                                                        onAdded()
                                                    }
                                                }
                                            }
                                        }
                                        for (agent in terminals) {
                                            add {
                                                TerminalRow(agent.name, "${agent.description}, in a terminal tile on home", engine.hasAgentWidget(agent)) {
                                                    scope.launch {
                                                        engine.addAgentWidget(agent, page)
                                                        onAdded()
                                                    }
                                                }
                                            }
                                        }
                                    }.toTypedArray(),
                                )
                            }
                        }
                    }

                    if (q.isNotEmpty() && own.isEmpty() && ownRemoved.isEmpty() && builtIn.isEmpty() && store.isEmpty() && shownApps.isNullOrEmpty() && !shell && terminals.isEmpty()) {
                        // Not here: the assistant can make it, from what was searched for.
                        item(key = "none") {
                            Column(horizontalAlignment = Alignment.Start) {
                                Note("No widgets match \"${query.trim()}\".")
                                Box(Modifier.padding(start = 8.dp)) { ActionButton("Make \"${query.trim()}\"", Palette.accent) { onMake(query.trim()) } }
                            }
                        }
                    }
                }
            }
            if (wide) {
                Box(Modifier.padding(horizontal = 12.dp).width(1.dp).fillMaxHeight().background(Palette.border))
                val pane = Modifier.width((width * 0.42f).coerceIn(340.dp, 520.dp)).fillMaxHeight()
                if (detail != null) {
                    showDetail(detail, pane)
                } else {
                    Box(pane, contentAlignment = Alignment.Center) { Note("Pick a widget from the store to see what it installs and runs.") }
                }
            }
        }
    }
    }
}

private const val ALL = "all"
private const val OTHER = "other"
private const val INSTALLED = "installed"

/** How many widgets a long section shows before "Show all". */
private const val FEW = 6
private const val BUILT_IN = "builtin"
private const val STORE = "store"

private val DECLARED_NAME = Regex("^\\s*widget\\s+\"([^\"]+)\"", RegexOption.MULTILINE)
private val DESCRIPTION = Regex("description:\\s*\"([^\"]*)\"")

/** The name a widget's [text] declares, as the app list shows it (`widget "weather" {` → "Weather"); null without one. */
internal fun declaredName(text: String) = DECLARED_NAME.find(text)?.groupValues?.get(1)?.let(::sentenceCase)

/**
 * A built-in entry's name: the one its file [declared] ("10-today.owl" says `widget "weather"`); until that's
 * read, from the file name: a tool ("cal.owl" → "Cal") or a widget ("80-system-info.owl" → "System info").
 */
private fun builtInLabel(
    path: String,
    declared: String?,
    engine: WidgetEngine,
) = when {
    declared != null -> declared
    path in engine.bundledTools -> builtInName(path.replaceAfterLast('/', "x-" + path.substringAfterLast('/')))
    else -> builtInName(path)
}

/** A muted line under a section's heading: what it holds, or why it's empty. */
@Composable
private fun Note(
    text: String,
    color: Color = Palette.muted,
) = BasicText(text, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp), style = Mono.copy(color = color, fontSize = TextSize.Small))

/** A filter chip (../docs/DESIGN_SYSTEM.md): 12 round, the picked one tonal, the others outlined. */
@Composable
private fun Chip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val haptics = rememberHaptics()
    BasicText(
        sentenceCase(label),
        Modifier
            .frame(1.dp, if (selected) Palette.tonal else Palette.border, if (selected) Palette.tonal else Color.Transparent, radius = 12.dp)
            .clickable {
                // A new filter is a step, felt as one.
                if (!selected) haptics.tick()
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        style = Mono.copy(fontSize = TextSize.Body, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
    )
}

/** Shows the rest of a long section. */
@Composable
private fun ShowAll(
    count: Int,
    onClick: () -> Unit,
) = Box(Modifier.fillMaxWidth().padding(bottom = 4.dp), contentAlignment = Alignment.Center) { ActionButton("show all $count", Palette.accent, onClick) }

/** A shipped widget's name from its file: "80-system-info.owl" → "System info". */
internal fun builtInName(path: String) = sentenceCase(path.substringAfterLast('/').removeSuffix(".owl").substringAfter('-').replace('-', ' '))

/**
 * A widget in the list, the same in every section: [preview] (or [icon] while there's none) on a rounded card, its
 * [name], one [line] and, at the end, Add or a green "On home". Tapping the card does what Add does, unless [onClick]
 * says otherwise.
 */
@Composable
private fun WidgetCard(
    name: String,
    line: String?,
    onHome: Boolean,
    preview: ImageBitmap?,
    icon: ImageVector = Icons.Apps,
    lineColor: Color = Palette.muted,
    /** What the pill says: "add", or "update". */
    action: String = "add",
    /** Work under way ("installing…"), shown in the pill's place. */
    busy: String? = null,
    /** The user's own: a delete button, which asks first. */
    onDelete: (() -> Unit)? = null,
    /** Its page shows beside the list. */
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onAdd: () -> Unit,
) {
    val tap = onClick ?: onAdd.takeUnless { onHome }
    val shape = LauncherStyle.shape(28.dp)
    Column(
        Modifier
            .padding(bottom = 12.dp)
            .fillMaxWidth()
            .then(if (selected) Modifier.border(2.dp, Palette.accent, shape) else Modifier)
            .clip(shape)
            .background(Palette.surface)
            .then(if (tap != null) Modifier.clickable(onClick = tap) else Modifier),
    ) {
        // The tile as it will look, on the home screen's color.
        Box(
            Modifier
                .fillMaxWidth()
                .height(148.dp)
                .padding(start = 8.dp, end = 8.dp, top = 8.dp)
                .clip(LauncherStyle.shape(20.dp))
                .background(Palette.background),
            contentAlignment = Alignment.Center,
        ) {
            if (preview != null) {
                Image(preview, null, Modifier.fillMaxSize().padding(12.dp), contentScale = ContentScale.Fit)
            } else {
                Image(icon, null, Modifier.size(32.dp), colorFilter = ColorFilter.tint(Palette.muted))
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText(name, style = Mono.copy(fontSize = TextSize.Item, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!line.isNullOrBlank()) BasicText(sentenceCase(line), style = Mono.copy(color = lineColor, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            onDelete?.let { IconButton(Icons.Delete, "delete", tint = Palette.muted, onClick = it) }
            when {
                busy != null -> BasicText(sentenceCase(busy), Modifier.padding(horizontal = 12.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                onHome -> OnHome()
                else -> ActionButton(action, Palette.accent, onAdd)
            }
        }
    }
}

/** That a widget is on home already: a green check, where Add would be. */
@Composable
private fun OnHome() =
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(Icons.Check, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.green))
        BasicText("On home", Modifier.padding(start = 6.dp), style = Mono.copy(color = Palette.green, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))
    }

/** The way to make a widget or tool, first on the page: describe it, and the assistant builds it. */
@Composable
private fun MakeCard(
    agent: String?,
    onMake: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(LauncherStyle.shape(28.dp))
            .background(Palette.tonal)
            .clickable(onClick = onMake)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowIcon(Icons.Agent, Palette.surface)
            BasicText("Make a widget", style = Mono.copy(fontSize = TextSize.Title, fontWeight = FontWeight.SemiBold))
        }
        BasicText(
            "Describe it and ${agent ?: "your assistant"} makes it: a widget for home that opens as a mini app.",
            Modifier.padding(top = 10.dp, bottom = 16.dp),
            style = Mono.copy(fontSize = TextSize.Body),
        )
        PrimaryButton("make one", Modifier, onMake)
    }
}

/** A terminal tile, plain or running an assistant: its name, what it is, and Add, or that it's on home. */
@Composable
private fun TerminalRow(
    name: String,
    line: String,
    added: Boolean,
    onAdd: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (added) Modifier else Modifier.clickable(onClick = onAdd))
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(Icons.Terminal)
        Column(Modifier.weight(1f)) {
            BasicText(name, style = Mono.copy(fontSize = TextSize.Item))
            BasicText(line, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (added) OnHome() else ActionButton("add", Palette.accent, onAdd)
    }
}

/** A phone app that offers widgets: its name as the app writes it ("eBay"), and each widget with its name. */
private data class AndroidApp(
    val name: String,
    val pkg: String,
    val widgets: List<Pair<AppWidgetProviderInfo, String>>,
)

/** The phone's apps that offer widgets, by name. Slow (it asks every app), so off the main thread. */
private fun androidApps(
    widgets: AppWidgets,
    pm: PackageManager,
) = widgets.providers().groupBy { widgets.appLabel(it) }.map { (name, list) -> AndroidApp(name, list.first().provider.packageName, list.map { it to it.loadLabel(pm) }) }

/** An app's row in "Android apps": its icon, name and how many widgets it has; a tap shows or hides them. */
@Composable
private fun AppRow(
    app: AndroidApp,
    expanded: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
) {
    val context = LocalContext.current
    val px = with(LocalDensity.current) { 36.dp.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, app.pkg) {
        value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getApplicationIcon(app.pkg).toImage(px) }.getOrNull() }
    }
    Row(
        modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(end = 14.dp).size(36.dp)) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
        Column(Modifier.weight(1f)) {
            BasicText(app.name, style = Mono.copy(fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val n = app.widgets.size
            BasicText(if (n == 1) "1 widget" else "$n widgets", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
        // The chevron points up while open.
        Image(Icons.Chevron, if (expanded) "hide" else "show", Modifier.size(20.dp).rotate(if (expanded) 0f else 180f), colorFilter = ColorFilter.tint(Palette.muted))
    }
}

/** One of an app's widgets, as every widget's card: its preview (or the app's icon), its name and what it shows. */
@Composable
private fun AndroidWidgetCard(
    info: AppWidgetProviderInfo,
    label: String,
    onAdd: () -> Unit,
) {
    val context = LocalContext.current
    val max = with(LocalDensity.current) { 320.dp.roundToPx() }
    // Both read the app's resources, which can take a while the first time: off the main thread, so opening an app doesn't hitch.
    val loaded by produceState<Pair<ImageBitmap?, String?>>(null to null, info) {
        value =
            withContext(Dispatchers.IO) {
                runCatching { (info.loadPreviewImage(context, 0) ?: info.loadIcon(context, 0))?.toImage(max) }.getOrNull() to
                    if (Build.VERSION.SDK_INT >= 31) runCatching { info.loadDescription(context)?.toString() }.getOrNull() else null
            }
    }
    WidgetCard(label, loaded.second, onHome = false, loaded.first, onAdd = onAdd)
}

/**
 * Adds an Android app's widget to [page], as stock launchers do: Android asks the user once whether the launcher may
 * add widgets, and a widget with settings shows them before it's placed. Kept by the screen rather than a row, so a
 * row scrolled out of the list can't lose Android's answer.
 */
@Composable
private fun rememberAndroidAdder(
    widgets: AppWidgets,
    page: Int,
    onAdded: () -> Unit,
): (AppWidgetProviderInfo) -> Unit {
    // The widget being added, between Android's dialogs.
    var adding by remember { mutableStateOf<Pair<Int, AppWidgetProviderInfo>?>(null) }

    fun finish(ok: Boolean) {
        val (id, _) = adding ?: return
        adding = null
        if (!ok) return widgets.discard(id)
        widgets.place(id, page)
        onAdded()
    }
    val configure = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { finish(it.resultCode == Activity.RESULT_OK) }

    fun configureOrPlace(
        id: Int,
        info: AppWidgetProviderInfo,
    ) {
        val intent = widgets.configureIntent(id, info) ?: return finish(true)
        // A settings screen the app keeps to itself: the widget goes on home with its defaults.
        runCatching { configure.launch(intent) }.onFailure { finish(true) }
    }
    val bind =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val (id, info) = adding ?: return@rememberLauncherForActivityResult
            if (result.resultCode == Activity.RESULT_OK) configureOrPlace(id, info) else finish(false)
        }
    return { info ->
        val (id, ask) = widgets.start(info)
        adding = id to info
        if (ask == null) configureOrPlace(id, info) else bind.launch(ask)
    }
}

/** Draws the drawable at its own size, at most [max] pixels on its longer side. */
private fun Drawable.toImage(max: Int): ImageBitmap {
    val w = intrinsicWidth.takeIf { it > 0 } ?: max
    val h = intrinsicHeight.takeIf { it > 0 } ?: max
    val scale = minOf(1f, max / maxOf(w, h).toFloat())
    val bmp = Bitmap.createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
    setBounds(0, 0, bmp.width, bmp.height)
    draw(Canvas(bmp))
    return bmp.asImageBitmap()
}

@Composable
private fun rememberPreview(
    market: Market,
    e: CatalogEntry,
    theme: String?,
): ImageBitmap? {
    val preview by produceState<ImageBitmap?>(null, e.previewFor(theme)) { value = market.preview(e, theme) }
    return preview
}

/** A store widget as every widget's card; it and its Add open its page, which shows what it installs and runs. */
@Composable
private fun StoreCard(
    market: Market,
    e: CatalogEntry,
    theme: String?,
    linux: Boolean,
    /** Its page shows beside the list. */
    selected: Boolean,
    onOpen: () -> Unit,
) {
    val update = market.hasUpdate(e)
    val (line, color) =
        when {
            !e.supported -> "Needs a newer version of the launcher" to Palette.red
            !linux && e.needsLinux -> "Needs Linux · ${e.description}" to Palette.muted
            else -> e.description to Palette.muted
        }
    WidgetCard(
        e.name,
        line,
        onHome = market.installedVersion(e) != null && !update,
        preview = rememberPreview(market, e, theme),
        lineColor = color,
        action = if (update) "update" else "add",
        busy = market.busy[e.id],
        selected = selected,
        onClick = onOpen,
        onAdd = onOpen,
    )
}

/** A widget's page: a large preview, what it is, what it installs and runs, and the button that adds it. */
@Composable
private fun Detail(
    market: Market,
    e: CatalogEntry,
    theme: String?,
    linux: Boolean,
    page: Int,
    message: String?,
    /** Its name as a heading, where the bar's title doesn't show it (beside the list). */
    showName: Boolean,
    modifier: Modifier,
    onInstall: () -> Unit,
) = key(e.id) {
    val installed = market.installedVersion(e)
    val update = market.hasUpdate(e)
    val preview = rememberPreview(market, e, theme)
    val busy = market.busy[e.id]
    // Keyed by the widget, so picking another one beside the list starts its page at the top.
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        preview?.let {
            // As wide as the panel, but no taller than 320 dp, so a tall widget doesn't push its description off screen:
            // narrowing the width keeps the image inside its slot instead of drawing over the text below.
            val ratio = it.width.toFloat() / it.height
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Image(it, null, Modifier.widthIn(max = 320.dp * ratio).fillMaxWidth().aspectRatio(ratio), contentScale = ContentScale.Fit)
            }
        }
        Spacer(Modifier.height(4.dp))
        if (showName) BasicText(e.name, style = Mono.copy(fontSize = TextSize.Title, fontWeight = FontWeight.SemiBold))
        val size = e.size?.let { " · ${it.first}x${it.second}" } ?: ""
        BasicText(sentenceCase("${e.category ?: OTHER} · ${e.author} · v${e.version} · ${e.license}$size"), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        BasicText(e.description, style = Mono.copy(fontSize = TextSize.Body))
        Spacer(Modifier.height(4.dp))
        when {
            busy != null -> BasicText(sentenceCase(busy), style = Mono.copy(color = Palette.muted))
            !e.supported -> BasicText("Needs a newer version of the launcher: update it to add this widget", style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
            // Updating writes the store's file over the user's or their agent's edits: they decide knowing that.
            update && market.edited(e) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(
                        if (installed?.sha256 == null) "It may have your changes, and updating replaces them" else "You changed it, and updating replaces your changes",
                        style = Mono.copy(color = Palette.red, fontSize = TextSize.Small),
                    )
                    PrimaryButton("update anyway ${installed?.version} → ${e.version}", onClick = onInstall)
                }
            update -> PrimaryButton("update ${installed?.version} → ${e.version}", onClick = onInstall)
            installed != null -> OnHome()
            else -> PrimaryButton("add to page $page", onClick = onInstall)
        }
        message?.let { BasicText(sentenceCase(it), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small)) }
        if (!linux && e.needsLinux) {
            BasicText(
                "Needs Linux: it runs commands in Linux, so it waits as a placeholder until you install Linux in settings",
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }

        // What it installs and runs, before it's added.
        Spacer(Modifier.height(4.dp))
        val packages = e.requires.entries.joinToString("; ") { (m, l) -> "$m: ${l.joinToString(", ")}" }.ifEmpty { "none" }
        BasicText("Installs packages: $packages", style = Mono.copy(fontSize = TextSize.Small))
        if (market.changedSinceApproval(e)) {
            BasicText("Its commands or packages changed since the version you approved", style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
        }
        BasicText(if (e.commands.isEmpty()) "Runs no commands" else "Runs these commands in Linux:", style = Mono.copy(fontSize = TextSize.Small))
        for (c in e.commands) CommandBlock(c.trimEnd())
    }
}

/** A command or a file a widget brings, as code: monospace on a rounded block that scrolls sideways. */
@Composable
internal fun CommandBlock(text: String) {
    BasicText(
        text,
        Modifier
            .fillMaxWidth()
            .clip(LauncherStyle.shape(16.dp))
            .background(Palette.surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        style = Code.copy(fontSize = TextSize.Small),
    )
}
