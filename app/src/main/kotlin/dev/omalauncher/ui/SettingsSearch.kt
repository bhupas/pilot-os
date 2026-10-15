package dev.omalauncher.ui

/**
 * A row of the launcher's settings that "Search settings" finds: its [title] as the row shows it, the [page] it's on
 * (null for the permissions screen, which is a row of the top page), and other [words] people may look for it by.
 */
internal class SettingEntry(
    val title: String,
    val page: SettingsPage?,
    val words: List<String> = emptyList(),
)

/** Every row of settings' pages. Keep in step with [SettingsScreen]'s rows: a row missing here can't be searched for. */
internal val SETTING_ENTRIES =
    listOf(
        SettingEntry("Home style", SettingsPage.Home, listOf("layout", "minimal", "pages", "bar", "clock")),
        SettingEntry("Widget Store", SettingsPage.Making, listOf("widgets", "add", "store", "tiles")),
        SettingEntry("Pages", SettingsPage.Home, listOf("screens", "home pages")),
        SettingEntry("Status bar", SettingsPage.Home, listOf("notifications", "battery", "time")),
        SettingEntry("Glance card above search", SettingsPage.Glance, listOf("at a glance", "calendar", "weather", "card", "world clock")),
        SettingEntry("Search shortcuts", SettingsPage.Search, listOf("search in apps", "youtube", "maps", "commands", "web")),
        SettingEntry("App list style", SettingsPage.AppList, listOf("text", "icons", "grid", "drawer", "all apps")),
        SettingEntry("Open single match", SettingsPage.AppList, listOf("search", "launch", "automatically")),
        SettingEntry("Hidden apps", SettingsPage.AppList, listOf("hide", "unhide", "show apps")),
        SettingEntry("Wallpaper and themes", SettingsPage.Style, listOf("theme", "colors", "background", "dark", "light", "font", "text size", "terminal")),
        SettingEntry("Icon pack", SettingsPage.Style, listOf("icons")),
        SettingEntry("Monochrome icons", SettingsPage.Style, listOf("themed icons", "icons")),
        SettingEntry("Dim wallpaper", SettingsPage.Style, listOf("darker", "background")),
        SettingEntry("Transparency", SettingsPage.Style, listOf("app list", "see-through")),
        SettingEntry("Blur", SettingsPage.Style, listOf("app list")),
        SettingEntry("Swipe down", SettingsPage.Gestures, listOf("gesture", "notifications")),
        SettingEntry("Double tap", SettingsPage.Gestures, listOf("gesture", "lock screen")),
        SettingEntry("Long press", SettingsPage.Gestures, listOf("gesture", "hold", "menu")),
        SettingEntry("Haptic feedback", SettingsPage.Gestures, listOf("haptics", "vibration", "vibrate", "feel", "touch feedback")),
        SettingEntry("Make a widget", SettingsPage.Making, listOf("new", "create", "agent", "assistant")),
        SettingEntry("Make an app", SettingsPage.Making, listOf("new", "create", "agent", "assistant")),
        SettingEntry("Linux apps", SettingsPage.Making, listOf("packages", "install", "arch", "aur", "pacman", "store")),
        SettingEntry("Assistants and search", SettingsPage.Making, listOf("agent", "assistant", "ai", "claude", "codex", "gemini", "search engine")),
        SettingEntry("Your phone's assistant", SettingsPage.Making, listOf("assistant", "digital assistant", "default", "gesture", "power button", "hold home")),
        SettingEntry("System updates", SettingsPage.Linux, listOf("update", "upgrade", "pacman")),
        SettingEntry("Linux", SettingsPage.Linux, listOf("arch", "terminal", "install", "remove")),
        SettingEntry("Permissions", null, listOf("microphone", "contacts", "notifications", "accessibility", "phone control", "calendar")),
        SettingEntry("Licenses", SettingsPage.About, listOf("open source")),
        SettingEntry("Version", SettingsPage.About, listOf("about", "build")),
    )

/**
 * The settings rows [query] names, best first: those whose title starts with it, then those whose title has it, then
 * those it names by another word or by their page's name ("gestures" finds the gestures).
 */
internal fun searchSettingEntries(query: String): List<SettingEntry> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return emptyList()
    fun rank(e: SettingEntry): Int? {
        val title = e.title.lowercase()
        return when {
            title.startsWith(q) -> 0
            q in title -> 1
            e.words.any { it.startsWith(q) || (q.length >= 3 && q in it) } -> 2
            e.page?.title?.startsWith(q) == true -> 3
            else -> null
        }
    }
    return SETTING_ENTRIES.mapNotNull { e -> rank(e)?.let { e to it } }.sortedBy { it.second }.map { it.first }
}
