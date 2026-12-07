package dev.omalauncher.linux

import dev.omalauncher.ui.Palette
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.LauncherData
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import dev.omalauncher.upgrade.writeAtomically
import java.io.File
import kotlin.concurrent.thread

/** Paths and process launching for the proot'd Arch rootfs. */
class Proot(
    private val context: Context,
) {
    private val nativeDir = File(context.applicationInfo.nativeLibraryDir)
    val filesDir: File = context.filesDir
    val rootfs = File(filesDir, "arch")
    val tmpDir = File(filesDir, "tmp")

    /** Linux was stopped (its notification's Stop): no guest command starts until it's started again; see [stop]. */
    @Volatile var stopped = false

    /** Bound to XDG_RUNTIME_DIR inside the guest; holds the Wayland socket and the bridges' FIFOs. */
    val runtimeDir = File(filesDir, "xdg")
    val waylandSocket = File(runtimeDir, "wayland-0")
    val keymap = File(filesDir, "keymap.xkb")

    /** The layout [keymap] was compiled in; see [KeymapFiles]. */
    val keymapLayout = File(filesDir, "keymap.layout")

    /** The guest user's home, /root, and the launcher's places in it. */
    val home = File(rootfs, "root")
    val applications = File(home, ".local/share/applications")
    val launcherConfig = File(home, ".config/pilot-os")

    /**
     * A listable stand-in for /sys: apps may only read /sys/devices/system/cpu,
     * and tools like btop abort when they can't walk the directories above it.
     */
    private val sysDir = File(filesDir, "sys")

    /** Stand-ins for /proc files Android hides from apps. */
    val procShim = ProcShim(File(filesDir, "proc"))

    /** How guest apps render OpenGL and Vulkan: in software, or on the GPU once [Gpu] turns it on. */
    @Volatile var graphicsEnv: List<String> = Gpu.SOFTWARE_ENV

    /** Replaces /usr/bin/bwrap in the guest, see assets/bwrap-shim.sh. */
    private val bwrapShim = File(filesDir, "bwrap-shim")

    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /**
     * What makes Linux's system calls fast: proot keeping itself and programs making many syscalls on one fast
     * CPU (patches/proot/0002), and the fast lane, [fastLane]. On unless the user turned it off; applies to what
     * starts after a change.
     */
    var cpuPinning by mutableStateOf(prefs.getBoolean(CPU_PINNING, true))
        private set

    fun changeCpuPinning(on: Boolean) {
        cpuPinning = on
        prefs.edit().putBoolean(CPU_PINNING, on).apply()
    }

    /**
     * The fast lane library (patches/proot/fastpath): preloaded into guest programs, it answers stat, access,
     * readlink and read-only open for plain rootfs paths itself, without a stop in proot (patches/proot/0003).
     * Built by scripts/fetch-proot.sh next to proot (arm64 only) and copied into the guest by [managed], so the
     * two always come from the same APK; a build without it runs as before.
     */
    private val fastLaneSource = File(nativeDir, "libfastpath.so")
    private val fastLane = File(rootfs, FAST_LANE.removePrefix("/"))

    /**
     * Where proot keeps the files behind hard links, which Android denies apps: each link is a symlink into here
     * (--link2symlink, PROOT_L2S_DIR). Without it they sit next to the link, and a program that links a directory
     * entry by entry (uv out of its cache) trips over them; links made before stay where they are and keep working
     * (patches/proot/0004). Inside the rootfs, so they are on its filesystem and go when it does.
     */
    private val linkStore = File(rootfs, "var/lib/proot/l2s")

    /** Launcher data the guest sees in its home, kept outside the rootfs; see [LauncherData]. */
    private val dataBinds =
        listOf(
            "$GUEST_HOME/.local/share/omarchy" to LauncherData.omarchyDir(context),
            "$GUEST_HOME/.config/pilot-os/widgets" to LauncherData.widgetsDir(context),
            "$GUEST_HOME/.config/pilot-os/style" to LauncherData.styleDir(context),
            "$GUEST_HOME/.config/omarchy/themes" to LauncherData.userThemesDir(context),
            "$GUEST_HOME/.config/omarchy/backgrounds" to LauncherData.userBackgroundsDir(context),
        )

    /**
     * Android's Chinese, Japanese and Korean font, which the guest has none of (Arch's is ~300 MB).
     * Absent on some devices; the guest then goes without, as before.
     */
    private val cjkFont = File("/system/fonts/NotoSansCJK-Regular.ttc")

    /** The phone's own storage (Downloads, Documents, DCIM…), at /sdcard and ~/Phone once [PhoneStorage] allows it. */
    private val phoneStorage = PhoneStorage.ROOT

    /** Host directories bound over guest paths by [command]. */
    private val binds = listOf("/tmp" to tmpDir, "/dev/shm" to tmpDir, GUEST_RUNTIME_DIR to runtimeDir) + dataBinds

    /**
     * Where an absolute guest path lives on the Android side, following the
     * directory binds in [command]: /tmp in the guest isn't rootfs/tmp.
     */
    fun hostFile(guestPath: String): File {
        // Android's CJK font is the one file bound: the rootfs has only its empty stand-in.
        if (guestPath == GUEST_CJK_FONT && cjkFont.isFile) return cjkFont
        for ((guest, host) in binds + (GUEST_SDCARD to phoneStorage)) {
            if (guestPath == guest || guestPath.startsWith("$guest/")) return File(host, guestPath.removePrefix(guest).removePrefix("/"))
        }
        return File(rootfs, guestPath.removePrefix("/"))
    }

    /** Where the guest can see: the rootfs and the binds, as real paths. */
    private val visible by lazy { (listOf(rootfs, phoneStorage) + binds.map { it.second }).map { it.canonicalFile } }

    /** Whether [real], a canonical host file, is one the guest can see, rather than the launcher's own. */
    fun guestVisible(real: File) = visible.any { real.startsWith(it) }

    /** The guest's files as it sees them; see [GuestFs]. */
    val guestFs by lazy { GuestFs(::hostFile, ::guestVisible) }

    /**
     * Where a guest path that Linux or a widget names is on the Android side, as the guest sees it:
     * `..` stops at /, links are followed inside the guest. Null for a link in a loop or out of the
     * guest, so no path reaches the launcher's own files ([hostFile] is for paths of our own).
     */
    fun guestFile(guestPath: String): File? = runCatching { guestFs.host(guestPath) }.getOrNull()

    /** The guest path of a host file, the reverse of [hostFile]; null if the guest can't see it. */
    fun guestPath(host: File): String? {
        for ((guest, dir) in binds + (GUEST_SDCARD to phoneStorage)) {
            if (host.startsWith(dir)) return (guest + "/" + host.relativeTo(dir).path).trimEnd('/')
        }
        return if (host.startsWith(rootfs)) "/" + host.relativeTo(rootfs).path else null
    }

    /**
     * Resets what only lives as long as our process (guest processes die with
     * it): /tmp, the runtime dir, a stale pacman lock and the database entries
     * of a pacman killed mid-install. Writes the host-side stand-ins every
     * guest command needs. Call once, before any guest runs.
     */
    fun prepare() {
        discardTmp()
        LauncherData.deleteTree(runtimeDir)
        runtimeDir.mkdirs()
        // proot skips a bind whose host directory is missing, and the guest would then write into the rootfs.
        for ((_, host) in dataBinds) host.mkdirs()
        releasePacman()
        prepareRootfs()
        for (sub in listOf("devices/system/cpu", "class", "block", "bus", "dev", "fs", "kernel")) File(sysDir, sub).mkdirs()
        val shim = context.assets.open("bwrap-shim.sh").use { it.readBytes() }
        if (!bwrapShim.isFile || !bwrapShim.readBytes().contentEquals(shim)) writeAtomically(bwrapShim, shim, executable = true)
    }

    /** Old /tmp contents waiting to be deleted; see [discardTmp]. */
    private val discardedTmp = File(filesDir, "tmp-discarded")

    /**
     * Starts the guest with an empty /tmp. A day of agent work can leave hundreds of thousands of files there (a
     * cloned repo with node_modules), and deleting them takes long enough on a phone that Linux looked uninstalled
     * meanwhile. So the old one moves aside and is deleted in the background, along with any a killed process left.
     */
    private fun discardTmp() {
        discardedTmp.mkdirs()
        if (tmpDir.exists() && !tmpDir.renameTo(File(discardedTmp, System.nanoTime().toString()))) LauncherData.deleteTree(tmpDir)
        tmpDir.mkdirs()
        thread(name = "tmp-discard", isDaemon = true) {
            runCatching { LauncherData.deleteTree(discardedTmp) }.onFailure { Log.w("proot", "old /tmp", it) }
        }
    }

    /**
     * What the rootfs holds for [command]'s binds; [prepare] runs before a fresh install unpacks it, so call
     * this again once it's there.
     */
    fun prepareRootfs() {
        if (!rootfs.isDirectory) return
        // The empty mount points make the bound directories show up in listings of their parents.
        for ((guest, _) in dataBinds) File(rootfs, guest.removePrefix("/")).mkdirs()
        // An empty stand-in, so fontconfig lists the bound font when it reads the directory.
        val stub = File(rootfs, GUEST_CJK_FONT.removePrefix("/"))
        if (cjkFont.isFile) {
            stub.parentFile?.mkdirs()
            stub.createNewFile()
        } else {
            stub.delete()
        }
    }

    /**
     * /sdcard, and ~/Phone pointing at it, when Android lets the launcher read the phone's storage: checked for
     * every guest command, so apps opened after "allow" see it without a restart.
     */
    private fun phoneStorageBinds(): List<String> {
        if (!PhoneStorage.granted() || !rootfs.isDirectory) return emptyList()
        File(rootfs, GUEST_SDCARD.removePrefix("/")).mkdirs()
        val link = File(home, PHONE_LINK).toPath()
        if (!java.nio.file.Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            runCatching { java.nio.file.Files.createSymbolicLink(link, java.nio.file.Paths.get(GUEST_SDCARD)) }
        }
        return listOf("-b", "${phoneStorage.path}:$GUEST_SDCARD")
    }

    /** The fast lane library in the guest, when this APK has one; see [fastLaneSource]. */
    fun managed(): List<Managed> =
        if (fastLaneSource.isFile) listOf(Managed(fastLane, Policy.Owned) { fastLaneSource.readBytes() }) else emptyList()

    private fun command(
        script: String,
        keepChildren: Boolean,
    ): List<String> =
        listOf(File(nativeDir, "libproot.so").path) +
            (if (keepChildren) emptyList() else listOf("--kill-on-exit")) +
            listOf("--link2symlink", "-0", "-r", rootfs.path) + procShim.binds.flatMap { (guest, host) -> listOf("-b", "${host.path}:$guest") } +
            listOf(
                "-b", "/dev",
                "-b", "/proc",
                "-b", "${sysDir.path}:/sys",
                "-b", "/sys/devices/system/cpu",
            ) + (if (cjkFont.isFile) listOf("-b", "${cjkFont.path}:$GUEST_CJK_FONT") else emptyList()) +
            binds.flatMap { (guest, host) -> listOf("-b", "${host.path}:$guest") } +
            phoneStorageBinds() +
            listOf(
                "-b", "${bwrapShim.path}:/usr/bin/bwrap",
                "-w", GUEST_HOME,
                "/usr/bin/env", "-i",
                "HOME=$GUEST_HOME",
                "USER=root",
                "LANG=C.UTF-8",
                // Android's zone name (e.g. Europe/Berlin); the guest otherwise runs on UTC.
                "TZ=${java.util.TimeZone.getDefault().id}",
                "TERM=xterm-256color",
                // mise-installed tools (coding agents, node) live in the last two.
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/bin:/usr/sbin:/root/.local/bin:/root/.local/share/mise/shims",
                // mise's default npm installer hardlinks packages out of its store in ~/.cache/mise; under proot
                // (--link2symlink) those become symlinks into the store, and `mise cache clear` after installs and
                // updates then breaks them (Grok: "no platform binary installed"). npm copies the files.
                "MISE_NPM_PACKAGE_MANAGER=npm",
                // Coding agents come from mise and update with the system (SystemUpdates); updating themselves
                // too would bypass that and leave a second copy on a phone that's short on storage.
                "DISABLE_AUTOUPDATER=1",
                "OPENCODE_DISABLE_AUTOUPDATE=1",
                "GROK_DISABLE_AUTOUPDATER=1",
                "BROWSER=xdg-open",
                // micro takes taps and scrolling; yazi and git open files with it.
                "EDITOR=micro",
                "XDG_RUNTIME_DIR=$GUEST_RUNTIME_DIR",
                "DBUS_SESSION_BUS_ADDRESS=${SessionBus.ADDRESS}",
                "WAYLAND_DISPLAY=${waylandSocket.name}",
                // X11 apps, through XwaylandSatellite once it's installed.
                "DISPLAY=$X_DISPLAY",
                "XDG_SESSION_TYPE=wayland",
                "GDK_BACKEND=wayland",
                "QT_QPA_PLATFORM=wayland",
                "MOZ_ENABLE_WAYLAND=1",
                // Firefox's parent process can't reopen a memfd read-only here (SELinux), so it shares memory through
                // /dev/shm, which can't be sealed; since Firefox 155 its page processes refuse that ("Shared memory
                // PlatformHandle is not safe to map") and pages stay blank. Firefox's own opt-out of the seal check.
                "MOZ_SHM_NO_SEALS=1",
                "SDL_VIDEODRIVER=wayland",
                // libadwaita takes light or dark from the desktop's settings portal, which proot has none of: the
                // launcher's theme says it here (gtk.css carries its colors). Apps opened after a change follow it.
                "ADW_DEBUG_COLOR_SCHEME=${if (Palette.isLight) "prefer-light" else "prefer-dark"}",
            ) + graphicsEnv +
            // Only once the library is there: the dynamic linker complains on every start about one it can't find.
            (if (cpuPinning && fastLane.isFile) listOf("LD_PRELOAD=$FAST_LANE") else emptyList()) +
            listOf("/bin/sh", "-c", script)

    /** Stops Linux without deleting anything: no guest command starts from now on, and every running one is killed. */
    fun stop() {
        stopped = true
        killAll()
        releasePacman()
    }

    /** What a pacman killed mid-install leaves: its lock, which would refuse the next one, and unfinished entries. */
    private fun releasePacman() {
        File(rootfs, "var/lib/pacman/db.lck").delete()
        Pacman.dropUnfinished(File(rootfs, "var/lib/pacman/local")).takeIf { it.isNotEmpty() }?.let { Log.w("proot", "unfinished pacman entries dropped: $it") }
    }

    /**
     * Kills every proot we started and every guest process: before the rootfs
     * is deleted. A SIGKILLed proot doesn't take its tracees along
     * (--kill-on-exit needs a clean exit); they run on untraced and spin, so
     * they go too, found by their executable, proot's loader. Our own
     * processes are the only ones whose /proc entries we can read.
     */
    fun killAll() {
        val proot = File(nativeDir, "libproot.so").path
        val loader = File(nativeDir, "libproot-loader.so").path
        for (dir in File("/proc").listFiles().orEmpty()) {
            val pid = dir.name.toIntOrNull() ?: continue
            val argv0 = runCatching { File(dir, "cmdline").readBytes().takeWhile { it != 0.toByte() }.toByteArray().decodeToString() }.getOrNull()
            val exe = runCatching { android.system.Os.readlink(File(dir, "exe").path) }.getOrNull()
            if (argv0 == proot || exe == loader) runCatching { android.system.Os.kill(pid, android.system.OsConstants.SIGKILL) }
        }
    }

    /**
     * A guest `sh -c [script]`, stderr merged into stdout. Needs [prepare] to have run; fails while Linux is [stopped].
     *
     * What the script leaves running is killed when it exits (--kill-on-exit), so a widget's or an agent's command
     * can't pile up background processes. [keepChildren] is for launching an app: one whose launcher starts the real
     * program and exits (VS Code's `code`) lost its window a moment after it opened. proot then stays until the last
     * of them is gone, and exits with that one's status instead of the script's.
     */
    fun process(
        script: String,
        keepChildren: Boolean = false,
    ): ProcessBuilder {
        if (stopped) throw java.io.IOException("Linux is stopped")
        return ProcessBuilder(command(script, keepChildren)).apply {
            environment().apply {
                clear()
                put("PROOT_LOADER", File(nativeDir, "libproot-loader.so").path)
                put("PROOT_TMP_DIR", tmpDir.path)
                put("LD_LIBRARY_PATH", nativeDir.path)
                // The real path: proot compares it with the ones it resolved, and /data/user/0 is a symlink.
                if (rootfs.isDirectory && (linkStore.isDirectory || linkStore.mkdirs())) put("PROOT_L2S_DIR", linkStore.canonicalPath)
                if (!cpuPinning) {
                    put("PROOT_HOME_CPU", "off")
                    put("PROOT_FASTPATH", "off")
                }
            }
            redirectErrorStream(true)
        }
    }

    /**
     * [process]'s argv and environment (as NAME=value), for a guest `sh -c [script]` started on a pseudo-terminal
     * instead (terminal/TerminalSession.kt). What its shell detaches keeps running after it closes, as in a foot
     * window (Runtime.terminal). Fails while Linux is [stopped].
     */
    fun ptyCommand(script: String): Pair<List<String>, List<String>> {
        val builder = process(script, keepChildren = true)
        return builder.command() to builder.environment().map { (name, value) -> "$name=$value" }
    }

    companion object {
        private const val CPU_PINNING = "proot_cpu_pinning"

        const val GUEST_HOME = "/root"

        /** Where the phone's storage shows up in the guest, as on Android itself. */
        const val GUEST_SDCARD = "/sdcard"

        /** In the guest's home: the phone's storage, beside Downloads and the rest. */
        const val PHONE_LINK = "Phone"

        /** XDG_RUNTIME_DIR in the guest, bound to [runtimeDir]. */
        const val GUEST_RUNTIME_DIR = "/run/user/0"

        private const val GUEST_CJK_FONT = "/usr/share/fonts/android/NotoSansCJK-Regular.ttc"

        private const val FAST_LANE = "/usr/local/lib/libfastpath.so"
    }
}
