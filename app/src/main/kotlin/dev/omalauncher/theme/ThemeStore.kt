package dev.omalauncher.theme

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.omalauncher.LauncherData
import dev.omalauncher.linux.Proot
import dev.omalauncher.ui.Blur
import dev.omalauncher.ui.ClockStyle
import dev.omalauncher.ui.SearchEngine
import dev.omalauncher.ui.Gesture
import dev.omalauncher.ui.Transparency
import dev.omalauncher.ui.GlancePage
import dev.omalauncher.ui.BarShortcut
import dev.omalauncher.ui.HERO_TERMINAL
import dev.omalauncher.ui.HomeLayout
import dev.omalauncher.ui.HapticLevel
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.decodeForScreen
import dev.omalauncher.upgrade.appStamp
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CopyOnWriteArraySet

private const val TAG = "themes"

/** A theme's colors bundled with the app, for picking a theme before the full themes are downloaded. */
class BundledTheme(
    val name: String,
    val colors: Map<String, String>,
) {
    val title get() = titleOf(name)
}

/** Installing a theme from its repo; see [ThemeStore.install]. */
sealed interface ThemeInstall {
    data object Idle : ThemeInstall

    data class Running(
        val name: String,
        val megabytes: Int,
    ) : ThemeInstall

    data class Failed(
        val message: String,
    ) : ThemeInstall
}

sealed interface ThemeDownload {
    data object Idle : ThemeDownload

    data class Running(
        val megabytes: Int,
    ) : ThemeDownload

    data class Failed(
        val message: String,
    ) : ThemeDownload
}

/**
 * Omarchy themes, in the launcher's own data (see [LauncherData]); the guest
 * sees them where Omarchy keeps them (~/.local/share/omarchy/themes), and the
 * user's own in ~/.config/omarchy/themes (see [ThemeDirs]).
 * Applying a theme recolors the launcher and swaps the wallpaper and, when
 * Linux is installed, writes the guest's themed configs.
 */
class ThemeStore(
    private val context: Context,
    proot: Proot,
    /** Where the picked theme and background are saved. */
    private val style: StyleStore,
    /** Whether Linux is installed; without it, nothing is written into the guest. */
    private val isLinux: () -> Boolean,
    /** Called when the guest configs depending on the theme changed; see [managed]. */
    private val onConfigChanged: () -> Unit,
) {
    private val release = OmarchyRelease(LauncherData.omarchyDir(context))
    private val dirs = themeDirs(context)
    private val guest = GuestThemeConfig(proot, release.dir)
    private val prefs = prefs(context)

    var themes by mutableStateOf<List<OmarchyTheme>>(emptyList())
        private set
    var current by mutableStateOf<OmarchyTheme?>(null)
        private set
    var background by mutableStateOf<File?>(null)
        private set
    var wallpaper by mutableStateOf<ImageBitmap?>(null)
        private set
    var download by mutableStateOf<ThemeDownload>(ThemeDownload.Idle)
        private set

    /** Every Omarchy theme's colors, from the app's assets (see scripts/fetch-theme-colors.sh). Read off the main thread. */
    val bundled: List<BundledTheme> by lazy {
        context.assets.list("themes").orEmpty().sorted().map { file ->
            val text = context.assets.open("themes/$file").bufferedReader().use { it.readText() }
            BundledTheme(file.removeSuffix(".toml"), ThemeColors.resolve(ThemeColors.parse(text)))
        }
    }

    /**
     * The themes to pick from: [bundled], with the colors of the user's
     * override where there is one, then the user's own themes.
     */
    val choices: List<BundledTheme> by derivedStateOf {
        val own = themes.filter { it.own != null }.associateBy { it.name }
        bundled.map { b -> own[b.name]?.let { BundledTheme(it.name, it.colors) } ?: b } +
            own.values.filter { t -> bundled.none { it.name == t.name } }.map { BundledTheme(it.name, it.colors) }
    }

    /*
     * style.toml is the one record of the theme and background. What the user
     * does here ([pick], [apply], [setBackground]) changes the style, then shows
     * it; showing ([applyPicked], [show], [showBackground]) never writes it, so
     * following an edit of the file can't write over that edit.
     */

    /** The theme picked, applied or not; its full version is applied once downloaded. */
    val picked get() = style.style[Style.THEME] ?: DEFAULT_THEME

    /**
     * No theme on the launcher: the phone's own wallpaper behind it and [deviceColors]. Linux keeps the
     * last theme's configs, so they aren't taken away; picking a theme again restyles both.
     */
    var usesDevice by mutableStateOf(prefs.getBoolean(DEVICE, false))
        private set

    fun useDevice() {
        usesDevice = true
        prefs.edit().putBoolean(DEVICE, true).apply()
        applyDevice()
        // With no image of its own, the launcher's window shows Android's wallpaper.
        wallpaper = null
    }

    private fun applyDevice() {
        Palette.apply(deviceColors())
        // As stock launchers do: dark text only on a wallpaper that says it suits it.
        val hints = runCatching { WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.colorHints }.getOrNull() ?: 0
        Palette.onWallpaper = if (hints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0) Color(0xFF333338) else Color.White
    }

    /**
     * GNOME's Adwaita colors in the phone's accent (Android 12 and up; GNOME's blue before), light or dark as the
     * phone is. Read when the launcher starts, so a switch between light and dark shows after a restart.
     */
    private fun deviceColors(): Map<String, String> {
        val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val accent =
            if (Build.VERSION.SDK_INT >= 31) {
                "#%06x".format(0xFFFFFF and context.getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600))
            } else {
                "#3584e4"
            }
        val adwaita =
            if (dark) {
                mapOf("background" to "#222226", "foreground" to "#ffffff", "muted" to "#9a9996", "red" to "#ff7b63", "orange" to "#ffa348", "yellow" to "#f8e45c", "green" to "#8ff0a4", "cyan" to "#93ddc2", "blue" to "#99c1f1", "magenta" to "#dc8add")
            } else {
                mapOf("background" to "#fafafb", "foreground" to "#333338", "muted" to "#77767b", "red" to "#e01b24", "orange" to "#e66100", "yellow" to "#e5a50a", "green" to "#26a269", "cyan" to "#2190a4", "blue" to "#1c71d8", "magenta" to "#9141ac")
            }
        return ThemeColors.resolve(adwaita + mapOf("mode" to if (dark) "dark" else "light", "accent" to accent))
    }

    private fun leaveDevice() {
        if (!usesDevice) return
        usesDevice = false
        Palette.onWallpaper = null
        prefs.edit().putBoolean(DEVICE, false).apply()
    }

    /** Recolors the launcher right away and remembers the choice, with its first background, until the theme itself is installed. */
    fun pick(theme: BundledTheme) {
        leaveDevice()
        Palette.apply(theme.colors)
        style.update { it.with(Style.THEME, theme.name).with(Style.BACKGROUND, null) }
    }

    /**
     * Shows the theme and background the style names, once the theme is on
     * disk: wallpaper, launcher colors and guest configs. Returns whether it was.
     */
    suspend fun applyPicked(): Boolean {
        val theme = themes.firstOrNull { it.name == picked } ?: return false
        val backgrounds = theme.backgrounds()
        val bgName = style.style[Style.BACKGROUND]
        val bg = bgName?.let { n -> backgrounds.firstOrNull { it.name == n } }
        if (bgName != null && bg == null) style.report("background: \"$bgName\" isn't one of ${theme.name}'s backgrounds; showing its first")
        val target = bg ?: backgrounds.firstOrNull()
        when {
            theme.name != current?.name || theme.colors != current?.colors -> show(theme, target)
            target != background -> showBackground(target)
        }
        return true
    }

    /**
     * The picked theme's bundled colors until the themes are loaded (or
     * downloaded, on a fresh install). Reads one small asset, so it's fine
     * before the first frame.
     */
    fun loadPalette() {
        // A user's own theme has no bundled colors.
        if (usesDevice) {
            applyDevice()
        } else {
            runCatching { ThemeColors.resolve(ThemeColors.parse(context.assets.open("themes/$picked.toml").bufferedReader().use { it.readText() })) }
                .recoverCatching { checkNotNull(dirs.load(picked)).colors }
                .onSuccess { Palette.apply(it) }
        }
    }

    // The parts of the launcher's style that aren't in style.toml (home, the app list, gestures) are kept in
    // preferences, read as the store is made, before the first frame, and changed by the setters below.
    init {
        // Home styles v2: the minimal home was the clock over the widget pages, now the pages home.
        if (prefs.getInt(HOME_STYLES, 1) < 2) {
            val edit = prefs.edit().putInt(HOME_STYLES, 2)
            if (prefs.getString(HOME_LAYOUT, null) == "minimal") edit.putString(HOME_LAYOUT, HomeLayout.Pages.id)
            edit.apply()
        }
        LauncherStyle.home = HomeLayout.of(prefs.getString(HOME_LAYOUT, null))
        LauncherStyle.textAppList = prefs.getBoolean(TEXT_APP_LIST, false)
        LauncherStyle.pageCount = prefs.getInt(PAGE_COUNT, 0)
        LauncherStyle.drawerTransparency = Transparency.of(prefs.getString(DRAWER_TRANSPARENCY, null))
        LauncherStyle.drawerBlur = Blur.of(prefs.getString(DRAWER_BLUR, null))
        LauncherStyle.clockStyle = ClockStyle.of(prefs.getString(CLOCK_STYLE, null))
        LauncherStyle.wallpaperDim = prefs.getInt(WALLPAPER_DIM, 0)
        LauncherStyle.statusBar = prefs.getBoolean(STATUS_BAR, true)
        LauncherStyle.openSingleMatch = prefs.getBoolean(OPEN_SINGLE_MATCH, false)
        LauncherStyle.haptics = HapticLevel.of(prefs.getString(HAPTICS, null))
        LauncherStyle.hero = prefs.getString(HERO, null) ?: HERO_TERMINAL
        LauncherStyle.heroLow = prefs.getBoolean(HERO_LOW, false)
        // Pages added later than the saved order go at its end.
        val order = prefs.getString(GLANCE_ORDER, null)?.split(',')?.mapNotNull(GlancePage::of).orEmpty()
        LauncherStyle.glanceOrder = todayFirst(order + GlancePage.entries)
        // Never changed: the pages that start off. Changed: as saved, and pages added since that start off stay off.
        val hidden = prefs.getString(GLANCE_HIDDEN, null)
        LauncherStyle.glanceHidden =
            if (hidden == null) {
                GlancePage.OFF_BY_DEFAULT
            } else {
                hidden.split(',').mapNotNull(GlancePage::of).toSet() + GlancePage.OFF_BY_DEFAULT.filter { it !in order } - GlancePage.Date
            }
        LauncherStyle.shortcuts = prefs.getBoolean(SHORTCUTS, true)
        LauncherStyle.shortcutOrder = (prefs.getString(SHORTCUT_ORDER, null)?.split(',')?.mapNotNull(BarShortcut::of).orEmpty() + BarShortcut.entries).distinct()
        LauncherStyle.shortcutHidden = prefs.getString(SHORTCUT_HIDDEN, null)?.split(',')?.mapNotNull(BarShortcut::of)?.toSet().orEmpty()
        // Just search, unless the agent was picked.
        LauncherStyle.searchEngine = SearchEngine.of(prefs.getString(SEARCH_ENGINE, SearchEngine.Google.id))
        LauncherStyle.inAppSearch = prefs.getString(IN_APP_SEARCH, null)?.split(',')?.filter { it.isNotEmpty() }
        LauncherStyle.weatherPlaces = (prefs.getString(WEATHER_PLACES, null)?.split('|').orEmpty() + listOf("", "")).take(2)
        LauncherStyle.longPress = Gesture.of(prefs.getString(LONG_PRESS, null), Gesture.Menu)
        LauncherStyle.swipeDown = Gesture.of(prefs.getString(SWIPE_DOWN, null), Gesture.Notifications)
        LauncherStyle.swipeUp = Gesture.of(prefs.getString(SWIPE_UP, null), Gesture.Apps)
        LauncherStyle.doubleTap = Gesture.of(prefs.getString(DOUBLE_TAP, null), Gesture.None)
    }

    fun setPageCount(count: Int) {
        LauncherStyle.pageCount = count
        prefs.edit().putInt(PAGE_COUNT, count).apply()
    }

    fun setDrawerTransparency(transparency: Transparency) {
        LauncherStyle.drawerTransparency = transparency
        prefs.edit().putString(DRAWER_TRANSPARENCY, transparency.id).apply()
    }

    fun setDrawerBlur(blur: Blur) {
        LauncherStyle.drawerBlur = blur
        prefs.edit().putString(DRAWER_BLUR, blur.id).apply()
    }

    fun setClockStyle(style: ClockStyle) {
        LauncherStyle.clockStyle = style
        prefs.edit().putString(CLOCK_STYLE, style.id).apply()
    }

    fun setWallpaperDim(percent: Int) {
        LauncherStyle.wallpaperDim = percent
        prefs.edit().putInt(WALLPAPER_DIM, percent).apply()
    }

    fun setStatusBar(shown: Boolean) {
        LauncherStyle.statusBar = shown
        prefs.edit().putBoolean(STATUS_BAR, shown).apply()
    }

    /** Sets the glance card's weather place [index] (0 or 1) to [place]; blank is where the phone is, or none for the second. */
    fun setWeatherPlace(
        index: Int,
        place: String,
    ) {
        val places = LauncherStyle.weatherPlaces.toMutableList().apply { this[index] = place.trim().replace("|", " ") }
        LauncherStyle.weatherPlaces = places
        prefs.edit().putString(WEATHER_PLACES, places.joinToString("|")).apply()
    }

    fun setInAppSearch(packages: List<String>) {
        LauncherStyle.inAppSearch = packages
        prefs.edit().putString(IN_APP_SEARCH, packages.joinToString(",")).apply()
    }

    fun setSearchEngine(engine: SearchEngine?) {
        LauncherStyle.searchEngine = engine
        prefs.edit().putString(SEARCH_ENGINE, engine?.id ?: SearchEngine.AGENT).apply()
    }

    fun setShortcuts(on: Boolean) {
        LauncherStyle.shortcuts = on
        prefs.edit().putBoolean(SHORTCUTS, on).apply()
    }

    fun setShortcutOrder(
        order: List<BarShortcut>,
        hidden: Set<BarShortcut>,
    ) {
        LauncherStyle.shortcutOrder = order
        LauncherStyle.shortcutHidden = hidden
        prefs.edit().putString(SHORTCUT_ORDER, order.joinToString(",") { it.id }).putString(SHORTCUT_HIDDEN, hidden.joinToString(",") { it.id }).apply()
    }

    fun setHero(hero: String) {
        LauncherStyle.hero = hero
        prefs.edit().putString(HERO, hero).apply()
    }

    fun setHeroLow(low: Boolean) {
        LauncherStyle.heroLow = low
        prefs.edit().putBoolean(HERO_LOW, low).apply()
    }

    /** The glance card's pages in [order], those in [hidden] off. */
    fun setGlancePages(
        order: List<GlancePage>,
        hidden: Set<GlancePage>,
    ) {
        LauncherStyle.glanceOrder = todayFirst(order)
        LauncherStyle.glanceHidden = hidden - GlancePage.Date
        prefs.edit().putString(GLANCE_ORDER, LauncherStyle.glanceOrder.joinToString(",") { it.id }).putString(GLANCE_HIDDEN, LauncherStyle.glanceHidden.joinToString(",") { it.id }).apply()
    }

    /** Today's page always leads the glance card (it was movable before, and saved orders may have it anywhere). */
    private fun todayFirst(order: List<GlancePage>) = (listOf(GlancePage.Date) + order).distinct()

    fun setHaptics(level: HapticLevel) {
        LauncherStyle.haptics = level
        prefs.edit().putString(HAPTICS, level.id).apply()
    }

    fun setOpenSingleMatch(on: Boolean) {
        LauncherStyle.openSingleMatch = on
        prefs.edit().putBoolean(OPEN_SINGLE_MATCH, on).apply()
    }

    fun setLongPress(gesture: Gesture) {
        LauncherStyle.longPress = gesture
        prefs.edit().putString(LONG_PRESS, gesture.id).apply()
    }


    fun setSwipeDown(gesture: Gesture) {
        LauncherStyle.swipeDown = gesture
        prefs.edit().putString(SWIPE_DOWN, gesture.id).apply()
    }

    fun setSwipeUp(gesture: Gesture) {
        LauncherStyle.swipeUp = gesture
        prefs.edit().putString(SWIPE_UP, gesture.id).apply()
    }

    fun setDoubleTap(gesture: Gesture) {
        LauncherStyle.doubleTap = gesture
        prefs.edit().putString(DOUBLE_TAP, gesture.id).apply()
    }

    fun setTextAppList(on: Boolean) {
        LauncherStyle.textAppList = on
        prefs.edit().putBoolean(TEXT_APP_LIST, on).apply()
    }

    fun setHomeLayout(layout: HomeLayout) {
        LauncherStyle.home = layout
        prefs.edit().putString(HOME_LAYOUT, layout.id).apply()
    }

    /** In style.toml, as the launcher's look is. */
    fun setMonochromeIcons(on: Boolean) = style.update { it.with(Style.MONOCHROME_ICONS, on) }

    /** Whether our live wallpaper is the Android wallpaper; the launcher then shows it instead of drawing its own. */
    var liveWallpaperActive by mutableStateOf(false)
        private set

    suspend fun refreshLiveWallpaper() {
        liveWallpaperActive = WallpaperManager.getInstance(context).wallpaperInfo?.packageName == context.packageName
        if (!liveWallpaperActive && !usesDevice && wallpaper == null) wallpaper = decodeWallpaper(background)
    }

    private suspend fun decodeWallpaper(file: File?) = file?.let { withContext(Dispatchers.IO) { decodeForScreen(it, context)?.asImageBitmap() } }

    /** Opens Android's live wallpaper preview with our wallpaper preselected; apps can't set one silently. */
    fun liveWallpaperIntent(): Intent =
        Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(context, OmarchyWallpaperService::class.java))

    /** Whether the Omarchy files on disk are the release this app pins. */
    fun hasCurrentRelease() = release.isCurrent()

    /** Whether [load] has finished; until then it may still replace the wallpaper. */
    var loaded by mutableStateOf(false)
        private set

    /** Restores the saved theme; guest configs are already on disk from when it was applied. */
    suspend fun load() {
        try {
            restoreSaved()
        } finally {
            loaded = true
        }
    }

    private suspend fun restoreSaved() {
        themes =
            withContext(Dispatchers.IO) {
                // Loaded here first: the theme pickers read it, through [choices], on the main thread.
                bundled
                scan()
            }
        val theme = themes.firstOrNull { it.name == style.style[Style.THEME] } ?: return
        current = theme
        if (!usesDevice) Palette.apply(theme.colors)
        // Templates and how we render them may have changed with an app update.
        if (isLinux() && prefs.getString(RENDERED_BY, null) != appStamp(context)) {
            withContext(Dispatchers.IO) { guest.render(theme) }
            prefs.edit().putString(RENDERED_BY, appStamp(context)).apply()
        }
        val bg = theme.backgrounds().let { list -> list.firstOrNull { it.name == style.style[Style.BACKGROUND] } ?: list.firstOrNull() }
        // On reload a different background may replace one already showing; it stays up until the new one is decoded.
        val stale = wallpaper != null && bg != background
        background = bg
        // Decodes the wallpaper on first load, unless ours is the live one.
        refreshLiveWallpaper()
        if (stale && !liveWallpaperActive) wallpaper = decodeWallpaper(bg)
    }

    /** After a new release was downloaded: its themes, templates and configs. */
    suspend fun reload() {
        prefs.edit().remove(RENDERED_BY).apply()
        load()
        onConfigChanged()
    }

    /** Picks up themes the user added or removed in Linux; the theme menus call it when they open. */
    suspend fun rescan() {
        themes = withContext(Dispatchers.IO) { scan() }
    }

    private fun scan(): List<OmarchyTheme> = dirs.scan { name, e -> Log.w(TAG, "bad theme $name", e) }

    /** One download at a time; a second caller waits for the first one's result. */
    private val downloading = Mutex()

    /** Whether every theme is on disk; first run fetches only the picked one (see [fetchPicked]). */
    var complete by mutableStateOf(release.isCurrent())
        private set

    /** Each theme's first background at [OMARCHY_REF], bundled by scripts/fetch-theme-colors.sh. */
    private val firstBackgrounds: Map<String, String> by lazy {
        runCatching { context.assets.open("theme-backgrounds.txt").bufferedReader().use { it.readLines() } }
            .getOrDefault(emptyList())
            .mapNotNull { line -> line.split(' ', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }
            .toMap()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Single-theme fetches by theme name; each resolves to why it failed, or null. Main thread only. */
    private val prefetches = HashMap<String, Deferred<String?>>()

    /**
     * Starts fetching [name]'s colors and first wallpaper (see [fetchPicked]),
     * as soon as it's selected, so start usually finds them on disk. A failed
     * fetch is tried again on the next call.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun prefetch(name: String): Deferred<String?> {
        prefetches[name]?.let { if (!it.isCompleted || it.getCompleted() == null) return it }
        return scope.async(Dispatchers.IO) {
            if (complete || dirs.hasColors(name)) return@async null
            try {
                release.downloadTheme(name, firstBackgrounds[name])
                null
            } catch (e: Exception) {
                Log.e(TAG, "theme $name failed", e)
                e.message ?: e.toString()
            }
        }.also { prefetches[name] = it }
    }

    /**
     * [name]'s wallpaper as far as it's on the phone: the installed theme's first, or the one [prefetch] fetches
     * on a first run. Null until it's there.
     */
    fun firstBackground(name: String): File? =
        themes.firstOrNull { it.name == name }?.backgrounds()?.firstOrNull()
            ?: firstBackgrounds[name]?.let { File(LauncherData.omarchyDir(context), "themes/$name/backgrounds/$it") }?.takeIf { it.isFile }

    /**
     * First run: the picked theme's colors and first wallpaper alone, a few
     * MB, so the home screen opens fully themed; [ensureRelease] fetches the
     * rest in the background. Returns why it failed, or null once applied.
     */
    suspend fun fetchPicked(): String? {
        prefetch(picked).await()?.let { return it }
        downloading.withLock {
            themes = withContext(Dispatchers.IO) { scan() }
            applyPicked()
        }
        return null
    }

    /**
     * Downloads the pinned Omarchy release if it's missing or outdated (an
     * app update can move [OMARCHY_REF]), then applies the picked theme, or
     * reloads the current one from the new files. Returns whether the themes are current.
     */
    suspend fun ensureRelease(): Boolean =
        downloading.withLock {
            if (hasCurrentRelease()) return@withLock true
            // A single-theme fetch writing into the directory the release replaces could fail the swap.
            prefetches.values.toList().forEach { it.join() }
            if (!downloadThemes()) return@withLock false
            if (current == null) applyPicked() else reload()
            true
        }

    /** Fetches the pinned Omarchy release; see [OmarchyRelease]. Returns whether it worked. */
    private suspend fun downloadThemes(): Boolean =
        withContext(Dispatchers.IO) {
            download = ThemeDownload.Running(0)
            try {
                release.download { download = ThemeDownload.Running(it) }
                themes = scan()
                complete = true
                download = ThemeDownload.Idle
                true
            } catch (e: Exception) {
                Log.e(TAG, "download failed", e)
                download = ThemeDownload.Failed(e.message ?: e.toString())
                false
            }
        }

    var installing by mutableStateOf<ThemeInstall>(ThemeInstall.Idle)
        private set

    /**
     * Like omarchy-theme-install: fetches the theme in the GitHub repo at
     * [url] into the user's themes, replacing one of the same name, and
     * applies it. What it may hand to Linux is limited; see [ThemeDirs.isFromRepo].
     */
    suspend fun install(url: String) {
        if (installing is ThemeInstall.Running) return
        val repo = ThemeRepo.parse(url)
        if (repo == null) {
            installing = ThemeInstall.Failed("not a GitHub repo: ${url.trim()}")
            return
        }
        val name = repo.themeName
        installing = ThemeInstall.Running(name, 0)
        val staging = File(dirs.user.parentFile, ".theme-install")
        val done =
            withContext(Dispatchers.IO) {
                runCatching {
                    LauncherData.deleteTree(staging)
                    unpackTarball(repo.tarball, staging, { installing = ThemeInstall.Running(name, it) }, maxMegabytes = 200) { path ->
                        // What the launcher and Linux use: the top-level files and the backgrounds.
                        val depth = path.count { it == '/' }
                        (depth == 0 || depth == 1 && path.startsWith("backgrounds/")) && path != "unlock.png"
                    }
                    checkNotNull(ThemeDirs.colorsOf(staging)) { "it has no colors.toml or alacritty.toml" }
                    File(staging, ThemeDirs.SOURCE_MARKER).writeText(repo.url + "\n")
                    val target = File(dirs.user, name)
                    dirs.user.mkdirs()
                    LauncherData.deleteTree(target)
                    check(staging.renameTo(target)) { "can't move the theme into place" }
                }.onFailure { runCatching { LauncherData.deleteTree(staging) } }
            }
        done.exceptionOrNull()?.let { e ->
            Log.e(TAG, "installing $url failed", e)
            installing = ThemeInstall.Failed(if (e is FileNotFoundException) "${repo.label} isn't on GitHub" else e.message ?: e.toString())
            return
        }
        rescan()
        themes.firstOrNull { it.name == name }?.let { apply(it) }
        installing = ThemeInstall.Idle
    }

    /** Fetches [theme] again from where [install] got it. */
    suspend fun update(theme: OmarchyTheme) {
        ThemeDirs.sourceOf(theme)?.let { install(it.url) }
    }

    fun clearInstallError() {
        if (installing is ThemeInstall.Failed) installing = ThemeInstall.Idle
    }

    /**
     * Like omarchy-theme-remove: deletes the user's directory of [theme].
     * If it was applied, its built-in version takes over, or the default theme.
     */
    suspend fun remove(theme: OmarchyTheme) {
        val own = theme.own ?: return
        withContext(Dispatchers.IO) { LauncherData.deleteTree(own) }
        rescan()
        if (current?.name != theme.name) return
        val next = themes.firstOrNull { it.name == theme.name } ?: themes.firstOrNull { it.name == DEFAULT_THEME } ?: themes.firstOrNull()
        if (next != null) {
            apply(next)
        } else {
            current = null
            bundled.firstOrNull { it.name == DEFAULT_THEME }?.let(::pick)
        }
    }

    /** Picks [theme] with its first background, and shows it. */
    suspend fun apply(theme: OmarchyTheme) {
        style.update { it.with(Style.THEME, theme.name).with(Style.BACKGROUND, null) }
        show(theme, theme.backgrounds().firstOrNull())
    }

    /** The launcher's colors and wallpaper first, then the guest's configs, which take a while. */
    private suspend fun show(
        theme: OmarchyTheme,
        bg: File?,
    ) {
        leaveDevice()
        current = theme
        Palette.apply(theme.colors)
        showBackground(bg)
        if (!isLinux()) return
        withContext(Dispatchers.IO) {
            // Called from screen scopes, where a failed write (storage full) would crash the launcher.
            runCatching {
                guest.render(theme)
                prefs.edit().putString(RENDERED_BY, appStamp(context)).apply()
                onConfigChanged()
                guest.recolorTerminals(theme)
            }.onFailure { Log.e(TAG, "theme ${theme.name} not written to the guest", it) }
        }
    }

    /**
     * Writes the current theme into a freshly installed guest: what [apply]
     * skipped while Linux wasn't there. The caller syncs [managed] afterwards.
     */
    suspend fun renderGuest() {
        val theme = current ?: return
        withContext(Dispatchers.IO) {
            guest.render(theme)
            background?.let(guest::linkBackground)
        }
        prefs.edit().putString(RENDERED_BY, appStamp(context)).apply()
    }

    suspend fun setBackground(file: File?) {
        style.update { it.with(Style.BACKGROUND, file?.name) }
        showBackground(file)
    }

    private suspend fun showBackground(file: File?) {
        background = file
        // With the live wallpaper active, the launcher is transparent and needs no copy of its own.
        wallpaper = if (liveWallpaperActive) null else decodeWallpaper(file)
        if (file != null && isLinux()) withContext(Dispatchers.IO) { guest.linkBackground(file) }
        changeListeners.forEach { it() }
    }

    /**
     * The theme or background in style.toml changed under us (an agent, the
     * user in Linux): shows them, as picking them in the Style menu would,
     * without writing the file. A theme not downloaded yet is fetched, as on
     * first run; with the key gone, the default theme is back.
     */
    suspend fun followStyle() {
        rescan()
        if (applyPicked()) return
        val name = picked
        val bundledTheme = bundled.firstOrNull { it.name == name }
        if (bundledTheme == null || complete) {
            style.report("theme: no theme named \"$name\" in ~/.local/share/omarchy/themes or ~/.config/omarchy/themes")
            return
        }
        Palette.apply(bundledTheme.colors)
        fetchPicked()?.let { style.report("theme: \"$name\" couldn't be downloaded: $it") }
    }

    /**
     * Like omarchy-theme-bg-install, then picking it: copies an image into the
     * current theme's ~/.config/omarchy/backgrounds/<theme> and shows it.
     * Formats Linux can't read (HEIC, GIF) are re-encoded as JPEG.
     */
    suspend fun addBackground(uri: Uri) {
        val theme = current ?: return
        val file = withContext(Dispatchers.IO) {
            val dir = File(dirs.backgrounds, theme.name)
            val type = context.contentResolver.getType(uri)
            val ext = when (type) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                else -> "jpg"
            }
            val out = File(dir, "image-${System.currentTimeMillis()}.$ext")
            runCatching {
                dir.mkdirs()
                val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())
                if (type in listOf("image/png", "image/webp", "image/jpeg")) {
                    input.use { i -> out.outputStream().use { i.copyTo(it) } }
                } else {
                    val bmp = input.use(BitmapFactory::decodeStream) ?: error("can't decode $type")
                    out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    // A photo at full size, tens of MB: gone now rather than at the next GC.
                    bmp.recycle()
                }
                out
            }.onFailure {
                out.delete()
                Log.e(TAG, "background not added", it)
            }.getOrNull()
        } ?: return
        setBackground(file)
    }

    /**
     * Deletes [file], a background the user added to the current theme ([OmarchyTheme.isAdded]); the theme's own stay.
     * Showing, the theme's first background takes its place.
     */
    suspend fun removeBackground(file: File) {
        val theme = current ?: return
        if (!theme.isAdded(file)) return
        withContext(Dispatchers.IO) { file.delete() }
        if (background == file) setBackground(theme.backgrounds().firstOrNull()) else changeListeners.forEach { it() }
    }

    /**
     * Guest configs for Omarchy's apps, in the current theme's colors. Before
     * [load] ran, the saved theme's: leaving them out would count as removing them.
     */
    fun managed() = guest.managed(current ?: savedTheme())

    /**
     * The themes Pilot OS adds to Omarchy's (assets/seed-themes), in the user's themes as defaults: the user's to edit or
     * remove, and not brought back once removed. Catppuccin Mauve: Omarchy's Catppuccin Mocha with the Mauve accent.
     */
    fun seeded(): List<Managed> =
        assetFiles(SEED_THEMES).map { path ->
            Managed(File(dirs.user, path.removePrefix("$SEED_THEMES/")), Policy.Seeded) { context.assets.open(path).use { it.readBytes() } }
        }

    /** Every file under [dir] in the app's assets, by its asset path. */
    private fun assetFiles(dir: String): List<String> =
        context.assets.list(dir).orEmpty().flatMap { name ->
            val path = "$dir/$name"
            if (context.assets.list(path).isNullOrEmpty()) listOf(path) else assetFiles(path)
        }

    private fun savedTheme(): OmarchyTheme? {
        val name = style.style[Style.THEME] ?: return null
        return runCatching { dirs.load(name) }.getOrNull()
    }

    companion object {
        /** The Omarchy commit themes and configs come from. Changing it updates them on every install. */
        const val OMARCHY_REF = "8b4eae66da2938ba9559f103b18dbf85cdf28a70"

        /** Where [seeded]'s themes are in the app's assets. */
        private const val SEED_THEMES = "seed-themes"

        private const val DEVICE = "device_theme"
        private const val HOME_LAYOUT = "home_layout"
        private const val HOME_STYLES = "home_styles"
        private const val TEXT_APP_LIST = "text_app_list"
        private const val PAGE_COUNT = "page_count"
        private const val DRAWER_TRANSPARENCY = "drawer_transparency"
        private const val DRAWER_BLUR = "drawer_blur"
        private const val CLOCK_STYLE = "clock_style"
        private const val WALLPAPER_DIM = "wallpaper_dim"
        private const val STATUS_BAR = "status_bar"
        private const val OPEN_SINGLE_MATCH = "open_single_match"
        private const val HAPTICS = "haptics"
        private const val SHORTCUTS = "shortcuts"
        private const val SHORTCUT_ORDER = "shortcut_order"
        private const val SHORTCUT_HIDDEN = "shortcut_hidden"
        private const val GLANCE_ORDER = "glance_order"
        private const val HERO = "home_hero"
        private const val HERO_LOW = "home_hero_low"
        private const val GLANCE_HIDDEN = "glance_hidden"
        private const val SEARCH_ENGINE = "search_engine"
        private const val IN_APP_SEARCH = "in_app_search"
        private const val WEATHER_PLACES = "weather_places"
        private const val LONG_PRESS = "long_press"
        private const val SWIPE_DOWN = "swipe_down"
        private const val SWIPE_UP = "swipe_up"
        private const val DOUBLE_TAP = "double_tap"
        private const val RENDERED_BY = "rendered_by"
        /** Black and grey, as minimal launchers look. */
        private const val DEFAULT_THEME = "vantablack"

        /** Called on the main thread after the theme or background changes (the live wallpaper listens). */
        val changeListeners = CopyOnWriteArraySet<() -> Unit>()

        private fun prefs(context: Context) = context.getSharedPreferences("themes", Context.MODE_PRIVATE)

        private fun themeDirs(context: Context) =
            ThemeDirs(
                File(LauncherData.omarchyDir(context), "themes"),
                LauncherData.userThemesDir(context),
                LauncherData.userBackgroundsDir(context),
            )

        /**
         * The saved theme colors and background, read straight from disk. The wallpaper
         * service can run without the launcher (e.g. after a reboot), so this needs no store.
         */
        fun savedSelection(context: Context): Pair<Map<String, String>, File?>? {
            val saved = StyleStore.read(context)
            val name = saved[Style.THEME] ?: return null
            val theme = runCatching { themeDirs(context).load(name) }.getOrNull() ?: return null
            // Unset, or not one of the theme's: its first, as the launcher shows.
            val bg = theme.backgrounds().let { list -> list.firstOrNull { it.name == saved[Style.BACKGROUND] } ?: list.firstOrNull() }
            return theme.colors to bg
        }
    }
}
