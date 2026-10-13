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
    val what: String,
) {
    Widget("widget", "a widget"),
    App("app", "an app"),
}

/** A make shortcut typed in the bar: what to make, and what it should do (empty when not said yet). */
internal fun makeShortcut(query: String): Pair<Making, String>? {
    val q = query.trimStart()
    if (!q.startsWith("/")) return null
    val word = q.drop(1).substringBefore(' ').substringBefore('\n')
    val making = Making.entries.firstOrNull { it.word.equals(word, ignoreCase = true) } ?: return null
    return making to q.drop(1 + word.length).trim()
}

/** What Enter does when no app is highlighted: make something, copy a sum's answer, ask the agent, or search the web. */
internal sealed interface EnterAction {
    data class Make(
        val making: Making,
        val description: String,
    ) : EnterAction

    data class Copy(
        val answer: String,
    ) : EnterAction

    data object Ask : EnterAction

    data object Web : EnterAction
}

/**
 * A make shortcut makes it; a sum is answered wherever you are; otherwise the search engine picked in the bar,
 * or the agent with Linux, the web without it.
 */
internal fun enterAction(
    query: String,
    linux: Boolean,
): EnterAction =
    makeShortcut(query)?.let { (making, description) -> EnterAction.Make(making, description) }
        ?: Calculator.evaluate(query)?.let { EnterAction.Copy(Calculator.format(it)) }
        ?: if (linux && LauncherStyle.searchEngine == null) EnterAction.Ask else EnterAction.Web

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
