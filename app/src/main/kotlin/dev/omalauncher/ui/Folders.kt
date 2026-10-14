package dev.omalauncher.ui

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A folder on the home grid: its first four apps in a 2x2 badge, and its name under it when it has one and there's room. */
@Composable
fun FolderTile(
    folder: Folder,
    /** The first four apps' icons, as [ShortcutTile] gets them. */
    icons: List<ImageBitmap?>,
    focused: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
) {
    val bare = LauncherStyle.bareAppIcons
    BoxWithConstraints(
        modifier
            .tileFrame(focused)
            .pointerInput(folder.key) { detectTapGestures(onTap = { onTap() }) }
            .padding(4.dp),
    ) {
        // As an app tile labels its circle (ShortcutTile).
        val label = folder.name.isNotBlank() && maxHeight > 64.dp
        val badge = min(maxWidth, maxHeight - if (label) 18.dp else 0.dp) * if (bare) 0.95f else 0.85f
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
            Box(
                Modifier.size(badge).clip(LauncherStyle.shape(badge / 3)).background(Palette.surface),
                contentAlignment = Alignment.Center,
            ) {
                val mini = badge * 0.36f
                Column(verticalArrangement = Arrangement.spacedBy(badge * 0.06f)) {
                    for (row in 0 until 2) {
                        Row(horizontalArrangement = Arrangement.spacedBy(badge * 0.06f)) {
                            for (col in 0 until 2) {
                                val i = row * 2 + col
                                Box(Modifier.size(mini), contentAlignment = Alignment.Center) {
                                    folder.apps.getOrNull(i)?.let { AppGlyph(it.label, icons.getOrNull(i), mini) }
                                }
                            }
                        }
                    }
                }
            }
            if (label) TileLabel(folder.name)
        }
    }
}

/** A small app icon: its picture (a silhouette in monochrome mode) or its initials. */
@Composable
private fun AppGlyph(
    label: String,
    icon: ImageBitmap?,
    size: Dp,
) {
    if (icon != null) {
        Image(icon, label, Modifier.size(size), colorFilter = if (LauncherStyle.monochromeIcons) ColorFilter.tint(Palette.accent) else null)
    } else {
        BasicText(initials(label), style = Mono.copy(color = Palette.accent, fontSize = (size.value * 0.45f).sp))
    }
}

/**
 * Where an open folder draws, in the home grid's pixels: a panel in the middle of the
 * grid with the apps at home's cell size, smaller only
 * when that doesn't fit. The grid's gestures and the panel's drawing share it.
 */
internal class FolderGeometry(
    width: Int,
    height: Int,
    cellW: Float,
    cellH: Float,
    gap: Int,
    count: Int,
    density: Density,
) {
    val cols = ceil(sqrt(count.toFloat())).toInt().coerceIn(2, 4)
    private val rows = ((count + cols - 1) / cols).coerceAtLeast(1)
    private val pad = with(density) { 16.dp.roundToPx() }

    /** The name's band across the top of the panel, as Pixel's folders have it. */
    private val titleH = with(density) { 56.dp.roundToPx() }
    private val margin = with(density) { 16.dp.roundToPx() }
    private val scale =
        minOf(
            1f,
            (width - 2 * margin - 2 * pad) / (cols * cellW),
            (height - 2 * margin - 2 * pad - titleH) / (rows * cellH),
        )
    private val w = cellW * scale
    private val h = cellH * scale
    private val gap = gap

    val panel: IntRect =
        run {
            val pw = (cols * w).roundToInt() + 2 * pad
            val ph = (rows * h).roundToInt() + 2 * pad + titleH
            val left = (width - pw) / 2
            val top = (height - ph) / 2
            IntRect(left, top, left + pw, top + ph)
        }

    /** Where the name is: a tap there edits it, so the grid leaves that touch to the field. */
    val title: IntRect get() = IntRect(panel.left + pad, panel.top + pad / 2, panel.right - pad, panel.top + pad / 2 + titleH)

    /** The [i]th app's tile, gapped like home's. */
    fun app(i: Int): IntRect {
        val left = panel.left + pad + (i % cols) * w
        val top = panel.top + pad + titleH + (i / cols) * h
        return IntRect((left + gap / 2f).roundToInt(), (top + gap / 2f).roundToInt(), (left + w - gap / 2f).roundToInt(), (top + h - gap / 2f).roundToInt())
    }
}

/**
 * An open folder over the home grid, as Pixel's: a scrim, a rounded panel with the folder's name at the top and its
 * apps drawn by [render] in a grid. A tap on the name edits it in place ([onRename], as it's typed). Every other
 * touch is [HomeGrid]'s, like every touch on home.
 */
@Composable
internal fun FolderPanel(
    folder: Folder,
    geometry: FolderGeometry,
    render: @Composable (HomeItem, Modifier, Boolean) -> Unit,
    onRename: (String) -> Unit,
    /** The app a finger is dragging, if it's one of these: its place stays empty while the others sort around it. */
    carried: String? = null,
) {
    val density = LocalDensity.current
    // It opens growing out of the middle, as sheets and dialogs arrive (Motion).
    Box(Modifier.fillMaxSize().zIndex(4f).entrance().background(Palette.overlay.copy(alpha = 0.6f))) {
        val p = geometry.panel
        Box(
            Modifier
                .offset { IntOffset(p.left, p.top) }
                .size(with(density) { p.width.toDp() }, with(density) { p.height.toDp() })
                // A borderless card, as a sheet is (../docs/DESIGN_SYSTEM.md).
                .clip(LauncherStyle.shape(28.dp))
                .background(Palette.popover),
        )
        FolderTitle(folder, geometry.title, onRename)
        folder.apps.forEachIndexed { i, app ->
            if (app.key == carried) return@forEachIndexed
            val r = geometry.app(i)
            key(app.key) {
                // Apps making way for a dragged one slide to their new places.
                val at = animateIntOffsetAsState(IntOffset(r.left, r.top))
                render(
                    app,
                    Modifier
                        .offset { at.value }
                        .size(with(density) { r.width.toDp() }, with(density) { r.height.toDp() }),
                    false,
                )
            }
        }
    }
}

/** The open folder's name, centered at the top of its panel; a tap edits it in place, saved as it's typed. */
@Composable
private fun FolderTitle(
    folder: Folder,
    at: IntRect,
    onRename: (String) -> Unit,
) {
    val density = LocalDensity.current
    var editing by remember(folder.key) { mutableStateOf(false) }
    var text by remember(folder.key) { mutableStateOf(folder.name) }
    val focus = remember { FocusRequester() }
    val style = Mono.copy(fontSize = TextSize.Title, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    Box(
        Modifier
            .offset { IntOffset(at.left, at.top) }
            .size(with(density) { at.width.toDp() }, with(density) { at.height.toDp() })
            .clip(LauncherStyle.shape(16.dp))
            .then(if (editing) Modifier.background(Palette.surface) else Modifier.clickable { editing = true })
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (editing) {
            LaunchedEffect(Unit) { focus.requestFocus() }
            BasicTextField(
                text,
                {
                    text = it
                    onRename(it)
                },
                Modifier.fillMaxWidth().focusRequester(focus),
                singleLine = true,
                textStyle = style,
                cursorBrush = SolidColor(Palette.accent),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { editing = false }),
            )
        } else {
            BasicText(
                folder.name.ifBlank { "Add a name" },
                style = style.copy(color = if (folder.name.isBlank()) Palette.muted else Palette.foreground),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
