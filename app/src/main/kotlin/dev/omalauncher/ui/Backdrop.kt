package dev.omalauncher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** The wallpaper as home draws it, and where the pages have scrolled it to: what glass surfaces blur behind them. */
class Backdrop(
    val bitmap: ImageBitmap,
    /** Home's window, which the wallpaper fills: glass in a popup (a sheet) maps itself onto it by its place on the screen. */
    val window: IntSize,
    val offset: () -> Float,
)

/** Set while the launcher draws its own wallpaper; null with Android's (a live one, or the device's own). */
val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/**
 * How opaque home's cards are (widgets, the glance card, tool screens) at settings › appearance › transparency. Without
 * blur no clearer than low: a sharp wallpaper behind text looks messy, so only blurred glass goes clearer.
 */
val cardAlpha: Float
    get() {
        val alpha =
            when (LauncherStyle.drawerTransparency) {
                // Off is off: solid cards, as the setting says.
                Transparency.None -> 1f
                Transparency.Low -> 0.84f
                Transparency.Medium -> 0.64f
                Transparency.High -> 0.42f
            }
        return if (LauncherStyle.drawerBlur == Blur.Off) maxOf(alpha, 0.84f) else alpha
    }

/**
 * Glass: the wallpaper under this element, blurred as settings › appearance › blur says, then [tint] at [cardAlpha]
 * over it. Without a wallpaper of our own to blur, just the tint. Fills its parent; put it first in a Box.
 *
 * [drift] is how far, in px, something sliding into place (a sheet rising) is still away from where it comes to rest:
 * its glass is the wallpaper under that place all the way, so the slide only moves it rather than blurring it again
 * every frame, which made sheets stutter as they rose.
 */
@Composable
fun BoxScope.Glass(
    tint: androidx.compose.ui.graphics.Color = Palette.surface,
    drift: () -> Offset = { Offset.Zero },
) {
    val backdrop = LocalBackdrop.current
    val radius = LauncherStyle.drawerBlur.radius
    // Solid cards hide what's behind them: no blur to draw.
    if (backdrop != null && radius > 0.dp && cardAlpha < 1f) {
        var origin by remember { mutableStateOf(Offset.Zero) }
        val window = backdrop.window
        // Past the bitmap's edges, its edge pixels go on.
        val wallpaper = remember(backdrop.bitmap) { ShaderBrush(ImageShader(backdrop.bitmap, TileMode.Clamp, TileMode.Clamp)) }
        // Blurred with the wallpaper around it too, then cut to this element: glass beside glass (the list on the bar's
        // card) has the same color where they meet, rather than each blurring only its own patch and leaving a seam.
        // In whole pixels, so the same place is the same value and doesn't draw the blur again.
        Box(
            Modifier.matchParentSize().clipToBounds().onGloballyPositioned {
                val at = it.positionOnScreen() - drift()
                origin = Offset(at.x.roundToInt().toFloat(), at.y.roundToInt().toFloat())
            },
        ) {
            Canvas(
                Modifier
                    .layout { measurable, constraints ->
                        val reach = radius.roundToPx()
                        val p = measurable.measure(Constraints.fixed(constraints.maxWidth + 2 * reach, constraints.maxHeight + 2 * reach))
                        layout(constraints.maxWidth, constraints.maxHeight) { p.place(-reach, -reach) }
                    }.graphicsLayer {
                        val r = radius.toPx() / 2
                        renderEffect = BlurEffect(r, r, TileMode.Clamp)
                    },
            ) {
                if (window.width <= 0 || window.height <= 0) return@Canvas
                val bmp = backdrop.bitmap
                // The screen's crop of the wallpaper, as home draws it, then the part of it under this canvas.
                val src = wallpaperCrop(bmp.width, bmp.height, window.width, window.height, backdrop.offset())
                val sx = src.width() / window.width.toFloat()
                val sy = src.height() / window.height.toFloat()
                val reach = radius.roundToPx()
                val x0 = src.left + (origin.x - reach) * sx
                val y0 = src.top + (origin.y - reach) * sy
                // Drawn in the wallpaper's pixels, scaled to the screen's.
                withTransform({
                    scale(1 / sx, 1 / sy, Offset.Zero)
                    translate(-x0, -y0)
                }) { drawRect(wallpaper, Offset(x0, y0), Size(size.width * sx, size.height * sy), colorFilter = Vivid) }
            }
        }
    }
    Box(Modifier.matchParentSize().background(tint.copy(alpha = cardAlpha)))
}

/** The wallpaper's colors a little richer behind glass, as blur and the tint over it wash them out. */
private val Vivid = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1.5f) })
