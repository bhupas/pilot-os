package dev.omalauncher.widgets

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.omalauncher.httpGet
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.market.Catalog
import dev.omalauncher.widgets.market.CatalogEntry
import dev.omalauncher.widgets.market.Review
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * The widget marketplace: a reviewed catalog published from a GitHub repo to
 * GitHub Pages. Installs are checked against the catalog's SHA-256, land on
 * the current page, and remember which version and commands were approved,
 * so an update that changes them asks again.
 */
class Market(
    private val engine: WidgetEngine,
) {
    companion object {
        /** The marketplace repo: widgets are submitted there as pull requests. */
        const val REPO = "bhupas/pilot-os-widgets"

        /** Where its CI publishes index.json and the reviewed files. */
        const val BASE = "https://bhupas.github.io/pilot-os-widgets/"

        private const val VERSION = 1

        /** About a dozen of the store's previews, which are up to 1048 px wide (shown about that wide, so not downsampled). */
        private const val PREVIEW_BYTES = 32 shl 20
    }

    /** What the user installed and approved, per catalog id. */
    data class Installed(
        val id: String,
        val file: String,
        val version: String,
        val commands: List<String>,
        val requires: Map<String, List<String>>,
        /** The installed file's SHA-256, to tell it from one the user edited; null in records kept before it was. */
        val sha256: String? = null,
    )

    var entries by mutableStateOf<List<CatalogEntry>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val busy = mutableStateMapOf<String, String>()
    val installed = mutableStateMapOf<String, Installed>()
    /** Previews by path, one per entry and theme: the most recent up to [PREVIEW_BYTES], as each is a full-size bitmap. */
    private val previews =
        object : LruCache<String, ImageBitmap>(PREVIEW_BYTES) {
            override fun sizeOf(
                key: String,
                value: ImageBitmap,
            ) = value.asAndroidBitmap().byteCount
        }

    /** Previews that failed to load (offline, a timeout): not asked for again until the next [refresh]. */
    private val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val record get() = File(engine.dir, ".market.json")

    suspend fun refresh() {
        loading = true
        error = null
        try {
            entries = withContext(Dispatchers.IO) { Catalog.parse(String(httpGet(BASE + "index.json"))) }
            // Previews that failed to load (offline, a timeout) are tried again, rather than staying blank until a restart.
            failed.clear()
        } catch (e: Exception) {
            error = "couldn't load the store: ${e.message ?: e}"
        } finally {
            loading = false
        }
    }

    fun fileFor(e: CatalogEntry) = "market-${e.author}-${e.id.substringAfter('/')}.owl"

    /** Installed, and its file is still there (removing the tile moves the file away). */
    fun installedVersion(e: CatalogEntry): Installed? = installed[e.id]?.takeIf { File(engine.dir, it.file).exists() }

    fun hasUpdate(e: CatalogEntry) = installedVersion(e)?.let { Catalog.compareVersions(e.version, it.version) > 0 } == true

    /** Whether each installed file was edited, by its name, for the size and time it was checked at. */
    private val editedFiles = HashMap<String, Pair<Pair<Long, Long>, Boolean>>()

    /**
     * Changed since it was installed, by the user or their agent, so an update would throw their changes away. One
     * installed before installs were recorded with their hash may have been: it counts as edited.
     */
    fun edited(e: CatalogEntry): Boolean {
        val i = installedVersion(e) ?: return false
        val sha = i.sha256 ?: return true
        val file = File(engine.dir, i.file)
        val stamp = file.length() to file.lastModified()
        editedFiles[i.file]?.takeIf { it.first == stamp }?.let { return it.second }
        val edited = runCatching { Review.sha256(file.readBytes()) != sha }.getOrDefault(true)
        editedFiles[i.file] = stamp to edited
        return edited
    }

    /** An update runs different commands or needs other packages than what the user approved. */
    fun changedSinceApproval(e: CatalogEntry) = installedVersion(e)?.let { it.commands != e.commands || it.requires != e.requires } == true

    /** Downloads, verifies and installs [e] on [page]; its packages install right after. Returns an error, or null. */
    suspend fun install(
        e: CatalogEntry,
        page: Int,
    ): String? {
        busy[e.id] = "installing…"
        try {
            val bytes = withContext(Dispatchers.IO) { httpGet(BASE + e.path) }
            if (Review.sha256(bytes) != e.sha256) return "the download doesn't match the reviewed version; try again later"
            val name = installedVersion(e)?.file ?: fileFor(e)
            withContext(Dispatchers.IO) {
                // An update keeps its page; a new install goes where the user is.
                if (installedVersion(e) == null) engine.setPage(name, page)
                engine.installDependenciesWhenLoaded(name)
                File(engine.dir, name).writeBytes(bytes)
            }
            installed[e.id] = Installed(e.id, name, e.version, e.commands, e.requires, e.sha256)
            save()
            return null
        } catch (x: Exception) {
            return "install failed: ${x.message ?: x}"
        } finally {
            busy.remove(e.id)
        }
    }

    /** [e]'s preview drawn in [theme] when the store has one, else its default preview. */
    suspend fun preview(
        e: CatalogEntry,
        theme: String?,
    ): ImageBitmap? {
        val path = e.previewFor(theme) ?: return null
        previews.get(path)?.let { return it }
        if (path in failed) return null
        val img =
            withContext(Dispatchers.IO) {
                runCatching { httpGet(BASE + path).let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }.getOrNull()
            }
        if (img != null) previews.put(path, img) else failed += path
        return img
    }

    /** Reads the install records; call off the main thread before the store opens. */
    fun load() {
        // Version 0 (before versioning) is the same object, unwrapped.
        val data = Versioned.read(record.takeIf { it.exists() }?.readText(), VERSION) { _, d -> d } as? JSONObject ?: return
        installed.putAll(
            data.mapEntries { id, f ->
                Installed(
                    id = id,
                    file = f.getString("file"),
                    version = f.getString("version"),
                    commands = f.optJSONArray("commands")?.strings().orEmpty(),
                    requires = f.optJSONObject("requires")?.let { r -> r.keys().asSequence().associateWith { r.optJSONArray(it)?.strings().orEmpty() } }.orEmpty(),
                    sha256 = f.optString("sha256").ifEmpty { null },
                )
            },
        )
    }

    private fun JSONArray.strings() = (0 until length()).map { getString(it) }

    /** Forgets that the widget in [file] came from the store, once it's uninstalled. */
    fun forget(file: String) {
        if (installed.values.removeAll { it.file == file }) save()
    }

    private fun save() {
        val data = JSONObject()
        for (i in installed.values) {
            data.put(
                i.id,
                JSONObject()
                    .put("file", i.file)
                    .put("version", i.version)
                    .put("commands", JSONArray(i.commands))
                    .put("requires", JSONObject(i.requires.mapValues { JSONArray(it.value) } as Map<*, *>))
                    .apply { i.sha256?.let { put("sha256", it) } },
            )
        }
        runCatching { writeAtomically(record, Versioned.write(VERSION, data).toByteArray()) }
    }
}
