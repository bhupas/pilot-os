package dev.omalauncher.ui

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.provider.AlarmClock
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
 * Searcho's card on the bar: swipe through the date and the year so far, the battery, what's playing and
 * quick toggles. Each page is a glance with one tap behind it; small dots say there's more to swipe to, and music
 * starting brings its page up, as Pixel's At a Glance does.
 */
@Composable
internal fun SearchCard(
    runtime: Runtime,
    modifier: Modifier = Modifier,
) {
    // The pages settings › home turned on, in its order.
    val pages = LauncherStyle.glancePages
    val pager = rememberPagerState { pages.size }
    val context = LocalContext.current
    val media = remember(context) { Media(context.applicationContext) }
    val music by remember(media) { media.updates() }.collectAsState(initial = Null)
    val playing = (music as? Obj)?.fields?.get("playing")?.truthy == true
    // Something started playing: its controls come to the front.
    LaunchedEffect(playing) { if (playing && GlancePage.Music in pages) pager.animateScrollToPage(pages.indexOf(GlancePage.Music)) }
    // Glass, as home's other cards.
    Box(modifier.fillMaxWidth().frame(1.dp, Palette.border, radius = 28.dp)) {
        Glass()
        HorizontalPager(pager, Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp).height(64.dp)) { page ->
            Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                when (pages.getOrElse(page) { GlancePage.Toggles }) {
                    GlancePage.Date -> DatePage(runtime)
                    GlancePage.Battery -> BatteryPage()
                    GlancePage.Music -> MusicPage(media, music)
                    GlancePage.Toggles -> QuickToggles(framed = false) {}
                }
            }
        }
        // Small and inside the card, so they don't read as a second row of home's page dots; none for one page.
        if (pages.size > 1) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(pages.size) { i ->
                val shown = i == pager.currentPage
                Box(Modifier.size(width = if (shown) 12.dp else 4.dp, height = 4.dp).clip(CircleShape).background(Palette.foreground.copy(alpha = if (shown) 0.7f else 0.25f)))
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
    Date("date", "date and next alarm", Icons.Calendar),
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
        Column(Modifier.weight(1f)) {
            BasicText(title, style = Mono.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(line, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    Glance(
        Icons.Calendar,
        sentenceCase(now.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale))),
        "Day ${now.dayOfYear} of $days · ${100 * now.dayOfYear / days}% of ${now.year}",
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

@Composable
private fun BatteryPage() {
    val context = LocalContext.current
    var battery by remember { mutableStateOf(0 to false) }
    DisposableEffect(context) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    c: Context,
                    intent: Intent,
                ) {
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    battery = level * 100 / scale to (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
                }
            }
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose { context.unregisterReceiver(receiver) }
    }
    val (level, charging) = battery
    Glance(
        Icons.Bolt,
        if (charging) "Charging" else "Battery",
        if (charging) "Plugged in" else "On battery",
        onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
    ) {
        Column(horizontalAlignment = Alignment.End) {
            BasicText("$level%", style = Mono.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold, color = if (level <= 15 && !charging) Palette.red else Palette.foreground))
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
