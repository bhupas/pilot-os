package dev.omalauncher.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.selected
import dev.omalauncher.linux.LinuxState
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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

/** Searches [query] in [app] itself; an app that doesn't take the search (an older version, say) at least opens. */
internal fun searchInApp(
    context: Context,
    runtime: Runtime,
    search: InAppSearch,
    app: AndroidApp,
    query: String,
) {
    if (query.isBlank() || !open(context, search.intent(query.trim()).setPackage(search.pkg))) runtime.androidApps.open(app)
}

/** The app that searches itself with package [pkg], if it's one the bar offers. */
internal fun inAppSearch(
    runtime: Runtime,
    pkg: String?,
) = pkg?.let { p -> inAppSearches(runtime).firstOrNull { it.first.pkg == p } }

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

/** The installed apps that can search what's typed themselves: the choices in settings › search and agents. */
internal fun inAppSearchChoices(runtime: Runtime): List<Pair<InAppSearch, AndroidApp>> =
    IN_APP_SEARCH.mapNotNull { s -> runtime.androidApps.apps.firstOrNull { it.component.packageName == s.pkg && it.profile == null }?.let { s to it } }

/** The ones by the bar: those picked in settings, in their order, or the first installed, at most [MAX_IN_APP_SEARCH]. */
internal fun inAppSearches(runtime: Runtime): List<Pair<InAppSearch, AndroidApp>> {
    val all = inAppSearchChoices(runtime)
    val picked = LauncherStyle.inAppSearch
    return (if (picked == null) all else picked.mapNotNull { pkg -> all.firstOrNull { it.first.pkg == pkg } }).take(MAX_IN_APP_SEARCH)
}

/** How many apps sit by the bar, so the pill stays short. */
internal const val MAX_IN_APP_SEARCH = 4

/**
 * The bar's shortcuts while searching, on the bar's card above the field, as a browser's: search the web, ask the agent,
 * "/" commands and apps that search themselves, as settings › home turns them on and orders them, tonal where Enter
 * goes. Before typing, the web or the agent becomes where Enter goes and an app opens; after, they search what's typed.
 */
@Composable
internal fun BarShortcuts(
    runtime: Runtime,
    state: LauncherState,
    onAsk: () -> Unit,
) {
    val context = LocalContext.current
    val query = state.query
    val typing = query.isNotBlank()
    val slash = query.trimStart().startsWith("/")
    val linux = runtime.bootstrap.state.collectAsState().value == LinuxState.Installed
    val agent = runtime.agents.default.takeIf { linux }
    // The engine Enter would search with; Google's when the agent has Enter.
    val engine = LauncherStyle.searchEngine ?: SearchEngine.Google
    val askHere = linux && LauncherStyle.searchEngine == null

    fun done() {
        state.query = ""
        state.closeNow()
    }

    // The web's or the agent's shortcut: what's typed is sent there, or before typing it becomes where Enter goes ([to], null
    // for the agent). In "/" mode it becomes so too, and takes the bar back out of it to what was typed after "/".
    fun target(
        to: SearchEngine?,
        send: () -> Unit,
    ) {
        state.appSearch = null
        if (slash) state.query = query.trimStart().removePrefix("/").trimStart()
        if (typing && !slash) send() else runtime.themes.setSearchEngine(to)
    }
    // Across the card, as wide as the field under it: the first over its agent's mark, the last over the mic.
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 7.dp, end = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (shortcut in LauncherStyle.barShortcuts) {
                when (shortcut) {
                    BarShortcut.Search ->
                        Chip("Search ${engine.label}", icon = { TargetIcon(engine.label, tint = shortcutInk(!askHere && !slash && state.appSearch == null)) }, selected = !askHere && !slash && state.appSearch == null) {
                            target(engine) {
                                webSearch(context, query)
                                done()
                            }
                        }
                    BarShortcut.Agent ->
                        if (agent != null) {
                            Chip("Ask $ASSISTANT", icon = { TargetIcon(ASSISTANT, tint = shortcutInk(askHere && !slash && state.appSearch == null)) }, selected = askHere && !slash && state.appSearch == null) { target(null, onAsk) }
                        }
                    // On while "/" is typed; tapped again, back to searching what was typed after it.
                    BarShortcut.Commands ->
                        Chip("Commands", icon = { ChipGlyph(Icons.Slash, lit = slash) }, selected = slash) {
                            state.query = if (slash) query.trimStart().removePrefix("/") else "/" + query.trimStart()
                        }
                    BarShortcut.Apps -> {
                        val apps = inAppSearches(runtime)
                        // Evenly among the others, no divider: one row of the same kind of buttons.
                        InAppSearchChips(runtime, apps, if (slash) "" else query, picked = state.appSearch, onPick = { state.appSearch = it }, onDone = ::done)
                    }
                }
            }
        }
    }
}

/** One round button among the bar's shortcuts: [icon] alone, [label] for screen readers, no fill behind it. */
@Composable
internal fun Chip(
    label: String,
    icon: @Composable () -> Unit,
    selected: Boolean = true,
    onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(44.dp)
            .pressScale(press)
            .clip(CircleShape)
            .clickable(press, LocalIndication.current, onClickLabel = label, onClick = onClick)
            .semantics {
                contentDescription = label
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) { icon() }
}

/** A search engine's or an agent's mark: [label]'s first letter in a ring, one color, the same for every one of them. */
@Composable
internal fun TargetIcon(
    label: String,
    size: androidx.compose.ui.unit.Dp = 22.dp,
    tint: androidx.compose.ui.graphics.Color = Palette.foreground,
) = Box(Modifier.size(size).border(1.5.dp, tint, CircleShape), contentAlignment = Alignment.Center) {
    BasicText(label.take(1).uppercase(), style = Mono.copy(fontSize = (size.value * 0.5f).sp, lineHeight = (size.value * 0.5f).sp, fontWeight = FontWeight.Bold, color = tint))
}

/** A glyph at a [Chip]'s icon size, in [ShortcutInk] unless it's where Enter goes ([lit]). */
@Composable
internal fun ChipGlyph(
    icon: ImageVector,
    lit: Boolean = false,
) = Image(icon, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(shortcutInk(lit)))

/** The shortcuts' one color: muted, and the foreground for where Enter goes, so the row reads as one. */
@Composable
internal fun shortcutInk(lit: Boolean) = animateColorAsState(if (lit) Palette.foreground else Palette.muted, Motion.fade(), label = "shortcut").value

/**
 * The apps that search what's typed themselves, as [Chip]s: each searches [query] in itself, or before typing becomes
 * where Enter goes ([picked], lit; tapped again, it lets go), as the web's and the agent's shortcuts do.
 */
@Composable
internal fun InAppSearchChips(
    runtime: Runtime,
    apps: List<Pair<InAppSearch, AndroidApp>>,
    query: String,
    picked: String? = null,
    onPick: (String?) -> Unit = {},
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    for ((search, app) in apps) {
        val lit = picked == search.pkg
        Chip("Search ${app.label}", icon = { AppMark(runtime, app, shortcutInk(lit)) }, selected = lit) {
            if (query.isBlank()) {
                onPick(if (lit) null else search.pkg)
            } else {
                searchInApp(context, runtime, search, app, query)
                onDone()
            }
        }
    }
}

/** An app as one of the bar's marks: its icon as a silhouette in [tint], or its initial while it has none. */
@Composable
internal fun AppMark(
    runtime: Runtime,
    app: AndroidApp,
    tint: androidx.compose.ui.graphics.Color,
) {
    val mask = runtime.androidApps.masks[app.key]
    if (mask != null) Image(mask, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(tint)) else TargetIcon(app.label, tint = tint)
}

/** A quick toggle: what it shows and what a tap does; [on] is null for ones that open a panel. */
private class Toggle(
    val label: String,
    val icon: ImageVector,
    val on: Boolean?,
    val tap: () -> Unit,
)

/** The camera with a flash, asked of Android once: asking every camera each time the toggles show takes a while. */
private var flashCameraId: String? = null
private var flashCameraAsked = false

private fun flashCamera(cameras: CameraManager): String? {
    if (!flashCameraAsked) {
        flashCameraId = runCatching { cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } }.getOrNull()
        flashCameraAsked = true
    }
    return flashCameraId
}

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
    val torchId = remember(cameras) { flashCamera(cameras) }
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
    // Whether each is on, as far as an app may know, read again each time the launcher comes back.
    var checks by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { checks++ }
    val wifi = remember(checks) { context.getSystemService(android.net.ConnectivityManager::class.java)?.let { cm -> cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) } == true }
    val bluetooth = remember(checks) { runCatching { context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled }.getOrNull() }
    val quiet = remember(checks) { context.getSystemService(android.app.NotificationManager::class.java)?.currentInterruptionFilter.let { it != null && it != android.app.NotificationManager.INTERRUPTION_FILTER_ALL } }
    val toggles =
        listOfNotNull(
            torchId?.let { id -> Toggle("Torch", Icons.Torch, torch) { runCatching { cameras.setTorchMode(id, !torch) } } },
            Toggle("Wi-Fi", Icons.Wifi, wifi, panel(Settings.Panel.ACTION_WIFI)),
            Toggle("Internet", Icons.Globe, null, panel(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)),
            Toggle("Bluetooth", Icons.Bluetooth, bluetooth, panel(Settings.ACTION_BLUETOOTH_SETTINGS)),
            Toggle("Volume", Icons.Volume, null, panel(Settings.Panel.ACTION_VOLUME)),
            Toggle("Do not disturb", Icons.DoNotDisturb, quiet, panel(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS)),
        )
    // A card as the other results are; on the glance card, just the row.
    Row(Modifier.fillMaxWidth().then(if (framed) Modifier.padding(vertical = 6.dp).clip(LauncherStyle.shape(28.dp)).background(Palette.surface).padding(vertical = 12.dp) else Modifier)) {
        for (t in toggles) {
            val press = remember { MutableInteractionSource() }
            Column(
                Modifier.weight(1f).pressScale(press).clip(LauncherStyle.shape(16.dp)).clickable(press, null) {
                    // The torch flips here; the others open their panel.
                    if (t.on != null) haptics.toggle(!t.on) else haptics.tick()
                    t.tap()
                }.padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // On is filled with the accent, as a switch's track; off, a thin ring, so on stands out at a glance.
                val on = t.on == true
                val fill by animateColorAsState(if (on) Palette.accent else Palette.accent.copy(alpha = 0f), Motion.fade(), label = "toggle")
                val ink by animateColorAsState(if (on) Palette.onAccent else Palette.foreground, Motion.fade(), label = "toggle ink")
                Box(
                    Modifier.size(46.dp).clip(CircleShape).background(fill).border(1.5.dp, if (on) Color.Transparent else Palette.border, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Image(t.icon, t.label, Modifier.size(22.dp), colorFilter = ColorFilter.tint(ink)) }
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
