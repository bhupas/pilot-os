package dev.omalauncher.ui

import android.content.Intent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.TerminalFont
import dev.omalauncher.linux.TerminalText
import dev.omalauncher.terminal.TerminalLibrary
import dev.omalauncher.theme.OmarchyTheme
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.ThemeDirs
import dev.omalauncher.theme.ThemeDownload
import dev.omalauncher.theme.ThemeInstall
import dev.omalauncher.theme.ThemeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Omarchy's Style menu: the theme, its background, how the home screen
 * draws itself and, with Linux, the terminal's text size.
 */
@Composable
fun StyleScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val store = runtime.themes
    val scope = rememberCoroutineScope()
    // Themes added in Linux since the launcher started.
    LaunchedEffect(Unit) { if (store.loaded) store.rescan() }
    var installOpen by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<OmarchyTheme?>(null) }
    val linux by runtime.bootstrap.state.collectAsState()
    // One thing at a time, as the phone's own Wallpaper & style: the theme, its wallpapers, the terminal's font.
    // Picking a theme goes on to its wallpapers.
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOfNotNull("theme", "wallpaper", "font".takeIf { linux == LinuxState.Installed })
    OverlayPanel("wallpaper and themes", onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            ToggleGroup(tabs, tab.coerceAtMost(tabs.lastIndex), Modifier.padding(top = 4.dp, bottom = 8.dp)) { tab = it }
            when (tab.coerceAtMost(tabs.lastIndex)) {
                0 ->
                    ThemeSection(
                        store,
                        onInstall = {
                            store.clearInstallError()
                            installOpen = true
                        },
                        onRemove = { removing = it },
                        onPicked = { tab = 1 },
                    )
                1 -> {
                    val current = store.current
                    if (current != null && !store.usesDevice) BackgroundSection(store, current) else DeviceBackground()
                }
                else -> TerminalSection(runtime.terminalFont, runtime.terminals, runtime.style)
            }
            // The look is a file in Linux too, which agents edit: say where.
            if (linux == LinuxState.Installed) {
                BasicText(
                    "Agents can change more of the look for you, or you can in ~/${StyleStore.GUEST_DIR}/style.toml; defaults.toml next to it lists every setting.",
                    Modifier.padding(start = 4.dp, top = 16.dp, end = 4.dp, bottom = 16.dp),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
        }
        if (installOpen) {
            TextDialog(
                "install theme",
                "",
                "install",
                hint = "A theme's GitHub repo. It replaces an installed theme of the same name.",
                onDismiss = { installOpen = false },
            ) { url ->
                installOpen = false
                scope.launch { store.install(url) }
            }
        }
        removing?.let { theme ->
            val builtIn = theme.dirs.size > 1
            ConfirmDialog(
                "Remove ${theme.title}?",
                if (builtIn) "Your changes to it go; the original stays." else "It's deleted from the phone and from Linux.",
                "remove",
                onDismiss = { removing = null },
            ) {
                removing = null
                scope.launch { store.remove(theme) }
            }
        }
    }
}

/** The bundled themes as swatches, the phone's own look first. */
@Composable
private fun ThemeSection(
    store: ThemeStore,
    onInstall: () -> Unit,
    onRemove: (OmarchyTheme) -> Unit,
    onPicked: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val current = store.current
    Spacer(Modifier.height(8.dp))
    ThemeGrid(
        store,
        onDevice = {
            store.useDevice()
            onPicked()
        },
    ) { theme ->
        // Recolors right away, then applies the full theme: its first background, like omarchy-theme-set, and the guest's configs.
        store.pick(theme)
        // Until all themes are downloaded, one that isn't there yet is fetched on its own.
        scope.launch { if (store.complete) store.applyPicked() else store.fetchPicked() }
        onPicked()
    }
    // One choice themes everything: say where it goes.
    BasicText(
        if (store.usesDevice) {
            "Home and widgets follow your phone's colors and wallpaper."
        } else {
            "For home, widgets and Linux at once."
        },
        Modifier.padding(top = 10.dp, start = 4.dp, end = 4.dp),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
    )
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) { ActionButton("install from GitHub", Palette.accent, onInstall) }
    InstallStatus(store)
    if (!store.complete) {
        DownloadPrompt(store.download, partial = store.themes.isNotEmpty()) { scope.launch { store.ensureRelease() } }
        Spacer(Modifier.height(8.dp))
    }
    if (current?.own != null) {
        val source = remember(current) { ThemeDirs.sourceOf(current) }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                source?.label ?: "Your own theme",
                Modifier.weight(1f),
                style = Mono.copy(color = Palette.muted),
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (source != null) ActionButton("update", Palette.accent) { scope.launch { store.update(current) } }
            ActionButton("remove", Palette.red) { onRemove(current) }
        }
    }
}

/** [theme]'s backgrounds, one of the user's own images, and handing it all to Android. */
@Composable
private fun BackgroundSection(
    store: ThemeStore,
    theme: OmarchyTheme,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { store.addBackground(uri) }
    }
    // An image the user added, long-pressed: its sheet, to remove it. The theme's own have none.
    var removing by remember { mutableStateOf<File?>(null) }
    // Keyed on the count too, so a removed one goes from the grid at once.
    var removed by remember { mutableIntStateOf(0) }
    // Keyed on the background too, so an image just added shows up.
    val backgrounds = remember(theme, store.background, removed) { theme.backgrounds() }
    removing?.let { file ->
        TileSheet("Wallpaper", "One you added", onDismiss = { removing = null }) {
            SheetRow(Icons.Delete, "Remove", color = Palette.red) {
                removing = null
                scope.launch {
                    store.removeBackground(file)
                    removed++
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    // As the themes above: large cards, two to a row, the picked one ringed; then one of the user's own images.
    val cards: List<@Composable (Modifier) -> Unit> =
        backgrounds.map { file ->
            @Composable { m: Modifier ->
                Thumbnail(file, selected = file == store.background, modifier = m, onLongClick = if (theme.isAdded(file)) ({ removing = file }) else null) {
                    scope.launch { store.setBackground(file) }
                }
            }
        } +
            // Omarchy's Install > Style > Background, with Android's image picker instead of a folder.
            @Composable { m: Modifier ->
                PickCard(null, false, m, { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(Icons.Plus, null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(Palette.foreground))
                        BasicText("Add image", Modifier.padding(top = 6.dp), style = Mono.copy(fontWeight = FontWeight.SemiBold))
                    }
                }
            }
    PickGrid(cards)
    Row(
        Modifier
            .fillMaxWidth()
            // Some phones (Android Go) have no live wallpaper picker.
            .clickable(enabled = !store.liveWallpaperActive) { runCatching { context.startActivity(store.liveWallpaperIntent()) } }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (store.liveWallpaperActive) {
            // SystemUI defers live-wallpaper color changes until the screen turns off.
            Image(Icons.Check, null, Modifier.padding(end = 10.dp).size(20.dp), colorFilter = ColorFilter.tint(Palette.green))
            BasicText(
                "Android's wallpaper and system colors follow the theme. System colors change after the screen turns off.",
                Modifier.weight(1f),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        } else {
            ActionButton("use as Android wallpaper and system colors", Palette.accent) { runCatching { context.startActivity(store.liveWallpaperIntent()) } }
        }
    }
}

/** With no theme, the launcher shows Android's wallpaper: its picker changes it. */
@Composable
private fun DeviceBackground() {
    val context = LocalContext.current
    GroupTitle("background")
    BasicText("Your phone's wallpaper", Modifier.padding(start = 8.dp), style = Mono.copy(color = Palette.muted))
    Row(Modifier.padding(vertical = 8.dp)) {
        ActionButton("change wallpaper", Palette.accent) {
            runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}

/** The terminals' font and the size they open at, on top of Android's font size, saved in style.toml; see [TerminalFont]. */
@Composable
private fun TerminalSection(
    font: TerminalFont,
    tiles: TerminalTiles,
    style: StyleStore,
) {
    LaunchedEffect(Unit) { font.refreshFamilies() }
    GroupTitle("terminal")
    // As settings' groups: the fonts on one card, a radio dot each, then the text size.
    Column(Modifier.fillMaxWidth().clip(LauncherStyle.shape(28.dp)).background(Palette.surface).padding(horizontal = 12.dp, vertical = 8.dp)) {
        // Only where this build has it (TerminalLibrary): a style.toml asking for it elsewhere gets foot.
        if (TerminalLibrary.available) {
            val builtIn = style.style[Style.TERMINAL_BUILT_IN]
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    BasicText("Opens in", style = Mono.copy(fontSize = TextSize.Item))
                    BasicText(
                        "Built-in: Pilot OS's own terminal, with the phone's keyboard as in any app. For terminals opened from now on.",
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                }
                ToggleGroup(listOf("foot", "built-in"), if (builtIn) 1 else 0) { i -> style.update { it.with(Style.TERMINAL_BUILT_IN, i == 1) } }
            }
            Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(Palette.border))
        }
        BasicText("Font", Modifier.padding(start = 8.dp, top = 6.dp, bottom = 2.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))
        for (family in font.families) SheetOption(family, family == font.family) { style.update { it.with(Style.TERMINAL_FONT, family) } }
        Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(Palette.border))
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                BasicText("Text size", style = Mono.copy(fontSize = TextSize.Item))
                // In portrait, where columns run short; landscape has plenty.
                val metrics = LocalContext.current.resources.displayMetrics
                BasicText(
                    "${TerminalFont.format(font.size).removeSuffix(".0")} pt · ${font.columns(minOf(metrics.widthPixels, metrics.heightPixels))} columns",
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
            // A size set in style.toml between these leaves none picked.
            ToggleGroup(TerminalText.entries.map { it.label }, TerminalText.entries.indexOfFirst { it.em == font.em }) { i ->
                style.update { it.with(Style.TERMINAL_TEXT, TerminalText.entries[i].em.toDouble()) }
            }
        }
        Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(Palette.border))
        val button = style.style[Style.KEYBOARD_BUTTON]
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { style.update { it.with(Style.KEYBOARD_BUTTON, !button) } }
                .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                BasicText("Keyboard button", style = Mono.copy(fontSize = TextSize.Item))
                BasicText(
                    "The ⌨ in the corner of Linux apps. Without it, the keyboard opens only when an app asks, like for a text field.",
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
            Switch(button)
        }
        val suggestions = style.style[Style.TERMINAL_SUGGESTIONS]
        Row(
            Modifier.fillMaxWidth().clickable { style.update { it.with(Style.TERMINAL_SUGGESTIONS, !suggestions) } }.padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                BasicText("Keyboard suggestions", style = Mono.copy(fontSize = TextSize.Item))
                BasicText(
                    "Suggestions, glide typing and dictation; text reaches the terminal a word at a time. From the next time the keyboard opens.",
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
            Switch(suggestions)
        }
    }
    TerminalPreview(font, tiles)
    BasicText(
        "For terminals opened from now on. More fonts come with pacman, like ttf-cascadia-code.",
        Modifier.padding(start = 8.dp, top = 8.dp, bottom = 16.dp),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
    )
}

/**
 * A real foot in the chosen [TerminalFont], as terminals will draw it. foot
 * keeps the family it started with, so a change starts another.
 */
@Composable
private fun TerminalPreview(
    font: TerminalFont,
    tiles: TerminalTiles,
) {
    val term = remember(font.family, font.size) { tiles.create(PREVIEW, font.size) }
    DisposableEffect(term) { onDispose { term.close() } }
    TerminalView(
        term,
        Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .height(160.dp)
            // Inset within the card so its corners don't cut into foot's pixels.
            .clip(LauncherStyle.shape(16.dp))
            .background(Palette.surface)
            .padding(8.dp),
        interactive = false,
    )
}

/** What the preview prints, without a cursor, then waits for it to be closed. */
private val PREVIEW =
    """
    printf '\033[?25l\033[32m~\033[0m \033[34m❯\033[0m ls\n\033[1;34mDocuments\033[0m  \033[1;34mProjects\033[0m  notes.md  \033[32mrun.sh\033[0m\n\033[32m~\033[0m \033[34m❯\033[0m cat greet.py\n\033[35mdef\033[0m \033[34mgreet\033[0m(name):  \033[90m# 0O 1lI {} [] <=\033[0m\n    \033[35mreturn\033[0m \033[32mf"hi {name}"\033[0m\n'
    exec sleep infinity
    """.trimIndent()

/** A choice of views as tabs (../docs/DESIGN_SYSTEM.md): [options] side by side on a rounded track, the picked one tonal. */
@Composable
internal fun ToggleGroup(
    options: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit,
) {
    val haptics = rememberHaptics()
    Row(modifier.clip(CircleShape).background(Palette.surface).padding(3.dp)) {
        options.forEachIndexed { i, option ->
            val active = i == selected
            BasicText(
                sentenceCase(option),
                Modifier
                    .clip(CircleShape)
                    .background(if (active) Palette.tonal else Color.Transparent)
                    .clickable {
                        // A small step, as a tab's: felt only when it changes.
                        if (!active) haptics.tick()
                        onSelect(i)
                    }
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                style = Mono.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
                softWrap = false,
            )
        }
    }
}

@Composable
private fun DownloadPrompt(
    state: ThemeDownload,
    /** Some themes are here already (first run fetches only the picked one). */
    partial: Boolean,
    onDownload: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText(
            if (partial) {
                "Omarchy's other themes are downloading from github.com/omacom/omarchy (~70 MB)."
            } else {
                "Omarchy's themes aren't installed yet. They're downloaded from github.com/omacom/omarchy (~70 MB)."
            },
            style = Mono,
        )
        when (state) {
            is ThemeDownload.Running -> BasicText("Downloading… ${state.megabytes} MB", style = Mono.copy(color = Palette.muted))
            is ThemeDownload.Failed -> {
                BasicText("Couldn't download them: ${state.message}", style = Mono.copy(color = Palette.red))
                ActionButton("retry", Palette.accent, onDownload)
            }
            ThemeDownload.Idle -> ActionButton("download themes", Palette.accent, onDownload)
        }
    }
}

/** A wallpaper as a picker card; unnamed, as phones show them (a theme's files are mostly named after the theme). */
@Composable
private fun Thumbnail(
    file: File,
    selected: Boolean,
    modifier: Modifier,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val image by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { decodeSampled(file, 480, 0)?.asImageBitmap() }
    }
    PickCard(null, selected, modifier, onClick, onLongClick = onLongClick) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}


/** How installing a theme from its repo is going; tapping a failure clears it. Nothing while idle. */
@Composable
internal fun InstallStatus(store: ThemeStore) {
    when (val state = store.installing) {
        is ThemeInstall.Running -> BasicText("Installing ${state.name}… ${state.megabytes} MB", style = Mono.copy(color = Palette.muted))
        is ThemeInstall.Failed -> BasicText("Install failed: ${state.message}", Modifier.clickable { store.clearInstallError() }, style = Mono.copy(color = Palette.red))
        ThemeInstall.Idle -> {}
    }
}
