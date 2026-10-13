package dev.omalauncher.ui

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.AndroidApp
import dev.omalauncher.Runtime
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState

/** A page of Android's settings that search finds by its name or what's on it. */
internal class SystemSetting(
    val label: String,
    val words: List<String>,
    val action: String,
)

/** The settings people look for most, as Android names them. */
private val SYSTEM_SETTINGS =
    listOf(
        SystemSetting("Wi-Fi", listOf("wifi", "wireless", "network"), Settings.ACTION_WIFI_SETTINGS),
        SystemSetting("Bluetooth", listOf("bluetooth", "headphones", "pair"), Settings.ACTION_BLUETOOTH_SETTINGS),
        SystemSetting("Mobile data", listOf("mobile", "data", "sim", "cellular"), Settings.ACTION_DATA_ROAMING_SETTINGS),
        SystemSetting("Hotspot", listOf("hotspot", "tethering"), "android.settings.TETHER_SETTINGS"),
        SystemSetting("Airplane mode", listOf("airplane", "flight"), Settings.ACTION_AIRPLANE_MODE_SETTINGS),
        SystemSetting("Display", listOf("display", "brightness", "screen", "dark mode", "font size"), Settings.ACTION_DISPLAY_SETTINGS),
        SystemSetting("Sound", listOf("sound", "volume", "ringtone", "vibrate"), Settings.ACTION_SOUND_SETTINGS),
        SystemSetting("Do Not Disturb", listOf("dnd", "do not disturb", "silence", "focus"), Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS),
        SystemSetting("Battery", listOf("battery", "power", "saver"), Intent.ACTION_POWER_USAGE_SUMMARY),
        SystemSetting("Storage", listOf("storage", "space", "memory"), Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        SystemSetting("Apps", listOf("apps", "applications", "default apps"), Settings.ACTION_APPLICATION_SETTINGS),
        SystemSetting("Notifications", listOf("notifications", "alerts"), "android.settings.ALL_APPS_NOTIFICATION_SETTINGS"),
        SystemSetting("Location", listOf("location", "gps"), Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        SystemSetting("Security", listOf("security", "lock", "fingerprint", "password", "pin"), Settings.ACTION_SECURITY_SETTINGS),
        SystemSetting("Privacy", listOf("privacy", "permissions"), Settings.ACTION_PRIVACY_SETTINGS),
        SystemSetting("Accessibility", listOf("accessibility", "talkback"), Settings.ACTION_ACCESSIBILITY_SETTINGS),
        SystemSetting("Languages & input", listOf("language", "keyboard", "input"), Settings.ACTION_LOCALE_SETTINGS),
        SystemSetting("Date & time", listOf("date", "time", "timezone", "clock"), Settings.ACTION_DATE_SETTINGS),
        SystemSetting("Wallpaper", listOf("wallpaper", "background"), Intent.ACTION_SET_WALLPAPER),
        SystemSetting("Developer options", listOf("developer", "usb debugging", "adb"), Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        SystemSetting("About phone", listOf("about", "phone", "android version", "device"), Settings.ACTION_DEVICE_INFO_SETTINGS),
    )

/** Android settings pages that what's typed names: by the start of their name, or a word on them. */
internal fun searchSettings(query: String): List<SystemSetting> {
    val q = query.trim().lowercase()
    if (q.length < 2 || q.startsWith("/")) return emptyList()
    return SYSTEM_SETTINGS.filter { s -> s.label.lowercase().startsWith(q) || s.words.any { it.startsWith(q) || (q.length >= 4 && q in it) } }.take(3)
}

private fun open(
    context: Context,
    intent: Intent,
) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { Log.w("search", "nothing opens $intent", it) }.isSuccess

/** Settings pages that match, on one card: a tap opens the page. */
@Composable
internal fun SettingsCard(
    settings: List<SystemSetting>,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    ResultCard(
        *settings
            .map { s ->
                @Composable {
                    ResultRow(
                        s.label,
                        "Android settings",
                        icon = { RowIcon(Icons.Gear, Palette.tonal) },
                        onClick = {
                            // Some phones leave a page out: Android's settings home instead.
                            if (!open(context, Intent(s.action))) open(context, Intent(Settings.ACTION_SETTINGS))
                            onDone()
                        },
                    )
                }
            }.toTypedArray(),
    )
}

/** An app that searches what's typed in itself, as Searcho offers them. */
internal class InAppSearch(
    val pkg: String,
    val intent: (String) -> Intent,
)

private val IN_APP_SEARCH =
    listOf(
        InAppSearch("com.google.android.youtube") { q -> Intent(Intent.ACTION_SEARCH).putExtra(SearchManager.QUERY, q) },
        InAppSearch("com.google.android.apps.maps") { q -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(q))) },
        InAppSearch("com.android.vending") { q -> Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(q))) },
        InAppSearch("com.reddit.frontpage") { q -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.reddit.com/search/?q=" + Uri.encode(q))) },
        InAppSearch("com.spotify.music") { q -> Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:" + Uri.encode(q))) },
    )

/** The installed apps that can search what's typed themselves. */
internal fun inAppSearches(runtime: Runtime): List<Pair<InAppSearch, AndroidApp>> =
    IN_APP_SEARCH.mapNotNull { s -> runtime.androidApps.apps.firstOrNull { it.component.packageName == s.pkg }?.let { s to it } }

/** [apps] that search [query] themselves, as chips with each app's icon and name; more than fit scroll. */
@Composable
internal fun InAppSearchChips(
    runtime: Runtime,
    apps: List<Pair<InAppSearch, AndroidApp>>,
    query: String,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((search, app) in apps) {
            val icon = runtime.androidApps.icons[app.key]
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(LauncherStyle.shape(12.dp))
                    .background(Palette.surface)
                    .clickable {
                        open(context, search.intent(query.trim()).setPackage(search.pkg))
                        onDone()
                    }.padding(start = 10.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) {
                    Image(icon, null, Modifier.size(24.dp))
                } else {
                    Box(Modifier.size(24.dp).clip(CircleShape).background(Palette.tonal), contentAlignment = Alignment.Center) {
                        BasicText(initials(app.label).take(1), style = Mono.copy(fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))
                    }
                }
                BasicText(app.label, Modifier.padding(start = 8.dp), style = Mono.copy(fontSize = TextSize.Item), maxLines = 1)
            }
        }
    }
}

/** A quick toggle: what it shows and what a tap does; [on] is null for ones that open a panel. */
private class Toggle(
    val label: String,
    val icon: ImageVector,
    val on: Boolean?,
    val tap: () -> Unit,
)

/**
 * Searcho's "/" toggles: the torch, and Android's own panels for Wi-Fi, the internet, Bluetooth,
 * volume and Do Not Disturb, which apps may open but not switch.
 */
@Composable
internal fun QuickToggles(
    framed: Boolean = true,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val cameras = remember(context) { context.getSystemService(CameraManager::class.java) }
    val torchId = remember(cameras) { runCatching { cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } }.getOrNull() }
    var torch by remember { mutableStateOf(false) }
    DisposableEffect(cameras, torchId) {
        val callback =
            object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(
                    id: String,
                    enabled: Boolean,
                ) {
                    if (id == torchId) torch = enabled
                }
            }
        runCatching { cameras.registerTorchCallback(callback, null) }
        onDispose { runCatching { cameras.unregisterTorchCallback(callback) } }
    }
    fun panel(action: String) = {
        open(context, Intent(action))
        onDone()
    }
    val haptics = rememberHaptics()
    val toggles =
        listOfNotNull(
            torchId?.let { id -> Toggle("Torch", Icons.Torch, torch) { runCatching { cameras.setTorchMode(id, !torch) } } },
            Toggle("Wi-Fi", Icons.Wifi, null, panel(Settings.Panel.ACTION_WIFI)),
            Toggle("Internet", Icons.Globe, null, panel(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)),
            Toggle("Bluetooth", Icons.Bluetooth, null, panel(Settings.ACTION_BLUETOOTH_SETTINGS)),
            Toggle("Volume", Icons.Volume, null, panel(Settings.Panel.ACTION_VOLUME)),
            Toggle("Do not disturb", Icons.DoNotDisturb, null, panel(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)),
        )
    // A card as the other results are; on the glance card, just the row.
    Row(Modifier.fillMaxWidth().then(if (framed) Modifier.padding(vertical = 6.dp).clip(LauncherStyle.shape(28.dp)).background(Palette.surface).padding(vertical = 12.dp) else Modifier)) {
        for (t in toggles) {
            Column(
                Modifier.weight(1f).clip(LauncherStyle.shape(16.dp)).clickable {
                    // The torch flips here; the others open their panel.
                    t.on?.let { haptics.toggle(!it) }
                    t.tap()
                }.padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // On is the accent, as a switch's track; off, a tonal circle.
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(if (t.on == true) Palette.accent else Palette.tonal),
                    contentAlignment = Alignment.Center,
                ) { Image(t.icon, t.label, Modifier.size(22.dp), colorFilter = ColorFilter.tint(if (t.on == true) Palette.onAccent else Palette.foreground)) }
                // On the glance card there's room for the circles only.
                if (framed) {
                    BasicText(
                        t.label,
                        Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
                        style = Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
