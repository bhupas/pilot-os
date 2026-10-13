package dev.omalauncher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.Stage

/**
 * Linux setup on home while it runs, above every page: which step of how many, the bar, what's happening right now and
 * the latest of setup's own lines; when it stops, why, and a way to try again. A tap opens the full progress
 * ([onOpen]). Nothing once Linux is installed, or before an install was started.
 */
@Composable
internal fun SetupCard(
    runtime: Runtime,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by runtime.bootstrap.state.collectAsState()
    val working = state as? LinuxState.Installing
    val failed = state as? LinuxState.Failed
    if (working == null && failed == null) return
    val agents = runtime.bootstrap.chosenAgents
    val stages = Stage.entries.filter { it != Stage.Agents || agents.isNotEmpty() }
    val current = working?.stage ?: failed!!.stage
    val index = stages.indexOf(current).coerceAtLeast(0)
    val stage = sentenceCase(if (current == Stage.Agents) "installing ${agents.joinToString { it.name }}" else current.label)
    val log = (working?.log ?: failed?.log).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(Palette.surface)
            .clickable(onClick = onOpen)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (failed != null) Palette.red.copy(alpha = 0.2f) else Palette.tonal), contentAlignment = Alignment.Center) {
                Image(if (agents.isEmpty()) Icons.Terminal else Icons.Agent, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(if (failed != null) Palette.red else Palette.foreground))
            }
            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                BasicText(
                    when {
                        failed != null -> "Setup stopped"
                        agents.isEmpty() -> "Setting up Linux"
                        else -> "Setting up your AI assistant"
                    },
                    style = Mono.copy(fontSize = TextSize.Item, fontWeight = FontWeight.SemiBold, color = if (failed != null) Palette.red else Palette.foreground),
                )
                BasicText("Step ${index + 1} of ${stages.size} · $stage", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        StepBar(stages.size, index, working?.progress, failed != null)
        if (failed != null) {
            BasicText(failed.message, style = Mono.copy(fontSize = TextSize.Small), maxLines = 3, overflow = TextOverflow.Ellipsis)
        } else {
            // What within the step ("312 of 830 MB · about 2 min left"), when it says more than the step's name.
            working?.step?.takeUnless { it.equals(stage, ignoreCase = true) || it.isBlank() }?.let {
                BasicText(it, style = Mono.copy(fontSize = TextSize.Small), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        // The latest of setup's own output: what it's doing this very moment, or what it said before it stopped.
        if (log.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Palette.background.copy(alpha = 0.5f)).padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                for (line in log.takeLast(if (failed != null) 4 else 2)) {
                    BasicText(line, style = Code.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (failed != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionButton("Try again", Palette.accent) { runtime.retryLinux() }
                ActionButton("Details", Palette.muted, onOpen)
            }
        }
    }
}
