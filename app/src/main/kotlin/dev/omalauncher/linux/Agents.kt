package dev.omalauncher.linux

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.upgrade.Managed
import dev.omalauncher.upgrade.Policy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** A coding agent CLI, installed the way Omarchy's omarchy-default-agent does it: via mise. */
data class Agent(
    val bin: String,
    val name: String,
    val description: String,
    /** mise package spec. */
    val pkg: String,
) {
    /** Its activity alias in the manifest (cursor-agent -> CursorAgentWindow), so Recents names its window after it. */
    val windowAlias get() = bin.split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) } + "Window"
}

/** Omarchy's agent list (omarchy-default-agent), limited to ones mise can install on arm64. */
val AGENTS =
    listOf(
        // OpenCode, as Pilot OS's own agent, Pilot AI (not "Pilot OS", the launcher): any provider's model, on the user's own
        // API key, or its free ones. First, so
        // setup installs it unless another is picked, and it's the default when several are installed and none is.
        Agent("opencode", "Pilot AI", "Any AI model, with your own API key", "opencode"),
        Agent("claude", "Claude", "Anthropic's coding agent", "claude"),
        Agent("codex", "Codex", "OpenAI's coding agent", "codex"),
        Agent("grok", "Grok", "xAI's coding agent", "npm:@xai-official/grok"),
        Agent("copilot", "GitHub Copilot", "GitHub's coding agent", "copilot"),
        Agent("crush", "Crush", "Charm's agent for the terminal", "crush"),
        Agent("cursor-agent", "Cursor CLI", "Cursor's agent for the terminal", "cursor-agent"),
        Agent("agy", "Antigravity", "Google's Gemini coding agent", "antigravity-cli"),
        Agent("pi", "Pi", "Minimal, extensible coding agent", "pi"),
    )

/**
 * `mise prune -y`, but deleting the unused versions itself first: under proot, mise can't delete a version
 * with a hard link in it (OpenCode's npm postinstall makes one), stops at "Directory not empty", and leaves
 * 255 MB behind. `mise ls --prunable` keeps versions a running program started from, like prune does.
 * proot's stand-in for the hard link (`.l2s.*`) can come back while the first `rm -rf` empties the folder, so
 * it tries up to three times.
 */
const val MISE_PRUNE =
    "{ mise ls --prunable --json | sed -n 's/.*\"install_path\": \"\\([^\"]*\\)\".*/\\1/p' | " +
        "while read -r p; do case \"\$p\" in */mise/installs/*) for i in 1 2 3; do rm -rf \"\$p\" 2>/dev/null && break; done ;; esac; done; " +
        "mise prune -y; }"

/**
 * Downloads and caches are only needed during installs and upgrades; storage on phones is tight. npm-backed
 * agents leave npm's cache behind too (125 MB after one update).
 */
const val MISE_CLEANUP = "mise cache clear && rm -rf ~/.local/share/mise/downloads ~/.npm/_cacache"

/**
 * Where agents start, in the guest. Claude Code asks whether to trust a folder before its first session there,
 * and never remembers a yes for the home folder, so every session in ~ would stop on that question first.
 */
const val AGENT_HOME = "/root/agent"

/** [command], run in [AGENT_HOME]. */
fun inAgentHome(command: String) = "mkdir -p $AGENT_HOME && cd $AGENT_HOME && $command"

/**
 * Starts [agentBin] with a first prompt; OpenCode takes it as --prompt, the others as an argument.
 * [readOnly], for reading something untrusted: Claude Code starts in plan mode, where it can read but not
 * run commands or change files whatever the user's settings say. The others have no flag for that we can
 * rely on inside proot, and only have the prompt.
 */
fun agentInvocation(
    agentBin: String,
    prompt: String,
    readOnly: Boolean = false,
): String {
    val quoted = shellQuote(prompt)
    return when {
        agentBin == "opencode" -> "$agentBin --prompt $quoted"
        // Its own default model, as the chat leaves it unless one is picked.
        agentBin == "claude" && readOnly -> "$agentBin --permission-mode plan $quoted"
        else -> "$agentBin $quoted"
    }
}

/**
 * A new-app session in ~/apps: the user already said what to build ([description]), so the agent builds it, as a web
 * app the launcher shows as an Android app in its theme unless it's a terminal one, and adds it to the app drawer.
 */
fun newAppCommand(
    agentBin: String,
    description: String,
): String {
    val prompt =
        "Build me this app: \"${description.replace("\"", "'")}\". Follow ~/.claude/skills/pilot-os-apps/SKILL.md: a " +
            "shadcn/ui web app the launcher shows as an Android app in its theme (start it with pilot-new-app), unless it's better in a terminal, with a desktop " +
            "entry so it shows up in my app list. Don't ask me anything while you build; choose sensible defaults. When it " +
            "works, tell me in two lines what you built."
    return "mkdir -p ~/apps && cd ~/apps && ${agentInvocation(agentBin, prompt)}; exec bash"
}

class AgentStore(
    private val proot: Proot,
    /** Called when the set of installed agents changed, so their desktop entries follow. */
    private val onChanged: () -> Unit,
) {
    private val mise get() = File(proot.home, ".local/bin/mise")
    private val shims get() = File(proot.home, ".local/share/mise/shims")

    val states = mutableStateMapOf<String, JobState>()

    /** Shims are symlinks to a guest path (/root/.local/bin/mise), so don't follow them from the host. */
    fun isInstalled(agent: Agent) = Files.exists(File(shims, agent.bin).toPath(), LinkOption.NOFOLLOW_LINKS)

    /** The agent picked in the prompt bar, kept in the guest home where scripts can read it too. */
    private val preferredFile get() = File(proot.launcherConfig, "agent")
    private var preferred by mutableStateOf<String?>(null)

    /** Reads what's on disk; call off the main thread before the UI needs [default]. */
    fun load() {
        preferred = runCatching { preferredFile.readText().trim() }.getOrNull()
        refresh()
        loaded = true
    }

    private var loaded = false

    /**
     * [load] now, if it hasn't run yet: for the chat opened (or an alarm firing) as the launcher starts, which would
     * otherwise take the first agent rather than the one picked. A few small files; fine on the main thread.
     */
    fun loadIfNeeded() {
        if (!loaded) load()
    }

    /** Installed agents in Omarchy's order; re-read from disk after installs and removals. */
    var installed by mutableStateOf<List<Agent>>(emptyList())
        private set

    private fun refresh() {
        installed = AGENTS.filter { isInstalled(it) }
    }

    /** The agent the launcher opens for prompts and widget work: the picked one, else the first installed in Omarchy's order. */
    val default: Agent? get() = installed.firstOrNull { it.bin == preferred } ?: installed.firstOrNull()

    fun choose(agent: Agent) {
        preferred = agent.bin
        runCatching {
            preferredFile.parentFile?.mkdirs()
            preferredFile.writeText(agent.bin + "\n")
        }.onFailure { Log.w("agents", "cannot save the default agent", it) }
    }

    /**
     * The install runs on after its screen closes, which cancels this (the blocking job ignores that), so what
     * mise left is read in finally: a finished install shows up without a restart.
     */
    suspend fun install(agent: Agent): Boolean =
        try {
            run(agent, "installing") { installScript(agent) }
        } finally {
            if (isInstalled(agent)) onInstalled(agent)
        }

    /** Installs [agent] with mise, bootstrapping mise itself if needed. */
    fun installScript(agent: Agent) =
        buildString {
            if (!mise.exists()) append("curl -fsSL https://mise.run | sh && ")
            if (agent.pkg.startsWith("npm:")) append("mise use -g node@lts && ")
            append("mise use -g ${shellQuote(agent.pkg)} && $MISE_CLEANUP")
        }

    /** Call after [installScript] succeeded: makes the agent show up in the drawer. */
    fun onInstalled(agent: Agent) {
        refresh()
        onChanged()
    }

    suspend fun remove(agent: Agent): Boolean =
        try {
            run(agent, "removing") { "mise unuse -g ${shellQuote(agent.pkg)} && $MISE_PRUNE" }
        } finally {
            // Also when its screen closed while mise worked, as with install.
            refresh()
            onChanged()
        }

    /**
     * mise locks its config and its installs while it works, and a second `mise use` at the same time fails on
     * the lock: installs, removals and system updates take this first, one at a time, the others waiting.
     */
    val lock = Mutex()

    /** Drawer entries for the installed agents, with their logos (see [bundledIcons]); each opens in a terminal in [AGENT_HOME]. */
    fun managed(): List<Managed> =
        installed.map { agent ->
            // Terminal entries run through bash -c, so Exec can change directory first.
            Managed.text(File(proot.applications, "agent-${agent.bin}.desktop"), Policy.Owned) {
                "[Desktop Entry]\nType=Application\nName=${agent.name}\nTerminal=true\nExec=${inAgentHome("exec ${agent.bin}")}\nIcon=${bundledIcon("agent-${agent.bin}")}\n"
            }
        } + codexConfig()

    /**
     * Codex starts a shared background server and reads its start time with `ps`; when that fails, Codex
     * refuses to start ("failed to read start time for pid-managed app server", rerun with --no-daemon).
     * Proot kills that server with its window anyway, so don't start it. Codex's sandbox can't run either:
     * before calling bwrap it looks up its socket directory in /proc/self/mountinfo, which is Android's
     * under proot, and fails every command ("cannot establish app-server socket mount isolation"). The
     * bwrap shim drops the sandbox anyway, so full access is what Codex already had. A system layer, so
     * the user's ~/.codex/config.toml stays theirs and can change both.
     */
    private fun codexConfig() =
        if (installed.none { it.bin == "codex" }) {
            emptyList()
        } else {
            listOf(
                Managed.text(File(proot.rootfs, "etc/codex/config.toml"), Policy.Owned) {
                    "# Written by the launcher.\nsandbox_mode = \"danger-full-access\"\n\n[features]\ndaemon_auto_start = false\n"
                },
            )
        }

    /**
     * Marks [AGENT_HOME] and [also] (the folders the launcher starts agents in to make things) trusted in Claude
     * Code's settings, so sessions there start at once; leaves a file it can't read alone.
     */
    fun trustAgentDirs(vararg also: String) {
        File(proot.home, AGENT_HOME.removePrefix("/root/")).mkdirs()
        val config = File(proot.home, ".claude.json")
        runCatching {
            val json = if (config.exists()) JSONObject(config.readText()) else JSONObject()
            val projects = json.optJSONObject("projects") ?: JSONObject().also { json.put("projects", it) }
            val untrusted = (listOf(AGENT_HOME) + also).filterNot { projects.optJSONObject(it)?.optBoolean("hasTrustDialogAccepted") == true }
            if (untrusted.isEmpty()) return
            for (dir in untrusted) (projects.optJSONObject(dir) ?: JSONObject().also { projects.put(dir, it) }).put("hasTrustDialogAccepted", true)
            val tmp = File(proot.home, ".claude.json.pilot-os")
            tmp.writeText(json.toString(2))
            tmp.renameTo(config)
        }.onFailure { Log.w("agents", "cannot mark the agents' folders trusted for Claude Code", it) }
    }

    private suspend fun run(
        agent: Agent,
        action: String,
        script: () -> String,
    ): Boolean {
        val waiting = JobState.Working("waiting", emptyList())
        states[agent.bin] = waiting
        return try {
            lock.withLock {
                withContext(Dispatchers.IO) {
                    states[agent.bin] = JobState.Working(action, emptyList())
                    // The script is made once it's this job's turn: the one before may have installed mise.
                    val (ok, tail) = proot.runJob(script()) { states[agent.bin] = JobState.Working(action, it) }
                    Log.i("agents", "$action ${agent.bin}: ${if (ok) "ok" else "failed"}")
                    states[agent.bin] = if (ok) JobState.Idle else JobState.Failed(tail.toList())
                    ok
                }
            }
        } catch (e: CancellationException) {
            // Its screen closed before its turn: the row isn't left "waiting…", which also blocks installing it again.
            if (states[agent.bin] === waiting) states.remove(agent.bin)
            throw e
        }
    }
}
