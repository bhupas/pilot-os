package dev.omalauncher.ui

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
import kotlin.math.abs
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import android.provider.AlarmClock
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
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
    val pager = rememberPagerState { pages.size }
    val context = LocalContext.current
    val media = remember(context) { Media(context.applicationContext) }
    val music by remember(media) { media.updates() }.collectAsState(initial = Null)
    val playing = (music as? Obj)?.fields?.get("playing")?.truthy == true
    val battery by rememberBattery()
    val chat = runtime.chat
    val front =
        when {
            chat != null && (chat.ask != null || chat.thinking) -> GlancePage.Agent
            playing -> GlancePage.Music
            battery.first in 1..LOW_BATTERY && !battery.second -> GlancePage.Battery
            else -> null
        }
    LaunchedEffect(front) { front?.let(pages::indexOf)?.takeIf { it >= 0 }?.let { pager.animateScrollToPage(it, animationSpec = Motion.spatial()) } }
    // A light tick as a swipe turns the page, none when the card turns by itself.
    val haptics = rememberHaptics()
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.drop(1).collect { if (dragged) haptics.tick() } }
    // Swiped up or down, the date page shows its other side, what's coming up, as Searcho's does. Other pages have
    // one side, and leave vertical swipes to home.
    var flipped by remember { mutableStateOf(false) }
    val showing = pages.getOrNull(pager.currentPage)
    val flip = with(LocalDensity.current) { FLIP_DISTANCE.toPx() }
    // Glass, as home's other cards.
    Box(
        modifier
            .fillMaxWidth()
            .then(if (framed) Modifier.frame(1.dp, Palette.border, radius = 28.dp) else Modifier)
            .then(
                if (showing == GlancePage.Date) {
                    Modifier.pointerInput(Unit) {
                        var moved = 0f
                        detectVerticalDragGestures(onDragStart = { moved = 0f }, onDragEnd = {
                            if (abs(moved) > flip) {
                                flipped = !flipped
                                haptics.tick()
                            }
                        }) { change, dy ->
                            change.consume()
                            moved += dy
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
                when (pages.getOrElse(page) { GlancePage.Toggles }) {
                    GlancePage.Date -> DatePage(runtime, upcoming = flipped)
                    GlancePage.Agent -> AgentPage(runtime, chat)
                    GlancePage.Weather -> WeatherPage(runtime)
                    GlancePage.Battery -> BatteryPage(battery)
                    GlancePage.Music -> MusicPage(media, music)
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
    Battery("battery", "battery", Icons.Bolt),
    Music("music", "what's playing", Icons.Play),
    Toggles("toggles", "quick toggles", Icons.Wifi),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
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
    end: @Composable () -> Unit = {},
) {
    val haptics = rememberHaptics()
    Row(
        Modifier.fillMaxWidth().then(
            if (onClick != null) {
                Modifier.clickable {
                    haptics.open()
                    onClick()
                }
            } else {
                Modifier
            },
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(Palette.foreground.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            if (lead != null) lead() else Image(icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.foreground))
        }
        Spacer(Modifier.width(12.dp))
        // A change (the agent's next step, the next song) fades in rather than cuts.
        AnimatedContent(title to line, Modifier.weight(1f), transitionSpec = { fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade()) }, label = "glance") { (t, l) ->
            Column {
                BasicText(t, style = Mono.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(l, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (progress != null) {
                    Box(Modifier.padding(top = 6.dp, end = 12.dp).fillMaxWidth().height(3.dp).clip(CircleShape).background(Palette.border)) {
                        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(3.dp).clip(CircleShape).background(Palette.muted))
                    }
                }
            }
        }
        end()
    }
}

/**
 * The date as Searcho has it: the day in a circle, the weekday over the month and how far the year has come, and the
 * time and the next alarm at the end, each opening its app. Swiped up ([upcoming]), what's coming up in the week.
 */
@Composable
private fun DatePage(
    runtime: Runtime,
    upcoming: Boolean,
) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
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
    AnimatedContent(
        upcoming,
        transitionSpec = {
            val up = if (targetState) 1 else -1
            (slideInVertically(Motion.spatial()) { it * up } + fadeIn(Motion.fade())) togetherWith (slideOutVertically(Motion.spatial()) { -it * up } + fadeOut(Motion.fade()))
        },
        label = "date",
    ) { coming ->
        if (coming) {
            val e = event
            Glance(
                Icons.Calendar,
                e?.first ?: "Nothing coming up",
                e?.let { (_, start) -> whenLabel(start, now, timeFormat, locale) } ?: "Take a break",
                onClick = { openCalendar(runtime, context) },
                end = end,
            )
        } else {
            Glance(
                Icons.Calendar,
                sentenceCase(now.format(DateTimeFormatter.ofPattern("EEEE", locale))),
                "${sentenceCase(now.format(DateTimeFormatter.ofPattern("MMMM yyyy", locale)))} · Day ${now.dayOfYear}/$days",
                onClick = { openCalendar(runtime, context) },
                lead = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        BasicText("${now.dayOfMonth}", style = Mono.copy(fontSize = 16.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold))
                        BasicText(now.format(DateTimeFormatter.ofPattern("MMM", locale)).uppercase(locale).take(3), style = Mono.copy(fontSize = 9.sp, lineHeight = 10.sp, color = Palette.muted, fontWeight = FontWeight.SemiBold))
                    }
                },
                progress = now.dayOfYear / days.toFloat(),
                end = end,
            )
        }
    }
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
private fun nextEvent(context: Context): Pair<String, Long>? {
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

/** The battery's level (0 until known) and whether it's charging, kept up to date. */
@Composable
private fun rememberBattery(): androidx.compose.runtime.State<Pair<Int, Boolean>> {
    val context = LocalContext.current
    val battery = remember { mutableStateOf(0 to false) }
    DisposableEffect(context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    c: Context,
                    intent: Intent,
                ) {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    battery.value = level * 100 / scale to (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
                }
            }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    return battery
}

/**
 * The agent, Pilot OS's own page: what it's doing and for how long while it works (with a stop button), that it's
 * waiting on you, its last reply, or an invitation to ask. A tap opens the chat.
 */
@Composable
private fun AgentPage(
    runtime: Runtime,
    session: AgentSession?,
) {
    val name = runtime.chatAgent().name
    val working = session?.thinking == true
    val now by produceState(SystemClock.elapsedRealtime(), working) {
        while (working) {
            value = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val seconds = session?.let { ((now - it.since) / 1000).coerceAtLeast(0) } ?: 0
    val last = session?.entries?.lastOrNull { it is ChatEntry.Assistant } as? ChatEntry.Assistant
    val (title, line) =
        when {
            session?.ask != null -> "$name needs you" to "It's asking you something. Tap to answer"
            working -> "$name is working" to "${sentenceCase(session?.step ?: "thinking")} · ${if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"}"
            last != null -> "$name replied" to last.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            else -> "Ask $name" to "Make a widget or an app, or have it do something"
        }
    Glance(Icons.Agent, title, line, onClick = { runtime.openChat() }) {
        if (working) IconButton(Icons.Stop, "stop") { session?.stop() }
    }
}

/** The weather where the phone is, from wttr.in (as the weather widget has it): what [WeatherPage] shows. */
private data class Weather(
    val temp: Int,
    val sky: String,
    val high: Int,
    val low: Int,
    val place: String,
)

/** Fetched again at most this often, in ms. */
private const val WEATHER_EVERY = 30 * 60_000L

/** The last weather fetched and when, shared by every glance card while the launcher runs. */
private var lastWeather: Pair<Long, Weather>? = null

/** The weather where the phone is (located by its IP, as the widget does), or null offline. */
private fun fetchWeather(): Weather? =
    runCatching {
        val conn = java.net.URL("https://wttr.in/?format=j1").openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("User-Agent", "curl")
        val json = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val now = json.getJSONArray("current_condition").getJSONObject(0)
        val today = json.getJSONArray("weather").getJSONObject(0)
        val area = json.getJSONArray("nearest_area").getJSONObject(0)
        Weather(
            temp = now.getString("temp_C").toInt(),
            sky = now.getJSONArray("weatherDesc").getJSONObject(0).getString("value").trim(),
            high = today.getString("maxtempC").toInt(),
            low = today.getString("mintempC").toInt(),
            place = area.getJSONArray("areaName").getJSONObject(0).getString("value"),
        )
    }.getOrNull()

/** The weather now: the temperature in the circle, the sky, and where and today's range; a tap opens the weather mini app. */
@Composable
private fun WeatherPage(runtime: Runtime) {
    val weather by produceState(lastWeather?.second) {
        while (true) {
            val last = lastWeather
            if (last == null || System.currentTimeMillis() - last.first > WEATHER_EVERY) {
                withContext(Dispatchers.IO) { fetchWeather() }?.let {
                    lastWeather = System.currentTimeMillis() to it
                    value = it
                }
            }
            delay(WEATHER_EVERY)
        }
    }
    val w = weather
    Glance(
        Icons.Globe,
        w?.sky ?: "Weather",
        w?.let { "${it.place} · ↑${it.high}° ↓${it.low}°" } ?: "Finding the weather where you are…",
        onClick = {
            val screen = runtime.widgets.specs.firstOrNull { it.file.name == "10-today.owl" }
            if (screen != null) runtime.widgets.openScreen = screen.file.name
        },
        lead = w?.let { { BasicText("${it.temp}°", style = Mono.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold)) } },
    )
}

/**
 * The battery as Searcho has it: the level in the circle and as a bar under its line, charging or not, and how the
 * phone is online (Wi-Fi, mobile data, or not at all). A tap opens the battery's settings.
 */
@Composable
private fun BatteryPage(battery: Pair<Int, Boolean>) {
    val context = LocalContext.current
    val (level, charging) = battery
    val online by rememberConnection()
    Glance(
        Icons.Bolt,
        if (charging) "Charging" else "On battery",
        online,
        onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
        lead = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Charging, the bolt breathes.
                val pulse = if (charging) rememberInfiniteTransition(label = "charging").animateFloat(0.5f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "bolt").value else 1f
                Image(Icons.Bolt, null, Modifier.size(14.dp).graphicsLayer { alpha = pulse }, colorFilter = ColorFilter.tint(if (charging) Palette.green else Palette.foreground))
                BasicText("$level%", style = Mono.copy(fontSize = 10.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold, color = if (level <= LOW_BATTERY && !charging) Palette.red else Palette.foreground))
            }
        },
        progress = level / 100f,
    )
}

/** How the phone is online, said shortly, kept up to date. */
@Composable
private fun rememberConnection(): androidx.compose.runtime.State<String> {
    val context = LocalContext.current
    val state = remember { mutableStateOf("Offline") }
    DisposableEffect(context) {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        fun update(caps: android.net.NetworkCapabilities?) {
            state.value =
                when {
                    caps == null -> "Offline"
                    caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi connected"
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

/**
 * What's playing: its cover in the circle, the track's progress under its artist, and back, play or pause and next.
 * A tap opens the app that plays it.
 */
@Composable
private fun MusicPage(
    media: Media,
    value: Value,
) {
    val fields = (value as? Obj)?.fields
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
        if (title != null) IconButton(Icons.Back, "previous") { media.control("previous") }
        // Play and pause swap with a turn, so the change is seen.
        AnimatedContent(playing, transitionSpec = { (fadeIn(Motion.fade()) + scaleIn(Motion.fastSpatial(), initialScale = 0.6f)) togetherWith fadeOut(Motion.fade()) }, label = "play") { on ->
            IconButton(if (on) Icons.Pause else Icons.Play, if (on) "pause" else "play") { media.control("toggle") }
        }
        IconButton(Icons.Next, "next") { media.control("next") }
    }
}
