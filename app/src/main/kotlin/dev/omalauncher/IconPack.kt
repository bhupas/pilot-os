package dev.omalauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser

/**
 * An installed icon pack in the ADW/Nova format, which nearly every pack ships: its appfilter
 * maps app components to drawables in the pack. Icons it doesn't cover (other apps, Linux's, the
 * launcher's own) get its look where it has one: drawn on its back, cut by its mask, under its
 * front ([wrap]); otherwise they keep their own.
 */
class IconPack(
    context: Context,
    val packageName: String,
) {
    private val res = context.packageManager.getResourcesForApplication(packageName)

    /** Flattened component → drawable name, read on first use. */
    private val filter: Map<String, String> by lazy { readFilter() }

    /** The pack's back, mask and front for icons it doesn't cover (iconback, iconmask, iconupon) and their scale. */
    private val look = HashMap<String, String>()
    private var scale = 1f

    /** The look's drawables, by name, once read with the filter; null without one. */
    private fun named(key: String): Drawable? {
        filter
        val name = look[key] ?: return null
        @Suppress("DiscouragedApi")
        val id = res.getIdentifier(name, "drawable", packageName).takeIf { it != 0 } ?: return null
        return runCatching { res.getDrawable(id, null) }.getOrNull()
    }

    private val back by lazy { named("iconback") }
    private val mask by lazy { named("iconmask") }
    private val upon by lazy { named("iconupon") }

    /** Whether the pack has a look for icons it doesn't cover. */
    val styles get() = back != null

    /**
     * [icon] in the pack's look, at its size: on the pack's back, scaled to the pack's share of it, cut by its mask,
     * under its front. Null when the pack has no back to draw on.
     */
    fun wrap(icon: Bitmap): Bitmap? {
        val back = back ?: return null
        val size = icon.width
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        back.setBounds(0, 0, size, size)
        back.draw(canvas)
        // The icon on a layer of its own, so the mask cuts only it.
        val layer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val l = Canvas(layer)
        val inset = (size * (1f - scale) / 2).toInt()
        l.drawBitmap(icon, null, Rect(inset, inset, size - inset, size - inset), Paint(Paint.FILTER_BITMAP_FLAG))
        mask?.let { m ->
            val cut = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            m.setBounds(0, 0, size, size)
            m.draw(Canvas(cut))
            l.drawBitmap(cut, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
            cut.recycle()
        }
        canvas.drawBitmap(layer, 0f, 0f, null)
        layer.recycle()
        upon?.let {
            it.setBounds(0, 0, size, size)
            it.draw(canvas)
        }
        return out
    }

    fun drawable(component: ComponentName): Drawable? {
        val name = filter[component.flattenToString()] ?: return null
        @Suppress("DiscouragedApi") // packs are looked up by name: that's the format
        val id = res.getIdentifier(name, "drawable", packageName).takeIf { it != 0 } ?: return null
        return runCatching { res.getDrawable(id, null) }.getOrNull()
    }

    private fun readFilter(): Map<String, String> {
        @Suppress("DiscouragedApi")
        val xml = res.getIdentifier("appfilter", "xml", packageName)
        val parser =
            if (xml != 0) {
                res.getXml(xml)
            } else {
                runCatching { Xml.newPullParser().apply { setInput(res.assets.open("appfilter.xml"), null) } }.getOrNull() ?: return emptyMap()
            }
        val out = HashMap<String, String>()
        runCatching {
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG) continue
                // The look for icons it doesn't cover: <iconback img1="…"/>, <iconmask …/>, <iconupon …/>, <scale factor="…"/>.
                when (parser.name) {
                    "iconback", "iconmask", "iconupon" -> parser.getAttributeValue(null, "img1")?.let { look[parser.name] = it }
                    "scale" -> parser.getAttributeValue(null, "factor")?.toFloatOrNull()?.let { scale = it.coerceIn(0.3f, 1f) }
                }
                if (parser.name != "item") continue
                // component="ComponentInfo{com.example/com.example.Main}"
                val inner = parser.getAttributeValue(null, "component")?.substringAfter("ComponentInfo{", "")?.substringBefore("}") ?: continue
                val drawable = parser.getAttributeValue(null, "drawable") ?: continue
                val component = ComponentName.unflattenFromString(inner) ?: continue
                out.putIfAbsent(component.flattenToString(), drawable)
            }
        }.onFailure { Log.w("icons", "cannot read the appfilter of $packageName", it) }
        return out
    }

    companion object {
        private val ACTIONS = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME")

        /** Installed packs as package name → label, by label. */
        fun installed(context: Context): List<Pair<String, String>> {
            val pm = context.packageManager
            return ACTIONS
                .flatMap { pm.queryIntentActivities(Intent(it), 0) }
                .distinctBy { it.activityInfo.packageName }
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .sortedBy { it.second.lowercase() }
        }
    }
}
