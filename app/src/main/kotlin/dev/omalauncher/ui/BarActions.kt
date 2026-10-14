package dev.omalauncher.ui

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.widget.Toast

/** What the bar's "make" shortcuts have an agent make: `/widget` (a tile with its own screen, a tool) or `/app`, then what it should do. */
internal enum class Making(
    val word: String,
    /** Two letters for it, as quick to type as a search command's ([command]). */
    val short: String,
    val what: String,
    /** What the user gets, in the words search and the app list use (ItemKind). */
    val makes: String,
) {
    Widget("widget", "wi", "a widget", "A widget for home that opens as a mini app"),
    App("app", "ap", "an app", "A web app your agent builds, in the app list"),
}

/** Other words for what to make: a mini app is made as a widget, one file with both views. */
private val MAKE_ALIASES = mapOf("mini app" to Making.Widget, "mini-app" to Making.Widget, "miniapp" to Making.Widget, "web app" to Making.App, "webapp" to Making.App)

/** Words that may come before what to make: "/create widget", "/make app", "/new widget". */
private val MAKE_VERBS = setOf("create", "make", "new")

/**
 * A make shortcut typed in the bar (`/create widget`, or just `/widget`): what to make, and what it should do (empty
 * when not said yet). Only "/" makes things, so search itself never offers to.
 */
internal fun makeShortcut(query: String): Pair<Making, String>? {
    val q = query.trimStart()
    if (!q.startsWith("/")) return null
    var rest = q.drop(1)
    var word = rest.takeWhile { !it.isWhitespace() }
    if (word.lowercase() in MAKE_VERBS) {
        rest = rest.drop(word.length).trimStart()
        word = rest.takeWhile { !it.isWhitespace() }
    }
    MAKE_ALIASES.entries.firstOrNull { (alias, _) -> rest.lowercase().let { it == alias || it.startsWith("$alias ") || it.startsWith("$alias\n") } }?.let { (alias, making) ->
        return making to rest.drop(alias.length).trim()
    }
    val making = Making.entries.firstOrNull { it.word.equals(word, ignoreCase = true) || it.short.equals(word, ignoreCase = true) } ?: return null
    return making to rest.drop(word.length).trim()
}

/** The commands "/" lists, as typed: `/wi`, `/ap` (`/create widget` and the like work too). */
internal val Making.command get() = "/$short"

/** The make commands that what's typed after "/" could still become, to tap instead of typing the rest. */
internal fun makeCommands(query: String): List<Making> {
    val typed = query.trimStart().lowercase().replace(Regex("\\s+"), " ")
    if (!typed.startsWith("/")) return emptyList()
    return Making.entries.filter { m ->
        val words = listOf(m.word) + MAKE_ALIASES.filterValues { it == m }.keys
        "/${m.short}".startsWith(typed) || words.any { w -> listOf("/create $w", "/make $w", "/new $w", "/$w").any { it.startsWith(typed) } }
    }
}

/** What a search command looks through: `/co`, `/li` or `/mi` (or `/contacts` and so on), then what to find among them. */
internal enum class SearchScope(
    val word: String,
    /** Two letters for it, quick to type, and what "/" shows. */
    val short: String,
    /** What the command's row says it does. */
    val finds: String,
    /** The results' label. */
    val title: String,
) {
    Contacts("contacts", "co", "Search only your contacts", "Contacts"),
    Linux("linux", "li", "Search only Linux apps", "Linux apps"),
    Mini("mini", "mi", "Search only mini apps", "Mini apps"),
}

/**
 * A search command typed in full (`/linux`, `/linux cl`): what it looks through, and what to find there ("" for
 * everything). A make shortcut wins, so `/mini app …` still makes one.
 */
internal fun searchScope(query: String): Pair<SearchScope, String>? {
    if (makeShortcut(query) != null) return null
    val q = query.trimStart()
    if (!q.startsWith("/")) return null
    val word = q.drop(1).takeWhile { !it.isWhitespace() }
    val scope = SearchScope.entries.firstOrNull { it.word.equals(word, ignoreCase = true) || it.short.equals(word, ignoreCase = true) } ?: return null
    return scope to q.drop(1 + word.length).trim()
}

/** The search commands what's typed after "/" could still become, to tap instead of typing the rest. */
internal fun scopeCommands(query: String): List<SearchScope> {
    val typed = query.trimStart().lowercase()
    if (!typed.startsWith("/") || typed.any(Char::isWhitespace) || searchScope(query) != null) return emptyList()
    return SearchScope.entries.filter { "/${it.short}".startsWith(typed) || "/${it.word}".startsWith(typed) }
}

/** What Enter does when no app is highlighted: make something, copy a sum's answer, ask the agent, or search the web. */
internal sealed interface EnterAction {
    /** Completes a search command (`/l` to `/li `), for what to find to be typed after it. */
    data class Scope(
        val scope: SearchScope,
    ) : EnterAction

    /** In a search command: only what it finds, picked or tapped. */
    data object Stay : EnterAction

    data class Make(
        val making: Making,
        val description: String,
    ) : EnterAction

    data class Copy(
        val answer: String,
    ) : EnterAction

    data object Ask : EnterAction

    data object Web : EnterAction

    /** A web address as typed, [url] with its scheme. */
    data class Open(
        val url: String,
    ) : EnterAction
}

/**
 * A make shortcut makes it (or, while a command is still being typed, the first it could become); a sum is
 * answered wherever you are; otherwise the search engine picked in the bar, or the agent with Linux, the web without it.
 */
internal fun enterAction(
    query: String,
    linux: Boolean,
): EnterAction =
    makeShortcut(query)?.let { (making, description) -> EnterAction.Make(making, description) }
        ?: searchScope(query)?.let { EnterAction.Stay }
        ?: scopeCommands(query).firstOrNull()?.let { EnterAction.Scope(it) }
        ?: makeCommands(query).firstOrNull()?.let { EnterAction.Make(it, "") }
        ?: Calculator.evaluate(query)?.let { EnterAction.Copy(Calculator.format(it)) }
        ?: webAddress(query)?.let { EnterAction.Open(it) }
        ?: if (linux && LauncherStyle.searchEngine == null) EnterAction.Ask else EnterAction.Web

/** "github.com/x" or "https://…" as typed, as a browser's address bar takes it: the URL to open, or null. */
internal fun webAddress(query: String): String? {
    val q = query.trim()
    return when {
        SCHEME.matches(q) -> q
        DOMAIN.matches(q) -> "https://$q"
        else -> null
    }
}

private val SCHEME = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

/** A host with a dot and a letters-only top level (so "1.5" stays a sum), then a port and a path. */
private val DOMAIN = Regex("([a-z0-9-]+\\.)+[a-z]{2,}(:\\d+)?([/?#]\\S*)?", RegexOption.IGNORE_CASE)

/** Opens [url] in the default browser. */
internal fun openWeb(
    context: Context,
    url: String,
) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Log.w("bar", "no app opens $url", it) }
}

/**
 * [query] on the search engine picked in the bar, in the default browser; with none picked, the phone's search
 * app (Google, or what the user set), or a browser on DuckDuckGo if there's none.
 */
internal fun webSearch(
    context: Context,
    query: String,
) {
    val q = query.trim()
    if (q.isEmpty()) return
    LauncherStyle.searchEngine?.let { engine ->
        val page = Intent(Intent.ACTION_VIEW, Uri.parse(engine.url + Uri.encode(q))).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(page) }.isSuccess) return
    }
    val search = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(search) }
        .recoverCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://duckduckgo.com/?q=" + Uri.encode(q))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { Log.w("bar", "no app can search the web", it) }
}

/** Copies [text]; Android 13 and newer say so themselves, older ones get a toast. */
internal fun copyToClipboard(
    context: Context,
    text: String,
) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("answer", text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Copied $text", Toast.LENGTH_SHORT).show()
}
