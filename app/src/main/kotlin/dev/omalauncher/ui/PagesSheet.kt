package dev.omalauncher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.AppWidgetItem
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem

/**
 * Home's pages, from the long press menu, as One UI's page editor has them: each page with what's on it and a way to
 * remove it, and adding one at the end. Pages normally come and go with what's on them; adding one keeps that many
 * (settings › home screen › pages), so the new page stays while it's empty.
 */
@Composable
internal fun PagesSheet(
    runtime: Runtime,
    state: LauncherState,
    onDismiss: () -> Unit,
) {
    val engine = runtime.widgets
    val fixed = LauncherStyle.pageCount
    val pages = shownPages(engine)
    var removing by remember { mutableStateOf<Int?>(null) }
    TileSheet("Home pages", if (fixed > 0) "${pages.size} pages" else "Pages come and go with what's on them", onDismiss) {
        pages.forEachIndexed { i, page ->
            val items = engine.itemsOn(page)
            // A tap goes to the page; the bin at the end takes it away (home always keeps one).
            PageRow(
                "Page ${i + 1}",
                describe(items),
                onOpen = {
                    state.requestedPage = i
                    onDismiss()
                },
                onRemove = if (pages.size > 1) ({ if (items.isEmpty()) remove(runtime, pages, page) else removing = page }) else null,
            )
        }
        Spacer(Modifier.height(4.dp))
        SheetRow(Icons.Plus, "Add a page") {
            runtime.themes.setPageCount(pages.size + 1)
            state.requestedPage = pages.size
            onDismiss()
        }
        if (fixed > 0) {
            SheetRow(Icons.Copy, "Pages come and go with what's on them") { runtime.themes.setPageCount(0) }
        }
    }
    removing?.let { page ->
        val items = engine.itemsOn(page)
        ConfirmDialog(
            "Remove page ${pages.indexOf(page) + 1}?",
            "${describe(items)} leave home. Widgets stay in Widgets, to add back.",
            "remove",
            onDismiss = { removing = null },
        ) {
            removing = null
            remove(runtime, pages, page)
        }
    }
}

/** A page in the sheet: its number and what's on it, and a quiet × to remove it (one with tiles asks first). */
@Composable
private fun PageRow(
    title: String,
    detail: String,
    onOpen: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().clip(LauncherStyle.shape(16.dp)).clickable(onClick = onOpen).padding(start = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(Icons.Apps)
        Column(Modifier.weight(1f)) {
            BasicText(title, style = Mono.copy(fontSize = TextSize.Item))
            BasicText(detail, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onRemove != null) IconButton(Icons.Close, "Remove $title", tint = Palette.muted, onClick = onRemove)
    }
}

/** What's on a page, in a few words: "Weather, Today and 2 more", or "Empty". */
private fun describe(items: List<HomeItem>): String {
    val names =
        items.map {
            when (it) {
                is WidgetItem -> sentenceCase(it.spec.name)
                is Shortcut -> it.label
                is Folder -> "a folder"
                is AppWidgetItem -> "an Android widget"
            }
        }
    return when {
        names.isEmpty() -> "Empty"
        names.size <= 2 -> names.joinToString(" and ")
        else -> "${names.take(2).joinToString(", ")} and ${names.size - 2} more"
    }
}

/** Takes [page]'s tiles off home and moves every later page's down by one, so no gap is left; one page fewer if set. */
private fun remove(
    runtime: Runtime,
    pages: List<Int>,
    page: Int,
) {
    val engine = runtime.widgets
    engine.itemsOn(page).forEach(engine::removeFromHome)
    for (later in pages.filter { it > page }) engine.itemsOn(later).forEach { engine.moveToPage(it, later - 1) }
    if (LauncherStyle.pageCount > 0) runtime.themes.setPageCount((LauncherStyle.pageCount - 1).coerceAtLeast(1))
}

/** The pages home shows (see Home), by number: a set number of them, or the ones that hold something. */
internal fun shownPages(engine: dev.omalauncher.widgets.WidgetEngine): List<Int> {
    val fixed = LauncherStyle.pageCount
    return if (fixed > 0) (1..maxOf(fixed, engine.pages.max())).toList() else engine.pages
}
