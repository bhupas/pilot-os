package dev.omalauncher

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.omalauncher.ui.Scheduled
import dev.omalauncher.ui.chatSession
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import org.json.JSONArray
import org.json.JSONObject

/**
 * A task for the chat's agent at a set time, once or daily, scheduled from the chat. An alarm wakes the launcher, which
 * sends it into the chat (the same conversation the user has there) and says so in a notification that opens the
 * chat. The tasks are saved, so they're listed after a restart and set again after a reboot.
 */
class ScheduledAsk : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        // A reboot clears alarms: set them again from what's saved.
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            restore(context)
            return
        }
        val runtime = (context.applicationContext as App).runtime
        runtime.start()
        val session = runtime.chatSession()
        // Deleted since, or left by an older install: nothing to run.
        val task = session.scheduled.firstOrNull { it.request == intent.getIntExtra(REQUEST, 0) } ?: return
        remove(context, session.scheduled, task)
        // A daily one is set again for its next time, under the same request so editing still finds it.
        if (task.daily) add(context, session.scheduled, task.text, nextAt(task.at, System.currentTimeMillis()), daily = true, request = task.request)
        // The screen may be off: stay awake through the turn. Started cold, Linux comes up in the background first.
        session.keepAwake()
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val until = android.os.SystemClock.uptimeMillis() + 60_000

        fun run() {
            if (!runtime.linuxReady && android.os.SystemClock.uptimeMillis() < until) {
                main.postDelayed(::run, 500)
                return
            }
            // Started cold, the chat's agent is only known once the agents are read (before Linux is up): that one runs it.
            val chat = runtime.chatSession().also { it.keepAwake() }
            if (chat.send(task.text)) {
                notify(context, "${dev.omalauncher.ui.ASSISTANT} started a scheduled task", task.text)
            } else {
                // A question is waiting, or an agent that takes one message at a time is busy: the task waits in the bar.
                chat.draft = listOf(chat.draft, task.text).filter { it.isNotBlank() }.joinToString("\n")
                val why = if (chat.ask != null) "has a question for you in the chat first" else "is still busy; send it from the chat"
                notify(context, "A scheduled task is waiting", "${dev.omalauncher.ui.ASSISTANT} $why: ${task.text}")
            }
        }
        run()
    }

    companion object {
        /** MainActivity's extra: open the chat. */
        const val OPEN_CHAT = "open_chat"
        private const val REQUEST = "request"
        // shortcut: 24 h steps drift by an hour across a daylight saving change; step by calendar day if that matters.
        private const val DAY = 24 * 60 * 60 * 1000L
        private const val CHANNEL = "claude"
        private const val TASKS = "scheduled_tasks"
        private const val TASKS_VERSION = 1

        /** Schedules [text] at [at] and adds it to [tasks] (the chat's list), saved. */
        fun add(
            context: Context,
            tasks: MutableList<Scheduled>,
            text: String,
            at: Long,
            daily: Boolean = false,
            request: Int = (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
        ) {
            val s = Scheduled(request, text, at, daily)
            alarm(context, s)
            tasks += s
            save(context, tasks)
        }

        /** Takes [s] off [tasks] and cancels its alarm, saved. */
        fun remove(
            context: Context,
            tasks: MutableList<Scheduled>,
            s: Scheduled,
        ) {
            context.getSystemService(AlarmManager::class.java).cancel(pending(context, s))
            tasks.remove(s)
            save(context, tasks)
        }

        private fun read(context: Context) =
            (Versioned.read(prefs(context).getString(TASKS, null), TASKS_VERSION) as? JSONArray)?.mapObjects {
                Scheduled(it.getInt("request"), it.getString("text"), it.getLong("at"), it.optBoolean("daily"))
            }.orEmpty()

        /**
         * The saved tasks, as the chat lists them. Their alarms are still set, so nothing is set or dropped here, except
         * one-offs an hour or more overdue (missed while the phone was off): one just due may be what woke the launcher.
         */
        fun saved(context: Context): List<Scheduled> {
            val now = System.currentTimeMillis()
            return read(context).filter { it.daily || it.at > now - 60 * 60 * 1000L }
        }

        /** After a reboot: the saved tasks with their alarms set again; see [upcoming]. */
        fun restore(context: Context): List<Scheduled> {
            val kept = upcoming(read(context), System.currentTimeMillis())
            kept.forEach { alarm(context, it) }
            save(context, kept)
            return kept
        }

        /** What's still to come: one-off tasks whose time passed unrun (the phone was off) are dropped, daily ones move on. */
        internal fun upcoming(
            tasks: List<Scheduled>,
            now: Long,
        ) = tasks.mapNotNull { s ->
            when {
                s.at > now -> s
                s.daily -> s.copy(at = nextAt(s.at, now))
                else -> null
            }
        }

        /** [at], or if that's passed, the first time after [now] that's whole days from it. */
        internal fun nextAt(
            at: Long,
            now: Long,
        ) = if (at > now) at else at + ((now - at) / DAY + 1) * DAY

        /** Whether alarms go off on time; Android 12 and later ask the user (alarms & reminders). */
        fun exact(context: Context) = Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

        /** Android's page for allowing exact alarms. */
        fun askExact(context: Context) {
            if (Build.VERSION.SDK_INT < 31) return
            runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }

        private fun alarm(
            context: Context,
            s: Scheduled,
        ) {
            val alarms = context.getSystemService(AlarmManager::class.java)
            // Without the user's OK for exact alarms, Android may run it up to an hour late.
            if (exact(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.at, pending(context, s)) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.at, pending(context, s))
        }

        private fun prefs(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

        private fun save(
            context: Context,
            tasks: List<Scheduled>,
        ) {
            val array = JSONArray(tasks.map { JSONObject().put("request", it.request).put("text", it.text).put("at", it.at).put("daily", it.daily) })
            prefs(context).edit().putString(TASKS, Versioned.write(TASKS_VERSION, array)).apply()
        }

        /** The alarm's intent: only the request, so it always runs the task as saved (edited or not). */
        private fun pending(
            context: Context,
            s: Scheduled,
        ) = PendingIntent.getBroadcast(
            context,
            s.request,
            Intent(context, ScheduledAsk::class.java).putExtra(REQUEST, s.request),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** A notification about the chat that opens it. */
        fun notify(
            context: Context,
            title: String,
            text: String,
        ) {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Agent chat", NotificationManager.IMPORTANCE_DEFAULT))
            val open =
                PendingIntent.getActivity(
                    context,
                    0,
                    Intent(context, MainActivity::class.java).putExtra(OPEN_CHAT, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            if (!nm.areNotificationsEnabled()) return
            nm.notify(
                CHANNEL.hashCode(),
                Notification
                    .Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}
