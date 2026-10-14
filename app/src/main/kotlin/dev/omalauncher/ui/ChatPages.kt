package dev.omalauncher.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.omalauncher.Runtime
import dev.omalauncher.linux.inAgentHome
import dev.omalauncher.linux.shellQuote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * What a guest command prints, both streams; blocking, so off the main thread. Empty if it can't run. One that hangs (a
 * status check waiting on the network) is stopped after a minute, so it can't hold this thread and a proot for good.
 */
internal fun guestOutput(
    runtime: Runtime,
    command: String,
): String =
    runCatching {
        val p = runtime.proot.process(command).redirectErrorStream(true).start()
        p.outputStream.close()
        // destroy(), not destroyForcibly(): a SIGKILLed proot leaves its guest processes running (Proot.killAll).
        thread(isDaemon = true, name = "guest-timeout") { if (!p.waitFor(60, TimeUnit.SECONDS)) p.destroy() }
        p.inputStream.bufferedReader().readText().also { p.waitFor() }
    }.getOrDefault("")

/** The agents whose sign-in the launcher can check ([signInStatus]); the others sign in from their own screen. */
internal val SIGN_IN_CHECKED = setOf("claude", "codex", "opencode")

/**
 * Whether agent [bin] is signed in, and its account's email and plan, from its own status command; null for one
 * without such a command (not in [SIGN_IN_CHECKED]). Blocking.
 */
internal fun signInStatus(
    runtime: Runtime,
    bin: String,
): Pair<Boolean, List<String>>? =
    when (bin) {
        "claude" -> {
            val out = guestOutput(runtime, "claude auth status --json")
            // Warnings may come before the JSON.
            val json = runCatching { JSONObject(out.substring(out.indexOf('{'), out.lastIndexOf('}') + 1)) }.getOrNull()
            (json?.optBoolean("loggedIn") == true) to
                listOf("email", "emailAddress", "subscriptionType").mapNotNull { k -> json?.optString(k)?.takeIf { it.isNotBlank() && it != "null" } }.distinct()
        }
        // Pilot OS's own agent (OpenCode) runs on the user's API keys, or on its free models without one: "2 credentials".
        "opencode" -> {
            val keys = Regex("(\\d+) credentials?").find(guestOutput(runtime, inAgentHome("opencode auth list")))?.groupValues?.get(1)?.toIntOrNull() ?: 0
            (keys > 0) to listOf(if (keys > 0) "$keys API key" + (if (keys == 1) "" else "s") else "free models")
        }
        // Codex says it in words: "Logged in using ChatGPT", or "Not logged in".
        "codex" -> {
            val line = guestOutput(runtime, "codex login status 2>&1").lineSequence().map { it.trim() }.firstOrNull { it.startsWith("Logged in") }
            (line != null) to listOfNotNull(line?.removePrefix("Logged in")?.trim()?.removePrefix("using ")?.trim()?.ifEmpty { null })
        }
        else -> null
    }

/** The name on the agent's account (Claude Code keeps it in ~/.claude.json), for greeting the user. Blocking. */
internal fun accountName(runtime: Runtime): String? =
    runCatching {
        val account = claudeAccount(runtime)
        // An account named after its email ("myaitrainer" for myaitrainer@…) has no name to greet the user by.
        listOf("displayName", "fullName").mapNotNull { account?.optString(it)?.takeIf { n -> n.isNotBlank() && !n.equals(emailHandle(account), ignoreCase = true) } }.firstOrNull()
    }.getOrNull()

/** The start of the Claude account's email ("myaitrainer"), which an account without a name shows as its name. */
internal fun accountHandle(runtime: Runtime): String? = runCatching { emailHandle(claudeAccount(runtime)) }.getOrNull()

private fun claudeAccount(runtime: Runtime) = JSONObject(java.io.File(runtime.proot.home, ".claude.json").readText()).optJSONObject("oauthAccount")

private fun emailHandle(account: JSONObject?) = account?.optString("emailAddress")?.substringBefore('@')?.takeIf { it.isNotBlank() }

/**
 * Who the agent talks to, on one card: the user's name (their own, or else their account's) with the account's email
 * and plan, a tap to change the name, and signing in or out. Signing in happens in a terminal, since the browser
 * sign-in may hand back a code to paste; signing out asks first.
 */
@Composable
internal fun YouGroup(
    runtime: Runtime,
    session: AgentSession,
    onTerminal: () -> Unit,
    /** Pilot OS's own agent's API keys page. */
    onKeys: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    // Signed in, and the account's email and plan; null until checked, and for an agent that can't say.
    var status by remember { mutableStateOf<Pair<Boolean, List<String>>?>(null) }
    var checked by remember { mutableStateOf(false) }
    var asked by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val bin = session.agent.bin
    LaunchedEffect(asked) {
        status = withContext(Dispatchers.IO) { signInStatus(runtime, bin) }
        checked = true
        // A name taken from the account before it knew better (its email's start) goes, so the chat greets plainly.
        withContext(Dispatchers.IO) { accountHandle(runtime) }?.takeIf { it.equals(runtime.userName, ignoreCase = true) }?.let { runtime.userName("") }
        if (runtime.userName.isBlank()) withContext(Dispatchers.IO) { accountName(runtime) }?.let(runtime::userName)
    }
    val signedIn = status?.first == true
    // Nothing while it's being checked, or for an agent that can't say.
    val apiKeys = bin == "opencode"
    val account = if (signedIn || apiKeys) status?.second.orEmpty().joinToString(" · ") else if (status != null) "not signed in" else ""
    Group(
        "you",
        { Profile(runtime.userName, account) { renaming = true } },
        {
            when {
                !checked -> StateRow(Icons.Agent, "checking your account…", "")
                // Its keys are added on a page of their own: pick the provider, paste the key.
                apiKeys -> NavRow(Icons.Agent, "API keys", if (signedIn) "add another, or change one" else "use your own key from any AI provider; the free models work without one", onClick = onKeys)
                signedIn -> NavRow(Icons.Close, "sign out", "of your account on this phone") { confirm = true }
                else ->
                    NavRow(Icons.Agent, "sign in", "to your account, in the browser") {
                        signIn(runtime, session)
                        onTerminal()
                    }
            }
        },
    )
    // The launcher's own dialogs (FileDialogs.kt); blank gives the account's name back.
    if (renaming) {
        TextDialog("Your name", runtime.userName, "save", hint = "What should $ASSISTANT call you?", allowBlank = true, onDismiss = { renaming = false }) {
            runtime.userName(it.take(40))
            renaming = false
        }
    }
    if (confirm) {
        ConfirmDialog("Sign out?", "The chat stops working until you sign in again.", "sign out", onDismiss = { confirm = false }) {
            confirm = false
            session.close()
            scope.launch {
                withContext(Dispatchers.IO) { guestOutput(runtime, if (session.isClaude) "$bin auth logout" else "$bin logout") }
                asked++
            }
        }
    }
}

/** Signs the agent in, in a terminal: the browser sign-in may hand back a code to paste there. */
internal fun signIn(
    runtime: Runtime,
    session: AgentSession,
) {
    session.close()
    runtime.terminal(inAgentHome("${session.signInCommand}; exec bash"), session.agent.name, session.agent)
}

/** The user as a profile row: their initial in a circle, their name, and [detail] under it. */
@Composable
private fun Profile(
    name: String,
    detail: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Initial(name, 48.dp, Modifier.padding(end = 14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(name.ifBlank { "Add your name" }, style = Mono.copy(fontSize = TextSize.Large, fontWeight = FontWeight.SemiBold))
            if (detail.isNotBlank()) BasicText(detail, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        BasicText("Edit", style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))
    }
}

/** The user's initial in an accent circle, as Google's apps show the account. */
@Composable
internal fun Initial(
    name: String,
    size: Dp,
    modifier: Modifier = Modifier,
) = Box(modifier.size(size).clip(CircleShape).background(Palette.accent), contentAlignment = Alignment.Center) {
    BasicText(name.firstOrNull()?.uppercase() ?: "?", style = Mono.copy(color = Palette.background, fontSize = TextSize.Large, fontWeight = FontWeight.Bold))
}

/**
 * The agent's connectors (MCP servers: Notion, Linear, Slack…): the connected ones, the ones waiting for a sign-in (in
 * the agent's own command, in a terminal, as its sign-in can't run in the chat), and ways to add more. One added here
 * goes to every agent that has connectors ([setConnector]), so switching agents keeps them; each signs in on its own.
 * With Claude, claude.ai's connectors too (Gmail, Google Calendar…), which come with the account.
 */
@Composable
internal fun ConnectorsPage(
    runtime: Runtime,
    session: AgentSession,
    onTerminal: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    var all by remember { mutableStateOf(false) }
    var changes by remember { mutableIntStateOf(0) }
    LaunchedEffect(session) { session.refreshConnectors() }
    // The user's own, which can be taken out here; the agent's others (claude.ai's) are managed where they come from.
    val mine by produceState(emptyMap<String, String>(), changes) { value = withContext(Dispatchers.IO) { sharedConnectors(runtime) } }
    val list = session.connectors
    val connected = list.orEmpty().filter { it.status == "connected" }
    val waiting = list.orEmpty().filter { it.status == "needs-auth" }
    val broken = list.orEmpty().filter { it.status == "failed" }
    val bin = session.agent.bin
    val agents = runtime.agents.installed.map { it.bin }.filter { it in CONNECTOR_AGENTS }

    fun signIn(name: String) {
        session.close()
        runtime.terminal(inAgentHome("exec " + connectorSignIn(bin, name)), session.agent.name, session.agent)
        onTerminal()
    }

    /** [name] at [url] into every agent, or out of them all; a running agent only sees the change when it starts again. */
    fun change(
        name: String,
        url: String?,
    ) = scope.launch {
        withContext(Dispatchers.IO) { setConnector(runtime, agents, name, url) }
        changes++
        session.close()
        session.refreshConnectors()
    }
    Group(
        "connected",
        *(
            if (list == null) {
                listOf<@Composable () -> Unit>({ StateRow(Icons.Refresh, "checking…", "asking what it's connected to") })
            } else if (connected.isEmpty()) {
                listOf<@Composable () -> Unit>({ StateRow(Icons.Globe, "nothing yet", "add Notion, Linear and more below") })
            } else {
                connected.map { c ->
                    @Composable {
                        if (c.name in mine) NavRow(Icons.Check, c.label, "connected · tap to remove") { removing = c.name } else StateRow(Icons.Check, c.label, "connected")
                    }
                }
            }
        ).toTypedArray(),
    )
    Group(
        "add",
        *listOfNotNull<@Composable () -> Unit>(
            if (session.isClaude) {
                {
                    NavRow(Icons.Globe, "Gmail, Google Calendar, Drive and more", "connect them on claude.ai with your account; new chats can use them") {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/settings/connectors")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                }
            } else {
                null
            },
            { NavRow(Icons.Plus, "add by URL", "any connector (MCP server) with a web address, for every agent") { adding = true } },
        ).toTypedArray(),
    )
    if (waiting.isNotEmpty() || broken.isNotEmpty()) {
        val shown = (waiting + broken).let { if (all) it else it.take(6) }
        Group(
            "waiting for you",
            *(
                shown.map { c ->
                    @Composable { NavRow(Icons.Agent, c.label, if (c.status == "failed") "couldn't connect · tap to look" else "tap to sign in") { signIn(c.name) } }
                } + if (!all && waiting.size + broken.size > shown.size) listOf<@Composable () -> Unit>({ NavRow(Icons.More, "show all ${waiting.size + broken.size}", "${waiting.size + broken.size - shown.size} more waiting") { all = true } }) else emptyList()
            ).toTypedArray(),
        )
    }
    BasicText(
        if (session.isClaude) {
            "Sign-ins open the connector menu (/mcp) in a terminal: pick the connector, then Authenticate. Each agent signs in on its own."
        } else {
            "A sign-in opens in the browser from a terminal. Each agent signs in on its own."
        },
        Modifier.padding(start = 4.dp, top = 12.dp, end = 4.dp),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
    )
    if (adding) {
        AddConnector(
            onAdd = { name, url ->
                adding = false
                change(name, url)
            },
            onDismiss = { adding = false },
        )
    }
    removing?.let { name ->
        ConfirmDialog("Remove $name?", "It goes from every agent. Add it again by its address.", "remove", onDismiss = { removing = null }) {
            removing = null
            change(name, null)
        }
    }
}

@Composable
private fun AddConnector(
    onAdd: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    val ready = name.isNotBlank() && url.startsWith("http")
    ChatDialog(
        "Add a connector",
        onDismiss,
        buttons = {
            TextButton("cancel", Palette.muted, Modifier.weight(1f), onDismiss)
            TextButton("add", if (ready) Palette.accent else Palette.muted, Modifier.weight(1f)) { if (ready) onAdd(name, url) }
        },
    ) {
        Field(name, { name = it.filter { c -> c.isLetterOrDigit() || c == '-' || c == '_' }.trimStart('-') }, "Name, for example notion")
        Field(url, { url = it.trim() }, "Address, for example https://mcp.notion.com/mcp")
    }
}

/** A framed field to type into, [hint] in it while empty: one line, or [minLines] to [maxLines] that wrap. */
@Composable
internal fun Field(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    minLines: Int = 1,
    maxLines: Int = 1,
) = BasicTextField(
    value = value,
    onValueChange = onChange,
    modifier = Modifier.fillMaxWidth().frame(1.dp, Palette.border, Palette.surface, radius = 16.dp).padding(14.dp),
    singleLine = maxLines == 1,
    minLines = minLines,
    maxLines = maxLines,
    textStyle = Mono.copy(fontSize = TextSize.Item, color = Palette.foreground),
    cursorBrush = SolidColor(Palette.accent),
    decorationBox = { inner ->
        if (value.isEmpty()) BasicText(hint, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Item))
        inner()
    },
)

/**
 * A small form over the chat, drawn as the launcher's other dialogs (FileDialogs.kt): a floating card, its heading
 * centered, [content], then [buttons] sharing the width, Cancel first and the action last.
 */
@Composable
internal fun ChatDialog(
    title: String,
    onDismiss: () -> Unit,
    buttons: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = Dialog(onDismissRequest = onDismiss) {
    Column(
        Modifier
            .entrance()
            .fillMaxWidth()
            .shadow(16.dp, LauncherStyle.shape(28.dp))
            .clip(LauncherStyle.shape(28.dp))
            .background(Palette.popover)
            .padding(horizontal = 22.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BasicText(sentenceCase(title), Modifier.fillMaxWidth(), style = Mono.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center))
        content()
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), content = buttons)
    }
}

/** A row that only tells something (a state, a thing that's connected): [NavRow]'s look without its chevron or a tap. */
@Composable
internal fun StateRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
) = Row(
    Modifier.fillMaxWidth().padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RowIcon(icon)
    Column(Modifier.weight(1f)) {
        BasicText(sentenceCase(title), style = Mono.copy(fontSize = TextSize.Item))
        if (subtitle.isNotEmpty()) BasicText(sentenceCase(subtitle), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}
