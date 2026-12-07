package dev.omalauncher.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.Runtime
import dev.omalauncher.ScheduledAsk
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.AGENT_HOME
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AndroidBridge
import dev.omalauncher.linux.inAgentHome
import dev.omalauncher.linux.shellQuote
import org.json.JSONArray
import org.json.JSONObject
import java.io.Writer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

private const val TAG = "agent-session"
private const val NOTIFY_DONE = "chat_notify_done"
private const val RETURN_WHEN_DONE = "chat_return_when_done"
private const val MODEL = "chat_model"
private const val EFFORT = "chat_effort"

/** How each agent's CLI takes a model, for those the chat can set one for; the others run their own default. */
private val MODEL_FLAGS = mapOf("claude" to "--model", "codex" to "-m", "copilot" to "--model", "cursor-agent" to "--model")

/** The model where the chat's settings pick none ("Default"): Haiku for Claude Code, the fastest, so phone tasks answer quickly. */
private val DEFAULT_MODELS = mapOf("claude" to "haiku")

/**
 * Where an agent other than Claude Code (which loads it as a skill) learns what it can do in Pilot OS: use the phone,
 * make widgets and apps, schedule work, remember things.
 */
private const val GUIDE_PROMPT =
    "You are the user's assistant in Pilot OS, an agentic OS on their Android phone. Before acting on a request, read " +
        "~/.claude/skills/pilot-os/SKILL.md: it says how to reply and which guide or command to use (the phone through the " +
        "`android` command, widgets and mini apps, web apps, `android schedule` for work later or every day, and memory)."

/** How many past conversations are kept, the newest; older ones are deleted when the list is next read. */
private const val KEPT_CHATS = 50

/** What signs agent [bin] in, in a terminal. */
internal fun signInCommand(bin: String) =
    when (bin) {
        "claude" -> "claude auth login"
        "opencode" -> "opencode auth login"
        "grok" -> "grok login --device-auth"
        // Copilot, Crush, Pi and Antigravity sign in from their own screen.
        "copilot", "crush", "pi", "agy" -> bin
        else -> "$bin login"
    }

/** What a reply is read aloud as, so its button knows it's the one being read. */
internal fun replyVoiceId(entry: ChatEntry.Assistant) = "reply-${entry.id}"

/** A model an agent offers, as the agent lists it: its id for the CLI, its name, what it's for, and the thinking levels it takes. */
data class ChatModel(
    val id: String,
    val name: String,
    val about: String,
    val efforts: List<String>,
    /** Costs nothing to use, as the agent's own price list says (OpenCode's free models). */
    val free: Boolean = false,
)

/** What an agent says when a model's use ran out for now: a rate limit, a quota, no credits left. */
private val RAN_OUT = Regex("rate.?limit|too many requests|\\b429\\b|quota|insufficient|credits?|usage limit|limit (reached|exceeded)|exceeded", RegexOption.IGNORE_CASE)

/**
 * The model to go on with after [why] said [current] ran out (a rate limit, a quota, no credits): the first free one in
 * [models] that hasn't run out in this chat ([ranOut]); null if it wasn't that, or none is left.
 */
internal fun nextFreeModel(
    why: String,
    current: String,
    models: List<ChatModel>,
    ranOut: Set<String>,
): ChatModel? = if (!RAN_OUT.containsMatchIn(why)) null else models.firstOrNull { it.free && it.id != current && it.id !in ranOut }

/** Which of OpenCode's models ([ids], "provider/model") are free, by its cached price list (models.dev): no cost in or out. */
internal fun freeModels(
    catalog: String,
    ids: List<String>,
): Set<String> =
    runCatching {
        val all = JSONObject(catalog)
        ids.filter { id ->
            val cost = all.optJSONObject(id.substringBefore('/'))?.optJSONObject("models")?.optJSONObject(id.substringAfter('/'))?.optJSONObject("cost") ?: return@filter false
            cost.optDouble("input", -1.0) == 0.0 && cost.optDouble("output", -1.0) == 0.0
        }.toSet()
    }.getOrDefault(emptySet())

/** Claude Code's models, from its handshake's answer (`models`), "default" among them. */
internal fun claudeModels(a: JSONArray): List<ChatModel> =
    (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { m ->
        ChatModel(m.optString("value"), m.optString("displayName"), m.optString("description"), m.optJSONArray("supportedEffortLevels")?.let { e -> (0 until e.length()).map(e::optString) }.orEmpty())
    }.filter { it.id.isNotBlank() }

/** Codex's models, from `codex debug models`: those its own picker shows, in its order; empty if it can't say. */
internal fun codexModels(json: String): List<ChatModel> =
    runCatching {
        val a = JSONObject(json.substring(json.indexOf('{'))).getJSONArray("models")
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("visibility") == "list" }.sortedBy { it.optInt("priority", Int.MAX_VALUE) }.map { m ->
            ChatModel(m.optString("slug"), m.optString("display_name"), m.optString("description"), m.optJSONArray("supported_reasoning_levels")?.let { e -> (0 until e.length()).mapNotNull { e.optJSONObject(it)?.optString("effort") } }.orEmpty())
        }
    }.getOrDefault(emptyList())

/** What an agent says when its sign-in is gone or was never there. */
private val SIGN_IN =
    Regex("failed to authenticate|oauth token|invalid api key|please run /login|please log in|not logged in|401 unauthorized|missing bearer", RegexOption.IGNORE_CASE)

/**
 * Agents the launcher's own chat can run: all of them. Claude Code over its protocol, Codex over its event stream, the
 * others once per message in their own headless mode ([AgentSession.runPlain]).
 */
/**
 * What the assistant is called wherever the user meets it (the chat, the bar, notifications, the overlay), whichever
 * agent runs it: Pilot OS's own. Agents keep their names only where one is picked or installed.
 */
internal const val ASSISTANT = "Pilot OS"

val CHAT_AGENTS = AGENTS.map { it.bin }.toSet()

/** Agents that carry a conversation on by themselves in their headless mode; the others are given it with each message. */
private val CONTINUES = setOf("crush", "pi", "cursor-agent")

/** A terminal's colors, cursor moves and carriage returns, which a chat shows as noise. */
private val TERMINAL_CODES = Regex("\u001B\\[[0-?]*[ -/]*[@-~]|\u001B\\][^\u0007\u001B]*(\u0007|\u001B\\\\)|\u001B[()][A-Z0-9]|\r")

/** Markdown as plain lines, for the overlay over other apps: links as their words, no #, *, ` or >. */
internal fun plainText(markdown: String) =
    markdown
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace(Regex("(?m)^\\s*[#>]+\\s*"), "")
        .replace(Regex("[*`]+"), "")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

/** The agent the chat runs: the default one if the chat can run it ([CHAT_AGENTS]), else an installed one that it can. */
fun Runtime.chatAgent(): Agent =
    agents.also { it.loadIfNeeded() }.default?.takeIf { it.bin in CHAT_AGENTS }
        ?: agents.installed.firstOrNull { it.bin in CHAT_AGENTS }
        ?: AGENTS.first()

/**
 * The chat with [chatAgent], made on first use and kept by [Runtime], so it outlives the screen and alarms reach it.
 * Picking another agent starts a chat with that one.
 */
fun Runtime.chatSession(): AgentSession {
    val agent = chatAgent()
    chat?.takeIf { it.agent.bin == agent.bin }?.let { return it }
    chat?.close()
    return AgentSession(this, agent).also { chat = it }
}

/** One line in the chat with an agent. */
sealed interface ChatEntry {
    val id: Long

    /** What the user typed. */
    data class User(override val id: Long, val text: String) : ChatEntry

    /** The agent's prose. Its [text] grows as the turn streams in. */
    data class Assistant(override val id: Long, var text: String) : ChatEntry

    /** A tool the agent ran, named plainly ("ran a command", "edited water.owl"); [detail] is a short result. */
    data class Work(override val id: Long, val label: String, var detail: String? = null, var failed: Boolean = false) : ChatEntry

    /** The agent using the phone (the `android` command), shown apart so the user sees it act. */
    data class Phone(override val id: Long, val action: String, var result: String? = null) : ChatEntry

    /** The pictures the agent looked at in its turn (a widget's previews, an app's screenshot), by their files on the phone. */
    data class Preview(override val id: Long, val files: List<String>) : ChatEntry

    /** Something went wrong (the process died, a bad line). */
    data class Problem(override val id: Long, val text: String) : ChatEntry

    /** What the agent made or changed in its turn: widgets, mini apps and web apps, shown as a card to open them. */
    data class Made(override val id: Long, val things: List<MadeThing>) : ChatEntry
}

/**
 * A widget file (its path in the widgets dir, `mini-apps/` included) or, when [web], a web app's desktop entry id,
 * that a turn made ([fresh]) or changed.
 */
data class MadeThing(
    val name: String,
    val web: Boolean,
    val fresh: Boolean,
)

/** A message for the agent at a set time ([dev.omalauncher.ScheduledAsk]), maybe [daily]; [request] tells its alarm apart. */
data class Scheduled(
    val request: Int,
    val text: String,
    val at: Long,
    val daily: Boolean = false,
)

/** One of the agent's connectors (an MCP server) and how it's doing: connected, needs-auth, failed, pending or disabled. */
data class Connector(
    val name: String,
    val status: String,
) {
    /** Its name without where it comes from ("plugin:sales:slack" -> "slack", "claude.ai Gmail" -> "Gmail"). */
    val label get() = name.substringAfterLast(':').removePrefix("claude.ai ").trim()
}

/** An earlier conversation with the agent: its id, its first message, and when it was last written. */
data class PastChat(
    val id: String,
    val title: String,
    val at: Long,
)

/** A choice the agent is waiting on (its AskUserQuestion), rendered as tappable options. */
class Ask(
    val requestId: String,
    val input: JSONObject,
    val questions: List<Question>,
) {
    class Question(
        val header: String,
        val text: String,
        val multi: Boolean,
        val options: List<String>,
    )
}

/**
 * A chat with a coding agent, in the launcher's own UI instead of a terminal. It drives Claude Code over its
 * stream-json protocol: the user's lines go in as messages, the agent's prose, tool use and questions come back
 * as [entries]. Tool use is allowed without asking (the guest is sandboxed, and phone actions confirm on the
 * phone), except the agent's questions, which become tappable options. Codex has no such protocol: each message
 * runs `codex exec --json` on the same conversation ([codexEvent]). If a process dies, the next message starts it
 * again on the same conversation.
 */
class AgentSession(
    private val runtime: Runtime,
    val agent: Agent,
) {
    /** Claude Code, which talks a two-way protocol; the others run once per message instead. */
    val isClaude = agent.bin == "claude"

    /** Codex, whose events the chat reads; the rest answer in plain text ([runPlain]). */
    val isCodex = agent.bin == "codex"

    /** Pilot OS's own agent (OpenCode), spoken to over the Agent Client Protocol ([AcpEvents]). */
    val isAcp = agent.bin == "opencode"

    /** Whether earlier conversations can be listed and opened again: Claude Code's transcripts, OpenCode's sessions. */
    val hasHistory get() = isClaude || isAcp

    /** What signs the agent in, in a terminal. */
    val signInCommand = signInCommand(agent.bin)

    private val main = Handler(Looper.getMainLooper())
    // One thread, so writes keep their order; it ends when idle, so a session put away (another agent picked) leaves none.
    private val io = ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue<Runnable>()) { r: Runnable -> Thread(r, "agent-stdin") }
    private var writer: Writer? = null
    private var process: Process? = null
    private var nextId = 1L

    /** Claude Code's id for the conversation, to resume it after its process died or in a terminal. */
    var sessionId: String? = null
        private set

    /** Whether this turn used the phone, so the overlay says when it's done. */
    private var usedPhone = false

    /** Pictures the agent read this turn, by their host paths; shown under its reply when the turn ends. */
    private val looked = LinkedHashSet<String>()

    val entries = mutableStateListOf<ChatEntry>()

    /** The agent is working (a turn is in flight). */
    var thinking by mutableStateOf(false)
        private set

    /** The question the agent is waiting on, if any. */
    var ask by mutableStateOf<Ask?>(null)
        private set

    /** The phone action in flight, for the overlay; null when the agent isn't using the phone. */
    var phoneAction by mutableStateOf<ChatEntry.Phone?>(null)
        private set

    /** What the agent is doing now (its newest tool, "editing notes.md"); null while it's thinking. */
    var step by mutableStateOf<String?>(null)
        private set

    /** When the current turn started ([SystemClock.elapsedRealtime]), for the time it's taken. */
    var since by mutableStateOf(0L)
        private set

    /** The chat opens ready to type, its field focused and the keyboard up (from the glance card); cleared as it opens. */
    var typeOnOpen = false

    /** When the last turn ended ([SystemClock.elapsedRealtime]), 0 before any: the glance card says it's done a while. */
    var endedAt by mutableStateOf(0L)
        private set

    /** The agent's own slash commands (name without the slash, and what it does), from its startup; for the chat's "/" menu. */
    var commands by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set

    /** The agent's last answer was that it needs signing in again; the chat offers to. */
    var needsSignIn by mutableStateOf(false)
        private set

    /** How much of the model's context the conversation fills, in tokens, as of the last reply. */
    var contextTokens by mutableStateOf(0)
        private set

    /** The model's context window, from Claude Code's turn results. */
    var contextWindow by mutableStateOf(200_000)
        private set

    /** What's typed in the chat's bar and not sent yet; kept while the chat is closed, and filled by a share. */
    var draft by mutableStateOf("")

    /** Files to go with the next message, by their path in Linux (see [attach]). */
    val attachments = mutableStateListOf<String>()

    /**
     * Copies [uri] (a photo, a PDF, anything shared or picked) into Linux for the agent to read, and adds it to
     * [attachments]. Blocking: call it off the main thread; it hands the path to the main thread itself.
     */
    fun attach(uri: android.net.Uri) {
        val resolver = runtime.context.contentResolver
        val shown =
            runCatching {
                resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }.getOrNull() ?: "file"
        val name = System.currentTimeMillis().toString(36) + "-" + shown.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(60)
        val file = runtime.proot.hostFile("$AGENT_HOME/attachments/$name").also { it.parentFile?.mkdirs() }
        val copied = runCatching { resolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } != null }.getOrDefault(false)
        if (copied) main.post { attachments += "$AGENT_HOME/attachments/$name" }
    }

    /** The agent's connectors as of the last [refreshConnectors]; null until it answers. */
    var connectors by mutableStateOf<List<Connector>?>(null)
        private set

    /** Where Claude Code keeps the transcripts of conversations started in the agent's folder. */
    private val transcripts get() = java.io.File(runtime.proot.home, ".claude/projects/" + AGENT_HOME.replace('/', '-'))

    /** Earlier conversations, newest first, each titled by its first message. Blocking: reads the transcripts. */
    fun pastChats(): List<PastChat> {
        if (isAcp) return acpChats()
        if (!isClaude) return emptyList()
        val files = transcripts.listFiles { f -> f.extension == "jsonl" }.orEmpty().sortedByDescending { it.lastModified() }
        // Only the newest are kept: the others go, with the folder of what their tools wrote, but never this one.
        files.drop(KEPT_CHATS).filter { it.nameWithoutExtension != sessionId }.forEach { f ->
            f.delete()
            java.io.File(transcripts, f.nameWithoutExtension).takeIf { it.isDirectory }?.let { runCatching { dev.omalauncher.LauncherData.deleteTree(it) } }
        }
        return files.take(KEPT_CHATS).mapNotNull { f ->
            val first = runCatching { f.useLines { lines -> lines.mapNotNull(::userText).firstOrNull() } }.getOrNull() ?: return@mapNotNull null
            PastChat(f.nameWithoutExtension, first.lineSequence().first().take(80), f.lastModified())
        }
    }

    /**
     * OpenCode's conversations, by the titles it gives them, newest first. Only the newest are kept, and sessions opened
     * and never used ("New session - …") go; never this chat's own.
     */
    private fun acpChats(): List<PastChat> =
        runCatching {
            val out = guestOutput(runtime, inAgentHome("opencode session list --format json"))
            val a = JSONArray(out.substring(out.indexOf('['), out.lastIndexOf(']') + 1))
            val (unused, used) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.sortedByDescending { it.optLong("updated") }.partition { it.optString("title").startsWith("New session - ") }
            val gone = (unused + used.drop(KEPT_CHATS)).map { it.optString("id") }.filter { it.isNotBlank() && it != sessionId }
            if (gone.isNotEmpty()) guestOutput(runtime, inAgentHome(gone.joinToString(" ; ") { "opencode session delete " + shellQuote(it) }))
            used.take(KEPT_CHATS).map { PastChat(it.optString("id"), it.optString("title").take(80), it.optLong("updated")) }
        }.getOrDefault(emptyList())

    /** What the user typed in a transcript line, or null for anything else (tool results, the agent's own notes). */
    private fun userText(line: String): String? {
        val o = runCatching { JSONObject(line) }.getOrNull() ?: return null
        if (o.optString("type") != "user" || o.optBoolean("isMeta")) return null
        val content = o.optJSONObject("message")?.opt("content")
        val text =
            when (content) {
                is String -> content
                is JSONArray -> (0 until content.length()).mapNotNull { content.optJSONObject(it)?.takeIf { b -> b.optString("type") == "text" }?.optString("text") }.joinToString("\n")
                else -> null
            }
        // Slash commands and reminders are wrapped in tags; they aren't what the user said.
        return text?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("<") }
    }

    /** Opens conversation [id]: its messages on screen, and the next message carries it on. Blocking: call off the main thread. */
    fun resume(id: String) {
        // OpenCode plays the conversation back as it loads it: shown this time, as it isn't in the chat yet.
        if (isAcp) {
            main.post {
                clear()
                sessionId = id
                acpReplay = true
                startAcp()
            }
            return
        }
        val lines = runCatching { java.io.File(transcripts, "$id.jsonl").readLines() }.getOrDefault(emptyList())
        main.post {
            clear()
            for (line in lines) {
                userText(line)?.let { entries += ChatEntry.User(nextId++, it) }
                val o = runCatching { JSONObject(line) }.getOrNull() ?: continue
                if (o.optString("type") != "assistant") continue
                val content = o.optJSONObject("message")?.optJSONArray("content") ?: continue
                for (i in 0 until content.length()) {
                    val b = content.optJSONObject(i) ?: continue
                    when (b.optString("type")) {
                        "text" -> b.optString("text").takeIf { it.isNotBlank() }?.let { entries += ChatEntry.Assistant(nextId++, it) }
                        "tool_use" -> if (b.optString("name") != "AskUserQuestion") entries += ChatEntry.Work(nextId++, toolLabel(b.optString("name"), b.optJSONObject("input") ?: JSONObject()))
                    }
                }
            }
            sessionId = id
        }
    }

    /** Whether it has connectors the chat shows and keeps in step with the other agents' ([CONNECTOR_AGENTS]). */
    val hasConnectors get() = agent.bin in CONNECTOR_AGENTS

    /**
     * Gives the agent the user's connectors it doesn't have yet (added with another agent), then asks it for them and
     * how each is doing; [connectors] follows. Claude Code says so itself (starting it if needed), the others' lists.
     */
    fun refreshConnectors() {
        if (!hasConnectors) return
        val bin = agent.bin
        thread(name = "connectors", isDaemon = true) {
            syncConnectors(runtime, bin)
            if (bin == "claude") {
                main.post {
                    if (process == null) start()
                    write(JSONObject().put("type", "control_request").put("request_id", "mcp-${nextId++}").put("request", JSONObject().put("subtype", "mcp_status")))
                }
            } else {
                val list = listConnectors(runtime, bin)
                main.post { connectors = list }
            }
        }
    }

    /**
     * Whether the chat is on screen now; while it isn't, a finished turn or a question comes over the app the user is in
     * (or as a notification). Coming back to it takes what the agent said there away.
     */
    var watched = false
        set(value) {
            field = value
            if (value) {
                AndroidBridge.screen?.reply(ASSISTANT, null, done = false)
                // The chat shows what it's doing, with its own stop: no pill over it. Back in another app, it comes back.
                AndroidBridge.screen?.status(null)
            }
        }

    private val prefs = runtime.context.getSharedPreferences("launcher", android.content.Context.MODE_PRIVATE)

    /** Tell the user when a turn ends while they're elsewhere (the chat's settings). */
    var notifyDone by mutableStateOf(prefs.getBoolean(NOTIFY_DONE, true))
        private set

    fun notifyDone(on: Boolean) {
        notifyDone = on
        prefs.edit().putBoolean(NOTIFY_DONE, on).apply()
    }

    /**
     * Come back to the chat when a turn that used the phone ends (the chat's settings); off, its reply shows over the
     * app the user is in instead.
     */
    var returnWhenDone by mutableStateOf(prefs.getBoolean(RETURN_WHEN_DONE, false))
        private set

    fun returnWhenDone(on: Boolean) {
        returnWhenDone = on
        prefs.edit().putBoolean(RETURN_WHEN_DONE, on).apply()
    }

    /** The model the chat runs (the chat's settings), kept per agent: one of [models], or typed; "" for the default ([modelArg]). */
    var model by mutableStateOf(prefs.getString(MODEL + "_" + agent.bin, null).orEmpty())
        private set

    /** The models the agent offers, as it lists them: Claude Code's with its handshake, Codex's from [loadModels]. */
    var models by mutableStateOf<List<ChatModel>>(emptyList())
        private set

    /** Asks Codex for its models (Claude Code says them as it starts); off the main thread. */
    fun loadModels() {
        if (!isCodex || models.isNotEmpty()) return
        thread(name = "codex-models", isDaemon = true) {
            val found = codexModels(guestOutput(runtime, inAgentHome("codex debug models")))
            android.os.Handler(android.os.Looper.getMainLooper()).post { models = found }
        }
    }

    /** Whether the chat can set this agent's model: by its CLI's flag ([MODEL_FLAGS]), or over ACP. */
    val takesModel get() = agent.bin in MODEL_FLAGS || isAcp

    /** The model as its CLI's argument, " -m gpt-…": the one picked, else Pilot OS's default ([DEFAULT_MODELS]), else "". */
    private val modelArg get() = model.ifBlank { DEFAULT_MODELS[agent.bin].orEmpty() }.takeIf { it.isNotBlank() }?.let { " ${MODEL_FLAGS[agent.bin]} " + shellQuote(it) }.orEmpty()

    /** The phone skill's instructions, given up front so a phone task doesn't spend a turn loading it. */
    private val phoneSkill by lazy {
        runCatching { runtime.context.assets.open("skills/pilot-os-android.md").bufferedReader().use { it.readText() }.substringAfter("\n---\n") }.getOrDefault("")
    }

    /** How long it thinks before answering (the chat's settings), kept per agent: a level the model takes; "" for its default. */
    var effort by mutableStateOf(prefs.getString(EFFORT + "_" + agent.bin, null).orEmpty())
        private set

    /** Changes [model] or [effort]: the agent starts again with it on the next message, carrying on the same conversation. */
    fun choose(
        model: String = this.model,
        effort: String = this.effort,
    ) {
        if (model == this.model && effort == this.effort) return
        this.model = model
        this.effort = effort
        prefs.edit().putString(MODEL + "_" + agent.bin, model).putString(EFFORT + "_" + agent.bin, effort).apply()
        // Mid-turn, once the turn is over.
        if (thinking || ask != null) restartAfterTurn = true else close()
    }

    private var restartAfterTurn = false

    /** Messages waiting for their time; see [dev.omalauncher.ScheduledAsk]. */
    val scheduled = mutableStateListOf<Scheduled>().apply { addAll(ScheduledAsk.saved(runtime.context)) }

    /** Turn results still to come: one per message sent. Only the last ends the turn, so a late one can't end the next. */
    private var pending = 0

    /** Bumped by each [stop], so a stop's fallback only acts on its own turn. */
    private var stops = 0

    /** Claude Code's turn results so far, so a stop can tell whether the stopped turn ended. */
    private var turnResults = 0

    /** Holds the CPU awake through a turn nobody's watching start (a scheduled task); see [keepAwake]. */
    private var awake: android.os.PowerManager.WakeLock? = null

    /** Keeps the phone from sleeping until this turn ends (at most ten minutes), for a scheduled task with the screen off. */
    fun keepAwake() {
        if (awake?.isHeld == true) return
        awake =
            runtime.context.getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "pilot-os:agent-turn")
                .apply { acquire(10 * 60 * 1000L) }
    }

    /** The assistant line the current turn is streaming into. */
    private var streaming: ChatEntry.Assistant? = null

    /** Sends [text] as the user's message; false if it can't go now (empty, or a question is waiting). */
    fun send(
        text: String,
        /** Said rather than typed, in [language] if the recognizer told: the reply is read aloud ([VoiceReplies]). */
        spoken: Boolean = false,
        language: String? = null,
    ): Boolean {
        val t = text.trim()
        if ((t.isEmpty() && attachments.isEmpty()) || ask != null) return false
        Voice.stop()
        readAloud =
            when (VoiceReplies.get(runtime.context)) {
                VoiceReplies.Always -> language ?: VoiceLanguage.get(runtime.context) ?: ""
                VoiceReplies.Spoken -> if (spoken) language ?: VoiceLanguage.get(runtime.context) ?: "" else null
                VoiceReplies.Never -> null
            }
        // Codex takes one message per run: another waits until this one is done.
        if (!isClaude && thinking) return false
        // Attached files go as their paths in Linux, for the agent to open (images and PDFs it can see).
        val files = attachments.toList()
        attachments.clear()
        entries += ChatEntry.User(nextId++, (listOf(t) + files.map { "Attached: " + it.substringAfterLast('/').substringAfter('-') }).filter { it.isNotEmpty() }.joinToString("\n"))
        streaming = null
        startTurn()
        val content = if (files.isEmpty()) t else (t.ifEmpty { "Have a look at these." } + "\n\nAttached files (read them): " + files.joinToString(", "))
        if (!isClaude) {
            when {
                isCodex -> runCodex(content)
                isAcp -> runAcp(content)
                else -> runPlain(content)
            }
            return true
        }
        if (process == null) start()
        pending++
        write(JSONObject().put("type", "user").put("message", JSONObject().put("role", "user").put("content", content)))
        return true
    }

    /** The widget files and desktop entries when the turn started, and when each last changed: what it made shows against it. */
    private var before: Map<String, Long> = emptyMap()

    private fun watchedFiles(): Map<String, Long> {
        val widgets = dev.omalauncher.LauncherData.widgetsDir(runtime.context)
        val owl = listOf(widgets, java.io.File(widgets, dev.omalauncher.widgets.WidgetEngine.MINI_APPS_DIR)).flatMap { d -> d.listFiles { f -> f.name.endsWith(".owl") }.orEmpty().toList() }
        val desktop = runtime.proot.applications.listFiles { f -> f.name.endsWith(".desktop") }.orEmpty().toList()
        return (owl + desktop).associate { it.path to it.lastModified() }
    }

    /**
     * After a turn: the widgets, mini apps and web apps it made or changed since [start] (the files as the turn began),
     * as a card in the chat; none once the chat was started over ([chat], as the turn ended).
     */
    private fun noteMade(
        start: Map<String, Long>,
        chat: Int,
    ) {
        if (chat != chats) return
        val now = runCatching { watchedFiles() }.getOrDefault(start)
        val widgets = dev.omalauncher.LauncherData.widgetsDir(runtime.context).path + "/"
        val things =
            now.filter { (path, at) -> start[path] != at }.keys.mapNotNull { path ->
                val fresh = path !in start
                when {
                    path.endsWith(".owl") -> MadeThing(path.removePrefix(widgets), web = false, fresh = fresh)
                    // A desktop entry is a web app's when it opens one.
                    runCatching { java.io.File(path).readText() }.getOrNull()?.contains("Exec=${dev.omalauncher.WEBAPP_COMMAND} ") == true ->
                        MadeThing(java.io.File(path).name.removeSuffix(".desktop"), web = true, fresh = fresh)
                    else -> null
                }
            }
        if (things.isNotEmpty()) entries += ChatEntry.Made(nextId++, things.sortedBy { !it.fresh })
    }

    /** The language to read this turn's reply aloud in ("" for the phone's), or null to keep it on the screen. */
    private var readAloud: String? = null

    /** Bumped by [clear], so a turn's late "made" card doesn't land in the next chat. */
    private var chats = 0

    private fun startTurn() {
        if (!thinking) {
            since = SystemClock.elapsedRealtime()
            // An answered question goes on with the same turn: what it made before the question still counts.
            if (ask == null) before = runCatching { watchedFiles() }.getOrDefault(emptyMap())
        }
        thinking = true
        step = null
    }

    /** Stops the turn in flight, a question it's waiting on included; the conversation stays. */
    fun stop() {
        Voice.stop()
        if ((!thinking && ask == null) || process == null) return
        // Pilot OS's own agent is told to cancel, and stays up; if the turn hasn't ended in a moment, its process does.
        if (isAcp) {
            write(JSONObject().put("jsonrpc", "2.0").put("method", "session/cancel").put("params", JSONObject().put("sessionId", sessionId)))
            entries += ChatEntry.Work(nextId++, "stopped")
            step = "stopping"
            val stop = ++stops
            main.postDelayed({ if (thinking && stops == stop) close() }, 2000)
            return
        }
        if (!isClaude) {
            entries += ChatEntry.Work(nextId++, "stopped")
            close()
            return
        }
        // A question it's waiting on gets its answer, "stopped", or it would wait on it for good.
        val asked = ask
        asked?.let { control(it.requestId, JSONObject().put("behavior", "deny").put("message", "The user stopped this.")) }
        write(JSONObject().put("type", "control_request").put("request_id", "stop-${nextId++}").put("request", JSONObject().put("subtype", "interrupt")))
        entries += ChatEntry.Work(nextId++, "stopped")
        step = "stopping"
        ask = null
        AndroidBridge.screen?.dismissAsk()
        // The interrupted turn's result ends it. A command or a step on the phone can keep the agent going past an
        // interrupt, and one stopped at a question may not answer: then its process ends, so it really stops, and the
        // next message resumes the conversation.
        val stop = ++stops
        val results = turnResults
        main.postDelayed({ if (stops == stop && (thinking || (asked != null && turnResults == results))) close() }, 2000)
    }

    /**
     * After the agent asked to be signed in again: asks it whether it is now (the user may have signed in in a terminal
     * since), and if so drops the banner and restarts it, since a process started before the sign-in keeps failing.
     */
    fun checkSignIn() {
        if (!needsSignIn || agent.bin !in SIGN_IN_CHECKED) return
        thread(name = "sign-in-check", isDaemon = true) {
            if (signInStatus(runtime, agent.bin)?.first != true) return@thread
            main.post {
                if (!needsSignIn) return@post
                needsSignIn = false
                if (!thinking) {
                    close()
                    warm()
                }
            }
        }
    }

    /** Starts the agent before the first message, so the reply doesn't also wait for it to start (a few seconds in proot). */
    fun warm() {
        if (process != null) return
        // Claude Code, and Pilot OS's own agent, say their models and commands as they start.
        if (isClaude) start() else if (isAcp) startAcp()
    }

    /** Has the agent summarize the conversation so far and carry on from the summary, freeing its context. */
    fun compact() {
        if (!isClaude || thinking || ask != null) return
        entries += ChatEntry.Work(nextId++, "compacting the conversation")
        startTurn()
        if (process == null) start()
        pending++
        write(JSONObject().put("type", "user").put("message", JSONObject().put("role", "user").put("content", "/compact")))
    }

    /** Starts over: a new conversation, with nothing on screen. Scheduled messages stay. */
    fun clear() {
        AndroidBridge.screen?.reply(ASSISTANT, null, done = false)
        close()
        chats++
        entries.clear()
        sessionId = null
        lastTool = null
        contextTokens = 0
        needsSignIn = false
        looked.clear()
    }

    /** Answers the agent's question with the picked option labels per question. */
    fun answer(selections: List<List<String>>) {
        val a = ask ?: return
        Voice.stop()
        startTurn()
        ask = null
        AndroidBridge.screen?.dismissAsk()
        val answers = JSONObject()
        a.questions.forEachIndexed { i, q -> answers.put(q.text, selections.getOrElse(i) { emptyList() }.joinToString(", ")) }
        val updated = JSONObject(a.input.toString()).put("answers", answers)
        control(a.requestId, JSONObject().put("behavior", "allow").put("updatedInput", updated))
    }

    /**
     * Ends the agent's process; the conversation goes on with the next message (resumed). A turn in flight ends, one
     * waiting on a question included.
     */
    fun close() {
        val w = writer
        io.execute { runCatching { w?.close() } }
        process?.destroy()
        process = null
        writer = null
        val waiting = ask != null
        if (waiting) AndroidBridge.screen?.dismissAsk()
        ask = null
        pending = 0
        if (thinking || waiting) turnEnded() else letSleep()
    }

    private fun start() {
        // Linux stopped from its notification: the chat starts it again.
        runtime.startLinux()
        // Manual mode so the agent's questions reach us as can_use_tool with requires_user_interaction; we allow
        // every other tool at once, so it doesn't stop to ask. stream-json both ways makes it a back-and-forth.
        val cmd =
            "mkdir -p $AGENT_HOME && cd $AGENT_HOME && exec ${agent.bin} -p --input-format stream-json " +
                "--output-format stream-json --verbose --permission-mode manual --permission-prompt-tool stdio" +
                // The model and effort the chat's settings picked; none, Claude Code's own.
                modelArg + effort.takeIf { it.isNotBlank() }?.let { " --settings " + shellQuote("{\"effortLevel\":\"$it\"}") }.orEmpty() +
                (sessionId?.let { " --resume " + shellQuote(it) } ?: "") +
 " --append-system-prompt " +
                shellQuote(
                    listOfNotNull(
                        runtime.userName.takeIf { it.isNotBlank() }?.let { "The user's name is $it." },
                        MEMORY_PROMPT,
                        phoneSkill.takeIf { it.isNotBlank() }?.let { "\n\nThe pilot-os-android skill, already loaded: don't load it again.\n$it" },
                    ).joinToString(" "),
                )
        val p = runtime.proot.process(cmd).start()
        process = p
        writer = p.outputStream.bufferedWriter()
        // The handshake, then each user message; replies stream back on stdout.
        write(JSONObject().put("type", "control_request").put("request_id", "init").put("request", JSONObject().put("subtype", "initialize")))
        thread(name = "agent-stdout", isDaemon = true) { read(p) }
    }

    private fun write(obj: JSONObject) {
        val line = obj.toString()
        // This process's stdin, as of now: a write still queued when a new process starts mustn't land in it.
        val w = writer
        io.execute {
            runCatching {
                w?.apply {
                    write(line)
                    write("\n")
                    flush()
                }
            }.onFailure { Log.w(TAG, "write failed", it) }
        }
    }

    private fun control(
        requestId: String,
        response: JSONObject,
    ) = write(
        JSONObject().put("type", "control_response").put(
            "response",
            JSONObject().put("subtype", "success").put("request_id", requestId).put("response", response),
        ),
    )

    private fun read(p: Process) {
        try {
            p.inputStream.bufferedReader().forEachLine { line ->
                val o = runCatching { JSONObject(line) }.getOrNull() ?: return@forEachLine
                main.post { if (process === p) handle(o) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "read stopped", e)
        }
        main.post {
            // Closed on purpose (a new chat) or already replaced: nothing to say.
            if (process !== p) return@post
            if (thinking || ask != null) entries += ChatEntry.Problem(nextId++, "$ASSISTANT stopped unexpectedly. Send a message to pick up where it left off.")
            close()
        }
    }

    private fun handle(o: JSONObject) {
        // A subagent's own messages (from the Task tool) aren't the conversation; its result comes back as a tool result.
        if (o.opt("parent_tool_use_id") is String) return
        when (o.optString("type")) {
            "system" -> {
                o.optString("session_id").takeIf { it.isNotEmpty() }?.let { sessionId = it }
                if (commands.isEmpty()) o.optJSONArray("slash_commands")?.let { a -> commands = (0 until a.length()).map { a.optString(it).removePrefix("/") to "" }.filter { it.first.isNotBlank() } }
                if (o.optString("subtype") == "compact_boundary") contextTokens = 0
            }
            "assistant" -> assistant(o.optJSONObject("message"))
            "control_request" -> request(o)
            "control_response" -> {
                val r = o.optJSONObject("response")
                val id = r?.optString("request_id").orEmpty()
                r?.optJSONObject("response")?.let { body ->
                    if (id.startsWith("mcp-")) {
                        body.optJSONArray("mcpServers")?.let { a -> connectors = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Connector(it.optString("name"), it.optString("status")) } }
                    }
                    // The handshake's answer lists the agent's commands, with what each does.
                    if (id == "init") {
                        body.optJSONArray("models")?.let { models = claudeModels(it) }
                        body.optJSONArray("commands")?.let { a ->
                            commands = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("name").removePrefix("/") to it.optString("description") }.filter { it.first.isNotBlank() }
                        }
                    }
                }
            }
            "result" -> {
                turnResults++
                o.optJSONObject("modelUsage")?.let { m -> m.keys().asSequence().mapNotNull { m.optJSONObject(it)?.optInt("contextWindow") }.maxOrNull()?.takeIf { it > 0 }?.let { contextWindow = it } }
                needsSignIn = o.optBoolean("is_error") && SIGN_IN.containsMatchIn(o.optString("result") + " " + (entries.lastOrNull() as? ChatEntry.Assistant)?.text.orEmpty())
                // The sign-in banner says it plainly; the raw auth error would only repeat it.
                if (needsSignIn && (entries.lastOrNull() as? ChatEntry.Assistant)?.text?.let { SIGN_IN.containsMatchIn(it) } == true) entries.removeAt(entries.lastIndex)
                // More messages were sent during this turn: it goes on with them, the next reply on a line of its own.
                pending = (pending - 1).coerceAtLeast(0)
                if (pending > 0) {
                    streaming = null
                    return
                }
                finishTurn()
            }
            "user" -> toolResult(o.optJSONObject("message"))
        }
    }

    /** A turn's end: its previews, then back to the chat, or a notification while the user is elsewhere. */
    private fun finishTurn() {
        // Over the app the user is in when the turn used the phone, or asked them something there: its answer comes
        // where the question did, not only as a notification.
        val phone = phoneUsed() || askedAway
        askedAway = false
        if (looked.isNotEmpty()) entries += ChatEntry.Preview(nextId++, looked.toList().takeLast(4))
        looked.clear()
        turnEnded()
        // Saved files take the launcher a moment to load: look once they have, against this turn's start, as the next
        // turn may begin meanwhile.
        val start = before
        val chat = chats
        main.postDelayed({ noteMade(start, chat) }, MADE_DELAY)
        val said = (entries.lastOrNull { it is ChatEntry.Assistant } as ChatEntry.Assistant?)?.text
        val reply = said?.lineSequence()?.firstOrNull { it.isNotBlank() }
        // Spoken to, it answers aloud too, in the language it was spoken to in.
        readAloud?.let { language ->
            (entries.lastOrNull { it is ChatEntry.Assistant } as ChatEntry.Assistant?)?.let { Voice.say(runtime.context, plainText(it.text), language.ifBlank { null }, replyVoiceId(it)) }
        }
        readAloud = null
        when {
            watched -> {}
            // It was in another app for the user: back to the chat, where its reply is.
            phone && returnWhenDone ->
                runCatching {
                    runtime.context.startActivity(
                        android.content.Intent(runtime.context, dev.omalauncher.MainActivity::class.java)
                            .putExtra(ScheduledAsk.OPEN_CHAT, true)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            // Or its reply over the app they're in, with the way back to the chat; a notification where it can't be.
            phone ->
                AndroidBridge.withScreen(runtime.context) { screen ->
                    val shown = screen?.reply(ASSISTANT, plainText(said ?: "Done."), done = true) == true
                    if (!shown && notifyDone) ScheduledAsk.notify(runtime.context, "$ASSISTANT is done", reply ?: "Open the chat to see what it did")
                }
            notifyDone -> ScheduledAsk.notify(runtime.context, "$ASSISTANT is done", reply ?: "Open the chat to see what it did")
        }
    }

    /** A question was shown over another app this turn ([away]). */
    private var askedAway = false

    /** Whether this turn used the phone: by its own steps (Claude, Codex) or the bridge (any agent). */
    private fun phoneUsed() = usedPhone || AndroidBridge.lastUsed >= since

    /** What the agent says mid-turn, over the app it's working in while the user isn't in the chat. */
    private fun sayOverPhone(text: String) {
        if (!watched && phoneUsed()) AndroidBridge.screen?.reply(ASSISTANT, plainText(text), done = false)
    }

    /**
     * Your name, what the chat remembers, and where Pilot OS's guide is, for the agents that take instructions only in
     * their messages; Claude Code finds the guide among its skills by itself.
     */
    private fun instructions(): String {
        val memory = runCatching { memoryEntries(memoryFile(runtime).readText()) }.getOrDefault(emptyList())
        return listOfNotNull(
            runtime.userName.takeIf { it.isNotBlank() }?.let { "The user's name is $it." },
            GUIDE_PROMPT.takeUnless { isClaude },
            MEMORY_PROMPT,
            memory.takeIf { it.isNotEmpty() }?.joinToString("\n", "What you know about the user:\n") { "- $it" },
        ).joinToString("\n")
    }

    /** One message to an agent the chat runs headless, as its own CLI takes it; [more] when it goes on a conversation. */
    private fun headless(
        message: String,
        more: Boolean,
    ): String {
        val p = shellQuote(if (message.startsWith("-")) " $message" else message)
        return when (agent.bin) {
            "crush" -> "crush run -q -y" + (if (more) " -C" else "") + " $p"
            "pi" -> "pi" + (if (more) " -c" else "") + " -p $p"
            "cursor-agent" -> "cursor-agent -p --force --output-format json" + modelArg + (sessionId?.takeIf { more }?.let { " --resume " + shellQuote(it) } ?: "") + " $p"
            "copilot" -> "copilot -s --allow-all-tools" + modelArg + " -p $p"
            "grok" -> "grok --always-approve --no-auto-update -p $p"
            // It prints nothing into a pipe (google-antigravity/antigravity-cli#76): it gets a terminal of its own.
            "agy" -> "script -qfec " + shellQuote("agy --dangerously-skip-permissions -p $p") + " /dev/null"
            else -> "${agent.bin} -p $p"
        } + " < /dev/null"
    }

    /** The chat so far, for an agent that doesn't keep it ([CONTINUES]); the message just sent is the last entry. */
    private fun withHistory(prompt: String): String {
        val earlier =
            entries.dropLast(1).filter { it is ChatEntry.User || it is ChatEntry.Assistant }.takeLast(8).joinToString("\n") {
                if (it is ChatEntry.User) "Me: " + it.text.take(800) else "You: " + (it as ChatEntry.Assistant).text.take(800)
            }
        return if (earlier.isBlank()) prompt else "Our chat so far:\n$earlier\n\nMy new message: $prompt"
    }

    /**
     * One turn of an agent with no event stream the chat reads (OpenCode, Copilot, Crush, Cursor, Pi, Grok, Antigravity):
     * its headless mode on the message, what it prints streaming in as its reply.
     */
    private fun runPlain(prompt: String) {
        val more = entries.count { it is ChatEntry.User } > 1
        // Agents that keep the conversation have them from its first message; the others get them every time.
        val first = if (more && agent.bin in CONTINUES) "" else instructions().takeIf { it.isNotBlank() }?.let { "$it\n\n" }.orEmpty()
        val message = first + if (more && agent.bin !in CONTINUES) withHistory(prompt) else prompt
        val p = launch(inAgentHome(headless(message, more))) ?: return
        step = "thinking"
        thread(name = "${agent.bin}-chat", isDaemon = true) {
            // Its errors come on the same stream (Proot.process merges them), so they read as its reply.
            val out = StringBuilder()
            // The reply so far, shown at most every 50 ms: each showing re-parses it whole, so one per line would be
            // quadratic on the main thread for a long reply. The end shows it whole anyway.
            val latest = AtomicReference<String?>(null)
            val show = Runnable { latest.getAndSet(null)?.trim()?.takeIf { it.isNotEmpty() }?.let { if (process === p) stream(it) } }
            runCatching {
                p.inputStream.bufferedReader().forEachLine { line ->
                    out.append(line.replace(TERMINAL_CODES, "")).append('\n')
                    // Cursor's answer is one JSON object at the end; the others' text shows as it comes.
                    if (agent.bin != "cursor-agent" && latest.getAndSet(out.toString()) == null) main.postDelayed(show, 50)
                }
            }.onFailure { Log.w(TAG, "${agent.bin} read stopped", it) }
            val code = runCatching { p.waitFor() }.getOrDefault(-1)
            main.post {
                if (process !== p) return@post
                process = null
                var text = out.toString().trim()
                if (agent.bin == "cursor-agent") {
                    runCatching { JSONObject(text.lines().last { it.isNotBlank() }) }.getOrNull()?.let { o ->
                        o.optString("session_id").takeIf { it.isNotBlank() }?.let { sessionId = it }
                        text = o.optString("result", text).trim()
                    }
                }
                needsSignIn = SIGN_IN.containsMatchIn(text)
                if (text.isNotEmpty()) stream(text) else entries += ChatEntry.Problem(nextId++, "$ASSISTANT gave no answer (exit $code)")
                finishTurn()
            }
        }
    }

    /**
     * The reply so far, in one line of the chat that grows: re-sent whole each time, it replaces the line this turn is
     * writing (a new entry, so Compose sees it), or starts one.
     */
    private fun stream(text: String) {
        val idx = streaming?.let { entries.indexOf(it) } ?: -1
        val entry = ChatEntry.Assistant(if (idx >= 0) entries[idx].id else nextId++, text)
        if (idx >= 0) entries[idx] = entry else entries += entry
        streaming = entry
        sayOverPhone(text)
    }

    /** Starts this turn's process for [command]; null, said in the chat and the turn over, if it can't. */
    private fun launch(command: String): Process? =
        runCatching { runtime.proot.process(command).start() }
            .onSuccess { process = it }
            .getOrElse {
                entries += ChatEntry.Problem(nextId++, "$ASSISTANT couldn't start: ${it.message}")
                turnEnded()
                null
            }

    /** Runs one Codex turn on [prompt], resuming the conversation; its events come back through [codex]. */
    private fun runCodex(prompt: String) {
        val instructions = instructions()
        // A TOML string for -c; JSON's escapes are TOML's, but for the slash JSON may escape.
        val toml = JSONObject.quote(instructions).replace("\\/", "/")
        val cmd =
            "mkdir -p $AGENT_HOME && cd $AGENT_HOME && exec codex exec --json --skip-git-repo-check " +
                // The guest is the sandbox: Codex's own needs kernel features proot doesn't have.
                "--dangerously-bypass-approvals-and-sandbox -c " + shellQuote("developer_instructions=$toml") + effort.takeIf { it.isNotBlank() }?.let { " -c " + shellQuote("model_reasoning_effort=$it") }.orEmpty() + modelArg +
                (sessionId?.let { " resume " + shellQuote(it) } ?: "") +
                " " + shellQuote(if (prompt.startsWith("-")) " $prompt" else prompt) + " < /dev/null"
        val p = launch(cmd) ?: return
        codexSteps.clear()
        thread(name = "codex-stdout", isDaemon = true) {
            var lastError: String? = null
            try {
                p.inputStream.bufferedReader().forEachLine { line ->
                    val o = runCatching { JSONObject(line) }.getOrNull() ?: return@forEachLine
                    if (o.optString("type") == "error") lastError = o.optString("message")
                    val e = codexEvent(o) ?: return@forEachLine
                    main.post { if (process === p) codex(e) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "codex read stopped", e)
            }
            val error = lastError
            main.post {
                if (process !== p) return@post
                process = null
                // Gone without saying the turn is over: what it said last is the best why.
                if (thinking) codex(CodexEvent.Failed(error ?: "$ASSISTANT stopped unexpectedly. Send a message to try again."))
            }
        }
    }

    /** The ACP requests sent and waiting on an answer, by id, with what to do with it; [acpReady] once a session is up. */
    private var acpIds = 0
    private val acpWaiting = HashMap<Int, (JSONObject) -> Unit>()
    private var acpReady = false

    /** Loading a session replays it: those updates are already in the chat, unless it was opened from past chats. */
    private var acpLoading = false
    private var acpReplay = false

    /** The user message being replayed, by its id, so its pieces join up. */
    private var acpUserMessage: String? = null

    /** A message sent before the session was up, sent once it is. */
    private var acpQueued: String? = null

    /** The reply this turn is writing, as its pieces come; and each tool call's command and title. */
    private val acpText = StringBuilder()
    private val acpTools = HashMap<String, Pair<String, String>>()

    private fun acpCall(
        method: String,
        params: JSONObject,
        then: (JSONObject) -> Unit = {},
    ) {
        val id = ++acpIds
        acpWaiting[id] = then
        write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params))
    }

    /** Starts `opencode acp`: the handshake, then a new session, or the conversation's own again after a restart. */
    private fun startAcp() {
        runtime.startLinux()
        val p = runCatching { runtime.proot.process(inAgentHome("exec opencode acp")).start() }.getOrNull() ?: return
        process = p
        writer = p.outputStream.bufferedWriter()
        acpReady = false
        acpWaiting.clear()
        thread(name = "acp-stdout", isDaemon = true) {
            runCatching {
                p.inputStream.bufferedReader().forEachLine { line ->
                    val o = runCatching { JSONObject(line) }.getOrNull() ?: return@forEachLine
                    main.post { if (process === p) acp(o) }
                }
            }
            main.post {
                if (process !== p) return@post
                process = null
                if (thinking) codex(CodexEvent.Failed("$ASSISTANT stopped unexpectedly. Send a message to pick up where it left off."))
            }
        }
        val capabilities = JSONObject().put("fs", JSONObject().put("readTextFile", false).put("writeTextFile", false)).put("terminal", false)
        acpCall("initialize", JSONObject().put("protocolVersion", 1).put("clientCapabilities", capabilities)) {
            val params = JSONObject().put("cwd", AGENT_HOME).put("mcpServers", JSONArray())
            val id = sessionId
            if (id != null) {
                acpLoading = true
                acpCall("session/load", params.put("sessionId", id)) { r ->
                    acpLoading = false
                    acpReplay = false
                    streaming = null
                    acpSession(id, r)
                }
            } else {
                acpCall("session/new", params) { r -> acpSession(r.optJSONObject("result")?.optString("sessionId"), r) }
            }
        }
    }

    /** The session is up: its models, the one picked in the chat's settings, and a message waiting for it. */
    private fun acpSession(
        id: String?,
        r: JSONObject,
    ) {
        val result = r.optJSONObject("result")
        if (id.isNullOrBlank() || result == null) {
            val why = r.optJSONObject("error")?.optString("message") ?: "$ASSISTANT couldn't start a conversation"
            if (thinking) codex(CodexEvent.Failed(why)) else needsSignIn = SIGN_IN.containsMatchIn(why)
            return
        }
        sessionId = id
        val options = result.optJSONArray("configOptions")
        acpModels(options).takeIf { it.isNotEmpty() }?.let { found ->
            models = found
            // Which are free, from OpenCode's own price list: read off the main thread, it's large.
            thread(name = "acp-free", isDaemon = true) {
                val free = freeModels(runCatching { java.io.File(runtime.proot.home, ".cache/opencode/models.json").readText() }.getOrDefault(""), found.map { it.id })
                main.post { models = models.map { it.copy(free = it.id in free) } }
            }
        }
        acpCurrent = (0 until (options?.length() ?: 0)).mapNotNull { options?.optJSONObject(it) }.firstOrNull { it.optString("id") == "model" }?.optString("currentValue")
        if (model.isNotBlank()) acpCall("session/set_config_option", JSONObject().put("sessionId", id).put("configId", "model").put("value", model))
        acpReady = true
        acpQueued?.let {
            acpQueued = null
            acpPrompt(it)
        }
    }

    /**
     * What the user said in a replayed first message, without what the chat put before it: the instructions, wrapped in
     * <pilot-os>, or in conversations from before that, a block ahead of the first blank line that starts as they do.
     */
    private fun withoutInstructions(text: String): String =
        when {
            text.startsWith("<pilot-os>") -> text.substringAfter("</pilot-os>", "").trimStart()
            text.startsWith("The user's name is") || text.startsWith(GUIDE_PROMPT.take(40)) -> text.substringAfter("\n\n", "")
            else -> text
        }

    /** One turn of Pilot OS's own agent; the first message of a conversation carries the user's name and memory. */
    private fun runAcp(content: String) {
        val first = entries.count { it is ChatEntry.User } <= 1
        val text = (if (first) instructions().takeIf { it.isNotBlank() }?.let { "<pilot-os>\n$it\n</pilot-os>\n\n" }.orEmpty() else "") + content
        if (process == null) startAcp()
        if (process == null) {
            codex(CodexEvent.Failed("$ASSISTANT couldn't start"))
            return
        }
        if (acpReady) acpPrompt(text) else acpQueued = text
    }

    private fun acpPrompt(text: String) {
        acpText.clear()
        acpLastPrompt = text
        step = "thinking"
        val prompt = JSONArray().put(JSONObject().put("type", "text").put("text", text))
        acpCall("session/prompt", JSONObject().put("sessionId", sessionId).put("prompt", prompt)) { r ->
            val error = r.optJSONObject("error")
            val why = error?.let { e -> listOf(e.optString("message"), e.opt("data")?.toString().orEmpty()).joinToString(" ").trim() }
            when {
                why == null -> codex(CodexEvent.Done(null))
                acpNextModel(why) -> {}
                else -> codex(CodexEvent.Failed(error.optString("message").ifBlank { "$ASSISTANT couldn't answer" }))
            }
        }
    }

    /** The session's model as it says (Default's), and what the turn sent, to send again on another model. */
    private var acpCurrent: String? = null
    private var acpLastPrompt: String? = null

    /** Models that ran out in this chat, not to switch back to. */
    private val acpRanOut = HashSet<String>()

    /**
     * After [why] says the model ran out (a rate limit, a quota): says so in the chat, picks the next free model the agent
     * offers that hasn't run out too, and sends the message again on it. False if it wasn't that, or no model is left.
     */
    private fun acpNextModel(why: String): Boolean {
        val current = model.ifBlank { acpCurrent.orEmpty() }
        val next = nextFreeModel(why, current, models, acpRanOut) ?: return false
        acpRanOut += current
        val name = models.firstOrNull { it.id == current }?.name ?: current.ifBlank { "The model" }
        entries += ChatEntry.Work(nextId++, "$name ran out for now; now using ${next.name}")
        model = next.id
        prefs.edit().putString(MODEL + "_" + agent.bin, next.id).apply()
        step = "switching to ${next.name}"
        acpCall("session/set_config_option", JSONObject().put("sessionId", sessionId).put("configId", "model").put("value", next.id)) { acpLastPrompt?.let(::acpPrompt) }
        return true
    }

    /** A message from the agent: an answer to a request, a question for the client, or news about the session. */
    private fun acp(o: JSONObject) {
        val id = o.opt("id") as? Int
        val method = o.optString("method")
        when {
            method.isEmpty() && id != null -> acpWaiting.remove(id)?.invoke(o)
            method == "session/request_permission" && id != null -> {
                val pick = acpAllow(o.optJSONObject("params"))
                val outcome = if (pick != null) JSONObject().put("outcome", "selected").put("optionId", pick) else JSONObject().put("outcome", "cancelled")
                write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", JSONObject().put("outcome", outcome)))
            }
            // Files and terminals stay the agent's own, inside Linux: the chat offers neither.
            id != null -> write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("error", JSONObject().put("code", -32601).put("message", "not offered")))
            method == "session/update" && (!acpLoading || acpReplay) -> acpUpdate(o.optJSONObject("params")?.optJSONObject("update") ?: return)
        }
    }

    private fun acpUpdate(u: JSONObject) {
        when (u.optString("sessionUpdate")) {
            // Only in a replay: what the user said then, without what the chat added to the first message.
            "user_message_chunk" -> {
                val piece = u.optJSONObject("content")?.takeIf { it.optString("type") == "text" }?.optString("text") ?: return
                streaming = null
                acpText.clear()
                val same = u.optString("messageId").takeIf { it.isNotBlank() } == acpUserMessage && entries.lastOrNull() is ChatEntry.User
                val text = withoutInstructions((if (same) (entries.last() as ChatEntry.User).text else "") + piece)
                if (same) entries[entries.lastIndex] = ChatEntry.User(entries.last().id, text) else if (text.isNotBlank()) entries += ChatEntry.User(nextId++, text)
                acpUserMessage = u.optString("messageId")
            }
            "agent_message_chunk" -> {
                val piece = u.optJSONObject("content")?.takeIf { it.optString("type") == "text" }?.optString("text") ?: return
                acpText.append(piece)
                step = null
                stream(acpText.toString())
            }
            "agent_thought_chunk" -> step = "thinking"
            "tool_call", "tool_call_update" -> {
                // What it says after a tool is a new line of its own.
                streaming = null
                acpText.clear()
                acpStep(u, acpTools)?.let(::codex)
            }
            "usage_update" -> {
                contextTokens = u.optInt("used")
                u.optInt("size").takeIf { it > 0 }?.let { contextWindow = it }
            }
            "available_commands_update" ->
                u.optJSONArray("availableCommands")?.let { a ->
                    commands = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optString("name").removePrefix("/") to it.optString("description") }.filter { it.first.isNotBlank() }
                }
        }
    }

    /** Codex's step ids to their lines in the chat, for this turn. */
    private val codexSteps = HashMap<String, Long>()

    private fun codex(e: CodexEvent) {
        when (e) {
            is CodexEvent.Started -> sessionId = e.threadId
            is CodexEvent.Reply -> {
                entries += ChatEntry.Assistant(nextId++, e.text)
                step = null
                sayOverPhone(e.text)
            }
            is CodexEvent.Step -> {
                val command = e.label.removePrefix("running ").removePrefix("ran ")
                val phone = command != e.label && command.trimStart().startsWith("android ")
                val idx = codexSteps[e.id]?.let { id -> entries.indexOfFirst { it.id == id } } ?: -1
                when {
                    idx < 0 && phone -> {
                        val entry = ChatEntry.Phone(nextId++, phoneAction(command))
                        entries += entry
                        codexSteps[e.id] = entry.id
                        phoneAction = entry.takeIf { e.running }
                        usedPhone = true
                        step = entry.action
                    }
                    idx < 0 -> {
                        val entry = ChatEntry.Work(nextId++, e.label, failed = e.failed)
                        entries += entry
                        codexSteps[e.id] = entry.id
                        if (e.running) step = e.label
                    }
                    !e.running -> {
                        when (val old = entries[idx]) {
                            is ChatEntry.Work -> entries[idx] = old.copy(label = e.label, failed = e.failed)
                            is ChatEntry.Phone -> {
                                // What the phone said, where the agent passes it on (ACP).
                                e.output?.let { out -> entries[idx] = phoneDone(old, out) }
                                phoneAction = null
                            }
                            else -> {}
                        }
                    }
                }
            }
            is CodexEvent.Done -> {
                e.tokens?.let { contextTokens = it }
                needsSignIn = false
                finishTurn()
            }
            is CodexEvent.Failed -> {
                needsSignIn = SIGN_IN.containsMatchIn(e.message)
                if (!needsSignIn) entries += ChatEntry.Problem(nextId++, e.message)
                finishTurn()
            }
        }
    }

    /** Lets go of [keepAwake]'s hold: at the end of a turn, or when a session that was kept awake closes before one. */
    private fun letSleep() {
        awake?.takeIf { it.isHeld }?.release()
        awake = null
    }

    private fun turnEnded() {
        endedAt = SystemClock.elapsedRealtime()
        letSleep()
        if (restartAfterTurn) {
            restartAfterTurn = false
            // A new model or effort was picked during the turn: the agent takes it on the next message.
            close()
        }
        thinking = false
        streaming = null
        phoneAction = null
        step = null
        if (phoneUsed()) AndroidBridge.screen?.status("Done · tap to see", fade = true)
        usedPhone = false
    }

    private fun assistant(message: JSONObject?) {
        // Each reply's prompt is the whole conversation so far: its size is how full the context is.
        message?.optJSONObject("usage")?.let { u ->
            contextTokens = u.optInt("input_tokens") + u.optInt("cache_creation_input_tokens") + u.optInt("cache_read_input_tokens")
        }
        val content = message?.optJSONArray("content") ?: return
        for (i in 0 until content.length()) {
            val b = content.optJSONObject(i) ?: continue
            when (b.optString("type")) {
                "text" -> b.optString("text").takeIf { it.isNotBlank() }?.let(::stream)
                "tool_use" -> tool(b)
            }
        }
    }

    private fun tool(b: JSONObject) {
        streaming = null
        val name = b.optString("name")
        // Its question shows as options; a line for it too would be noise.
        if (name == "AskUserQuestion") {
            lastTool = null
            return
        }
        val input = b.optJSONObject("input") ?: JSONObject()
        val command = input.optString("command")
        // What it checks its work against is what the user wants to see too.
        input.optString("file_path").takeIf { name == "Read" && it.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp") }?.let {
            val host = runtime.proot.hostFile(it).path
            looked.remove(host)
            looked += host
        }
        when {
            name == "Bash" && command.trimStart().startsWith("android ") -> {
                val action = phoneAction(command)
                val entry = ChatEntry.Phone(nextId++, action)
                entries += entry
                phoneAction = entry
                lastTool = entry
                usedPhone = true
                step = action
            }
            else -> {
                val entry = ChatEntry.Work(nextId++, toolLabel(name, input))
                entries += entry
                lastTool = entry
                step = entry.label
            }
        }
    }

    /** The newest tool entry, so its result lands on it. */
    private var lastTool: ChatEntry? = null

    private fun toolResult(message: JSONObject?) {
        val content = message?.optJSONArray("content") ?: return
        for (i in 0 until content.length()) {
            val b = content.optJSONObject(i) ?: continue
            if (b.optString("type") != "tool_result") continue
            val text = resultText(b.opt("content")).trim()
            val err = b.optBoolean("is_error")
            when (val t = lastTool) {
                is ChatEntry.Phone -> replace(t) { phoneDone(it, text) }.also { phoneAction = null }
                is ChatEntry.Work -> replace(t) { it.copy(detail = text.lineSequence().firstOrNull { l -> l.isNotBlank() }?.take(120), failed = err) }
                else -> {}
            }
        }
    }

    private inline fun <reified T : ChatEntry> replace(
        entry: T,
        change: (T) -> ChatEntry,
    ) {
        val idx = entries.indexOf(entry)
        if (idx >= 0) {
            val next = change(entry)
            entries[idx] = next
            lastTool = next
        }
    }

    private fun request(o: JSONObject) {
        val req = o.optJSONObject("request") ?: return
        val requestId = o.optString("request_id")
        if (req.optString("subtype") != "can_use_tool") return
        val tool = req.optString("tool_name")
        val input = req.optJSONObject("input") ?: JSONObject()
        if (tool == "AskUserQuestion") {
            thinking = false
            val a = parseAsk(requestId, input)
            ask = a
            // Spoken to, it asks aloud too, wherever the user is: over the app it's using, or in the chat.
            readAloud?.let { language ->
                val q = a.questions.first()
                Voice.say(runtime.context, (listOf(q.text.ifBlank { q.header }) + q.options).joinToString(". "), language.ifBlank { null }, "ask")
            }
            if (!watched) away(a)
        } else {
            // Everything else runs without asking (sandboxed; phone actions confirm on the phone).
            control(requestId, JSONObject().put("behavior", "allow").put("updatedInput", input))
        }
    }

    /**
     * A question while the user is elsewhere, likely in the app the agent was using: over that app, with its options to
     * tap when it's one plain question; otherwise a notification.
     */
    private fun away(a: Ask) {
        val q = a.questions.first()
        val simple = a.questions.size == 1 && !q.multi
        // Phone control may have turned itself off since it was last used: it's what draws over apps, so on it comes
        // for the question, which otherwise went only to a notification, and only sometimes popped up.
        AndroidBridge.withScreen(runtime.context) { screen ->
            if (ask !== a) return@withScreen
            if (usedPhone) screen?.status("waiting for your answer…")
            val shown =
                screen?.ask(ASSISTANT, q.text.ifBlank { q.header }, if (simple) q.options else emptyList()) { pick ->
                    main.post { if (pick != null && ask === a) answer(listOf(listOf(pick))) }
                } == true
            if (shown) askedAway = true
            if (!shown && notifyDone) ScheduledAsk.notify(runtime.context, "$ASSISTANT has a question", q.text.ifBlank { "Open the chat to answer it" })
        }
    }

    private fun parseAsk(
        requestId: String,
        input: JSONObject,
    ): Ask {
        val qs = input.optJSONArray("questions") ?: JSONArray()
        val questions =
            (0 until qs.length()).map { i ->
                val q = qs.optJSONObject(i) ?: JSONObject()
                val opts = q.optJSONArray("options") ?: JSONArray()
                Ask.Question(
                    header = q.optString("header").ifBlank { "Choose" },
                    text = q.optString("question"),
                    multi = q.optBoolean("multiSelect"),
                    options = (0 until opts.length()).map { opts.optJSONObject(it)?.optString("label").orEmpty() }.filter { it.isNotEmpty() },
                )
            }
        return Ask(requestId, input, questions)
    }

    private fun resultText(content: Any?): String =
        when (content) {
            is String -> content
            is JSONArray -> (0 until content.length()).joinToString("\n") { content.optJSONObject(it)?.optString("text").orEmpty() }
            else -> content?.toString().orEmpty()
        }

    /**
     * A phone step once it's done: what it did, in the bridge's words ('tapped "Stopwatch"', not "tapping 20"), or its
     * result next to it. The screen listings and the screenshot note are for the agent, not the user.
     */
    private fun phoneDone(
        p: ChatEntry.Phone,
        result: String,
    ): ChatEntry.Phone {
        val first = result.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120) ?: return p
        return when {
            first.matches(Regex("^(tapped|typed|opened|pressed|swiped|scrolled) .*")) -> p.copy(action = first, result = null)
            // The screen's listing, whole or a line of it ("[19] "More" ImageView @738,…"), is the agent's to read.
            first.startsWith("app: ") || first.startsWith("saved the screen") || SCREEN_LINE.containsMatchIn(first) -> p
            else -> p.copy(result = first)
        }
    }

    private val SCREEN_LINE = Regex("""^\[\d+] """)

    private fun phoneAction(command: String): String {
        // The last `android <verb> ...` in the command, said plainly.
        val part = command.substringAfterLast("android ").trim()
        val verb = part.substringBefore(' ')
        val rest = part.substringAfter(' ', "").substringBefore("&&").substringBefore(';').trim().take(40)
        return when (verb) {
            "open" -> "opening $rest"
            "tap" -> "tapping $rest"
            "type" -> "typing"
            "swipe" -> "swiping $rest"
            "key" -> "pressing $rest"
            "screen" -> "reading the screen"
            "screenshot" -> "looking at the screen"
            "apps" -> "listing apps"
            else -> "using the phone"
        }
    }

    private fun toolLabel(
        name: String,
        input: JSONObject,
    ): String =
        when (name) {
            "Bash" -> input.optString("description").ifBlank { "running a command" }
            "Write" -> "writing ${file(input)}"
            "Edit", "NotebookEdit" -> "editing ${file(input)}"
            "Read" -> "reading ${file(input)}"
            "WebSearch" -> "searching the web"
            "WebFetch" -> "reading a page"
            "Skill" -> "using the ${input.optString("skill")} skill"
            "Task" -> "working in the background"
            else -> name
        }

    private fun file(input: JSONObject) = input.optString("file_path").substringAfterLast('/').ifBlank { "a file" }
}

/** How long after a turn its files are looked at: the launcher loads a saved widget within about a second. */
private const val MADE_DELAY = 1500L
