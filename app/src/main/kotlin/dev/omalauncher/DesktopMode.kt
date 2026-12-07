package dev.omalauncher

import android.content.res.Configuration
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Whether Samsung DeX is on, from Samsung's own Configuration fields: they aren't in the SDK, so they're
 * read by reflection, and phones without them (any other maker's) are never in it.
 */
fun isDesktopMode(config: Configuration): Boolean =
    runCatching {
        val c = Configuration::class.java
        c.getField("semDesktopModeEnabled").getInt(config) == c.getField("SEM_DESKTOP_MODE_ENABLED").getInt(null)
    }.getOrDefault(false)

/**
 * The scale Linux apps draw at on a screen of [density]: wl_output scales are integers, so on a phone the density
 * rounds up (2.625 -> 3), and Linux apps are never smaller than Android's own UI, which touch needs. On a monitor
 * with a mouse ([desktop]) touch-sized apps waste the screen: it rounds to the nearest, halves down (DeX's usual 1.5
 * is 1, as on a desktop at that size), so Linux apps lay out like a PC's.
 */
fun linuxScale(
    density: Float,
    desktop: Boolean,
): Int = (if (desktop) floor(density + 0.4f) else ceil(density)).toInt().coerceIn(1, 4)
