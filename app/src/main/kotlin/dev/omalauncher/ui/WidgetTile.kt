package dev.omalauncher.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import dev.omalauncher.widgets.WidgetEngine
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.render.WidgetContent
import dev.omalauncher.widgets.render.WidgetScreen
import androidx.compose.foundation.layout.fillMaxWidth
import dev.omalauncher.widgets.runtime.WidgetInstance

@Composable
internal fun WidgetTile(
    spec: WidgetSpec,
    instance: WidgetInstance?,
    cells: Pair<Int, Int>?,
    focused: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
    needs: List<String>,
    install: WidgetEngine.Install?,
    onInstall: () -> Unit,
    onFix: (String) -> Unit,
    /** Where Linux stands, if the widget needs it and it isn't running: a placeholder keeps its cells. */
    waitsForLinux: LinuxState? = null,
    /** Linux is installed but stopped (its notification's Stop): the placeholder offers to start it. */
    linuxStopped: Boolean = false,
    onInstallLinux: () -> Unit = {},
    /** A long press, where its home has no grid to take it (HomeHero). */
    onLongPress: (() -> Unit)? = null,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            // A tile is big: it gives a little, not as much as an icon.
            .pressScale(pressed, to = 0.98f)
            .frame(2.dp, if (focused) Palette.accent else Palette.border, radius = 18.dp)
            // Pressed anywhere, on what's inside too (a button, the widget's own tap), the tile gives as a whole; up, or
            // the touch taken by a swipe (a page turning), it comes back.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pressed = true
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Final)
                    } while (e.changes.any { it.pressed } && e.changes.none { it.previousPressed && it.pressed && it.isConsumed })
                    pressed = false
                }
            }.pointerInput(spec, onLongPress) {
                detectTapGestures(
                    onLongPress = onLongPress?.let { hold -> { hold() } },
                    onTap = { onTap() },
                )
            },
    ) {
        // Glass: the wallpaper blurred behind it, the card tinted over it, both as settings › appearance say.
        Glass()
        if (waitsForLinux != null) {
            // While an installed Linux starts up the tile stays empty; it only offers an install when there's none.
            if (linuxStopped) {
                LinuxPlaceholder(spec.name, installing = false, onInstallLinux, stopped = true)
            } else if (waitsForLinux != LinuxState.Checking && waitsForLinux != LinuxState.Installed) {
                LinuxPlaceholder(spec.name, installing = waitsForLinux is LinuxState.Installing, onInstallLinux)
            }
        } else if (instance != null && needs.isNotEmpty()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BasicText(sentenceCase(spec.name), style = Mono.copy(color = Palette.muted))
                BasicText("Needs ${needs.joinToString(", ")}", style = Mono)
                when (install) {
                    WidgetEngine.Install.Running -> BasicText("Installing…", style = Mono.copy(color = Palette.accent))
                    is WidgetEngine.Install.Failed -> {
                        BasicText(install.log.lines().lastOrNull { it.isNotBlank() }.orEmpty(), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small), maxLines = 2)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TileButton("Try again", onInstall)
                            // The default agent, given the install's log.
                            TileButton("Fix it") { onFix(install.log) }
                        }
                    }
                    null -> TileButton("Install", onInstall)
                }
            }
        } else if (instance == null) {
            Column(Modifier.padding(12.dp)) {
                BasicText(spec.file.name, style = Mono.copy(color = Palette.red))
                BasicText(spec.error.orEmpty(), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        } else {
            WidgetContent(instance, Modifier.fillMaxSize(), cells)
        }
    }
}

/** A widget that runs Linux commands, before Linux is installed: its name and an offer to install. */
@Composable
internal fun LinuxPlaceholder(
    name: String,
    installing: Boolean,
    onInstall: () -> Unit,
    /** Installed but stopped: [onInstall] starts it. */
    stopped: Boolean = false,
) {
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(sentenceCase(name), style = Mono.copy(color = Palette.muted), maxLines = 1)
        Spacer(Modifier.weight(1f))
        BasicText(if (stopped) "Linux is stopped" else if (installing) "Setting up Linux" else "Needs Linux", style = Mono.copy(fontWeight = FontWeight.SemiBold))
        BasicText(
            if (stopped) "It runs commands in Linux" else if (installing) "It works as soon as setup is done" else "It runs commands in Linux, which isn't set up yet",
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        // While setup runs, its progress is on home already (SetupCard); a button would only repeat it.
        if (!installing) TileButton(if (stopped) "Start Linux" else "Set up Linux", onInstall)
    }
}

/** A tile's button: a small tonal pill (tiles are too small for [ActionButton]'s), as secondary buttons are. */
@Composable
private fun TileButton(
    label: String,
    onClick: () -> Unit,
) {
    BasicText(
        label,
        Modifier
            .clip(CircleShape)
            .background(Palette.tonal)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        style = Mono.copy(fontWeight = FontWeight.SemiBold),
        maxLines = 1,
    )
}

/** A widget's screen { }, full screen over home in an Omarchy window titled by its `title` or the widget's name. */
@Composable
internal fun WidgetScreenPanel(
    spec: WidgetSpec,
    instance: WidgetInstance,
    onDismiss: () -> Unit,
) {
    val title = instance.program.screenTitle?.let { instance.eval(it, instance.root, "title").text() } ?: spec.name
    // A screen with pages of its own takes Back itself (onBack), closing with close() on its first.
    instance.program.screenBack?.let { back -> androidx.activity.compose.BackHandler { back.run(instance.root, emptyList()) } }
    OverlayPanel(title, onDismiss, glass = true, largeTitle = true) {
        WidgetScreen(instance, Modifier.weight(1f).fillMaxWidth())
    }
}
