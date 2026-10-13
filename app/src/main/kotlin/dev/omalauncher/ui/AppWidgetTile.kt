package dev.omalauncher.ui

import android.os.Build
import android.os.Bundle
import android.util.SizeF
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.widgets.AppWidgetItem
import dev.omalauncher.widgets.AppWidgets

/**
 * An Android app's widget in its cell. It draws its own background, as on any launcher, so it gets
 * no card of ours: only the corners and, while selected, the accent ring.
 */
@Composable
internal fun AppWidgetTile(
    widgets: AppWidgets,
    item: AppWidgetItem,
    focused: Boolean,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    var size by remember { mutableStateOf<IntSize?>(null) }
    val shape = LauncherStyle.shape(18.dp)
    AndroidView(
        factory = { context -> widgets.host.createView(context, item.id, item.info) },
        modifier =
            modifier
                .clip(shape)
                .then(if (focused) Modifier.border(2.dp, Palette.accent, shape) else Modifier)
                .onSizeChanged { size = it },
        // Widgets with layouts for several sizes pick by the size they're told they have, in dp.
        update = { view ->
            val px = size ?: return@AndroidView
            val w = with(density) { px.width.toDp().value }
            val h = with(density) { px.height.toDp().value }
            if (Build.VERSION.SDK_INT >= 31) {
                view.updateAppWidgetSize(Bundle(), listOf(SizeF(w, h)))
            } else {
                @Suppress("DEPRECATION")
                view.updateAppWidgetSize(null, w.toInt(), h.toInt(), w.toInt(), h.toInt())
            }
        },
    )
}
