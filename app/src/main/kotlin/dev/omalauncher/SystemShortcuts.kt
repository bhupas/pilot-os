package dev.omalauncher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import dev.omalauncher.linux.LinuxApp
import java.util.UUID

/**
 * Linux apps on the phone's own launcher: One UI's home screen and DeX's desktop, pinned from the
 * app list, and the menu a right-click or long-press on Pilot OS's icon opens there, which lists
 * the Linux apps opened last. Android only lists an app's drawer entries from its manifest, so
 * shortcuts are how one Linux app gets an icon of its own outside the launcher.
 */
object SystemShortcuts {
    private const val PREFIX = "linux-"
    private const val EXTRA_ID = "linux_id"
    private const val EXTRA_NAME = "linux_name"
    private const val EXTRA_EXEC = "linux_exec"
    private const val EXTRA_TERMINAL = "linux_terminal"
    private const val EXTRA_TOKEN = "token"
    private const val TOKEN = "system_shortcut_token"
    private const val ICON_PX = 192

    /** Whether the phone's home screen takes pinned shortcuts. */
    fun canPin(context: Context) = manager(context).isRequestPinShortcutSupported

    /** Asks the phone's home screen to add [app]; it shows its own confirmation. False if it can't. */
    fun pin(
        context: Context,
        app: LinuxApp,
        icon: Bitmap?,
    ): Boolean {
        val manager = manager(context)
        if (!manager.isRequestPinShortcutSupported) return false
        return runCatching { manager.requestPinShortcut(info(context, app, icon), null) }.getOrDefault(false)
    }

    /** Puts [app] first in the menu of Pilot OS's icon on the phone's launcher. */
    fun used(
        context: Context,
        app: LinuxApp,
        icon: Bitmap?,
    ) {
        if (Build.VERSION.SDK_INT < 30) return
        runCatching { manager(context).pushDynamicShortcut(info(context, app, icon)) }
    }

    /**
     * The app a shortcut's intent opens. Only intents with this install's token count: the activity
     * is exported, for the phone's launcher to start, and the intent names a command to run.
     */
    fun appOf(
        context: Context,
        intent: Intent,
    ): LinuxApp? {
        val token = intent.getStringExtra(EXTRA_TOKEN) ?: return null
        if (token != token(context)) return null
        val id = intent.getStringExtra(EXTRA_ID) ?: return null
        val exec = intent.getStringExtra(EXTRA_EXEC) ?: return null
        val name = intent.getStringExtra(EXTRA_NAME) ?: id
        return LinuxApp(name, exec, intent.getBooleanExtra(EXTRA_TERMINAL, false), id, null)
    }

    private fun info(
        context: Context,
        app: LinuxApp,
        icon: Bitmap?,
    ): ShortcutInfo {
        val intent = intent(context, app)
        val image = icon?.let { Icon.createWithBitmap(Bitmap.createScaledBitmap(it, ICON_PX, ICON_PX, true)) } ?: Icon.createWithResource(context, R.mipmap.ic_launcher)
        return ShortcutInfo
            .Builder(context, PREFIX + app.id)
            .setShortLabel(app.name.take(24))
            .setLongLabel(app.name)
            .setIcon(image)
            .setIntent(intent)
            .build()
    }

    /** What opens [app], as its shortcut does: its window if it has one, else it starts. Linux notifications' tap too. */
    fun intent(
        context: Context,
        app: LinuxApp,
    ): Intent =
        Intent(context, LinuxAppShortcutActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(EXTRA_ID, app.id)
            .putExtra(EXTRA_NAME, app.name)
            .putExtra(EXTRA_EXEC, app.exec)
            .putExtra(EXTRA_TERMINAL, app.terminal)
            .putExtra(EXTRA_TOKEN, token(context))

    private fun manager(context: Context) = context.getSystemService(ShortcutManager::class.java)

    /** A random secret per install, kept in the shortcuts it makes. */
    private fun token(context: Context): String {
        val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
        prefs.getString(TOKEN, null)?.let { return it }
        val token = UUID.randomUUID().toString()
        prefs.edit().putString(TOKEN, token).apply()
        return token
    }
}

/** What a Linux app's icon on the phone's launcher starts: it opens the app, showing nothing of its own. */
class LinuxAppShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, the process has a plain Application and no runtime, and Android
        // can still start this screen in it: close until the process restarts as itself.
        if (application !is App) {
            finish()
            return
        }
        val app = SystemShortcuts.appOf(this, intent)
        if (app != null) (application as App).runtime.openFromShortcut(app)
        finish()
    }
}
