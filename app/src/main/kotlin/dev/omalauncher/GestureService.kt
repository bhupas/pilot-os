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
 * the agent's service drop this one and let that service do it ([instance]), for one switch.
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
        /** The service that performs the gestures: this one, or the agent's where the build has it. */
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
            Toast.makeText(context, "Turn on Omalauncher to lock the screen with a gesture", Toast.LENGTH_LONG).show()
            val service = if (BuildConfig.FULL_CONTROL) dev.omalauncher.linux.AndroidBridge.AGENT_SERVICE else GestureService::class.java.name
            dev.omalauncher.linux.openAccessibilitySettings(context, service)
        }
    }
}
