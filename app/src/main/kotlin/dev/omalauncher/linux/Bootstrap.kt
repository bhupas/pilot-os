package dev.omalauncher.linux

import android.content.Context
import android.system.Os
import android.util.Log
import dev.omalauncher.LauncherData
import dev.omalauncher.httpGet
import dev.omalauncher.upgrade.Provisioner
import dev.omalauncher.upgrade.StepJournal
import dev.omalauncher.wayland.KeyLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

private const val TAG = "bootstrap"
private const val ROOTFS_URL = "http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz"
private const val TARBALL = "ArchLinuxARM-aarch64-latest.tar.gz"

/**
 * x86_64 Arch Linux, for emulators (debug builds ship an x86_64 proot): its last bootstrap in gzip, as later
 * ones are zstd, which we can't unpack. The packages step refreshes the keyring and brings it up to date.
 */
private const val X86_ROOTFS_URL = "https://archive.archlinux.org/iso/2024.04.01/archlinux-bootstrap-x86_64.tar.gz"
private const val X86_TARBALL = "archlinux-bootstrap-2024.04.01-x86_64.tar.gz"
private val X86_MIRRORS = listOf("geo.mirror.pkgbuild.com", "mirrors.kernel.org/archlinux", "mirror.rackspace.com/archlinux")

/** Attempts per network step before setup (or an update) reports a failure. */
private const val NETWORK_TRIES = 3

/** How long `echo | cat` may take in the guest before setup calls the phone's kernel broken; it takes well under a second. */
private const val FORK_CHECK_SECONDS = 30L

/**
 * Omarchy's classic terminal apps. The Nerd Font glyphs come from the
 * symbols-only font: the full JetBrainsMono Nerd family is ~200 MB.
 * Changing this list needs a new id for the packages step.
 */
private val PACKAGES =
    listOf(
        "foot", "ttf-dejavu", "btop", "fastfetch", "ttf-jetbrains-mono", "ttf-nerd-fonts-symbols-mono",
        "neovim", "lazygit", "starship", "eza", "bat", "fd", "ripgrep", "fzf", "zoxide", "tmux", "gum", "jq", "tealdeer",
        "man-db", "less", "dua-cli", "inxi", "whois", "git", "bash-completion", "pulseaudio", "pulseaudio-alsa", "micro",
    )

/**
 * What agents reach for when they build something: Python for scripts, Node.js to run and check web apps'
 * JavaScript (they need no npm), unzip and which for what they download. Changing this list needs a new id
 * for the devtools step.
 */
private val DEV_PACKAGES = listOf("python", "python-pip", "nodejs", "unzip", "which")

/** A desktop web browser, as a computer has: Firefox draws on the GPU where Gpu turns it on. */
private val BROWSER_PACKAGES = listOf("firefox")

/** The keyring apps keep sign-ins in (VS Code, git's libsecret helper), on the session bus ([SessionBus]). */
private val KEYRING_PACKAGES = listOf("gnome-keyring")

/** Omarchy's Winamp-style player; not in Arch's ARM repos, but upstream ships an arm64 build. */
private const val CLIAMP_VERSION = "v2.3.0"
private const val CLIAMP_URL = "https://github.com/bjarneo/cliamp/releases/download/$CLIAMP_VERSION/cliamp-linux-"

/**
 * Firmware and kernel modules are useless under proot; pacman never unpacks them. Nor bwrap: the launcher binds
 * its shim there, and bubblewrap (which GTK 4 apps pull in) would otherwise fail on the file in its way.
 */
private const val NO_EXTRACT = "NoExtract = usr/lib/firmware/* usr/lib/modules/* usr/bin/bwrap"

/** What the bootstrap installs; the packages screen doesn't offer to remove these. */
val CORE_PACKAGES = (PACKAGES + DEV_PACKAGES).toSet()

/** The phases of a fresh install, in order: the setup screen's "step 2 of 5" and its label. */
enum class Stage(
    val label: String,
) {
    Download("downloading Linux"),
    Extract("unpacking Linux"),
    Configure("getting Linux ready"),
    Packages("installing apps and tools"),
    Agents("installing coding agents"),
}

/** Where the optional Linux system stands. The launcher works in every state; Linux features only when [Installed]. */
sealed interface LinuxState {
    data object Checking : LinuxState

    /** Never installed, or removed: nothing of it is on disk. */
    data object NotInstalled : LinuxState

    data class Installing(
        val stage: Stage,
        val step: String,
        val progress: Float?,
        val log: List<String>,
    ) : LinuxState

    /** An install, or an update that must finish before Linux runs, stopped; [Bootstrap.run] retries it. */
    data class Failed(
        val stage: Stage,
        val message: String,
        val log: List<String>,
    ) : LinuxState

    data object Installed : LinuxState

    data object Removing : LinuxState
}

/**
 * One idempotent change to the rootfs. Once it succeeds its [id] is recorded
 * and it doesn't run again; to bring a changed step to existing installs,
 * give it a new id. [network] steps of an update run in the background, so
 * an offline phone still reaches the home screen. [isDone], when set, reads
 * the step's state from disk instead of the journal.
 */
private class Step(
    val id: String,
    val stage: Stage,
    val label: String,
    val network: Boolean,
    /** A failure doesn't stop a fresh install: the system works without it, and it's retried later. */
    val optional: Boolean = false,
    val isDone: (() -> Boolean)? = null,
    val run: suspend () -> Unit,
)

/**
 * Sets up the Arch Linux ARM rootfs and keeps it current. A fresh install
 * runs every [steps] entry behind the setup screen; after an app update only
 * the new ones run, see [Step].
 */
class Bootstrap(
    private val context: Context,
    private val proot: Proot,
    private val agents: AgentStore,
    private val pacman: Pacman,
    /** The guest's files; see [Provisioner]. */
    private val provisioner: Provisioner,
) {
    private val _state = MutableStateFlow<LinuxState>(LinuxState.Checking)
    val state = _state.asStateFlow()

    val isInstalled get() = _state.value == LinuxState.Installed

    /** A fresh install is under way, not an update of an installed system. */
    val settingUp get() = !journal.setupComplete && choiceFile.exists()

    /**
     * An installed Linux on its way up: being checked or updated after the app started, not a fresh install, and not
     * failed or going away. What's asked of it meanwhile waits rather than offering the install.
     */
    val comingUp: Boolean
        get() = journal.setupComplete && _state.value.let { it == LinuxState.Checking || it == LinuxState.Installed || it is LinuxState.Installing }

    /** An install was started (and may still need to finish), or one finished. */
    val wanted get() = journal.setupComplete || choiceFile.exists() || File(proot.filesDir, "rootfs-ready").exists()

    /** Update steps running after the home screen is up; Idle when there are none. */
    private val _updates = MutableStateFlow<JobState>(JobState.Idle)
    val updates = _updates.asStateFlow()

    private val log = OutputTail(200)
    private val journal = StepJournal(File(proot.filesDir, "rootfs-steps.json"))

    /** The agents picked when installing Linux, one bin per line; its existence means an install was started. */
    private val choiceFile get() = File(proot.filesDir, "setup-agents")

    /** The coding agents setup installs, in the order they were listed. */
    val chosenAgents: List<Agent>
        get() = runCatching { choiceFile.readLines() }.getOrDefault(emptyList()).mapNotNull { bin -> AGENTS.find { it.bin == bin } }

    fun choose(picked: List<Agent>) {
        proot.filesDir.mkdirs()
        choiceFile.writeText(picked.joinToString("") { it.bin + "\n" })
    }

    private var stage = Stage.Download
    private var step = ""

    /** The proot we ship for this device is x86_64 (an emulator): x86_64 Arch Linux, not Arch Linux ARM. */
    private val x86 = File(context.applicationInfo.nativeLibraryDir).name == "x86_64"
    private val tarballName = if (x86) X86_TARBALL else TARBALL

    private val steps =
        listOf(
            Step("rootfs", Stage.Download, "Downloading Linux", network = true) { installRootfs() },
            Step("etc-2", Stage.Configure, "Writing its settings", network = false) { configure() },
            // Only before the first setup: a phone where Linux already runs can fork.
            Step("forks-1", Stage.Configure, "Checking that programs can start", network = false, isDone = { journal.setupComplete }) {
                checkForks()
            },
            Step("keyring-1", Stage.Configure, "Setting up package signing keys", network = false) {
                guest("pacman-key --init && pacman-key --populate ${if (x86) "archlinux" else "archlinuxarm"}")
            },
            // The ALARM image ships a kernel and firmware (~1 GB, split into sub-packages) we can't use.
            Step("no-kernel-1", Stage.Configure, "Removing parts a phone doesn't use", network = false) {
                guest("pacman -Rdd --noconfirm linux-aarch64 \$(pacman -Qq | grep ^linux-firmware); true")
            },
            // Systems set up before bwrap joined NoExtract: add it, so GTK 4 apps install. Listed with the other
            // configuring, so a fresh install's progress never steps back.
            Step("noextract-bwrap-1", Stage.Configure, "Configuring packages", network = false) { noExtractBwrap() },
            Step("machine-id-1", Stage.Configure, "Configuring packages", network = false) { writeMachineId() },
            Step("packages-1", Stage.Packages, "Installing the terminal and its apps", network = true) {
                try {
                    // The x86_64 bootstrap is from 2024: today's packages are signed by keys it doesn't have yet.
                    guest((if (x86) "pacman -Sy --noconfirm archlinux-keyring && " else "") + pacmanInstall(PACKAGES, refresh = true))
                } catch (e: IllegalStateException) {
                    // The next try starts on another mirror, with freshly downloaded databases.
                    if (Mirrors.downloadFailed(log.toList())) {
                        Mirrors.rotate(proot.rootfs, log.toList())
                        Mirrors.clearSyncDatabases(proot.rootfs)
                    }
                    throw e
                }
            },
            Step("keymap-1", Stage.Packages, "Setting up the keyboard", network = false, isDone = { proot.keymap.exists() }) { compileKeymap() },
            Step("cliamp-$CLIAMP_VERSION", Stage.Packages, "Installing the music player", network = true) { installCliamp() },
            // Before the agents, so they can build things from their first session; installed systems get it in the background.
            // -2 added pip; -1 is kept done on systems that ran it, and -2 adds what's missing.
            Step("devtools-2", Stage.Packages, "Installing Python and Node.js", network = true, optional = true) { guest(pacmanInstall(DEV_PACKAGES)) },
            // The packages apps are built from (see pilot-new-app), so the first app an agent makes needn't wait for them.
            Step("apptemplate-1", Stage.Packages, "Getting app building ready", network = true, optional = true) {
                provisioner.sync()
                guest("pilot-new-app --prepare")
            },
            // Last, being the biggest: setup's other steps don't wait on it, and installed systems get it in the background.
            Step("browser-1", Stage.Packages, "Installing the Firefox web browser", network = true, optional = true) { guest(pacmanInstall(BROWSER_PACKAGES)) },
            Step("keyring-1", Stage.Packages, "Installing the keyring for sign-ins", network = true, optional = true) { guest(pacmanInstall(KEYRING_PACKAGES)) },
            // Omarchy's themes were a step here ("omarchy-<ref>") until Linux became optional; ThemeStore fetches them now.
        )

    private fun Step.done() = isDone?.invoke() ?: (id in journal)

    /**
     * Runs the step; one that needs the network gets a few tries, since phone connections drop.
     * Retrying is cheap: pacman keeps what it already downloaded, and downloads resume.
     */
    private suspend fun Step.attempt() {
        repeat(if (network) NETWORK_TRIES - 1 else 0) { n ->
            try {
                return run()
            } catch (e: Exception) {
                log.add("${e.message}; trying again (${n + 2} of $NETWORK_TRIES)")
                kotlinx.coroutines.delay(5_000L * (n + 1))
            }
        }
        run()
    }

    /**
     * Launchers before the step journal marked a finished setup with files/rootfs-ready
     * (and the app packages with apps-vN). Such a system is set up: record what those
     * builds did, so only newer steps run. Never let it look like a fresh install.
     */
    private fun adoptLegacySetup() {
        val ready = File(proot.filesDir, "rootfs-ready")
        if (journal.setupComplete || !ready.exists()) return
        for (id in listOf("rootfs", "etc-1", "keyring-1", "no-kernel-1", "packages-1")) journal.mark(id)
        if (File(proot.rootfs, "usr/local/bin/cliamp").exists()) journal.mark("cliamp-$CLIAMP_VERSION")
        journal.completeSetup()
        proot.filesDir.listFiles { f -> f.name == "rootfs-ready" || f.name.startsWith("apps-v") }?.forEach { it.delete() }
    }

    /**
     * The image's /etc/machine-id is empty for systemd to fill at first boot, and the guest never boots: D-Bus
     * and what asks it for the machine's id called that invalid. An id that's there is kept.
     */
    private fun writeMachineId() {
        val file = File(proot.rootfs, "etc/machine-id")
        if (runCatching { file.readText() }.getOrDefault("").isBlank()) file.writeText(java.util.UUID.randomUUID().toString().replace("-", "") + "\n")
    }

    /**
     * For a Linux stopped from its notification: an installed system reports [LinuxState.Installed] without running a
     * guest command; its update steps wait for [run] when it's started. False, and nothing changes, if setup never completed.
     */
    fun installedWhileStopped(): Boolean {
        if (!journal.setupComplete) return false
        _state.value = LinuxState.Installed
        return true
    }

    /**
     * Brings Linux to [LinuxState.Installed] if it's wanted: updates an
     * installed system, or continues an install that was started (also
     * after the app was killed during it). Otherwise reports NotInstalled.
     */
    suspend fun run() =
        withContext(Dispatchers.IO) {
            try {
                adoptLegacySetup()
                when {
                    journal.setupComplete -> update()
                    !choiceFile.exists() -> {
                        _state.value = LinuxState.NotInstalled
                        // Left by a removal that didn't finish (the app was killed, or a file resisted).
                        if (proot.rootfs.exists()) runCatching { LauncherData.deleteTree(proot.rootfs) }.onFailure { Log.e(TAG, "leftover rootfs", it) }
                        return@withContext
                    }
                    else -> setup()
                }
                _state.value = LinuxState.Installed
            } catch (e: Exception) {
                Log.e(TAG, "setup failed", e)
                _state.value = LinuxState.Failed(stage, e.message ?: e.toString(), log.toList())
            }
        }

    /** Starts installing Linux with [picked] coding agents; see [run]. */
    suspend fun install(picked: List<Agent>) {
        choose(picked)
        run()
    }

    /**
     * Deletes the rootfs and what we recorded about it. Callers stop guest
     * processes first. Launcher data (themes, widgets) lives outside it and stays.
     */
    suspend fun remove() =
        withContext(Dispatchers.IO) {
            _state.value = LinuxState.Removing
            backlog = emptyList()
            pacman.lock.withLock {
                try {
                    LauncherData.deleteTree(proot.rootfs)
                } catch (e: Exception) {
                    // Whatever is left can't run; a later install unpacks over a fresh directory anyway.
                    Log.e(TAG, "rootfs not fully deleted", e)
                }
                journal.reset()
                provisioner.forgetAll()
                choiceFile.delete()
                proot.keymap.delete()
                proot.keymapLayout.delete()
                context.cacheDir.listFiles { f -> f.name.startsWith(tarballName) }?.forEach { it.delete() }
                log.clear()
            }
            _state.value = LinuxState.NotInstalled
        }

    /**
     * A fresh install: every step, in order. A failure stops here and a
     * retry picks up at the failed step. Agents are extras: the system
     * works without them, and settings can retry.
     */
    private suspend fun setup() {
        for (step in steps) {
            if (step.done()) continue
            report(step.stage, step.label)
            try {
                step.attempt()
                journal.mark(step.id)
            } catch (e: Exception) {
                if (!step.optional) throw e
                log.add("${step.label} failed: ${e.message}; retry in settings")
            }
        }
        installAgents()
        journal.completeSetup()
    }

    /**
     * After an app update: offline steps run before the home screen, so it
     * never shows a half-configured system; from the first step that needs
     * the network on, the rest continue in the background (see [updates]).
     */
    private suspend fun update() {
        val pending = steps.filterNot { it.done() }
        val blocking = pending.takeWhile { !it.network }
        for (step in blocking) {
            report(step.stage, step.label)
            step.run()
            journal.mark(step.id)
        }
        backlog = pending.drop(blocking.size)
    }

    private var backlog: List<Step> = emptyList()

    private val backlogRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Runs update steps that need the network; call once the home screen is up. Safe to call again to retry. */
    suspend fun runBacklog() {
        if (!backlogRunning.compareAndSet(false, true)) return
        try {
            runSteps()
        } finally {
            backlogRunning.set(false)
        }
    }

    private suspend fun runSteps() =
        withContext(Dispatchers.IO) {
            val todo = backlog.filterNot { it.done() }
            if (todo.isEmpty()) return@withContext
            for (step in todo) {
                _updates.value = JobState.Working(step.label, emptyList())
                try {
                    // Package steps run pacman; nothing else may hold its lock meanwhile.
                    pacman.lock.withLock { step.attempt() }
                    journal.mark(step.id)
                } catch (e: Exception) {
                    Log.w(TAG, "update step ${step.id} failed", e)
                    _updates.value = JobState.Failed(log.toList().takeLast(12) + (e.message ?: e.toString()))
                    return@withContext
                }
            }
            _updates.value = JobState.Idle
        }

    /**
     * Installs the agents picked on the welcome screen. A failed agent doesn't
     * fail setup: it can be installed again from settings.
     */
    private suspend fun installAgents() {
        val chosen = chosenAgents
        for (agent in chosen) {
            if (agents.isInstalled(agent)) continue
            try {
                report(Stage.Agents, "Installing your assistant")
                guest(agents.installScript(agent))
                agents.onInstalled(agent)
            } catch (e: IllegalStateException) {
                log.add("${agent.name} didn't install; try again in settings › coding agents")
            }
        }
        chosen.firstOrNull { agents.isInstalled(it) }?.let(agents::choose)
    }

    private fun report(
        stage: Stage,
        step: String,
        progress: Float? = null,
    ) {
        this.stage = stage
        this.step = step
        if (journal.setupComplete && _state.value == LinuxState.Installed) return
        _state.value = LinuxState.Installing(stage, step, progress, log.toList())
    }

    /** Always a fresh unpack: this step only runs until one completed, so a rootfs here is a half-unpacked one. */
    private fun installRootfs() {
        // Unpacking replaces the rootfs: the user's home, packages and agents. Only ever before a setup finished.
        check(!journal.setupComplete && !File(proot.filesDir, "rootfs-ready").exists()) { "refusing to replace a set-up system" }
        val tarball = obtainTarball()
        try {
            extract(tarball)
        } catch (e: Exception) {
            // A truncated or bogus download (a captive portal's page) would fail every retry otherwise.
            if (tarball.parentFile == context.cacheDir) tarball.delete()
            throw e
        }
        tarball.delete() // ~830 MB we no longer need
    }

    /**
     * Prefers a tarball pushed via adb to the app's external files dir; downloads otherwise.
     * An interrupted download resumes where it stopped, as long as the file on the server is
     * still the same one (If-Range): "latest" moves, and two versions mustn't be spliced.
     */
    private fun obtainTarball(): File {
        val external = context.getExternalFilesDir(null)?.let { File(it, tarballName) }
        if (external != null && external.exists()) return external
        val target = File(context.cacheDir, tarballName)
        if (target.exists()) return target
        val partial = File(context.cacheDir, "$tarballName.part")
        val validator = File(context.cacheDir, "$tarballName.version")
        report(Stage.Download, "Downloading Linux", 0f)
        val conn = URL(if (x86) X86_ROOTFS_URL else ROOTFS_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        val have = if (partial.exists() && validator.exists()) partial.length() else 0L
        if (have > 0) {
            conn.setRequestProperty("Range", "bytes=$have-")
            conn.setRequestProperty("If-Range", validator.readText())
        }
        val resumed = conn.responseCode == HttpURLConnection.HTTP_PARTIAL
        if (conn.responseCode !in 200..299) error("download failed: HTTP ${conn.responseCode}")
        val start = if (resumed) have else 0L
        val total = conn.contentLengthLong.let { if (it > 0) it + start else -1L }
        val began = System.nanoTime()
        (conn.getHeaderField("ETag") ?: conn.getHeaderField("Last-Modified"))?.let(validator::writeText) ?: validator.delete()
        conn.inputStream.use { input ->
            java.io.FileOutputStream(partial, resumed).use { out ->
                val buf = ByteArray(1 shl 16)
                var done = start
                var lastReport = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (done - lastReport > 4 shl 20) {
                        lastReport = done
                        val left = if (total > 0) timeLeft(done - start, total - done, (System.nanoTime() - began) / 1_000_000) else null
                        report(
                            Stage.Download,
                            listOfNotNull(if (total > 0) "${done shr 20} of ${total shr 20} MB" else "${done shr 20} MB", left).joinToString(" · "),
                            if (total > 0) done.toFloat() / total else null,
                        )
                    }
                }
            }
        }
        // Only a complete download is kept for a retry.
        check(total <= 0 || partial.length() == total) { "the download was cut short; retry to continue it" }
        partial.renameTo(target)
        validator.delete()
        return target
    }

    private fun extract(tarball: File) {
        report(Stage.Extract, "Starting", 0f)
        val began = System.nanoTime()
        val root = proot.rootfs
        LauncherData.deleteTree(root)
        root.mkdirs()
        // Nothing we recorded about the old rootfs holds for this one.
        journal.reset()
        provisioner.forgetAll()
        val total = tarball.length()
        val counter = CountingInputStream(tarball.inputStream())
        TarArchiveInputStream(GZIPInputStream(BufferedInputStream(counter, 1 shl 16), 1 shl 16)).use { tar ->
            var count = 0
            while (true) {
                val entry = tar.nextEntry ?: break
                // Arch's x86_64 bootstrap has everything under root.x86_64/.
                val name = entry.name.removePrefix("./").removePrefix("root.x86_64/").removePrefix("root.x86_64").trimEnd('/')
                if (name.isEmpty() || skipEntry(name)) continue
                val file = File(root, name)
                file.parentFile?.mkdirs()
                when {
                    entry.isDirectory -> file.mkdirs()
                    entry.isSymbolicLink -> {
                        file.delete()
                        Os.symlink(entry.linkName, file.path)
                    }
                    // Hard links aren't allowed in app storage; copy the target instead.
                    entry.isLink -> {
                        val target = File(root, entry.linkName.removePrefix("./").removePrefix("root.x86_64/"))
                        if (target.exists()) target.copyTo(file, overwrite = true)
                    }
                    entry.isFile -> file.outputStream().use { tar.copyTo(it) }
                    else -> continue // device nodes, fifos
                }
                if (!entry.isSymbolicLink) runCatching { Os.chmod(file.path, entry.mode and 0x1ff or 0x180) }
                if (++count % 500 == 0) {
                    val left = timeLeft(counter.count, total - counter.count, (System.nanoTime() - began) / 1_000_000)
                    report(Stage.Extract, listOfNotNull("$count files", left).joinToString(" · "), counter.count.toFloat() / total)
                }
            }
        }
    }

    private fun skipEntry(name: String) =
        name == "boot" ||
            name.startsWith("boot/") ||
            name.startsWith("usr/lib/firmware/") ||
            name.startsWith("usr/lib/modules/") ||
            name.startsWith("dev/")

    private fun configure() {
        val root = proot.rootfs
        // Public servers until LinuxDns writes the phone's (Runtime starts it once Linux is up).
        File(root, "etc/resolv.conf").apply {
            delete()
            writeText(LinuxDns.resolvConf(emptyList(), null))
        }
        File(root, "etc/hosts").writeText("127.0.0.1 localhost\n::1 localhost\n")
        File(root, "etc/locale.conf").writeText("LANG=C.UTF-8\n")
        // pacman falls through this list on 404s; Arch Linux ARM's starts near the phone (Mirrors).
        File(root, Mirrors.PATH).writeText(
            if (x86) X86_MIRRORS.joinToString("") { "Server = https://$it/\$repo/os/\$arch\n" } else Mirrors.mirrorlist(Mirrors.ordered(Mirrors.country(context))),
        )
        // pacman drops privileges and uses Landlock for downloads; neither works under proot.
        // Its low-speed timeout aborts big packages on slow phone connections, every retry.
        val conf = File(root, "etc/pacman.conf")
        conf.writeText(
            conf
                .readText()
                .replace(Regex("(?m)^(DownloadUser|CheckSpace|DisableSandbox|DisableDownloadTimeout|NoExtract)\\b.*\n"), "")
                .replaceFirst("[options]", "[options]\nDisableSandbox\nDisableDownloadTimeout\n$NO_EXTRACT"),
        )
    }

    private fun noExtractBwrap() {
        val conf = File(proot.rootfs, "etc/pacman.conf")
        val text = conf.readText()
        if ("usr/bin/bwrap" in text) return
        conf.writeText(text.replace(Regex("(?m)^NoExtract = (.*)$")) { "NoExtract = ${it.groupValues[1]} usr/bin/bwrap" })
    }

    /** US to start with; Runtime recompiles it in style.toml's keyboard.layout as Linux comes up. */
    private fun compileKeymap() = KeymapFiles(proot).compile(KeyLayout.US, ::guest)

    private fun installCliamp() {
        val target = File(proot.rootfs, "usr/local/bin/cliamp")
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".cliamp.download")
        // Streamed to disk: held whole while its buffer doubled, the tens of MB binary ran small phones' app heap out
        // (48 MB on a 2 GB Android 10 one). With timeouts: a stalled download would otherwise hang setup, or as an
        // update step, pacman's lock.
        httpGet(CLIAMP_URL + if (x86) "amd64" else "arm64", readTimeout = 30_000) { input ->
            tmp.outputStream().use { out ->
                input.copyTo(out, 1 shl 16)
                out.fd.sync()
            }
        }
        tmp.setExecutable(true, false)
        // One rename, so a running cliamp is never replaced by half a file.
        if (!tmp.renameTo(target)) {
            tmp.delete()
            error("can't replace $target")
        }
    }

    /**
     * Runs a pipeline, the smallest guest command that forks. Some custom ROM kernels (4.14, with Android's cgroup v2
     * freezer backported but not its follow-up, upstream 05b289263772) make every fork of a traced process restart
     * forever (#105), and the next step, pacman-key, would hang without a word. Such a phone gets an error naming the cause.
     */
    private fun checkForks() {
        val process = proot.process("echo forks | cat").start()
        val output = StringBuffer()
        val reader = thread(isDaemon = true) { runCatching { process.inputStream.bufferedReader().forEachLine { output.appendLine(it) } } }
        if (process.waitFor(FORK_CHECK_SECONDS, TimeUnit.SECONDS)) {
            reader.join(1_000)
            output.lines().forEach(log::add)
            check(process.exitValue() == 0 && "forks" in output) { "Linux can't run commands here (exit ${process.exitValue()})" }
            return
        }
        process.destroyForcibly()
        // The guest shell is proot's tracee and outlives a killed proot.
        proot.killAll()
        log.add("a guest command that starts another one didn't finish in $FORK_CHECK_SECONDS s (kernel ${System.getProperty("os.version")})")
        error(
            "this phone's kernel stops Linux programs from starting other programs, so setup can't go on. " +
                "custom ROMs with a 4.14 kernel need kernel commit 05b289263772 from their maintainer; see github.com/SimonSchubert/omalauncher/issues/105",
        )
    }

    private fun guest(script: String) {
        log.add("$ $script")
        val pacman = PacmanProgress()
        val code =
            proot.run(script) { line ->
                val progress = pacman.read(line)
                if (log.add(line)) report(stage, step, progress)
            }
        check(code == 0) { "`${script.take(60)}` failed (exit $code)" }
    }
}

private class CountingInputStream(
    input: InputStream,
) : FilterInputStream(input) {
    var count = 0L
        private set

    override fun read(): Int = super.read().also { if (it >= 0) count++ }

    override fun read(
        b: ByteArray,
        off: Int,
        len: Int,
    ): Int = super.read(b, off, len).also { if (it > 0) count += it }
}

/**
 * A guess at how long the rest takes at the pace so far: [done] units took [elapsedMs], [left] remain.
 * Null for the first seconds, while the pace is still settling.
 */
internal fun timeLeft(
    done: Long,
    left: Long,
    elapsedMs: Long,
): String? {
    if (done <= 0 || elapsedMs < 10_000) return null
    val minutes = (left * elapsedMs / done + 59_999) / 60_000
    return if (minutes <= 1) "about a minute left" else "about $minutes min left"
}

/**
 * How far a pacman transaction got, from its output without a terminal: "Packages (N)" names how many,
 * then each is downloaded (" name downloading...", the first half) and installed or removed ("installing
 * name...", the second). Null until pacman said how many; other commands' output never says it.
 */
internal class PacmanProgress {
    private var total = 0
    private var downloaded = 0
    private var installed = 0

    fun read(raw: String): Float? {
        val line = raw.substringAfterLast('\r').trim()
        PACMAN_TOTAL.find(line)?.let {
            total = it.groupValues[1].toInt()
            downloaded = 0
            installed = 0
        }
        if (total == 0) return null
        when {
            PACMAN_INSTALL.matches(line) -> installed++
            PACMAN_DOWNLOAD.matches(line) -> downloaded++
        }
        // Cached packages aren't downloaded again, so the second half starts with the first install.
        val done = if (installed > 0) 0.5f + 0.5f * installed / total else 0.5f * downloaded / total
        return done.coerceAtMost(1f)
    }
}

private val PACMAN_TOTAL = Regex("""^Packages \((\d+)\)""")
private val PACMAN_DOWNLOAD = Regex("""^\S+ downloading\.\.\.$""")
private val PACMAN_INSTALL = Regex("""^(installing|upgrading|reinstalling|downgrading|removing) \S+\.\.\.$""")
