package dev.omalauncher

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The apps the minimal home lists, by their keys ([dev.omalauncher.ui.AppHit.key]) in the user's order, once they've
 * added, removed or moved one; null until then, when it lists the apps opened most.
 */
class HomeApps(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    var keys by mutableStateOf(prefs.getString(KEY, null)?.split('\n')?.filter { it.isNotBlank() })
        private set

    fun set(list: List<String>) {
        val kept = list.distinct()
        keys = kept
        prefs.edit().putString(KEY, kept.joinToString("\n")).apply()
    }

    private companion object {
        const val KEY = "minimal_home_apps"
    }
}
