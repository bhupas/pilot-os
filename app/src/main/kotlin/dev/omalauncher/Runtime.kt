package dev.omalauncher

import android.app.ActivityOptions
import dev.omalauncher.ui.chatSession

import android.app.ActivityManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.hardware.input.InputManager
import android.os.Build
import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AgentStore
import dev.omalauncher.linux.AudioBridge
import dev.omalauncher.linux.Bootstrap
import dev.omalauncher.linux.FILES_COMMAND
import dev.omalauncher.linux.TERMINAL_COMMAND
import dev.omalauncher.linux.Gpu
import dev.omalauncher.linux.KeymapFiles
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.linux.LinuxDns
import dev.omalauncher.linux.AndroidBridge
import dev.omalauncher.linux.OpenBridge
import dev.omalauncher.linux.Pacman
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.SystemUpdates
import dev.omalauncher.linux.TerminalFont
import dev.omalauncher.linux.bundledIcons
import dev.omalauncher.linux.defaultApps
import dev.omalauncher.linux.loadLinuxApps
import dev.omalauncher.linux.matches
import dev.omalauncher.linux.resolveLinuxIcon
import dev.omalauncher.linux.rootFlags
import dev.omalauncher.linux.run
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.theme.ThemeStore
import dev.omalauncher.ui.KeyboardBridge
import dev.omalauncher.ui.TerminalTiles
import dev.omalauncher.ui.terminal.TerminalWindows
import dev.omalauncher.terminal.TerminalLibrary
import dev.omalauncher.ui.WindowManager
import dev.omalauncher.ui.chatAgent
import dev.omalauncher.ui.adaptiveBitmap
import dev.omalauncher.ui.bitmapMask
import dev.omalauncher.ui.decodeIcon
import dev.omalauncher.upgrade.Provisioner
import dev.omalauncher.wayland.AndroidClipboard
import dev.omalauncher.wayland.KeyLayout
import dev.omalauncher.wayland.OutputInfo
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetEngine
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Process-wide state: the launcher (themes, widgets, Android apps) and the
 * optional Linux system (the rootfs, the Wayland server, the window manager).
 */
class Runtime(
    val context: Context,
) {
    val proot = Proot(context)
    val wm = WindowManager()
    val server = WaylandServer(proot.waylandSocket.path, wm).also { wm.server = it }
    val keyboard = KeyboardBridge(wm)
    val terminals = TerminalTiles(this)
    val style = StyleStore(context)
    val terminalFont = TerminalFont(proot, style)
    private val keymaps = KeymapFiles(proot)
    val linuxApps = mutableStateListOf<LinuxApp>()

    /** Icons of [linuxApps] by desktop id; apps without a PNG icon have no entry. */
    val linuxIcons = mutableStateMapOf<String, ImageBitmap>()

    /** Silhouettes of [linuxIcons] for the monochrome icon style. */
    val linuxMasks = mutableStateMapOf<String, ImageBitmap>()
    val androidApps = AndroidAppCatalog(context)

    /** The app list's folders, of every kind of app. */
    val folders = AppFolders(context)
    val usage = AppUsage(context)
    val hiddenApps = HiddenApps(context)
    val homeApps = HomeApps(context)
    val themes = ThemeStore(context, proot, style, isLinux = { linux }, onConfigChanged = ::syncGuest)
    private val audio = AudioBridge(proot)
    private val openBridge = OpenBridge(context, proot, onOpenFiles = ::openFiles)
    private val androidBridge = AndroidBridge(context, proot, androidApps, folders, tasks = { chatSession().scheduled })
    val agents = AgentStore(proot, onChanged = ::syncGuest)
    val pacman = Pacman(context, proot)
    val widgets = WidgetEngine(context, proot, this)
    val updates = SystemUpdates(proot, pacman, agents)
    val gpu = Gpu(context, proot, pacman.lock)

    /** The guest's resolv.conf, on the phone's DNS servers while Linux is up. */
    private val dns = LinuxDns(context, proot.rootfs)

    /** The launcher's own provided files (default widgets, their docs); see [Provisioner]. */
    private val launcherFiles = Provisioner(proot.filesDir, LauncherData.LAUNCHER_MANIFEST, listOf(widgets::managed, style::managed, themes::seeded))

    /** The guest's D-Bus session bus: notifications, the keyring and the portals talk over it. */
    private val sessionBus = dev.omalauncher.linux.SessionBus(proot)
    private val xwayland = dev.omalauncher.linux.XwaylandSatellite(proot)

    /** Linux apps' notifications, as Android ones; tapping one opens the app. */
    val linuxNotifications =
        dev.omalauncher.linux.LinuxNotifications(
            context,
            java.io.File(proot.runtimeDir, "bus"),
            appFor = { name, entry ->
                entry?.let { e -> linuxApps.firstOrNull { it.id == e || it.matches(e) } }
                    ?: linuxApps.firstOrNull { it.name.equals(name, ignoreCase = true) || it.matches(name) }
            },
            iconFor = { linuxIcons[it.id]?.asAndroidBitmap() },
        )

    /** Every launcher-provided file in the guest; synced only while Linux is installed. */
    private val provisioner: Provisioner =
        Provisioner(
            proot.filesDir,
            LauncherData.GUEST_MANIFEST,
            listOf(
                { defaultApps(proot.applications) },
                { dev.omalauncher.linux.vsCodeWeb(proot) },
                { dev.omalauncher.linux.firefoxDefaults(proot) },
                { rootFlags(proot.home) },
                { bundledIcons(context, proot.home) },
                proot::managed,
                openBridge::managed,
                androidBridge::managed,
                sessionBus::managed,
                pacman::managed,
                agents::managed,
                themes::managed,
                widgets::guestManaged,
            ),
        )
    val bootstrap = Bootstrap(context, proot, agents, pacman, provisioner)

    /** Its jobs write files and start the guest; one that fails (storage full) mustn't take the home screen down. */
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main + CoroutineExceptionHandler { _, e -> Log.e(TAG, "background job failed", e) })

    /** The built-in terminal's windows, where style.toml's terminal.built-in has new terminals open in it. */
    val terminalWindows = TerminalWindows(proot, scope)
    private var started = false
    private var prepared = false

    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /**
     * The first-run screen is done: from then on the home screen shows, with
     * or without Linux. Installs from before Linux was optional count as done.
     */
    var launcherReady by mutableStateOf(prefs.getBoolean(SETUP_DONE, false) || bootstrap.wanted)
        private set

    /** Linux is installed and its services run: guest commands (like the update check) can go. */
    private var linux by mutableStateOf(false)

    /** What was asked of Linux while it was coming up (after an app update it takes a few seconds): run once it's up. */
    private val waiting = ArrayList<() -> Unit>()

    /**
     * [action] now if Linux is up, or once it is when it's on its way up (installed, being started or updated); else
     * false, for the caller to offer the install. Before, a terminal opened in those seconds after an update went to
     * the Linux page and its tile was left "exited".
     */
    private fun withLinux(action: () -> Unit): Boolean {
        // Stopped from its notification: what the user asks for (an app, a terminal) starts it again.
        startLinux()
        synchronized(waiting) {
            if (!linux) {
                if (!bootstrap.comingUp) return false
                waiting += action
                return true
            }
        }
        action()
        return true
    }

    /** Whether Linux is up, its bridges included: what an agent started without the home screen waits for. */
    val linuxReady get() = linux

    /** The Linux install and removal, its stop and start; one at a time. */
    private var linuxJob: Job? = null

    /**
     * Linux is installed but stopped from its notification: no guest process runs and there's no foreground service,
     * across restarts too, until something the user asks for needs it ([startLinux]).
     */
    var linuxStopped by mutableStateOf(prefs.getBoolean(LINUX_STOPPED, false))
        private set

    private fun saveStopped(stopped: Boolean) {
        linuxStopped = stopped
        prefs.edit().putBoolean(LINUX_STOPPED, stopped).apply()
    }

    /** Set when something that needs Linux was asked for without it; the home screen opens the install sheet and clears it. */
    var linuxWanted by mutableStateOf(false)

    /** What the user said to call them (setup, or the chat's settings); the chat greets them with it. Empty if they didn't. */
    var userName by mutableStateOf(prefs.getString(USER_NAME, null).orEmpty())
        private set

    fun userName(name: String) {
        userName = name.trim()
        prefs.edit().putString(USER_NAME, userName).apply()
    }

    /** The chat with the assistant ([dev.omalauncher.ui.chatSession]), kept here so closing its screen doesn't end it. */
    var chat by mutableStateOf<dev.omalauncher.ui.AgentSession?>(null)

    /** Shows the chat; set by the home screen, so its Linux app entry and notifications open it. */
    var openChat: () -> Unit = {}

    init {
        proot.stopped = linuxStopped
        // Saved, so removing Linux later doesn't bring the first-run screen back.
        if (launcherReady) prefs.edit().putBoolean(SETUP_DONE, true).apply()
        themes.loadPalette()
        // An agent or the user edited style.toml; the rest of the style is read where it's drawn.
        style.onExternalChange = { old, new ->
            val changed = new.changed(old)
            if (Style.THEME.key in changed || Style.BACKGROUND.key in changed) scope.launch { themes.followStyle() }
        }
        // foot.ini follows the terminal settings, from the Style menu or the file alike.
        scope.launch {
            snapshotFlow { style.style[Style.TERMINAL_FONT] to style.style[Style.TERMINAL_TEXT] }.drop(1).collect { terminalFont.write() }
        }
        // "auto" follows the keyboards: plugging in a Danish one (or DeX's) switches Linux to it.
        context.getSystemService(InputManager::class.java).registerInputDeviceListener(
            object : InputManager.InputDeviceListener {
                override fun onInputDeviceAdded(deviceId: Int) = keyboardsChanged()

                override fun onInputDeviceChanged(deviceId: Int) = keyboardsChanged()

                override fun onInputDeviceRemoved(deviceId: Int) = keyboardsChanged()

                private fun keyboardsChanged() {
                    if (!linux || style.style[Style.KEYBOARD_LAYOUT] != KeyLayout.AUTO) return
                    scope.launch(Dispatchers.IO) { if (keymaps.compiled() != autoKeyLayout()) applyKeymap() }
                }
            },
            null,
        )
        // The windows' keymap follows keyboard.layout; with Linux off, it catches up as Linux comes up.
        scope.launch {
            snapshotFlow { style.style[Style.KEYBOARD_LAYOUT] }.drop(1).collect {
                if (linux) withContext(Dispatchers.IO) { applyKeymap() }
            }
        }
        androidApps.start()
        // Omarchy's Super bindings inside Linux windows; the home screen handles its own (see MainActivity).
        keyboard.onShortcut = { code ->
            when (code) {
                // Super+T as on home, for where Android keeps Super+Enter.
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_T -> true.also { terminal(null, "Terminal") }
                KeyEvent.KEYCODE_W -> wm.focused?.let { wm.close(it) } != null
                else -> false
            }
        }
        // A terminal shown again after the text size changed catches up, with foot's own zoom keys.
        wm.created = { window -> if (followsTerminalFont(window.appId)) terminalFont.track(window) }
        // A terminal's text has its own size (TerminalFont): it keeps the screen's scale where other apps get wider.
        wm.keepsScale = { launchedNames.containsKey(it.appId) }
        wm.focusGained = { window -> wm.zoom(window, terminalFont.catchUp(window)) }
        wm.bringToFront = { window -> bringToFront(window) }
        wm.openAppWindow = { handle ->
            // Recents uses the activity's manifest label, not the task description's; see the aliases in the manifest.
            val window = wm.windowByHandle(handle)
            val name = window?.let { displayName(it.appId, it.title) }
            openWindowTask(
                name,
                agentOf(window?.appId.orEmpty(), name),
                "omarchy://window/$handle",
                window?.let(wm::dialogBounds)?.let { ActivityOptions.makeBasic().setLaunchBounds(it).toBundle() },
            )
        }
    }

    /**
     * Opens a window's own task: LinuxWindowActivity, or the alias whose manifest label is [name] (Recents shows that
     * label, not the task description's), at [uri], which says the window.
     */
    private fun openWindowTask(
        name: String?,
        agent: Agent?,
        uri: String,
        options: android.os.Bundle? = null,
    ) {
        val activity =
            when (name) {
                "Terminal" -> "TerminalWindow"
                "btop" -> "BtopWindow"
                else -> agent?.windowAlias ?: "LinuxWindowActivity"
            }
        context.startActivity(
            Intent()
                .setClassName(context, "dev.omalauncher.$activity")
                .setData(Uri.parse(uri))
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK,
                ),
            options ?: LaunchOrigin.options(),
        )
    }

    /** The launcher first (it never waits for Linux), then Linux if it's installed or an install was started. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            withContext(Dispatchers.IO) {
                LauncherData.migrate(context)
                launcherFiles.sync()
                agents.load()
            }
            themes.load()
            style.start()
            widgets.start()
            // On the first-run screen the download is the screen's job, with progress.
            if (launcherReady) scope.launch { themes.ensureRelease() }
            when {
                !bootstrap.wanted -> bootstrap.run()
                // Stopped, it stays stopped: no service, no guest command, until something needs it.
                linuxStopped && bootstrap.installedWhileStopped() -> Unit
                else -> {
                    // Stopped mid-install can't be asked for; an install always goes on.
                    if (linuxStopped) {
                        saveStopped(false)
                        proot.stopped = false
                    }
                    runLinux { bootstrap.run() }
                }
            }
        }
    }

    /** The first-run screen is done; the home screen shows from now on, while the rest of the themes download. */
    fun finishWelcome() {
        prefs.edit().putBoolean(SETUP_DONE, true).apply()
        launcherReady = true
        scope.launch { themes.ensureRelease() }
    }

    /** Installs Linux in the background, with [agents]; progress shows in [Bootstrap.state] and the notification. */
    fun installLinux(agents: List<Agent>) = runLinux { bootstrap.install(agents) }

    /** Continues a failed install, or a failed update of an installed system. */
    fun retryLinux() = if (linuxStopped) startLinux() else runLinux { bootstrap.run() }

    /** Runs [work] with the foreground service up, so it goes on outside the app; then starts Linux if it's installed. */
    private fun runLinux(work: suspend () -> Unit) {
        if (linuxJob?.isActive == true) return
        linuxJob = scope.launch { withService(work) }
    }

    private suspend fun withService(work: suspend () -> Unit) {
        setService(true)
        withContext(Dispatchers.IO) {
            if (!prepared) {
                proot.prepare()
                prepared = true
            }
        }
        work()
        if (bootstrap.isInstalled) onLinuxReady() else setService(false)
    }

    /**
     * Stops an installed Linux without deleting anything (its notification's Stop): every guest process ends (Linux
     * apps, terminals, background services, agents, widgets' commands) and the foreground service goes. It stays
     * stopped across restarts, until [startLinux].
     */
    fun stopLinux() {
        if (linuxStopped || !bootstrap.isInstalled) return
        saveStopped(true)
        // After a start still under way, which would bring it up again.
        val before = linuxJob
        linuxJob =
            scope.launch {
                before?.join()
                linux = false
                chat?.close()
                widgets.linuxChanged(false)
                audio.stop()
                sessionBus.stop()
                xwayland.stop()
                linuxNotifications.stop()
                withContext(Dispatchers.IO) { proot.stop() }
                setService(false)
            }
    }

    /** Starts a Linux stopped with [stopLinux], as at launch, with update steps that waited; nothing if it isn't stopped. */
    fun startLinux() {
        if (!linuxStopped) return
        saveStopped(false)
        val before = linuxJob
        // Guest commands can start at once (the chat's agent), unless a stop is still killing them.
        if (before?.isActive != true) proot.stopped = false
        linuxJob =
            scope.launch {
                before?.join()
                proot.stopped = false
                withService { bootstrap.run() }
            }
    }

    /**
     * Deletes Linux: its apps, agents, packages and home. Themes, widgets and
     * the home screen stay; widgets that need Linux turn back into placeholders.
     */
    fun removeLinux() {
        if (!bootstrap.isInstalled || linuxJob?.isActive == true) return
        linuxJob =
            scope.launch {
                linux = false
                widgets.linuxChanged(false)
                audio.stop()
                sessionBus.stop()
                xwayland.stop()
                linuxNotifications.stop()
                withContext(Dispatchers.IO) { proot.killAll() }
                bootstrap.remove()
                withContext(Dispatchers.IO) {
                    updates.forget()
                    agents.load()
                }
                gpu.turnOff()
                linuxApps.clear()
                linuxIcons.clear()
                linuxMasks.clear()
                setService(false)
                // Removed while stopped: the next install runs.
                saveStopped(false)
                proot.stopped = false
            }
    }

    /** The foreground service keeps the process, and with it Linux, alive; only while Linux is installed or installing. */
    private fun setService(on: Boolean) {
        // Android 12+ refuses a foreground service started from the background; the work then goes on without it.
        runCatching { LinuxService.set(context, on) }.onFailure { Log.w(TAG, "cannot start the service", it) }
    }

    /** Guest configs follow the theme and the installed agents; only while there is a guest. Off the main thread: it hashes every file. */
    private fun syncGuest() {
        if (linux) scope.launch(Dispatchers.IO) { provisioner.sync() }
    }

    /** Whether the bridges and the Wayland server are up; they run until the process ends, even if Linux is removed. */
    private var servicesStarted = false

    private suspend fun onLinuxReady() {
        if (linux) return
        if (!servicesStarted) {
            servicesStarted = true
            updateOutput()
            val guestFiles =
                object : dev.omalauncher.wayland.GuestFiles {
                    override val staging = java.io.File(proot.tmpDir, "clipboard")

                    override fun guestPath(host: java.io.File) = proot.guestPath(host)

                    override fun hostFile(guestPath: String) = proot.hostFile(guestPath)
                }
            val clipboard = AndroidClipboard(context, server::clipboardChanged, guestFiles)
            synchronized(server) { server.selection.system = clipboard }
            keyboard.saveImage = clipboard::stage
            context.registerComponentCallbacks(
                object : ComponentCallbacks {
                    override fun onConfigurationChanged(newConfig: Configuration) = updateOutput()

                    @Deprecated("Deprecated in Java")
                    override fun onLowMemory() = Unit
                },
            )
            withContext(Dispatchers.IO) {
                server.start()
                proot.procShim.start()
                openBridge.start()
                androidBridge.start()
                dns.start()
                agents.trustAgentDirs(*MAKING_DIRS)
            }
        } else {
            // Linux installed again: its new home has no foot-font.ini yet.
            terminalFont.write()
        }
        val asked =
            synchronized(waiting) {
                linux = true
                waiting.toList().also { waiting.clear() }
            }
        asked.forEach { it() }
        // Search finds Linux apps before the app list is ever opened.
        scope.launch { refreshApps() }
        // Themes picked without Linux are written into the guest now.
        themes.renderGuest()
        withContext(Dispatchers.IO) {
            // A fresh install unpacked the rootfs after proot.prepare().
            proot.prepareRootfs()
            provisioner.sync()
            audio.start()
            sessionBus.start()
            xwayland.start()
            linuxNotifications.start()
            applyKeymap()
            agents.load()
        }
        widgets.linuxChanged(true)
        refreshApps()
        withContext(Dispatchers.IO) { updates.load() }
        scope.launch {
            // Update steps that need the network; the home screen doesn't wait for them.
            bootstrap.runBacklog()
            updates.check()
        }
        // Apps render in software until the GPU passed its check on this system build.
        scope.launch { gpu.recheck() }
    }

    /** Turns GPU acceleration on (installing and checking the driver) or off, for Linux apps started from then on. */
    fun setGpu(on: Boolean) {
        if (!linux) return
        if (on) scope.launch { gpu.turnOn() } else gpu.turnOff()
    }

    /** Runs every pending update (packages and agents); the drawer then lists what changed. */
    fun updateSystem() {
        scope.launch {
            updates.updateAll()
            refreshApps()
        }
    }

    /**
     * Tells Wayland clients the screen's size and scale; they get it again on
     * rotation, a density change or a new Android font size, which also sizes
     * the terminal font.
     */
    private fun updateOutput() {
        val metrics = context.resources.displayMetrics
        val mmPerPx = 25.4f / metrics.xdpi
        val scale = outputScale()
        server.updateOutput(
            OutputInfo(
                metrics.widthPixels,
                metrics.heightPixels,
                scale,
                (metrics.widthPixels * mmPerPx).toInt(),
                (metrics.heightPixels * mmPerPx).toInt(),
            ),
        )
        terminalFont.update(metrics.density, context.resources.configuration.fontScale, scale, metrics.widthPixels)
        // Windows open at the old scale would keep their old logical size; the server only resends wl_output.
        wm.reconfigureAll()
    }

    /**
     * wl_output scales are integers, so the density rounds up (2.625 -> 3): Linux apps are then never smaller than
     * Android's own UI, which touch needs, and a phone is about 360 px wide, the size libadwaita lays out for phones.
     * [TerminalFont] keeps the terminal's text at its size.
     */
    private fun outputScale(): Int {
        return linuxScale(context.resources.displayMetrics.density, isDesktopMode(context.resources.configuration))
    }

    /** Re-runs update steps that failed, e.g. offline; see [Bootstrap.updates]. */
    fun retryUpdates() {
        if (linux) scope.launch { bootstrap.runBacklog() }
    }

    /**
     * Launcher screens showing now: the home screen and Linux windows. Guest
     * helpers that only matter on screen (the /proc stand-ins) pause at zero.
     */
    private var screens = 0

    fun screenStarted() {
        if (screens++ == 0) proot.procShim.setActive(true)
        // Only checks when the last check is hours old; see SystemUpdates.
        if (linux) scope.launch { updates.check() }
    }

    fun screenStopped() {
        screens = (screens - 1).coerceAtLeast(0)
        if (screens == 0) proot.procShim.setActive(false)
    }

    /** Draws every icon from [name]'s pack from now on (Linux's too, in its look), or the apps' own for null. */
    fun useIconPack(name: String?) {
        androidApps.useIconPack(name)
        linuxIcons.clear()
        linuxMasks.clear()
        scope.launch { refreshApps() }
    }

    /** Rescans .desktop entries; the list only changes (and recomposes) when entries do. */
    suspend fun refreshApps() {
        if (!linux) return
        val apps = withContext(Dispatchers.IO) { loadLinuxApps(proot) }
        if (apps != linuxApps.toList()) {
            linuxApps.clear()
            linuxApps += apps
        }
        val ids = apps.mapTo(HashSet()) { it.id }
        linuxIcons.keys.retainAll(ids)
        linuxMasks.keys.retainAll(ids)
        val missing = apps.filter { it.icon != null && it.id !in linuxIcons }
        if (missing.isEmpty()) return
        val size = (52 * context.resources.displayMetrics.density).toInt()
        val loaded =
            withContext(Dispatchers.IO) {
                missing.mapNotNull { app ->
                    val file = resolveLinuxIcon(proot.rootfs, app.icon!!) ?: return@mapNotNull null
                    decodeIcon(file, size)?.let { Triple(app.id, (androidApps.packWrap(it) ?: adaptiveBitmap(it)).asImageBitmap(), bitmapMask(it).asImageBitmap()) }
                }
            }
        for ((id, icon, mask) in loaded) {
            linuxIcons[id] = icon
            linuxMasks[id] = mask
        }
    }

    /** A pinned app's icon as the drawer shows it, or its silhouette; null until loaded, or if it has none. */
    fun shortcutIcon(
        shortcut: Shortcut,
        mono: Boolean,
    ): ImageBitmap? {
        shortcut.component?.let { androidAppKey(it, shortcut.profile) }?.let { return if (mono) androidApps.masks[it] else androidApps.icons[it] }
        val id = shortcut.linux?.id ?: return null
        return if (mono) linuxMasks[id] else linuxIcons[id]
    }

    /** Wayland app_id -> name for windows we started, so their Android tasks get a proper label. */
    private val launchedNames = ConcurrentHashMap<String, String>()

    /** Wayland app_id -> the agent running in it, for sessions not named after their agent ("New app"). */
    private val launchedAgents = ConcurrentHashMap<String, Agent>()

    /** Whether a window's foot takes its size from foot.ini, as its own terminals, plain foot and most tiles do. */
    private fun followsTerminalFont(appId: String) =
        when {
            appId == "foot" -> true
            launchedNames.containsKey(appId) -> !terminalFont.hasOwnSize(appId)
            appId.startsWith(TerminalTiles.APP_ID_PREFIX) -> !terminals.hasOwnFont(appId)
            else -> false
        }

    /**
     * Opens [command] (or a shell) in a terminal named [name]. Each gets its own
     * foot app_id, so Recents shows "Grok" or "btop" rather than one "foot" per window.
     * An [agent] session gets the agent's logo and Recents entry whatever it's named.
     * What its shell detaches (nohup, setsid, `pg_ctl start`) keeps running after it closes, as on a desktop: background
     * services, until they end or Linux is stopped. With style.toml's terminal.built-in it opens in the launcher's own
     * terminal instead, where this build has it.
     */
    fun terminal(
        command: String?,
        name: String,
        agent: Agent? = null,
    ) {
        if (!linux) {
            if (!withLinux { terminal(command, name, agent) }) linuxWanted = true
            return
        }
        // Claude Code may have rewritten its settings since Linux started.
        if (agent?.bin == "claude") thread(name = "trust") { agents.trustAgentDirs(*MAKING_DIRS) }
        if (builtInTerminal) {
            // An agent's own app-list entry comes without its agent: found by name, as agentOf does for foot windows.
            val runs = agent ?: AGENTS.firstOrNull { it.name == name }
            val window = terminalWindows.add(command, name, runs, terminalFont.sizeOf(command))
            openWindowTask(name, runs, "omarchy://${TerminalWindows.HOST}/${window.id}")
            return
        }
        val appId = terminalAppId(name, agent)
        launchedNames[appId] = name
        if (agent != null) launchedAgents[appId] = agent
        val args = command?.let { " -e bash -c " + shellQuote(it) }.orEmpty()
        launchApp("foot --app-id=$appId${terminalFont.optionFor(appId, command)}$args")
    }

    /** Whether new terminals open in the built-in terminal: picked in style.toml, and in this build. */
    private val builtInTerminal get() = style.style[Style.TERMINAL_BUILT_IN] && TerminalLibrary.available

    /** The app_id of a terminal [terminal] opens; per agent, so a Claude and a Grok "New app" don't share one. */
    private fun terminalAppId(
        name: String,
        agent: Agent? = null,
    ): String {
        val slug = if (agent == null || agent.name == name) name else "${agent.bin} $name"
        return "omarchy." + slug.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
    }

    /** Opens a pinned app from the home screen. A Linux one runs its current desktop entry, which an update may have changed. */
    fun open(shortcut: Shortcut) {
        shortcut.linux?.let { pinned -> launch(linuxApps.firstOrNull { it.id == pinned.id } ?: pinned) }
        shortcut.component?.let { androidApps.open(it, shortcut.profile) }
    }

    /** Puts [app] on the phone's own home screen (One UI's, DeX's desktop); false if that home can't take one. */
    fun pinToSystemHome(app: LinuxApp) = SystemShortcuts.pin(context, app, linuxIcons[app.id]?.asAndroidBitmap())

    /**
     * Opens [app] from its icon on the phone's launcher ([SystemShortcuts]): its current desktop entry once Linux has
     * read them, the shortcut's copy before. With Linux off, the launcher opens on it, to offer it.
     */
    fun openFromShortcut(app: LinuxApp) {
        start()
        val opened = withLinux { launch(linuxApps.firstOrNull { it.id == app.id } ?: app) }
        if (!opened) context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun launch(app: LinuxApp) {
        // Recently opened Linux apps are listed on Pilot OS's icon in the phone's launcher, for DeX's taskbar and drawer.
        SystemShortcuts.used(context, app, linuxIcons[app.id]?.asAndroidBitmap())
        // Our own Files app: open it directly rather than round-tripping through the guest.
        if (app.exec == FILES_COMMAND) return openFiles()
        // The chat's agent opens as the launcher's chat, as asking it from search does.
        if (app.id == "agent-" + chatAgent().bin) return openChat()
        // A web app an agent made opens as an app of its own, not through Linux.
        if (app.exec.startsWith("$WEBAPP_COMMAND ")) return WebAppActivity.open(context, app.exec.removePrefix("$WEBAPP_COMMAND ").trim().trim('"', '\''), app.name)
        if (app.terminal) {
            // Its newest window comes back, as Android apps do: going back to an agent finds the conversation.
            val id = terminalAppId(app.name)
            wm.appWindows.lastOrNull { it.appId == id }?.let { if (bringToFront(it)) return }
            terminalWindows.newest(app.name)?.let { if (bringToFront(it.id)) return }
            return terminal(app.exec, app.name)
        }
        // The Terminal entry runs foot itself (DefaultApps); with the built-in terminal picked it opens that, and brings
        // its newest window back as it does foot's.
        if (app.exec == TERMINAL_COMMAND && builtInTerminal) {
            terminalWindows.newest(app.name)?.let { if (bringToFront(it.id)) return }
            return terminal(null, app.name)
        }
        // Like an Android icon: an app that already has a window comes back to it. Single-instance
        // apps would otherwise just exit on a second launch, showing nothing. Quickshell apps (App Finder)
        // all share the app_id org.quickshell, so their window title, which is their name, decides.
        wm.appWindows
            .firstOrNull { (it.appId.isNotEmpty() && app.matches(it.appId)) || it.title.equals(app.name, ignoreCase = true) }
            ?.let { if (bringToFront(it)) return }
        launchApp(app.exec)
    }

    /** Moves [window]'s Android task to the front; false if it has none (yet). */
    private fun bringToFront(window: XdgToplevel): Boolean = wm.handleOf(window)?.let(::bringToFront) == true

    /** Moves the task of the window [id] (a Linux window's handle, a built-in terminal's id) to the front. */
    private fun bringToFront(id: String): Boolean {
        val task =
            context.getSystemService(ActivityManager::class.java).appTasks.firstOrNull {
                runCatching { it.taskInfo?.baseIntent?.data?.lastPathSegment }.getOrNull() == id
            } ?: return false
        // The task may have gone since it was listed.
        return runCatching { task.moveToFront() }.isSuccess
    }

    /** The name to show for a Linux window: launch name, then .desktop entry, then its title. */
    fun displayName(
        appId: String,
        title: String,
    ): String {
        launchedNames[appId]?.let { return it }
        linuxApps.firstOrNull { it.matches(appId) }?.let { return it.name }
        return title.ifEmpty { appId.ifEmpty { "Linux" } }
    }

    /** The agent running in a Linux window: one started for it, or one named after it. */
    fun agentOf(
        appId: String,
        name: String?,
    ): Agent? = launchedAgents[appId] ?: AGENTS.firstOrNull { it.name == name }

    /** The drawer icon of the app called [name] (an agent's logo, say); null until loaded, or if it has none. */
    fun iconNamed(name: String): ImageBitmap? = linuxApps.firstOrNull { it.name == name }?.let { linuxIcons[it.id] }

    /** Opens the Files app, at [path] (a guest path) if given. */
    fun openFiles(path: String? = null) {
        context.startActivity(
            Intent(context, FilesActivity::class.java)
                .putExtra(FilesActivity.EXTRA_PATH, path)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            LaunchOrigin.options(),
        )
    }

    /** Starts a command inside the guest; its output goes to logcat. Returns at once; [onExit] runs on the launch thread. */
    fun launch(
        command: String,
        onExit: () -> Unit = {},
    ) = start(command, keepChildren = false, onExit)

    /**
     * Starts an app by its command, as its icon does. Unlike [launch], what the command leaves running when it
     * exits stays: some apps' commands only start the app (see [Proot.process]).
     */
    fun launchApp(command: String) = start(command, keepChildren = true) {}

    private fun start(
        command: String,
        keepChildren: Boolean,
        onExit: () -> Unit,
    ) {
        if (!linux) {
            if (!withLinux { start(command, keepChildren, onExit) }) {
                linuxWanted = true
                onExit()
            }
            return
        }
        Log.i(TAG, "launch: $command")
        thread(name = "guest-launch", isDaemon = true) {
            val code = runCatching { proot.run("exec $command", keepChildren) { Log.i(TAG, "[${command.take(24)}] $it") } }.getOrElse { -1 }
            Log.i(TAG, "exited $code: $command")
            onExit()
        }
    }

    /** keyboard.layout "auto": a connected keyboard's own layout (Android 14+), else the phone's language. */
    private fun autoKeyLayout(): KeyLayout {
        val keyboards =
            if (Build.VERSION.SDK_INT >= 34) {
                InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
                    .filter { !it.isVirtual && it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC }
                    // Hidden API (not in the SDK): where Android blocks it, the phone's language decides.
                    .mapNotNull { runCatching { InputDevice::class.java.getMethod("getKeyboardLanguageTag").invoke(it) as String? }.getOrNull() }
            } else {
                emptyList()
            }
        return KeyLayout.auto(keyboards, java.util.Locale.getDefault().language)
    }

    /**
     * Gives the windows the keymap in style.toml's keyboard.layout, compiling it first if the one there
     * is in another layout. One that doesn't compile leaves the last keymap in use. Blocks: IO.
     */
    private fun applyKeymap() {
        synchronized(keymaps) {
            // Read now, not when asked: the newest layout wins when a change and Linux's start overlap.
            val id = style.style[Style.KEYBOARD_LAYOUT]
            val layout = if (id == KeyLayout.AUTO) autoKeyLayout() else KeyLayout.of(id)
            if (keymaps.compiled() != layout) {
                runCatching { keymaps.compile(layout) }.onFailure { Log.w(TAG, "no keymap in ${layout.id}", it) }
            }
            val compiled = keymaps.compiled() ?: return
            synchronized(server) { server.input.setKeymap(proot.keymap.path) }
            keyboard.layout = compiled
        }
    }

    companion object {
        private const val TAG = "runtime"
        private const val SETUP_DONE = "setup_done"
        private const val LINUX_STOPPED = "linux_stopped"
        private const val USER_NAME = "user_name"
    }
}

/** Where the launcher starts agents to make widgets and tools, and Linux apps (see newWidgetCommand, newAppCommand). */
private val MAKING_DIRS = arrayOf("/root/${WidgetEngine.GUEST_DIR}", "/root/apps")
