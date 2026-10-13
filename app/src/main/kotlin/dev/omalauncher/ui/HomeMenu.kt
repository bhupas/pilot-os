package dev.omalauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The actions of something selected on home (a tile being moved, the clock): a small floating pill of [EditAction]s. */
@Composable
internal fun EditBar(content: @Composable () -> Unit) {
    // A hairline, as menus have: a shadow would be cut off at a popup's edge.
    Row(
        Modifier
            .clip(CircleShape)
            .background(Palette.popover)
            .border(1.dp, Palette.border, CircleShape)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** One of an [EditBar]'s actions: a text button, 48 tall; [color] is the accent for the main one, red for removing. */
@Composable
internal fun EditAction(
    label: String,
    color: Color = Palette.foreground,
    onClick: () -> Unit,
) {
    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
        BasicText(sentenceCase(label), style = Mono.copy(color = color, fontSize = TextSize.Body, fontWeight = FontWeight.SemiBold))
    }
}

/** Where an edit bar goes: under what it edits, from its left edge; above it when there's no room below. */
internal object EditBarPosition : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: androidx.compose.ui.unit.IntRect,
        windowSize: androidx.compose.ui.unit.IntSize,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        popupContentSize: androidx.compose.ui.unit.IntSize,
    ) = if (anchorBounds.bottom + popupContentSize.height + 8 <= windowSize.height) {
        androidx.compose.ui.unit.IntOffset(anchorBounds.left, anchorBounds.bottom + 8)
    } else {
        androidx.compose.ui.unit.IntOffset(anchorBounds.left, anchorBounds.top - popupContentSize.height - 8)
    }
}
