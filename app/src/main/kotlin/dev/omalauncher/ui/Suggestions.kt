package dev.omalauncher.ui

import android.app.AlarmManager
import android.app.Notification
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import dev.omalauncher.widgets.runtime.MediaListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Something the assistant could do now, offered on the glance card's today page: one tap sends [prompt]. */
internal data class Suggestion(
    val title: String,
    val line: String,
    val prompt: String,
    /** What it's about, the same while its words change ("3 notifications", then 4): what "not now" puts away. */
    val key: String = title,
)

/** What the phone says now that suggestions are picked from; plain values, so [suggestions] is testable. */
internal data class SuggestionContext(
    val hour: Int,
    val battery: Int,
    val charging: Boolean,
    /** The newest message that can be answered: who, the app, what it says. */
    val message: Triple<String, String, String>?,
    /** Events going on now and coming in the next day or so, soonest first. */
    val events: List<Coming> = emptyList(),
    /** An alarm rings within the next 12 hours. */
    val alarmSoon: Boolean,
    /** Notifications waiting in the shade (not ongoing ones). */
    val waiting: Int = 0,
    /** Who called and wasn't answered, from the shade. */
    val missedCall: String? = null,
    /** The chance of rain in the coming hours where the phone is, in percent. */
    val rain: Int = 0,
)

/** An event as suggestions see it: minutes until it starts (below 0: going on) and ends, its times as read, its place. */
internal data class Coming(
    val title: String,
    val startsIn: Long,
    val endsIn: Long,
    val at: String,
    val until: String,
    val place: String = "",
    /** It's tomorrow, not today. */
    val tomorrow: Boolean = false,
)

/**
 * What's worth offering now, most pressing first, from what's going on: someone to answer or call back, an event on now
 * or about to start, the battery, an event later today, rain coming, the shade filling up, tomorrow's first event in the
 * evening, a tidy shade; then a few for the time of day, so there's always something to do with one tap.
 */
internal fun suggestions(c: SuggestionContext): List<Suggestion> =
    buildList {
        c.message?.let { (who, app, text) -> add(Suggestion("Reply to $who", "$app: $text", "Read my newest $app notification from $who and help me answer it.", "reply $who")) }
        c.missedCall?.let { who -> add(Suggestion("Call back $who", "A missed call", "I missed a call from $who. Put their number in the dialer so I can call back.", "call $who")) }
        val today = c.events.filter { !it.tomorrow }
        today.firstOrNull { it.startsIn <= 0 && it.endsIn > 0 }?.let { e ->
            add(Suggestion("Quiet until ${e.until}", "${e.title} is on", "I'm in ${e.title} until ${e.until}. Turn on Do Not Disturb now and remind me to turn it off at ${e.until}.", "quiet ${e.title}"))
        }
        today.firstOrNull { it.startsIn in 0..60 }?.let { e ->
            add(
                Suggestion(
                    "Get ready for ${e.title}",
                    "In ${e.startsIn} min" + (e.place.takeIf { it.isNotBlank() }?.let { ", $it" } ?: ""),
                    "My next event, ${e.title}, starts at ${e.at}. Check it on my calendar and help me be on time: directions if it has a place, and when to leave.",
                    "event ${e.title}",
                ),
            )
        }
        if (c.battery in 1..20 && !c.charging) {
            add(Suggestion("Battery at ${c.battery}%", "Make what's left last", "My battery is at ${c.battery}%. Help it last: turn down what I don't need now and tell me what you changed.", "battery"))
        }
        today.firstOrNull { it.startsIn in 61..360 }?.let { e ->
            add(Suggestion("Prepare for ${e.title}", "At ${e.at}", "Help me prepare for ${e.title} at ${e.at} today: what to bring or read first, and remind me 30 minutes before.", "prep ${e.title}"))
        }
        if (c.rain >= 50) add(Suggestion("Rain coming", "${c.rain}% in the next hours", "Rain is likely here in the next hours. Remind me to take an umbrella before I go out.", "rain"))
        if (c.waiting >= 3) {
            add(Suggestion("Catch up on ${c.waiting} notifications", "What needs you, in a few lines", "Go through my notifications, tell me in a few lines what needs me, and offer to clear the rest.", "shade"))
        }
        if (c.hour >= 18) {
            c.events.firstOrNull { it.tomorrow }?.let { e ->
                add(Suggestion("Tomorrow: ${e.title}", "At ${e.at}", "Look at tomorrow, starting with ${e.title} at ${e.at}: tell me what to get ready tonight, and check my alarm leaves time for it.", "tomorrow ${e.title}"))
            }
        }
        if (c.waiting in 1..2) add(Suggestion("Tidy my notifications", "Clear what doesn't need you", "Look at my notifications, tell me which need me, and clear the others.", "tidy"))
        // Then the time of day's, a few each: the first is the one most worth it then.
        when (c.hour) {
            in 5..10 -> {
                add(
                    if (today.isEmpty()) {
                        Suggestion("Plan my day", "Nothing on the calendar yet", "My calendar is empty today. Ask me what I'd like to get done, then put it in my day.")
                    } else {
                        Suggestion("Brief me on my day", "${today.size} on the calendar today", "Brief me on my day: today's events, my alarms, and notifications that need me.")
                    },
                )
                add(Suggestion("What to wear", "Today's weather, said plainly", "Tell me today's weather here and what to wear for it, in two lines."))
            }
            in 11..17 -> {
                add(Suggestion("What's left today", "The rest of your day, in a few lines", "Look at the rest of my day: events, alarms, and notifications that need me, in a few lines."))
                add(Suggestion("Take a break", "10 minutes, undisturbed", "Start a 10-minute timer called Break and turn on Do Not Disturb until it rings."))
            }
            in 18..21 -> {
                add(
                    if (c.alarmSoon) {
                        Suggestion("Plan tomorrow", "Events and what to get ready", "Look at tomorrow: my first events and my alarm, and tell me what to get ready tonight.")
                    } else {
                        Suggestion("No alarm for tomorrow", "Set one in a word", "I have no alarm for tomorrow morning. Ask me what time, then set it.")
                    },
                )
                add(Suggestion("Wind down", "Softer sound and screen tonight", "Help me wind down: turn the media volume down to 30% and the screen dimmer, and tell me what you changed."))
            }
            else -> {
                add(Suggestion("Quiet the phone for the night", "Do Not Disturb until morning", "Turn on Do Not Disturb for the night, then tell me my first alarm and event tomorrow."))
                if (!c.alarmSoon) add(Suggestion("No alarm for tomorrow", "Set one in a word", "I have no alarm for tomorrow morning. Ask me what time, then set it."))
            }
        }
    }

/** Bumped as one is put away, so the card reads them again. */
private val putAwayCount = androidx.compose.runtime.mutableIntStateOf(0)

/** "Not now": [s] stays away until the day changes. */
internal fun putAway(
    context: Context,
    s: Suggestion,
) {
    val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    val today = java.time.LocalDate.now().toString()
    prefs.edit().putString(PUT_AWAY, (listOf(today) + awayToday(context) + s.key).joinToString("\n")).apply()
    putAwayCount.intValue++
}

/** The keys put away today; yesterday's are gone. */
private fun awayToday(context: Context): List<String> =
    context.getSharedPreferences("launcher", Context.MODE_PRIVATE).getString(PUT_AWAY, null)?.split('\n')
        ?.takeIf { it.firstOrNull() == java.time.LocalDate.now().toString() }?.drop(1).orEmpty()

private const val PUT_AWAY = "suggestions_put_away"

/** The last [suggestions], so another glance card (the chat's, over its bar) starts with them rather than none. */
private var lastSuggestions: List<Suggestion>? = null

/**
 * [suggestions] from the phone, read again as notifications change and every minute; off the main thread. Null until
 * they're first read: not "none".
 */
@Composable
internal fun rememberSuggestions(
    battery: BatteryInfo,
    /** The chance of rain in the coming hours, from the weather the card shows. */
    rain: Int,
): State<List<Suggestion>?> {
    val context = LocalContext.current
    return produceState(lastSuggestions, battery.level / 5, battery.charging, putAwayCount.intValue, rain / 10) {
        MediaListener.changes.collectLatest {
            while (true) {
                value =
                    withContext(Dispatchers.IO) {
                        val away = awayToday(context)
                        suggestions(suggestionContext(context, battery, rain)).filter { it.key !in away }
                    }.also { lastSuggestions = it }
                delay(60_000)
            }
        }
    }
}

private fun suggestionContext(
    context: Context,
    battery: BatteryInfo,
    rain: Int,
): SuggestionContext {
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    val time = DateTimeFormatter.ofPattern("HH:mm")
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val shade = shade(context)
    return SuggestionContext(
        hour = Instant.ofEpochMilli(now).atZone(zone).hour,
        battery = battery.level,
        charging = battery.charging,
        message = newestMessage(context, now),
        waiting = shade.size,
        // Through tomorrow: on now, later today, and tomorrow's first for the evening.
        events =
            upcomingEvents(context, 6).filter { Instant.ofEpochMilli(it.begin).atZone(zone).toLocalDate() <= today.plusDays(1) }.map { e ->
                Coming(
                    e.title,
                    (e.begin - now) / 60_000,
                    (e.end - now) / 60_000,
                    time.format(Instant.ofEpochMilli(e.begin).atZone(zone)),
                    time.format(Instant.ofEpochMilli(e.end).atZone(zone)),
                    e.location,
                    Instant.ofEpochMilli(e.begin).atZone(zone).toLocalDate() > today,
                )
            },
        alarmSoon = context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime?.let { it - now < 12 * 3_600_000L } == true,
        missedCall =
            shade.firstOrNull { it.notification.category == Notification.CATEGORY_MISSED_CALL }?.notification?.extras?.let { x ->
                (x.getCharSequence(Notification.EXTRA_TEXT) ?: x.getCharSequence(Notification.EXTRA_TITLE))?.toString()?.takeIf { it.isNotBlank() }
            },
        rain = rain,
    )
}

/** What's in the shade for the user: not ongoing ones, group headers or Pilot OS's own. */
private fun shade(context: Context): List<android.service.notification.StatusBarNotification> {
    val listener = MediaListener.connected ?: return emptyList()
    val hidden = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY
    return runCatching { listener.activeNotifications }.getOrNull().orEmpty().filter { it.packageName != context.packageName && it.notification.flags and hidden == 0 }
}

/** The newest message from the last two hours that can be answered from its notification: who, app, text. */
private fun newestMessage(
    context: Context,
    now: Long,
): Triple<String, String, String>? {
    val sbn =
        shade(context)
            .filter { now - it.postTime < 2 * 3_600_000L }
            .filter { n -> n.notification.actions.orEmpty().any { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true } }
            .maxByOrNull { it.postTime } ?: return null
    val extras = sbn.notification.extras
    val who = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() } ?: return null
    val pm = context.packageManager
    val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
    return Triple(who, app, extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
}
