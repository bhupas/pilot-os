package dev.omalauncher.linux

import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import dev.omalauncher.LauncherData
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

data class Package(
    val name: String,
    val version: String,
    val description: String,
    /** Sync repo (core, extra, alarm, ...) or [AUR]; null for the installed list. */
    val repo: String?,
    val installed: Boolean,
)

/** What the store's details page shows about one package: from `pacman -Si`/`-Qi`, or the AUR's RPC. */
data class PackageDetails(
    val name: String,
    /** The version the repo or the AUR offers; the installed one for a package in neither. */
    val version: String,
    val description: String,
    /** The sync repo, [AUR], or null for an installed package found in neither. */
    val repo: String?,
    val url: String,
    val licenses: List<String>,
    /** Names only, without version constraints. */
    val depends: List<String>,
    /** As pacman prints them ("1.2 MiB"); null where unknown (AUR packages are built on the device). */
    val downloadSize: String? = null,
    val installedSize: String? = null,
    /** Null when it isn't installed. */
    val installedVersion: String? = null,
    /** Desktop entry ids the installed package ships, to open it by. */
    val apps: List<String> = emptyList(),
    val hasUpdate: Boolean = false,
    /** AUR only. */
    val votes: Int? = null,
    val popularity: Double? = null,
    /** AUR only: epoch seconds. */
    val lastModified: Long? = null,
)

/**
 * `pacman -Si` or `-Qi` output (in the C locale) as `key -> value`, for the first package in it:
 * `-Si` prints one entry per repo that has the package. Indented lines continue the value before.
 */
internal fun parsePacmanInfo(text: String): Map<String, String> {
    val fields = LinkedHashMap<String, String>()
    var last: String? = null
    for (line in text.lines()) {
        if (line.isBlank()) {
            if (fields.isNotEmpty()) break
            continue
        }
        val sep = line.indexOf(" : ")
        if (line[0].isWhitespace() && last != null) {
            fields[last] = fields[last] + "\n" + line.trim()
        } else if (sep > 0) {
            last = line.substring(0, sep).trim()
            fields[last] = line.substring(sep + 3).trim()
        }
    }
    return fields
}

/** Details from [parsePacmanInfo]'s fields; pacman writes "None" for empty ones. */
internal fun pacmanDetails(fields: Map<String, String>): PackageDetails {
    fun field(key: String) = fields[key]?.takeIf { it != "None" }
    fun list(key: String) = field(key)?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty()
    return PackageDetails(
        name = fields["Name"].orEmpty(),
        version = fields["Version"].orEmpty(),
        description = field("Description").orEmpty(),
        repo = fields["Repository"],
        url = field("URL").orEmpty(),
        licenses = list("Licenses"),
        depends = list("Depends On").map(::dependencyName),
        downloadSize = fields["Download Size"],
        installedSize = fields["Installed Size"],
    )
}

/** "glibc>=2.38" -> "glibc". */
internal fun dependencyName(dep: String) = dep.takeWhile { it !in "<>=" }

/** Installs and removes guest packages from the settings screen, one pacman at a time. */
class Pacman(
    private val context: Context,
    private val proot: Proot,
) {
    /** pacman holds a lock on its database; everything that runs it takes this first. */
    val lock = Mutex()

    /** Per-package install/remove progress. */
    val states = mutableStateMapOf<String, JobState>()

    /** Bumped after installs and removals so lists reload. */
    val revision = mutableIntStateOf(0)

    /**
     * Not offered for removal: what the launcher relies on (foot, fonts, Omarchy's apps), plus
     * `base` (`-Rns base` would take pacman and bash with it) and the keyring installs need.
     * Everything else is either safe to remove or required by something, which pacman refuses.
     */
    val core = CORE_PACKAGES + setOf("base", "archlinuxarm-keyring")

    private val localDb = File(proot.rootfs, "var/lib/pacman/local")

    /**
     * The sync repos and the AUR together, best name matches first. AUR packages
     * with the same name as a repo package are left out: pacman would win anyway.
     */
    suspend fun search(query: String): List<Package> =
        coroutineScope {
            val q = query.trim()
            val aur = async { Aur.search(q) }
            val repos = searchRepos(q)
            val names = repos.mapTo(HashSet()) { it.name }
            val local = localNames()
            val fromAur = aur.await().filter { it.name !in names }.map { it.copy(installed = it.name in local) }
            val lower = q.lowercase()
            (repos + fromAur)
                .sortedWith(
                    compareBy<Package>(
                        { it.name != lower },
                        { !it.name.startsWith(lower) },
                        { lower !in it.name },
                        { it.repo == AUR },
                        { it.name },
                    ),
                ).take(MAX_RESULTS)
        }

    /** `pacman -Ss` against the local sync databases. */
    private suspend fun searchRepos(q: String): List<Package> {
        if (q.isEmpty()) return emptyList()
        val out = output("pacman -Ss -- ${shellQuote(q)}")
        val results = mutableListOf<Package>()
        val lines = out.lines()
        var i = 0
        while (i < lines.size) {
            val header = lines[i]
            // "extra/btop 1.3.2-1 (group) [installed]" followed by an indented description.
            if (header.isEmpty() || header[0].isWhitespace() || '/' !in header.substringBefore(' ')) {
                i++
                continue
            }
            val parts = header.split(' ')
            val description = lines.getOrNull(i + 1)?.takeIf { it.startsWith(" ") }?.trim().orEmpty()
            results +=
                Package(
                    name = parts[0].substringAfter('/'),
                    version = parts.getOrElse(1) { "" },
                    description = description,
                    repo = parts[0].substringBefore('/'),
                    installed = "[installed" in header,
                )
            i += 2
        }
        return results
    }

    /**
     * Every installed package's name, from the local database's directory names:
     * `name-pkgver-pkgrel`, where neither version part may contain a dash.
     */
    private suspend fun localNames(): Set<String> =
        withContext(Dispatchers.IO) {
            localDb.list().orEmpty().mapTo(HashSet()) { it.substringBeforeLast('-').substringBeforeLast('-') }
        }

    /**
     * Explicitly installed packages (what `pacman -Qe` lists), read straight from the
     * local database: much faster than starting proot.
     */
    suspend fun installed(): List<Package> =
        withContext(Dispatchers.IO) {
            localDb
                .listFiles()
                .orEmpty()
                .mapNotNull { dir ->
                    val fields = runCatching { parseDesc(File(dir, "desc").readLines()) }.getOrNull() ?: return@mapNotNull null
                    // %REASON% 1 = installed as a dependency; explicit packages have no entry.
                    if (fields["REASON"] == "1") return@mapNotNull null
                    val name = fields["NAME"] ?: return@mapNotNull null
                    Package(name, fields["VERSION"].orEmpty(), fields["DESC"].orEmpty(), null, installed = true)
                }.sortedBy { it.name }
        }

    /** A local db `desc` file: `%KEY%` lines, each followed by its value (first line kept). */
    private fun parseDesc(lines: List<String>): Map<String, String> {
        val fields = HashMap<String, String>()
        for (i in lines.indices) {
            val key = lines[i]
            if (key.length > 2 && key.startsWith('%') && key.endsWith('%')) fields[key.trim('%')] = lines.getOrNull(i + 1).orEmpty()
        }
        return fields
    }

    /**
     * Everything the details page shows about [pkg]: the repo's entry (`-Si`), else the AUR's,
     * plus the installed one (`-Qi`) and its desktop entries. Throws when it can't find out.
     */
    suspend fun details(pkg: Package): PackageDetails {
        val name = shellQuote(pkg.name)
        // repo/name: a package in two repos has an entry in each.
        val sync = if (pkg.repo == AUR) "" else "pacman -Si -- ${shellQuote(pkg.repo?.let { "$it/${pkg.name}" } ?: pkg.name)}; "
        val result =
            shell.run(
                "export LC_ALL=C; ${sync}echo '#local'; pacman -Qi -- $name; echo '#apps'; " +
                    "pacman -Qlq -- $name | grep '^/usr/share/applications/.*[.]desktop$'",
                timeoutSeconds = 30,
            )
        if (result.timedOut) error("pacman took too long")
        val out = result.out
        val synced = parsePacmanInfo(out.substringBefore("#local"))
        val local = parsePacmanInfo(out.substringAfter("#local").substringBefore("#apps"))
        val apps = out.substringAfter("#apps", "").lines().filter { it.isNotBlank() }.map { it.substringAfterLast('/').removeSuffix(".desktop") }
        val found =
            when {
                synced.isNotEmpty() -> pacmanDetails(synced)
                // Installed but in no repo: from the AUR, or built by hand. Offline, pacman's entry will do.
                local.isNotEmpty() -> runCatching { Aur.info(pkg.name) }.getOrNull() ?: pacmanDetails(local)
                else -> Aur.info(pkg.name) ?: error("${pkg.name} is in neither the repos nor the AUR")
            }
        val installed = local["Version"]
        return found.copy(
            installedVersion = installed,
            installedSize = local["Installed Size"] ?: found.installedSize,
            apps = apps,
            // vercmp, not !=: a -git package built here is newer than the AUR's version.
            hasUpdate = installed != null && installed != found.version && vercmp(installed, found.version) < 0,
        )
    }

    /** pacman's version comparison: negative if [a] is older than [b]. */
    private suspend fun vercmp(
        a: String,
        b: String,
    ) = shell.run("vercmp ${shellQuote(a)} ${shellQuote(b)}").out.trim().toIntOrNull() ?: 0

    /** A full sync plus the package, like the bootstrap: never a partial upgrade. */
    suspend fun install(pkg: Package) =
        if (pkg.repo == AUR) {
            run(pkg.name, "building", "/usr/local/lib/aur/install.sh ${shellQuote(pkg.name)}")
        } else {
            run(pkg.name, "installing", pacmanInstall(listOf(pkg.name)))
        }

    /**
     * The AUR build scripts (assets/aur) in the guest's /usr/local/lib/aur, the fakeroot shim in its bin,
     * and the yay wrapper that builds as a user even when called as root (by App Finder, say).
     */
    fun managed(): List<Managed> {
        val dir = File(proot.rootfs, "usr/local/lib/aur")
        return listOf(
            "install.sh" to File(dir, "install.sh"),
            "fakeroot" to File(dir, "bin/fakeroot"),
            "yay" to File(proot.rootfs, "usr/local/bin/yay"),
        ).map { (asset, target) ->
            Managed(target, Policy.Owned, executable = true) { context.assets.open("aur/$asset").use { it.readBytes() } }
        }
    }

    /** The package that owns [path] in the guest, if one does. */
    suspend fun owner(path: String): String? = output("pacman -Qqo ${shellQuote(path)} 2>/dev/null").lines().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /** Removes the package and the dependencies nothing else needs. */
    suspend fun remove(name: String) = run(name, "removing", "pacman -Rns --noconfirm ${shellQuote(name)}")

    /** Kept between searches: starting proot costs more than the search. */
    private val shell = GuestShell(proot)

    private suspend fun output(script: String): String =
        runCatching { shell.run(script, timeoutSeconds = 30).out }.getOrElse {
            Log.w(TAG, "pacman query failed", it)
            ""
        }

    private suspend fun run(
        name: String,
        action: String,
        script: String,
    ): Boolean {
        states[name] = JobState.Working("waiting", emptyList())
        return lock.withLock {
            withContext(Dispatchers.IO) {
                states[name] = JobState.Working(action, emptyList())
                val (ok, tail) = proot.runJob(script) { states[name] = JobState.Working(action, it) }
                Log.i(TAG, "$action $name: ${if (ok) "ok" else "failed"}")
                if (ok) states.remove(name) else states[name] = JobState.Failed(tail.toList())
                revision.intValue++
                ok
            }
        }
    }

    companion object {
        private const val TAG = "pacman"

        /** Short AUR queries match thousands of packages. */
        private const val MAX_RESULTS = 100

        /**
         * Deletes the local database entries a killed pacman left without a `desc` (#273), and returns their names.
         * pacman writes `desc` only after unpacking a package (an upgrade drops the old version's entry before), so
         * an app killed meanwhile (an update, Android, a force stop) left the folder with just `mtree`, and every later
         * transaction failed with "invalid or corrupted package". The package then counts as not installed; installing
         * it again needs `--overwrite '*'` for the files already there. Only while no pacman runs.
         */
        fun dropUnfinished(localDb: File): List<String> =
            localDb
                .listFiles()
                .orEmpty()
                .filter { it.isDirectory && !File(it, "desc").exists() && runCatching { LauncherData.deleteTree(it) }.isSuccess }
                .map { it.name }
                .sorted()
    }
}
