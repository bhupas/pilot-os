package dev.omalauncher

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf

/**
 * Linux and launcher apps hidden from the app list and search, by their key with their name for settings › hidden apps
 * to show (Android's are [AndroidAppCatalog.hidden]).
 */
class HiddenApps(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /** Key -> name. */
    val all = mutableStateMapOf<String, String>()

    init {
        prefs.getStringSet(HIDDEN, null).orEmpty().forEach { all[it.substringBefore('\t')] = it.substringAfter('\t') }
    }

    fun hide(
        key: String,
        name: String,
    ) {
        all[key] = name
        save()
    }

    fun show(key: String) {
        all.remove(key)
        save()
    }

    private fun save() = prefs.edit().putStringSet(HIDDEN, all.map { (key, name) -> "$key\t$name" }.toSet()).apply()

    private companion object {
        const val HIDDEN = "hidden_apps"
    }
}
