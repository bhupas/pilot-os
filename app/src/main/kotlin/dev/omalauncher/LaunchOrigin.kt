package dev.omalauncher

import android.app.ActivityOptions
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import java.lang.ref.WeakReference

/**
 * Where the last touch on home went down, so an app opens out of it, as stock launchers open apps from their icons:
 * MainActivity records every touch, and whatever starts an app (an Android app, a Linux window, a web app) asks
 * for [options].
 */
object LaunchOrigin {
    private var view: WeakReference<View>? = null
    private var x = 0
    private var y = 0

    /** A touch went down at ([rawX], [rawY]) on home, whose window is [root]. */
    fun touched(
        root: View,
        rawX: Float,
        rawY: Float,
    ) {
        view = WeakReference(root)
        x = rawX.toInt()
        y = rawY.toInt()
    }

    /** About an icon's size around the touch, for apps that want to know where they were opened from. */
    fun bounds(): Rect? {
        val half = half() ?: return null
        return Rect(x - half, y - half, x + half, y + half)
    }

    /** The app's window growing out of the touch; null before any touch (then Android's own animation plays). */
    fun options(): Bundle? {
        val root = view?.get() ?: return null
        val half = half() ?: return null
        return ActivityOptions.makeScaleUpAnimation(root, x - half, y - half, half * 2, half * 2).toBundle()
    }

    private fun half() = view?.get()?.let { (24 * it.resources.displayMetrics.density).toInt() }
}
