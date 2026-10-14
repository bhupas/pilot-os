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

/** Something the assistant could do now, offered on the glance card's Agent page: one tap sends [prompt]. */
internal data class Suggestion(
    val title: String,
    val line: String,
    val prompt: String,
)

/** What the phone says now that a suggestion is picked from; plain values, so [pickSuggestion] is testable. */
internal data class SuggestionContext(
    val hour: Int,
    val battery: Int,
    val charging: Boolean,
    /** The newest message that can be answered: who, the app, what it says. */
    val message: Triple<String, String, String>?,
    /** The next event's title and minutes until it starts. */
    val event: Pair<String, Long>?,
    /** The event's start as the user reads it ("15:00"). */
    val eventTime: String = "",
    /** An alarm rings within the next 12 hours. */
    val alarmSoon: Boolean,
)

/** The one thing worth offering now, most pressing first: a message waiting, an event soon, the battery, the time of day. */
internal fun pickSuggestion(c: SuggestionContext): Suggestion? {
    c.message?.let { (who, app, text) ->
        return Suggestion("Reply to $who", "$app: $text", "Read my newest $app notification from $who and help me answer it.")
    }
    c.event?.takeIf { it.second in 0..60 }?.let { (title, minutes) ->
        return Suggestion(
            "Get ready for $title",
            "At ${c.eventTime} · in $minutes min",
            "My next event, $title, starts at ${c.eventTime}. Check it on my calendar and help me be on time: directions if it has a place, and when to leave.",
        )
    }
    if (c.battery in 1..20 && !c.charging) {
        return Suggestion("Battery at ${c.battery}%", "Make what's left last", "My battery is at ${c.battery}%. Help it last: turn down what I don't need now and tell me what you changed.")
    }
    if (c.hour in 6..10) return Suggestion("Brief me on my day", "Events, alarms and messages", "Brief me on my day: today's events, my alarms, and notifications that need me.")
    if (c.hour in 20..23 && !c.alarmSoon) return Suggestion("No alarm for tomorrow", "Set one in a word", "I have no alarm for tomorrow morning. Ask me what time, then set it.")
    return null
}

/** [pickSuggestion] from the phone, read again as notifications change and every minute; off the main thread. */
@Composable
internal fun rememberSuggestion(battery: BatteryInfo): State<Suggestion?> {
    val context = LocalContext.current
    return produceState<Suggestion?>(null, battery.level / 5, battery.charging) {
        MediaListener.changes.collectLatest {
            while (true) {
                value = withContext(Dispatchers.IO) { pickSuggestion(suggestionContext(context, battery)) }
                delay(60_000)
            }
        }
    }
}

private fun suggestionContext(
    context: Context,
    battery: BatteryInfo,
): SuggestionContext {
    val now = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    val event = nextEvent(context)
    return SuggestionContext(
        hour = Instant.ofEpochMilli(now).atZone(zone).hour,
        battery = battery.level,
        charging = battery.charging,
        message = newestMessage(context, now),
        event = event?.let { it.first to (it.second - now) / 60_000 },
        eventTime = event?.let { DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(it.second).atZone(zone)) }.orEmpty(),
        alarmSoon = context.getSystemService(AlarmManager::class.java).nextAlarmClock?.triggerTime?.let { it - now < 12 * 3_600_000L } == true,
    )
}

/** The newest message from the last two hours that can be answered from its notification: who, app, text. */
private fun newestMessage(
    context: Context,
    now: Long,
): Triple<String, String, String>? {
    val listener = MediaListener.connected ?: return null
    val hidden = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY
    val sbn =
        runCatching { listener.activeNotifications }.getOrNull().orEmpty()
            .filter { it.packageName != context.packageName && it.notification.flags and hidden == 0 && now - it.postTime < 2 * 3_600_000L }
            .filter { n -> n.notification.actions.orEmpty().any { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true } }
            .maxByOrNull { it.postTime } ?: return null
    val extras = sbn.notification.extras
    val who = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() } ?: return null
    val pm = context.packageManager
    val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
    return Triple(who, app, extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty())
}
