package dev.omalauncher.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.omalauncher.BuildConfig
import dev.omalauncher.Runtime
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.inAgentHome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Settings › assistants and search, as a Google settings page: your assistant first (the one search, the chat and
 * making widgets and apps use), with its account; then the other assistants to add or remove; then what Enter in
 * search does. Assistants are coding agents (Claude Code, OpenCode, Codex, ...) installed in Linux.
 */
@Composable
fun AgentsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onOpen: (Agent) -> Unit,
) {
    val store = runtime.agents
    val scope = rememberCoroutineScope()
    val linuxState by runtime.bootstrap.state.collectAsState()
    val linux = linuxState == LinuxState.Installed
    val assistant = store.default.takeIf { linux }
    // The assistant whose options sheet is open.
    var options by remember { mutableStateOf<Agent?>(null) }
    // Named as the settings row that opens it.
    OverlayPanel("assistants and search", onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Spacer(Modifier.height(4.dp))
            AssistantCard(runtime, assistant, linux, onOpen = { assistant?.let(onOpen) }, onOptions = { options = assistant })

            val others = AGENTS.filter { it.bin != assistant?.bin }
            Group(
                if (assistant == null) "assistants" else "other assistants",
                *others.map { agent ->
                    @Composable {
                        AgentRow(
                            agent = agent,
                            linux = linux,
                            installed = linux && agent in store.installed,
                            state = store.states[agent.bin] ?: JobState.Idle,
                            onInstall = { scope.launch { store.install(agent) } },
                            onOptions = { options = agent },
                        )
                    }
                }.toTypedArray(),
            )
            Note("They install in Linux. Signing in opens your browser; paste keys with the keyboard's clipboard.")

            // What Enter in search does: ask the assistant, or search the web in the default browser.
            val engine = LauncherStyle.searchEngine
            val ask =
                assistant?.let { a ->
                    @Composable {
                        RadioRow("ask ${a.name}", if (a.bin in CHAT_AGENTS) "answers in the chat" else "answers in a terminal", engine == null) {
                            runtime.themes.setSearchEngine(null)
                        }
                    }
                }
            val engines = SearchEngine.entries.map { e -> @Composable { RadioRow(e.label, null, e == engine) { runtime.themes.setSearchEngine(e) } } }
            Group("search", *(listOfNotNull<@Composable () -> Unit>(ask) + engines).toTypedArray())
            Note("Where Enter in search goes.")
            // The apps by the bar that search what's typed, at most MAX_IN_APP_SEARCH: once that many are on, the rest wait.
            val choices = inAppSearchChoices(runtime)
            if (choices.isNotEmpty()) {
                val on = inAppSearches(runtime).map { it.first.pkg }
                Group(
                    "search in apps",
                    *choices.map { (search, app) ->
                        @Composable {
                            SwitchRow(Icons.Search, app.label, search.pkg in on) { checked ->
                                if (!checked || on.size < MAX_IN_APP_SEARCH) runtime.themes.setInAppSearch(if (checked) on + search.pkg else on - search.pkg)
                            }
                        }
                    }.toTypedArray(),
                )
                Note("Up to $MAX_IN_APP_SEARCH, by the search bar.")
            }
        }
    }
    options?.let { agent ->
        TileSheet(agent.name, agent.description, onDismiss = { options = null }) {
            if (agent.bin != assistant?.bin) {
                SheetRow(Icons.Check, "make it your assistant") {
                    options = null
                    store.choose(agent)
                }
            }
            SheetRow(Icons.Terminal, "open in a terminal") {
                options = null
                onOpen(agent)
            }
            SheetRow(Icons.Delete, "remove", Palette.red) {
                options = null
                scope.launch { store.remove(agent) }
            }
        }
    }
}

/**
 * The assistant in use, large: who it is, whether it's signed in (Claude Code and Codex say; the others sign in
 * when they're first opened), what it does, and the one thing to do next. Without one, the way to get one.
 */
@Composable
private fun AssistantCard(
    runtime: Runtime,
    agent: Agent?,
    linux: Boolean,
    onOpen: () -> Unit,
    onOptions: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().clip(LauncherStyle.shape(28.dp)).background(Palette.surface).padding(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(Palette.tonal), contentAlignment = Alignment.Center) {
                Image(Icons.Agent, null, Modifier.size(28.dp), colorFilter = ColorFilter.tint(Palette.foreground))
            }
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                BasicText(
                    agent?.name ?: "No assistant yet",
                    style = Mono.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                BasicText(
                    agent?.description ?: if (linux) "Add one below" else "Assistants run in Linux",
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    maxLines = 2,
                )
            }
            if (agent != null) IconButton(Icons.More, "more options", Modifier, onClick = onOptions)
        }
        val does = if (BuildConfig.FULL_CONTROL) "answers what you ask, makes widgets and apps, and can use your phone for you" else "answers what you ask and makes widgets and apps for you"
        BasicText(
            when {
                agent != null -> sentenceCase(does) + "."
                linux -> "An assistant ${does}. Install one below."
                else -> "Set up Linux to get an assistant that ${does}."
            },
            Modifier.padding(top = 16.dp),
            style = Mono.copy(color = Palette.muted, lineHeight = 20.sp),
        )
        when {
            agent != null -> AssistantStatus(runtime, agent, onOpen)
            // The Linux page opens over home, with the agents to install alongside.
            !linux -> {
                Spacer(Modifier.height(16.dp))
                PrimaryButton("set up Linux") { runtime.linuxWanted = true }
            }
        }
    }
}

/** The assistant's account and job, and its main action: sign in when it isn't, else open it. */
@Composable
private fun AssistantStatus(
    runtime: Runtime,
    agent: Agent,
    onOpen: () -> Unit,
) {
    val state = runtime.agents.states[agent.bin] ?: JobState.Idle
    val chat = agent.bin in CHAT_AGENTS
    // Checked again on coming back (from signing in in the terminal), but not on the resume a new observer gets at once.
    var checks by remember { mutableIntStateOf(0) }
    var away by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { away = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (away) {
            away = false
            checks++
        }
    }
    // Signed in, and as whom; null while the first check runs (and for the other agents, which aren't checked).
    val account by produceState<Pair<Boolean, String>?>(null, agent.bin, checks) {
        if (chat) value = withContext(Dispatchers.IO) { signInStatus(runtime, agent) }
    }
    val signedOut = chat && account?.first == false
    val (status, color) =
        when {
            state is JobState.Working -> sentenceCase("${state.action}…") to Palette.muted
            !chat -> "Ready · signs in the first time you open it" to Palette.green
            account == null -> "Checking your account…" to Palette.muted
            signedOut -> "Not signed in" to Palette.muted
            else -> listOf("Signed in", account?.second.orEmpty()).filter { it.isNotBlank() }.joinToString(" · ") to Palette.green
        }
    BasicText(status, Modifier.padding(top = 12.dp), style = Mono.copy(color = color, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))
    JobLog(state)
    if (state is JobState.Working) return
    Spacer(Modifier.height(16.dp))
    if (signedOut) {
        // In a terminal: the browser sign-in may hand back a code to paste there.
        val command = if (agent.bin == "claude") "claude auth login" else "${agent.bin} login"
        PrimaryButton("sign in to ${agent.name}") { runtime.terminal(inAgentHome("$command; exec bash"), agent.name, agent) }
    } else if (agent.bin in CHAT_AGENTS && runtime.chatAgent().bin == agent.bin) {
        // The chat is where an assistant the launcher can talk to is used; its terminal is in the ⋮ sheet.
        PrimaryButton("open the chat") { runtime.openChat() }
    } else {
        ActionButton("open in a terminal", Palette.accent, onOpen)
    }
}

/** Whether [agent] (Claude Code or Codex) is signed in, and the account's email or plan; from its own status command. Blocking. */
private fun signInStatus(
    runtime: Runtime,
    agent: Agent,
): Pair<Boolean, String> {
    if (agent.bin == "claude") {
        val out = guestOutput(runtime, "claude auth status --json")
        // Warnings may come before the JSON.
        val json = runCatching { JSONObject(out.substring(out.indexOf('{'), out.lastIndexOf('}') + 1)) }.getOrNull()
        val who = listOf("email", "emailAddress").mapNotNull { k -> json?.optString(k)?.takeIf { it.isNotBlank() && it != "null" } }.firstOrNull()
        return (json?.optBoolean("loggedIn") == true) to who.orEmpty()
    }
    // Codex says it in words: "Logged in using ChatGPT", or "Not logged in".
    val line = guestOutput(runtime, "${agent.bin} login status 2>&1").lineSequence().map { it.trim() }.firstOrNull { it.startsWith("Logged in") }
    return (line != null) to line?.removePrefix("Logged in")?.trim()?.removePrefix("using ")?.trim().orEmpty()
}

/** An assistant that isn't the one in use: what it is, and installing it, or its options once installed. */
@Composable
private fun AgentRow(
    agent: Agent,
    linux: Boolean,
    installed: Boolean,
    state: JobState,
    onInstall: () -> Unit,
    onOptions: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = installed && state !is JobState.Working, onClick = onOptions)
            .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            RowIcon(Icons.Agent)
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                BasicText(agent.name, style = Mono.copy(fontSize = TextSize.Item))
                BasicText(
                    if (installed) "Installed · ${agent.description}" else agent.description,
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                state is JobState.Working -> BasicText(sentenceCase("${state.action}…"), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                installed -> Image(Icons.Forward, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Palette.muted))
                // Without Linux there's nowhere to install it: the card above offers to set it up.
                !linux -> BasicText("Needs Linux", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                else -> ActionButton("install", Palette.accent, onInstall)
            }
        }
        JobLog(state)
    }
}

/** One choice of a radio list, as settings' choice sheets: a radio dot, filled on the current one. */
@Composable
private fun RadioRow(
    title: String,
    subtitle: String?,
    current: Boolean,
    onPick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onPick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(22.dp).clip(CircleShape).border(2.dp, if (current) Palette.accent else Palette.muted, CircleShape), contentAlignment = Alignment.Center) {
            if (current) Box(Modifier.size(11.dp).clip(CircleShape).background(Palette.accent))
        }
        Column(Modifier.padding(start = 22.dp)) {
            BasicText(sentenceCase(title), style = Mono.copy(fontSize = TextSize.Item, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal))
            if (subtitle != null) BasicText(sentenceCase(subtitle), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
    }
}

/** A muted line under a section's card. */
@Composable
private fun Note(text: String) =
    BasicText(text, Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
