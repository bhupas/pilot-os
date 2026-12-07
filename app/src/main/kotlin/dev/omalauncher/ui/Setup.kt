package dev.omalauncher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import androidx.compose.runtime.rememberCoroutineScope
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.Stage
import dev.omalauncher.theme.BundledTheme
import dev.omalauncher.theme.ThemeStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How many pages setup has before Start: the name, the look, the assistant and the permissions. */
private const val STEPS = 5

/**
 * The first-run screen, one step per page as Pixel's setup wizard: what to call the user, a theme, which AI
 * assistants to set up (at least one: this is an agentic launcher, so Linux and an assistant always install), then
 * the permissions, all asked for in one place. Start fetches the picked theme and opens the home screen; Linux
 * installs in the background, with its progress on home, in settings › Linux and the notification.
 */
@Composable
internal fun SetupScreen(runtime: Runtime) {
    val themes = runtime.themes
    // Claude Code, like Omarchy's default agent; the first picked becomes the launcher's default.
    var picked by rememberSaveable { mutableStateOf(listOf(AGENTS.first().bin)) }
    // On where the phone's GPU has a driver: it's checked before use, and apps stay in software if it fails.
    var gpu by rememberSaveable { mutableStateOf(runtime.gpu.supported) }
    var started by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(runtime.userName) }
    // The page showing, 0 until STEPS - 1.
    var step by rememberSaveable { mutableIntStateOf(0) }
    val permissions = rememberPermissions(setup = true)
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // Each theme starts downloading as it's selected, the default one right away.
    LaunchedEffect(Unit) { themes.prefetch(themes.picked) }

    // Only the picked theme now; the rest download in the background once home is up.
    fun fetchTheme() {
        error = null
        scope.launch {
            error = themes.fetchPicked()
            if (error == null) runtime.finishWelcome()
        }
    }

    fun start() {
        started = true
        runtime.userName(name)
        // Notifications were offered with the other permissions: the install doesn't ask again (rememberLinuxInstall).
        if (gpu) runtime.gpu.turnOnWithLinux()
        runtime.installLinux(AGENTS.filter { it.bin in picked })
        fetchTheme()
    }
    BackHandler(step > 0 && !started) { step-- }
    Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        // A fresh page each step: scrolled to the top, and sliding in.
        key(step, started) {
            Box(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.TopCenter,
            ) {
                Appear(0) {
                    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = Gutter, vertical = 32.dp)) {
                        when {
                            started -> ThemeDownloadProgress(themes.choices.firstOrNull { it.name == themes.picked }?.title ?: themes.picked, error)
                            step == 0 -> {
                                StepHeader(Icons.Pilot, "Welcome to Pilot OS", "An AI that makes widgets and apps, and uses your phone for you.")
                                // Optional: the assistant's chat greets the user by it.
                                Label("your name")
                                Spacer(Modifier.height(12.dp))
                                NameField(name) { name = it }
                            }
                            step == 1 -> {
                                StepHeader(Icons.Appearance, "Pick a look", "Colors and a wallpaper. Change it any time.")
                                // The theme, then its wallpaper, as Wallpaper & style has them; a pick goes on to the wallpaper.
                                var lookTab by rememberSaveable { mutableIntStateOf(0) }
                                ToggleGroup(listOf("theme", "wallpaper"), lookTab, Modifier.padding(bottom = 16.dp)) { lookTab = it }
                                if (lookTab == 0) {
                                    ThemeGrid(themes) {
                                        themes.pick(it)
                                        themes.prefetch(it.name)
                                        lookTab = 1
                                    }
                                } else {
                                    WallpaperPreview(themes)
                                }
                            }
                            step == 2 -> {
                                StepHeader(Icons.Apps, "Pick your home", "Change it any time.")
                                HomeStyleGrid(themes, rememberPickedWallpaper(themes))
                            }
                            step == 3 -> AssistantStep(picked, { picked = it }, runtime.gpu.family?.let { family -> GpuPick(family, gpu) { gpu = it } })
                            else -> {
                                StepHeader(Icons.Shield, "Allow what it uses", "So everything works later. Change them any time.")
                                PermissionList(permissions)
                            }
                        }
                    }
                }
            }
        }
        // The buttons stay in reach while the page scrolls.
        Appear(1) {
            when {
                started && error == null -> {}
                // Skipping keeps the theme's colors; the launcher tries the wallpapers again later.
                started -> StepButtons("skip", runtime::finishWelcome, "try again", ::fetchTheme)
                step < STEPS - 1 -> StepButtons(if (step > 0) "back" else null, { step-- }, "next", { step++ }, step)
                // Nothing is forced: once "allow all" went through them, or all are allowed, it's start.
                permissions.askedAll || permissions.missing.isEmpty() -> StepButtons("back", { step-- }, "start", ::start, step)
                else -> StepButtons("not now", ::start, "allow all", permissions::askAll, step)
            }
        }
    }
}

/**
 * A setup page's top, as Pixel's setup wizard has it: an icon in a tonal circle, a large headline and a muted
 * line on what the page is for. The step's content goes under it. Without an [icon], it's a page's large title
 * under its back bar (the Linux page).
 */
@Composable
private fun StepHeader(
    icon: ImageVector?,
    title: String,
    body: String,
    titleColor: Color = Palette.foreground,
) {
    Column(Modifier.padding(bottom = 28.dp)) {
        if (icon != null) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(Palette.tonal), contentAlignment = Alignment.Center) {
                Image(icon, null, Modifier.size(26.dp), colorFilter = ColorFilter.tint(Palette.foreground))
            }
            Spacer(Modifier.height(20.dp))
        }
        BasicText(title, style = Mono.copy(color = titleColor, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold))
        BasicText(body, Modifier.padding(top = 12.dp), style = Mono.copy(color = Subtle, fontSize = TextSize.Large, lineHeight = 22.sp))
    }
}

/**
 * A setup page's bottom bar, as Pixel's setup wizard has it: a dot per page above (the current [step] long),
 * then a text button at the start ([back], when there is one) and the page's main action as a pill at the end.
 */
@Composable
private fun StepButtons(
    back: String?,
    onBack: () -> Unit,
    next: String,
    onNext: () -> Unit,
    step: Int? = null,
) {
    Column(
        Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(start = Gutter - 12.dp, end = Gutter, top = 8.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // On a line of their own, so large text or a long label never squeezes the buttons into them.
        if (step != null) {
            Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(STEPS) { i -> Box(Modifier.size(width = if (i == step) 18.dp else 6.dp, height = 6.dp).clip(CircleShape).background(if (i == step) Palette.accent else Palette.border)) }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Unweighted, the main action is measured first and keeps its label; back gets what's left.
            Box(Modifier.weight(1f)) {
                if (back != null) {
                    BasicText(
                        sentenceCase(back),
                        Modifier.clip(CircleShape).clickable(onClick = onBack).padding(horizontal = 12.dp, vertical = 14.dp),
                        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Large, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            PrimaryButton(next, Modifier, onNext)
        }
    }
}

/** The assistant's page: which ones to set up (at least one), and what that takes. */
@Composable
private fun AssistantStep(
    picked: List<String>,
    onChange: (List<String>) -> Unit,
    gpu: GpuPick?,
) {
    StepHeader(Icons.Agent, "Your AI assistant", "It answers in search, builds apps and widgets, and uses your phone for you.")
    AgentPicker(picked, onChange)
    if (gpu != null) {
        Spacer(Modifier.height(12.dp))
        Choice(
            "Use the phone's GPU",
            "${gpu.family} · faster OpenGL and Vulkan apps · experimental",
            gpu.on,
            last = true,
            first = true,
        ) { gpu.onChange(!gpu.on) }
    }
    BasicText(
        "About 1 GB, downloaded in the background (best on Wi-Fi). Home is ready right away.",
        Modifier.padding(top = 16.dp).fillMaxWidth(),
        style = Mono.copy(color = Subtle, fontSize = TextSize.Small, lineHeight = 16.sp),
    )
}

/** What to call the user, on a card like setup's choices. */
@Composable
internal fun NameField(
    name: String,
    onName: (String) -> Unit,
) {
    BasicTextField(
        value = name,
        onValueChange = { onName(it.take(40)) },
        modifier = Modifier.fillMaxWidth().clip(LauncherStyle.shape(16.dp)).background(Palette.surface).padding(horizontal = 16.dp, vertical = 14.dp),
        singleLine = true,
        textStyle = Mono.copy(fontSize = TextSize.Item, color = Palette.foreground),
        cursorBrush = SolidColor(Palette.accent),
        decorationBox = { inner ->
            if (name.isEmpty()) BasicText("What should we call you? (optional)", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Item))
            inner()
        },
    )
}

/**
 * The coding agents to install with Linux, on one grouped card folded behind its first row: Claude Code is
 * picked already, and the others can be added later in settings. The first picked becomes the default.
 */
@Composable
internal fun AgentPicker(
    picked: List<String>,
    /** The bins picked after a tap: at least one, so the last one picked stays. */
    onChange: (List<String>) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val chevron by animateFloatAsState(if (open) 0f else 180f, label = "chevron")
    Column {
        // As a settings row that opens something: the chevron turns as the list folds out under it.
        Row(
            Modifier
                .fillMaxWidth()
                .groupedRow(first = true, last = !open)
                .clickable { open = !open }
                .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText("Choose assistants", style = Mono.copy(fontSize = TextSize.Item))
                BasicText(
                    if (open) "Pick one or more; add or remove them later in settings" else AGENTS.filter { it.bin in picked }.joinToString { it.name }.ifEmpty { "Pick one or more" },
                    style = Mono.copy(color = Subtle, fontSize = TextSize.Small),
                )
            }
            Image(Icons.Chevron, null, Modifier.size(24.dp).rotate(chevron), colorFilter = ColorFilter.tint(Palette.muted))
        }
        if (open) {
            AGENTS.forEachIndexed { i, agent ->
                Choice(agent.name, agent.description, agent.bin in picked, last = i == AGENTS.lastIndex) {
                    val bin = agent.bin
                    onChange(if (bin !in picked) picked + bin else if (picked.size > 1) picked - bin else picked)
                }
            }
        }
    }
}

/** After start: the picked theme's wallpaper downloading, or why it failed (the bottom bar retries or skips). */
@Composable
private fun ThemeDownloadProgress(
    theme: String,
    error: String?,
) {
    if (error == null) {
        StepHeader(Icons.Appearance, "Getting $theme ready…", "Your home screen opens in a moment.")
        Spinner()
        return
    }
    StepHeader(
        Icons.Appearance,
        "The theme didn't download",
        "Its colors apply anyway. It tries again later.",
        Palette.red,
    )
    BasicText(error, style = Mono.copy(color = Subtle, fontSize = TextSize.Small), maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/** The setup screen's GPU acceleration toggle, where the phone's GPU ([family]) has a driver; see [dev.omalauncher.linux.Gpu]. */
private class GpuPick(
    val family: String,
    val on: Boolean,
    val onChange: (Boolean) -> Unit,
)

/** A toggle as a row of the agent picker's card: [title], a one-line [description], and a check box; tonal while on (../docs/DESIGN_SYSTEM.md). */
@Composable
private fun Choice(
    title: String,
    description: String,
    on: Boolean,
    last: Boolean,
    first: Boolean = false,
    onToggle: () -> Unit,
) {
    val fill by animateColorAsState(if (on) Palette.tonal else Palette.surface, label = "choice")
    Row(
        Modifier
            .fillMaxWidth()
            .groupedRow(first = first, last = last, inset = 20.dp, fill = fill)
            .clickable(onClick = onToggle)
            .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(title, style = Mono.copy(fontSize = TextSize.Body, color = if (on) Palette.foreground else Palette.foreground.copy(alpha = 0.8f)))
            BasicText(description, style = Mono.copy(color = Subtle, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(12.dp))
        Check(on)
    }
}

@Composable
private fun Check(on: Boolean) {
    val fill by animateColorAsState(if (on) Palette.primary else Color.Transparent, label = "check")
    val shape = LauncherStyle.shape(6.dp)
    Box(
        Modifier.size(22.dp).clip(shape).background(fill).border(2.dp, if (on) Palette.primary else Palette.muted, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (on) Image(Icons.Check, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.background))
    }
}

/** The page's main action: a pill in the accent ([Palette.primary]), as wide as its parent unless [modifier] says otherwise. */
@Composable
internal fun PrimaryButton(
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onClick: () -> Unit,
) {
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(Palette.primary)
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(sentenceCase(label), style = Mono.copy(color = Palette.background, fontSize = TextSize.Item, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Linux setup's progress as a setup page (StepHeader), kept calm: which step of how many, one bar, and what's happening now; when it
 * stops, a plain word on why and one way on. The raw output waits behind "details".
 */
@Composable
internal fun LinuxProgress(
    state: LinuxState,
    agents: List<Agent>,
    onRetry: () -> Unit,
) {
    val failed = state as? LinuxState.Failed
    val working = state as? LinuxState.Installing
    val current = working?.stage ?: failed?.stage ?: Stage.Download
    val stages = setupStages(agents)
    val label = stageLabel(current, agents)
    // Shown on the Linux page, under its back bar: the headline is the page's title, with no setup icon over it.
    StepHeader(
        null,
        setupTitle(failed != null, agents),
        if (failed != null) {
            "It may have lost the connection. Trying again picks up where it stopped."
        } else {
            "Keep using your phone. You'll get a notification when it's ready."
        },
        if (failed != null) Palette.red else Palette.foreground,
    )
    val index = stages.indexOf(current).coerceAtLeast(0)
    Label("step ${index + 1} of ${stages.size}")
    Spacer(Modifier.height(10.dp))
    StepBar(stages.size, index, working?.progress, failed != null)
    Spacer(Modifier.height(14.dp))
    // What within the stage, said once: a step that's a closer "Installing …" than the stage's "installing apps and
    // tools" replaces it; figures ("312 of 830 MB · about 2 min left") or another step ("Setting up the keyboard")
    // go on a muted line under it.
    val detail = working?.step?.takeUnless { it.isBlank() || it.equals(label, ignoreCase = true) }
    val closer = detail != null && detail.none { it.isDigit() } && detail.substringBefore(' ').equals(label.substringBefore(' '), ignoreCase = true)
    BasicText(sentenceCase(if (closer) detail!! else label), style = Mono.copy(fontSize = TextSize.Item))
    if (detail != null && !closer) {
        BasicText(detail, Modifier.padding(top = 4.dp), style = Mono.copy(color = Subtle, fontSize = TextSize.Small, lineHeight = 16.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (failed != null) {
        Spacer(Modifier.height(28.dp))
        PrimaryButton("try again", onClick = onRetry)
    }
    Spacer(Modifier.height(16.dp))
    Details((working?.log ?: failed?.log.orEmpty()) + listOfNotNull(failed?.message))
}

/** Linux setup's stages: installing assistants only when some were picked. */
internal fun setupStages(agents: List<Agent>) = Stage.entries.filter { it != Stage.Agents || agents.isNotEmpty() }

/** What [stage] of Linux setup is doing, naming the assistants it installs. */
internal fun stageLabel(
    stage: Stage,
    agents: List<Agent>,
) = if (stage == Stage.Agents) "installing ${if (agents.size == 1) "your assistant" else "your assistants"}" else stage.label

/** Linux setup's headline, on its page and on home's card. */
internal fun setupTitle(
    failed: Boolean,
    agents: List<Agent>,
) = when {
    failed -> "Setup stopped"
    agents.isEmpty() -> "Setting up Linux"
    else -> "Setting up your AI assistant"
}

/** One segment per step: done ones filled, the current one as far as it got, or breathing while that's unknown. Home's setup card uses it too. */
@Composable
internal fun StepBar(
    count: Int,
    current: Int,
    progress: Float?,
    failed: Boolean,
) {
    val breath = rememberInfiniteTransition(label = "breath").animateFloat(0.3f, 0.9f, infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "breath")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(count) { i ->
            Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(Palette.border)) {
                val fill = Modifier.fillMaxHeight()
                when {
                    i < current -> Box(fill.fillMaxWidth().background(Palette.accent))
                    i > current -> {}
                    failed -> Box(fill.fillMaxWidth().background(Palette.red))
                    progress == null -> Box(fill.fillMaxWidth().graphicsLayer { alpha = breath.value }.background(Palette.accent))
                    else -> {
                        val shown by animateFloatAsState(progress.coerceIn(0f, 1f), label = "progress")
                        Box(fill.fillMaxWidth(shown).background(Palette.accent))
                    }
                }
            }
        }
    }
}

/** Material's circular progress indicator: an arc going round. */
@Composable
private fun Spinner() {
    val turn by rememberInfiniteTransition(label = "spinner").animateFloat(0f, 360f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "spinner")
    val color = Palette.accent
    Canvas(Modifier.size(36.dp)) { drawArc(color, turn, 270f, false, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round)) }
}

/** Setup's raw output, folded away until someone wants to know what happened. */
@Composable
private fun Details(log: List<String>) {
    if (log.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    // A text button (../docs/DESIGN_SYSTEM.md): accent, semibold, 48 tall.
    BasicText(
        if (open) "Hide details" else "Show details",
        Modifier.clip(CircleShape).clickable { open = !open }.padding(horizontal = 4.dp, vertical = 14.dp),
        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Body, fontWeight = FontWeight.SemiBold),
    )
    // Unfolds and folds away, as the chat's working line does, rather than cutting in.
    AnimatedVisibility(open, enter = expandVertically(Motion.spatial()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.fade())) {
        Column(Modifier.fillMaxWidth().clip(LauncherStyle.shape(16.dp)).background(Palette.surface).padding(12.dp)) {
            // Terminal output, so it stays monospace.
            for (line in log.takeLast(40)) {
                BasicText(line, style = Code.copy(color = Subtle, fontSize = TextSize.Small), maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * The theme picker, in setup and in Style: every theme as a large card, two to a row, each a small home screen in its
 * own colors (the clock, two tiles in its accents, the search bar) with its name, so the look can be judged before
 * picking; with [onDevice], the phone's own look first. A pick recolors everything at once.
 */
@Composable
internal fun ThemeGrid(
    themes: ThemeStore,
    onDevice: (() -> Unit)? = null,
    onPick: (BundledTheme) -> Unit,
) {
    val cards =
        listOfNotNull<@Composable (Modifier) -> Unit>(onDevice?.let { pick -> { m -> DeviceCard(themes.usesDevice, m, pick) } }) +
            themes.choices.map { theme -> { m -> ThemeCard(theme, theme.name == themes.picked && !themes.usesDevice, m) { onPick(theme) } } }
    PickGrid(cards)
}

/**
 * The picked theme's wallpaper, large, as soon as it's on the phone (setup fetches it when the theme is picked);
 * the theme's other wallpapers come with the rest of the themes, in Wallpaper & style.
 */
@Composable
private fun WallpaperPreview(themes: ThemeStore) {
    val name = themes.picked
    val image = rememberPickedWallpaper(themes)
    PickCard(themes.choices.firstOrNull { it.name == name }?.title ?: name, true, Modifier.fillMaxWidth(), onClick = {}, height = 420.dp) {
        val shown = image
        if (shown != null) {
            Image(shown, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            BasicText("Getting the wallpaper…", Modifier.align(Alignment.Center), style = Mono.copy(color = Palette.muted))
        }
    }
    BasicText(
        "Each theme has more wallpapers.",
        Modifier.padding(top = 12.dp, start = 8.dp),
        style = Mono.copy(color = Subtle, fontSize = TextSize.Small),
    )
}

/** The picked theme's first wallpaper, once it's on the phone (setup fetches it as the theme is picked). */
@Composable
private fun rememberPickedWallpaper(themes: ThemeStore): ImageBitmap? {
    val name = themes.picked
    val file by produceState(themes.firstBackground(name), name) {
        themes.prefetch(name).await()
        value = themes.firstBackground(name)
    }
    val image by produceState<ImageBitmap?>(null, file) {
        value = file?.let { f -> withContext(Dispatchers.IO) { decodeSampled(f, 720, 0)?.asImageBitmap() } }
    }
    return image
}

/**
 * The home styles side by side, each a small home screen in the theme's colors over [wallpaper], the one in use
 * ringed, and under them what the picked one is. Setup and settings › home show it; a tap picks.
 */
@Composable
internal fun HomeStyleGrid(
    themes: ThemeStore,
    wallpaper: ImageBitmap?,
) {
    // A phone's screen, a little shorter than this one's, so three fit side by side without towering.
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (layout in HomeLayout.entries) {
            PickCard(sentenceCase(layout.label), layout == LauncherStyle.home, Modifier.weight(1f), onClick = { themes.setHomeLayout(layout) }, aspect = PREVIEW_ASPECT) {
                if (wallpaper != null) Image(wallpaper, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                MiniHomeStyle(layout)
            }
        }
    }
    BasicText(
        when (LauncherStyle.home) {
            HomeLayout.Pages -> "Pages of widgets to swipe through."
            HomeLayout.Minimal -> "The terminal and the apps you use most."
            HomeLayout.Bar -> "The terminal and the search bar, nothing else."
        },
        Modifier.padding(top = 12.dp, start = 8.dp, end = 8.dp),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
    )
}

/** The home style previews' width to height. */
private const val PREVIEW_ASPECT = 0.6f

/**
 * A home style drawn small as it shows: the clock (in its style, if it's on), the terminal and what else the style has,
 * then the glance card (if it's on) and the search bar, which every style has at the bottom.
 */
@Composable
private fun MiniHomeStyle(layout: HomeLayout) {
    val glass = Palette.surface.copy(alpha = 0.92f)
    val ink = Palette.wallpaperText

    // A widget: its small label, then something in a color.
    @Composable
    fun tile(
        modifier: Modifier,
        accent: Color = Palette.accent,
    ) = Column(modifier.clip(LauncherStyle.shape(10.dp)).background(glass).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(width = 14.dp, height = 3.dp).clip(CircleShape).background(Palette.muted))
        Box(Modifier.fillMaxWidth(0.7f).height(5.dp).clip(CircleShape).background(accent))
    }

    // Home's terminal, on the widgets' card: fastfetch's Arch logo and lines, then a prompt.
    @Composable
    fun terminal(modifier: Modifier) =
        Column(modifier.fillMaxWidth().clip(LauncherStyle.shape(10.dp)).background(glass).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                val logo = Palette.accent
                Canvas(Modifier.size(14.dp)) {
                    drawPath(
                        androidx.compose.ui.graphics.Path().apply {
                            moveTo(size.width / 2, 0f)
                            lineTo(size.width, size.height)
                            lineTo(0f, size.height)
                            close()
                        },
                        logo,
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (w in listOf(0.8f, 0.55f, 0.7f)) Box(Modifier.fillMaxWidth(w).height(2.dp).clip(CircleShape).background(Palette.muted))
                }
            }
            Box(Modifier.size(width = 10.dp, height = 3.dp).clip(CircleShape).background(Palette.green))
        }

    // The clock as home draws it: two pills, or the time in large figures.
    @Composable
    fun clock(
        size: androidx.compose.ui.unit.TextUnit,
        shown: Boolean = true,
    ) {
        if (!shown) return
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally)) {
            val digits = Mono.copy(fontSize = size, lineHeight = size, fontWeight = FontWeight.ExtraBold)
            if (LauncherStyle.clockStyle == ClockStyle.Pills) {
                BasicText("9", Modifier.clip(CircleShape).background(Palette.primary).padding(horizontal = 7.dp), style = digits.copy(color = Palette.background))
                BasicText("41", Modifier.clip(CircleShape).background(Palette.tonal).padding(horizontal = 7.dp), style = digits.copy(color = Palette.foreground))
            } else {
                BasicText("9:41", style = digits.copy(color = ink))
            }
        }
    }
    // The minimal and search homes' one thing: the terminal, or the clock in its place.
    @Composable
    fun hero(
        size: androidx.compose.ui.unit.TextUnit,
        height: Dp,
    ) = when {
        LauncherStyle.hero == HERO_CLOCK -> clock(size * 1.4f, shown = true)
        LauncherStyle.hero.endsWith(".owl") -> tile(Modifier.fillMaxWidth().height(height))
        else -> terminal(Modifier.height(height))
    }
    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        when (layout) {
            HomeLayout.Pages -> {
                // The page dots, then page 1: the terminal over the calendar and the weather.
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) {
                    for (i in 0 until 3) Box(Modifier.size(width = if (i == 0) 8.dp else 3.dp, height = 3.dp).clip(CircleShape).background(ink.copy(alpha = if (i == 0) 0.8f else 0.4f)))
                }
                terminal(Modifier.height(56.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    tile(Modifier.weight(1f).height(46.dp))
                    tile(Modifier.weight(1f).height(46.dp), Palette.foreground)
                }
                Spacer(Modifier.weight(1f))
            }
            HomeLayout.Minimal -> {
                // The terminal or the clock (HomeHero), high or low, and the phone's apps by name as lines of large text.
                Spacer(Modifier.height(4.dp))
                if (!LauncherStyle.heroLow) hero(13.sp, 40.dp)
                Spacer(Modifier.weight(1f))
                for (w in listOf(0.55f, 0.75f, 0.45f, 0.65f)) {
                    Box(Modifier.padding(vertical = 2.dp).fillMaxWidth(w).height(6.dp).clip(CircleShape).background(ink.copy(alpha = 0.85f)))
                }
                if (LauncherStyle.heroLow) hero(13.sp, 40.dp)
            }
            HomeLayout.Bar -> {
                // The terminal or the clock, high on the screen or low; the rest left to the wallpaper.
                Spacer(Modifier.weight(0.7f))
                if (!LauncherStyle.heroLow) hero(20.sp, 56.dp)
                Spacer(Modifier.weight(1f))
                if (LauncherStyle.heroLow) hero(20.sp, 56.dp)
            }
        }
        // The bar's one card, on every style: the glance card's page over the field.
        Column(Modifier.fillMaxWidth().clip(LauncherStyle.shape(10.dp)).background(glass).padding(horizontal = 6.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(Palette.muted.copy(alpha = 0.5f)))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Box(Modifier.fillMaxWidth(0.6f).height(3.dp).clip(CircleShape).background(Palette.foreground.copy(alpha = 0.8f)))
                    Box(Modifier.fillMaxWidth(0.8f).height(2.dp).clip(CircleShape).background(Palette.muted))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(6.dp).border(1.dp, Palette.muted, CircleShape))
                Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(Palette.muted.copy(alpha = 0.6f)))
                Box(Modifier.size(width = 3.dp, height = 6.dp).clip(CircleShape).background(Palette.muted))
            }
        }
    }
}

/** [cards] two to a row, as the theme and wallpaper pickers lay them out. */
@Composable
internal fun PickGrid(cards: List<@Composable (Modifier) -> Unit>) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (row in cards.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (card in row) card(Modifier.weight(1f))
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * One choice in a picker of looks (themes, wallpapers): [content] on a rounded card [height] tall, ringed in the
 * accent while [selected], with [label] under it.
 */
@Composable
internal fun PickCard(
    label: String?,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    height: Dp = 172.dp,
    /** Width to height, in place of [height]. */
    aspect: Float? = null,
    /** Its actions, as a long press on a tile opens them; null for none. */
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val ring by animateColorAsState(if (selected) Palette.accent else Color.Transparent, label = "ring")
    Column(modifier.clip(LauncherStyle.shape(28.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .then(if (aspect != null) Modifier.aspectRatio(aspect) else Modifier.height(height))
                .border(3.dp, ring, LauncherStyle.shape(28.dp))
                .padding(5.dp)
                .clip(LauncherStyle.shape(24.dp))
                .background(Palette.surface),
            content = content,
        )
        if (label != null) {
            BasicText(
                label,
                Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp),
                style = Mono.copy(color = if (selected) Palette.accent else Palette.foreground, fontSize = TextSize.Item, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A theme as a small home screen in its colors. */
@Composable
private fun ThemeCard(
    theme: BundledTheme,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    fun color(key: String) = hexColor(theme.colors[key]) ?: Color.Gray
    MiniHome(theme.title, selected, modifier, onClick, color("background"), color("foreground"), listOf("accent", "green", "red", "yellow", "magenta").map(::color))
}

/** The phone's own look, as a theme card: its colors, its wallpaper. */
@Composable
private fun DeviceCard(
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) = MiniHome("Device default", selected, modifier, onClick, Palette.surface, Palette.foreground, List(5) { Palette.accent.copy(alpha = 1f - it * 0.15f) })

/** A small home screen drawn in [bg], [fg] and [accents]: the clock, two tiles, the search bar. */
@Composable
private fun MiniHome(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    bg: Color,
    fg: Color,
    accents: List<Color>,
) = PickCard(label, selected, modifier, onClick) {
    Column(Modifier.fillMaxSize().background(bg).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BasicText("9:41", style = Mono.copy(color = fg, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.Light))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (accent in accents.take(2)) {
                Column(Modifier.weight(1f).clip(LauncherStyle.shape(12.dp)).background(fg.copy(alpha = 0.08f)).padding(8.dp)) {
                    Box(Modifier.size(width = 22.dp, height = 4.dp).clip(CircleShape).background(fg.copy(alpha = 0.4f)))
                    Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(5.dp).clip(CircleShape).background(accent))
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth().height(24.dp).clip(CircleShape).background(fg.copy(alpha = 0.08f)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (accent in accents.take(4)) Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
        }
    }
}

/** A section's label on these pages: accent, sentence case, as settings' groups have them. */
@Composable
internal fun Label(text: String) {
    BasicText(sentenceCase(text), style = Mono.copy(color = Palette.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
}

/** Fades and slides content in, [index] steps after the screen appears; its space is kept from the start. */
@Composable
private fun Appear(
    index: Int,
    content: @Composable () -> Unit,
) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(120L + index * 110L)
        shown.animateTo(1f, tween(450))
    }
    Box(
        Modifier.graphicsLayer {
            alpha = shown.value
            translationY = (1f - shown.value) * 24.dp.toPx()
        },
    ) { content() }
}

/**
 * Secondary text on these screens. Some themes' dim colors match their surfaces
 * (white's dark_foreground is its lighter_background), so fade the foreground instead.
 */
private val Subtle get() = Palette.foreground.copy(alpha = 0.6f)

/** Side padding of the setup screens. */
private val Gutter = 24.dp
