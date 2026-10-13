package dev.omalauncher.linux

import android.util.Log
import dev.omalauncher.httpGet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

/** Searches the AUR over its RPC API: from Android directly, no proot needed. */
object Aur {
    private const val TAG = "aur"
    private const val RPC = "https://aur.archlinux.org/rpc/v5/"

    /** Package name and description matches; the RPC rejects queries under two characters. */
    suspend fun search(query: String): List<Package> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        return withContext(Dispatchers.IO) {
            runCatching { parse(get("search/" + URLEncoder.encode(q, "UTF-8").replace("+", "%20") + "?by=name-desc")) }.getOrElse {
                Log.w(TAG, "search failed", it)
                emptyList()
            }
        }
    }

    /** One package's full entry; null if the AUR has no such package. Throws when the AUR can't be reached. */
    suspend fun info(name: String): PackageDetails? =
        withContext(Dispatchers.IO) { parseInfo(get("info?arg%5B%5D=" + URLEncoder.encode(name, "UTF-8"))) }

    private fun get(path: String): String = String(httpGet(RPC + path, readTimeout = 15_000))

    private fun parse(body: String): List<Package> {
        val json = JSONObject(body)
        if (json.optString("type") == "error") {
            Log.w(TAG, "rpc error: ${json.optString("error")}")
            return emptyList()
        }
        val results = json.getJSONArray("results")
        return (0 until results.length()).map { i ->
            val o = results.getJSONObject(i)
            Package(
                name = o.getString("Name"),
                version = o.optString("Version"),
                // Description is null for some packages.
                description = if (o.isNull("Description")) "" else o.getString("Description"),
                repo = AUR,
                installed = false,
            )
        }
    }

    /** The RPC's answer to `info` for one package, or null if it found none. */
    internal fun parseInfo(body: String): PackageDetails? {
        val json = JSONObject(body)
        if (json.optString("type") == "error") error("the AUR said: ${json.optString("error")}")
        val o = json.getJSONArray("results").optJSONObject(0) ?: return null
        // org.json turns null into "null" for optString.
        fun text(key: String) = if (o.isNull(key)) "" else o.getString(key)
        fun list(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        return PackageDetails(
            name = o.getString("Name"),
            version = text("Version"),
            description = text("Description"),
            repo = AUR,
            url = text("URL"),
            licenses = list("License"),
            depends = list("Depends").map(::dependencyName),
            votes = o.optInt("NumVotes"),
            popularity = o.optDouble("Popularity", 0.0),
            lastModified = o.optLong("LastModified").takeIf { it > 0 },
        )
    }
}

/** [Package.repo] for AUR results. */
const val AUR = "aur"
