package dev.omalauncher.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath

/**
 * An app icon as an alpha-only silhouette, for tinting in one color (monochrome icons).
 * Prefers the adaptive icon's monochrome layer (Android's themed icons), then its
 * foreground layer (the logo without its backdrop), then the whole icon.
 */
fun iconMask(
    drawable: Drawable,
    size: Int,
): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    val adaptive = drawable as? AdaptiveIconDrawable
    val mono = if (Build.VERSION.SDK_INT >= 33) adaptive?.monochrome else null
    val layer = mono ?: adaptive?.foreground
    if (layer != null) {
        // Adaptive layers are 108dp with a 72dp safe zone; scale so the safe zone fills the bitmap.
        val inset = size / 4
        layer.setBounds(-inset, -inset, size + inset, size + inset)
        layer.draw(canvas)
    } else {
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
    }
    // The monochrome layer is already a mask; anything else keeps its detail as brightness.
    if (mono == null) brightnessToAlpha(bmp)
    return bmp.extractAlpha().also { bmp.recycle() }
}

/** Silhouette of a plain bitmap (Linux icons). */
fun bitmapMask(source: Bitmap): Bitmap {
    val bmp = source.copy(Bitmap.Config.ARGB_8888, true)
    brightnessToAlpha(bmp)
    return bmp.extractAlpha().also { bmp.recycle() }
}

/**
 * Bright pixels become opaque, dark ones transparent, scaled so the brightest part
 * is fully opaque: dark logos stay visible, and details survive as shades.
 */
private fun brightnessToAlpha(bmp: Bitmap) {
    val w = bmp.width
    val h = bmp.height
    val pixels = IntArray(w * h)
    bmp.getPixels(pixels, 0, w, 0, 0, w, h)
    var max = 1
    for (i in pixels.indices) {
        val p = pixels[i]
        val lum = (0.3 * ((p shr 16) and 0xff) + 0.59 * ((p shr 8) and 0xff) + 0.11 * (p and 0xff)).toInt()
        val v = (p ushr 24) * lum / 255
        pixels[i] = v
        if (v > max) max = v
    }
    // The dimmest share is a backdrop (a themed icon's dark tile), not the logo: dropped, so the logo stands alone.
    val floor = max * MASK_FLOOR
    val span = (max - floor).coerceAtLeast(1f)
    for (i in pixels.indices) pixels[i] = (((pixels[i] - floor).coerceAtLeast(0f) * 255 / span).toInt().coerceIn(0, 255) shl 24) or 0xffffff
    bmp.setPixels(pixels, 0, w, 0, 0, w, h)
}

/** How much of a silhouette's brightest is backdrop, dropped from it. */
private const val MASK_FLOOR = 0.3f

/** Android's adaptive icon outline on this phone (One UI's squircle, Pixel's circle), in 100×100. */
private val systemIconMask: android.graphics.Path by lazy { AdaptiveIconDrawable(ColorDrawable(), ColorDrawable()).iconMask }

/** The shape the apps' adaptive icons have here, for the launcher's own icons, so every icon in a list matches. */
internal val AdaptiveShape: Shape =
    GenericShape { size, _ ->
        val path = android.graphics.Path(systemIconMask)
        path.transform(Matrix().apply { setScale(size.width / 100f, size.height / 100f) })
        addPath(path.asComposePath())
    }

/**
 * A plain icon (a Linux app's, a web app's) in the adaptive icon shape, as Android does an old-style app icon: a
 * full icon (opaque at its edges' middles, as a square or a circle is) fills the shape, a free-form logo sits on white.
 */
fun adaptiveBitmap(source: Bitmap): Bitmap {
    val w = source.width
    val h = source.height
    val inset = (minOf(w, h) * 0.04f).toInt()
    val full = listOf(w / 2 to inset, w / 2 to h - 1 - inset, inset to h / 2, w - 1 - inset to h / 2).all { (x, y) -> Color.alpha(source.getPixel(x, y)) > 200 }
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.clipPath(android.graphics.Path(systemIconMask).apply { transform(Matrix().apply { setScale(w / 100f, h / 100f) }) })
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    if (full) {
        canvas.drawBitmap(source, null, Rect(0, 0, w, h), paint)
    } else {
        canvas.drawColor(Color.WHITE)
        val margin = (minOf(w, h) * 0.16f).toInt()
        canvas.drawBitmap(source, null, Rect(margin, margin, w - margin, h - margin), paint)
    }
    return out
}
