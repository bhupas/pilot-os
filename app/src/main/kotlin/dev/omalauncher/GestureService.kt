package dev.omalauncher

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/**
 * Locks the screen and pulls down notifications for home's gestures: the only way an app may
 * lock the screen. It asks for no events and no window content, so it reads nothing. Builds with
 * the agent's service keep it apart from that one, which turns itself off when agents are done.
 */
class GestureService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    companion object {
        /** The service, while the user has it on. */
        @Volatile internal var instance: AccessibilityService? = null

        /** Locks the phone; without the service on, Android's accessibility settings, to turn it on. */
        fun lock(context: Context) {
            instance?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) ?: askToEnable(context)
        }

        /**
         * Pulls down the notifications: through the service when it's on, otherwise the status
         * bar's own call, which launchers may make with EXPAND_STATUS_BAR.
         */
        @SuppressLint("WrongConstant")
        fun notifications(context: Context) {
            if (instance?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true) return
            runCatching {
                val bar = context.getSystemService("statusbar")
                Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(bar)
            }.onFailure { Log.w("gestures", "cannot pull down notifications", it) }
        }

        private fun askToEnable(context: Context) {
            Toast.makeText(context, "Turn on Pilot OS gestures to lock the screen with a gesture", Toast.LENGTH_LONG).show()
            dev.omalauncher.linux.openAccessibilitySettings(context, GestureService::class.java.name)
        }
    }
}
