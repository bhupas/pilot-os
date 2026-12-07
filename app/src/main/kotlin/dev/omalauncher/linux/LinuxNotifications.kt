package dev.omalauncher.linux

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import dev.omalauncher.MainActivity
import dev.omalauncher.R
import dev.omalauncher.SystemShortcuts
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

private const val TAG = "linux-notifications"
private const val NAME = "org.freedesktop.Notifications"
private const val CHANNEL = "linux_apps"

/** Android notifications' tag for Linux ones, so their ids never meet the launcher's own. */
private const val NOTIFICATION_TAG = "linux"

/**
 * The guest's notification server, on its session bus ([SessionBus]): a Linux app's notification (a download in
 * Firefox, notify-send at the end of a build) shows as an Android one, and tapping it opens the app. The launcher
 * offers it itself, so the guest needs no daemon of its own.
 */
class LinuxNotifications(
    private val context: Context,
    /** The bus's socket, as the launcher sees it. */
    private val socket: File,
    /** The Linux app behind a notification, by its app_name and desktop-entry hint, if it can be told. */
    private val appFor: (name: String, desktopEntry: String?) -> LinuxApp?,
    private val iconFor: (LinuxApp) -> Bitmap?,
) {
    @Volatile private var running = false

    @Volatile private var connection: DBusConnection? = null
    private var worker: Thread? = null
    private val ids = AtomicLong()

    /** Offers the server while Linux runs; it comes back each time the bus does. */
    fun start() {
        running = true
        if (worker?.isAlive != true) worker = thread(name = TAG, isDaemon = true) { serve() }
    }

    fun stop() {
        running = false
        connection?.close()
    }

    private fun serve() {
        while (running) {
            val bus = runCatching { DBusConnection(socket) }.getOrNull()
            if (bus != null) {
                connection = bus
                try {
                    bus.send { DBusMessage(DBusMessage.CALL, 0, it, "/org/freedesktop/DBus", "org.freedesktop.DBus", "Hello", destination = "org.freedesktop.DBus") }
                    // DO_NOT_QUEUE: a notification daemon the user installed keeps the name.
                    bus.send { DBusMessage(DBusMessage.CALL, 0, it, "/org/freedesktop/DBus", "org.freedesktop.DBus", "RequestName", destination = "org.freedesktop.DBus", signature = "su", args = listOf(NAME, 4L)) }
                    while (running) bus.receive()?.takeIf { it.type == DBusMessage.CALL }?.let { handle(bus, it) }
                } catch (e: Exception) {
                    if (running) Log.i(TAG, "the bus went away: ${e.message}")
                } finally {
                    bus.close()
                    connection = null
                }
            }
            // The bus is starting, or restarting after a crash ([SessionBus]).
            if (running) Thread.sleep(1000)
        }
    }

    private fun handle(
        bus: DBusConnection,
        call: DBusMessage,
    ) {
        fun reply(
            signature: String,
            vararg values: Any?,
        ) {
            if (call.flags and DBusMessage.NO_REPLY_EXPECTED != 0) return
            bus.send { DBusMessage(DBusMessage.RETURN, 0, it, replySerial = call.serial, destination = call.sender, signature = signature, args = values.toList()) }
        }
        when (call.member.takeIf { call.iface == null || call.iface == NAME }) {
            "GetCapabilities" -> reply("as", listOf("body"))
            "GetServerInformation" -> reply("ssss", "Pilot OS", "Pilot OS", "1", "1.2")
            "Notify" -> reply("u", runCatching { post(call.args) }.onFailure { Log.w(TAG, "can't show it", it) }.getOrDefault(0L))
            "CloseNotification" -> {
                // A uint32 by the spec; any number, as a client that guesses the type sends.
                (call.args.firstOrNull() as? Number)?.let { manager().cancel(NOTIFICATION_TAG, it.toInt()) }
                reply("")
            }
            else ->
                if (call.flags and DBusMessage.NO_REPLY_EXPECTED == 0) {
                    bus.send {
                        DBusMessage(
                            DBusMessage.ERROR, 0, it, errorName = "org.freedesktop.DBus.Error.UnknownMethod", replySerial = call.serial,
                            destination = call.sender, signature = "s", args = listOf("${call.iface}.${call.member} isn't offered here"),
                        )
                    }
                }
        }
    }

    /** Notify(app_name, replaces_id, app_icon, summary, body, actions, hints, expire_timeout): shows it; returns its id. */
    private fun post(args: List<Any?>): Long {
        val name = args[0] as String
        val id = (args[1] as Long).takeIf { it > 0 } ?: ids.incrementAndGet()
        val summary = args[3] as String
        // Some apps send markup though the server doesn't offer it.
        val body = (args[4] as String).replace(MARKUP, "")
        val hints = args[6] as Map<*, *>
        val app = appFor(name, hints["desktop-entry"] as? String)
        val manager = manager()
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Linux apps", NotificationManager.IMPORTANCE_DEFAULT))
        val tap = (app?.let { SystemShortcuts.intent(context, it) } ?: Intent(context, MainActivity::class.java)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val notification =
            Notification
                .Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(summary.ifBlank { app?.name ?: name })
                .setContentText(body)
                .setStyle(Notification.BigTextStyle().bigText(body))
                .setSubText(app?.name ?: name.takeIf { it.isNotBlank() })
                .apply { app?.let(iconFor)?.let(::setLargeIcon) }
                .setContentIntent(PendingIntent.getActivity(context, id.toInt(), tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setAutoCancel(true)
                .build()
        manager.notify(NOTIFICATION_TAG, id.toInt(), notification)
        return id
    }

    /** A built-in terminal's notification (OSC 9 or 777), as Notify from the app called [name] would show it. */
    fun post(
        name: String,
        title: String,
        body: String?,
    ) {
        runCatching { post(listOf(name, 0L, "", title, body.orEmpty(), emptyList<Any>(), emptyMap<String, Any>(), -1)) }
            .onFailure { Log.w(TAG, "can't show it", it) }
    }

    private fun manager() = context.getSystemService(NotificationManager::class.java)

    private companion object {
        val MARKUP = Regex("<[^>]+>")
    }
}
