package dev.omalauncher.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import dev.omalauncher.widgets.lang.Num
import androidx.compose.animation.scaleIn
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.provider.CalendarContract
import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.runtime.Media
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * At a Glance, on the bar: swipe through the date with the next event, what the agent is doing, the battery, what's
 * playing and quick toggles. Each page is a glance with one tap behind it; small dots say there's more to swipe to.
 * Whatever matters now comes to the front by itself, as Pixel's At a Glance does: the agent asking or working, then
 * music starting, then the battery running low.
 *
 * Adding a page (../docs/ARCHITECTURE.md): a [GlancePage] entry, its composable in the `when` below, and if it can
 * matter more than the others at times, a line in `front`.
 */
@Composable
internal fun SearchCard(
    runtime: Runtime,
    modifier: Modifier = Modifier,
    /** Its own glass card; false on the bar's card, which has the glass. */
    framed: Boolean = true,
) {
    // The pages settings › home turned on, in its order; the agent's only while there's one to talk to.
    val pages = LauncherStyle.glancePages.filter { it != GlancePage.Agent || chatApp(runtime).isNotEmpty() }
    val context = LocalContext.current
    val media = remember(context) { Media(context.applicationContext) }
    // Only while home is in front (not with the screen off), and each second for the position only on the Music page.
    // Read where it's shown, so the card itself recomposes when playing starts or stops, not with every tick.
    var onMusic by remember { mutableStateOf(false) }
    val music = remember(media, onMusic) { media.updates(tick = onMusic) }.collectAsStateWithLifecycle(Null)
    val playing by remember(music) { derivedStateOf { (music.value as? Obj)?.fields?.get("playing")?.truthy == true } }
    val battery by rememberBattery()
    val chat = runtime.chat
    val front =
        when {
            chat != null && (chat.ask != null || chat.thinking) -> GlancePage.Agent
            playing -> GlancePage.Music
            battery.level in 1..LOW_BATTERY && !battery.charging -> GlancePage.Battery
            else -> null
        }
    // Back in the bar (after the app list or the chat), it's on the page it was on; it turns by itself only when what
    // matters now changes (music starting), not each time it comes back.
    val pager = rememberPagerState(initialPage = (lastGlance?.takeIf(pages::contains) ?: front)?.let(pages::indexOf)?.coerceAtLeast(0) ?: 0) { pages.size }
    LaunchedEffect(front) {
        if (front == lastFront) return@LaunchedEffect
        lastFront = front
        front?.let(pages::indexOf)?.takeIf { it >= 0 && it != pager.currentPage }?.let { pager.animateScrollToPage(it, animationSpec = Motion.spatial()) }
    }
    // A light tick as a swipe turns the page, none when the card turns by itself.
    val haptics = rememberHaptics()
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.drop(1).collect { if (dragged) haptics.tick() } }
    // Swiped down, a page with two sides shows its other one, as Searcho's date does on a swipe up: the date what's coming up,
    // the weather the next hours, the battery its saver and health. Up is the app list's, from anywhere on the card.
    var flipped by remember { mutableStateOf(false) }
    val showing = pages.getOrNull(pager.currentPage)
    SideEffect {
        showing?.let { lastGlance = it }
        onMusic = showing == GlancePage.Music
    }
    LaunchedEffect(pager.currentPage) { flipped = false }
    val flip = with(LocalDensity.current) { FLIP_DISTANCE.toPx() }
    // Glass, as home's other cards.
    Box(
        modifier
            .fillMaxWidth()
            .then(if (framed) Modifier.frame(1.dp, Palette.border, radius = 28.dp) else Modifier)
            .then(
                if (showing in TwoSided) {
                    Modifier.pointerInput(Unit) {
                        // Down only: a swipe up is left to the bar, which brings the app list.
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, over -> if (over > 0f) change.consume() } ?: return@awaitEachGesture
                            var moved = 0f
                            verticalDrag(start.id) {
                                moved += it.positionChange().y
                                it.consume()
                            }
                            if (moved > flip) {
                                flipped = !flipped
                                haptics.tick()
                            }
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        if (framed) Glass()
        HorizontalPager(pager, Modifier.fillMaxWidth().height(GlanceHeight).padding(top = 10.dp, bottom = 14.dp)) { page ->
            Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                val back = flipped && page == pager.currentPage
                when (pages.getOrElse(page) { GlancePage.Toggles }) {
                    GlancePage.Date -> DatePage(runtime, upcoming = back)
                    GlancePage.Agent -> AgentPage(runtime, chat, battery)
                    GlancePage.Weather ->
                        WeatherPage(back) {
                            flipped = !flipped
                            haptics.tick()
                        }
                    GlancePage.Clock -> ClockPage(runtime)
                    GlancePage.Dino -> DinoGame()
                    GlancePage.Reaction -> ReactionGame()
                    GlancePage.Battery -> BatteryPage(battery, back)
                    GlancePage.Music -> MusicPage(media) { music.value }
                    GlancePage.Toggles -> QuickToggles(framed = false) {}
                }
            }
        }
        // Small and inside the card, so they don't read as a second row of home's page dots; none for one page.
        if (pages.size > 1) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(pages.size) { i ->
                // The page showing stretches its dot, sliding from one to the next as the card turns.
                val shown = i == pager.currentPage
                val width by animateDpAsState(if (shown) 12.dp else 4.dp, Motion.fastSpatial(), label = "dot")
                val alpha by animateFloatAsState(if (shown) 0.7f else 0.25f, Motion.fade(), label = "dot")
                Box(Modifier.size(width = width, height = 4.dp).clip(CircleShape).background(Palette.foreground.copy(alpha = alpha)))
            }
        }
    }
}

/** The page the glance card showed last, and what mattered most then: kept while the bar shows something else. */
private var lastGlance: GlancePage? = null
private var lastFront: GlancePage? = null

/** The pages with a second side, a swipe down away. */
private val TwoSided = setOf(GlancePage.Date, GlancePage.Weather, GlancePage.Battery)

/** A page's two sides, the other sliding in from above as it's swiped down, and back. */
@Composable
private fun Sides(
    back: Boolean,
    front: @Composable () -> Unit,
    other: @Composable () -> Unit,
) = AnimatedContent(
    back,
    transitionSpec = {
        val up = if (targetState) 1 else -1
        (slideInVertically(Motion.spatial()) { -it * up } + fadeIn(Motion.fade())) togetherWith (slideOutVertically(Motion.spatial()) { it * up } + fadeOut(Motion.fade()))
    },
    label = "sides",
) { if (it) other() else front() }

/** The glance card's pages, which settings › home turns on and orders. */
enum class GlancePage(
    /** Saved in preferences: never rename. */
    val id: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    Date("date", "date, next event and alarm", Icons.Calendar),
    Agent("agent", "what the agent is doing", Icons.Agent),
    Weather("weather", "weather", Icons.Globe),
    Clock("clock", "world clock", Icons.Timer),
    Battery("battery", "battery", Icons.Bolt),
    Music("music", "what's playing", Icons.Play),
    Toggles("toggles", "quick toggles", Icons.Wifi),
    Dino("dino", "dino game", Icons.Play),
    Reaction("reaction", "reaction game", Icons.Touch),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }

        /** Off until turned on in settings: the card starts with the date, the assistant, weather, music and toggles. */
        val OFF_BY_DEFAULT = setOf(Battery, Clock, Dino, Reaction)
    }
}

/** A page's layout: an icon in a circle, a title over a line, and something at the end. */
@Composable
private fun Glance(
    icon: ImageVector,
    title: String,
    line: String,
    onClick: (() -> Unit)? = null,
    /** In place of [icon]'s circle. */
    lead: (@Composable () -> Unit)? = null,
    /** Under [line]: a thin bar filled this far, 0 to 1 (the year so far, the battery). */
    progress: Float? = null,
    /** The bar's fill; the accent by default. */
    progressColor: Color = Palette.accent,
    /** A light runs along the bar's fill, for something going on (charging). */
    progressLive: Boolean = false,
    end: @Composable () -> Unit = {},
) {
    val haptics = rememberHaptics()
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().then(
            if (onClick != null) {
                // It gives a little under the finger, as home's tiles do.
                Modifier.pressScale(press, to = 0.97f).clickable(press, null) {
                    haptics.open()
                    onClick()
                }
            } else {
                Modifier
            },
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // In the theme's accent, as the rest of the card's marks, so it changes with the theme.
        Box(Modifier.size(42.dp).clip(CircleShape).background(Palette.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            if (lead != null) lead() else Image(icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.accent))
        }
        Spacer(Modifier.width(12.dp))
        // A change (the agent's next step, the next song) fades in rather than cuts.
        AnimatedContent(title to line, Modifier.weight(1f), transitionSpec = { fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade()) }, label = "glance") { (t, l) ->
            Column {
                BasicText(t, style = Mono.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(l, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress != null) {
                    // Filled smoothly to where it is, so a change slides rather than jumps.
                    val filled by animateFloatAsState(progress.coerceIn(0f, 1f), Motion.spatial(), label = "progress")
                    // Read only while drawing, so each frame redraws the bar rather than recomposing the card.
                    val light =
                        if (progressLive) rememberInfiniteTransition(label = "live").animateFloat(-0.3f, 1.3f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "light") else null
                    Box(Modifier.padding(top = 6.dp, end = 12.dp).fillMaxWidth().height(3.dp).clip(CircleShape).background(Palette.border)) {
                        Box(
                            Modifier.fillMaxWidth(filled).height(3.dp).clip(CircleShape).background(progressColor).drawWithContent {
                                drawContent()
                                if (light != null) {
                                    val x = light.value * size.width
                                    drawRect(
                                        androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.7f), Color.Transparent), startX = x - size.width * 0.25f, endX = x + size.width * 0.25f),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
        end()
    }
}

/**
 * The date as Searcho has it: the day in a circle, the weekday over the month and how far the year has come, and the
 * time and the next alarm at the end, each opening its app. Swiped down ([upcoming]), what's coming up in the week.
 */
@Composable
private fun DatePage(
    runtime: Runtime,
    upcoming: Boolean,
) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val now = rememberNow()
    val locale = Locale.getDefault()
    val days = now.toLocalDate().lengthOfYear()
    // The next event in the coming week, when the calendar may be read (settings › permissions).
    val event by produceState<Pair<String, Long>?>(null, now) { value = withContext(Dispatchers.IO) { nextEvent(context) } }
    val timeFormat = android.text.format.DateFormat.getTimeFormat(context)
    val end: @Composable () -> Unit = {
        Column(horizontalAlignment = Alignment.End) {
            BasicText(
                now.format(DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm")),
                Modifier.clip(CircleShape).clickable {
                    haptics.open()
                    openClock(context)
                }.padding(horizontal = 6.dp),
                style = Mono.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
            )
            // The next alarm when one is set, as the lock screen says it; otherwise the way to set one.
            val alarm = remember(now) { context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime }
            BasicText(
                alarm?.let { "Alarm " + timeFormat.format(java.util.Date(it)) } ?: "Alarms",
                Modifier.clip(CircleShape).clickable {
                    haptics.open()
                    openAlarms(context)
                }.padding(horizontal = 8.dp, vertical = 6.dp),
                style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold),
            )
        }
    }
    Sides(
        upcoming,
        other = {
            val e = event
            Glance(
                Icons.Calendar,
                e?.first ?: "Nothing coming up",
                e?.let { (_, start) -> whenLabel(start, now, timeFormat, locale) } ?: "Take a break",
                onClick = { openCalendar(runtime, context) },
                end = end,
            )
        },
        front = {
            Glance(
                Icons.Calendar,
                sentenceCase(now.format(DateTimeFormatter.ofPattern("EEEE", locale))),
                "${sentenceCase(now.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)))} · Day ${now.dayOfYear}/$days",
                onClick = { openCalendar(runtime, context) },
                lead = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        BasicText("${now.dayOfMonth}", style = Mono.copy(fontSize = 16.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, color = Palette.accent))
                        BasicText(now.format(DateTimeFormatter.ofPattern("MMM", locale)).uppercase(locale).take(3), style = Mono.copy(fontSize = 9.sp, lineHeight = 10.sp, color = Palette.muted, fontWeight = FontWeight.SemiBold))
                    }
                },
                progress = now.dayOfYear / days.toFloat(),
                end = end,
            )
        },
    )
}

/** When an event starts, said shortly: the time today, "Tomorrow 09:00", or the weekday and time. */
private fun whenLabel(
    start: Long,
    now: LocalDateTime,
    timeFormat: java.text.DateFormat,
    locale: Locale,
): String {
    val at = java.time.Instant.ofEpochMilli(start).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    val time = timeFormat.format(java.util.Date(start))
    return when (val days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), at)) {
        0L -> "Today $time"
        1L -> "Tomorrow $time"
        else -> if (days < 7) sentenceCase(at.format(DateTimeFormatter.ofPattern("EEEE", locale))) + " $time" else at.format(DateTimeFormatter.ofPattern("d MMM", locale)) + " $time"
    }
}

/** The glance card's height on the bar, which the bar's shortcuts take too, so the field stays put between them. */
internal val GlanceHeight = 88.dp

/** How far a vertical swipe on the card goes to flip the date page. */
private val FLIP_DISTANCE = 24.dp

/** Below this the battery page comes to the front. */
private const val LOW_BATTERY = 15

/** How far ahead the date page's upcoming side looks. */
private const val EVENT_AHEAD = 7 * 24 * 3_600_000L

/** The next timed event in the coming [EVENT_AHEAD], by title and start (ms); null without calendar access or none. */
internal fun nextEvent(context: Context): Pair<String, Long>? {
    if (context.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return null
    val now = System.currentTimeMillis()
    val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, now); ContentUris.appendId(it, now + EVENT_AHEAD) }.build()
    val columns = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY)
    return runCatching {
        context.contentResolver.query(uri, columns, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            generateSequence { if (c.moveToNext()) c else null }
                .firstOrNull { it.getInt(2) == 0 && it.getLong(1) >= now && !it.getString(0).isNullOrBlank() }
                ?.let { it.getString(0) to it.getLong(1) }
        }
    }.getOrNull()
}

/** The battery as the glance card shows it, from Android's sticky battery broadcast. */
internal data class BatteryInfo(
    /** 0 until known. */
    val level: Int = 0,
    val charging: Boolean = false,
    /** What it charges from: BatteryManager.BATTERY_PLUGGED_*, 0 for none. */
    val plug: Int = 0,
    /** °C, or null when the phone doesn't say. */
    val temperature: Float? = null,
    val health: Int = BatteryManager.BATTERY_HEALTH_UNKNOWN,
    /** Until full while charging, in ms, or null when the phone can't tell. */
    val toFull: Long? = null,
)

/** The battery, kept up to date. */
@Composable
internal fun rememberBattery(): androidx.compose.runtime.State<BatteryInfo> {
    val context = LocalContext.current
    val battery = remember { mutableStateOf(BatteryInfo()) }
    DisposableEffect(context) {
        val manager = context.getSystemService(BatteryManager::class.java)
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    c: Context,
                    intent: Intent,
                ) {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    val plug = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                    val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                    battery.value =
                        BatteryInfo(
                            level = level * 100 / scale,
                            charging = plug != 0,
                            plug = plug,
                            temperature = tenths.takeIf { it != Int.MIN_VALUE }?.let { it / 10f },
                            health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN),
                            toFull = if (plug != 0 && android.os.Build.VERSION.SDK_INT >= 28) manager?.computeChargeTimeRemaining()?.takeIf { it > 0 } else null,
                        )
                }
            }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    return battery
}

/** A span of time said shortly: "1 h 20 min", "35 min". */
private fun shortDuration(ms: Long): String {
    val minutes = (ms / 60_000).coerceAtLeast(1)
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

/**
 * The agent, Pilot OS's own page: what it's doing and for how long while it works (with a stop button), that it's
 * waiting on you, its last reply, or an invitation to ask. Its mark is the bar's, its initial in a ring. A tap opens
 * the chat.
 */
@Composable
private fun AgentPage(
    runtime: Runtime,
    session: AgentSession?,
    battery: BatteryInfo,
) {
    val name = ASSISTANT
    val working = session?.thinking == true
    val now by produceState(SystemClock.elapsedRealtime(), working) {
        while (working) {
            value = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val seconds = session?.let { ((now - it.since) / 1000).coerceAtLeast(0) } ?: 0
    val last = session?.entries?.lastOrNull { it is ChatEntry.Assistant } as? ChatEntry.Assistant
    // While it's idle, what it could do now (a message to answer, an event soon), one tap from being done.
    val suggestion by rememberSuggestion(battery)
    val idea = suggestion.takeIf { session?.ask == null && !working }
    val (title, line) =
        when {
            session?.ask != null -> "$name needs you" to "It's asking you something. Tap to answer"
            working -> "$name is working" to "${sentenceCase(session?.step ?: "thinking")} · ${if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"}"
            idea != null -> idea.title to idea.line
            last != null -> "$name replied" to last.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            else -> "Ask $name" to "Make a widget or an app, or have it do something"
        }
    Glance(Icons.Agent, title, line, onClick = { runtime.openChat() }, lead = { TargetIcon(name, size = 24.dp, tint = Palette.accent) }) {
        if (working) {
            IconButton(Icons.Stop, "stop") { session?.stop() }
        } else if (idea != null) {
            // Done where it is: the page shows the work, and asks here or over the app if it needs the user.
            IconButton(Icons.Send, "do it") { runtime.chatSession().send(idea.prompt) }
        }
    }
}

/** One step of the forecast: its hour ("15"), sky (wttr's code) and temperature. */
private data class Hour(
    val hour: String,
    val code: Int,
    val temp: Int,
)

/** The weather at a place, from wttr.in (as the weather widget has it): what [WeatherPage] shows. */
private data class Weather(
    val temp: Int,
    val feels: Int,
    val sky: String,
    /** wttr's weather code: 113 clear, 116 partly cloudy, 119 and 122 cloudy, and the rest rain, snow, storms, fog. */
    val code: Int,
    val night: Boolean,
    val high: Int,
    val low: Int,
    /** The chance of rain in the coming hours, in percent. */
    val rain: Int,
    val place: String,
    val next: List<Hour>,
    /** The place's time zone ("Asia/Kathmandu"), for its time; null when unknown. */
    val zone: String?,
)

/** Fetched again at most this often, in ms. */
private const val WEATHER_EVERY = 30 * 60_000L

/** The last weather fetched for each place ("" where the phone is) and when, shared while the launcher runs. */
private val lastWeather = HashMap<String, Pair<Long, Weather>>()

/** Countries that read Fahrenheit, as the weather widget has them. */
private val Fahrenheit = setOf("united states", "united states of america", "liberia", "myanmar", "burma")

/** The weather at [place] (a city, or "" for where the phone is, located by its IP as the widget does); null offline. */
private fun fetchWeather(place: String): Weather? =
    runCatching {
        val json = org.json.JSONObject(wttr(place, "j1"))
        val now = json.getJSONArray("current_condition").getJSONObject(0)
        val days = json.getJSONArray("weather")
        val area = json.getJSONArray("nearest_area").getJSONObject(0)
        val f = area.getJSONArray("country").getJSONObject(0).getString("value").trim().lowercase() in Fahrenheit
        val unit = if (f) "F" else "C"
        // The place's time zone, which wttr says on its own ("Asia/Kathmandu"), for its clock.
        val zone = runCatching { wttr(place, "%25Z").trim().also { java.time.ZoneId.of(it) } }.getOrNull()
        val localHour = zone?.let { java.time.ZonedDateTime.now(java.time.ZoneId.of(it)).hour } ?: java.time.LocalTime.now().hour
        // The coming 3-hour steps from today's and tomorrow's, from the one after now there.
        val steps =
            (0 until minOf(2, days.length())).flatMap { d ->
                val hourly = days.getJSONObject(d).getJSONArray("hourly")
                (0 until hourly.length()).map { i -> d to hourly.getJSONObject(i) }
            }.filter { (d, h) -> d > 0 || h.getString("time").toInt() / 100 > localHour }
        Weather(
            temp = now.getString("temp_$unit").toInt(),
            feels = now.getString("FeelsLike$unit").toInt(),
            sky = now.getJSONArray("weatherDesc").getJSONObject(0).getString("value").trim(),
            code = now.getString("weatherCode").toInt(),
            night = now.getJSONArray("weatherIconUrl").getJSONObject(0).getString("value").contains("_night"),
            high = days.getJSONObject(0).getString("maxtemp$unit").toInt(),
            low = days.getJSONObject(0).getString("mintemp$unit").toInt(),
            rain = steps.take(2).maxOfOrNull { it.second.optString("chanceofrain").toIntOrNull() ?: 0 } ?: 0,
            place = place.ifBlank { area.getJSONArray("areaName").getJSONObject(0).getString("value") }.split(',').first().trim().replaceFirstChar(Char::uppercase),
            next = steps.take(4).map { (_, h) -> Hour((h.getString("time").toInt() / 100).toString().padStart(2, '0'), h.getString("weatherCode").toInt(), h.getString("temp$unit").toInt()) },
            zone = zone,
        )
    }.getOrNull()

/** wttr.in's answer for [place] in [format] ("j1", or "%25Z" for its time zone). Blocking. */
private fun wttr(
    place: String,
    format: String,
): String {
    val conn = java.net.URL("https://wttr.in/" + java.net.URLEncoder.encode(place, "UTF-8").replace("+", "%20") + "?format=" + format).openConnection() as java.net.HttpURLConnection
    conn.connectTimeout = 8000
    conn.readTimeout = 8000
    conn.setRequestProperty("User-Agent", "curl")
    return conn.inputStream.bufferedReader().use { it.readText() }
}

/** [place]'s weather, fetched now and every half hour while shown, the last one at once. */
@Composable
private fun rememberWeather(place: String): androidx.compose.runtime.State<Weather?> =
    produceState(lastWeather[place]?.second, place) {
        while (true) {
            val last = lastWeather[place]
            // Set each time, cached or not: the place may have changed since the last value, which was another's.
            value =
                if (last != null && System.currentTimeMillis() - last.first <= WEATHER_EVERY) {
                    last.second
                } else {
                    withContext(Dispatchers.IO) { fetchWeather(place) }?.also { lastWeather[place] = System.currentTimeMillis() to it } ?: last?.second
                }
            delay(WEATHER_EVERY)
        }
    }

/** The time now in [zone] ("Asia/Kathmandu"), as the phone writes times; null without one. */
@Composable
private fun placeTime(zone: String?): String? {
    zone ?: return null
    val context = LocalContext.current
    val time = rememberNow().atZone(java.time.ZoneId.systemDefault()).withZoneSameInstant(java.time.ZoneId.of(zone))
    return time.format(DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"))
}

/** The weather where the phone is (or the place picked): its sky and temperature; tapped or swiped down, its next hours. */
@Composable
private fun WeatherPage(
    later: Boolean,
    onTurn: () -> Unit,
) {
    val weather by rememberWeather(LauncherStyle.weatherPlaces[0])
    val w = weather
    if (w == null) {
        Glance(Icons.Globe, "Weather", "Finding the weather…")
        return
    }
    Sides(
        later,
        front = {
            Glance(
                Icons.Globe,
                w.sky,
                listOfNotNull(w.place, "feels ${w.feels}°", if (w.rain >= 20) "rain ${w.rain}%" else null).joinToString(" · "),
                onClick = onTurn,
                lead = { WeatherGlyph(w.code, w.night, Modifier.size(26.dp)) },
            ) {
                Column(horizontalAlignment = Alignment.End) {
                    BasicText("${w.temp}°", style = Mono.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold))
                    BasicText("↑${w.high}° ↓${w.low}°", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                }
            }
        },
        other = {
            // How it is and feels, then the next hours across.
            Row(Modifier.fillMaxWidth().clickable(onClick = onTurn), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    BasicText("${w.place} · ${w.temp}°", style = Mono.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(
                        listOfNotNull(w.sky, "feels ${w.feels}°", if (w.rain >= 20) "rain ${w.rain}%" else null).joinToString(" · "),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                for (h in w.next.take(3)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        BasicText(h.hour, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                        WeatherGlyph(h.code, night = h.hour.toInt() !in 6..20, Modifier.padding(vertical = 2.dp).size(18.dp))
                        BasicText("${h.temp}°", style = Mono.copy(fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        },
    )
}

/**
 * The world clock: where the phone is (or the place picked) beside a second place, each its time large over its name
 * and temperature. A tap on a place changes it; with no second place yet, that half adds one, for someone far away.
 */
@Composable
private fun ClockPage(runtime: Runtime) {
    val places = LauncherStyle.weatherPlaces
    val here by rememberWeather(places[0])
    val there = places[1].takeIf { it.isNotBlank() }?.let { rememberWeather(it).value }
    var editing by remember { mutableStateOf<Int?>(null) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        // Where the phone is keeps the phone's own time, before and without the weather.
        PlaceClock(here, if (places[0].isBlank()) java.time.ZoneId.systemDefault().id else here?.zone, places[0].ifBlank { "Here" }, Modifier.weight(1f)) { editing = 0 }
        if (places[1].isBlank()) {
            PlaceClock(null, null, "Add a place", Modifier.weight(1f), add = true) { editing = 1 }
        } else {
            PlaceClock(there, there?.zone, places[1], Modifier.weight(1f)) { editing = 1 }
        }
    }
    editing?.let { i ->
        TextDialog(
            if (i == 0) "Your place" else "Second place",
            places[i],
            "save",
            hint = if (i == 0) "A city, or empty for where you are" else "A city, or empty for none",
            allowBlank = true,
            onDismiss = { editing = null },
        ) { place ->
            editing = null
            runtime.themes.setWeatherPlace(i, place)
        }
    }
}

/** One place on the world clock: its sky in a circle, its time large ("…" until known), its name and temperature. */
@Composable
private fun PlaceClock(
    weather: Weather?,
    zone: String?,
    name: String,
    modifier: Modifier,
    add: Boolean = false,
    onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    Row(modifier.pressScale(press).clip(LauncherStyle.shape(16.dp)).clickable(press, null, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(Palette.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            when {
                add -> Image(Icons.Plus, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.accent))
                weather != null -> WeatherGlyph(weather.code, weather.night, Modifier.size(22.dp))
                else -> Image(Icons.Globe, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.accent))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            BasicText(if (add) name else placeTime(zone) ?: "…", style = Mono.copy(fontSize = if (add) Mono.fontSize else 20.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            BasicText(
                if (add) "its time and weather" else listOfNotNull(weather?.place ?: name, weather?.let { "${it.temp}°" }).joinToString(" · "),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** wttr's weather codes, by the sky they draw. */
private enum class Sky { Clear, PartlyCloudy, Cloudy, Fog, Rain, Snow, Storm }

private fun skyOf(code: Int) =
    when (code) {
        113 -> Sky.Clear
        116 -> Sky.PartlyCloudy
        119, 122 -> Sky.Cloudy
        143, 248, 260 -> Sky.Fog
        200, 386, 389, 392, 395 -> Sky.Storm
        179, 182, 185, 227, 230, 281, 284, 311, 314, 317, 320, 323, 326, 329, 332, 335, 338, 350, 362, 365, 368, 371, 374, 377 -> Sky.Snow
        else -> Sky.Rain
    }

/** The sky for wttr's [code], drawn: a sun (or a moon at [night]), clouds, and rain, snow, a bolt or mist under them. */
@Composable
private fun WeatherGlyph(
    code: Int,
    night: Boolean,
    modifier: Modifier,
) {
    val sky = skyOf(code)
    val ink = Palette.foreground
    val water = Palette.accent
    val sunColor = Palette.accent
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.07f
        fun sun(cx: Float, cy: Float, r: Float) {
            if (night) {
                // A crescent: a disc with a bite of the background taken out of it.
                drawCircle(ink, r, Offset(cx, cy))
                drawCircle(Color.Black, r, Offset(cx + r * 0.55f, cy - r * 0.35f), blendMode = androidx.compose.ui.graphics.BlendMode.DstOut)
            } else {
                drawCircle(sunColor, r, Offset(cx, cy))
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    val c = kotlin.math.cos(a).toFloat()
                    val sn = kotlin.math.sin(a).toFloat()
                    drawLine(sunColor, Offset(cx + c * r * 1.35f, cy + sn * r * 1.35f), Offset(cx + c * r * 1.75f, cy + sn * r * 1.75f), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
        fun cloud(top: Float, color: Color) {
            drawCircle(color, w * 0.17f, Offset(w * 0.36f, top + h * 0.22f))
            drawCircle(color, w * 0.22f, Offset(w * 0.56f, top + h * 0.16f))
            drawRoundRect(color, Offset(w * 0.18f, top + h * 0.2f), androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.22f), androidx.compose.ui.geometry.CornerRadius(h * 0.11f))
        }
        when (sky) {
            Sky.Clear -> sun(w / 2, h / 2, w * 0.22f)
            Sky.PartlyCloudy -> {
                sun(w * 0.62f, h * 0.36f, w * 0.17f)
                cloud(h * 0.32f, ink)
            }
            Sky.Cloudy -> cloud(h * 0.2f, ink)
            Sky.Fog -> for (i in 0 until 3) drawLine(ink.copy(alpha = 0.8f), Offset(w * (0.18f + i * 0.05f), h * (0.32f + i * 0.18f)), Offset(w * (0.82f - i * 0.05f), h * (0.32f + i * 0.18f)), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
            Sky.Rain -> {
                cloud(h * 0.08f, ink)
                for (i in 0 until 3) drawLine(water, Offset(w * (0.34f + i * 0.16f), h * 0.66f), Offset(w * (0.3f + i * 0.16f), h * 0.86f), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
            }
            Sky.Snow -> {
                cloud(h * 0.08f, ink)
                for (i in 0 until 3) drawCircle(ink, stroke * 0.9f, Offset(w * (0.32f + i * 0.18f), h * (0.74f + (i % 2) * 0.1f)))
            }
            Sky.Storm -> {
                cloud(h * 0.08f, ink)
                val bolt =
                    androidx.compose.ui.graphics.Path().apply {
                        moveTo(w * 0.54f, h * 0.56f)
                        lineTo(w * 0.42f, h * 0.76f)
                        lineTo(w * 0.52f, h * 0.76f)
                        lineTo(w * 0.46f, h * 0.94f)
                        lineTo(w * 0.62f, h * 0.7f)
                        lineTo(w * 0.52f, h * 0.7f)
                        close()
                    }
                drawPath(bolt, sunColor)
            }
        }
    }
}

/**
 * The battery as Searcho has it: the level in the circle and as a bar under its line (green, with a light running
 * along it, while charging), what it charges from and how long until it's full, or how the phone is online. Swiped down,
 * the battery saver, its temperature and health. A tap opens the battery's settings (or the saver's, on that side).
 */
@Composable
private fun BatteryPage(
    battery: BatteryInfo,
    details: Boolean,
) {
    val context = LocalContext.current
    val (level, charging) = battery.level to battery.charging
    val online by rememberConnection()
    val power = remember(context) { context.getSystemService(android.os.PowerManager::class.java) }
    val saver = power?.isPowerSaveMode == true
    val low = level <= LOW_BATTERY && !charging
    Sides(
        details,
        front = {
            Glance(
                Icons.Bolt,
                when {
                    charging && level >= 100 -> "Charged"
                    charging ->
                        "Charging · " +
                            when (battery.plug) {
                                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
                                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                                BatteryManager.BATTERY_PLUGGED_DOCK -> "dock"
                                else -> "cable"
                            }
                    saver -> "Battery saver on"
                    low -> "Battery low"
                    else -> "On battery"
                },
                when {
                    charging && level < 100 -> battery.toFull?.let { "Full in ${shortDuration(it)}" } ?: "Charging up"
                    else -> online
                },
                onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
                lead = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        // Charging, the bolt breathes.
                        val pulse = if (charging) rememberInfiniteTransition(label = "charging").animateFloat(0.5f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "bolt") else null
                        Image(Icons.Bolt, null, Modifier.size(14.dp).graphicsLayer { alpha = pulse?.value ?: 1f }, colorFilter = ColorFilter.tint(Palette.accent))
                        BasicText("$level%", style = Mono.copy(fontSize = 10.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = if (low) Palette.red else Palette.foreground))
                    }
                },
                progress = level / 100f,
                progressColor = if (low) Palette.red else Palette.accent,
                progressLive = charging && level < 100,
            )
        },
        other = {
            Glance(
                Icons.Bolt,
                if (saver) "Battery saver is on" else "Battery saver is off",
                listOfNotNull(
                    battery.temperature?.let { "${"%.0f".format(it)}°C" },
                    when (battery.health) {
                        BatteryManager.BATTERY_HEALTH_GOOD -> "health good"
                        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "overheating"
                        BatteryManager.BATTERY_HEALTH_COLD -> "cold"
                        BatteryManager.BATTERY_HEALTH_DEAD, BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE, BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "needs a look"
                        else -> null
                    },
                ).joinToString(" · ").ifEmpty { "Tap to change it" },
                onClick = { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
            )
        },
    )
}

/** How the phone is online, said shortly, kept up to date. */
@Composable
internal fun rememberConnection(): androidx.compose.runtime.State<String> {
    val context = LocalContext.current
    val state = remember { mutableStateOf("Offline") }
    DisposableEffect(context) {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        fun update(caps: android.net.NetworkCapabilities?) {
            state.value =
                when {
                    caps == null -> "Offline"
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> ON_WIFI
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                    else -> "Online"
                }
        }
        update(cm?.getNetworkCapabilities(cm.activeNetwork))
        val callback =
            object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(
                    network: android.net.Network,
                    caps: android.net.NetworkCapabilities,
                ) = update(caps)

                override fun onLost(network: android.net.Network) = update(cm?.getNetworkCapabilities(cm.activeNetwork))
            }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(callback) } }
    }
    return state
}

/** What [rememberConnection] says on Wi-Fi. */
internal const val ON_WIFI = "Wi-Fi connected"

/**
 * What's playing: its cover in the circle, the track's progress under its artist, and back, play or pause and next.
 * A tap opens the app that plays it.
 */
@Composable
private fun MusicPage(
    media: Media,
    value: () -> Value,
) {
    val fields = (value() as? Obj)?.fields
    val title = fields?.get("title")?.takeIf { it != Null }?.text()
    val artist = fields?.get("artist")?.takeIf { it != Null }?.text()
    val playing = fields?.get("playing")?.truthy == true
    val art = fields?.get("art")?.takeIf { it != Null }?.text()
    val cover = remember(art) { art?.let(media::art)?.asImageBitmap() }
    val position = (fields?.get("position") as? Num)?.v
    val duration = (fields?.get("duration") as? Num)?.v
    Glance(
        Icons.Play,
        title ?: "Nothing playing",
        artist ?: "Music from any app shows here",
        onClick = { media.control("open") },
        lead = cover?.let { { Image(it, null, Modifier.fillMaxSize().clip(CircleShape), contentScale = ContentScale.Crop) } },
        progress = if (position != null && duration != null && duration > 0) (position / duration).toFloat() else null,
    ) {
        // Skip back: the skip-next mark, mirrored.
        if (title != null) Box(Modifier.graphicsLayer { scaleX = -1f }) { IconButton(Icons.Next, "previous") { media.control("previous") } }
        // Play and pause swap with a turn, so the change is seen.
        AnimatedContent(playing, transitionSpec = { (fadeIn(Motion.fade()) + scaleIn(Motion.fastSpatial(), initialScale = 0.6f)) togetherWith fadeOut(Motion.fade()) }, label = "play") { on ->
            IconButton(if (on) Icons.Pause else Icons.Play, if (on) "pause" else "play") { media.control("toggle") }
        }
        IconButton(Icons.Next, "next") { media.control("next") }
    }
}
