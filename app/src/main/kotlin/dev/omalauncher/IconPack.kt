package dev.omalauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.Xml
import org.xmlpull.v1.XmlPullParser

/**
 * An installed icon pack in the ADW/Nova format, which nearly every pack ships: its appfilter
 * maps app components to drawables in the pack. Apps it doesn't cover keep their own icon.
 */
class IconPack(
    context: Context,
    val packageName: String,
) {
    private val res = context.packageManager.getResourcesForApplication(packageName)

    /** Flattened component → drawable name, read on first use. */
    private val filter: Map<String, String> by lazy { readFilter() }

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
                if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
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
