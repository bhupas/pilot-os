package dev.omalauncher.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import java.io.File

/** What the chat's agent remembers about the user: Claude Code reads ~/.claude/CLAUDE.md at the start of every chat. */
internal fun memoryFile(runtime: Runtime) = File(runtime.proot.home, ".claude/CLAUDE.md")

/** Tells the agent where its memory is, so "remember that…" lands where the Memory page shows it. */
internal const val MEMORY_PROMPT =
    "To remember something about the user across chats, add it as one line starting with \"- \" to ~/.claude/CLAUDE.md; " +
        "it is read at the start of every chat, and the user sees and edits those lines in the launcher."

/** The remembered things: the file's "- " lines. */
internal fun memoryEntries(text: String) = text.lines().filter { it.startsWith("- ") }.map { it.removePrefix("- ").trim() }

/**
 * [text] with the entry [old] changed to [new]: added at the end when [old] is null, taken out when [new] is null.
 * Every other line stays as it was, so what the agent or the user wrote there by hand survives.
 */
internal fun withMemory(
    text: String,
    old: String?,
    new: String?,
): String {
    val lines = text.trimEnd().lines().map { it.trimEnd('\r') }.filter { text.isNotBlank() }.toMutableList()
    // Matched as [memoryEntries] reads them, so stray spaces don't make an entry impossible to change.
    val at = old?.let { o -> lines.indexOfFirst { it.startsWith("- ") && it.removePrefix("- ").trim() == o } } ?: -1
    when {
        at >= 0 && new == null -> lines.removeAt(at)
        at >= 0 -> lines[at] = "- $new"
        new != null -> {
            if (lines.isEmpty()) lines += listOf("# About me", "", "Things to remember across chats:", "")
            lines += "- $new"
        }
    }
    return lines.joinToString("\n") + "\n"
}

/** The Memory page: each remembered thing opens to change or delete it, and a button adds one. */
@Composable
internal fun MemoryPage(
    runtime: Runtime,
    agentName: String,
) {
    val file = remember(runtime) { memoryFile(runtime) }
    var text by remember { mutableStateOf(runCatching { file.readText() }.getOrDefault("")) }
    // The entry being edited; "" for a new one.
    var editing by remember { mutableStateOf<String?>(null) }

    fun change(
        old: String?,
        new: String?,
    ) {
        // Read again: the agent may have remembered something since the page opened.
        val now = runCatching { file.readText() }.getOrDefault(text)
        text = withMemory(now, old, new?.trim()?.replace('\n', ' ')?.takeIf { it.isNotEmpty() })
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(text)
        }
    }
    Group(
        "remembered",
        *(
            memoryEntries(text).map { entry ->
                @Composable {
                    // As the card's other rows, with an icon, so the hairlines between them line up.
                    Row(
                        Modifier.fillMaxWidth().clickable { editing = entry }.padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RowIcon(Icons.TextFile)
                        BasicText(entry, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
                    }
                }
            } + listOf<@Composable () -> Unit>({ NavRow(Icons.Plus, "remember something", "or tell $agentName \"remember that…\" in the chat") { editing = "" } })
        ).toTypedArray(),
    )
    BasicText(
        "$agentName reads these at the start of every chat.",
        Modifier.padding(start = 4.dp, top = 12.dp, end = 4.dp),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
    )
    editing?.let { entry ->
        MemoryEditor(
            entry,
            onSave = {
                change(entry.ifEmpty { null }, it)
                editing = null
            },
            onDelete = if (entry.isEmpty()) null else ({ change(entry, null); editing = null }),
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun MemoryEditor(
    entry: String,
    onSave: (String) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(entry) }
    ChatDialog(
        if (entry.isEmpty()) "Remember something" else "Edit memory",
        onDismiss,
        buttons = {
            // Not sharing the width, so three fit a phone.
            onDelete?.let { TextButton("forget", Palette.red, onClick = it) }
            TextButton("cancel", Palette.muted, Modifier.weight(1f), onDismiss)
            TextButton("save", if (text.isNotBlank()) Palette.accent else Palette.muted, Modifier.weight(1f)) { if (text.isNotBlank()) onSave(text) }
        },
    ) {
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().frame(1.dp, Palette.border, Palette.surface, radius = 16.dp).padding(14.dp),
            minLines = 2,
            maxLines = 5,
            textStyle = Mono.copy(fontSize = TextSize.Item, color = Palette.foreground),
            cursorBrush = SolidColor(Palette.accent),
            decorationBox = { inner ->
                if (text.isEmpty()) BasicText("For example: I'm vegetarian, my partner is Sam", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Item))
                inner()
            },
        )
    }
}
