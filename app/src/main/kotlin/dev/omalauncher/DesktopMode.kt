package dev.omalauncher

import android.content.res.Configuration

/**
 * Whether Samsung DeX is on, from Samsung's own Configuration fields: they aren't in the SDK, so they're
 * read by reflection, and phones without them (any other maker's) are never in it.
 */
fun isDesktopMode(config: Configuration): Boolean =
    runCatching {
        val c = Configuration::class.java
        c.getField("semDesktopModeEnabled").getInt(config) == c.getField("SEM_DESKTOP_MODE_ENABLED").getInt(null)
    }.getOrDefault(false)
