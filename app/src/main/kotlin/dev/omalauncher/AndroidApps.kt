package dev.omalauncher

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.PathParser
import dev.omalauncher.ui.adaptiveBitmap
import dev.omalauncher.ui.iconMask
import dev.omalauncher.upgrade.Versioned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class AndroidApp(
    val label: String,
    val component: ComponentName,
    /** The profile it's installed in: the launcher's own, or one beside it like a work profile, where the same app can be installed again. */
    val user: UserHandle,
    /** [user]'s serial number, unlike its id never reused; null for the launcher's own profile. */
    val profile: Long? = null,
    /** Preinstalled and never updated-in-place away from that: can't be uninstalled, only disabled. */
    val system: Boolean = false,
    /** [user] is a clone profile, holding a second copy of an app the owner has too, rather than a work profile. */
    val clone: Boolean = false,
    /** Its Play category ("Maps & navigation") and its own description, if it has one: search finds it by these, last. */
    val description: String? = null,
    /** Its Play category as [ApplicationInfo.category] has it, for sorting into folders; -1 for none. */
    val category: Int = ApplicationInfo.CATEGORY_UNDEFINED,
) {
    /** Stable across restarts and unique across profiles; icons, usage and pinned apps go by it. */
    val key get() = androidAppKey(component, profile)

    /** Its key in the app list, among other kinds of apps: what folders hold. */
    val listKey get() = "a:$key"

    /** What screen readers say: "Work WhatsApp" or "Clone WhatsApp" beside "WhatsApp". */
    val spoken get() = spokenLabel(label, profile, clone)

    /** In a work profile: neither the launcher's own nor a clone. */
    val work get() = profile != null && !clone
}

/** [label] as screen readers say it, worded as Android's own badged labels; [profile] and [clone] as in [AndroidApp]. */
fun spokenLabel(
    label: String,
    profile: Long?,
    clone: Boolean = false,
) = when {
    profile == null -> label
    clone -> "Clone $label"
    else -> "Work $label"
}

/** The activity alone in the launcher's own profile, as keys were before other profiles were listed; `@serial` in any other. */
fun androidAppKey(
    component: ComponentName,
    profile: Long?,
) = component.flattenToShortString() + (profile?.let { "@$it" } ?: "")

/**
 * The phone's launchable apps, loaded once per process and kept current through
 * LauncherApps callbacks, so the drawer never waits on PackageManager.
 * Labels arrive first; icons fill in behind them. Apps in a work profile are listed beside the
 * owner's with a briefcase on their icons, apps in a clone profile with the clone mark stock
 * launchers use. Private space stays hidden: listing it takes ACCESS_HIDDEN_PROFILES.
 */
class AndroidAppCatalog(
    private val context: Context,
) {
    /** The apps the drawer and the bar offer: hidden ones left out, renamed ones under their new names. */
    val apps = mutableStateListOf<AndroidApp>()

    /** The apps hidden from the drawer and the bar, for settings › hidden apps to bring back. */
    val hidden = mutableStateListOf<AndroidApp>()

    /** By [AndroidApp.key]. */
    val icons = mutableStateMapOf<String, ImageBitmap>()

    /** Alpha-only silhouettes of the same icons, for the monochrome icon style. */
    val masks = mutableStateMapOf<String, ImageBitmap>()

    /** Serial numbers of the profiles whose apps are paused (work apps turned off); their apps show dimmed. */
    var pausedProfiles by mutableStateOf(emptySet<Long>())
        private set

    /** Whether an app in [profile] (as in [AndroidApp.profile]) is paused. */
    fun paused(profile: Long?) = profile != null && profile in pausedProfiles

    /** Serial numbers of the clone profiles, whose apps are second copies of the owner's, not work apps. */
    var cloneProfiles by mutableStateOf(emptySet<Long>())
        private set

    /** Whether [profile] (as in [AndroidApp.profile]) is a clone profile. */
    fun cloned(profile: Long?) = profile != null && profile in cloneProfiles

    /** Serial numbers of the work profiles (Android allows one); the drawer gives their apps a tab of their own, even while there are none. */
    var workProfiles by mutableStateOf(emptySet<Long>())
        private set

    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val iconDispatcher = Dispatchers.IO.limitedParallelism(4)
    private var loading: Job? = null

    /** Icon edge in px: the drawer's 52dp icon at this screen's density. */
    private val iconPx = (52 * context.resources.displayMetrics.density).toInt().coerceAtLeast(48)

    fun start() {
        launcherApps.registerCallback(
            object : LauncherApps.Callback() {
                override fun onPackageAdded(packageName: String, user: UserHandle) = reload()

                override fun onPackageRemoved(packageName: String, user: UserHandle) = reload()

                // Updates can change the icon, so drop the cached one.
                override fun onPackageChanged(packageName: String, user: UserHandle) = reload(evict = packageName)

                override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()

                override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
            },
        )
        // A work profile added, removed, paused or resumed; the package callback doesn't tell.
        val profileChanged =
            IntentFilter().apply {
                addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
                addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
                addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
                addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
                if (Build.VERSION.SDK_INT >= 35) {
                    addAction(Intent.ACTION_PROFILE_ADDED)
                    addAction(Intent.ACTION_PROFILE_REMOVED)
                    addAction(Intent.ACTION_PROFILE_AVAILABLE)
                    addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
                }
            }
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) = reload()
            }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, profileChanged, Context.RECEIVER_NOT_EXPORTED) else context.registerReceiver(receiver, profileChanged)
        replate()
        reload()
    }

    /**
     * Opens [app] in its profile. One in a paused work profile asks to turn work apps back on
     * instead (the system may ask for the work PIN first); a second tap then opens it.
     */
    fun open(app: AndroidApp) = open(app.component, app.user)

    /** Opens a pinned app; [profile] as in [AndroidApp.profile]. */
    fun open(
        component: ComponentName,
        profile: Long?,
    ) {
        val user = if (profile == null) Process.myUserHandle() else userManager.getUserForSerialNumber(profile)
        if (user == null) {
            Log.w(TAG, "cannot open $component: its profile $profile is gone")
            return
        }
        open(component, user)
    }

    private fun open(
        component: ComponentName,
        user: UserHandle,
    ) {
        if (userManager.isQuietModeEnabled(user)) {
            runCatching { userManager.requestQuietModeEnabled(false, user) }.onFailure { Log.w(TAG, "cannot resume profile $user", it) }
            return
        }
        // Uninstalled or disabled since the list was loaded.
        runCatching { launcherApps.startMainActivity(component, user, LaunchOrigin.bounds(), LaunchOrigin.options()) }
            .onFailure { Log.w(TAG, "cannot open $component in $user", it) }
    }

    /**
     * Pauses the work profiles or turns them back on, like stock launchers' work apps switch.
     * The system only lets the default launcher, while it's in front; turning them on may ask for the work PIN.
     */
    fun pauseWork(pause: Boolean) {
        for (profile in workProfiles) {
            val user = userManager.getUserForSerialNumber(profile) ?: continue
            runCatching { userManager.requestQuietModeEnabled(pause, user) }
                .onFailure { Log.w(TAG, "cannot ${if (pause) "pause" else "resume"} profile $profile", it) }
        }
    }

    /** The system's App info page, as stock launchers open it. */
    fun openInfo(app: AndroidApp) {
        runCatching { launcherApps.startAppDetailsActivity(app.component, app.user, null, null) }
            .onFailure { Log.w(TAG, "cannot open info for ${app.component}", it) }
    }

    /** Asks the system to uninstall; the list updates through the package callback. */
    fun uninstall(app: AndroidApp) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.component.packageName))
                    .putExtra(Intent.EXTRA_USER, app.user)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { Log.w(TAG, "cannot uninstall ${app.component}", it) }
    }

    /** Takes [app] out of the drawer and the bar's results; pinned tiles stay. */
    fun hide(app: AndroidApp) = custom.edit { it.hidden += app.customKey }

    fun unhide(app: AndroidApp) = custom.edit { it.hidden -= app.customKey }

    /** Shows [app] as [label] everywhere the launcher lists it; blank goes back to the app's own name. */
    fun rename(
        app: AndroidApp,
        label: String,
    ) = custom.edit {
        if (label.isBlank()) it.labels -= app.customKey else it.labels[app.customKey] = label.trim()
    }

    /** The app's own name, before any rename: what the rename dialog offers to go back to. */
    fun originalLabel(app: AndroidApp): String = names[app.key] ?: app.label

    /**
     * The app's shortcuts (New message, Selfie, …) as stock launchers list them on a long press: its static and
     * dynamic ones, by rank. Empty unless this is the default home app, which Android requires to read them.
     */
    fun shortcuts(app: AndroidApp): List<ShortcutInfo> {
        if (!launcherApps.hasShortcutHostPermission()) return emptyList()
        val query =
            LauncherApps
                .ShortcutQuery()
                .setPackage(app.component.packageName)
                .setActivity(app.component)
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
        return runCatching { launcherApps.getShortcuts(query, app.user) }
            .onFailure { Log.w(TAG, "cannot list shortcuts of ${app.component}", it) }
            .getOrNull()
            .orEmpty()
            .filter { it.isEnabled }
            .sortedWith(compareBy<ShortcutInfo> { !it.isDeclaredInManifest }.thenBy { it.rank })
            .take(MAX_SHORTCUTS)
    }

    fun startShortcut(shortcut: ShortcutInfo) {
        runCatching { launcherApps.startShortcut(shortcut, LaunchOrigin.bounds(), LaunchOrigin.options()) }
            .onFailure { Log.w(TAG, "cannot start shortcut ${shortcut.id} of ${shortcut.`package`}", it) }
    }

    private val prefs = context.getSharedPreferences("apps", Context.MODE_PRIVATE)

    /** The icon pack the icons come from (its package), or null for the apps' own icons. */
    var iconPack by mutableStateOf(prefs.getString(ICON_PACK, null))
        private set
    private var pack: IconPack? = iconPack?.let(::loadPack)

    /** [icon] in the pack's look for icons it doesn't cover (Linux's, the launcher's own); null without one. */
    fun packWrap(icon: Bitmap): Bitmap? = pack?.wrap(icon)

    /**
     * The pack's look with nothing on it, for the launcher's own glyph icons to sit on, and the ink that reads on it;
     * null when the pack has no look (or there's no pack), and until [replate] has drawn it.
     */
    var packPlate by mutableStateOf<Pair<ImageBitmap, androidx.compose.ui.graphics.Color>?>(null)
        private set
    private var plating: Job? = null

    /** Draws [packPlate] off the main thread: a pack's first use reads its whole appfilter, thousands of entries in big ones. */
    private fun replate() {
        plating?.cancel()
        plating = scope.launch { packPlate = withContext(iconDispatcher) { plate() } }
    }

    private fun plate(): Pair<ImageBitmap, androidx.compose.ui.graphics.Color>? {
        val bmp = pack?.wrap(Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)) ?: return null
        val c = bmp.getPixel(iconPx / 2, iconPx / 2)
        val light = (0.3 * Color.red(c) + 0.59 * Color.green(c) + 0.11 * Color.blue(c)) > 140
        return bmp.asImageBitmap() to if (light) androidx.compose.ui.graphics.Color(0xDD000000) else androidx.compose.ui.graphics.Color.White
    }

    private fun loadPack(name: String) = runCatching { IconPack(context, name) }.onFailure { Log.w(TAG, "icon pack $name is gone", it) }.getOrNull()

    /** Draws every icon from [name]'s pack from now on, or the apps' own icons for null. */
    fun useIconPack(name: String?) {
        iconPack = name
        prefs.edit().putString(ICON_PACK, name).apply()
        pack = name?.let(::loadPack)
        replate()
        icons.clear()
        masks.clear()
        reload()
    }

    /** Hidden apps and new names, kept as one small document; every change reloads the lists. */
    private val custom = Customizations(context) { reload() }

    /** What [app] is, as a folder's name ("Money", "Games"), or null: words search finds it by, and a new folder's name. */
    fun autoFolderOf(app: AndroidApp): String? = autoFolder(app.label, app.component.packageName, app.category, app.system)

    /** Each app's own label from the last load, by [AndroidApp.key]. */
    private var names: Map<String, String> = emptyMap()

    private fun reload(evict: String? = null) {
        if (evict != null) {
            // In every profile: an update in one doesn't say which, and reloading an icon is cheap. Here, not in the load
            // below, which a reload right after this one cancels before it starts.
            icons.keys.removeAll { it.startsWith("$evict/") }
            masks.keys.removeAll { it.startsWith("$evict/") }
        }
        loading?.cancel()
        loading =
            scope.launch {
                val saved = custom.read()
                var paused = emptySet<Long>()
                var clones = emptySet<Long>()
                var works = emptySet<Long>()
                // The system can fail a call partway (a label's lookup threw BadParcelableException on a Galaxy A15
                // when its process died or binder ran out of buffer): the drawer keeps what it shows until the next reload.
                val all =
                    try {
                        withContext(Dispatchers.IO) {
                            val me = Process.myUserHandle()
                            // Ours first; the system lists the profiles it lets a launcher see, ours included.
                            val profiles = listOf(me) + runCatching { launcherApps.profiles }.getOrDefault(emptyList()).filter { it != me }
                            profiles
                                .flatMap { user ->
                                    val profile = if (user == me) null else userManager.getSerialNumberForUser(user)
                                    val clone = profile != null && isClone(user)
                                    if (profile != null && userManager.isQuietModeEnabled(user)) paused += profile
                                    if (profile != null && clone) clones += profile
                                    if (profile != null && !clone) works += profile
                                    runCatching { launcherApps.getActivityList(null, user) }
                                        .onFailure { Log.w(TAG, "cannot list apps in $user", it) }
                                        .getOrDefault(emptyList())
                                        .filter { it.componentName.packageName != context.packageName }
                                        .map {
                                            val info = it.applicationInfo
                                            it to AndroidApp(it.label.toString(), it.componentName, user, profile, info.flags and ApplicationInfo.FLAG_SYSTEM != 0, clone, describe(info), info.category)
                                        }
                                }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "cannot list apps", e)
                        return@launch
                    }
                pausedProfiles = paused
                cloneProfiles = clones
                workProfiles = works
                names = all.associate { it.second.key to it.second.label }
                val infos =
                    all
                        .map { (info, app) -> info to (saved.labels[app.customKey]?.let { app.copy(label = it) } ?: app) }
                        // The same app in two profiles: the owner's one first.
                        .sortedWith(compareBy({ it.second.label.lowercase() }, { it.second.profile != null }))
                val (hiddenNow, list) = infos.map { it.second }.partition { it.customKey in saved.hidden }
                if (list != apps.toList()) {
                    apps.clear()
                    apps += list
                }
                if (hiddenNow != hidden.toList()) {
                    hidden.clear()
                    hidden += hiddenNow
                }
                val present = infos.mapTo(HashSet()) { it.second.key }
                icons.keys.retainAll(present)
                masks.keys.retainAll(present)
                for ((info, app) in infos) {
                    if (app.key in icons) continue
                    launch {
                        // Both styles are rendered up front so switching is instant; masks are 1 byte per pixel.
                        val rendered =
                            withContext(iconDispatcher) {
                                runCatching {
                                    val packed = pack?.drawable(info.componentName)
                                    val d = packed ?: info.getIcon(0)
                                    var bmp = Bitmap.createBitmap(iconPx, iconPx, Bitmap.Config.ARGB_8888)
                                    d.setBounds(0, 0, iconPx, iconPx)
                                    d.draw(Canvas(bmp))
                                    // One the pack doesn't cover gets its look, where it has one; otherwise, if it isn't
                                    // adaptive (an old-style icon, or one the phone hands over drawn), the shape of the rest.
                                    if (packed == null) bmp = pack?.wrap(bmp) ?: if (d !is AdaptiveIconDrawable) adaptiveBitmap(bmp) else bmp
                                    var mask = iconMask(d, iconPx)
                                    if (app.profile != null) mask = addBadge(bmp, mask, if (app.clone) cloneMark else briefcase)
                                    bmp.asImageBitmap() to mask.asImageBitmap()
                                }.getOrNull()
                            }
                        if (rendered != null) {
                            icons[app.key] = rendered.first
                            masks[app.key] = rendered.second
                        }
                    }
                }
            }
    }

    /** [AndroidApp.description]: few apps describe themselves, but most say their Play category. */
    private fun describe(info: ApplicationInfo) =
        listOfNotNull(
            ApplicationInfo.getCategoryTitle(context, info.category),
            runCatching { info.loadDescription(context.packageManager) }.getOrNull(),
        ).joinToString(" ").ifBlank { null }

    /**
     * Whether [user] is a clone profile. Only Android 15 on tells a launcher a profile's kind;
     * before, every profile beside ours counts as work.
     */
    private fun isClone(user: UserHandle) =
        Build.VERSION.SDK_INT >= 35 &&
            runCatching { launcherApps.getLauncherUserInfo(user)?.userType }.getOrNull() == UserManager.USER_TYPE_PROFILE_CLONE

    /**
     * Marks an icon from another profile with [mark] (a briefcase, or the clone mark) in its corner, and its
     * silhouette too, where a gap cut around the mark keeps it apart from the logo in one color. Drawn here rather
     * than taken from the system (PackageManager.getUserBadgedIcon), which leaves some work profiles unbadged.
     */
    private fun addBadge(
        icon: Bitmap,
        silhouette: Bitmap,
        mark: Path,
    ): Bitmap {
        val mask = if (silhouette.isMutable) silhouette else silhouette.copy(Bitmap.Config.ALPHA_8, true)
        val r = iconPx * 0.2f
        val cx = iconPx - r
        val cy = iconPx - r
        val glyph = Path(mark)
        val scale = r * 1.2f / 24f
        glyph.transform(Matrix().apply { setScale(scale, scale); postTranslate(cx - 12 * scale, cy - 12 * scale) })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        Canvas(icon).run {
            drawCircle(cx, cy, r, paint.apply { color = BADGE_BACKGROUND })
            drawPath(glyph, paint.apply { color = Color.WHITE })
        }
        Canvas(mask).run {
            drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) })
            drawPath(glyph, paint)
        }
        return mask
    }

    companion object {
        private const val TAG = "apps"

        private const val ICON_PACK = "icon_pack"

        /** As many as stock launchers show above an icon; more would push the menu off a small screen. */
        private const val MAX_SHORTCUTS = 5

        /** Material's "work" glyph, 24 units square. */
        private val briefcase by lazy {
            PathParser()
                .parsePathString(
                    "M20,6h-4V4c0,-1.11 -0.89,-2 -2,-2h-4c-1.11,0 -2,0.89 -2,2v2H4c-1.11,0 -1.99,0.89 -1.99,2L2,19c0,1.11 0.89,2 2,2h16" +
                        "c1.11,0 2,-0.89 2,-2V8c0,-1.11 -0.89,-2 -2,-2zM14,6h-4V4h4v2z",
                ).toPath()
                .asAndroidPath()
        }

        /** Launcher3's clone mark (ic_clone_app_badge), 24 units square: a disc, and a ring overlapping it. */
        private val cloneMark by lazy {
            val disc =
                PathParser()
                    .parsePathString("M22,9.5C22,13.642 18.642,17 14.5,17C10.358,17 7,13.642 7,9.5C7,5.358 10.358,2 14.5,2C18.642,2 22,5.358 22,9.5Z")
                    .toPath()
                    .asAndroidPath()
            val ring =
                PathParser()
                    .parsePathString(
                        "M9.5,20.333C12.722,20.333 15.333,17.722 15.333,14.5C15.333,11.278 12.722,8.667 9.5,8.667C6.278,8.667 3.667,11.278 3.667,14.5" +
                            "C3.667,17.722 6.278,20.333 9.5,20.333ZM9.5,22C13.642,22 17,18.642 17,14.5C17,10.358 13.642,7 9.5,7C5.358,7 2,10.358 2,14.5" +
                            "C2,18.642 5.358,22 9.5,22Z",
                    ).toPath()
                    .asAndroidPath()
                    .apply { fillType = Path.FillType.EVEN_ODD }
            // Two paths in Launcher3, one here: the ring's even-odd fill must not cut into the disc.
            disc.apply { op(ring, Path.Op.UNION) }
        }

        private const val BADGE_BACKGROUND = 0xFF3C4043.toInt()
    }
}

/**
 * How [Customizations] knows an app: its whole component, as before other profiles were listed, plus `@serial`
 * outside the launcher's own profile, so the work copy of an app is hidden or renamed apart from the owner's.
 */
private val AndroidApp.customKey get() = component.flattenToString() + (profile?.let { "@$it" } ?: "")

/**
 * What the user changed about the app list: hidden apps and new names, both by [AndroidApp.customKey].
 * Saved as `{"v": 1, "data": {"hidden": [...], "labels": {...}}}` in the "apps" preferences.
 */
private class Customizations(
    context: Context,
    private val changed: () -> Unit,
) {
    class Data(
        val hidden: MutableSet<String> = LinkedHashSet(),
        val labels: MutableMap<String, String> = LinkedHashMap(),
    )

    private val prefs = context.getSharedPreferences("apps", Context.MODE_PRIVATE)

    fun read(): Data {
        val obj = Versioned.read(prefs.getString(KEY, null), VERSION) as? JSONObject ?: return Data()
        val hidden = obj.optJSONArray("hidden")?.let { a -> (0 until a.length()).mapNotNullTo(LinkedHashSet()) { a.optString(it).takeIf(String::isNotEmpty) } }
        val labels = obj.optJSONObject("labels")?.let { o -> o.keys().asSequence().mapNotNull { k -> o.optString(k).takeIf(String::isNotBlank)?.let { k to it } }.toMap(LinkedHashMap()) }
        return Data(hidden ?: LinkedHashSet(), labels ?: LinkedHashMap())
    }

    fun edit(change: (Data) -> Unit) {
        val data = read().also(change)
        val json = JSONObject().put("hidden", JSONArray(data.hidden.toList())).put("labels", JSONObject(data.labels.toMap()))
        prefs.edit().putString(KEY, Versioned.write(VERSION, json)).apply()
        changed()
    }

    private companion object {
        const val KEY = "customizations"
        const val VERSION = 1
    }
}
