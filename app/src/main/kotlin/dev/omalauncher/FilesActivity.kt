package dev.omalauncher

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.ui.FilesScreen
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.applySystemBars

/** The Files app for the Linux file system: its own task and Recents card, opened from the drawer or `pilot-files` in a terminal. */
class FilesActivity : ComponentActivity() {
    /** A right-click opens a file's menu, as a long press does; Esc goes back. Desktop use, in DeX or on a tablet. */
    private val rightClick = dev.omalauncher.ui.RightClickAsLongPress { super.dispatchTouchEvent(it) }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean = rightClick.onTouch(event) || super.dispatchTouchEvent(event)

    private val keyScroll = dev.omalauncher.ui.KeyboardScroll { super.dispatchGenericMotionEvent(it) }

    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        if (rightClick.onGeneric(event)) return true
        keyScroll.track(event)
        return super.dispatchGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (keyScroll.onKey(event, window.decorView)) return true
        if (dev.omalauncher.ui.isEscape(event) && currentFocus?.onCheckIsTextEditor() != true) {
            if (dev.omalauncher.ui.isEscapeUp(event)) onBackPressedDispatcher.onBackPressed()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private val runtime get() = (application as App).runtime
    private var startPath by mutableStateOf(DEFAULT_PATH)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, the process has a plain Application and no runtime, and Android
        // can still start this screen in it: close until the process restarts as itself.
        if (application !is App) {
            finish()
            return
        }
        // Files shows the Linux file system; without Linux (e.g. a Recents card from before it was removed) there's nothing to show.
        if (!runtime.bootstrap.wanted) {
            finishAndRemoveTask()
            return
        }
        startPath = intent.getStringExtra(EXTRA_PATH) ?: DEFAULT_PATH
        applySystemBars(this, Palette.isLight)
        setContent {
            LaunchedEffect(Palette.isLight) { applySystemBars(this@FilesActivity, Palette.isLight) }
            FilesScreen(runtime, startPath, onExit = { moveTaskToBack(true) })
        }
    }

    /** Opened again with a path (e.g. `pilot-files ~/Downloads`): jump there. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_PATH)?.let { startPath = it }
    }

    companion object {
        const val EXTRA_PATH = "path"
        const val DEFAULT_PATH = "/root"
    }
}
