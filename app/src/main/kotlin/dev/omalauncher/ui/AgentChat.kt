package dev.omalauncher.ui

import android.content.Intent

import androidx.compose.ui.graphics.drawOutline
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.SizeTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import android.Manifest
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.SystemClock
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.BuildConfig
import dev.omalauncher.Runtime
import dev.omalauncher.linux.AndroidBridge
import dev.omalauncher.linux.inAgentHome
import dev.omalauncher.linux.openAccessibilitySettings
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.ScheduledAsk
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * The chat with the agent, part of the bar's card as the app list is: the conversation comes up out of it with the
 * list's motion, over the list's shade, and its own line to type into takes the field's place on the card, the glance
 * folding away above it as it opens. A drag down on its handle (or past the conversation's start), a tap beside it or
 * Back sends it back into the bar. It shows the user's lines, the agent's replies as formatted text, a quiet line per
 * tool it runs, its phone actions set apart, and its questions as tappable options. While it works, what it's doing and
 * for how long sit above the bar, with a game to play in the meantime. Closing it keeps the session running.
 */
@Composable
fun AgentChatScreen(
    runtime: Runtime,
    session: AgentSession,
    onDismiss: () -> Unit,
    /** Another agent picked to chat with: the chat goes on with that one. */
    onSwitch: (dev.omalauncher.linux.Agent) -> Unit,
    /** The agents screen, to install another. */
    onAgents: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // Closed, it stops reading aloud: the user has moved on. (Over another app it stays open, and goes on reading.)
    DisposableEffect(session) { onDispose { Voice.stop() } }
    // How far it has come out of the bar, 0 to 1, on the app list's springs.
    val shown = remember { Animatable(0f) }
    var cardHeight by remember { mutableFloatStateOf(1f) }
    // Once it's laid out and drawn (a long chat takes a moment to build), so it comes up from the bar rather than
    // first showing part of the way up; never waiting long.
    LaunchedEffect(Unit) {
        withTimeoutOrNull(RISE_WAIT_MS) {
            snapshotFlow { cardHeight > 1f }.first { it }
            withFrameNanos { }
        }
        shown.animateTo(1f, BarRise.open())
    }
    // Felt as the agent finishes, or stops to ask something.
    val haptics = rememberHaptics()
    var wasBusy by remember { mutableStateOf(session.thinking) }
    LaunchedEffect(session.thinking, session.ask) {
        if (wasBusy && !session.thinking) if (session.ask != null) haptics.tick() else haptics.confirm()
        wasBusy = session.thinking
    }

    fun close(velocity: Float = 0f) =
        scope.launch {
            shown.animateTo(0f, BarRise.close(), initialVelocity = velocity)
            onDismiss()
        }

    // Undispatched: the chat moves in the same frame as the finger, not one behind it.
    fun dragBy(dy: Float) = scope.launch(start = CoroutineStart.UNDISPATCHED) { shown.snapTo((shown.value - dy / cardHeight).coerceIn(0f, 1f)) }

    // Let go of: a fling goes its way; slower, back into the bar past a quarter of the way down, else back up.
    fun settle(velocity: Float) {
        val down = if (velocity > 1000f || velocity < -1000f) velocity > 0f else shown.value < 0.75f
        if (down) close(-velocity / cardHeight) else scope.launch { shown.animateTo(1f, BarRise.open(), initialVelocity = -velocity / cardHeight) }
    }
    // Pulling down past the start of the chat takes it down, as the app list does past its end.
    val pullToClose =
        remember {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    // Partway down and pushed back up: up again before scrolling the chat.
                    if (source != NestedScrollSource.UserInput || available.y >= 0f || shown.value >= 1f) return Offset.Zero
                    dragBy(available.y)
                    return Offset(0f, available.y)
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                    dragBy(available.y)
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (shown.value >= 1f) return Velocity.Zero
                    settle(available.y)
                    return available
                }
            }
        }

    val list = rememberLazyListState()
    var game by remember { mutableStateOf<String?>(null) }
    // The chat's pages open over it, the last on top: "settings", "scheduled", "history", "memory" or "connectors".
    val pages = remember { mutableStateListOf<String>() }
    // The chat's menu, a sheet as the launcher's own menus are; and the agents to chat with, another.
    var menu by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    // The scheduled task being edited (NEW_TASK for a new one), from its page, the strip or a suggestion.
    var editing by remember { mutableStateOf<Scheduled?>(null) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val input = remember { FocusRequester() }

    // A page from the menu or a command opens on its own; settings' pages go on top of it, so Back returns there.
    fun open(page: String) {
        focus.clearFocus()
        menu = false
        pages.clear()
        pages += page
    }
    BackHandler(enabled = pages.isNotEmpty()) { pages.removeAt(pages.lastIndex) }
    // Back, with nothing over it, sends it down into the bar.
    BackHandler(enabled = pages.isEmpty() && !menu && editing == null) { close() }
    // On screen only while the launcher is in front: the agent may have opened another app.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(session, lifecycle) {
        val observer =
            LifecycleEventObserver { _, _ ->
                session.watched = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                // Back from signing in in a terminal: the banner goes once the agent says it's signed in.
                if (session.watched) session.checkSignIn()
            }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.watched = false
        }
    }
    val working = session.thinking && session.ask == null
    // Claude Code starts while the user types, not after they send.
    LaunchedEffect(session) {
        session.warm()
        // A name taken from the account's email ("myaitrainer") isn't one to greet by.
        withContext(Dispatchers.IO) { accountHandle(runtime) }?.takeIf { it.equals(runtime.userName, ignoreCase = true) }?.let { runtime.userName("") }
    }
    // Greets the user by their account's name until they give their own.
    LaunchedEffect(Unit) { if (runtime.userName.isBlank()) withContext(Dispatchers.IO) { accountName(runtime) }?.let(runtime::userName) }
    // Opened to type (the glance card), or with words waiting (an event to add, something shared), it's ready to type on.
    LaunchedEffect(session) {
        if (session.typeOnOpen || session.draft.isNotBlank()) {
            session.typeOnOpen = false
            runCatching { input.requestFocus() }
            keyboard?.show()
        }
    }
    // Newest at the bottom: the list is laid out from there, so it stays in view as the space above the bar changes.
    // Follows new lines only while the newest is in view (or the user just wrote), so scrolling back to read stays put.
    // Watched rather than read here, as are the two below, so a reply streaming in doesn't recompose the whole screen.
    LaunchedEffect(session) {
        snapshotFlow { Triple(session.entries.size, session.ask, session.entries.lastOrNull()) }.collectLatest {
            if (list.firstVisibleItemIndex <= 1 || session.entries.lastOrNull() is ChatEntry.User) list.animateScrollToItem(0)
        }
    }
    val empty by remember(session) { derivedStateOf { session.entries.isEmpty() } }
    val longChat by remember(session) { derivedStateOf { session.contextTokens > session.contextWindow * 0.6 } }
    val border = Palette.border
    // The glance stays on the bar's card until the chat comes up and is back as it goes down, as with the app list.
    val glance by remember { derivedStateOf { shown.value < 0.35f && !(shown.isRunning && shown.targetValue >= 1f) } }

    Box(Modifier.fillMaxSize()) {
        // The app list's shade, deepening as the chat comes up; a tap on it sends the chat back down.
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) }
                .background(Palette.background.copy(alpha = LauncherStyle.drawerTransparency.alpha))
                .pointerInput(Unit) { detectTapGestures { close() } },
        )
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            // The conversation, on the bar's card grown upward: its outline open at the bottom, where the bar goes on.
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = EdgeGap, end = EdgeGap, top = 20.dp)
                    .onSizeChanged { cardHeight = it.height.toFloat().coerceAtLeast(1f) }
                    .riseFromBar { shown.value }
                    .clip(PanelShape)
                    .drawWithContent {
                        drawContent()
                        drawPath(openOutline(size, BarCorner.toPx(), 1.dp.toPx(), openTop = false), border, style = Stroke(1.dp.toPx()))
                    }
                    // Taps on the chat don't reach the shade behind it.
                    .pointerInput(Unit) { detectTapGestures { } },
            ) {
                // The blur under where it comes to rest, sliding up with it: not blurred again every frame of the way.
                Glass(drift = { Offset(0f, ((1f - shown.value.coerceIn(0f, 1f)) * cardHeight).roundToInt().toFloat()) })
                Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                    // The handle and the title, as the app list has them: a drag on them takes the chat down.
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .draggable(rememberDraggableState { dragBy(it) }, Orientation.Vertical, onDragStopped = { settle(it) }),
                    ) {
                        Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Palette.muted))
                        Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            // The user's own name at the top, as Google's apps greet; under it, the agent that answers, a tap away from another.
                            Column(Modifier.weight(1f)) {
                                val first = runtime.userName.trim().substringBefore(' ')
                                BasicText(if (first.isEmpty()) "Hi" else "Hi, $first", style = Mono.copy(fontSize = 24.sp, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(
                                    Modifier.clip(CircleShape).clickable(onClickLabel = "Pick the agent it runs on") { picking = true }.padding(end = 6.dp, top = 2.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    BasicText(session.agent.name, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1)
                                    Image(Icons.Chevron, null, Modifier.padding(start = 2.dp).size(14.dp).graphicsLayer { rotationZ = 180f }, colorFilter = ColorFilter.tint(Palette.muted))
                                }
                            }
                            IconButton(Icons.NewChat, "new chat", Modifier.size(48.dp), tint = if (empty) Palette.muted else Palette.foreground) {
                                if (session.entries.isNotEmpty()) session.clear()
                            }
                            IconButton(Icons.More, "more", Modifier.size(48.dp)) {
                                focus.clearFocus()
                                menu = true
                            }
                        }
                    }
                    ScheduledStrip(session, onEdit = { editing = it }, onAll = { open("scheduled") })
                    Box(Modifier.fillMaxWidth().weight(1f).fadeTop(12.dp)) {
                        if (empty && !working && session.ask == null) {
                            Greeting(
                                // Scrolls when the keyboard leaves little room; pulling it down takes the chat down, as the messages do.
                                Modifier.fillMaxSize().nestedScroll(pullToClose).verticalScroll(rememberScrollState()),
                                onStart = { starter ->
                                    session.draft = starter
                                    // Not there while the bar is in its voice view.
                                    runCatching { input.requestFocus() }
                                    keyboard?.show()
                                },
                                onSchedule = { editing = NEW_TASK },
                            )
                        } else {
                            LazyColumn(
                                state = list,
                                modifier = Modifier.fillMaxSize().nestedScroll(pullToClose),
                                reverseLayout = true,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
                            ) {
                                session.ask?.let { ask -> item(key = "ask") { AskView(ask) { session.answer(it) } } }
                                // A new message fades and slides into place rather than appearing.
                                items(session.entries.asReversed(), key = { it.id }) {
                                    Box(Modifier.animateItem(placementSpec = Motion.spatial())) { if (it is ChatEntry.Made) MadeCard(runtime, it, onDismiss) else Entry(it, actions = !(working && it === session.entries.lastOrNull())) }
                                }
                            }
                        }
                        // While the agent uses the phone, a banner says what it's doing, so it's never a mystery.
                        session.phoneAction?.let { p ->
                            Row(
                                Modifier.align(Alignment.TopCenter).padding(top = 4.dp).clip(CircleShape).background(Palette.surface).padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Image(Icons.Phone, null, Modifier.padding(end = 8.dp).size(16.dp), colorFilter = ColorFilter.tint(Palette.accent))
                                BasicText("Using your phone · ${p.action}", style = Mono.copy(fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    AnimatedVisibility(working, enter = expandVertically(Motion.spatial()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.fade())) { Working(session) }
                    // Signed out, or the sign-in expired: one tap to sign in again.
                    if (session.needsSignIn && !working) {
                        Banner("Sign in to keep chatting") {
                            TextButton("sign in", Palette.accent) {
                                signIn(runtime, session)
                                onDismiss()
                            }
                        }
                    }
                    // A long conversation makes answers slower and less sharp: say so, with the two ways out.
                    if ((session.isClaude || session.isAcp) && !working && session.ask == null && longChat) LongChat(session)
                    // The games while it works; one that's open stays, after the reply too, until it's closed.
                    AnimatedVisibility(working || game != null, enter = expandVertically(Motion.spatial()) + fadeIn(Motion.fade()), exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.fade())) {
                        Games(game, onGame = { game = if (game == it) null else it }, onClose = { game = null })
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            // The bar's card, the chat's line in the field's place; its top squares where the conversation meets it.
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = EdgeGap, end = EdgeGap, bottom = EdgeGap)
                    .graphicsLayer {
                        shape = barShape(shown.value * cardHeight)
                        clip = true
                    }.drawWithContent {
                        drawContent()
                        val stroke = 1.dp.toPx()
                        drawPath(barStroke(size, BarCorner.toPx(), shown.value * cardHeight, stroke), border, style = Stroke(stroke))
                    }.pointerInput(Unit) { detectTapGestures { } },
            ) {
                Glass()
                Column(Modifier.fillMaxWidth()) {
                    AnimatedContent(
                        glance,
                        transitionSpec = {
                            (fadeIn(tween(Motion.MEDIUM, delayMillis = BAR_SWAP_OUT)) + slideInVertically(Motion.spatial()) { it / 4 }) togetherWith
                                fadeOut(tween(BAR_SWAP_OUT)) using SizeTransform(clip = true) { _, _ -> Motion.spatial() }
                        },
                        label = "chat bar top",
                    ) { on -> if (on) SearchCard(runtime, framed = false) else Spacer(Modifier.fillMaxWidth()) }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        ChatBar(session, input) { name, arg ->
                            when (name) {
                                "new", "clear" -> session.clear()
                                "compact" -> if (session.isClaude) session.compact() else return@ChatBar false
                                "widget" -> session.send("Make me a widget: $arg")
                                "app" -> session.send("Make me an app: $arg")
                                "schedule" -> editing = NEW_TASK.copy(text = arg)
                                "memory", "settings" -> open(name)
                                "connectors" -> if (session.hasConnectors) open(name) else return@ChatBar false
                                "history" -> if (session.hasHistory) open(name) else return@ChatBar false
                                "terminal" -> {
                                    openInTerminal(runtime, session)
                                    onDismiss()
                                }
                                // The agent's own commands go to it as they are.
                                else -> return@ChatBar false
                            }
                            true
                        }
                    }
                }
            }
        }
        if (menu) ChatMenu(runtime, session, onClose = { menu = false }, onPage = ::open)
        // Any agent installed in Linux can chat; one picked here is the launcher's agent from then on.
        if (picking) {
            TileSheet("Runs on", null, onDismiss = { picking = false }) {
                for (a in runtime.agents.installed) {
                    Row(
                        Modifier.fillMaxWidth().clip(LauncherStyle.shape(16.dp)).clickable {
                            picking = false
                            if (a.bin != session.agent.bin) onSwitch(a)
                        }.padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.padding(end = 14.dp).size(36.dp), contentAlignment = Alignment.Center) { TargetIcon(a.name, 26.dp, if (a.bin == session.agent.bin) Palette.accent else Palette.foreground) }
                        Column(Modifier.weight(1f)) {
                            BasicText(a.name, style = Mono.copy(fontSize = TextSize.Item), maxLines = 1)
                            BasicText(a.description, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (a.bin == session.agent.bin) Image(Icons.Check, "chatting with it", Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.accent))
                    }
                }
                SheetRow(Icons.Plus, "Install another agent") {
                    picking = false
                    onAgents()
                }
            }
        }
        // Each comes in over the chat and the page before it, and goes on Back, as settings' pages; each starts at its top.
        PageStack(pages.toList(), Modifier.fillMaxSize()) { page ->
            val back: () -> Unit = { if (pages.lastOrNull() == page) pages.removeAt(pages.lastIndex) }
            when (page) {
                "settings" ->
                    ChatPage("Settings", back) {
                        ChatSettings(
                            runtime,
                            session,
                            onNewChat = {
                                session.clear()
                                pages.clear()
                            },
                            onTerminal = onDismiss,
                            onPage = { pages += it },
                            // The same sheet as the title's, over the chat.
                            onPick = {
                                pages.clear()
                                picking = true
                            },
                        )
                    }
                "scheduled" -> ChatPage("Scheduled", back) { Scheduler(session, onEdit = { editing = it }) }
                "history" -> ChatPage("Past chats", back) { PastChats(session, onOpen = { pages.clear() }) }
                "memory" -> ChatPage("Memory", back) { MemoryPage(runtime, ASSISTANT) }
                "keys" -> ChatPage("API keys", back) { ApiKeysPage(runtime, session) }
                "connectors" -> ChatPage("Connectors", back) { ConnectorsPage(runtime, session, onTerminal = onDismiss) }
            }
        }
    }
    editing?.let { TaskEditor(session, it, onDone = { editing = null }) }
}

/** One of the chat's pages, over it, as the launcher's settings: a large title under Back, then sections that scroll. */
@Composable
private fun ChatPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = OverlayPanel(title, onBack) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), content = content)
}

/** Carries this conversation on in the agent itself, in a terminal, with all its commands. */
private fun openInTerminal(
    runtime: Runtime,
    session: AgentSession,
) {
    // One agent on a conversation at a time: the chat picks it back up on its next message.
    session.close()
    // Claude Code resumes with a flag, OpenCode with its session's, Codex with its resume command.
    val resume = session.sessionId?.let { (if (session.isClaude) " --resume " else if (session.isAcp) " -s " else " resume ") + shellQuote(it) }.orEmpty()
    runtime.terminal(inAgentHome("exec ${session.agent.bin}$resume"), session.agent.name, session.agent)
}

/** A note above the bar with what to do about it, on a card as settings' (../docs/DESIGN_SYSTEM.md). */
@Composable
private fun Banner(
    text: String,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) = Row(
    Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(28.dp)).background(Palette.surface).padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    BasicText(text, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Small))
    actions()
}

/** The chat's menu, a sheet as the launcher's own menus are: a new chat, the chats before, its pages and settings. */
@Composable
private fun ChatMenu(
    runtime: Runtime,
    session: AgentSession,
    onClose: () -> Unit,
    onPage: (String) -> Unit,
) {
    val user = runtime.userName
    TileSheet(ASSISTANT, user.ifBlank { null }, onDismiss = onClose) {
        SheetRow(Icons.NewChat, "New chat") {
            session.clear()
            onClose()
        }
        // Only Claude Code's conversations can be listed and carried on from here; the others' would stay empty.
        if (session.hasHistory) SheetRow(Icons.Message, "Past chats") { onPage("history") }
        SheetRow(Icons.Timer, if (session.scheduled.isEmpty()) "Scheduled" else "Scheduled · ${session.scheduled.size}") { onPage("scheduled") }
        SheetRow(Icons.TextFile, "Memory") { onPage("memory") }
        if (session.hasConnectors) SheetRow(Icons.Globe, "Connectors") { onPage("connectors") }
        SheetRow(Icons.Gear, "Settings") { onPage("settings") }
    }
}

/**
 * The chat's settings: who it talks to, start over, carry on in the agent's own terminal (its slash commands, plan
 * mode and the rest), notifications, and whether the agent may use the phone.
 */
@Composable
private fun ChatSettings(
    runtime: Runtime,
    session: AgentSession,
    onNewChat: () -> Unit,
    onTerminal: () -> Unit,
    onPage: (String) -> Unit,
    onPick: () -> Unit,
) {
    val context = LocalContext.current
    val name = ASSISTANT
    // Which agent the chat runs on; memory, scheduled tasks and the phone work the same with any of them.
    Group("runs on", { NavRow(Icons.Agent, session.agent.name, "${session.agent.description}; tap to switch to another agent", onClick = onPick) })
    YouGroup(runtime, session, onTerminal, onKeys = { onPage("keys") })
    val memory: @Composable () -> Unit = { NavRow(Icons.TextFile, "memory", "what $name remembers about you, to see and change", onClick = { onPage("memory") }) }
    // Connectors are shared by Claude, Codex and Pilot OS's own agent; the other agents share the memory only.
    if (session.hasConnectors) {
        Group("what it knows", memory, { NavRow(Icons.Globe, "connectors", "Notion, Linear and more for $name to use, with every agent", onClick = { onPage("connectors") }) })
    } else {
        Group("what it knows", memory)
    }
    // The model and how long it thinks, as the agent itself lists them (none listed: a name typed); Default passes
    // nothing, so the agent picks. The next message uses them.
    LaunchedEffect(session) { session.loadModels() }
    var typingModel by remember { mutableStateOf(false) }
    val listed = session.models.filter { it.id != "default" }
    val picked = listed.firstOrNull { it.id == session.model }
    val efforts = (picked ?: session.models.firstOrNull { it.id == "default" } ?: listed.firstOrNull())?.efforts.orEmpty()
    val modelRow: @Composable () -> Unit = {
        if (listed.isNotEmpty()) {
            // Free ones say so, from the agent's own price list.
            ChoiceRow(Icons.Agent, "model", listOf("Default") + listed.map { if (it.free) "${it.name} · free" else it.name }, listed.indexOf(picked) + 1) { i ->
                val next = listed.getOrNull(i - 1)
                // A level the new model doesn't take goes back to its default.
                session.choose(model = next?.id.orEmpty(), effort = session.effort.takeIf { it in (next?.efforts ?: efforts) }.orEmpty())
            }
        } else {
            NavRow(Icons.Agent, "model", session.model.ifBlank { "Default" }) { typingModel = true }
        }
    }
    val effortRow: @Composable () -> Unit = {
        ChoiceRow(Icons.Timer, "thinking", listOf("Default") + efforts.map(::sentenceCase), efforts.indexOf(session.effort) + 1) { session.choose(effort = efforts.getOrNull(it - 1).orEmpty()) }
    }
    when {
        session.takesModel && efforts.isNotEmpty() -> Group("model", modelRow, effortRow)
        session.takesModel -> Group("model", modelRow)
    }
    if (typingModel) {
        TextDialog(
            "Model",
            session.model,
            "save",
            hint = "A model ${session.agent.name} knows; empty for its own default",
            allowBlank = true,
            onDismiss = { typingModel = false },
        ) {
            typingModel = false
            session.choose(model = it.trim())
        }
    }
    // What voice listens for: every language the user speaks, told apart, or one picked when that doesn't work.
    val languages = remember { spokenLanguages(context) }
    var voice by remember { mutableStateOf(VoiceLanguage.get(context)) }
    var replies by remember { mutableStateOf(VoiceReplies.get(context)) }
    Group(
        "voice",
        {
            ChoiceRow(Icons.Volume, "read replies aloud", VoiceReplies.entries.map { it.label }, replies.ordinal) { i ->
                replies = VoiceReplies.entries[i]
                VoiceReplies.set(context, replies)
            }
        },
        {
            ChoiceRow(Icons.Mic, "voice language", listOf("Automatic") + languages.map { java.util.Locale.forLanguageTag(it).getDisplayName(java.util.Locale.forLanguageTag(it)) }, languages.indexOf(voice) + 1) { i ->
                voice = languages.getOrNull(i - 1)
                VoiceLanguage.set(context, voice)
            }
        },
    )
    val newChat: @Composable () -> Unit = { NavRow(Icons.NewChat, "new chat", "start over; this conversation is put away", onNewChat) }
    val terminal: @Composable () -> Unit = {
        NavRow(Icons.Terminal, "open in terminal", "this conversation in the agent's own terminal, with all its commands") {
            openInTerminal(runtime, session)
            onTerminal()
        }
    }
    // Past chats are Claude Code's transcripts and OpenCode's sessions; other agents have none to list.
    if (session.hasHistory) {
        Group("chat", newChat, { NavRow(Icons.Message, "past chats", "open an earlier conversation and carry on", onClick = { onPage("history") }) }, terminal)
    } else {
        Group("chat", newChat, terminal)
    }
    Group(
        "when it's done",
        { SwitchRow(Icons.Phone, "come back to the chat after using apps", session.returnWhenDone, session::returnWhenDone) },
        { SwitchRow(Icons.Bolt, "tell me when it's done or asks something", session.notifyDone, session::notifyDone) },
    )
    val asAssistant: @Composable () -> Unit = { PhoneAssistantRow() }
    // Only builds that aren't for Play let agents use the phone (see AndroidBridge).
    if (BuildConfig.FULL_CONTROL) {
        val on by AndroidBridge.controlOn
        Group(
            "phone",
            {
                NavRow(Icons.Phone, "let agents use the phone", if (on) "on · it can open apps, read the screen, tap and type" else "off · turn on Pilot OS in accessibility settings; it turns off again when agents are done") {
                    openAccessibilitySettings(context, AndroidBridge.AGENT_SERVICE)
                }
            },
            asAssistant,
        )
    } else {
        Group("phone", asAssistant)
    }
    BasicText(
        "$name runs commands in Linux without asking" +
            (if (BuildConfig.FULL_CONTROL) "; taps that pay, delete, uninstall or reset ask you on the phone first. " else ". ") +
            "The menu at the top right has ${if (session.hasHistory) "your chats, " else ""}scheduled tasks and memory; typing /clear starts over.",
        Modifier.padding(start = 4.dp, top = 12.dp, end = 4.dp),
        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
    )
}

/**
 * Makes Pilot OS the phone's assistant, whose gesture (a corner swipe, holding home or the power button) opens the chat:
 * Android's page for it, which only the user can change, and whether it is already, read again on coming back.
 */
@Composable
internal fun PhoneAssistantRow() {
    val context = LocalContext.current
    fun held() = context.getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT) == true
    var assistant by remember { mutableStateOf(held()) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { assistant = held() }
    NavRow(Icons.Bolt, "your phone's assistant", if (assistant) "on · the assistant gesture opens the chat" else "off · make Pilot OS the phone's assistant app") {
        val page = Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(page) }.onFailure { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }
}

/**
 * Before the first message: a line under the title (which greets by name), and what to start with as rows, as search lists its commands. A
 * starter goes into the bar for the user to finish; scheduling opens the task editor.
 */
@Composable
private fun Greeting(
    modifier: Modifier,
    onStart: (String) -> Unit,
    onSchedule: () -> Unit,
) {
    // A line under the title, then what to start with as rows on one card, as search lists its commands; they come in
    // one after another.
    Column(modifier.padding(bottom = 12.dp)) {
        BasicText(
            "What can I do for you?",
            Modifier.padding(start = 6.dp, end = 6.dp, top = 28.dp).entrance(from = 1f, rise = 10.dp),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Title),
        )
        Box(Modifier.padding(top = 8.dp).entrance(from = 1f, rise = 10.dp, delay = STAGGER_MS)) { Section("Start with") }
        val rows =
            listOfNotNull<@Composable () -> Unit>(
                { ResultRow("Make a widget", "A tile for home that opens as a mini app", icon = { RowIcon(Icons.Toolbox, Palette.tonal) }, onClick = { onStart("/widget ") }) },
                { ResultRow("Make an app", "A web app in the app list", icon = { RowIcon(Icons.Apps, Palette.tonal) }, onClick = { onStart("/app ") }) },
                // Only builds that aren't for Play let agents use the phone (see AndroidBridge).
                if (BuildConfig.FULL_CONTROL) ({ ResultRow("Use my phone", "Open apps, tap and type for you", icon = { RowIcon(Icons.Phone, Palette.tonal) }, onClick = { onStart("On my phone, ") }) }) else null,
                { ResultRow("Schedule a task", "Something to do later, or every day", icon = { RowIcon(Icons.Timer, Palette.tonal) }, onClick = onSchedule) },
                { ResultRow("Remember something", "Kept for every chat", icon = { RowIcon(Icons.TextFile, Palette.tonal) }, onClick = { onStart("Remember that ") }) },
            )
        ResultCard(*rows.mapIndexed { i, row -> @Composable { Box(Modifier.entrance(from = 1f, rise = 14.dp, delay = STAGGER_MS * (i + 2))) { row() } } }.toTypedArray())
    }
}

/** Between one starter row coming in and the next. */
private const val STAGGER_MS = 35

/** Longest the chat waits for its first layout and frame before it comes up anyway, in ms. */
private const val RISE_WAIT_MS = 300L

/** Earlier conversations, newest first; a tap brings one back into the chat. */
@Composable
private fun PastChats(
    session: AgentSession,
    onOpen: () -> Unit,
) {
    val chats by produceState<List<PastChat>?>(null, session) { value = withContext(Dispatchers.IO) { session.pastChats() } }
    // Found by their titles as they're typed.
    var query by remember { mutableStateOf("") }
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val list = chats?.filter { c -> words.all { it in c.title.lowercase() } }
    SearchField(query, { query = it }, onGo = {}, "Search chats", Modifier.padding(top = 4.dp, bottom = 8.dp))
    Group(
        "recent",
        *(
            when {
                list == null -> listOf<@Composable () -> Unit>({ StateRow(Icons.Refresh, "looking…", "") })
                list.isEmpty() && words.isNotEmpty() -> listOf<@Composable () -> Unit>({ StateRow(Icons.Search, "nothing found", "no chat's title has that") })
                list.isEmpty() -> listOf<@Composable () -> Unit>({ StateRow(Icons.Message, "none yet", "conversations show up here; the last 50 are kept") })
                else ->
                    list.map { c ->
                        @Composable {
                            // The chat first, as the menu lists it; when, under it.
                            NavRow(Icons.Message, c.title, android.text.format.DateUtils.getRelativeTimeSpanString(c.at).toString()) {
                                // Not in this page's scope: opening it closes the page, which would cancel the load.
                                kotlin.concurrent.thread(name = "resume-chat") { session.resume(c.id) }
                                onOpen()
                            }
                        }
                    }
            }
        ).toTypedArray(),
    )
}

/** Every scheduled task, soonest first, each opening its editor to change or delete it, and a button to add one. */
@Composable
private fun Scheduler(
    session: AgentSession,
    onEdit: (Scheduled) -> Unit,
) {
    val context = LocalContext.current
    Group(
        "tasks",
        *(
            session.scheduled.sortedBy { it.at }.map { s ->
                @Composable { NavRow(Icons.Timer, whenText(context, s), s.text) { onEdit(s) } }
            } + listOf<@Composable () -> Unit>({ NavRow(Icons.Plus, "new task", "$ASSISTANT starts it at a time you pick, once or every day") { onEdit(NEW_TASK) } })
        ).toTypedArray(),
    )
}

/** "7:00 PM", "Tomorrow 7:00 PM", or "Every day 7:00 PM". */
private fun whenText(
    context: android.content.Context,
    s: Scheduled,
): String {
    val time = DateFormat.getTimeFormat(context).format(s.at)
    return when {
        s.daily -> "every day $time"
        android.text.format.DateUtils.isToday(s.at) -> time
        else -> "tomorrow $time"
    }
}

/** What the editor opens with for a new task; [Scheduled.request] 0 means none yet. */
private val NEW_TASK = Scheduled(0, "", 0)

/** Adding or changing a scheduled task: what to do, when, and whether every day; an existing one can be deleted. */
@Composable
private fun TaskEditor(
    session: AgentSession,
    task: Scheduled,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf(task.text) }
    var at by remember { mutableStateOf(task.at) }
    var daily by remember { mutableStateOf(task.daily) }
    val new = task.request == 0
    val ready = text.isNotBlank() && at > 0
    ChatDialog(
        if (new) "New task" else "Edit task",
        onDone,
        buttons = {
            // Not sharing the width, so three fit a phone.
            if (!new) {
                TextButton("delete", Palette.red) {
                    ScheduledAsk.remove(context, session.scheduled, task)
                    onDone()
                }
            }
            TextButton("cancel", Palette.muted, Modifier.weight(1f), onDone)
            TextButton("save", if (ready) Palette.accent else Palette.muted, Modifier.weight(1f)) {
                if (!ready) return@TextButton
                if (!new) ScheduledAsk.remove(context, session.scheduled, task)
                ScheduledAsk.add(context, session.scheduled, text.trim(), at, daily)
                if (!ScheduledAsk.exact(context)) ScheduledAsk.askExact(context)
                onDone()
            }
        },
    ) {
        Field(text, { text = it }, "What should $ASSISTANT do? For example: summarize my notifications", minLines = 3, maxLines = 6)
        // When and how often, as a settings card.
        GroupCard(
            {
                Row(
                    Modifier.fillMaxWidth().clickable { pickTime(context) { at = it } }.padding(start = 14.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RowIcon(Icons.Timer)
                    BasicText(
                        if (at > 0) sentenceCase(whenText(context, Scheduled(0, "", at, daily))) else "Pick a time",
                        Modifier.weight(1f),
                        style = Mono.copy(fontSize = TextSize.Item, color = if (at > 0) Palette.foreground else Palette.muted),
                    )
                    BasicText(if (at > 0) "Change" else "Pick", style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))
                }
            },
            { SwitchRow(Icons.Refresh, "every day", daily) { daily = it } },
        )
    }
}

/** A game's button: a big pill, so it's easy to hit while waiting; tonal while its game is open. */
@Composable
private fun GameButton(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) = BasicText(
    "Play $label",
    modifier
        .clip(CircleShape)
        .background(if (selected) Palette.tonal else Palette.surface)
        .clickable(onClick = onClick)
        .padding(vertical = 14.dp),
    style = Mono.copy(fontSize = TextSize.Large, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.Center),
)

/** Above the chat while tasks are scheduled: the next one, a tap opening it, and how many more (a tap lists them). */
@Composable
private fun ScheduledStrip(
    session: AgentSession,
    onEdit: (Scheduled) -> Unit,
    onAll: () -> Unit,
) {
    val context = LocalContext.current
    val next = session.scheduled.minByOrNull { it.at } ?: return
    // Surface pills, 48 tall: chips to tap, not the user's (tonal) messages.
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(CircleShape).background(Palette.surface).clickable { onEdit(next) }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(Icons.Timer, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.accent))
            BasicText(
                "${sentenceCase(whenText(context, next))} · ${next.text}",
                Modifier.weight(1f).padding(start = 10.dp),
                style = Mono.copy(fontSize = TextSize.Small),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (session.scheduled.size > 1) {
            Box(
                Modifier.heightIn(min = 48.dp).clip(CircleShape).background(Palette.surface).clickable(onClick = onAll).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { BasicText("${session.scheduled.size - 1} more", style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold)) }
        }
    }
}

@Composable
private fun Entry(
    entry: ChatEntry,
    /** A reply's copy and read-aloud buttons: not while it's still being written. */
    actions: Boolean = true,
) {
    val context = LocalContext.current
    // A long press copies a message, as in chat apps.
    fun copies(text: String) = Modifier.combinedClickable(onLongClick = { copyToClipboard(context, text) }, onClick = {})
    when (entry) {
        is ChatEntry.User ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                BasicText(
                    entry.text,
                    Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(22.dp)).background(Palette.tonal).then(copies(entry.text)).padding(horizontal = 16.dp, vertical = 10.dp),
                    style = Mono.copy(fontSize = TextSize.Item),
                )
            }
        is ChatEntry.Assistant ->
            // As a reply streams in, each new line rolls up into view rather than pushing the chat up a line at a time.
            Column(Modifier.fillMaxWidth().animateContentSize(Motion.fastSpatial())) {
                Markdown(entry.text, Modifier.fillMaxWidth().then(copies(entry.text)).padding(horizontal = 2.dp))
                // Under a finished reply, as ChatGPT has them: copy it, and read it aloud (or stop it).
                if (actions) ReplyActions(entry)
            }
        // A quiet muted line per tool, its icon red when it failed.
        is ChatEntry.Work ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(
                    if (entry.failed) Icons.Close else Icons.Tool,
                    if (entry.failed) "failed" else null,
                    Modifier.padding(end = 8.dp).size(14.dp),
                    colorFilter = ColorFilter.tint(if (entry.failed) Palette.red else Palette.muted),
                )
                BasicText(
                    sentenceCase(entry.label) + (entry.detail?.let { " · $it" } ?: ""),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        // Set apart from the tools on a surface chip, so the user sees it act on the phone.
        is ChatEntry.Phone ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.surface).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(Icons.Phone, null, Modifier.padding(end = 8.dp).size(16.dp), colorFilter = ColorFilter.tint(Palette.accent))
                BasicText(sentenceCase(entry.action), Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                // Capped, so a long result can't squeeze out what it did.
                entry.result?.let { BasicText(it, Modifier.padding(start = 8.dp).widthIn(max = 160.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        // Drawn with the runtime it opens things with (MadeCard).
        is ChatEntry.Made -> {}
        is ChatEntry.Problem ->
            BasicText(entry.text, Modifier.fillMaxWidth().padding(horizontal = 2.dp), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
        is ChatEntry.Preview ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (file in entry.files) PreviewImage(file, Modifier.weight(1f))
            }
    }
}

/** A reply's copy and read-aloud buttons: small and quiet, left under it; copied shows a check a moment, reading a stop. */
@Composable
private fun ReplyActions(entry: ChatEntry.Assistant) {
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    val id = replyVoiceId(entry)
    val reading = Voice.speaking == id
    Row(Modifier.padding(top = 2.dp)) {
        ReplyAction(if (copied) Icons.Check else Icons.Copy, if (copied) "copied" else "copy") {
            copyToClipboard(context, entry.text)
            haptics.confirm()
            copied = true
        }
        ReplyAction(if (reading) Icons.Stop else Icons.Volume, if (reading) "stop reading" else "read aloud") {
            if (reading) Voice.stop() else Voice.say(context, plainText(entry.text), VoiceLanguage.get(context), id)
        }
    }
}

@Composable
private fun ReplyAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(36.dp).pressScale(press).clip(CircleShape).clickable(press, LocalIndication.current, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Image(icon, label, Modifier.size(18.dp), colorFilter = ColorFilter.tint(Palette.muted)) }
}

/** A picture the agent looked at, small enough for the chat; read off the main thread. */
@Composable
private fun PreviewImage(
    file: String,
    modifier: Modifier,
) {
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, file) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file, bounds)
                    // About 600 px wide is plenty for a chat.
                    val sample = generateSequence(1) { it * 2 }.first { bounds.outWidth / it <= 600 }
                    android.graphics.BitmapFactory.decodeFile(file, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                }.getOrNull()
            }
    }
    image?.let {
        Image(
            it,
            null,
            modifier.heightIn(max = 360.dp).clip(RoundedCornerShape(20.dp)).border(1.dp, Palette.border, RoundedCornerShape(20.dp)),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        )
    }
}

/**
 * The agent's question, on a card: its header as a section label, the question, and its options as outlined taps (tonal
 * once picked). A multi-select one, or several questions, end with Done.
 */
@Composable
private fun AskView(
    ask: Ask,
    onAnswer: (List<List<String>>) -> Unit,
) {
    val picks = remember(ask) { ask.questions.map { mutableStateListOf<String>() } }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Palette.surface).padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ask.questions.forEachIndexed { qi, q ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText(sentenceCase(q.header), style = Mono.copy(color = Palette.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold))
                if (q.text.isNotBlank()) BasicText(q.text, Modifier.padding(bottom = 4.dp), style = Mono.copy(fontSize = TextSize.Large))
                for (option in q.options) {
                    val chosen = option in picks[qi]
                    val shape = RoundedCornerShape(16.dp)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(shape)
                            .then(if (chosen) Modifier.background(Palette.tonal) else Modifier.border(1.dp, Palette.border, shape))
                            .clickable {
                                if (q.multi) {
                                    if (chosen) picks[qi].remove(option) else picks[qi].add(option)
                                } else {
                                    // One pick answers right away.
                                    picks[qi].clear()
                                    picks[qi].add(option)
                                    if (ask.questions.size == 1) onAnswer(picks.map { it.toList() })
                                }
                            }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BasicText(option, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
                        if (chosen) Image(Icons.Check, "picked", Modifier.padding(start = 8.dp).size(18.dp), colorFilter = ColorFilter.tint(Palette.foreground))
                    }
                }
            }
        }
        // A Done button for multi-select, or for several questions at once: the one thing to do here, in the accent.
        if (ask.questions.any { it.multi } || ask.questions.size > 1) {
            TextButton("done", Palette.accent, Modifier.fillMaxWidth()) { onAnswer(picks.map { it.toList() }) }
        }
    }
}

/** While the agent works: pulsing dots, what it's doing now, and for how long. The bar's stop button ends it. */
@Composable
private fun Working(session: AgentSession) {
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            value = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val seconds = ((now - session.since) / 1000).coerceAtLeast(0)
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Dots()
            // Each new step rises in as the last one leaves, so the line reads as progress rather than flicker.
            AnimatedContent(
                sentenceCase(session.step ?: "thinking"),
                Modifier.weight(1f),
                transitionSpec = {
                    (fadeIn(Motion.fade()) + slideInVertically(Motion.fastSpatial()) { it / 2 }) togetherWith
                        (fadeOut(Motion.fade()) + slideOutVertically(Motion.exit()) { -it / 2 }) using SizeTransform(clip = false)
                },
                contentAlignment = Alignment.CenterStart,
                label = "step",
            ) { step -> BasicText(step, style = Mono.copy(fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            BasicText(if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s", Modifier.padding(start = 8.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}

/** The games to pick from, big, and the picked one's board right here with a button to close it. */
@Composable
private fun Games(
    game: String?,
    onGame: (String) -> Unit,
    onClose: () -> Unit,
) {
    val screen = LocalConfiguration.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            for (g in Minigames) GameButton(g, selected = game == g, Modifier.weight(1f)) { onGame(g) }
            if (game != null) RoundButton(Icons.Close, "close the game", Palette.surface, Palette.foreground, onClose)
        }
        // As large as fits with the chat still showing a little above it.
        game?.let { Minigame(it, Modifier.widthIn(max = minOf(screen.screenWidthDp - 32, (screen.screenHeightDp * 0.42f).toInt()).dp).fillMaxWidth()) }
    }
}

/** That the conversation fills most of the model's context, with Compact and New chat. */
@Composable
private fun LongChat(session: AgentSession) {
    // Compact keeps the conversation, so it's the main way out; a new chat is the plain one.
    Banner("This chat is long (${session.contextTokens * 100 / session.contextWindow}% full)") {
        TextButton("new chat", if (session.isClaude) Palette.muted else Palette.accent) { session.clear() }
        if (session.isClaude) TextButton("compact", Palette.accent) { session.compact() }
    }
}

/** Three dots in a wave, each rising and brightening in turn, so the wait looks alive. */
@Composable
private fun Dots() {
    val phase = rememberInfiniteTransition(label = "dots").animateFloat(0f, 3f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "phase")
    Row(Modifier.padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            Box(
                Modifier
                    .size(7.dp)
                    .graphicsLayer {
                        // 1 at a dot's turn, easing off to 0 a third of the way round.
                        val lift = (1f - ((phase.value - i).mod(3f)).coerceAtMost(1f)).let { it * it * (3f - 2f * it) }
                        alpha = 0.3f + 0.7f * lift
                        translationY = -3.dp.toPx() * lift
                    }
                    .clip(CircleShape)
                    .background(Palette.accent),
            )
        }
    }
}

/** A command in the chat's "/" menu; one that [takesText] fills the bar with "/name " for the user to finish. */
private class SlashCommand(
    val name: String,
    val what: String,
    val takesText: Boolean = false,
)

/** What the launcher itself does from the chat's "/" menu, before the agent's own commands. */
private val LAUNCHER_COMMANDS =
    listOf(
        SlashCommand("new", "start a new chat"),
        SlashCommand("widget", "make a widget: say what it shows", takesText = true),
        SlashCommand("app", "make an app: say what it does", takesText = true),
        SlashCommand("schedule", "run a task later, once or every day", takesText = true),
        SlashCommand("compact", "summarize the chat to free up room"),
        SlashCommand("memory", "what it remembers about you"),
        SlashCommand("connectors", "Gmail, calendar, Notion and more"),
        SlashCommand("history", "open an earlier chat"),
        SlashCommand("settings", "the chat's settings"),
        SlashCommand("terminal", "this chat in a terminal, with every command"),
    )

/** The launcher's commands only Claude Code can do; other agents get their own commands of those names, if they have them. */
private val CLAUDE_ONLY = setOf("compact", "connectors", "history")

/** Asks for a time of day and gives the next moment it comes (today, or tomorrow if it's gone). */
private fun pickTime(
    context: android.content.Context,
    onPicked: (Long) -> Unit,
) {
    val now = Calendar.getInstance()
    TimePickerDialog(
        context,
        { _, hour, minute ->
            onPicked(
                Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
                }.timeInMillis,
            )
        },
        (now.get(Calendar.HOUR_OF_DAY) + 1) % 24,
        0,
        DateFormat.is24HourFormat(context),
    ).show()
}

/**
 * The line to type into, the search bar's pill: + to attach photos and files, the mic (tap for the voice view, hold to
 * talk and send), and send, which turns into stop while the agent works. "/clear" starts a new chat, as in Claude Code.
 */
@Composable
private fun ChatBar(
    session: AgentSession,
    /** Focuses the line to type into, as a suggestion does. */
    input: FocusRequester,
    /** Runs a "/" command the launcher handles itself ([LAUNCHER_COMMANDS]); false sends it to the agent instead. */
    onCommand: (name: String, arg: String) -> Boolean,
) {
    val context = LocalContext.current
    // The session keeps the draft, so closing the chat or sharing into it doesn't lose what's typed.
    var text by session::draft
    // The field's own value, with the cursor; text put in from outside (a suggestion, a "/" command) puts it at the end.
    var field by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    var focused by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris -> scope.launch(Dispatchers.IO) { uris.forEach(session::attach) } }
    val speech = remember { Speech(context.applicationContext) }
    DisposableEffect(speech) { onDispose { speech.cancel() } }
    val enabled = session.ask == null
    val haptics = rememberHaptics()
    // A turn in flight, or one waiting on the user's pick: either way Stop ends it.
    val busy = session.thinking || session.ask != null

    // What voice put in the bar, so its reply is read aloud when it's sent.
    var dictated by remember { mutableStateOf(false) }

    fun send(
        t: String = text,
        spoken: Boolean = dictated,
    ) {
        if (t.isBlank() && session.attachments.isEmpty()) return
        val command = t.trim().takeIf { it.startsWith("/") }
        val name = command?.drop(1)?.substringBefore(' ')?.lowercase()
        val arg = command?.substringAfter(' ', "")?.trim().orEmpty()
        // A command that needs words ("/widget") waits for them.
        if (name != null && LAUNCHER_COMMANDS.any { it.name == name && it.takesText } && arg.isEmpty() && name != "schedule") return
        if (name != null && onCommand(name, arg)) {
            text = ""
            return
        }
        if (!session.send(t, spoken, speech.heardLanguage)) return
        // Sent: felt, as the message rises into the chat.
        haptics.confirm()
        text = ""
        dictated = false
    }

    // A tap on the mic turns the bar into the voice view; ↑ there sends what's heard as soon as it's in.
    var voice by remember { mutableStateOf(false) }
    var sendWhenHeard by remember { mutableStateOf(false) }

    fun listen(hold: Boolean) {
        val typed = text
        voice = !hold
        speech.start(hold) { heard ->
            val full = listOf(typed, heard).filter { it.isNotBlank() }.joinToString(" ") { it.trim() }
            if ((hold || sendWhenHeard) && heard.isNotEmpty()) {
                send(full, spoken = true)
            } else {
                text = full
                dictated = heard.isNotEmpty()
            }
            voice = false
            sendWhenHeard = false
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) listen(hold = false) }

    fun talk(hold: Boolean) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen(hold) else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    val listening = speech.listening
    // Followed here and read only when drawing the mic's halo, as the search bar does.
    val level = remember { Animatable(0f) }
    LaunchedEffect(speech) { snapshotFlow { if (speech.listening) speech.level else 0f }.collectLatest { level.animateTo(it) } }
    // Why voice didn't work (no recognizer, no network), for a moment, muted; a tap dismisses it.
    LaunchedEffect(speech.error) {
        if (speech.error != null) {
            kotlinx.coroutines.delay(3000)
            speech.error = null
        }
    }
    speech.error?.let { BasicText(it, Modifier.clickable { speech.error = null }.padding(horizontal = 18.dp, vertical = 4.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)) }
    // Dictating: the bar turns into the voice view, as home's does.
    if (listening && voice) {
        VoiceBar(
            speech.text,
            { level.value },
            onCancel = {
                speech.cancel()
                voice = false
            },
            onSend = {
                sendWhenHeard = true
                speech.stop()
            },
            Modifier.padding(vertical = 8.dp),
        )
        return
    }
    // "/" opens the commands, the launcher's and the agent's, narrowed as the name is typed.
    val slash = text.trimStart().takeIf { it.startsWith("/") && ' ' !in it }?.drop(1)?.lowercase()
    if (slash != null) {
        val launcher = LAUNCHER_COMMANDS.filter { session.isClaude || it.name !in CLAUDE_ONLY || (it.name == "history" && session.hasHistory) || (it.name == "connectors" && session.hasConnectors) }
        val own = launcher.map { it.name }.toSet()
        val all = launcher + session.commands.filter { it.first !in own }.map { (name, what) -> SlashCommand(name, what.ifBlank { "the agent's own command" }) }
        val shown = all.filter { it.name.startsWith(slash) }
        if (shown.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(max = 280.dp).clip(RoundedCornerShape(28.dp)).background(Palette.surface).verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                for (c in shown) {
                    Column(
                        Modifier.fillMaxWidth().clickable {
                            if (c.takesText) text = "/${c.name} " else send("/${c.name}")
                        }.padding(horizontal = 20.dp, vertical = 8.dp),
                    ) {
                        BasicText("/${c.name}", style = Mono.copy(fontSize = TextSize.Item, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicText(sentenceCase(c.what), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    // What goes with the next message; a tap takes one off.
    if (session.attachments.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (path in session.attachments) {
                // A surface chip: the file, and an x that says a tap takes it off.
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(Palette.surface).clickable { session.attachments.remove(path) }.padding(start = 12.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(Icons.File, null, Modifier.padding(end = 8.dp).size(16.dp), colorFilter = ColorFilter.tint(Palette.muted))
                    BasicText(path.substringAfterLast('/').substringAfter('-'), Modifier.widthIn(max = 180.dp), style = Mono.copy(fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Image(Icons.Close, "remove", Modifier.padding(start = 8.dp).size(16.dp), colorFilter = ColorFilter.tint(Palette.muted))
                }
            }
        }
    }
    // The field on the bar's card, as home's is: no frame of its own, and no ring when it's tapped (the cursor says so).
    Box(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = PromptBarHeight).padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // Photos and files for the agent to look at.
            RoundButton(Icons.Plus, "attach", Color.Transparent, Palette.foreground) { pick.launch("*/*") }
            // Every command, the launcher's and the agent's, without typing "/" (a second tap closes them).
            RoundButton(Icons.Slash, "commands", if (slash != null) Palette.tonal else Color.Transparent, Palette.foreground) {
                text = if (slash != null) "" else "/"
                input.requestFocus()
            }
            BasicTextField(
                value =
                    when {
                        listening -> TextFieldValue(speech.text, TextRange(speech.text.length))
                        field.text == text -> field
                        else -> TextFieldValue(text, TextRange(text.length))
                    },
                onValueChange = {
                    if (!listening) {
                        field = it
                        text = it.text
                    }
                },
                readOnly = listening,
                modifier =
                    Modifier
                        .weight(1f)
                        // The search bar's size, so the chat's bar is the same pill as home's.
                        .padding(vertical = 19.dp)
                        .focusRequester(input)
                        .onFocusChanged { focused = it.isFocused }
                        // Enter sends (a hardware keyboard's too); the soft keyboard's Send does via keyboardActions.
                        .onPreviewKeyEvent { e ->
                            if (e.key == Key.Enter && !e.isShiftPressed) {
                                if (e.type == KeyEventType.KeyUp) send()
                                true
                            } else {
                                false
                            }
                        },
                enabled = enabled,
                maxLines = 5,
                textStyle = Mono.copy(fontSize = Mono.fontSize * 1.3f, color = if (listening) Palette.accent else Palette.foreground),
                cursorBrush = SolidColor(Palette.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                decorationBox = { inner ->
                    if (text.isEmpty() && !listening) {
                        BasicText(
                            when {
                                !enabled -> "Pick an option above"
                                session.entries.isEmpty() -> "Ask $ASSISTANT"
                                else -> "Reply"
                            },
                            style = Mono.copy(color = Palette.muted, fontSize = Mono.fontSize * 1.3f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    inner()
                },
            )
            // Stop pops in while the agent works, or waits on a question, as in AI apps; it stays in reach while
            // typing the next message.
            AnimatedVisibility(
                busy && !listening,
                enter = expandHorizontally(Motion.fastSpatial()) + fadeIn(Motion.fade()) + scaleIn(Motion.fastSpatial(), initialScale = 0.6f),
                exit = shrinkHorizontally(Motion.exit()) + fadeOut(Motion.fade()) + scaleOut(Motion.exit(), targetScale = 0.6f),
            ) {
                RoundButton(Icons.Stop, "stop", Palette.foreground, Palette.background) {
                    haptics.reject()
                    session.stop()
                }
            }
            // The mic turns into send as soon as there's something to send, the one growing out of the other; while a
            // reply is read aloud, into the button that stops it.
            val typing = (text.isNotBlank() || session.attachments.isNotEmpty()) && !listening
            val reading = Voice.speaking != null && !listening
            AnimatedContent(
                if (typing) MicMode.Send else if (reading) MicMode.Reading else MicMode.Mic,
                transitionSpec = { (fadeIn(Motion.fade()) + scaleIn(Motion.fastSpatial(), initialScale = 0.6f)) togetherWith (fadeOut(Motion.fade()) + scaleOut(Motion.exit(), targetScale = 0.6f)) },
                label = "send",
            ) { mode ->
                if (mode == MicMode.Send) {
                    // Codex takes the next message once this one is done: no send that wouldn't, until then.
                    if (session.isClaude || !session.thinking) RoundButton(Icons.Send, "send", Palette.accent, Palette.background) { if (enabled) send() }
                } else if (mode == MicMode.Reading) {
                    RoundButton(Icons.Stop, "stop reading", Palette.tonal, Palette.foreground) {
                        haptics.reject()
                        Voice.stop()
                    }
                } else {
                    MicButton(
                        listening = listening,
                        onTap = { if (speech.listening) speech.stop() else talk(hold = false) },
                        onHold = { talk(hold = true) },
                        onRelease = { if (speech.listening) speech.stop() },
                        onCancel = { speech.cancel() },
                        level = { level.value },
                    )
                }
            }
        }
    }
}

/** What the chat bar's last button is: the mic, send, or stop reading aloud. */
private enum class MicMode { Mic, Send, Reading }

/**
 * What the agent made or changed in its turn, as a card under its reply: each thing's name, whether it's new, and what
 * it is (ItemKind: a widget, a mini app, which is a widget on home too, or a web app), with a button to open it or
 * see it on home. Closing the chat is [onLeave].
 */
@Composable
private fun MadeCard(
    runtime: Runtime,
    made: ChatEntry.Made,
    onLeave: () -> Unit,
) {
    // A new web app's entry is read again, so it has its name and opens.
    LaunchedEffect(made.id) { if (made.things.any { it.web }) runtime.refreshApps() }
    Column(Modifier.fillMaxWidth().entrance(from = 0.97f).clip(LauncherStyle.shape(24.dp)).background(Palette.surface).padding(vertical = 6.dp)) {
        for (thing in made.things) {
            val spec = if (thing.web) null else runtime.widgets.specs.firstOrNull { it.file.path.endsWith("/" + thing.name) }
            val app = if (thing.web) runtime.linuxApps.firstOrNull { it.id == thing.name } else null
            val opens = spec != null && (spec.program?.screen != null || runtime.widgets.isTool(spec))
            val kind =
                when {
                    thing.web -> ItemKind.WebApp
                    opens -> ItemKind.MiniApp
                    else -> ItemKind.Widget
                }
            val name = app?.name ?: spec?.name?.let(::sentenceCase) ?: sentenceCase(thing.name.substringAfterLast('/').removeSuffix(".owl").removeSuffix(".desktop"))
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                RowIcon(if (thing.web) Icons.Apps else if (spec != null && opens) toolGlyph(spec) else Icons.Toolbox, Palette.tonal)
                Column(Modifier.weight(1f)) {
                    BasicText(name, style = Mono.copy(fontSize = TextSize.Item, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(
                        (if (thing.fresh) "New " else "Changed ") + kind.label.lowercase() + if (kind == ItemKind.MiniApp) ", a widget on home too" else "",
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when {
                    app != null ->
                        TextButton("open", Palette.accent) {
                            onLeave()
                            runtime.launch(app)
                        }
                    spec != null && opens ->
                        TextButton("open", Palette.accent) {
                            onLeave()
                            runtime.widgets.openScreen = spec.file.name
                        }
                    spec != null -> TextButton("see it", Palette.accent, onClick = onLeave)
                    else -> KindTag(kind)
                }
            }
        }
    }
}
