package dev.omalauncher.ui

import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import dev.omalauncher.linux.JobState

/**
 * A full-screen page in GNOME's style: a header bar with a back button, the title in the middle and
 * optional [actions] at the end, over the window's color. Themes, agents, the store and settings use it.
 * With a [contentWidth], a wide screen centers the content at that width; the bar and title still span the page.
 */
@Composable
fun OverlayPanel(
    title: String,
    onDismiss: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    /** Glass, as home's cards: the wallpaper blurred behind it (tools' screens). */
    glass: Boolean = false,
    /** The title large and left-aligned under the bar, as Google's apps (and agents' web apps) have it (../docs/DESIGN_SYSTEM.md). */
    largeTitle: Boolean = true,
    contentWidth: Dp = Dp.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) = Box(Modifier.fillMaxSize()) {
    if (glass) Glass(Palette.background)
    Column(
        Modifier
            .fillMaxSize()
            .then(if (glass) Modifier else Modifier.background(Palette.background))
            // Taps on the page don't reach the home screen behind it.
            .pointerInput(Unit) { detectTapGestures { } }
            .safeDrawingPadding(),
    ) {
        Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp)) {
            IconButton(Icons.Back, "back", Modifier.align(Alignment.CenterStart), onClick = onDismiss)
            // Small, uppercase and spaced, as minimal launchers title their pages.
            if (!largeTitle) {
                BasicText(
                    title.uppercase(),
                    Modifier.align(Alignment.Center).padding(horizontal = 56.dp),
                    style = Mono.copy(fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        if (largeTitle) {
            BasicText(
                sentenceCase(title),
                Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
                style = Mono.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(
            Modifier.weight(1f).widthIn(max = contentWidth).fillMaxWidth().align(Alignment.CenterHorizontally).padding(horizontal = PanelPadding),
            content = content,
        )
    }
}

/** [OverlayPanel]'s padding at the sides of its content; rows that scroll sideways [bleed] through it to the screen's edge. */
val PanelPadding = 16.dp

/** Widens the element by [gutter] on both sides, drawing over its parent's padding. */
fun Modifier.bleed(gutter: Dp) =
    layout { measurable, constraints ->
        val extra = gutter.roundToPx() * 2
        val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra))
        layout(placeable.width - extra, placeable.height) { placeable.place(-extra / 2, 0) }
    }

/** A [Glyph] from the launcher's Nerd Font subset, sized like text. */
@Composable
fun Symbol(
    glyph: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TextSize.Body,
) = BasicText(glyph, modifier, style = Mono.copy(color = color, fontSize = fontSize, fontFamily = NerdSymbols))

/** A round, flat button with a symbolic icon, as GNOME's header bars have. */
@Composable
fun IconButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    tint: Color = Palette.foreground,
    onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(48.dp)
            .pressScale(press)
            .clip(CircleShape)
            .clickable(press, LocalIndication.current, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Image(icon, description, Modifier.size(22.dp), colorFilter = ColorFilter.tint(tint)) }
}

/**
 * A tonal pill button, 48 tall (../docs/DESIGN_SYSTEM.md), its label in sentence case. [color] colors the label:
 * the accent (drawn as the foreground) for the action a screen is about, red for destructive ones,
 * muted for a quiet no. The one main action of a screen is a PrimaryButton instead.
 */
@Composable
fun ActionButton(
    label: String,
    color: Color,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .padding(horizontal = 2.dp)
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(Palette.tonal)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            sentenceCase(label),
            style = Mono.copy(color = if (color == Palette.accent) Palette.foreground else color, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The last lines a guest job printed, red once it failed; nothing while idle. */
@Composable
fun JobLog(
    state: JobState,
    lines: Int = 4,
) {
    val log =
        when (state) {
            is JobState.Working -> state.log
            is JobState.Failed -> listOf("failed:") + state.log
            JobState.Idle -> return
        }
    if (log.isEmpty()) return
    Spacer(Modifier.height(6.dp))
    // Terminal output, so it stays monospace.
    val style = Code.copy(color = if (state is JobState.Failed) Palette.red else Palette.muted, fontSize = TextSize.Small)
    // A failure's reason is usually at the end of the line: let it wrap.
    for (line in log.takeLast(lines)) BasicText(line, style = style, maxLines = if (state is JobState.Failed) 3 else 1)
}

/** The items of a popup menu, as a GNOME popover: a rounded card with a hairline border (a shadow would be cut off at the popup's edge); picking one closes the menu first. */
@Composable
fun MenuItems(
    items: List<Pair<String, () -> Unit>>,
    onDismiss: () -> Unit,
    minWidth: Dp,
    itemPadding: Dp,
    fontSize: TextUnit,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .width(IntrinsicSize.Max)
            .widthIn(min = minWidth)
            .padding(4.dp)
            .border(1.dp, Palette.border, shape)
            .clip(shape)
            .background(Palette.popover)
            .padding(6.dp),
    ) {
        for ((label, action) in items) {
            BasicText(
                sentenceCase(label),
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        onDismiss()
                        action()
                    }.padding(horizontal = 12.dp, vertical = itemPadding),
                style = Mono.copy(fontSize = fontSize),
            )
        }
    }
}
