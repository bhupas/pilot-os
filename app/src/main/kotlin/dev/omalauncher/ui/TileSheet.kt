package dev.omalauncher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch

/**
 * A sheet from the bottom of the screen over a dimmed home, as MINIMAA's long-press sheets are: a handle,
 * [title] and [subtitle] after an optional [icon] (an app's, as Pixel's app menus show it), then [content] (usually
 * [SheetRow]s). A tap on the dimmed part, or back, dismisses it.
 */
@Composable
internal fun TileSheet(
    title: String,
    subtitle: String?,
    onDismiss: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // It rises with its dim as it opens and sinks away as it's dismissed (a tap beside it, Back), so a long press
    // opens it rather than cutting to it (Motion). A row's action closes it at once: what it opens takes over.
    val shown = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { shown.animateTo(1f, Motion.enter()) }
    var leaving by remember { mutableStateOf(false) }

    fun dismiss() {
        if (leaving) return
        leaving = true
        scope.launch {
            shown.animateTo(0f, Motion.exit())
            onDismiss()
        }
    }
    Popup(onDismissRequest = ::dismiss, properties = PopupProperties(focusable = true)) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = shown.value }
                .background(Color.Black.copy(alpha = 0.4f))
                .clickable(interactionSource = null, indication = null, onClick = ::dismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .graphicsLayer { translationY = (1f - shown.value) * 64.dp.toPx() }
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(Palette.popover)
                    // Taps on the sheet stay on it.
                    .clickable(interactionSource = null, indication = null) {}
                    .navigationBarsPadding()
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 16.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Palette.muted))
                Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (icon != null) Box(Modifier.padding(end = 14.dp)) { icon() }
                    Column {
                        // As given: callers write it in sentence case, and names keep their owners' case ("eBay").
                        BasicText(title, style = Mono.copy(fontSize = TextSize.Title, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle != null) BasicText(sentenceCase(subtitle), Modifier.padding(top = 2.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
            }
        }
    }
}

/** One option of a choice in a sheet: a radio dot, filled for the [selected] one, and its name. */
@Composable
internal fun SheetOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(LauncherStyle.shape(16.dp))
            .then(if (selected) Modifier.background(Palette.tonal) else Modifier)
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (selected) Palette.accent else Palette.muted, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Box(Modifier.size(11.dp).clip(CircleShape).background(Palette.accent))
        }
        BasicText(
            sentenceCase(label),
            Modifier.padding(start = 14.dp),
            style = Mono.copy(fontSize = TextSize.Item, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
        )
    }
}

/** A hairline between a sheet's groups of rows: an app's own shortcuts above, the launcher's actions below. */
@Composable
internal fun SheetDivider() = Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(1.dp).background(Palette.border))

/** One of a sheet's actions: its icon in a circle, its name in sentence case, a chevron. */
@Composable
internal fun SheetRow(
    icon: ImageVector,
    label: String,
    color: Color = Palette.foreground,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(LauncherStyle.shape(16.dp)).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.padding(end = 14.dp).size(36.dp).clip(CircleShape).background(color.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
            Image(icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(color))
        }
        BasicText(sentenceCase(label), Modifier.weight(1f), style = Mono.copy(color = color, fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Image(Icons.Forward, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.muted))
    }
}
