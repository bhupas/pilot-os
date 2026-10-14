package dev.omalauncher.ui

import dev.omalauncher.Runtime
import dev.omalauncher.linux.shellQuote
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/*
 * Connectors (MCP servers) for every agent, not only the one they were added in: Pilot OS keeps the user's own list
 * (~/.config/pilot-os/connectors.json, name to address) and writes it into each agent's own settings, Claude Code's
 * through its `mcp add`, Codex's config.toml and OpenCode's opencode.json directly. Each agent signs in to them itself,
 * so a sign-in is per agent; claude.ai's connectors (Gmail and the others on the account) stay Claude's.
 */

/** The agents whose connectors Pilot OS keeps in step. */
internal val CONNECTOR_AGENTS = setOf("claude", "codex", "opencode")

/** The user's connectors, name to address, from Pilot OS's list. */
internal fun sharedConnectors(json: String?): Map<String, String> =
    runCatching { JSONObject(json ?: "{}").let { o -> o.keys().asSequence().associateWith { o.optString(it) }.filterValues { it.startsWith("http") } } }.getOrDefault(emptyMap())

/** Pilot OS's list [json] with [name] at [url], or taken out when [url] is null. */
internal fun withShared(
    json: String?,
    name: String,
    url: String?,
): String {
    val all = runCatching { JSONObject(json ?: "{}") }.getOrDefault(JSONObject())
    if (url == null) all.remove(name) else all.put(name, url)
    return all.toString(2)
}

/** OpenCode's opencode.json [config] with connector [name] at [url] (a remote server), or taken out; the rest as it was. */
internal fun opencodeWith(
    config: String?,
    name: String,
    url: String?,
): String {
    val all = runCatching { JSONObject(config?.takeIf { it.isNotBlank() } ?: "{}") }.getOrDefault(JSONObject())
    if (!all.has("\$schema")) all.put("\$schema", "https://opencode.ai/config.json")
    val mcp = all.optJSONObject("mcp") ?: JSONObject().also { all.put("mcp", it) }
    if (url == null) mcp.remove(name) else mcp.put(name, JSONObject().put("type", "remote").put("url", url).put("enabled", true))
    return all.toString(2)
}

/**
 * Codex's config.toml [config] with connector [name] at [url], or taken out: its `[mcp_servers.<name>]` table (and any
 * of its own sub-tables) goes, and a new one is added at the end. The rest of the file stays as it was, comments too.
 */
internal fun codexWith(
    config: String?,
    name: String,
    url: String?,
): String {
    val header = Regex("""^\s*\[\s*mcp_servers\.("?)${Regex.escape(name)}\1\s*(\.[^\]]*)?]\s*$""")
    val kept = ArrayList<String>()
    var inside = false
    for (line in config.orEmpty().lines()) {
        if (line.trimStart().startsWith("[")) inside = header.matches(line)
        if (!inside) kept += line
    }
    val text = kept.joinToString("\n").trimEnd()
    if (url == null) return if (text.isEmpty()) "" else text + "\n"
    // A TOML basic string: quotes and backslashes escaped.
    val quoted = "\"" + url.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    return (if (text.isEmpty()) "" else text + "\n\n") + "[mcp_servers.$name]\nurl = $quoted\n"
}

/** Codex's connectors from `codex mcp list --json`: one not signed in yet needs it, a turned-off one is disabled. */
internal fun codexConnectors(out: String): List<Connector> =
    runCatching {
        val a = JSONArray(out.substring(out.indexOf('['), out.lastIndexOf(']') + 1))
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            val status =
                when {
                    !it.optBoolean("enabled", true) -> "disabled"
                    it.optString("auth_status") == "not_logged_in" -> "needs-auth"
                    else -> "connected"
                }
            Connector(it.optString("name"), status)
        }
    }.getOrDefault(emptyList())

/**
 * OpenCode's connectors [names] from `opencode mcp list`, which prints a line per server with its status in words
 * ("✓ notion connected", "⚠ linear needs authentication"); one it doesn't mention is pending.
 */
internal fun opencodeConnectors(
    out: String,
    names: Collection<String>,
): List<Connector> {
    val lines = out.replace(Regex("\u001B\\[[0-9;]*m"), "").lines()
    return names.map { name ->
        val line = lines.firstOrNull { Regex("(^|[^\\w-])${Regex.escape(name)}([^\\w-]|$)").containsMatchIn(it) }?.lowercase().orEmpty()
        val status =
            when {
                line.isEmpty() -> "pending"
                "auth" in line || "registration" in line -> "needs-auth"
                "disabled" in line -> "disabled"
                "fail" in line || "error" in line || "✗" in line -> "failed"
                else -> "connected"
            }
        Connector(name, status)
    }
}

/** Pilot OS's list of connectors, in the guest. */
private fun sharedFile(runtime: Runtime) = File(runtime.proot.home, ".config/pilot-os/connectors.json")

private fun opencodeFile(runtime: Runtime) = File(runtime.proot.home, ".config/opencode/opencode.json")

private fun codexFile(runtime: Runtime) = File(runtime.proot.home, ".codex/config.toml")

/** The user's connectors. Blocking. */
internal fun sharedConnectors(runtime: Runtime) = sharedConnectors(runCatching { sharedFile(runtime).readText() }.getOrNull())

/** Rewrites [file] with [change] applied to what it has (nothing if it's missing). */
private fun rewrite(
    file: File,
    change: (String?) -> String,
) = runCatching {
    file.parentFile?.mkdirs()
    file.writeText(change(runCatching { file.readText() }.getOrNull()))
}

/**
 * Adds connector [name] at [url] to the user's list and to agents [bins], or takes it out of both when [url] is null.
 * Blocking: Claude Code's own command takes a few seconds.
 */
internal fun setConnector(
    runtime: Runtime,
    bins: Collection<String>,
    name: String,
    url: String?,
) {
    rewrite(sharedFile(runtime)) { withShared(it, name, url) }
    for (bin in bins) setIn(runtime, bin, name, url)
}

/** Makes agent [bin]'s settings have every one of the user's connectors, as one installed since may not. Blocking. */
internal fun syncConnectors(
    runtime: Runtime,
    bin: String,
) {
    val shared = sharedConnectors(runtime)
    if (shared.isEmpty()) return
    when (bin) {
        // Already there, Claude Code says so and leaves it: one command for all of them.
        "claude" -> guestOutput(runtime, shared.entries.joinToString("; ") { (name, url) -> "claude mcp add --scope user --transport http ${shellQuote(name)} ${shellQuote(url)}" })
        else -> shared.forEach { (name, url) -> setIn(runtime, bin, name, url) }
    }
}

private fun setIn(
    runtime: Runtime,
    bin: String,
    name: String,
    url: String?,
) {
    when (bin) {
        "claude" ->
            guestOutput(
                runtime,
                if (url == null) "claude mcp remove --scope user ${shellQuote(name)}" else "claude mcp add --scope user --transport http ${shellQuote(name)} ${shellQuote(url)}",
            )
        // Codex's own `mcp add` starts its sign-in and waits on it: the file instead, signed in to from the page.
        "codex" -> rewrite(codexFile(runtime)) { codexWith(it, name, url) }
        "opencode" -> rewrite(opencodeFile(runtime)) { opencodeWith(it, name, url) }
    }
}

/** Agent [bin]'s connectors and how each is doing, for Codex and OpenCode (Claude Code says so itself). Blocking. */
internal fun listConnectors(
    runtime: Runtime,
    bin: String,
): List<Connector> =
    when (bin) {
        "codex" -> codexConnectors(guestOutput(runtime, "codex mcp list --json"))
        "opencode" -> {
            val names = runCatching { JSONObject(opencodeFile(runtime).readText()).optJSONObject("mcp")?.keys()?.asSequence()?.toList() }.getOrNull().orEmpty()
            if (names.isEmpty()) emptyList() else opencodeConnectors(guestOutput(runtime, "opencode mcp list < /dev/null"), names)
        }
        else -> emptyList()
    }

/** The command that signs agent [bin] in to connector [name], in a terminal; Claude Code's is its connector menu. */
internal fun connectorSignIn(
    bin: String,
    name: String,
): String =
    when (bin) {
        "codex" -> "codex mcp login ${shellQuote(name)}"
        "opencode" -> "opencode mcp auth ${shellQuote(name)}"
        else -> "$bin " + shellQuote("/mcp")
    }
