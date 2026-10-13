package dev.omalauncher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/** The wallpaper as home draws it, and where the pages have scrolled it to: what glass surfaces blur behind them. */
class Backdrop(
    val bitmap: ImageBitmap,
    val offset: () -> Float,
)

/** Set while the launcher draws its own wallpaper; null with Android's (a live one, or the device's own). */
val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** How opaque home's cards are (widgets, the glance card, tool screens) at settings › appearance › transparency. */
val cardAlpha: Float
    get() =
        when (LauncherStyle.drawerTransparency) {
            // Off is off: solid cards, as the setting says.
            Transparency.None -> 1f
            Transparency.Low -> 0.78f
            Transparency.Medium -> 0.62f
            Transparency.High -> 0.45f
        }

/**
 * Glass: the wallpaper under this element, blurred as settings › appearance › blur says, then [tint] at [cardAlpha]
 * over it. Without a wallpaper of our own to blur, just the tint. Fills its parent; put it first in a Box.
 */
@Composable
fun BoxScope.Glass(tint: androidx.compose.ui.graphics.Color = Palette.surface) {
    val backdrop = LocalBackdrop.current
    val radius = LauncherStyle.drawerBlur.radius
    // Solid cards hide what's behind them: no blur to draw.
    if (backdrop != null && radius > 0.dp && cardAlpha < 1f) {
        var origin by remember { mutableStateOf(Offset.Zero) }
        val window = LocalWindowInfo.current.containerSize
        Canvas(
            Modifier
                .matchParentSize()
                .onGloballyPositioned { origin = it.positionInWindow() }
                .graphicsLayer {
                    val r = radius.toPx() / 2
                    renderEffect = BlurEffect(r, r, TileMode.Clamp)
                    clip = true
                },
        ) {
            val bmp = backdrop.bitmap
            if (window.width <= 0 || window.height <= 0) return@Canvas
            // The screen's crop of the wallpaper, as home draws it, then the part of it under this element.
            val src = wallpaperCrop(bmp.width, bmp.height, window.width, window.height, backdrop.offset())
            val sx = src.width() / window.width.toFloat()
            val sy = src.height() / window.height.toFloat()
            val left = (src.left + origin.x * sx).toInt().coerceIn(0, bmp.width - 1)
            val top = (src.top + origin.y * sy).toInt().coerceIn(0, bmp.height - 1)
            val w = (size.width * sx).toInt().coerceIn(1, bmp.width - left)
            val h = (size.height * sy).toInt().coerceIn(1, bmp.height - top)
            drawImage(bmp, srcOffset = IntOffset(left, top), srcSize = IntSize(w, h), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        }
    }
    Box(Modifier.matchParentSize().background(tint.copy(alpha = cardAlpha)))
}
