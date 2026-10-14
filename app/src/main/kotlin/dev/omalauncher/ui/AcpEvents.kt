package dev.omalauncher.ui

import org.json.JSONArray
import org.json.JSONObject

/*
 * The Agent Client Protocol (ACP), as the chat speaks it with Pilot OS's own agent (OpenCode, `opencode acp`): JSON-RPC
 * over its stdin and stdout. What it says while it works is turned into the chat's steps, as Codex's events are.
 */

/** The models an ACP session offers, from its `configOptions`' "model" choice, by the agent's own names. */
internal fun acpModels(options: JSONArray?): List<ChatModel> {
    val model = (0 until (options?.length() ?: 0)).mapNotNull { options?.optJSONObject(it) }.firstOrNull { it.optString("id") == "model" } ?: return emptyList()
    val values = model.optJSONArray("options") ?: return emptyList()
    return (0 until values.length()).mapNotNull { values.optJSONObject(it) }.map { ChatModel(it.optString("value"), it.optString("name").ifBlank { it.optString("value") }, "", emptyList()) }.filter { it.id.isNotBlank() }
}

/**
 * A `tool_call` or `tool_call_update` as the chat's step: a command as "running …" or "ran …" (so `android` ones show
 * as using the phone), anything else by its title. [commands] keeps each call's command and title between updates,
 * as later ones may leave them out. Null for a command not yet known, so it isn't shown first as a bare "bash".
 */
internal fun acpStep(
    update: JSONObject,
    commands: MutableMap<String, Pair<String, String>>,
): CodexEvent.Step? {
    val id = update.optString("toolCallId").ifBlank { return null }
    val known = commands[id]
    val command = update.optJSONObject("rawInput")?.optString("command")?.takeIf { it.isNotBlank() } ?: known?.first.orEmpty()
    val title = update.optString("title").ifBlank { known?.second.orEmpty() }
    val kind = update.optString("kind")
    commands[id] = command to title
    val status = update.optString("status")
    val running = status != "completed" && status != "failed"
    // A file by its name, with what's done to it, rather than its whole path.
    val verbs = ACP_VERBS[kind]
    val label =
        when {
            command.isNotBlank() -> (if (running) "running " else "ran ") + command
            // Nor a file before its path is known: "read" alone, not "reading read".
            kind == "execute" || title.isBlank() || title == kind -> return null
            verbs != null -> (if (running) verbs.first else verbs.second) + " " + title.trimEnd('/').substringAfterLast('/')
            // A replay leaves the kind out: a path is shown by its file's name.
            '/' in title && ' ' !in title -> title.trimEnd('/').substringAfterLast('/')
            else -> title
        }
    val output = update.optJSONObject("rawOutput")?.optString("output")?.takeIf { it.isNotBlank() }
    return CodexEvent.Step(id, label, running, failed = status == "failed", output = output)
}

/** What ACP's tool kinds do to their file, while running and once done. */
private val ACP_VERBS = mapOf("read" to ("reading" to "read"), "edit" to ("editing" to "edited"), "delete" to ("deleting" to "deleted"), "move" to ("moving" to "moved"))

/**
 * The allowing option of a `session/request_permission`: everything a task needs goes ahead, as with the other agents,
 * once each time, so nothing lasting is saved in the agent's settings.
 */
internal fun acpAllow(params: JSONObject?): String? {
    val options = params?.optJSONArray("options") ?: return null
    val all = (0 until options.length()).mapNotNull { options.optJSONObject(it) }
    return (all.firstOrNull { it.optString("kind") == "allow_once" } ?: all.firstOrNull { it.optString("kind").startsWith("allow") })?.optString("optionId")
}
