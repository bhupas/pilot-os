package dev.omalauncher.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.linux.AUR
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.Package
import dev.omalauncher.linux.PackageDetails
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Search Arch Linux ARM's repos and the AUR, install or remove packages; empty search lists what's installed. */
@Composable
fun PackagesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val pacman = runtime.pacman
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Package?>(null) }
    var system by remember { mutableStateOf(false) }
    val revision = pacman.revision.intValue
    // (query, results): a result for an older query means a search is still running.
    val loaded by produceState<Pair<String, List<Package>>?>(null, query, revision) {
        val q = query.trim()
        if (q.isNotEmpty()) delay(350) // debounce typing
        value = q to (if (q.isEmpty()) pacman.installed() else pacman.search(q))
    }
    val searching = loaded?.first != query.trim()

    fun act(block: suspend () -> Boolean) {
        // New or removed .desktop files should show up in the drawer right away.
        scope.launch { if (block()) runtime.refreshApps() }
    }

    // Named as settings names it: the apps and tools Linux can install.
    OverlayPanel("Linux apps", onDismiss, contentWidth = ReadingWidth) {
        SearchField(query, onChange = { query = it }, onGo = {}, placeholder = "Search Linux apps and tools")
        val list = loaded?.second.orEmpty()
        val browsing = query.isBlank()
        // Browsing: suggestions not installed yet, then what the user added; the system's own packages on request.
        val names = list.map { it.name }.toSet()
        val suggested = if (browsing && !searching) SUGGESTED.filter { it.name !in names } else emptyList()
        val (core, added) = if (browsing) list.partition { it.name in pacman.core } else emptyList<Package>() to list

        // Each list on one grouped card, as settings' lists.
        fun LazyListScope.rows(packages: List<Package>) =
            // By repo too: a package in two repos (one the user added) is listed by pacman twice.
            itemsIndexed(packages, key = { _, p -> "${p.repo}/${p.name}" }) { i, pkg ->
                PackageRow(
                    pkg = pkg,
                    state = pacman.states[pkg.name] ?: JobState.Idle,
                    modifier = Modifier.groupedRow(first = i == 0, last = i == packages.lastIndex),
                    onOpen = { open = pkg },
                    onInstall = { act { pacman.install(pkg) } },
                )
            }
        LazyColumn(Modifier.padding(top = 4.dp)) {
            when {
                searching -> item(key = "status") { Status(if (browsing) "loading…" else "searching…") }
                !browsing -> item(key = "status") { Status(if (list.isEmpty()) "nothing matches" else "${list.size} results") }
            }
            // Suggestions as an app store's carousel of cards; what's installed as a list under them.
            if (suggested.isNotEmpty()) {
                item(key = "h:suggested") { GroupTitle("suggested") }
                item(key = "suggested") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(suggested, key = { it.name }) { pkg ->
                            SuggestedCard(
                                pkg = pkg,
                                state = pacman.states[pkg.name] ?: JobState.Idle,
                                onOpen = { open = pkg },
                                onInstall = { act { pacman.install(pkg) } },
                            )
                        }
                    }
                }
            }
            if (browsing && !searching) item(key = "h:installed") { GroupTitle("installed by you") }
            if (browsing && !searching && added.isEmpty()) item(key = "none") { Status("Nothing added yet") }
            rows(added)
            if (browsing && core.isNotEmpty()) {
                item(key = "h:system") {
                    BasicText(
                        if (system) "Hide system packages" else "Show system packages (${core.size})",
                        Modifier.padding(top = 12.dp).clip(CircleShape).clickable { system = !system }.padding(horizontal = 8.dp, vertical = 14.dp),
                        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Body, fontWeight = FontWeight.SemiBold),
                    )
                }
                if (system) rows(core)
            }
            item(key = "note") {
                BasicText(
                    "Installing one updates Linux too, so it can take a while. Community (AUR) packages are shared by users " +
                        "and built on your phone: open one to see where it comes from.",
                    Modifier.padding(vertical = 12.dp),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
        }
    }
    // A page further in, over the list, which stays as it was: in from the end, and away on Back, as settings' pages.
    PageTransitionFor(open, enter = SubPageEnter, exit = PageExit) { pkg ->
        // Back returns to the list, with its search as it was.
        BackHandler(enabled = open != null) { open = null }
        PackageDetailsPage(runtime, pkg, act = { act(it) }, onDismiss = { open = null })
    }
}

/** How the list is doing: loading, how many results, nothing yet. */
@Composable
private fun Status(text: String) =
    BasicText(sentenceCase(text), Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))

/** Worth having on a phone's Linux, for people who don't know package names yet; all in Arch's repos. */
private val SUGGESTED =
    listOf(
        "neovim" to "A fast, modern text editor for the terminal",
        "tmux" to "Keeps terminal sessions running, split into panes",
        "github-cli" to "GitHub from the terminal: repos, pull requests, issues",
        "yt-dlp" to "Downloads videos and audio from YouTube and more",
        "ffmpeg" to "Converts and edits video and audio files",
        "imagemagick" to "Resizes, converts and edits images from the terminal",
        "rclone" to "Syncs files with Google Drive, Dropbox and other clouds",
        "aria2" to "Fast downloads, torrents included",
        "nmap" to "Scans your network to see what's on it",
        "cmatrix" to "The Matrix's falling code, in your terminal",
    ).map { (name, what) -> Package(name, "", what, "extra", installed = false) }

/** One package: its name and what it is; installed ones open their page (to open, update or remove), others install in one tap. */
@Composable
private fun PackageRow(
    pkg: Package,
    state: JobState,
    modifier: Modifier,
    onOpen: () -> Unit,
    onInstall: () -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PackageIcon(pkg.name, 36.dp, Modifier.padding(end = 14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    BasicText(
                        pkg.name,
                        Modifier.weight(1f, fill = false),
                        style = Mono.copy(fontSize = TextSize.Item),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val small = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
                    BasicText(listOfNotNull(pkg.repo, pkg.version).joinToString(" "), Modifier.padding(start = 8.dp), style = small, maxLines = 1)
                    // Only in search results: everything in the installed list is.
                    if (pkg.installed && pkg.repo != null) {
                        BasicText("installed", Modifier.padding(start = 8.dp), style = small.copy(color = Palette.green), maxLines = 1)
                    }
                }
                if (pkg.description.isNotEmpty()) {
                    BasicText(
                        pkg.description,
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when {
                state is JobState.Working -> BasicText(sentenceCase("${state.action}…"), style = Mono.copy(color = Palette.muted))
                pkg.installed -> Image(Icons.Forward, null, Modifier.padding(horizontal = 8.dp).size(20.dp), colorFilter = ColorFilter.tint(Palette.muted))
                else -> ActionButton("install", Palette.accent, onInstall)
            }
        }
        JobLog(state)
    }
}

/** A suggestion as an app store's card: its letter, name and what it does, and installing it in one tap; a tap elsewhere opens its page. */
@Composable
private fun SuggestedCard(
    pkg: Package,
    state: JobState,
    onOpen: () -> Unit,
    onInstall: () -> Unit,
) {
    Column(Modifier.width(184.dp).clip(LauncherStyle.shape(28.dp)).background(Palette.surface).clickable(onClick = onOpen).padding(16.dp)) {
        PackageIcon(pkg.name, 44.dp)
        BasicText(
            pkg.name,
            Modifier.padding(top = 12.dp),
            style = Mono.copy(fontSize = TextSize.Item, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Three lines each, so the cards' buttons line up.
        BasicText(
            pkg.description,
            Modifier.padding(top = 2.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            maxLines = 3,
            minLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.padding(top = 12.dp).heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
            if (state is JobState.Working) {
                BasicText(sentenceCase("${state.action}…"), style = Mono.copy(color = Palette.muted))
            } else {
                ActionButton("install", Palette.accent, onInstall)
            }
        }
        JobLog(state, lines = 2)
    }
}

/** A package's stand-in for an icon, as stores draw apps without one: its first letter on a tonal rounded square. */
@Composable
private fun PackageIcon(
    name: String,
    size: Dp,
    modifier: Modifier = Modifier,
) = Box(modifier.size(size).clip(LauncherStyle.shape(size * 0.3f)).background(Palette.tonal), contentAlignment = Alignment.Center) {
    BasicText(name.firstOrNull()?.uppercase() ?: "?", style = Mono.copy(fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Bold))
}

/** One package, as an app store shows one: what it is, where it's from, and the one thing to do with it. */
@Composable
private fun PackageDetailsPage(
    runtime: Runtime,
    pkg: Package,
    act: (suspend () -> Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val pacman = runtime.pacman
    // Loaded again after an install or removal; the old details stay up meanwhile.
    val loaded by produceState<Result<PackageDetails>?>(null, pkg, pacman.revision.intValue) {
        val result = runCatching { pacman.details(pkg) }
        ensureActive() // a newer load took over
        value = result
    }
    // No page title: the header is the package, as an app store's page.
    OverlayPanel("", onDismiss, contentWidth = ReadingWidth, largeTitle = false) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            val details = loaded?.getOrNull()
            Header(pkg, details)
            when {
                loaded == null -> BasicText("Loading…", Modifier.padding(start = 4.dp, top = 20.dp), style = Mono.copy(color = Palette.muted))
                details == null ->
                    BasicText(
                        "Couldn't load the details: ${loaded?.exceptionOrNull()?.message ?: "unknown error"}",
                        Modifier.padding(start = 4.dp, top = 20.dp),
                        style = Mono.copy(color = Palette.red),
                    )
                else -> Actions(runtime, details, act)
            }
            val description = details?.description ?: pkg.description
            if (description.isNotEmpty()) {
                GroupTitle("about")
                BasicText(description, Modifier.padding(horizontal = 8.dp), style = Mono.copy(fontSize = TextSize.Item, lineHeight = 22.sp))
            }
            details?.let { Facts(it) }
        }
    }
}

/** The page's header: the package's letter large, its name, where it's from, its version and size, and whether it's installed. */
@Composable
private fun Header(
    pkg: Package,
    d: PackageDetails?,
) {
    val repo = d?.repo ?: pkg.repo
    val from =
        when {
            repo == AUR -> "AUR"
            repo != null -> repo
            d != null -> "installed here"
            else -> null
        }
    val installed = d?.installedVersion != null || (d == null && pkg.installed)
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        PackageIcon(pkg.name, 72.dp)
        Column(Modifier.weight(1f).padding(start = 18.dp)) {
            BasicText(pkg.name, style = Mono.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            val facts = listOfNotNull(from, (d?.version ?: pkg.version).ifEmpty { null }, d?.installedSize ?: d?.downloadSize).joinToString(" · ")
            if (facts.isNotEmpty()) BasicText(facts, Modifier.padding(top = 2.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            BasicText(
                if (installed) "Installed" else "Not installed",
                Modifier.padding(top = 2.dp),
                style = Mono.copy(color = if (installed) Palette.green else Palette.muted, fontSize = TextSize.Small),
            )
        }
    }
}

/** The one thing to do with the package (install, update or open) as the page's main button, removing it beside it. */
@Composable
private fun Actions(
    runtime: Runtime,
    d: PackageDetails,
    act: (suspend () -> Boolean) -> Unit,
) {
    val pacman = runtime.pacman
    val state = pacman.states[d.name] ?: JobState.Idle
    val installed = d.installedVersion != null
    // The last update check knows of repo updates the local databases may not have yet.
    val update = installed && d.repo != null && (d.hasUpdate || (d.repo != AUR && d.name in runtime.updates.pending?.packages.orEmpty()))
    val app = runtime.linuxApps.firstOrNull { it.id in d.apps }
    val target = Package(d.name, d.version, d.description, d.repo, installed)
    var confirmRemove by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        val removable = installed && state !is JobState.Working && d.name !in pacman.core
        if (removable) ActionButton("remove", Palette.red) { confirmRemove = true }
        if (removable) Spacer(Modifier.width(8.dp))
        val main = Modifier.weight(1f)
        when {
            state is JobState.Working -> BasicText(sentenceCase("${state.action}…"), style = Mono.copy(color = Palette.muted))
            !installed -> PrimaryButton("install", main) { act { pacman.install(target) } }
            update -> PrimaryButton("update", main) { act { pacman.install(target) } }
            app != null -> PrimaryButton("open", main) { runtime.launch(app) }
        }
    }
    if (installed && state !is JobState.Working && d.name in pacman.core) {
        BasicText("Required by the system, so it stays", Modifier.padding(start = 4.dp, top = 8.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
    if (!installed || update) {
        BasicText(
            if (d.repo == AUR) {
                "Updates the system, then builds it on the phone from a user-submitted PKGBUILD: look that over on the AUR page first."
            } else {
                "Also updates the rest of the system, so it can take a while."
            },
            Modifier.padding(start = 4.dp, top = 8.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
    }
    JobLog(state, lines = 6)
    if (confirmRemove) {
        ConfirmDialog(
            "Remove ${d.name}?",
            "This also removes the packages it pulled in that nothing else needs.",
            "remove",
            onDismiss = { confirmRemove = false },
        ) {
            confirmRemove = false
            act { pacman.remove(d.name) }
        }
    }
}

/** What's known about the package, as info rows: version, origin, size, license, website, what it needs; the AUR's figures for its packages. */
@Composable
private fun Facts(d: PackageDetails) {
    val uri = LocalUriHandler.current

    // Web links only: a package's URL is whatever its packager wrote.
    fun web(url: String): (() -> Unit)? = if (url.startsWith("https://") || url.startsWith("http://")) ({ runCatching { uri.openUri(url) } }) else null

    val version =
        when (d.installedVersion) {
            null -> d.version
            d.version -> "${d.version} · installed"
            else -> "${d.version} · ${d.installedVersion} installed"
        }
    val from =
        when (d.repo) {
            AUR -> "AUR · user-submitted"
            null -> "installed here · in neither the repos nor the AUR"
            else -> "${d.repo} repository"
        }
    val size = listOfNotNull(d.downloadSize?.let { "$it download" }, d.installedSize?.let { "$it installed" }).joinToString(" · ")
    Group(
        "details",
        *listOfNotNull<@Composable () -> Unit>(
            { InfoRow(Icons.Info, "version", version) },
            { InfoRow(Icons.Folder, "from", from) },
            size.takeIf { it.isNotEmpty() }?.let { s -> @Composable { InfoRow(Icons.File, "size", s) } },
            d.licenses.takeIf { it.isNotEmpty() }?.let { l -> @Composable { InfoRow(Icons.TextFile, "license", l.joinToString(", ")) } },
            d.url.takeIf { it.isNotEmpty() }?.let { u -> @Composable { InfoRow(Icons.Globe, "website", u, web(u)) } },
        ).toTypedArray(),
    )
    if (d.depends.isNotEmpty()) {
        val shown = d.depends.take(MAX_DEPENDS)
        val more = d.depends.size - shown.size
        Group(
            "depends on",
            {
                InfoRow(
                    Icons.Apps,
                    "${d.depends.size} package${if (d.depends.size == 1) "" else "s"}",
                    shown.joinToString(", ") + if (more > 0) ", +$more more" else "",
                )
            },
        )
    }
    if (d.repo == AUR) {
        Group(
            "AUR",
            { InfoRow(Icons.Check, "votes", "${d.votes ?: 0} · popularity ${String.format(Locale.ROOT, "%.2f", d.popularity ?: 0.0)}") },
            {
                val date = d.lastModified?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it * 1000)) } ?: "unknown"
                InfoRow(Icons.Calendar, "last updated", date)
            },
            { InfoRow(Icons.Globe, "AUR page", "the PKGBUILD, comments and maintainer", web("https://aur.archlinux.org/packages/" + Uri.encode(d.name))) },
        )
    }
}

/** A fact on a details card, as libadwaita's property rows: a small label over its value; a link with [onClick]. */
@Composable
private fun InfoRow(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Column(Modifier.weight(1f)) {
            BasicText(sentenceCase(label), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            BasicText(value, style = Mono.copy(fontSize = TextSize.Item))
        }
        if (onClick != null) Image(Icons.Forward, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.muted))
    }
}

/** Dependencies listed by name before "+N more". */
private const val MAX_DEPENDS = 8
