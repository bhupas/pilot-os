package dev.omalauncher.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime

/** Settings › hidden apps: what was hidden from the drawer and the bar, each one tap from coming back. */
@Composable
fun HiddenAppsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val catalog = runtime.androidApps
    val others = runtime.hiddenApps.all
    OverlayPanel("hidden apps", onDismiss) {
        if (catalog.hidden.isEmpty() && others.isEmpty()) {
            // An empty state (../docs/DESIGN_SYSTEM.md): centered, muted, one sentence.
            Box(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 48.dp), contentAlignment = Alignment.Center) {
                BasicText(
                    "No hidden apps. Long-press an app in the app list and pick Hide to keep it out of the list and search.",
                    style = Mono.copy(color = Palette.muted, textAlign = TextAlign.Center),
                )
            }
            return@OverlayPanel
        }
        // On one grouped card, as settings' lists.
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            BasicText(
                "They stay out of the app list and search. Show one to bring it back.",
                Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
            @Composable
            fun HiddenRow(
                name: String,
                onShow: () -> Unit,
            ) = Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(name, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
                ActionButton("show", Palette.accent, onShow)
            }
            // Android's, then Linux's and the launcher's.
            GroupCard(
                *(
                    catalog.hidden.map { app -> @Composable { HiddenRow(app.label) { catalog.unhide(app) } } } +
                        others.toList().sortedBy { it.second.lowercase() }.map { (key, name) -> @Composable { HiddenRow(name) { runtime.hiddenApps.show(key) } } }
                ).toTypedArray(),
            )
        }
    }
}
