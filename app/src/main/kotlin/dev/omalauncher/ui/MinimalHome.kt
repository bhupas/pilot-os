package dev.omalauncher.ui

import android.content.Context
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.Image
import kotlin.math.sin
import kotlin.math.cos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.Canvas
import android.content.Intent
import android.provider.AlarmClock
import android.text.format.DateFormat
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.runtime.Media
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Home as minimal launchers have it, no widgets: Linux's terminal (or the clock in its place, see [HomeHero]) and the
 * apps opened most as a short list of names, large; everything else is a few letters away in the bar. Gestures as on
 * the bar home.
 */
@Composable
internal fun MinimalHome(
    runtime: Runtime,
    state: LauncherState,
    onLaunch: (AppHit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Keyed on the apps themselves, not how many: a renamed app keeps the count and must show its new name.
    val apps = remember(runtime.androidApps.apps.toList(), runtime.linuxApps, runtime.usage.recent, runtime.homeApps.keys) { minimalApps(runtime, context) }
    var editing by remember { mutableStateOf<AppHit?>(null) }
    // The terminal lines up with the glance card and the bar; the names sit further in.
    // Keys enter home here, at its first app or the clock (LauncherState.focusHome).
    Column(modifier.fillMaxSize().homeGestures(state).padding(horizontal = 12.dp).focusRequester(state.homeEntry).focusGroup()) {
        val low = LauncherStyle.heroLow
        if (!low) HomeHero(runtime, state, 76.sp, 200.dp, Modifier.padding(top = 16.dp))
        Spacer(Modifier.weight(1f))
        // Laid out from the bottom, so the names there slide up as one joins at the end, and to their new places as one
        // moves or goes, rather than jumping; a new one fades in.
        LazyColumn(Modifier.fillMaxWidth(), reverseLayout = true, userScrollEnabled = false) {
            items(apps.asReversed(), key = { it.key }) { app ->
                // A long press moves it, takes it off, or shows its info, as a home's app icon would.
                BasicText(
                    app.label,
                    Modifier
                        .animateItem(placementSpec = Motion.spatial())
                        .fillMaxWidth()
                        .clip(LauncherStyle.shape(16.dp))
                        .combinedClickable(onLongClick = { editing = app }) { onLaunch(app) }
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    style = Mono.copy(color = Palette.wallpaperText, fontSize = 28.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (apps.isEmpty()) {
            BasicText(
                "Long-press an app in the app list to add it here",
                Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                style = Mono.copy(color = Palette.wallpaperText.copy(alpha = 0.7f), fontSize = TextSize.Item),
            )
        }
        if (low) HomeHero(runtime, state, 76.sp, 200.dp, Modifier.padding(top = 12.dp))
        Spacer(Modifier.height(12.dp))
    }
    editing?.let { app ->
        val keys = apps.map { it.key }
        val at = keys.indexOf(app.key)
        fun save(list: List<String>) {
            editing = null
            runtime.homeApps.set(list)
        }
        TileSheet(app.label, "On home", onDismiss = { editing = null }) {
            if (at > 0) SheetRow(Icons.Chevron, "Move up") { save(keys.toMutableList().apply { add(at - 1, removeAt(at)) }) }
            if (at in 0 until keys.lastIndex) SheetRow(Icons.ChevronDown, "Move down") { save(keys.toMutableList().apply { add(at + 1, removeAt(at)) }) }
            SheetRow(Icons.Close, "Remove from home") { save(keys - app.key) }
            (app as? AppHit.Android)?.let { a ->
                SheetRow(Icons.Info, "App info") {
                    editing = null
                    runtime.androidApps.openInfo(a.app)
                }
            }
        }
    }
}

/**
 * The minimal home's apps: those the user put there, in their order (any kind: Android's, Linux's, mini apps), or until
 * they've changed it, the phone's apps opened most.
 */
internal fun minimalApps(
    runtime: Runtime,
    context: Context,
): List<AppHit> =
    runtime.homeApps.keys?.let { keys ->
        val all = allApps(runtime)
        keys.mapNotNull { key -> all.firstOrNull { it.key == key } }.take(MINIMAL_APPS)
    } ?: favourites(runtime, context)

/** As many apps as the minimal home lists at most: a few, large, with room for the terminal or the clock. */
internal const val MINIMAL_APPS = 6

/**
 * What the minimal and search homes show besides their apps and bar: Linux's terminal, or in its place the clock or a
 * widget of its size. A long press on it offers to move it, high on the screen or low above the glance card, and to
 * replace it; it can't be removed, so these homes always have one.
 */
@Composable
internal fun HomeHero(
    runtime: Runtime,
    state: LauncherState,
    clockSize: TextUnit,
    height: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val themes = runtime.themes
    var choosing by remember { mutableStateOf(false) }
    val actions: @Composable (done: () -> Unit) -> Unit = { done ->
        EditAction(if (LauncherStyle.heroLow) "move up" else "move down") {
            done()
            themes.setHeroLow(!LauncherStyle.heroLow)
        }
        EditAction("replace") {
            done()
            choosing = true
        }
    }
    val hero = LauncherStyle.hero
    // A widget that went away leaves the terminal in its place.
    val spec = runtime.widgets.specs.firstOrNull { it.file.name == hero && it.program != null }
    when {
        hero == HERO_CLOCK ->
            SelectableClock(onStyle = themes::setClockStyle, modifier, actions) { hold ->
                // Android's status bar shows them already: only with it hidden do they show here.
                if (!LauncherStyle.statusBar) {
                    StatusPills()
                    Spacer(Modifier.height(10.dp))
                }
                HomeClock(clockSize, onLongClick = hold)
                // What's playing is the glance card's: here only while the card doesn't show it.
                if (GlancePage.Music !in LauncherStyle.glancePages) NowPlaying()
            }
        spec != null ->
            HeroWidget(runtime, state, spec, modifier.height(height)) { done ->
                EditAction("edit") {
                    done()
                    editWidget(runtime, state, spec)
                }
                actions(done)
            }
        else -> HomeTerminal(runtime, onSetUp = { state.linuxOpen = true }, modifier.height(height), actions)
    }
    if (choosing) {
        // Widgets that fit the terminal's place: six cells wide, three tall.
        val fits = runtime.widgets.specs.filter { it.program != null && it.file.name != TERMINAL_WIDGET && it.minSize.first <= 6 && it.minSize.second <= 3 }
        TileSheet("Show here", "The terminal, the clock or a widget that fits", onDismiss = { choosing = false }) {
            fun pick(name: String) {
                themes.setHero(name)
                choosing = false
            }
            SheetOption("Terminal", hero == HERO_TERMINAL || (hero != HERO_CLOCK && spec == null)) { pick(HERO_TERMINAL) }
            SheetOption("Clock", hero == HERO_CLOCK) { pick(HERO_CLOCK) }
            for (s in fits) SheetOption(sentenceCase(s.name), s.file.name == hero) { pick(s.file.name) }
        }
    }
}

/** The pages home's terminal widget: the minimal and search homes have their own terminal ([HomeTerminal]) instead. */
private const val TERMINAL_WIDGET = "45-terminal.owl"

/** A widget in the minimal or search home's place for the terminal, drawn as on the pages; a long press edits it. */
@Composable
private fun HeroWidget(
    runtime: Runtime,
    state: LauncherState,
    spec: dev.omalauncher.widgets.WidgetSpec,
    modifier: Modifier,
    actions: @Composable (done: () -> Unit) -> Unit,
) {
    val engine = runtime.widgets
    val linux by runtime.bootstrap.state.collectAsState()
    val haptics = LocalHapticFeedback.current
    var selected by remember { mutableStateOf(false) }
    BackHandler(enabled = selected) { selected = false }
    Box(modifier.fillMaxWidth()) {
        WidgetTile(
            spec = spec,
            instance = engine.instance(spec),
            cells = 6 to 3,
            focused = selected,
            modifier = Modifier.fillMaxSize(),
            onTap = { engine.tap(spec) },
            needs = engine.missing[spec.file.name].orEmpty(),
            install = engine.installs[spec.file.name],
            onInstall = { engine.installDependencies(spec) },
            waitsForLinux = if (engine.waitsForLinux(spec)) linux else null,
            linuxStopped = runtime.linuxStopped,
            onInstallLinux = { if (runtime.linuxStopped) runtime.startLinux() else state.linuxOpen = true },
            onFix = { log -> editWidget(runtime, state, spec, dev.omalauncher.widgets.dependencyProblem(spec, log)) },
            onLongPress = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                selected = true
            },
        )
        if (selected) {
            Popup(popupPositionProvider = EditBarPosition, onDismissRequest = { selected = false }, properties = PopupProperties(focusable = true)) {
                EditBar { actions { selected = false } }
            }
        }
    }
}

/** How many apps the minimal home lists. */
private const val FAVOURITES = 4

/**
 * The phone's apps opened most, lately; until there are enough, its apps for calls, messages, the camera, photos, the
 * web and maps fill the list, so a new phone's home isn't empty.
 */
private fun favourites(
    runtime: Runtime,
    context: Context,
): List<AppHit> {
    val now = System.currentTimeMillis()
    // The phone's apps only: Linux's and the launcher's own are a search away.
    val all = allApps(runtime).filterIsInstance<AppHit.Android>()
    val used = all.map { it to runtime.usage.score(it.key, now) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
    val pm = context.packageManager
    val defaults =
        listOf(
            Intent(Intent.ACTION_DIAL),
            Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:")),
            Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY),
            Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://")),
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS),
        ).mapNotNull { intent -> pm.resolveActivity(intent, 0)?.activityInfo?.packageName }
            .mapNotNull { pkg -> all.firstOrNull { it.app.component.packageName == pkg } }
    return (used + defaults).distinctBy { it.key }.take(FAVOURITES)
}

/**
 * Home's clock, edited as the widgets on the grid are: a long press selects it, ringed in the accent, with
 * their action bar below it (Clock style, then [actions], which get a way to let go); a tap anywhere else, or
 * back, lets go. [content] gets the long press, for its own tappable parts.
 */
@Composable
internal fun SelectableClock(
    onStyle: (ClockStyle) -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable (done: () -> Unit) -> Unit,
    content: @Composable ColumnScope.(hold: () -> Unit) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var selected by remember { mutableStateOf(false) }
    val hold = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        selected = true
    }
    BackHandler(enabled = selected) { selected = false }
    val shape = LauncherStyle.shape(18.dp)
    Column(
        modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.border(2.dp, Palette.accent, shape) else Modifier)
            // Keys go to its own tappable parts, which long-press it too, rather than to it as a whole.
            .focusProperties { canFocus = false }
            .combinedClickable(interactionSource = null, indication = null, onClick = { selected = false }, onLongClick = hold)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        content(hold)
        if (selected) {
            Popup(popupPositionProvider = EditBarPosition, onDismissRequest = { selected = false }, properties = PopupProperties(focusable = true)) {
                var styles by remember { mutableStateOf(false) }
                EditBar {
                    EditAction("Clock style") { styles = true }
                    actions { selected = false }
                }
                if (styles) {
                    TileSheet("Clock style", "how home's clock draws the time", onDismiss = { styles = false }) {
                        for (style in ClockStyle.entries) {
                            SheetOption(style.label, style == LauncherStyle.clockStyle) {
                                onStyle(style)
                                styles = false
                                selected = false
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The time now, ticking on the minute so a clock never shows a minute late. */
@Composable
internal fun rememberNow(): LocalDateTime {
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    return now
}

/**
 * A large clock over the date, as GNOME's lock screen shows them: the clock opens the alarms,
 * the date the calendar.
 */
@Composable
internal fun HomeClock(
    size: TextUnit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val now = rememberNow()
    val locale = Locale.getDefault()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        val time = Modifier.clip(LauncherStyle.shape(24.dp)).combinedClickable(onLongClick = onLongClick) { openClock(context) }
        val hours = now.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH" else "h"))
        val minutes = now.format(DateTimeFormatter.ofPattern("mm"))
        val digits = Mono.copy(color = Palette.wallpaperText, fontSize = size, letterSpacing = (-2).sp)
        // Figures of one width, so the pills don't change size as the minutes pass.
        val round = digits.copy(fontFamily = RoundDigits, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.sp, fontFeatureSettings = "tnum")
        when (LauncherStyle.clockStyle) {
            ClockStyle.Light -> BasicText("$hours:$minutes", time.padding(horizontal = 12.dp), style = digits.copy(fontWeight = FontWeight.Light), maxLines = 1)
            ClockStyle.Bold -> BasicText("$hours:$minutes", time.padding(horizontal = 12.dp), style = digits.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-4).sp), maxLines = 1)
            ClockStyle.Stacked ->
                Column(time.padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val stacked = digits.copy(fontSize = size * 1.25f, fontWeight = FontWeight.Bold, lineHeight = size * 1.15f)
                    BasicText(hours.padStart(2, '0'), style = stacked)
                    BasicText(minutes, style = stacked.copy(color = Palette.wallpaperText.copy(alpha = 0.6f)))
                }
            ClockStyle.Analog -> AnalogClock(now, time.padding(8.dp).size(with(LocalDensity.current) { size.toDp() * 2.2f }))
            ClockStyle.Pills ->
                Row(time, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val pill = round.copy(fontSize = size * 0.85f)
                    BasicText(hours, Modifier.clip(CircleShape).background(Palette.primary).padding(horizontal = 22.dp), style = pill.copy(color = Palette.background), maxLines = 1)
                    BasicText(minutes, Modifier.clip(CircleShape).background(Palette.tonal).padding(horizontal = 22.dp), style = pill.copy(color = Palette.foreground), maxLines = 1)
                }
            ClockStyle.Rounded ->
                Column(time.padding(horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val stacked = round.copy(fontSize = size * 1.1f, lineHeight = size * 1.2f)
                    BasicText(hours.padStart(2, '0'), Modifier.clip(LauncherStyle.shape(40.dp)).background(Palette.primary).padding(horizontal = 16.dp), style = stacked.copy(color = Palette.background))
                    BasicText(minutes, style = stacked)
                }
        }
        val date = now.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale))
        val openDate = Modifier.clip(CircleShape).combinedClickable(onLongClick = onLongClick) { openCalendar(context) }
        if (LauncherStyle.clockStyle == ClockStyle.Pills) {
            // A chip, as the pills above it: readable on any wallpaper.
            BasicText(
                date,
                Modifier.padding(top = 10.dp).then(openDate).background(Palette.surface.copy(alpha = cardAlpha)).padding(horizontal = 16.dp, vertical = 6.dp),
                style = Mono.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        } else {
            BasicText(
                date,
                openDate.padding(horizontal = 12.dp, vertical = 4.dp),
                style = Mono.copy(color = Palette.wallpaperText.copy(alpha = 0.75f), fontSize = 18.sp, fontWeight = FontWeight.Medium),
            )
        }
    }
}

/** Google Sans Flex at its roundest and heavy: the numerals of the pills and rounded clocks. */
@OptIn(ExperimentalTextApi::class)
private val RoundDigits =
    FontFamily(Font(R.font.google_sans_flex, FontWeight.ExtraBold, variationSettings = FontVariation.Settings(FontVariation.weight(800), FontVariation.Setting("ROND", 100f))))

/** An analog face: a ring of hour marks, the hands, and the accent at their middle. */
@Composable
private fun AnalogClock(
    now: LocalDateTime,
    modifier: Modifier,
) {
    val ink = Palette.wallpaperText
    val accent = Palette.accent
    Canvas(modifier) {
        val r = size.minDimension / 2
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0)
            val dir = Offset(sin(a).toFloat(), -cos(a).toFloat())
            drawLine(ink.copy(alpha = if (i % 3 == 0) 0.9f else 0.4f), center + dir * (r * 0.84f), center + dir * (r * 0.96f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
        }
        fun hand(
            turns: Double,
            length: Float,
            width: Float,
        ) {
            val a = turns * 2 * Math.PI
            drawLine(ink, center, center + Offset(sin(a).toFloat(), -cos(a).toFloat()) * (r * length), strokeWidth = width, cap = StrokeCap.Round)
        }
        hand((now.hour % 12 + now.minute / 60.0) / 12, 0.5f, 6.dp.toPx())
        hand(now.minute / 60.0, 0.75f, 4.dp.toPx())
        drawCircle(accent, 5.dp.toPx())
    }
}

/**
 * Wi-Fi and the battery in two small pills over the clock, as MINIMAA shows them, for when Android's status bar is
 * hidden. Status, not buttons: a soft fill without the outline buttons have.
 */
@Composable
private fun StatusPills() {
    // The glance card's own: the battery from its broadcast, and how the phone is online.
    val battery by rememberBattery()
    val wifi = rememberConnection().value == ON_WIFI
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (wifi) Pill { Image(Icons.Wifi, "wifi", Modifier.size(12.dp), colorFilter = ColorFilter.tint(Palette.wallpaperText)) }
        // 0 until the battery is known.
        if (battery.level > 0) {
            Pill {
                if (battery.charging) Image(Icons.Bolt, "charging", Modifier.size(12.dp), colorFilter = ColorFilter.tint(Palette.wallpaperText))
                BasicText("${battery.level}%", style = Mono.copy(color = Palette.wallpaperText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}

@Composable
private fun Pill(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        content = content,
    )
}

/**
 * The track playing in any app, with play/pause and next, once the launcher has notification
 * access (asked for by widgets that show media); nothing otherwise, so home never nags.
 */
@Composable
private fun NowPlaying() {
    val context = LocalContext.current
    val media = remember(context) { Media(context.applicationContext) }
    // Only while home is in front; no position shown, so no ticks for it.
    val value by remember(media) { media.updates(tick = false) }.collectAsStateWithLifecycle(Null)
    val fields = (value as? Obj)?.fields ?: return
    val title = fields["title"]?.takeIf { it != Null }?.text() ?: return
    val artist = fields["artist"]?.takeIf { it != Null }?.text()
    val playing = fields["playing"]?.truthy == true
    Row(
        Modifier
            .padding(top = 12.dp)
            .widthIn(max = 380.dp)
            .fillMaxWidth()
            .clip(CircleShape)
            .background(Palette.surface.copy(alpha = cardAlpha))
            .clickable { media.control("open") }
            .padding(start = 20.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(title, style = Mono.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (artist != null) BasicText(artist, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(if (playing) Icons.Pause else Icons.Play, if (playing) "pause" else "play") { media.control("toggle") }
        IconButton(Icons.Next, "next") { media.control("next") }
    }
}

private fun openCalendar(context: Context) = open(context, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR))

/** The phone's clock app as it opens from its icon (the app that shows alarms); its alarms if it has no icon. */
internal fun openClock(context: Context) {
    val alarms = Intent(AlarmClock.ACTION_SHOW_ALARMS)
    val app = context.packageManager.resolveActivity(alarms, 0)?.activityInfo?.packageName?.let(context.packageManager::getLaunchIntentForPackage)
    open(context, app ?: alarms)
}

/** The phone's alarms. */
internal fun openAlarms(context: Context) = open(context, Intent(AlarmClock.ACTION_SHOW_ALARMS))

/** The Cal tool, where the month and its events are; the phone's calendar app if Cal was removed. */
internal fun openCalendar(
    runtime: Runtime,
    context: Context,
) = runtime.widgets.tools.firstOrNull { it.file.name == "cal.owl" }?.let(runtime.widgets::openTool) ?: openCalendar(context)

private fun open(
    context: Context,
    intent: Intent,
) {
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Log.w("home", "nothing opens $intent", it) }
}
