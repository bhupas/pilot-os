package dev.omalauncher.ui

import org.json.JSONObject

/** What a line of `codex exec --json` means for the chat (see [codexEvent]). */
internal sealed interface CodexEvent {
    /** The conversation's id, for the next message to resume it. */
    data class Started(
        val threadId: String,
    ) : CodexEvent

    /** Something the agent said to the user. */
    data class Reply(
        val text: String,
    ) : CodexEvent

    /** A step it took or is taking (a command, edited files, a search), as a quiet line; [running] while it goes on. */
    data class Step(
        val id: String,
        val label: String,
        val running: Boolean,
        val failed: Boolean = false,
        /** What it printed, where the agent says (ACP), for a phone step's result. */
        val output: String? = null,
    ) : CodexEvent

    /** The turn is over; [tokens], how much of the context the conversation now fills, if said. */
    data class Done(
        val tokens: Int?,
    ) : CodexEvent

    /** The turn failed with [message]. */
    data class Failed(
        val message: String,
    ) : CodexEvent
}

/**
 * Reads one JSON line of Codex's `exec --json` output: thread.started, item.started/completed (agent_message,
 * command_execution, file_change, web_search, mcp_tool_call), turn.completed and turn.failed. Reasoning, plans,
 * retries and anything new are null: nothing to show.
 */
internal fun codexEvent(o: JSONObject): CodexEvent? =
    when (o.optString("type")) {
        "thread.started" -> o.optString("thread_id").takeIf { it.isNotEmpty() }?.let { CodexEvent.Started(it) }
        "turn.completed" -> CodexEvent.Done(o.optJSONObject("usage")?.let { it.optInt("input_tokens") + it.optInt("cached_input_tokens") }?.takeIf { it > 0 })
        "turn.failed" -> CodexEvent.Failed(o.optJSONObject("error")?.optString("message").orEmpty().ifBlank { "Codex stopped with an error" })
        "item.started", "item.updated", "item.completed" -> {
            val item = o.optJSONObject("item")
            val done = o.optString("type") == "item.completed"
            val id = item?.optString("id").orEmpty()
            when (item?.optString("type")) {
                "agent_message" -> item.optString("text").takeIf { done && it.isNotBlank() }?.let { CodexEvent.Reply(it) }
                "command_execution" -> {
                    val command = item.optString("command").removePrefix("bash -lc ").trim('\'', '"')
                    val failed = done && item.opt("exit_code").let { it is Number && it.toInt() != 0 }
                    CodexEvent.Step(id, (if (done) "ran " else "running ") + command.lineSequence().first().take(80), running = !done, failed = failed)
                }
                "file_change" -> {
                    val changes = item.optJSONArray("changes")
                    val files = (0 until (changes?.length() ?: 0)).mapNotNull { changes?.optJSONObject(it)?.optString("path")?.substringAfterLast('/') }
                    CodexEvent.Step(id, (if (done) "edited " else "editing ") + (files.joinToString(", ").ifEmpty { "files" }), running = !done)
                }
                "web_search" -> CodexEvent.Step(id, (if (done) "searched the web" else "searching the web") + item.optString("query").takeIf { it.isNotBlank() }?.let { " for $it" }.orEmpty(), running = !done)
                "mcp_tool_call" -> CodexEvent.Step(id, (if (done) "used " else "using ") + item.optString("tool").ifBlank { "a tool" }, running = !done)
                else -> null
            }
        }
        else -> null
    }
