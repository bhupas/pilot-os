package dev.omalauncher.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.Runtime
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Background
import dev.omalauncher.linux.PhoneStorage
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Everything about the optional Linux system in one place: what it adds and
 * an install button, the install's progress, or, once installed, its size,
 * updates and GPU, and a way to remove it. Every feature that needs Linux opens this.
 */
@Composable
fun LinuxScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val state by runtime.bootstrap.state.collectAsState()
    // The install's progress is a setup page with its own headline (LinuxProgress), so no title above it.
    val progress = state is LinuxState.Installing || state is LinuxState.Failed
    OverlayPanel(if (progress) "" else "linux", onDismiss, contentWidth = ReadingWidth, largeTitle = !progress) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
            when (val s = state) {
                LinuxState.Checking -> BasicText("checking…", style = Mono.copy(color = Palette.muted))
                LinuxState.NotInstalled -> InstallOffer(runtime)
                is LinuxState.Installing, is LinuxState.Failed -> LinuxProgress(s, runtime.bootstrap.chosenAgents, runtime::retryLinux)
                LinuxState.Installed -> Installed(runtime)
                LinuxState.Removing -> BasicText("Removing Linux…", style = Mono.copy(color = Palette.muted))
            }
        }
    }
}

/**
 * Starts the Linux install and asks (Android 13+) to post notifications: the foreground
 * service's notification shows the install's progress and that Linux is running.
 * The install doesn't wait for the answer. The welcome asks with its other permissions instead.
 */
@Composable
fun rememberLinuxInstall(runtime: Runtime): (List<String>) -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return { bins ->
        runtime.installLinux(AGENTS.filter { it.bin in bins })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun InstallOffer(runtime: Runtime) {
    var picked by rememberSaveable { mutableStateOf(listOf(AGENTS.first().bin)) }
    val install = rememberLinuxInstall(runtime)
    BasicText("Linux and the AI assistant", style = Mono.copy(fontSize = TextSize.Title, fontWeight = FontWeight.SemiBold))
    Spacer(Modifier.height(8.dp))
    BasicText(
        "For the terminal, Linux apps and the AI assistant. About 1 GB, installed in the background.",
        style = Mono.copy(color = Palette.muted, lineHeight = 20.sp),
    )
    Spacer(Modifier.height(20.dp))
    // Above the agent list, so it's in reach without scrolling.
    val agents = AGENTS.filter { it.bin in picked }
    PrimaryButton(
        when (agents.size) {
            0 -> "Install Linux"
            1 -> "Install Linux and ${agents[0].name}"
            else -> "Install Linux and ${agents.size} assistants"
        },
    ) { install(picked) }
    Spacer(Modifier.height(16.dp))
    AgentPicker(picked) { picked = it }
}

/**
 * Linux once it's there, as a Google settings page: a status header (ready, and how much room it takes), the
 * system's settings grouped below it, and removing it last, in red, behind a yes/no.
 */
@Composable
private fun Installed(runtime: Runtime) {
    var used by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { used = withContext(Dispatchers.IO) { diskUsage(runtime.proot.rootfs) } }
    // At most every few hours on its own (SystemUpdates), so the updates row has something to say.
    LaunchedEffect(Unit) { runtime.updates.check() }
    var confirm by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(LauncherStyle.shape(28.dp)).background(Palette.surface).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(Palette.tonal), contentAlignment = Alignment.Center) {
            Image(Icons.Terminal, null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(Palette.foreground))
        }
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            BasicText("Linux is ready", style = Mono.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold))
            BasicText(
                "Pilot OS Linux · " + (used?.let { "${formatSize(it)} on this phone" } ?: "measuring…"),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }
    }
    GroupTitle("system")
    if (runtime.gpu.supported) {
        GroupCard({ UpdatesRow(runtime) }, { GpuRow(runtime) }, { FastSyscallsRow(runtime) })
    } else {
        GroupCard({ UpdatesRow(runtime) }, { FastSyscallsRow(runtime) })
    }
    GroupTitle("like a computer")
    GroupCard({ PhoneStorageRow() }, { BackgroundRow() })
    Spacer(Modifier.height(12.dp))
    GroupCard({
        Row(
            Modifier.fillMaxWidth().clickable { confirm = true }.padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.padding(end = 14.dp).size(36.dp).clip(CircleShape).background(Palette.red.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                Image(Icons.Delete, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.red))
            }
            Column(Modifier.weight(1f)) {
                BasicText("Remove Linux", style = Mono.copy(color = Palette.red, fontSize = TextSize.Item))
                BasicText(used?.let { "Frees ${formatSize(it)}; you can install it again later" } ?: "You can install it again later", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
    })
    Spacer(Modifier.height(24.dp))
    if (confirm) {
        ConfirmDialog(
            "Remove Linux?",
            "Deletes Linux apps, assistants, packages and everything in /root, like Downloads. " +
                "Themes, wallpapers, widgets and your home screen stay.",
            "remove",
            onDismiss = { confirm = false },
        ) {
            confirm = false
            runtime.removeLinux()
        }
    }
}

/** Pending pacman and agent updates from the last check, as settings shows them; "update all" runs them as one job. */
@Composable
private fun UpdatesRow(runtime: Runtime) {
    val updates = runtime.updates
    val pending = updates.pending
    val job = updates.job
    val error = pending?.error
    val scope = rememberCoroutineScope()
    val status =
        when {
            job is JobState.Working -> "Updating…"
            updates.checking -> "Checking…"
            pending == null -> "Not checked yet"
            error != null -> sentenceCase(error)
            pending.count == 0 -> "Up to date"
            else ->
                listOfNotNull(
                    pending.packages.size.takeIf { it > 0 }?.let { "$it package${if (it == 1) "" else "s"}" },
                    pending.tools.takeIf { it.isNotEmpty() }?.joinToString { it.name },
                ).joinToString(" · ") + " to update"
        }
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowIcon(Icons.Refresh)
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                BasicText("System updates", style = Mono.copy(fontSize = TextSize.Item))
                BasicText(status, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 3)
            }
            when {
                job is JobState.Working || updates.checking -> {}
                (pending?.count ?: 0) > 0 -> ActionButton("update all", Palette.accent, runtime::updateSystem)
                else -> ActionButton("check", Palette.muted) { scope.launch { updates.check(force = true) } }
            }
        }
        JobLog(job)
    }
}

/** Opt-in GPU acceleration for Linux apps, as a switch row; see [dev.omalauncher.linux.Gpu]. */
@Composable
private fun GpuRow(runtime: Runtime) {
    val gpu = runtime.gpu
    val state = gpu.state
    val working = state is JobState.Working
    val status =
        when {
            state is JobState.Working -> sentenceCase("${state.action}…")
            gpu.active -> "On · ${gpu.device ?: "GPU"} · for apps opened from now on"
            gpu.wanted && state is JobState.Failed -> "Off: the GPU failed its check after a system update"
            gpu.wanted -> "On · waiting for its check"
            state is JobState.Failed -> "The GPU failed its check; apps stay in software"
            else -> "Experimental · ${gpu.family ?: "GPU"} · faster OpenGL and Vulkan apps and games; terminal apps don't change"
        }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !working) { runtime.setGpu(!gpu.wanted) }
            .padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RowIcon(Icons.Bolt)
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                BasicText("GPU acceleration", style = Mono.copy(fontSize = TextSize.Item))
                BasicText(status, style = Mono.copy(color = if (gpu.active) Palette.green else Palette.muted, fontSize = TextSize.Small))
            }
            Switch(gpu.wanted)
        }
        if (gpu.wanted && state is JobState.Failed) {
            Row(Modifier.padding(start = 50.dp, top = 8.dp)) { ActionButton("retry", Palette.accent) { runtime.setGpu(true) } }
        }
        JobLog(state)
    }
}

/** proot's CPU pinning and fast lane, as a switch row; see [dev.omalauncher.linux.Proot.cpuPinning]. */
@Composable
private fun FastSyscallsRow(runtime: Runtime) {
    val proot = runtime.proot
    val on = proot.cpuPinning
    Row(
        Modifier.fillMaxWidth().clickable { proot.changeCpuPinning(!on) }.padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(Icons.Timer)
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            BasicText("Fast system calls", style = Mono.copy(fontSize = TextSize.Item))
            BasicText(
                if (on) "On · keeps Linux on one fast CPU core · for programs started from now on" else "Off · for programs started from now on",
                style = Mono.copy(color = if (on) Palette.green else Palette.muted, fontSize = TextSize.Small),
            )
        }
        Switch(on)
    }
}

/** Whether a system permission holds, read again whenever the screen comes back from the system's page for it. */
@Composable
private fun rememberGranted(check: () -> Boolean): Boolean {
    var granted by remember { mutableStateOf(check()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = check() }
    return granted
}

/** The phone's storage in Linux, at /sdcard and ~/Phone; see [PhoneStorage]. */
@Composable
private fun PhoneStorageRow() {
    val context = LocalContext.current
    val granted = rememberGranted { PhoneStorage.granted() }
    PermissionRow(
        Icons.Folder,
        "Phone storage",
        if (granted) "On · Downloads, Documents and photos at ~/Phone and /sdcard, for apps opened from now on" else "Let Linux apps open and save files in the phone's Downloads, Documents and photos",
        granted,
    ) {
        runCatching { context.startActivity(PhoneStorage.allowIntent(context)) }
    }
}

/** Linux keeps running when the launcher's in the background or the screen's off; see [Background]. */
@Composable
private fun BackgroundRow() {
    val context = LocalContext.current
    val granted = rememberGranted { Background.unrestricted(context) }
    PermissionRow(
        Icons.Bolt,
        "Keep running in the background",
        if (granted) "On · Android won't stop Linux to save battery" else "Android may stop Linux apps and downloads to save battery when Pilot OS isn't on screen",
        granted,
    ) {
        runCatching { context.startActivity(if (granted) Background.settingsIntent() else Background.allowIntent(context)) }
            .recoverCatching { context.startActivity(Background.settingsIntent()) }
    }
}

/** A row that turns on in a system page: green "on" once it is, an "allow" button until then. */
@Composable
private fun PermissionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    status: String,
    granted: Boolean,
    open: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            BasicText(title, style = Mono.copy(fontSize = TextSize.Item))
            BasicText(status, style = Mono.copy(color = if (granted) Palette.green else Palette.muted, fontSize = TextSize.Small))
        }
        if (!granted) ActionButton("allow", Palette.accent, open)
    }
}

/** Bytes in [dir], without following symlinks (the rootfs is full of absolute guest links). */
private fun diskUsage(dir: File): Long {
    var total = 0L
    runCatching {
        Files.walkFileTree(
            dir.toPath(),
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(
                    file: Path,
                    attrs: BasicFileAttributes,
                ): FileVisitResult {
                    if (attrs.isRegularFile) total += attrs.size()
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(
                    file: Path,
                    exc: IOException,
                ) = FileVisitResult.CONTINUE
            },
        )
    }
    return total
}

private fun formatSize(bytes: Long): String =
    if (bytes >= 1L shl 30) "%.1f GB".format(bytes / (1L shl 30).toDouble()) else "${bytes shr 20} MB"
