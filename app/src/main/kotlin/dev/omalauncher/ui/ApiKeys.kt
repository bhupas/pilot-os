package dev.omalauncher.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** An AI provider Pilot OS's own agent (OpenCode) can use with a key: its id there, its name, where its keys are made. */
internal class Provider(
    val id: String,
    val name: String,
    val doc: String,
)

/** The providers in OpenCode's own catalog (models.dev, cached as it starts), by name. */
internal fun providerCatalog(json: String): List<Provider> =
    runCatching {
        val all = JSONObject(json)
        all.keys().asSequence().mapNotNull { all.optJSONObject(it) }.map { Provider(it.optString("id"), it.optString("name").ifBlank { it.optString("id") }, it.optString("doc")) }
            .filter { it.id.isNotBlank() }
            .sortedBy { it.name.lowercase() }
            .toList()
    }.getOrDefault(emptyList())

/** OpenCode's key file [auth] with [provider]'s key set to [key], or taken out when it's null; the others as they were. */
internal fun withKey(
    auth: String?,
    provider: String,
    key: String?,
): String {
    val all = runCatching { JSONObject(auth ?: "{}") }.getOrDefault(JSONObject())
    if (key == null) all.remove(provider) else all.put(provider, JSONObject().put("type", "api").put("key", key))
    return all.toString(2)
}

/** The providers that have a key in [auth], by id. */
internal fun keyed(auth: String?): Set<String> = runCatching { JSONObject(auth ?: "{}").keys().asSequence().toSet() }.getOrDefault(emptySet())

/**
 * The chat's API keys page for Pilot OS's own agent: the keys saved, each to take out, then every provider OpenCode
 * knows, found by name, a tap from pasting its key. The key goes into OpenCode's own key file, and the agent starts
 * again with it; no terminal on the way.
 */
@Composable
internal fun ApiKeysPage(
    runtime: Runtime,
    session: AgentSession,
) {
    val home = runtime.proot.home
    val authFile = File(home, ".local/share/opencode/auth.json")
    // Bumped by every change, so what's saved is read again.
    var changes by remember { mutableIntStateOf(0) }
    val saved by produceState(emptySet<String>(), changes) { value = withContext(Dispatchers.IO) { keyed(runCatching { authFile.readText() }.getOrNull()) } }
    val providers by produceState<List<Provider>?>(null) { value = withContext(Dispatchers.IO) { providerCatalog(runCatching { File(home, ".cache/opencode/models.json").readText() }.getOrDefault("")) } }
    var query by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf<Provider?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }

    fun save(
        provider: String,
        key: String?,
    ) {
        runCatching {
            authFile.parentFile?.mkdirs()
            authFile.writeText(withKey(runCatching { authFile.readText() }.getOrNull(), provider, key))
        }
        changes++
        // It reads its keys as it starts: started again, with the new one and its models.
        session.close()
        session.warm()
    }

    val names = providers.orEmpty().associate { it.id to it.name }
    if (saved.isNotEmpty()) {
        Group("saved", *saved.sorted().map { id -> @Composable { NavRow(Icons.Check, names[id] ?: id, "tap to take the key out") { removing = id } } }.toTypedArray())
    }
    SearchField(query, { query = it }, onGo = {}, "Search providers", Modifier.padding(top = 12.dp, bottom = 8.dp))
    val words = query.trim().lowercase()
    val list = providers
    when {
        list == null -> Group("providers", { StateRow(Icons.Refresh, "looking…", "") })
        list.isEmpty() -> Group("providers", { StateRow(Icons.Agent, "none yet", "open the chat once with Pilot AI: it loads the list as it starts") })
        else -> {
            // All of them would be a long page: the ones found, or until something's typed, the first few dozen.
            val found = list.filter { words.isEmpty() || words in it.name.lowercase() || words in it.id }.take(if (words.isEmpty()) 40 else 100)
            Group(
                "providers",
                *found.map { p -> @Composable { NavRow(Icons.Agent, p.name, if (p.id in saved) "key saved · tap to change it" else "add your key") { adding = p } } }.toTypedArray(),
            )
        }
    }
    adding?.let { p ->
        TextDialog("${p.name} API key", "", "save", hint = "Paste it here" + (p.doc.takeIf { it.isNotBlank() }?.let { "; ${android.net.Uri.parse(it).host ?: it} makes them" } ?: ""), onDismiss = { adding = null }) { key ->
            adding = null
            if (key.isNotBlank()) save(p.id, key.trim())
        }
    }
    removing?.let { id ->
        ConfirmDialog("Take out the ${names[id] ?: id} key?", "Its models go from the list until a key is added again.", "take out", onDismiss = { removing = null }) {
            removing = null
            save(id, null)
        }
    }
}
