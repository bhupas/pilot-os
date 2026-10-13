package dev.omalauncher.ui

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
    // Glass, as home's other cards.
    Box(modifier.fillMaxWidth().frame(1.dp, Palette.border, radius = 28.dp)) {
        Glass()
        HorizontalPager(pager, Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp).height(64.dp)) { page ->
            Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                when (pages.getOrElse(page) { GlancePage.Toggles }) {
                    GlancePage.Date -> DatePage(runtime)
                    GlancePage.Agent -> AgentPage(runtime, chat)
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
    end: @Composable () -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(CircleShape).background(Palette.foreground.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            Image(icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.foreground))
        }
        Spacer(Modifier.width(12.dp))
        // A change (the agent's next step, the next song) fades in rather than cuts.
        AnimatedContent(title to line, Modifier.weight(1f), transitionSpec = { fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade()) }, label = "glance") { (t, l) ->
            Column {
                BasicText(t, style = Mono.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(l, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        end()
    }
}

@Composable
private fun DatePage(runtime: Runtime) {
    val context = LocalContext.current
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    val locale = Locale.getDefault()
    val days = now.toLocalDate().lengthOfYear()
    // The next event in the coming hours, when the calendar may be read (settings › permissions); else the year so far.
    val event by produceState<Pair<String, Long>?>(null, now) { value = withContext(Dispatchers.IO) { nextEvent(context) } }
    val timeFormat = android.text.format.DateFormat.getTimeFormat(context)
    Glance(
        Icons.Calendar,
        sentenceCase(now.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))),
        event?.let { (title, start) -> "$title · ${timeFormat.format(java.util.Date(start))}" } ?: "Day ${now.dayOfYear} of $days · ${100 * now.dayOfYear / days}% of ${now.year}",
        onClick = { openCalendar(runtime, context) },
    ) {
        Column(horizontalAlignment = Alignment.End) {
            BasicText(now.format(DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm")), style = Mono.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold))
            // The next alarm when one is set, as the lock screen says it; otherwise the way to set one.
            val alarm = remember(now) { context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime }
            BasicText(
                alarm?.let { "Alarm " + android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(it)) } ?: "Alarms",
                Modifier.clip(CircleShape).clickable { runCatching { context.startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }.padding(horizontal = 6.dp, vertical = 2.dp),
                style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold),
            )
        }
    }
}

/** Below this the battery page comes to the front. */
private const val LOW_BATTERY = 15

/** How far the next event may be to show on the date page. */
private const val EVENT_AHEAD = 12 * 3_600_000L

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

@Composable
private fun BatteryPage(battery: Pair<Int, Boolean>) {
    val context = LocalContext.current
    val (level, charging) = battery
    Glance(
        Icons.Bolt,
        if (charging) "Charging" else "Battery",
        if (charging) "Plugged in" else "On battery",
        onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
    ) {
        Column(horizontalAlignment = Alignment.End) {
            BasicText("$level%", style = Mono.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = if (level <= LOW_BATTERY && !charging) Palette.red else Palette.foreground))
            Box(Modifier.padding(top = 4.dp).size(width = 64.dp, height = 5.dp).clip(CircleShape).background(Palette.border)) {
                Box(Modifier.size(width = (64 * level / 100).dp, height = 5.dp).clip(CircleShape).background(if (charging) Palette.green else Palette.foreground))
            }
        }
    }
}

@Composable
private fun MusicPage(
    media: Media,
    value: Value,
) {
    val fields = (value as? Obj)?.fields
    val title = fields?.get("title")?.takeIf { it != Null }?.text()
    val artist = fields?.get("artist")?.takeIf { it != Null }?.text()
    val playing = fields?.get("playing")?.truthy == true
    Glance(Icons.Play, title ?: "Nothing playing", artist ?: "Music from any app shows here", onClick = { media.control("open") }) {
        IconButton(if (playing) Icons.Pause else Icons.Play, if (playing) "pause" else "play") { media.control("toggle") }
        IconButton(Icons.Next, "next") { media.control("next") }
    }
}
