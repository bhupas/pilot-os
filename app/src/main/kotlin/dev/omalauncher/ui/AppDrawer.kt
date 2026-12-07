package dev.omalauncher.ui

import androidx.compose.ui.semantics.contentDescription

import androidx.compose.ui.semantics.semantics

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.border
import android.net.Uri
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.core.Animatable
import androidx.activity.compose.BackHandler
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.CornerRadius
import kotlin.math.abs
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.offset
import kotlin.math.roundToInt
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.drop
import java.text.Normalizer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import android.Manifest
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.omalauncher.Contact
import dev.omalauncher.Contacts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.graphics.ColorFilter
import dev.omalauncher.AndroidApp
import dev.omalauncher.FOLDER_ICONS
import androidx.compose.runtime.collectAsState
import dev.omalauncher.Runtime
import dev.omalauncher.WEBAPP_COMMAND
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.linux.LinuxState
import androidx.compose.ui.graphics.vector.ImageVector
import dev.omalauncher.linux.FILES_COMMAND
import dev.omalauncher.linux.LinuxApp

/** One app in the bar's results. */
internal sealed interface AppHit {
    /** Stable id, also the [dev.omalauncher.AppUsage] key. */
    val key: String
    val label: String

    /** What screen readers say, to tell a work app or a clone from the personal one of the same name. */
    val spoken: String get() = label

    /**
     * Another name search matches: a work app's own name with "work" added, so "work" or "whatsapp work"
     * finds it; a clone's with "clone".
     */
    val alias: String? get() = null

    /** What it says it does (a mini app's description, a Linux app's comment, an Android app's category): search finds it by these words too, last. */
    val description: String? get() = null

    /** Its own icon as an emoji, where a mini app's meta gives one (`icon: "💧"`). */
    val emoji: String? get() = null

    /** In a paused work profile: shown dimmed, and opening it turns work apps back on. */
    fun paused(runtime: Runtime) = false

    data class Linux(
        val app: LinuxApp,
    ) : AppHit {
        override val key get() = "l:" + app.id
        override val label get() = app.name
        override val description get() = app.description
    }

    data class Android(
        val app: AndroidApp,
    ) : AppHit {
        override val key get() = app.listKey
        override val label get() = app.label
        override val spoken get() = app.spoken
        override val alias get() = if (app.profile != null) "${app.label} ${if (app.clone) "clone" else "work"}" else null
        override val description get() = app.description

        override fun paused(runtime: Runtime) = runtime.androidApps.paused(app.profile)
    }

    /** One of the launcher's own pages, listed among the apps as GNOME lists its Settings. */
    data class Builtin(
        val id: String,
        override val label: String,
        val glyph: ImageVector,
        override val description: String? = null,
        override val emoji: String? = null,
    ) : AppHit {
        override val key get() = "b:$id"
    }

    /** A widget on home, found by name in search: picking it shows the home page it's on. */
    data class Widget(
        val spec: WidgetSpec,
    ) : AppHit {
        override val key get() = "w:" + spec.file.name
        override val label get() = sentenceCase(spec.name)
        override val description get() = spec.description
    }
}

/**
 * What something in Pilot OS is, so search, the app list and menus name it the same way (../docs/MINI_APPS.md): an
 * app (a full application: Android's, Linux's or Pilot OS's own), a mini app (a small OWL app that opens full screen),
 * a web app (an app an agent built with web tech), a widget (a tile that lives on home) or a tool (a quick answer
 * or switch: a sum, a setting, a toggle, a "/" command). [keywords] find them by type in search.
 */
internal enum class ItemKind(
    val label: String,
    val keywords: List<String>,
) {
    // Apps have no keyword: "app" would list every one of them.
    App("App", emptyList()),
    MiniApp("Mini app", listOf("mini app", "mini")),
    WebApp("Web app", listOf("web app")),
    Widget("Widget", listOf("widget", "tile")),
    Tool("Tool", listOf("tool")),
}

internal val AppHit.itemKind: ItemKind
    get() =
        when (this) {
            is AppHit.Linux -> if (app.isWebApp) ItemKind.WebApp else ItemKind.App
            is AppHit.Builtin -> if (id.startsWith(TOOL) || id.startsWith(SCREEN)) ItemKind.MiniApp else ItemKind.App
            is AppHit.Android -> ItemKind.App
            is AppHit.Widget -> ItemKind.Widget
        }

/** Other words search finds it by: its type, where it runs, and for Pilot OS's own apps what else people call them. */
private fun AppHit.keywords(): List<String> =
    itemKind.keywords +
        when (this) {
            is AppHit.Linux -> if (app.isWebApp) emptyList() else listOf("linux", "linux app")
            is AppHit.Builtin -> BUILTIN_KEYWORDS[id].orEmpty()
            else -> emptyList()
        }

private val BUILTIN_KEYWORDS =
    mapOf(
        "settings" to listOf("preferences", "options", "pilot os"),
        "store" to listOf("store", "marketplace", "install widgets"),
        "packages" to listOf("packages", "install", "pacman", "aur"),
        "agents" to listOf("assistant", "ai", "claude", "codex"),
        "chat" to listOf("ai", "assistant", "ask", "claude", "codex"),
    )

/** The drawer's tabs, each listing one profile's apps while the bar is empty. */
enum class DrawerTab(
    val label: String,
) {
    Personal("Personal"),
    Work("Work"),
}

/** The tabs the empty bar offers: personal, then work while there's a work profile. */
internal fun drawerTabs(work: Boolean) = listOfNotNull(DrawerTab.Personal, DrawerTab.Work.takeIf { work })

/**
 * Where a sideways swipe of [dx] px from [current] lands: a finger moving left brings the next tab,
 * as pages turn. Swipes shorter than [threshold] and past the ends stay put.
 */
internal fun swipedTab(
    tabs: List<DrawerTab>,
    current: DrawerTab,
    dx: Float,
    threshold: Float,
): DrawerTab {
    if (abs(dx) < threshold) return current
    val i = tabs.indexOf(current)
    return tabs.getOrNull(if (dx < 0) i + 1 else i - 1) ?: current
}

/** How far a sideways swipe over the drawer goes before it turns the tab. */
private val SwipeDistance = 56.dp

/** The tabs the empty bar offers right now, and the one showing: the one picked, or personal while that one's gone. */
private fun shownTabs(
    runtime: Runtime,
    state: LauncherState,
): Pair<List<DrawerTab>, DrawerTab> {
    val tabs = drawerTabs(work = runtime.androidApps.workProfiles.isNotEmpty())
    return tabs to (state.tab.takeIf { it in tabs } ?: DrawerTab.Personal)
}

/**
 * Swiping sideways turns to the next or previous tab, as stock drawers' tabs do, while the bar is empty.
 * On the list and on the scrim behind the panel, so it works anywhere, even over a short list.
 */
internal fun Modifier.swipeTabs(
    runtime: Runtime,
    state: LauncherState,
) = pointerInput(runtime, state) {
    val threshold = SwipeDistance.toPx()
    var dragged = 0f
    detectHorizontalDragGestures(
        onDragStart = { dragged = 0f },
        onDragEnd = {
            val (tabs, tab) = shownTabs(runtime, state)
            if (state.query.isBlank()) swipedTab(tabs, tab, dragged, threshold).takeIf { it != tab }?.let { state.tab = it }
        },
    ) { change, amount ->
        change.consume()
        dragged += amount
    }
}

/** The launcher's own apps: search and agents, widgets and tools, and its settings, which a long press on home may be set not to open. */
internal val BuiltinApps by lazy {
    listOf(AppHit.Builtin("agents", "Agents", Icons.Agent), AppHit.Builtin("store", "Widget Store", Icons.Toolbox), AppHit.Builtin("packages", "Linux apps", Icons.Store), AppHit.Builtin("settings", "Settings", Icons.Gear))
}

/** The chat with the agent, listed while there's an agent it can talk to (Claude Code), so search and the list find it. */
internal fun chatApp(runtime: Runtime) = if (runtime.agents.installed.any { it.bin in CHAT_AGENTS }) listOf(AppHit.Builtin("chat", "Chat", Icons.Message)) else emptyList()

/** A tool's entry is a built-in app whose id names its file. */
internal const val TOOL = "tool:"

/** The launcher's own apps and the tools, which open full screen; those hidden from the list left out. */
internal fun launcherApps(runtime: Runtime): List<AppHit> = ownApps(runtime) + widgetApps(runtime)

/** The launcher's own apps (Chat, Widgets, settings…), those hidden from the list left out. */
internal fun ownApps(runtime: Runtime): List<AppHit> = (chatApp(runtime) + BuiltinApps).filter { it.key !in runtime.hiddenApps.all }

/**
 * The widgets that open as apps: the tools, then widgets with a screen of their own, those hidden from the list left
 * out. The app list keeps them under their own label, and any of them can sit in the row atop it.
 */
internal fun widgetApps(runtime: Runtime): List<AppHit> =
    toolApps(runtime) + runtime.widgets.screens.map { AppHit.Builtin(SCREEN + it.file.name, sentenceCase(it.name), toolGlyph(it, Icons.Apps), it.description, it.emoji) }.filter { it.key !in runtime.hiddenApps.all }

/** The file a tool's or a widget screen's entry opens. */
internal val AppHit.Builtin.file get() = id.substringAfter(':')

/** Linux's apps, web apps included, those hidden from the list left out. */
internal fun linuxHits(runtime: Runtime): List<AppHit> = runtime.linuxApps.map { AppHit.Linux(it) }.filter { it.key !in runtime.hiddenApps.all }

/** A web app an agent made with shadcn (`Exec=pilot-webapp <dir>`): listed apart from Linux's own apps. */
internal val dev.omalauncher.linux.LinuxApp.isWebApp get() = exec.startsWith("$WEBAPP_COMMAND ")

/** A widget's screen { } listed as an app, by its file. */
internal const val SCREEN = "screen:"

internal fun toolApps(runtime: Runtime) = runtime.widgets.tools.map { AppHit.Builtin(TOOL + it.file.name, sentenceCase(it.name), toolGlyph(it), it.description, it.emoji) }.filter { it.key !in runtime.hiddenApps.all }

/** A mini app's icon, named in its meta { icon: ... } or else by its name; [fallback] when neither is one we have. */
internal fun toolGlyph(
    spec: WidgetSpec,
    fallback: ImageVector = Icons.Tool,
) = when (spec.program?.meta?.get("icon")?.text() ?: spec.name.lowercase()) {
    "notes" -> Icons.TextFile
    "math" -> Icons.Calculator
    "calendar" -> Icons.Calendar
    "timer" -> Icons.Timer
    "counter" -> Icons.Counter
    "music", "now playing" -> Icons.Play
    "weather", "web" -> Icons.Globe
    "battery" -> Icons.Bolt
    "terminal", "processes" -> Icons.Terminal
    "agent", "ai usage", "assistant" -> Icons.Agent
    "volume" -> Icons.Volume
    "notifications" -> Icons.Message
    "focus" -> Icons.DoNotDisturb
    "updates" -> Icons.Refresh
    "clock" -> Icons.Timer
    else -> fallback
}

/** What the bar's query matched: apps best first, and whether Enter opens the first rather than asking the agent. */
internal class BarSearch(
    val hits: List<AppHit>,
    val opensApp: Boolean,
) {
    /** The result Enter acts on: an index into [hits], or -1 for the agent. */
    fun highlighted(picked: Int?) = picked?.coerceIn(-1, hits.lastIndex) ?: if (opensApp) 0 else -1
}

internal fun allApps(runtime: Runtime): List<AppHit> = linuxHits(runtime) + runtime.androidApps.apps.map { AppHit.Android(it) } + launcherApps(runtime)

/** The widgets on home that search finds by name: those with a screen are listed as mini apps already. Home's pages only. */
private fun homeWidgets(runtime: Runtime): List<AppHit> =
    if (LauncherStyle.home != HomeLayout.Pages) {
        emptyList()
    } else {
        runtime.widgets.specs.filter { it.program != null && it.program.screen == null && !runtime.widgets.isTool(it) && runtime.widgets.isOnHome(it) }.map { AppHit.Widget(it) }
    }

internal fun searchApps(
    runtime: Runtime,
    query: String,
): BarSearch {
    if (query.isBlank()) return BarSearch(emptyList(), false)
    // After "/", only a search command finds apps, and only its kind: every one of them until something's typed after it.
    val pool =
        when (searchScope(query)?.first) {
            SearchScope.Linux -> linuxHits(runtime).filterNot { (it as AppHit.Linux).app.isWebApp }
            SearchScope.Mini -> launcherApps(runtime).filter { it.itemKind == ItemKind.MiniApp }
            SearchScope.Contacts -> return BarSearch(emptyList(), false)
            null -> if (slashCommand(query) != null) return BarSearch(emptyList(), false) else allApps(runtime) + homeWidgets(runtime)
        }
    val name = searchScope(query)?.second ?: query
    if (name.isEmpty()) return BarSearch(pool.sortedBy { it.label.lowercase() }, false)
    val now = System.currentTimeMillis()
    val ranked =
        rankMatches(
            pool,
            name,
            { it.label },
            boost = { (runtime.usage.score(it.key, now) * 10).toInt() },
            alias = { it.alias },
            // An Android app by its folder's name and what it is ("money" finds the banks), as well as its kind.
            keywords = { hit ->
                hit.keywords() + listOfNotNull(runtime.folders.folderOf(hit.key)?.name, (hit as? AppHit.Android)?.app?.let(runtime.androidApps::autoFolderOf)).map { it.lowercase() }
            },
            description = { it.description },
        )
    return BarSearch(ranked.map { it.first }, ranked.firstOrNull()?.let { isStrongMatch(it.second, name) } == true)
}

/** What's typed after a leading "/", trimmed ("" for "/" alone); null when the query isn't a command. */
internal fun slashCommand(query: String): String? = query.trimStart().takeIf { it.startsWith("/") }?.drop(1)?.trim()

/** What the app cells do: open, pin to home, and the Android app's shortcuts, name, info and uninstall. */
internal class AppHandlers(
    val launch: (AppHit) -> Unit,
    val pin: (AppHit) -> Unit,
    val info: (AndroidApp) -> Unit,
    val uninstall: (AndroidApp) -> Unit,
    /** Takes the app out of the drawer and the bar; settings › hidden apps brings it back. */
    val hide: (AndroidApp) -> Unit = {},
    /** Asks for a new name for the app. */
    val rename: (AndroidApp) -> Unit = {},
    /** The app's own shortcuts (New message, Selfie, …), each opening the app there. */
    val shortcuts: (AndroidApp) -> List<Pair<String, () -> Unit>> = { emptyList() },
    /** The phone's screen time for the app, where a daily limit can be set (Digital Wellbeing). */
    val screenTime: (AndroidApp) -> Unit = {},
    /** Whether the app is on home already, so its menu offers to take it off instead. */
    val pinned: (AppHit) -> Boolean = { false },
    /** Takes the app off home (out of its folder too). */
    val unpin: (AppHit) -> Unit = {},
    /** The assistant the chat talks to, while there's one; null hides "Ask … to use this app". */
    val assistant: () -> String? = { null },
    /** Opens the chat with a draft about the app, for the user to say what to do in it. */
    val ask: (AppHit) -> Unit = {},
    /** Takes a Linux or launcher app out of the list and search; settings › hidden apps brings it back. */
    val hideOther: (AppHit) -> Unit = {},
    /** Asks, then uninstalls the Linux package the app comes from. */
    val uninstallLinux: (dev.omalauncher.linux.LinuxApp) -> Unit = {},
    /** Puts the Linux app on the phone's own home screen (One UI's, DeX's desktop); null when that home can't take it. */
    val pinToSystem: ((dev.omalauncher.linux.LinuxApp) -> Unit)? = null,
    /** Whether the Linux app comes from a package, so it can be uninstalled (the launcher's own entries can't). */
    val packaged: (dev.omalauncher.linux.LinuxApp) -> Boolean = { false },
    /** The widget or tool behind a launcher app, if it is one. */
    val widget: (AppHit.Builtin) -> dev.omalauncher.widgets.WidgetSpec? = { null },
    /** Takes a tool off home, back to the app list only. */
    val removeWidget: (dev.omalauncher.widgets.WidgetSpec) -> Unit = {},
    /** Whether the widget is on home. */
    val widgetOnHome: (dev.omalauncher.widgets.WidgetSpec) -> Boolean = { false },
    /** Whether it can be uninstalled: every widget and tool but the launcher's own tools. */
    val uninstallable: (dev.omalauncher.widgets.WidgetSpec) -> Boolean = { false },
    /** Asks, then uninstalls the widget or tool: off home and out of the list, gone for good. */
    val uninstallWidget: (dev.omalauncher.widgets.WidgetSpec) -> Unit = {},
    /** The folder the app is in, by name; null for none. */
    val folderOf: (AppHit) -> String? = { null },
    /** Asks which folder to put the app in, or a new one's name. */
    val toFolder: (AppHit) -> Unit = {},
    /** Takes the app out of its folder, back into the list. */
    val unfolder: (AppHit) -> Unit = {},
)

/**
 * One entry of a long-press menu: its glyph, its name, red for the one that can't be undone. The menu's row shows it as
 * its glyph over [short]; a [pill] (the app's own shortcuts, asking the assistant, leaving a folder) is a line of its own.
 */
private class AppAction(
    val icon: ImageVector,
    val label: String,
    val red: Boolean = false,
    val short: String = label,
    val pill: Boolean = false,
    val run: () -> Unit,
)

/**
 * The launcher's actions in an app's long-press menu, most used first and the one that can't be undone last: home,
 * the assistant, and as fits the app its name, hiding, screen time, info, and uninstalling or deleting it.
 */
private fun AppHit.actions(handlers: AppHandlers): List<AppAction> {
    val home =
        if (handlers.pinned(this)) {
            AppAction(Icons.Close, "Remove from home", short = "Unpin") { handlers.unpin(this) }
        } else {
            AppAction(Icons.Plus, "Add to home", short = "Home") { handlers.pin(this) }
        }
    val ask = handlers.assistant()?.let { name -> AppAction(Icons.Agent, "Ask $name to use it", pill = true) { handlers.ask(this) } }
    val hideOther = AppAction(Icons.Hidden, "Hide from the app list", short = "Hide") { handlers.hideOther(this) }
    // Any app can go in a folder, whatever its kind.
    val inFolder = handlers.folderOf(this)
    val toFolder = AppAction(Icons.Folder, if (inFolder == null) "Add to folder" else "Move to another folder", short = "Folder") { handlers.toFolder(this) }
    val outOfFolder = inFolder?.let { AppAction(Icons.Close, "Remove from $it", pill = true) { handlers.unfolder(this) } }
    return when (this) {
        is AppHit.Linux ->
            listOfNotNull(
                home,
                ask,
                toFolder,
                outOfFolder,
                handlers.pinToSystem?.let { pin -> AppAction(Icons.Plus, "Add to the phone's home screen (One UI, DeX)", pill = true) { pin(app) } },
                hideOther,
                if (handlers.packaged(app)) AppAction(Icons.Delete, "Uninstall", red = true, short = "Uninstall") { handlers.uninstallLinux(app) } else null,
            )
        // A tool goes on home as a tile, or off it; a widget's screen is listed while the widget is on home. Either
        // can be uninstalled, whoever made it; the launcher's own apps and tools can only be hidden.
        is AppHit.Builtin -> {
            val spec = handlers.widget(this)
            listOfNotNull(
                spec?.takeIf { id.startsWith(TOOL) }?.let {
                    if (handlers.widgetOnHome(it)) AppAction(Icons.Close, "Remove from home", short = "Unpin") { handlers.removeWidget(it) } else AppAction(Icons.Plus, "Add to home", short = "Home") { handlers.pin(this) }
                },
                toFolder,
                outOfFolder,
                hideOther,
                spec?.takeIf(handlers.uninstallable)?.let { AppAction(Icons.Delete, "Uninstall", red = true, short = "Uninstall") { handlers.uninstallWidget(it) } },
            )
        }
        is AppHit.Android -> {
            listOfNotNull(
                home,
                ask,
                toFolder,
                outOfFolder,
                AppAction(Icons.Edit, "Rename") { handlers.rename(app) },
                AppAction(Icons.Hidden, "Hide from the app list", short = "Hide") { handlers.hide(app) },
                AppAction(Icons.Timer, "Screen time", pill = true) { handlers.screenTime(app) },
                AppAction(Icons.Info, "App info", short = "Info") { handlers.info(app) },
                if (app.system) null else AppAction(Icons.Delete, "Uninstall", red = true, short = "Uninstall") { handlers.uninstall(app) },
            )
        }
        // Picked, it shows where it is on home; its own menu is there.
        is AppHit.Widget -> emptyList()
    }
}

/** What an app is, under its name in its menu: its type, and where it runs; a plain Android app needs no word, as Pixel's menus show them. */
private val AppHit.kind: String?
    get() =
        when (this) {
            is AppHit.Linux -> if (app.isWebApp) "Web app" else "App · Linux"
            is AppHit.Builtin -> if (itemKind == ItemKind.MiniApp) "Mini app · also a widget for home" else "App · Pilot OS"
            // The briefcase or clone mark on the icon says it too, but not in the list by name.
            is AppHit.Android ->
                when {
                    app.profile == null -> null
                    app.clone -> "App · Clone"
                    else -> "App · Work profile"
                }
            is AppHit.Widget -> "Widget"
        }

/** The app's own shortcuts, listed above its menu as stock launchers do; Linux apps have none. */
private fun AppHit.shortcuts(handlers: AppHandlers): List<Pair<String, () -> Unit>> =
    when (this) {
        is AppHit.Linux, is AppHit.Builtin, is AppHit.Widget -> emptyList()
        is AppHit.Android -> handlers.shortcuts(app)
    }

/** The app's icon and its silhouette (each null until loaded or if it has none), and a glyph for built-in apps (Files). */
private fun AppHit.icons(runtime: Runtime): Triple<ImageBitmap?, ImageBitmap?, ImageVector?> =
    when (this) {
        is AppHit.Linux -> Triple(runtime.linuxIcons[app.id], runtime.linuxMasks[app.id], if (app.exec == FILES_COMMAND) Icons.Folder else null)
        is AppHit.Android -> Triple(runtime.androidApps.icons[app.key], runtime.androidApps.masks[app.key], null)
        is AppHit.Builtin -> Triple(null, null, glyph)
        is AppHit.Widget -> Triple(null, null, Icons.Apps)
    }

/**
 * One app in the icon grid, as Pixel's drawer: its icon over its name on one line. Tonal while Enter in the bar would
 * open it; a long press opens its menu ([AppMenu]).
 */
@Composable
private fun HitCell(
    runtime: Runtime,
    hit: AppHit,
    handlers: AppHandlers,
    selected: Boolean = false,
) {
    val (icon, mask, glyph) = hit.icons(runtime)
    var menuOpen by remember { mutableStateOf(false) }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val haptics = LocalHapticFeedback.current
    val press = remember { MutableInteractionSource() }
    Column(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { bounds = it.screenBounds() }
            .pressScale(press)
            .alpha(if (hit.paused(runtime)) PausedAlpha else 1f)
            .clip(LauncherStyle.shape(16.dp))
            .then(if (selected) Modifier.background(Palette.tonal) else Modifier)
            .combinedClickable(
                interactionSource = press,
                indication = LocalIndication.current,
                onClick = { handlers.launch(hit) },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuOpen = true
                },
            ).padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AppIcon(hit.label, icon, mask, glyph, 48.dp, hit.spoken, hit.emoji)
        Spacer(Modifier.height(4.dp))
        BasicText(hit.label, style = Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (menuOpen) AppMenu(hit, handlers, bounds) { menuOpen = false }
    }
}

/** How many icons a grid row holds in [width]: five on most phones, as Pixel's drawer. */
private fun gridColumns(width: Dp) = (width / 68.dp).toInt().coerceAtLeast(1)

/** Room under the grid for the page indicator. */
val PageDotsHeight = 14.dp

/**
 * The bar's results, growing up from it. Empty query: Linux and Android apps to browse, and the chat.
 * Typing: matches best first on rounded cards, and the one row that says where Enter sends what's typed.
 */
@Composable
internal fun AppPanel(
    runtime: Runtime,
    state: LauncherState,
    search: BarSearch,
    highlighted: Int,
    handlers: AppHandlers,
    modifier: Modifier = Modifier,
) {
    // Cheap when nothing changed: the list is only replaced if the .desktop entries differ.
    LaunchedEffect(Unit) { runtime.refreshApps() }
    val linuxState by runtime.bootstrap.state.collectAsState()
    val query = state.query
    // With a work profile, the empty bar lists one profile's apps at a time, as stock drawers' tabs do.
    val (tabs, tab) = shownTabs(runtime, state)
    val listState = rememberLazyListState()
    // New results start at the bar, where the best match is.
    LaunchedEffect(query.isBlank(), search) { listState.scrollToItem(0) }

    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Pulling down past the end of the list drags the panel closed, like stock drawers.
    val pullToClose =
        remember(state, screenHeight, keyboard) {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    // Scrolling the results or the list puts the keyboard away, to see more of them, as Kvaesitso does.
                    if (source == NestedScrollSource.UserInput && available.y != 0f) keyboard?.hide()
                    // Half-closed and scrolling back up: reopen before scrolling the list.
                    if (source != NestedScrollSource.UserInput || available.y >= 0f || state.drawer.value >= 1f) return Offset.Zero
                    state.dragBy(-available.y / screenHeight)
                    return Offset(0f, available.y)
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                    state.dragBy(-available.y / screenHeight)
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (state.drawer.value >= 1f) return Velocity.Zero
                    state.settle(available.y)
                    return available
                }
            }
        }

    val context = LocalContext.current
    val haptics = rememberHaptics()
    // A tick as the tab turns, tapped or swiped, as a glance page's does.
    LaunchedEffect(runtime, state) { snapshotFlow { shownTabs(runtime, state).second }.drop(1).collect { haptics.tick() } }
    val linux = linuxState == LinuxState.Installed

    fun done() {
        state.query = ""
        state.closeNow()
    }
    // Contacts join the results once the phone allows it: asked for from a row while typing, never on its own.
    val prefs = remember(context) { context.getSharedPreferences("launcher", Context.MODE_PRIVATE) }
    var contactsAllowed by remember { mutableStateOf(Contacts.granted(context)) }
    var contactsDeclined by remember { mutableStateOf(prefs.getBoolean(CONTACTS_DECLINED, false)) }

    fun declineContacts() {
        contactsDeclined = true
        prefs.edit().putBoolean(CONTACTS_DECLINED, true).apply()
    }
    val askContacts =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            contactsAllowed = granted
            if (!granted) declineContacts()
        }
    val answer = remember(query) { Calculator.evaluate(query) }
    // Kept until the next results arrive, so the card doesn't blink with every letter typed.
    // Typed as such, or after /contacts; no other command finds people.
    val scoped = searchScope(query)
    val person = if (scoped != null) scoped.second.takeIf { scoped.first == SearchScope.Contacts }.orEmpty() else if (slashCommand(query) != null) "" else query
    val contacts by produceState(emptyList<Contact>(), person, contactsAllowed) {
        if (!contactsAllowed || person.isBlank() || Calculator.isSum(person)) {
            value = emptyList()
            return@produceState
        }
        delay(120)
        value = withContext(Dispatchers.IO) { Contacts.search(context, person, CONTACT_RESULTS) }
    }
    val whatsApp = runtime.androidApps.apps.firstOrNull { it.component.packageName == WHATSAPP && it.profile == null }
    // What Enter does with no app picked; the bar's picker decides between the agent and a search engine.
    val enter = enterAction(query, linux)
    // "/" and the start of a command: the commands card says what Enter does.
    val commandMode = makeShortcut(query) == null && (makeCommands(query).isNotEmpty() || scopeCommands(query).isNotEmpty())
    // An app found by "/": Enter opens it, so there's no row saying it would do something else.
    val miniAppCommand = slashCommand(query) != null && search.hits.isNotEmpty()
    val settingsHits = searchSettings(query)
    // Anything to show while typing; else the card says so, calmly, rather than going blank.
    val found =
        slashCommand(query) == "" || commandMode || search.hits.isNotEmpty() || answer != null || contacts.isNotEmpty() || settingsHits.isNotEmpty() ||
            enter is EnterAction.Make || enter is EnterAction.Open || (!contactsAllowed && !contactsDeclined && (person.any(Char::isLetter) || scoped?.first == SearchScope.Contacts))

    Box(modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        // Full width: a wide screen fits more icons in each row rather than leaving the sides empty.
        Column(Modifier.fillMaxSize()) {
            // Only as tall as its rows, so taps above a short list reach the scrim behind and close the panel.
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = EdgeGap), verticalArrangement = Arrangement.Bottom) {
                val panelBorder = Palette.border
                // The bar's card grown upward: the list, or what's found, on its top, one card with it (the bar squares its
                // top corners to meet it). It shrinks to the results as typing starts, and grows back to the list.
                // It comes out as the sheets on home do (BarRise, TileSheet): a card stacked behind the bar's, a little narrower,
                // its foot (a corner's height) tucked behind the bar, then widening to the bar's width and joining it. The bar's
                // card, as it's drawn now, is cut out of the foot, so the foot goes behind it and never shows through its glass.
                val rise = remember(state) { { state.drawer.value.coerceIn(0f, 1f) } }
                Box(
                    Modifier
                        // As tall as it can be, typing or not, so it never jumps as results come and go.
                        .weight(1f)
                        .fillMaxWidth()
                        // Room under the status bar, so the card's top reads as a card's and not the screen's edge.
                        .padding(top = 20.dp)
                        .stackedOnBar(rise)
                        .layout { measurable, constraints ->
                            val foot = BarCorner.roundToPx()
                            val p = measurable.measure(constraints.copy(minHeight = constraints.minHeight + foot, maxHeight = constraints.maxHeight + foot))
                            layout(p.width, p.height - foot) { p.place(0, 0) }
                        }.drawWithContent {
                            val side = BarRise.STACK_INSET.toPx() * (1f - BarRise.widened(rise()))
                            // The bar's top, here: the card's own bottom less what's still to rise (riseFromBar places it lower by that).
                            val top = size.height - BarCorner.toPx() - (1f - rise()) * state.panelHeight
                            val bar = barOutlinePath(Size(size.width + 2 * side, 4 * BarCorner.toPx()), BarCorner.toPx(), BarRise.squared(rise()) * BarCorner.toPx())
                            bar.translate(Offset(-side, top))
                            clipPath(bar, ClipOp.Difference) {
                                this@drawWithContent.drawContent()
                                // Its outline all round, as a sheet's: the part along its foot is behind the bar.
                                drawRoundRect(panelBorder, Offset(0.5.dp.toPx(), 0.5.dp.toPx()), Size(size.width - 1.dp.toPx(), size.height - 1.dp.toPx()), CornerRadius(BarCorner.toPx()), style = Stroke(1.dp.toPx()))
                            }
                        }.clip(RoundedCornerShape(BarCorner)),
                ) {
                    Glass()
                    // The sheets' handle, as they have it: the list is one of them, and a drag on it brings the list down.
                    Box(
                        Modifier
                            .align(Alignment.TopCenter)
                            .zIndex(1f)
                            .fillMaxWidth()
                            .height(24.dp)
                            .draggable(
                                orientation = Orientation.Vertical,
                                state = rememberDraggableState { dy -> state.dragBy(-dy / screenHeight) },
                                onDragStopped = { velocity -> state.settle(velocity) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) { Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Palette.muted)) }
                    // The list and what's found fade into each other as typing starts or the bar is cleared.
                    // Below the handle, fading in under it, so rows scroll away softly rather than under the handle.
                    // Above the foot tucked behind the bar, so the list and its letters end where the bar begins.
                    Crossfade(query.isBlank(), Modifier.padding(top = PanelTop, bottom = BarCorner).fadeTop(16.dp), animationSpec = tween(Motion.SHORT), label = "panel") { browsing ->
                    if (browsing) {
                        Column(Modifier.fillMaxSize().padding(start = 4.dp, end = 2.dp)) {
                            // Typing searches every profile, so the tabs show over the list alone.
                            if (tabs.size > 1) ProfileTabs(tabs, tab, onPick = { state.tab = it })
                            // A tab slides in from the side it was swiped or tapped towards.
                            AnimatedContent(
                                tab,
                                // Clipped, so rows scrolled up or stretched by an overscroll stop short of the tabs.
                                Modifier.weight(1f).clipToBounds().swipeTabs(runtime, state),
                                transitionSpec = {
                                    val sign = if (targetState.ordinal > initialState.ordinal) 1 else -1
                                    slideInHorizontally(Motion.spatial()) { it * sign } togetherWith slideOutHorizontally(Motion.spatial()) { -it * sign }
                                },
                                label = "drawer tab",
                            ) { shown ->
                                AppList(runtime, linuxState, state, handlers, pullToClose, icons = !LauncherStyle.textAppList, work = shown == DrawerTab.Work, Modifier.fillMaxSize())
                            }
                        }
                    } else if (!found) {
                        when {
                            scoped == null -> NoMatch(runtime, state, query, ::done)
                            scoped.second.isEmpty() -> NothingFound(scoped.first.title, "Type what to find")
                            else -> NothingFound("Nothing called “${scoped.second}”", "Among ${scoped.first.title.lowercase()}", "Search everything") { state.query = scoped.second }
                        }
                    } else {
                        // What's found sits at the bottom, by the bar, the best right over it.
                        Column(Modifier.fillMaxSize().padding(horizontal = 4.dp), verticalArrangement = Arrangement.Bottom) {
                            BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                                val columns = gridColumns(maxWidth)
                                val slash = query.trimStart().startsWith("/")
                                // Rows bottom-up: the first item sits right above the bar.
                                LazyColumn(
                                    state = listState,
                                    reverseLayout = true,
                                    modifier = Modifier.fillMaxWidth().nestedScroll(pullToClose),
                                    // Clear of the fade at the top, so the last label reads whole.
                                    contentPadding = PaddingValues(top = 16.dp, bottom = 4.dp),
                                ) {
                                    // Bottom up, each group's label after it, as Pixel's search groups them: a sum's answer by the
                                    // bar, then the apps (best first), or the offer to make one when none matches; Searcho's "/"
                                    // toggles and make shortcuts; the apps that search it themselves; then settings and people.
                                    answer?.let { value ->
                                        item(key = "answer") {
                                            // Enter copies it unless an app is picked, so it takes the highlight the enter row would.
                                            AnswerCard(query, Calculator.format(value), selected = highlighted == -1) {
                                                haptics.confirm()
                                                copyToClipboard(context, Calculator.format(value))
                                                done()
                                            }
                                        }
                                    }
                                    // The best few apps, so people, settings and the rest fit too; all of a search command's.
                                    val hits = if (scoped != null) search.hits else search.hits.take(SEARCH_APPS)
                                    if (hits.isNotEmpty()) {
                                        // Icons whatever the app list's style: they're quicker to tell apart while searching.
                                        hits.chunked(columns).forEachIndexed { r, cells ->
                                            item(key = "q:$r") {
                                                Row(Modifier.fillMaxWidth()) {
                                                    cells.forEachIndexed { i, hit -> Box(Modifier.weight(1f)) { HitCell(runtime, hit, handlers, selected = r * columns + i == highlighted) } }
                                                    repeat(columns - cells.size) { Spacer(Modifier.weight(1f)) }
                                                }
                                            }
                                        }
                                        item(key = "h:apps") { Section(scoped?.first?.title ?: "Results") }
                                    }
                                    if (slash && makeShortcut(query) == null && scoped == null) {
                                        // "/" is command mode: the commands that what's typed could become, by the bar, then (before
                                        // anything's typed after it) the quick settings above them, as Searcho's "/" shows them.
                                        val scopes = scopeCommands(query)
                                        val commands = makeCommands(query)
                                        if (scopes.isNotEmpty() || commands.isNotEmpty()) {
                                            item(key = "make") {
                                                CommandsCard(scopes, commands, columns, onScope = { state.query = "/${it.short} " }) { making ->
                                                    make(runtime, state, making, "")
                                                    done()
                                                }
                                            }
                                            item(key = "h:make") { Section("Commands") }
                                        }
                                        if (slashCommand(query) == "") {
                                            item(key = "toggles") { QuickToggles(onDone = ::done) }
                                            item(key = "h:toggles") { Section("Quick settings") }
                                        }
                                    }
                                    if (settingsHits.isNotEmpty()) {
                                        item(key = "settings") { SettingsCard(settingsHits, onDone = ::done) }
                                        item(key = "h:settings") { Section("Settings") }
                                    }
                                    if (contacts.isNotEmpty()) {
                                        item(key = "contacts") { ContactsCard(runtime, contacts, whatsApp, onDone = ::done) }
                                        item(key = "h:contacts") { Section("Contacts") }
                                    } else if (!contactsAllowed && !contactsDeclined && answer == null && (person.any(Char::isLetter) || scoped?.first == SearchScope.Contacts)) {
                                        item(key = "contacts-allow") {
                                            AllowContactsRow(onAllow = { askContacts.launch(Manifest.permission.READ_CONTACTS) }, onNo = ::declineContacts)
                                        }
                                    }
                                }
                            }
                            // A row above the bar only when Enter does something the bar's icon doesn't say: make something,
                            // open a web address. Searching or asking goes where the icon shows; a sum's answer is its own card.
                            if ((enter is EnterAction.Make || enter is EnterAction.Open) && !commandMode && !miniAppCommand) {
                                EnterRow(runtime, enter, query, selected = highlighted == -1) {
                                    when (enter) {
                                        is EnterAction.Make -> make(runtime, state, enter.making, enter.description)
                                        is EnterAction.Open -> openWeb(context, enter.url)
                                        else -> {}
                                    }
                                    done()
                                }
                            }
                        }
                    }
                    }
                }
            }
        }
    }
}

/**
 * A row of a search result card, as Google's search lists them: [icon] ([RowIcon], or the app's own), the title, a
 * muted line under it and [end] at its end; tonal while Enter would pick it.
 */
@Composable
internal fun ResultRow(
    title: String,
    subtitle: String?,
    icon: @Composable () -> Unit,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    end: @Composable RowScope.() -> Unit = {},
) = ResultRow(AnnotatedString(title), subtitle, icon, selected, onLongClick, onClick, end)

/** [ResultRow] with a styled title: the query in bold, as Google's suggestions show it. */
@Composable
internal fun ResultRow(
    title: AnnotatedString,
    subtitle: String?,
    icon: @Composable () -> Unit,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
    end: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (selected) Modifier.background(Palette.tonal) else Modifier)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Column(Modifier.weight(1f)) {
            BasicText(title, style = Mono.copy(fontSize = TextSize.Item), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) BasicText(subtitle, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end()
    }
}

/** Search results on one rounded card, as settings groups its rows, with the gap cards keep between them. */
@Composable
internal fun ResultCard(vararg rows: @Composable () -> Unit) = Box(Modifier.padding(vertical = 6.dp)) { GroupCard(*rows) }

private const val CONTACTS_DECLINED = "contacts_declined"

/** Where the list and what's found start in the card: under its handle. */
private val PanelTop = 20.dp

/** Fades what's drawn in from transparent over its top [height], as rows scroll away under the card's edge. */
internal fun Modifier.fadeTop(height: Dp) =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = height.toPx()), blendMode = BlendMode.DstIn)
    }
private const val CONTACT_RESULTS = 3
private const val WHATSAPP = "com.whatsapp"

/**
 * The row above the bar that says what Enter does without an app picked, where the bar's icon doesn't say it, and
 * does it when tapped: make something ([EnterAction.Make]) or open a web address ([EnterAction.Open]). Laid out as
 * Google's search suggestions: the icon in a tonal circle, what's typed in bold.
 */
@Composable
private fun EnterRow(
    runtime: Runtime,
    action: EnterAction,
    query: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    // Its icon, what it does, then what it does it with, in bold.
    val (icon, lead, typed) =
        if (action is EnterAction.Make) {
            val what = action.making.what
            Triple(
                if (action.making == Making.App) Icons.Apps else Icons.Toolbox,
                if (action.description.isEmpty()) "Make $what: say what it should do" else "Make $what with ${runtime.agents.default?.let { ASSISTANT } ?: "an agent"}: ",
                action.description,
            )
        } else {
            Triple(Icons.Globe, "Open ", query.trim().replace('\n', ' '))
        }
    val label =
        buildAnnotatedString {
            append(lead)
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(typed) }
        }
    ResultCard({ ResultRow(label, null, icon = { RowIcon(icon, Palette.tonal) }, selected = selected, onClick = onClick) })
}

/**
 * The "/" commands: those that search one kind of thing (contacts, Linux apps, mini apps), then those that make
 * something, each asking what it should do before an agent makes it. Only "/" lists them, so search itself stays to
 * what's there.
 */
@Composable
private fun CommandsCard(
    scopes: List<SearchScope>,
    commands: List<Making>,
    columns: Int,
    onScope: (SearchScope) -> Unit,
    onMake: (Making) -> Unit,
) {
    // A command: its name, the two letters that run it, its icon.
    class Command(
        val name: String,
        val typed: String,
        val icon: ImageVector,
        val run: () -> Unit,
    )
    val all =
        scopes.map { scope ->
            val icon =
                when (scope) {
                    SearchScope.Contacts -> Icons.Phone
                    SearchScope.Linux -> Icons.Terminal
                    SearchScope.Mini -> Icons.Tool
                }
            Command(scope.title, "/${scope.short}", icon) { onScope(scope) }
        } + commands.map { making -> Command(if (making == Making.App) "New app" else "New widget", making.command, if (making == Making.App) Icons.Apps else Icons.Toolbox) { onMake(making) } }
    // As the apps above them: a grid of icons, so more commands show at once.
    Column(Modifier.padding(vertical = 6.dp)) {
        all.chunked(columns).forEach { cells ->
            Row(Modifier.fillMaxWidth()) {
                for (c in cells) {
                    val press = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .weight(1f)
                            .pressScale(press)
                            .clip(LauncherStyle.shape(16.dp))
                            .clickable(press, LocalIndication.current, onClick = c.run)
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        AppIcon(c.name, null, null, c.icon, 48.dp)
                        Spacer(Modifier.height(4.dp))
                        BasicText(c.name, style = Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicText(c.typed, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small, textAlign = TextAlign.Center), maxLines = 1)
                    }
                }
                repeat(columns - cells.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** What a result is (ItemKind), as a small tonal pill at its end, so a mini app isn't taken for an app. */
@Composable
internal fun KindTag(kind: ItemKind) =
    BasicText(
        kind.label,
        Modifier.padding(start = 8.dp).clip(CircleShape).background(Palette.tonal).padding(horizontal = 8.dp, vertical = 3.dp),
        style = Mono.copy(fontSize = 11.sp, color = Palette.muted, fontWeight = FontWeight.Medium),
        maxLines = 1,
    )

/** A sum's answer, large, over the sum as typed; a tap (or Enter, while it's [selected]) copies it. */
@Composable
private fun AnswerCard(
    query: String,
    answer: String,
    selected: Boolean,
    onCopy: () -> Unit,
) {
    Column(
        Modifier
            .padding(vertical = 6.dp)
            .fillMaxWidth()
            .clip(LauncherStyle.shape(28.dp))
            .background(if (selected) Palette.tonal else Palette.surface)
            .clickable(onClick = onCopy)
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        BasicText(Calculator.pretty(query), style = Mono.copy(color = Palette.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText("= $answer", style = Mono.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText("Tap to copy", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}

/**
 * Contacts matching what's typed, each with buttons to call (the dialer, filled in), text, and
 * WhatsApp when it's installed. A tap on the name opens the contact.
 */
@Composable
private fun ContactsCard(
    runtime: Runtime,
    contacts: List<Contact>,
    whatsApp: AndroidApp?,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    ResultCard(
        *contacts
            .map { contact ->
                // Each of a contact's actions opens its app there, and the bar closes.
                fun go(action: (Context, Contact) -> Boolean): () -> Unit = {
                    action(context, contact)
                    onDone()
                }
                @Composable {
                    ResultRow(
                        contact.name,
                        listOf(contact.kind, contact.number).filter { it.isNotBlank() }.joinToString(" · "),
                        icon = {
                            Box(Modifier.padding(end = 14.dp).size(36.dp).clip(CircleShape).background(Palette.tonal), contentAlignment = Alignment.Center) {
                                BasicText(initials(contact.name), style = Mono.copy(fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))
                            }
                        },
                        onClick = go(Contacts::open),
                    ) {
                        ContactButton("Call", Icons.Phone, go(Contacts::call))
                        ContactButton("Message", Icons.Message, go(Contacts::message))
                        if (whatsApp != null) {
                            // WhatsApp's own icon, as the app list draws it.
                            val mono = LauncherStyle.monochromeIcons
                            val bmp = if (mono) runtime.androidApps.masks[whatsApp.key] else runtime.androidApps.icons[whatsApp.key]
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = go(Contacts::whatsApp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (bmp != null) {
                                    Image(bmp, "WhatsApp", Modifier.size(26.dp), colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null)
                                } else {
                                    // Its icon not loaded yet: its initial, so it isn't taken for the message button beside it.
                                    Box(Modifier.size(26.dp).clip(CircleShape).background(Palette.tonal), contentAlignment = Alignment.Center) {
                                        BasicText("W", style = Mono.copy(fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))
                                    }
                                }
                            }
                        }
                    }
                }
            }.toTypedArray(),
    )
}

/** A small action at a contact row's end: an accent icon in a round 48dp target. */
@Composable
private fun ContactButton(
    description: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Image(icon, description, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.accent)) }
}

/** Offers to find contacts from the bar; asked once, and never again after a no. */
@Composable
private fun AllowContactsRow(
    onAllow: () -> Unit,
    onNo: () -> Unit,
) {
    ResultCard({
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RowIcon(Icons.Phone, Palette.tonal)
            BasicText("Find contacts here too?", Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
            ActionButton("No", Palette.muted, onNo)
            ActionButton("Allow", Palette.accent, onAllow)
        }
    })
}

@Composable
internal fun SearchField(
    query: String,
    onChange: (String) -> Unit,
    onGo: () -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val style = Mono.copy(fontSize = Mono.fontSize * 1.1f)
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(Palette.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        modifier =
            modifier
                .leavesUpDown()
                .fillMaxWidth()
                .clip(LauncherStyle.shape(24.dp))
                .background(Palette.surface)
                .padding(horizontal = 18.dp, vertical = 12.dp),
        decorationBox = { inner ->
            Box {
                if (query.isEmpty()) BasicText(sentenceCase(placeholder), style = style.copy(color = Palette.muted))
                inner()
            }
        },
    )
}

/**
 * Every app, to browse: the launcher's own apps, mini apps, web apps, Linux's (or the offer to install
 * it) and Android's A to Z, each under its section's label, as names ([icons] false) or an icon grid, with the letters
 * down the right edge to jump through Android's in both. The [work] tab lists the work profile's apps alone.
 */
@Composable
private fun AppList(
    runtime: Runtime,
    linuxState: LinuxState,
    state: LauncherState,
    handlers: AppHandlers,
    pullToClose: NestedScrollConnection,
    icons: Boolean,
    /** The work profile's apps instead of the personal ones (the owner's, and clones as stock drawers list them). */
    work: Boolean,
    modifier: Modifier = Modifier,
) {
    // Every app this tab lists, of every kind; folders, at the list's top as One UI's, hold any of them (as icons and
    // as names alike), and an app in one leaves its section.
    val allAndroid = runtime.androidApps.apps.filter { it.work == work }.map { AppHit.Android(it) }
    val allLauncher = if (work) emptyList() else ownApps(runtime)
    val allWidgets = if (work) emptyList() else widgetApps(runtime)
    val allLinux = if (!work && linuxState == LinuxState.Installed) linuxHits(runtime) else emptyList()
    val pool = allLauncher + allWidgets + allLinux + allAndroid
    val byKey = pool.associateBy { it.key }
    val folders = runtime.folders.folders.mapNotNull { f -> f.apps.mapNotNull(byKey::get).takeIf { it.isNotEmpty() }?.let { FolderSlot(f.name, it, f.shownIcon) } }
    val filed = folders.flatMapTo(HashSet()) { f -> f.hits.map { it.key } }
    val android = allAndroid.filter { it.key !in filed }
    val entries = remember(android) { textEntries(android.map(::AppSlot)) }
    val launcher = allLauncher.filter { it.key !in filed }
    val widgets = allWidgets.filter { it.key !in filed }
    val (webApps, linuxApps) = allLinux.filter { it.key !in filed }.partition { (it as AppHit.Linux).app.isWebApp }
    // Above Android's letters, the strip reaches the top (folders, the row and the launcher's apps), mini apps, web apps
    // and Linux's apps.
    val letters = remember(entries, widgets.isEmpty(), webApps.isEmpty(), linuxApps.isEmpty()) {
        listOf(TOP) + listOfNotNull(MINI.takeIf { widgets.isNotEmpty() }, WEB.takeIf { webApps.isNotEmpty() }, LINUX.takeIf { linuxApps.isNotEmpty() }) + entries.mapNotNull { it.letter }
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val indexed = letters.size > 2
    // The folder open in the list's place, as Searcho opens them; it closes once it's gone (emptied, or removed).
    var openFolder by remember { mutableStateOf<String?>(null) }
    val open = folders.firstOrNull { it.name == openFolder }
    LaunchedEffect(open == null) { if (open == null) openFolder = null }
    BackHandler(enabled = open != null) { openFolder = null }
    // A folder's long-press menu, and what it starts: renaming it, or adding apps to it.
    var folderMenu by remember { mutableStateOf<Pair<String, Rect>?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<String?>(null) }
    // Where the open folder's icon is in the list's place, which it grows out of and goes back into.
    var folderFrom by remember { mutableStateOf(TransformOrigin.Center) }
    val frame = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val openIt = { name: String, at: Rect ->
        frame[0]?.takeIf { it.isAttached }?.screenBounds()?.takeIf { it.width > 0f && it.height > 0f }?.let { box ->
            folderFrom = TransformOrigin((at.center.x - box.left) / box.width, (at.center.y - box.top) / box.height)
        }
        openFolder = name
    }
    val menuAt = { name: String, at: Rect -> folderMenu = name to at }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // The letters run along the bottom, under the apps; the grid has the whole width.
        val columns = gridColumns(maxWidth)
        // Android's apps in the list's order, as the grid's rows.
        // The list starts near the card's top, under its title, so as many apps as fit show; scrolling takes the title away.
        val reach = maxHeight * 0.06f
        val androidRows = remember(entries, columns) { entries.map { it.slot }.chunked(columns) }
        // A folder grows out of its icon as the list fades past it, and shrinks back into the icon over the list.
        AnimatedContent(
            open,
            Modifier.fillMaxSize().onPlaced { frame[0] = it },
            transitionSpec = {
                val pivot = folderFrom
                val opening = targetState != null
                val transform =
                    if (opening) {
                        (fadeIn(Motion.fade()) + scaleIn(Motion.spatial(), initialScale = FOLDER_FROM, transformOrigin = pivot)) togetherWith
                            (fadeOut(Motion.fade()) + scaleOut(Motion.spatial(), targetScale = LIST_PAST, transformOrigin = pivot))
                    } else {
                        (fadeIn(Motion.fade()) + scaleIn(Motion.spatialExit(), initialScale = LIST_PAST, transformOrigin = pivot)) togetherWith
                            (fadeOut(Motion.fade()) + scaleOut(Motion.spatialExit(), targetScale = FOLDER_FROM, transformOrigin = pivot))
                    }
                // The folder stays on top both ways.
                transform.apply { targetContentZIndex = if (opening) 1f else -1f }
            },
            contentKey = { it?.name },
            label = "folder",
        ) { folder ->
        if (folder != null) {
            FolderView(runtime, folder, handlers, icons, columns, reach, pullToClose, onBack = { openFolder = null }, onRename = { renaming = folder.name }, onAdd = { adding = folder.name }, onIcon = { picking = folder.name })
            return@AnimatedContent
        }
        Column(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().nestedScroll(pullToClose),
                state = listState,
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                item(key = "title") { ListTitle(if (work) "Work apps" else "Apps", reach) }

                fun iconRow(
                    key: String,
                    cells: List<Slot>,
                ) = item(key = key) {
                    Row(Modifier.fillMaxWidth()) {
                        for (slot in cells) {
                            Box(Modifier.weight(1f)) {
                                when (slot) {
                                    is AppSlot -> HitCell(runtime, slot.hit, handlers)
                                    is FolderSlot -> FolderCell(slot, openIt, menuAt)
                                }
                            }
                        }
                        repeat(columns - cells.size) { Spacer(Modifier.weight(1f)) }
                    }
                }

                // Each section under its label, as every row of the list is: icons, or icon and name; the strip's marks
                // jump to them.
                fun section(
                    title: String,
                    apps: List<AppHit>,
                ) {
                    if (apps.isEmpty()) return
                    item(key = "s:$title") { Section(title) }
                    if (icons) {
                        apps.map(::AppSlot).chunked(columns).forEachIndexed { r, cells -> iconRow("$title:$r", cells) }
                    } else {
                        items(apps, key = { "a:" + it.key }) { hit -> TextAppRow(runtime, hit, handlers, modifier = Modifier.animateItem(placementSpec = Motion.spatial())) }
                    }
                }
                // Folders first, at the top, as One UI's drawer keeps them.
                if (folders.isNotEmpty()) {
                    item(key = "s:folders") { Section("folders") }
                    if (icons) {
                        folders.chunked(columns).forEachIndexed { r, cells -> iconRow("folders:$r", cells) }
                    } else {
                        items(folders, key = { it.key }) { folder -> FolderRow(folder, openIt, menuAt, Modifier.animateItem(placementSpec = Motion.spatial())) }
                    }
                }
                // Pilot OS's own apps: the chat, the store, Linux apps and settings.
                section("Pilot OS", launcher)
                section("mini apps", widgets)
                section("web apps", webApps)
                when {
                    // Even without apps, so work apps can be turned back on.
                    work -> item(key = "s:work") { WorkHeader(runtime) }
                    linuxState == LinuxState.Installed -> section("linux", linuxApps)
                    else -> item(key = "linux-offer") { LinuxOffer(linuxState, state) }
                }
                if (!work && entries.isNotEmpty()) item(key = "s:android") { Section("android") }
                if (icons) {
                    androidRows.forEachIndexed { r, cells -> iconRow("android:$r", cells) }
                } else {
                    items(entries, key = { "a:" + it.slot.key }) { entry -> TextAppRow(runtime, (entry.slot as AppSlot).hit, handlers, entry.letter, Modifier.animateItem(placementSpec = Motion.spatial())) }
                }
            }
            // How many of the list's items a section takes: its label, then its apps (rows of them as icons).
            fun sectionItems(apps: List<AppHit>) = if (apps.isEmpty()) 0 else 1 + if (icons) (apps.size + columns - 1) / columns else apps.size
            // The title, and the folders under it.
            val head = 1 + if (folders.isEmpty()) 0 else 1 + if (icons) (folders.size + columns - 1) / columns else folders.size
            if (indexed) {
                // Under the apps, right above the bar, where a thumb already is.
                // As wide as the bar's shortcuts and field below it, so the three line up.
                AlphabetIndex(letters, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) { letter ->
                    // The top, Linux's label after the tools and the launcher's apps, or Android's: their items end
                    // the list, so a letter's item counts back from the end (its label as names, its row as icons).
                    val item =
                        when (letter) {
                            TOP -> 0
                            MINI -> head + listOf(launcher).sumOf(::sectionItems)
                            WEB -> head + listOf(launcher, widgets).sumOf(::sectionItems)
                            LINUX -> head + listOf(launcher, widgets, webApps).sumOf(::sectionItems)
                            else -> {
                                val (count, at) =
                                    if (icons) {
                                        androidRows.size to androidRows.indexOfFirst { row -> row.any { indexLetter(it.label) == letter } }
                                    } else {
                                        entries.size to entries.indexOfFirst { it.letter == letter }
                                    }
                                listState.layoutInfo.totalItemsCount - count + at
                            }
                        }
                    scope.launch { listState.scrollToItem(item) }
                }
            }
        }
        }
    }
    folderMenu?.let { (name, at) ->
        val actions =
            listOf(
                AppAction(Icons.Edit, "Rename") { renaming = name },
                AppAction(Icons.Image, "Change icon", short = "Icon") { picking = name },
                AppAction(Icons.Plus, "Add apps", short = "Add apps") { adding = name },
                AppAction(Icons.Delete, "Remove folder", red = true, short = "Remove") { runtime.folders.delete(name) },
            )
        ActionMenu(at, actions) { folderMenu = null }
    }
    renaming?.let { name ->
        TextDialog("Rename folder", name, "save", onDismiss = { renaming = null }) { new ->
            renaming = null
            runtime.folders.rename(name, new)
            // Into one already called that, it's that one now; an open folder stays open under its new name.
            val now = runtime.folders.folders.firstOrNull { it.name.equals(new.trim(), ignoreCase = true) }?.name
            if (openFolder == name) openFolder = now
        }
    }
    adding?.let { name -> AddAppsSheet(runtime, name, pool) { adding = null } }
    picking?.let { name -> FolderIconSheet(runtime, name) { picking = null } }
}

/** How small an open folder starts out at its icon, and how far past its size the list grows as it fades behind it. */
private const val FOLDER_FROM = 0.6f
private const val LIST_PAST = 1.05f

/** The strip's marks for the list's top (folders, the row and the launcher's apps), mini apps, web apps and Linux's apps, above A to Z. */
private const val TOP = '★'
private const val MINI = '◆'
private const val WEB = '◇'
private const val LINUX = '›'

/** The A–Z strip's height: taller than the letters, so a thumb finds it. */
private val IndexHeight = 36.dp

/** The work tab's label, and the switch stock drawers have there to pause work apps or turn them back on. */
@Composable
private fun WorkHeader(runtime: Runtime) {
    val apps = runtime.androidApps
    val paused = apps.workProfiles.any { apps.paused(it) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.weight(1f)) { Section(if (paused) "Work apps are paused" else "Work apps") }
        ActionButton(if (paused) "Turn on" else "Pause", Palette.accent) { apps.pauseWork(!paused) }
    }
}

/** Personal and work, as Pixel's drawer splits them: two tabs across the top of the list, the picked one tonal. */
@Composable
private fun ProfileTabs(
    tabs: List<DrawerTab>,
    chosen: DrawerTab,
    onPick: (DrawerTab) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (tab in tabs) {
            val picked = tab == chosen
            Box(
                Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(if (picked) Palette.tonal else Palette.surface)
                    .clickable { onPick(tab) },
                contentAlignment = Alignment.Center,
            ) {
                BasicText(tab.label, style = Mono.copy(fontWeight = FontWeight.SemiBold, color = if (picked) Palette.foreground else Palette.muted))
            }
        }
    }
}

/** Where the Linux apps would be listed, without Linux: their section, holding one row that offers to install it. */
@Composable
private fun LinuxOffer(
    linuxState: LinuxState,
    state: LauncherState,
) {
    Column {
        Section("Linux")
        ResultCard({
            ResultRow(
                if (linuxState is LinuxState.Installing) "Installing Linux…" else "Install Linux",
                "For Linux apps, and agents that work on your phone",
                icon = { RowIcon(Icons.Terminal, Palette.tonal) },
                onClick = {
                    state.closeNow()
                    state.linuxOpen = true
                },
            )
        })
    }
}

/** An app in the list; the first of each letter shows the letter beside it. */
private class ListedApp(
    val slot: Slot,
    val letter: Char?,
)

/** A place in Android's part of the list: an app, or a folder of apps, sorted by name together. */
private sealed interface Slot {
    val label: String
    val key: String
}

private data class AppSlot(
    val hit: AppHit,
) : Slot {
    override val label get() = hit.label
    override val key get() = hit.key
}

private data class FolderSlot(
    val name: String,
    val hits: List<AppHit>,
    /** Its icon's id (AppFolder.shownIcon). */
    val icon: String = "folder",
) : Slot {
    override val label get() = name
    override val key get() = "f:$name"
}

/** The letter an app files under: its first letter without accents, or # for digits and symbols. */
private fun indexLetter(label: String): Char {
    val first = Normalizer.normalize(label.trim().take(1), Normalizer.Form.NFD).firstOrNull()?.uppercaseChar() ?: '#'
    return if (first in 'A'..'Z') first else '#'
}

/** [apps] by name, the first of each letter carrying it; # first, as stock launchers sort it. */
private fun textEntries(apps: List<Slot>): List<ListedApp> {
    val groups = apps.sortedWith(compareBy<Slot>({ indexLetter(it.label).let { c -> if (c == '#') ' ' else c } }, { it.label.lowercase() })).groupBy { indexLetter(it.label) }
    return groups.flatMap { (letter, group) -> group.mapIndexed { i, hit -> ListedApp(hit, letter.takeIf { i == 0 }) } }
}

/** The list's large title, at the bottom of [height] of room: what keeps its first rows within a thumb's reach. */
@Composable
private fun ListTitle(
    title: String,
    height: Dp,
) {
    Box(Modifier.fillMaxWidth().height(height.coerceAtLeast(48.dp)).padding(start = 18.dp, bottom = 4.dp), contentAlignment = Alignment.BottomStart) {
        BasicText(title, style = Mono.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold))
    }
}

/** The icon pack's plate and the ink that reads on it, for the launcher's own glyph icons (AndroidAppCatalog.packPlate). */
internal val LocalIconPlate = androidx.compose.runtime.staticCompositionLocalOf<Pair<ImageBitmap, Color>?> { null }

/** Typing found nothing: said in the middle of the card, with where to look instead (the shortcuts below it). */
@Composable
private fun NothingFound(
    title: String,
    line: String,
    /** Somewhere else to look, as a button under the line. */
    action: String? = null,
    onAction: () -> Unit = {},
) = Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.entrance(from = 0.96f)) {
        Image(Icons.Search, null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(Palette.muted))
        BasicText(
            title,
            Modifier.padding(top = 12.dp),
            style = Mono.copy(fontSize = TextSize.Item, textAlign = TextAlign.Center),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        BasicText(
            line,
            Modifier.padding(top = 4.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small, textAlign = TextAlign.Center),
        )
        if (action != null) Box(Modifier.padding(top = 16.dp)) { ActionButton(action, Palette.accent, onAction) }
    }
}

/** How many apps search shows, the best first. */
internal const val SEARCH_APPS = 4

/** The list's card: rounded on top, square where it meets the bar's card. */
internal val PanelShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/** A list row's icon. */
private val RowIconSize = 32.dp

/** Room at a row's start for its letter, so every name lines up whether or not it starts a letter. */
private val LetterGutter = 28.dp

/**
 * One app in the list by name, as minimal launchers list them (its section says whether it's a Linux app).
 * A long press opens its shortcuts and menu like an icon's.
 */
@Composable
private fun TextAppRow(
    runtime: Runtime,
    hit: AppHit,
    handlers: AppHandlers,
    /** The letter it starts, shown beside it when it's the first app of that letter. */
    letter: Char? = null,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val haptics = LocalHapticFeedback.current
    val press = remember { MutableInteractionSource() }
    val (icon, mask, glyph) = hit.icons(runtime)
    // The whole width a target, its icon then its name, as every row of the list has them; it gives a little when pressed.
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .onGloballyPositioned { bounds = it.screenBounds() }
            .pressScale(press, to = 0.98f)
            .alpha(if (hit.paused(runtime)) PausedAlpha else 1f)
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = press,
                indication = LocalIndication.current,
                onClick = { handlers.launch(hit) },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuOpen = true
                },
            ).padding(end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(letter?.toString().orEmpty(), Modifier.width(LetterGutter), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center))
        AppIcon(hit.label, icon, mask, glyph, RowIconSize, hit.spoken, hit.emoji)
        Spacer(Modifier.width(14.dp))
        BasicText(hit.label, Modifier.weight(1f, fill = false), style = Mono.copy(fontSize = 19.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (menuOpen) AppMenu(hit, handlers, bounds) { menuOpen = false }
    }
}


/**
 * The letters along the bottom of the list, as a row: a tap jumps to a letter, a drag along it scrubs through the list,
 * the letters near the thumb rising out of the row and the one under it shown large above.
 */
@Composable
private fun AlphabetIndex(
    letters: List<Char>,
    modifier: Modifier = Modifier,
    onPick: (Char) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var current by remember { mutableStateOf<Char?>(null) }
    var finger by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    val pick by rememberUpdatedState { x: Float ->
        finger = x.coerceIn(0f, width.toFloat())
        val letter = letters[(x / width * letters.size).toInt().coerceIn(0, letters.lastIndex)]
        if (letter != current) {
            current = letter
            // A firm click per letter, so scrubbing can be felt.
            haptics.performHapticFeedback(HapticFeedbackType.VirtualKey)
            onPick(letter)
        }
    }
    Box(
        modifier
            .height(IndexHeight)
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            // Not restarted by the list it scrolls (pick reads the latest letters), and the bubble goes whatever ends the touch.
            .pointerInput(Unit) {
                awaitEachGesture {
                    try {
                        val down = awaitFirstDown()
                        down.consume()
                        pick(down.position.x)
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            pick(change.position.x)
                        }
                    } finally {
                        current = null
                    }
                }
            },
    ) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            letters.forEachIndexed { i, letter ->
                val active = letter == current
                BasicText(
                    letter.toString(),
                    Modifier.graphicsLayer {
                        // Letters near the thumb grow and rise out of the row.
                        val reach = width / letters.size * 3f
                        val near = if (current == null) 0f else (1f - abs((i + 0.5f) * width / letters.size - finger) / reach).coerceAtLeast(0f)
                        scaleX = 1f + near * 0.6f
                        scaleY = scaleX
                        translationY = -near * 10.dp.toPx()
                    },
                    // Faint until touched, so the list reads clean.
                    style = Mono.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (active) Palette.accent else Palette.foreground.copy(alpha = if (current == null) 0.3f else 0.6f)),
                )
            }
        }
        // The letter under the thumb, large above it, as phones' contact lists show it.
        current?.let { letter ->
            val bubble = 56.dp
            BasicText(
                letter.toString(),
                Modifier
                    .offset { IntOffset((finger - bubble.toPx() / 2).roundToInt().coerceIn(0, (width - bubble.toPx()).roundToInt().coerceAtLeast(0)), -(bubble + 12.dp).roundToPx()) }
                    .size(bubble)
                    .clip(LauncherStyle.shape(18.dp))
                    .background(Palette.accent)
                    .wrapContentHeight(),
                style = Mono.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Palette.onAccent, textAlign = TextAlign.Center),
            )
        }
    }
}

/** A section's label in the list and the search results: accent, sentence case, above its card (as settings' groups). */
@Composable
internal fun Section(title: String) {
    BasicText(
        sentenceCase(title),
        Modifier.padding(start = 18.dp, top = 16.dp, bottom = 6.dp),
        style = Mono.copy(color = Palette.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * An app's icon at [size]: its own, its silhouette in the accent with monochrome icons, the launcher's own apps'
 * glyph in a tonal circle, or initials for an app without one.
 */
@Composable
private fun AppIcon(
    label: String,
    icon: ImageBitmap?,
    mask: ImageBitmap?,
    glyph: ImageVector?,
    size: Dp,
    /** What screen readers say for it, as in [AppHit.spoken]. */
    spoken: String = label,
    /** A mini app's own emoji, in place of [glyph]. */
    emoji: String? = null,
) {
    val mono = LauncherStyle.monochromeIcons
    val plate = LocalIconPlate.current
    // In the adaptive icon shape the apps' own icons have, or on the icon pack's plate, so the launcher's own apps sit
    // among them as equals.
    when {
        emoji != null ->
            Box(Modifier.size(size).clip(AdaptiveShape).background(if (mono) Palette.surface else Palette.tonal), contentAlignment = Alignment.Center) {
                BasicText(emoji, Modifier.semantics { contentDescription = spoken }, style = Mono.copy(fontSize = (size.value * 0.5f).sp, lineHeight = (size.value * 0.6f).sp))
            }
        glyph != null && plate != null && !mono ->
            Box(Modifier.size(size), contentAlignment = Alignment.Center) {
                Image(plate.first, spoken, Modifier.fillMaxSize())
                Image(glyph, null, Modifier.size(size * 0.42f), colorFilter = ColorFilter.tint(plate.second))
            }
        glyph != null ->
            Box(Modifier.size(size).clip(AdaptiveShape).background(if (mono) Palette.surface else Palette.tonal), contentAlignment = Alignment.Center) {
                Image(glyph, spoken, Modifier.size(size / 2), colorFilter = ColorFilter.tint(if (mono) Palette.accent else Palette.foreground))
            }
        mono && mask != null ->
            Box(Modifier.size(size).clip(AdaptiveShape).background(Palette.surface), contentAlignment = Alignment.Center) {
                Image(mask, spoken, Modifier.size(size * 0.7f), colorFilter = ColorFilter.tint(Palette.accent))
            }
        !mono && icon != null -> Image(icon, spoken, Modifier.size(size))
        else ->
            Box(Modifier.size(size).clip(AdaptiveShape).background(Palette.tonal), contentAlignment = Alignment.Center) {
                BasicText(initials(label), style = Mono.copy(fontSize = (size.value * 0.33f).sp, fontWeight = FontWeight.SemiBold))
            }
    }
}

/**
 * An app's long-press menu, as Searcho's: small, by the app ([anchor], on the screen) rather than a sheet. One row of
 * glyphs with short names (home, folder, rename, hide, info, uninstall), and under it a line each for the app's own
 * shortcuts and the rest ([AppAction.pill]).
 */
@Composable
private fun AppMenu(
    hit: AppHit,
    handlers: AppHandlers,
    anchor: Rect,
    onDismiss: () -> Unit,
) {
    // Asked of Android once per opening, not on every recomposition.
    val shortcuts = remember(hit) { hit.shortcuts(handlers) }
    val actions = shortcuts.map { (label, run) -> AppAction(Icons.Open, label, pill = true, run = run) } + hit.actions(handlers)
    if (actions.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    ActionMenu(anchor, actions, onDismiss)
}

/**
 * A long-press menu over a dimmed screen, above [anchor] (or under it, near the top): [actions] as one rounded row of
 * glyphs and short names, at most [MENU_ROW] of them, then the rest as pills. It gives a little as it comes.
 */
@Composable
private fun ActionMenu(
    anchor: Rect,
    actions: List<AppAction>,
    onDismiss: () -> Unit,
) {
    val row = actions.filter { !it.pill }.take(MENU_ROW)
    val pills = actions - row.toSet()
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { shown.animateTo(1f, Motion.fastSpatial()) }
    // Dismissed (a tap beside it, Back), it sinks back toward the app as it fades; an action closes it at once.
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    val dismiss = {
        if (!leaving) {
            leaving = true
            scope.launch {
                shown.animateTo(0f, Motion.exit())
                onDismiss()
            }
        }
    }
    Popup(popupPositionProvider = WindowTop, onDismissRequest = dismiss, properties = PopupProperties(focusable = true)) {
        var origin by remember { mutableStateOf(Offset.Zero) }
        val margin = with(LocalDensity.current) { 12.dp.toPx() }
        Box(
            Modifier
                .fillMaxSize()
                .onGloballyPositioned { origin = it.positionOnScreen() }
                .graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = 0.4f))
                // Keys move between the menu's actions, not to the dim.
                .focusProperties { canFocus = false }
                .clickable(interactionSource = null, indication = null, onClick = dismiss),
        ) {
            Column(
                Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            val a = anchor.translate(-origin)
                            val x = (a.center.x - p.width / 2f).coerceIn(margin, (constraints.maxWidth - p.width - margin).coerceAtLeast(margin))
                            val above = a.top - p.height - margin
                            p.place(x.roundToInt(), (if (above >= margin) above else a.bottom + margin).roundToInt())
                        }
                    }.graphicsLayer {
                        val t = shown.value
                        scaleX = 0.9f + 0.1f * t
                        scaleY = 0.9f + 0.1f * t
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }.focusProperties { canFocus = false }
                    .clickable(interactionSource = null, indication = null) {}
                    .holdsKeys(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (row.isNotEmpty()) {
                    Row(Modifier.clip(LauncherStyle.shape(28.dp)).background(Palette.popover).padding(horizontal = 6.dp, vertical = 8.dp)) {
                        for (action in row) {
                            Column(
                                Modifier.width(60.dp).clip(LauncherStyle.shape(16.dp)).clickable {
                                    onDismiss()
                                    action.run()
                                }.padding(vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                val ink = if (action.red) Palette.red else Palette.foreground
                                Image(action.icon, action.label, Modifier.size(22.dp), colorFilter = ColorFilter.tint(ink))
                                Spacer(Modifier.height(4.dp))
                                BasicText(action.short, style = Mono.copy(fontSize = 10.sp, color = if (action.red) Palette.red else Palette.muted, textAlign = TextAlign.Center), maxLines = 1)
                            }
                        }
                    }
                }
                for (action in pills) {
                    Row(
                        Modifier.clip(CircleShape).background(Palette.popover).clickable {
                            onDismiss()
                            action.run()
                        }.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(action.icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(if (action.red) Palette.red else Palette.muted))
                        Spacer(Modifier.width(10.dp))
                        BasicText(action.label, style = Mono.copy(color = if (action.red) Palette.red else Palette.foreground), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** How many glyphs a long-press menu's row holds; past them, pills. */
private const val MENU_ROW = 6

/** Where this is on the screen, for a popup to stand by it. */
private fun androidx.compose.ui.layout.LayoutCoordinates.screenBounds() = Rect(positionOnScreen(), Size(size.width.toFloat(), size.height.toFloat()))

/** A folder in the icon grid, as an app is there: a folder in an app icon's shape over its name. A tap opens it, a long press its menu. */
@Composable
private fun FolderCell(
    folder: FolderSlot,
    onOpen: (String, Rect) -> Unit,
    onMenu: (String, Rect) -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Column(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { bounds = it.screenBounds() }
            .pressScale(press)
            .clip(LauncherStyle.shape(16.dp))
            .combinedClickable(
                interactionSource = press,
                indication = LocalIndication.current,
                onClick = { onOpen(folder.name, bounds) },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMenu(folder.name, bounds)
                },
            ).padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.popOnGrowth(folder.hits.size)) { AppIcon(folder.name, null, null, folderGlyph(folder.icon), 48.dp) }
        Spacer(Modifier.height(4.dp))
        BasicText(folder.name, style = Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A folder in the list by name, as an app is there: its icon, its name and how many apps it holds. */
@Composable
private fun FolderRow(
    folder: FolderSlot,
    onOpen: (String, Rect) -> Unit,
    onMenu: (String, Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val press = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .onGloballyPositioned { bounds = it.screenBounds() }
            .pressScale(press, to = 0.98f)
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = press,
                indication = LocalIndication.current,
                onClick = { onOpen(folder.name, bounds) },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onMenu(folder.name, bounds)
                },
            ).padding(start = LetterGutter, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.popOnGrowth(folder.hits.size)) { AppIcon(folder.name, null, null, folderGlyph(folder.icon), RowIconSize) }
        Spacer(Modifier.width(14.dp))
        BasicText(folder.name, Modifier.weight(1f, fill = false), style = Mono.copy(fontSize = 19.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicText("  ${folder.hits.size}", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}

/**
 * An open folder in the list's place on its card, as Searcho opens them: a round back button, its icon (a tap changes
 * it) and name where the list's title is (a tap renames it) and a button to add apps, over its apps as the list shows
 * them (icons, or icon and name), each with its menu, where it can leave.
 */
@Composable
private fun FolderView(
    runtime: Runtime,
    folder: FolderSlot,
    handlers: AppHandlers,
    icons: Boolean,
    columns: Int,
    /** The list title's height, so the name sits where "Apps" was. */
    reach: Dp,
    /** The list's own: pulled down from its top, a folder closes the app list as the list does. */
    pullToClose: NestedScrollConnection,
    onBack: () -> Unit,
    onRename: () -> Unit,
    onAdd: () -> Unit,
    onIcon: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().nestedScroll(pullToClose), contentPadding = PaddingValues(bottom = 8.dp)) {
        item(key = "head") {
            Row(Modifier.fillMaxWidth().height(reach.coerceAtLeast(48.dp)).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.Bottom) {
                IconButton(Icons.Back, "Back", onClick = onBack)
                Box(Modifier.padding(bottom = 6.dp).clip(CircleShape).clickable(onClickLabel = "Change icon", onClick = onIcon).padding(4.dp)) {
                    AppIcon(folder.name, null, null, folderGlyph(folder.icon), 32.dp)
                }
                BasicText(
                    folder.name,
                    Modifier.weight(1f).padding(bottom = 6.dp).clip(CircleShape).clickable(onClickLabel = "Rename", onClick = onRename).padding(horizontal = 6.dp, vertical = 4.dp),
                    style = Mono.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(Icons.Plus, "Add apps", onClick = onAdd)
            }
        }
        item(key = "count") { Section(if (folder.hits.size == 1) "1 app" else "${folder.hits.size} apps") }
        if (icons) {
            folder.hits.chunked(columns).forEachIndexed { r, row ->
                item(key = "r:$r") {
                    Row(Modifier.fillMaxWidth()) {
                        for (hit in row) Box(Modifier.weight(1f)) { HitCell(runtime, hit, handlers) }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        } else {
            items(folder.hits, key = { it.key }) { hit -> TextAppRow(runtime, hit, handlers, modifier = Modifier.animateItem(placementSpec = Motion.spatial())) }
        }
    }
}

/** Every app with a check by those in folder [name], as One UI's Add apps: a tap puts one in, or takes it out. */
@Composable
private fun AddAppsSheet(
    runtime: Runtime,
    name: String,
    pool: List<AppHit>,
    onDismiss: () -> Unit,
) {
    val folders = runtime.folders
    val inFolder = folders.folders.firstOrNull { it.name == name }?.apps.orEmpty().toSet()
    val feel = rememberHaptics()
    val sorted = remember(pool) { pool.sortedBy { it.label.lowercase() } }
    // Lazily: built whole, hundreds of rows with their icons stalled the sheet as it rose.
    TileSheet("Add apps", name, onDismiss, scroll = false) {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(sorted, key = { it.key }) { hit ->
                val checked = hit.key in inFolder
                val (icon, mask, glyph) = hit.icons(runtime)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(LauncherStyle.shape(16.dp))
                        .clickable {
                            feel.toggle(!checked)
                            if (checked) folders.remove(listOf(hit.key)) else folders.add(listOf(hit.key), name)
                        }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppIcon(hit.label, icon, mask, glyph, RowIconSize, emoji = hit.emoji)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        BasicText(hit.label, style = Mono.copy(fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // In another folder, it moves; else what kind it is, past Android's apps.
                        val note = folders.folderOf(hit.key)?.name?.takeIf { it != name }?.let { "In $it" } ?: hit.kind
                        note?.let { BasicText(it, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)) }
                    }
                    Box(
                        Modifier.size(24.dp).clip(CircleShape).background(if (checked) Palette.accent else Color.Transparent).border(2.dp, if (checked) Palette.accent else Palette.muted, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { if (checked) Image(Icons.Check, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(Palette.background)) }
                }
            }
        }
    }
}

/** A folder's icon, picked among [FOLDER_ICONS], drawn as the launcher's own apps are (on the icon pack's plate, with one). */
@Composable
private fun FolderIconSheet(
    runtime: Runtime,
    name: String,
    onDismiss: () -> Unit,
) {
    val folders = runtime.folders
    val current = folders.folders.firstOrNull { it.name == name }?.shownIcon
    TileSheet("Folder icon", name, onDismiss) {
        for (row in FOLDER_ICONS.chunked(ICON_COLUMNS)) {
            Row(Modifier.fillMaxWidth()) {
                for (id in row) {
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(LauncherStyle.shape(16.dp))
                            .background(if (id == current) Palette.tonal else Color.Transparent)
                            .clickable(onClickLabel = id) {
                                folders.setIcon(name, id)
                                onDismiss()
                            }.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) { AppIcon(id, null, null, folderGlyph(id), 40.dp) }
                }
                repeat(ICON_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private const val ICON_COLUMNS = 6

/** The glyph for a folder icon's id ([FOLDER_ICONS]); a folder for one this version doesn't know. */
private fun folderGlyph(id: String): ImageVector =
    when (id) {
        "apps" -> Icons.Apps
        "games" -> Icons.Games
        "money" -> Icons.Money
        "music" -> Icons.Music
        "video" -> Icons.Play
        "social" -> Icons.People
        "messages" -> Icons.Message
        "internet" -> Icons.Globe
        "shopping" -> Icons.Cart
        "food" -> Icons.Food
        "travel" -> Icons.Flight
        "health" -> Icons.Heart
        "photos" -> Icons.Image
        "work" -> Icons.Work
        "docs" -> Icons.TextFile
        "calendar" -> Icons.Calendar
        "tools" -> Icons.Toolbox
        "settings" -> Icons.Gear
        "ai" -> Icons.Agent
        "code" -> Icons.Terminal
        "security" -> Icons.Shield
        "star" -> Icons.Star
        "home" -> Icons.Home
        "phone" -> Icons.Phone
        "book" -> Icons.Book
        else -> Icons.Folder
    }

/** Which folder [hit] goes in, from an app's menu: one of the folders, or a new one (named as what it is, to start). */
@Composable
internal fun FolderPicker(
    runtime: Runtime,
    hit: AppHit,
    onDismiss: () -> Unit,
) {
    val folders = runtime.folders
    val feel = rememberHaptics()
    var naming by remember { mutableStateOf(false) }
    if (naming) {
        val suggested =
            when (hit) {
                is AppHit.Android -> runtime.androidApps.autoFolderOf(hit.app)
                is AppHit.Linux -> if (hit.app.isWebApp) "Web apps" else "Linux"
                is AppHit.Builtin -> if (hit.itemKind == ItemKind.MiniApp) "Mini apps" else null
                is AppHit.Widget -> null
            }
        TextDialog("New folder", suggested.orEmpty(), "create", onDismiss = onDismiss) { name ->
            folders.add(listOf(hit.key), name)
            feel.confirm()
            onDismiss()
        }
        return
    }
    val current = folders.folderOf(hit.key)?.name
    TileSheet(if (current == null) "Add to folder" else "Move to another folder", hit.label, onDismiss) {
        for (folder in folders.folders.filter { it.name != current }) {
            SheetRow(Icons.Folder, folder.name) {
                folders.add(listOf(hit.key), folder.name)
                feel.confirm()
                onDismiss()
            }
        }
        SheetRow(Icons.NewFolder, "New folder") { naming = true }
    }
}

/**
 * What's typed matches no app: what it can be instead, on the card where results would be, by the bar. Search the web,
 * ask the assistant, look on the Play Store, or have the assistant make it as a mini app.
 */
@Composable
private fun NoMatch(
    runtime: Runtime,
    state: LauncherState,
    query: String,
    done: () -> Unit,
) {
    val context = LocalContext.current
    val q = query.trim().replace('\n', ' ')
    val assistant = runtime.agents.default != null
    fun bold(
        before: String,
        after: String = "",
    ) = buildAnnotatedString {
        append(before)
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(q) }
        append(after)
    }
    val rows =
        listOfNotNull<@Composable () -> Unit>(
            {
                ResultRow(bold("Search the web for "), null, icon = { RowIcon(Icons.Search, Palette.tonal) }, onClick = {
                    webSearch(context, q)
                    done()
                })
            },
            if (assistant) {
                {
                    ResultRow(bold("Ask $ASSISTANT: "), null, icon = { RowIcon(Icons.Agent, Palette.tonal) }, onClick = {
                        runtime.chatSession().send(q)
                        runtime.openChat()
                    })
                }
            } else {
                null
            },
            {
                ResultRow(bold("Find ", " on the Play Store"), null, icon = { RowIcon(Icons.Store, Palette.tonal) }, onClick = {
                    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(q))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(market) }.onFailure { openWeb(context, "https://play.google.com/store/search?q=" + Uri.encode(q)) }
                    done()
                })
            },
            if (assistant) {
                {
                    ResultRow(bold("Make a mini app for "), "$ASSISTANT makes it, a widget for home too", icon = { RowIcon(Icons.Toolbox, Palette.tonal) }, onClick = {
                        make(runtime, state, Making.Widget, q)
                        done()
                    })
                }
            } else {
                null
            },
        )
    Column(Modifier.fillMaxSize().padding(horizontal = 4.dp), verticalArrangement = Arrangement.Bottom) {
        Section("No app called “$q”")
        ResultCard(*rows.toTypedArray())
    }
}
