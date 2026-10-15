package dev.omalauncher

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject

/**
 * A folder in the app list, as One UI's drawer has them: its name, its apps (any kind) by their list key, as put in,
 * and the icon picked for it (one of [FOLDER_ICONS]; null for the one its name suggests, [shownIcon]).
 */
data class AppFolder(
    val name: String,
    val apps: List<String>,
    val icon: String? = null,
) {
    /** The icon it shows: the one picked, or the one for what it's called ("Games", "Music"), or a folder. */
    val shownIcon get() = icon ?: name.lowercase().let { ICON_FOR_NAME[it] ?: it.takeIf { it in FOLDER_ICONS } } ?: "folder"
}

/** The icons a folder can have, as the launcher's own glyphs (Icons): saved by these ids, so never rename one. */
val FOLDER_ICONS =
    listOf(
        "folder", "apps", "games", "money", "music", "video", "social", "messages", "internet", "shopping", "food", "travel",
        "health", "photos", "work", "docs", "calendar", "tools", "settings", "ai", "code", "security", "star", "home", "phone", "book",
    )

/** Folder names (as sorting names them, [autoFolder]) whose icon isn't simply the one of that name. */
private val ICON_FOR_NAME = mapOf("productivity" to "work", "news" to "docs", "messaging" to "messages")

/** The app list's folders. Every change is a new value: the edits below are plain functions, so they're tested on the JVM. */
data class FolderData(
    val folders: List<AppFolder> = emptyList(),
) {
    /** The folder named [name], whatever its case. */
    fun named(name: String) = folders.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    fun folderOf(key: String) = folders.firstOrNull { key in it.apps }

    /** [keys] into the folder named [name] (made at the end if there's none), out of any other. */
    fun add(
        keys: List<String>,
        name: String,
    ): FolderData {
        val n = name.trim()
        if (n.isEmpty() || keys.isEmpty()) return this
        val target = named(n)?.name ?: n
        val moved = folders.map { f -> if (f.name == target) f else f.copy(apps = f.apps - keys.toSet()) }
        val into = moved.firstOrNull { it.name == target }
        val folders =
            if (into == null) {
                moved + AppFolder(target, keys.distinct())
            } else {
                moved.map { if (it === into) it.copy(apps = (it.apps + keys).distinct()) else it }
            }
        return FolderData(folders.filter { it.apps.isNotEmpty() })
    }

    /** [keys] out of their folders, back in the list. Emptied folders go. */
    fun remove(keys: List<String>) = FolderData(folders.map { it.copy(apps = it.apps - keys.toSet()) }.filter { it.apps.isNotEmpty() })

    /** [old] called [new]; into the folder already called that, if there is one. */
    fun rename(
        old: String,
        new: String,
    ): FolderData {
        val from = named(old) ?: return this
        val to = new.trim()
        if (to.isEmpty() || to == from.name) return this
        val existing = named(to)
        if (existing == null || existing == from) return copy(folders = folders.map { if (it == from) it.copy(name = to) else it })
        return FolderData(folders.filter { it != from }.map { if (it == existing) it.copy(apps = (it.apps + from.apps).distinct()) else it })
    }

    /** The folder [name] gone, its apps back in the list. */
    fun delete(name: String) = FolderData(folders.filter { it != named(name) })

    /** The folder [name] shown as [icon] (one of [FOLDER_ICONS]), or (null) as its name suggests again. */
    fun withIcon(
        name: String,
        icon: String?,
    ): FolderData {
        val f = named(name) ?: return this
        return FolderData(folders.map { if (it == f) it.copy(icon = icon?.takeIf { it in FOLDER_ICONS }) else it })
    }

    /**
     * [apps] (each app's key and what [autoFolder] says it is, or null) filed, once, when the user asks: an app in no
     * folder goes into the folder of that name, a new one only once two apps would be in it. Apps in folders stay put.
     */
    fun autoSorted(apps: List<Pair<String, String?>>): FolderData {
        val placed = folders.flatMapTo(HashSet()) { it.apps }
        val pending = apps.filter { (key, folder) -> folder != null && key !in placed }.groupBy({ it.second!! }, { it.first })
        var result = this
        for ((name, keys) in pending) if (named(name) != null || keys.size >= 2) result = result.add(keys, name)
        return result
    }
}

/**
 * The app list's folders, holding apps of every kind (Android's, Linux's, web apps, mini apps) by their list key
 * (`AppHit.key`). Made by hand from an app's menu, by an agent (`android folder`), or by [sort].
 */
class AppFolders(
    context: Context,
) {
    private val store = FolderStore(context)

    var folders by mutableStateOf(store.read().folders)
        private set

    private fun edit(change: (FolderData) -> FolderData) {
        val data = change(store.read())
        store.write(data)
        folders = data.folders
    }

    /** The folder holding the app with list key [key]. */
    fun folderOf(key: String) = folders.firstOrNull { key in it.apps }

    /** The apps into the folder called [name], made if there's none; out of any other. */
    fun add(
        keys: List<String>,
        name: String,
    ) = edit { it.add(keys, name) }

    /** The apps back in the list. */
    fun remove(keys: List<String>) = edit { it.remove(keys) }

    fun rename(
        old: String,
        new: String,
    ) = edit { it.rename(old, new) }

    /** The folder gone, its apps back in the list. */
    fun delete(name: String) = edit { it.delete(name) }

    /** The folder shown as one of [FOLDER_ICONS], or (null) as its name suggests. */
    fun setIcon(
        name: String,
        icon: String?,
    ) = edit { it.withIcon(name, icon) }

    /** Files [apps] (list key, what [autoFolder] says) that are in no folder; those in folders stay. Returns how many. */
    fun sort(apps: List<Pair<String, String?>>): Int {
        val before = folders.sumOf { it.apps.size }
        edit { it.autoSorted(apps) }
        return folders.sumOf { it.apps.size } - before
    }
}

/**
 * Where [FolderData] is kept: `{"v": 1, "data": {"folders": [{"name", "apps", "icon"?}]}}` in the "apps" preferences.
 * "icon" came later and is optional, so version 1 reads with or without it.
 */
internal class FolderStore(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("apps", Context.MODE_PRIVATE)

    fun read(): FolderData {
        val obj = Versioned.read(prefs.getString(KEY, null), VERSION) as? JSONObject ?: return FolderData()
        val folders =
            obj.optJSONArray("folders")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val f = a.optJSONObject(i) ?: return@mapNotNull null
                    val name = f.optString("name").takeIf(String::isNotBlank) ?: return@mapNotNull null
                    AppFolder(name, f.optJSONArray("apps").strings(), f.optString("icon").takeIf(String::isNotBlank))
                }
            }.orEmpty()
        return FolderData(folders)
    }

    fun write(data: FolderData) {
        val folders = JSONArray(data.folders.map { JSONObject().put("name", it.name).put("apps", JSONArray(it.apps)).putOpt("icon", it.icon) })
        prefs.edit().putString(KEY, Versioned.write(VERSION, JSONObject().put("folders", folders))).apply()
    }

    private fun JSONArray?.strings() = this?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotEmpty) } }.orEmpty()

    private companion object {
        const val KEY = "folders"
        const val VERSION = 1
    }
}

/**
 * What an app is, as a folder would be named ("Money", "Games"): what search finds it by, and a new folder's name to
 * start from. Words in its name or package first (they say more than a Play category: a bank declares none, ChatGPT says
 * "productivity"), then its Play category, then Tools for the phone's own; null when nothing says.
 */
internal fun autoFolder(
    label: String,
    pkg: String,
    category: Int,
    system: Boolean,
): String? {
    val words = "$label $pkg".lowercase()
    FOLDER_WORDS.firstOrNull { (_, pattern) -> pattern.containsMatchIn(words) }?.let { return it.first }
    return when (category) {
        ApplicationInfo.CATEGORY_GAME -> "Games"
        ApplicationInfo.CATEGORY_AUDIO -> "Music"
        ApplicationInfo.CATEGORY_VIDEO -> "Video"
        ApplicationInfo.CATEGORY_IMAGE -> "Photos"
        ApplicationInfo.CATEGORY_SOCIAL -> "Social"
        ApplicationInfo.CATEGORY_NEWS -> "News"
        ApplicationInfo.CATEGORY_MAPS -> "Travel"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Productivity"
        ApplicationInfo.CATEGORY_ACCESSIBILITY -> "Tools"
        else -> if (system) "Tools" else null
    }
}

/** Words that say what an app is for, first match wins: the specific before the broad ("YouTube Music" is music). */
private val FOLDER_WORDS: List<Pair<String, Regex>> =
    listOf(
        "AI" to "chatgpt|openai|claude|anthropic|gemini|copilot|perplexity|grok|deepseek|mistral|\\bpoe\\b",
        "Money" to "bank|paypal|mobilepay|vipps|swish|venmo|revolut|\\bwise\\b|wallet|finance|crypto|coinbase|binance|invest|stocks|trading|\\bpay\\b|\\.pay|samsungpay|spay",
        "Music" to "music|spotify|soundcloud|tidal|deezer|shazam|podcast|audible|\\bradio\\b",
        "Video" to "youtube|netflix|primevideo|disney|\\bhbo|twitch|\\bvlc\\b|mxplayer|plex|jellyfin|kodi|viaplay|crunchyroll|\\bvideo",
        "Social" to "whatsapp|messenger|telegram|signal|discord|slack|instagram|facebook|twitter|snapchat|tiktok|reddit|threads|mastodon|bluesky|linkedin|wechat|viber|messag|\\bsms\\b|xingin|rednote",
        "Internet" to "chrome|browser|firefox|\\bedge\\b|\\.emmx|brave|opera|duckduckgo|vivaldi|torbrowser",
        "Shopping" to "shop|amazon|ebay|temu|shein|aliexpress|zalando|ikea|etsy|vinted|lidl|netto|\\bcoop\\b|rema1000",
        "Food" to "wolt|foodora|ubereats|deliveroo|justeat|doordash|toogoodtogo|recipe|mcdonald|starbucks",
        "Travel" to "maps|\\buber\\b|\\bbolt\\b|lyft|transit|rejseplan|\\bdsb\\b|airline|flight|ryanair|booking|airbnb|travel|waze|citymapper",
        "Health" to "health|fitness|fitbit|strava|workout|meditat|headspace|\\bsleep",
        "Photos" to "camera|gallery|photo|snapseed|lightroom|picsart",
        "Productivity" to "mail|outlook|calendar|notes|\\bdocs\\b|sheets|slides|office|\\bword\\b|excel|drive|dropbox|onedrive|notion|todo|evernote|obsidian|zoom|\\bmeet\\b|\\bteams\\b",
        "Tools" to "calculator|\\bclock\\b|myfiles|\\bfiles\\b|weather|compass|recorder|scanner|translate|vpn|authenticator|bitwarden|password|\\bsettings\\b",
    ).map { (name, words) -> name to Regex(words) }
