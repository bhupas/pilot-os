package dev.omalauncher.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import dev.omalauncher.spokenLabel
import dev.omalauncher.widgets.Shortcut

/** A pinned app: its icon (or a silhouette, with monochrome icons) in a circle, its name below. */
@Composable
fun ShortcutTile(
    shortcut: Shortcut,
    /** From the app catalogs, as the drawer shows it: a silhouette when [LauncherStyle.monochromeIcons]; null for initials. */
    icon: ImageBitmap?,
    focused: Boolean,
    modifier: Modifier,
    onTap: () -> Unit,
    /** In a paused work profile: drawn dimmed, like stock launchers. */
    paused: Boolean = false,
    /** In a clone profile: read out as a clone, not a work app. */
    clone: Boolean = false,
) {
    val mono = LauncherStyle.monochromeIcons
    val spoken = spokenLabel(shortcut.label, shortcut.profile, clone)
    var pressed by remember { mutableStateOf(false) }
    BoxWithConstraints(
        modifier
            .pressScale(pressed)
            .alpha(if (paused) PausedAlpha else 1f)
            .pointerInput(shortcut.key) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { onTap() },
                )
            }
            .padding(2.dp),
    ) {
        // Label only when the tile is tall enough to fit it under the circle.
        val showLabel = maxHeight > 64.dp
        val circle = min(maxWidth, maxHeight - if (showLabel) 18.dp else 0.dp) * 0.82f
        Column(
            Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        ) {
            if (icon != null && !mono) {
                // The app's own adaptive icon, whole, as stock launchers show it; ringed while focused.
                Image(icon, spoken, Modifier.size(circle).then(if (focused) Modifier.border(2.dp, Palette.accent, AdaptiveShape) else Modifier))
            } else Box(
                // A silhouette or initials, as MINIMAA pins apps: on a circle with a hairline edge.
                Modifier.size(circle).frame(if (focused) 2.dp else 1.dp, if (focused) Palette.accent else Palette.border, Palette.surface.copy(alpha = cardAlpha), radius = circle / 2),
                contentAlignment = Alignment.Center,
            ) {
                if (icon != null) {
                    Image(icon, spoken, Modifier.size(circle * 0.5f), colorFilter = ColorFilter.tint(Palette.foreground))
                } else {
                    BasicText(initials(shortcut.label), style = Mono.copy(fontSize = (circle.value * 0.3f).sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp))
                }
            }
            if (showLabel) TileLabel(shortcut.label)
        }
    }
}

/** How opaque an app from a paused work profile is drawn. */
internal const val PausedAlpha = 0.4f

/** An app tile's frame, or none for bare icons unless [focused]. */
internal fun Modifier.tileFrame(focused: Boolean) =
    when {
        // A GNOME card on the wallpaper: the card color, see-through a little, rounded wide.
        !LauncherStyle.bareAppIcons -> frame(2.dp, if (focused) Palette.accent else Palette.border, Palette.surface.copy(alpha = cardAlpha), radius = 18.dp)
        // Bare icons still show which tile is focused or being edited.
        focused -> frame(2.dp, Palette.accent, radius = 18.dp)
        else -> this
    }

/** The name under an app tile's circle: small capitals on the wallpaper, as MINIMAA labels them. */
@Composable
internal fun TileLabel(text: String) {
    BasicText(
        text.uppercase(),
        style =
            Mono.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.sp,
                textAlign = TextAlign.Center,
                color = Palette.wallpaperText.copy(alpha = 0.85f),
                shadow = Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 4f),
            ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

internal fun initials(name: String): String {
    val words = name.split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }
    return when {
        words.size >= 2 -> "${words[0][0]}${words[1][0]}".uppercase()
        words.isNotEmpty() -> words[0].take(2).replaceFirstChar(Char::uppercase)
        else -> "?"
    }
}
