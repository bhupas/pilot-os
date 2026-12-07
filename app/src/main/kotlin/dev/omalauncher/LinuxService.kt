package dev.omalauncher

import android.app.Notification
import android.graphics.drawable.Icon
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the process (and with it proot and the Wayland server) in the
 * foreground while Linux is installed or installing; never without Linux.
 * The notification shows the install's progress.
 */
class LinuxService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // The notification's Stop: Linux and everything in it ends, and this service with it.
        if (intent?.action == ACTION_STOP) {
            (application as App).runtime.stopLinux()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Linux session", NotificationManager.IMPORTANCE_LOW))
        val runtime = (application as App).runtime
        val state = runtime.bootstrap.state
        startForeground(1, build(content(state.value)), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        pending = (pending - 1).coerceAtLeast(0)
        // Stopped before it got here (see [set]): now it may go, unless a later start still has to come here too.
        if (!wanted) {
            if (pending == 0) stopSelf()
            return START_NOT_STICKY
        }
        if (watch == null) {
            watch =
                scope.launch {
                    launch { state.map(::content).distinctUntilChanged().collect { nm.notify(1, build(it)) } }
                    // A fresh install runs in the background for a while: say once when it's done, as setup promised.
                    var settingUp = false
                    state.collect { s ->
                        if (settingUp && s == LinuxState.Installed) nm.notify(2, ready(nm, runtime.agents.default?.let { dev.omalauncher.ui.ASSISTANT }))
                        // Kept once seen: setup may already count as complete by the time its last progress arrives here.
                        settingUp = s is LinuxState.Installing && (settingUp || runtime.bootstrap.settingUp)
                    }
                }
        }
        // Not restarted after the process dies: Linux only comes back with the launcher (Runtime.start),
        // and Android 12+ may refuse startForeground() in a restart from the background.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** What the ongoing notification says: a title, a line, and a bar (0..1; below 0 for one still going), or none. */
    private data class Content(
        val title: String,
        val text: String?,
        val progress: Float? = null,
    )

    /** Setup as home's setup card says it (which step of how many, a bar), or that Linux is running for the assistant. */
    private fun content(state: LinuxState): Content {
        val runtime = (application as App).runtime
        val stages = dev.omalauncher.ui.setupStages(runtime.bootstrap.chosenAgents)
        return when (state) {
            is LinuxState.Installing -> {
                val step = stages.indexOf(state.stage).coerceAtLeast(0)
                Content(
                    "Setting up your AI assistant",
                    "Step ${step + 1} of ${stages.size} · ${dev.omalauncher.ui.sentenceCase(state.stage.label)}",
                    // Whole percents: the notification changes when the bar visibly does.
                    progress = state.progress?.let { (it * 100).toInt() / 100f } ?: -1f,
                )
            }
            is LinuxState.Failed -> Content("Setup stopped", "Tap to see why and try again")
            LinuxState.Removing -> Content("Removing Linux", null, progress = -1f)
            else -> Content("Linux is running", "For your assistant, terminals and Linux apps")
        }
    }

    /** "Claude Code is ready", or Linux when no agent installed; a tap opens the chat, the first thing to try. */
    private fun ready(
        nm: NotificationManager,
        agent: String?,
    ): Notification {
        nm.createNotificationChannel(NotificationChannel(READY_CHANNEL, "Setup finished", NotificationManager.IMPORTANCE_DEFAULT))
        // Its own request code: ScheduledAsk's intent for MainActivity, which opens the chat, would match otherwise.
        val chat = Intent(this, MainActivity::class.java).putExtra(ScheduledAsk.OPEN_CHAT, agent != null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val open = PendingIntent.getActivity(this, 2, chat, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification
            .Builder(this, READY_CHANNEL)
            .setContentTitle("${agent ?: "Linux"} is ready")
            .setContentText(if (agent != null) "Ask it anything, have it make a widget or an app, or do things on your phone." else "Setup finished. Tap to open the launcher.")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    }

    /** The ongoing notification for [content]; a tap opens the launcher, where home's setup card has the rest. */
    private fun build(content: Content): Notification {
        val (title, text, progress) = content
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        return Notification
            .Builder(this, CHANNEL)
            .setContentTitle(title)
            .apply { if (text != null) setContentText(text) }
            .apply { if (progress != null) setProgress(100, (progress.coerceIn(0f, 1f) * 100).toInt(), progress < 0f) }
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(open)
            .apply {
                // Not during an install, which always goes on.
                if (progress == null) {
                    val stop = PendingIntent.getService(this@LinuxService, 4, Intent(this@LinuxService, LinuxService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
                    addAction(Notification.Action.Builder(Icon.createWithResource(this@LinuxService, R.drawable.ic_notification), "Stop", stop).build())
                }
            }.setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "session"
        private const val READY_CHANNEL = "ready"
        private const val ACTION_STOP = "dev.pilot_os.STOP_LINUX"

        // Main thread only, like onStartCommand.
        private var wanted = false

        /** startForegroundService() calls whose onStartCommand hasn't run yet. */
        private var pending = 0

        /**
         * Starts or stops the service. Android kills the app when a service started with startForegroundService()
         * is stopped before it calls startForeground(), as a setup that fails at once did on slow phones; a stop
         * that early is left to onStartCommand.
         */
        fun set(
            context: Context,
            on: Boolean,
        ) {
            wanted = on
            val intent = Intent(context, LinuxService::class.java)
            if (on) {
                context.startForegroundService(intent)
                pending++
            } else if (pending == 0) {
                context.stopService(intent)
            }
        }
    }
}
