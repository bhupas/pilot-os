package dev.omalauncher

import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.ui.HOME_ROLE_ASKED
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.applySystemBars
import dev.omalauncher.ui.chatSession
import dev.omalauncher.ui.LauncherRoot
import dev.omalauncher.ui.LauncherState
import dev.omalauncher.ui.PromptRequest
import dev.omalauncher.ui.KeyboardScroll
import dev.omalauncher.ui.RightClickAsLongPress
import dev.omalauncher.ui.isEscape
import dev.omalauncher.ui.isEscapeUp
import dev.omalauncher.ui.keysInUse
import dev.omalauncher.ui.keysStartAgain
import dev.omalauncher.ui.movesFocus
import dev.omalauncher.widgets.market.Share

/** The home screen: widgets, pinned apps and the drawer; Linux windows open as their own tasks. */
class MainActivity : ComponentActivity() {
    private val runtime get() = (application as App).runtime
    private val state = LauncherState()

    // In front of whatever screen asked for it (settings, assistants), as from a notification.
    private val openChat = {
        state.closeScreens()
        state.chatOpen = runtime.chatSession()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, the process has a plain Application and no runtime, and Android
        // can still start this screen in it: close until the process restarts as itself.
        if (application !is App) {
            finish()
            return
        }
        applySystemBars(this, Palette.isLight)
        runtime.start()
        runtime.openChat = openChat
        setContent {
            LauncherRoot(runtime, state)
            LaunchedEffect(Palette.isLight) { applySystemBars(this@MainActivity, Palette.isLight) }
        }
        handleDebugExec(intent)
        handleSharedWidget(intent)
        // A recreated activity gets its first intent again: a share or "open the chat" is handled once.
        if (savedInstanceState == null) {
            handleChat(intent)
            handleShare(intent)
            handlePermissions(intent)
        }
        // Asked on arriving at the home screen when the welcome's permissions didn't (skipped
        // with "not now"), and once nothing else is in front.
        lifecycleScope.launch {
            snapshotFlow { runtime.launcherReady }.first { it }
            withResumed { requestHomeRole() }
        }
    }

    /** Asks once to become the default home app, unless the welcome's permissions did; Android shows its own chooser. */
    private fun requestHomeRole() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) return
        val prefs = getSharedPreferences("launcher", MODE_PRIVATE)
        if (prefs.getBoolean(HOME_ROLE_ASKED, false)) return
        prefs.edit().putBoolean(HOME_ROLE_ASKED, true).apply()
        @Suppress("DEPRECATION")
        startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
    }

    /**
     * Debug builds: `adb shell am start -n dev.pilot_os.debug/dev.omalauncher.MainActivity --es exec foot`,
     * or `--es theme kanagawa` to apply a theme.
     */
    private fun handleDebugExec(intent: Intent) {
        if (!BuildConfig.DEBUG) return
        intent.getStringExtra("exec")?.let(runtime::launchApp)
        intent.getStringExtra("theme")?.let { name ->
            lifecycleScope.launch {
                snapshotFlow { runtime.themes.loaded }.first { it }
                runtime.themes.themes.firstOrNull { it.name == name }?.let { runtime.themes.apply(it) }
                    ?: Log.w("debug", "no theme $name")
            }
        }
    }

    /**
     * A widget link (see [Share]): from the camera, a browser, or the store page's "open in Pilot OS" button,
     * which can't keep the link's fragment and passes the data as the `widget` extra instead.
     */
    private fun handleSharedWidget(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val data = intent.data
        val link =
            intent.getStringExtra("widget")
                ?: data?.takeIf { it.host in Share.HOSTS && Share.PATHS.any(it.path.orEmpty()::startsWith) }?.toString()
                ?: return
        state.shared = link
    }

    override fun onResume() {
        super.onResume()
        runtime.wm.focus(null)
        removeStaleWindowTasks()
        // The user may have set or replaced the wallpaper while we were in the background.
        lifecycleScope.launch { runtime.themes.refreshLiveWallpaper() }
    }

    /**
     * Drops Recents cards whose Linux window no longer exists (app exited or process restarted). Asking for the tasks
     * goes through the system for each one, a few ms on the main thread as home comes back: they're listed off it.
     */
    private fun removeStaleWindowTasks() {
        lifecycleScope.launch {
            val windows =
                withContext(Dispatchers.IO) {
                    getSystemService(ActivityManager::class.java).appTasks.mapNotNull { task ->
                        val data = runCatching { task.taskInfo?.baseIntent?.data }.getOrNull() ?: return@mapNotNull null
                        // By its data rather than its class: windows start through aliases too.
                        if (data.scheme == "omarchy" && data.host == "window") task to data.lastPathSegment else null
                    }
                }
            val stale = windows.filter { (_, handle) -> runtime.wm.windowByHandle(handle) == null }.map { it.first }
            // A window that just closed removes its own task meanwhile; finishing it again throws.
            if (stale.isNotEmpty()) withContext(Dispatchers.IO) { stale.forEach { runCatching { it.finishAndRemoveTask() } } }
        }
    }

    /** Pressing Home while already home closes the menu, like other launchers. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        state.close()
        state.closeScreens()
        // Home goes home from the chat too; a notification or share that's for the chat opens it again below.
        state.chatOpen = null
        runtime.widgets.openScreen = null
        state.editing = null
        // A terminal typing full screen goes back into its tile, and its keyboard away with it.
        runtime.terminals.deactivate()
        handleDebugExec(intent)
        handleSharedWidget(intent)
        handleChat(intent)
        handleShare(intent)
        handlePermissions(intent)
    }

    /** An agent asked for a permission (`android allow`): Pilot OS's permissions page, for the user to tap Allow. */
    private fun handlePermissions(intent: Intent) {
        if (intent.getBooleanExtra(OPEN_PERMISSIONS, false)) state.permissionsOpen = true
    }

    companion object {
        /** Extra: open Pilot OS's permissions page (AndroidBridge's `allow`). */
        const val OPEN_PERMISSIONS = "open_permissions"
    }

    /** Something shared to "Ask agent": its text into the chat's draft, its files attached, and the chat open to say what to do. */
    private fun handleShare(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) return
        val chat = runtime.chatSession()
        val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getStringExtra(Intent.EXTRA_TEXT)).distinct().joinToString("\n")
        if (text.isNotBlank()) chat.draft = listOf(chat.draft, text).filter { it.isNotBlank() }.joinToString("\n")
        // The typed getters are Android 13+; these work back to 10.
        @Suppress("DEPRECATION")
        val uris =
            if (intent.action == Intent.ACTION_SEND) {
                listOfNotNull(intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
            } else {
                intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM).orEmpty()
            }
        // The read grant lasts as long as this intent's activity: copy now, off the main thread.
        // Only what the sender grants through a content provider; a file:// path could be any of the launcher's own files.
        val files = uris.filter { it.scheme == android.content.ContentResolver.SCHEME_CONTENT }
        if (files.isNotEmpty()) kotlin.concurrent.thread(name = "share-attach") { files.forEach(chat::attach) }
        runtime.openChat()
    }

    /** From a notification about the chat (a scheduled message started): the chat, on screen. */
    private fun handleChat(intent: Intent) {
        // Also the phone's assist gesture, with Pilot OS as its assistant.
        if (intent.getBooleanExtra(ScheduledAsk.OPEN_CHAT, false) || intent.action == Intent.ACTION_ASSIST) runtime.openChat()
    }

    private val rightClick = RightClickAsLongPress { super.dispatchTouchEvent(it) }

    /** Every touch on home goes down somewhere: an app opened next opens from there. A right-click is a long press. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            LaunchOrigin.touched(window.decorView, event.rawX, event.rawY)
            keysInUse = false
        }
        if (rightClick.onTouch(event)) return true
        return super.dispatchTouchEvent(event)
    }

    private val keyScroll = KeyboardScroll { super.dispatchGenericMotionEvent(it) }

    /** An Esc went down here and hasn't lifted yet. */
    private var escapeDown = false

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (rightClick.onGeneric(event)) return true
        keyScroll.track(event)
        return super.dispatchGenericMotionEvent(event)
    }

    /**
     * Launcher shortcuts (Super+key), then typing into a terminal tile that has the keyboard; Back stays the launcher's.
     * Then a keyboard or a gamepad getting around (KeyFocus.kt): the arrows and Tab move keys' focus, and keys that
     * nothing took scroll what's under the mouse.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) keysInUse = true
        if (event.isMetaPressed && event.action == KeyEvent.ACTION_DOWN && shortcut(event.keyCode)) return true
        if (event.keyCode != KeyEvent.KEYCODE_BACK && runtime.terminals.active != null && runtime.keyboard.handle(event)) return true
        // Nothing in the window has the keys (yet, or since a tap), so an arrow has nowhere to move from: it starts in the
        // open page, folder or app list, or at home's first tile. One a tap opened takes them from behind it too.
        if (movesFocus(event.keyCode) && event.action == KeyEvent.ACTION_DOWN) {
            if (keysStartAgain(window.decorView, state.keysFocused) || !state.keysFocused && state.focusHome()) return true
        }
        // Esc closes what's open, as Back does, when a text field doesn't want it first. Only one that went down here: the
        // lift of Super+Esc, or of an Esc a Linux window closed on, isn't Back.
        if (isEscape(event) && currentFocus?.onCheckIsTextEditor() != true) {
            if (!isEscapeUp(event)) {
                escapeDown = true
            } else if (escapeDown) {
                escapeDown = false
                onBackPressedDispatcher.onBackPressed()
            }
            return true
        }
        // Page Up and Down, or an arrow with nothing further that way to move to, scroll instead.
        return super.dispatchKeyEvent(event) || keyScroll.onKey(event, window.decorView)
    }

    /** Widgets only refresh while the home screen is visible. */
    override fun onStart() {
        super.onStart()
        runtime.widgets.homeStarted()
        runtime.screenStarted()
    }

    override fun onRestart() {
        super.onRestart()
        state.arrived()
    }

    override fun onDestroy() {
        // Runtime outlives this activity: it mustn't keep it. Only if still ours; a replacing home may have set its own.
        if (application is App && runtime.openChat === openChat) runtime.openChat = {}
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        state.closeNow()
        // Left with a terminal typing full screen: back in its tile, so home doesn't come back with its keyboard up.
        runtime.terminals.deactivate()
        // An app was just opened from home: it moves to the front of the strip now, out of sight.
        runtime.usage.settle()
        runtime.widgets.homeStopped()
        runtime.screenStopped()
    }

    private fun shortcut(keyCode: Int): Boolean {
        when (keyCode) {
            // Lets go of the terminal tile that has the keys, as Back does, where Esc itself is the terminal's.
            KeyEvent.KEYCODE_ESCAPE -> if (runtime.terminals.active != null) runtime.terminals.deactivate() else return false
            // Super+T and Super+D too: Android keeps Omarchy's Super+Enter (Home) and Super+Space (the Assistant on a
            // Pixel) for itself on some phones; those stay for the ones that pass them on.
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_T -> runtime.terminal(null, "Terminal")
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_D -> state.toggle()
            KeyEvent.KEYCODE_A -> state.promptRequest = PromptRequest.Type
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> state.requestedPage = keyCode - KeyEvent.KEYCODE_1
            else -> return false
        }
        return true
    }
}
