package dev.omalauncher.ui

import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxState

/** Where landscape home keeps the bar: the side portrait's bottom turned to. */
enum class HomeSide { Left, Right }

/** Whether home turns portrait's grid on its side: landscape, unless the window shows two pages. */
@Composable
internal fun homeTurned(): Boolean {
    val window = LocalWindowInfo.current.containerSize
    return window.width > window.height && !showsTwoPages(window)
}

/**
 * The side for the strip and the bar where home turns its grid on its side; null in portrait. Only a phone's
 * landscape is too short for them below the grid: a tablet keeps them there, where a rail would stack its
 * prompt one letter at a time down a long edge.
 */
@Composable
internal fun homeSide(): HomeSide? {
    val view = LocalView.current
    // Turning straight from one landscape to the other changes no size, so nothing would recompose: ask the display.
    var rotation by remember(view) { mutableIntStateOf(view.display?.rotation ?: Surface.ROTATION_0) }
    DisposableEffect(view) {
        val displays = view.context.getSystemService(DisplayManager::class.java)
        val listener =
            object : DisplayManager.DisplayListener {
                override fun onDisplayChanged(displayId: Int) {
                    view.display?.let { rotation = it.rotation }
                }

                override fun onDisplayAdded(displayId: Int) {}

                override fun onDisplayRemoved(displayId: Int) {}
            }
        displays.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        onDispose { displays.unregisterDisplayListener(listener) }
    }
    val window = LocalWindowInfo.current.containerSize
    val tablet = with(LocalDensity.current) { minOf(window.width, window.height).toDp() } >= 600.dp
    return when {
        !homeTurned() || tablet -> null
        rotation == Surface.ROTATION_270 -> HomeSide.Left
        else -> HomeSide.Right
    }
}

/**
 * Whether home shows two pages side by side: when each half of the window is phone-shaped, as on a
 * foldable's inner screen in either orientation. Phones, tablets and phone landscape show one.
 */
internal fun showsTwoPages(window: IntSize) = window.width / 2f / window.height in 0.4f..0.65f

/**
 * Room the side takes beside the grid: the rail and the edge's gap after it (the grid's own gap comes before).
 * Added up in whole pixels, as [SideRail] lays it out, so the grid ends exactly where the rail starts.
 */
@Composable
internal fun sideWidth(): Dp =
    with(LocalDensity.current) {
        (PromptBarHeight.roundToPx() + EdgeGap.roundToPx()).toDp()
    }

/**
 * Landscape home's side: portrait's bottom turned with the grid. The bar folds into a rail at the
 * edge; tapping it unfolds the bar and the app panel.
 */
@Composable
internal fun SideRail(
    runtime: Runtime,
    state: LauncherState,
    side: HomeSide,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxHeight().padding(vertical = EdgeGap),
        horizontalArrangement = if (side == HomeSide.Left) Arrangement.Start else Arrangement.End,
    ) {
        if (side == HomeSide.Left) {
            Spacer(Modifier.width(EdgeGap))
            PromptRail(runtime, state)
        } else {
            PromptRail(runtime, state)
            Spacer(Modifier.width(EdgeGap))
        }
    }
}

/**
 * The bar turned on its side: the search icon, the bar's placeholder written down the rail as on a book's
 * spine, and the mic below. A tap unfolds the bar; the mic unfolds it dictating.
 */
@Composable
private fun PromptRail(
    runtime: Runtime,
    state: LauncherState,
) {
    val linuxState by runtime.bootstrap.state.collectAsState()
    val agent = runtime.agents.default
    val ask = agent?.takeIf { linuxState == LinuxState.Installed && LauncherStyle.searchEngine == null }?.let { "Ask ${it.name}" }
    Column(
        Modifier
            .width(PromptBarHeight)
            .fillMaxHeight()
            // A pill, as the bar is.
            .frame(2.dp, Palette.border, Palette.background.copy(alpha = cardAlpha), radius = PromptBarHeight / 2)
            .clickable { state.open() },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(PromptBarHeight), contentAlignment = Alignment.Center) {
            Image(Icons.Search, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(Palette.muted))
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            BasicText(
                ask ?: "Search",
                Modifier.sideways(),
                style = Mono.copy(color = Palette.muted, fontSize = Mono.fontSize * 1.3f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier
                .size(PromptBarHeight)
                .clickable {
                    state.promptRequest = PromptRequest.Listen
                    state.open()
                },
            contentAlignment = Alignment.Center,
        ) { MicIcon(Palette.foreground) }
    }
}

/** Turns text a quarter clockwise, reading down, and lays it out that way: as tall as it was wide. */
private fun Modifier.sideways() =
    layout { measurable, constraints ->
        val p = measurable.measure(Constraints(maxWidth = constraints.maxHeight))
        layout(p.height, p.width) { p.place((p.height - p.width) / 2, (p.width - p.height) / 2) }
    }.rotate(90f)
