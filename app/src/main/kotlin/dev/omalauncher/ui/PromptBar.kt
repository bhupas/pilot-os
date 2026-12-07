package dev.omalauncher.ui

import androidx.compose.ui.layout.positionOnScreen
import kotlin.math.abs
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.offset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.Image
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.os.SystemClock
import androidx.compose.runtime.mutableLongStateOf
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.linux.agentInvocation
import dev.omalauncher.linux.inAgentHome
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * How the prompt bar was summoned from outside it; Send asks the agent with what's typed (the panel's ask row),
 * Listen dictates into it (the landscape rail's mic).
 */
enum class PromptRequest { Type, Send, Listen }

/** Height of the collapsed bar; the home grid leaves this much room for it. */
val PromptBarHeight = 48.dp

/**
 * The one input at the bottom of the home screen: it finds apps, searches the web and asks agents.
 * Focusing it opens the app panel above it; typing narrows that panel, and Enter opens the
 * highlighted app or sends the text where the picker at its start says, a search engine or an
 * agent (the row above the bar says which). The mic sends there too: hold to talk and release
 * to send, tap to dictate into the field (it stops at the next pause).
 */
@Composable
internal fun PromptBar(
    runtime: Runtime,
    state: LauncherState,
    search: BarSearch,
    /** What Enter acts on: an index into the search hits, or -1 for the agent. */
    highlighted: Int,
    onLaunch: (AppHit) -> Unit,
    modifier: Modifier = Modifier,
    /** Over the field, on the bar's card, as Searcho's: the glance card's pages, or the shortcuts while searching. */
    top: @Composable () -> Unit = {},
) {
    val context = LocalContext.current
    val speech = remember { Speech(context.applicationContext) }
    DisposableEffect(speech) { onDispose { speech.cancel() } }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    val text = state.query
    var focused by remember { mutableStateOf(false) }
    val tapHaptics = rememberHaptics()
    val panelShown by remember(state) { derivedStateOf { state.drawer.value > 0.01f } }
    val agent = runtime.agents.default
    val linuxState by runtime.bootstrap.state.collectAsState()
    // Agents run in Linux: without it, the bar offers to install it instead.
    val linux = linuxState == LinuxState.Installed

    fun offerLinux() {
        focusManager.clearFocus()
        keyboard?.hide()
        state.closeNow()
        state.linuxOpen = true
    }

    /** Done with the bar after an action outside it: empty, the keyboard down, the panel closed. */
    fun finish() {
        state.query = ""
        focusManager.clearFocus()
        keyboard?.hide()
        state.closeNow()
    }

    /** What's in the field was said (tapping the mic), not typed: sent, its reply is read aloud. */
    var dictated by remember { mutableStateOf(false) }

    fun send(
        prompt: String,
        /** Said, not typed: the reply is read aloud too. */
        spoken: Boolean = false,
    ) {
        val p = prompt.trim()
        if (p.isEmpty()) return
        dictated = false
        if (!linux) return offerLinux()
        // Looked up now: speech results arrive after the bar may have recomposed.
        val target = runtime.agents.default
        if (target == null) {
            state.query = p
            state.agentsOpen = true
            return
        }
        // Agents the chat can run answer there; the others keep the terminal.
        if (target.bin in CHAT_AGENTS) {
            val session = runtime.chatSession()
            session.send(p, spoken, speech.heardLanguage)
            state.chatOpen = session
        } else {
            runtime.terminal(inAgentHome("${agentInvocation(target.bin, p)}; exec bash"), target.name, target)
        }
        finish()
    }

    /** Enter: the highlighted app; otherwise something made, a sum's answer copied, the agent asked, or the web searched (see [enterAction]). */
    fun submit() {
        // An app picked to search in takes what's typed, unless a result was picked by hand.
        inAppSearch(runtime, state.appSearch)?.takeIf { text.isNotBlank() && state.picked == null }?.let { (search, app) ->
            searchInApp(context, runtime, search, app, text)
            finish()
            return
        }
        val hit = search.hits.getOrNull(highlighted)
        if (hit != null) return onLaunch(hit)
        when (val action = enterAction(text, linux)) {
            is EnterAction.Scope -> state.query = "/${action.scope.short} "
            EnterAction.Stay -> {}
            is EnterAction.Make -> {
                make(runtime, state, action.making, action.description)
                finish()
            }
            is EnterAction.Copy -> {
                copyToClipboard(context, action.answer)
                finish()
            }
            EnterAction.Ask -> send(text, spoken = dictated)
            EnterAction.Web -> {
                webSearch(context, text)
                finish()
            }
            is EnterAction.Open -> {
                openWeb(context, action.url)
                finish()
            }
        }
    }

    /** Moves the highlight up the panel (away from the bar) or back down; the ask row sits lowest. */
    fun pick(step: Int) {
        if (text.isBlank()) return
        // Only among the apps shown: the best few, or all a search command finds.
        val shown = if (searchScope(text) != null) search.hits.size else minOf(search.hits.size, SEARCH_APPS)
        state.picked = (highlighted + step).coerceIn(-1, shown - 1)
    }

    /** Whether a finished recognition sends (hold-to-talk) or lands in the field for editing. */
    var sendWhenDone by remember { mutableStateOf(false) }
    // A tap on the mic turns the bar into the voice view (VoiceBar), as the chat's does; holding keeps the bar.
    var voice by remember { mutableStateOf(false) }

    fun listen(hold: Boolean) {
        focusManager.clearFocus()
        keyboard?.hide()
        sendWhenDone = hold
        voice = !hold
        val typed = text
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        speech.start(hold) { heard ->
            voice = false
            val full = listOf(typed, heard).filter { it.isNotBlank() }.joinToString(" ") { it.trim() }
            when {
                heard.isEmpty() -> state.query = full
                // Tapped, what's heard waits in the field to be read over and sent, as in the chat; its reply is read
                // aloud then. Held, or sent from the voice view, it goes now: to the assistant, when there's one.
                !sendWhenDone -> {
                    state.query = full
                    dictated = true
                }
                linux && agent != null -> send(full, spoken = true)
                // Without one, it goes where typing would: the search engine picked in the bar.
                else ->
                    when (enterAction(full, linux)) {
                        EnterAction.Web -> {
                            webSearch(context, full)
                            finish()
                        }
                        EnterAction.Ask -> send(full)
                        // A sum (or a make shortcut) lands in the bar, the panel open for its answer card.
                        else -> {
                            state.query = full
                            state.open()
                        }
                    }
            }
        }
    }

    // A press that had to ask for the mic first can't still be held, so it dictates instead.
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) listen(hold = false)
        }

    // Speech is Android's, so it needs no Linux: without it, what's said searches the web (see listen()).
    fun talk(hold: Boolean) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            listen(hold)
        } else {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(state.promptRequest) {
        when (state.promptRequest) {
            PromptRequest.Type -> {
                focus.requestFocus()
                keyboard?.show()
            }
            PromptRequest.Send -> send(text, spoken = dictated)
            PromptRequest.Listen -> talk(hold = false)
            null -> {}
        }
        state.promptRequest = null
    }
    // The panel and the bar open and close together: opening it (Super+Space, a widget) focuses the bar, closing it lets go.
    LaunchedEffect(panelShown) {
        // Opened to dictate, or set to open the app list to browse (settings › gestures), the keyboard stays down.
        if (panelShown && !speech.listening && LauncherStyle.swipeUp == Gesture.Search) {
            focus.requestFocus()
            keyboard?.show()
        } else if (!panelShown && focused) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    BackHandler(enabled = speech.listening) { speech.cancel() }

    val listening = speech.listening
    // Followed in an effect and read only when drawing the level bar: the mic updates it many times a second,
    // and reading it here would recompose the whole bar each time.
    val level = remember { Animatable(0f) }
    LaunchedEffect(speech, listening) {
        snapshotFlow { if (listening) speech.level else 0f }.collectLatest { level.animateTo(it) }
    }
    // Measured rather than assumed (a large system font makes the bar taller), and passed on while home shows:
    // with the panel open the bar can grow by lines of text that home shouldn't make room for.
    var frame by remember { mutableIntStateOf(0) }
    val gap = with(LocalDensity.current) { HomeGap.roundToPx() }
    val edge = with(LocalDensity.current) { EdgeGap.roundToPx() }
    LaunchedEffect(frame, panelShown, gap, edge) { if (frame > 0 && !panelShown) state.barHeight = frame + gap + edge }
    // As the list comes up, the bar's card meets it, with the drawer, under the finger: the gap above it closes and
    // its top corners square off. Read while laying out and drawing only, so the bar doesn't recompose every frame.
    val joined = remember(state) { { state.drawer.value.coerceIn(0f, 1f) } }
    // How far its top corners have squared to meet what stands on it, 0 to 1: the list and the sheets join it the same
    // way, stacked behind it first, squaring over the last of their way up (BarRise).
    val squared = remember(state) { { BarRise.squared(state.drawer.value.coerceIn(0f, 1f)) } }
    val border = Palette.border
    // Only the field's own row focuses it (below): a tap on the glance card or beside the bar does nothing.
    Column(
        modifier
            .fillMaxWidth()
            // A swipe up on it, the glance too, brings the app list as a swipe on home does (and not a tap's search).
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { dy -> state.dragBy(-dy / state.heightPx) },
                onDragStopped = { velocity -> state.settle(velocity) },
            ).layout { measurable, constraints ->
                // Closed at once as the list starts to come up, so no gap ever shows between the two.
                val top = if (joined() > 0f) 0 else HomeGap.roundToPx()
                val placeable = measurable.measure(constraints.offset(vertical = -top))
                layout(placeable.width, placeable.height + top) { placeable.place(0, top) }
            }.padding(start = EdgeGap, end = EdgeGap, bottom = EdgeGap),
    ) {
        // Why voice didn't work shows in the field, as its hint, for a moment.
        LaunchedEffect(speech.error) {
            if (speech.error != null) {
                delay(SPEECH_ERROR_MS)
                speech.error = null
            }
        }
        // One card of glass, as home's other cards: [top] over the field. No ring when it's tapped: the cursor says so.
        Box(
            Modifier
                // Where sheets stand (TileSheet): on this card, as the list does.
                .onGloballyPositioned { state.barTop = it.positionOnScreen().y.roundToInt() }
                .graphicsLayer {
                    shape = barShape(maxOf(squared(), state.sheetJoin) * BarCorner.toPx())
                    clip = true
                }.drawWithContent {
                    drawContent()
                    // Joined, its outline goes on from the list's, open at the top, so the two have one outline and no seam.
                    val stroke = 1.dp.toPx()
                    drawPath(barStroke(size, BarCorner.toPx(), maxOf(squared(), state.sheetJoin) * BarCorner.toPx(), stroke), border, style = Stroke(stroke))
                },
        ) {
            Glass()
            Column {
            top()
            // Voice, on the same card: the field turns into what's heard over the waveform, then back.
            if (listening && voice) {
                VoiceRow(
                    speech.text,
                    { level.value },
                    onCancel = {
                        speech.cancel()
                        voice = false
                    },
                    // What's heard goes where Enter would send it, as hold-to-talk does.
                    onSend = {
                        sendWhenDone = true
                        speech.stop()
                    },
                    // The field's own height, as it was measured, so the card doesn't move as voice starts and ends.
                    if (frame > 0) Modifier.height(with(LocalDensity.current) { frame.toDp() }) else Modifier,
                )
            } else Row(
                Modifier
                    // The field's row alone: what's on top says how much room it takes (LauncherState.cardHeight).
                    .onSizeChanged { frame = it.height }
                    // The whole row focuses the field, not just its text, so it's easy to hit.
                    .pointerInput(Unit) {
                        detectTapGestures {
                            focus.requestFocus()
                            keyboard?.show()
                        }
                    }.fillMaxWidth()
                    .heightIn(min = PromptBarHeight)
                    .padding(start = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The agent (with Linux) or a search engine, where Enter sends what's typed, as its icon at the bar's start.
                AgentPicker(
                    runtime,
                    linux,
                    inAppSearch(runtime, state.appSearch)?.second,
                    onManage = { state.agentsOpen = true },
                    onSetUp = ::offerLinux,
                    // Out of "/" to what was typed after it, as the shortcuts did before typing hid them.
                    onPicked = {
                        state.appSearch = null
                        state.query.trimStart().takeIf { it.startsWith("/") }?.let { state.query = it.removePrefix("/").trimStart() }
                    },
                )
                // The keyboard's action key says the same: search for an engine, send to an agent.
                val toWeb = LauncherStyle.searchEngine != null || !linux
                val shown = if (listening) speech.text else text
                // Text set from outside (a shortcut's "/", what was heard, a cleared bar) puts the cursor at its end, so
                // typing goes on after it rather than before.
                var field by remember { mutableStateOf(TextFieldValue(shown, TextRange(shown.length))) }
                if (field.text != shown) field = TextFieldValue(shown, TextRange(shown.length))
                BasicTextField(
                    value = field,
                    onValueChange = {
                        field = it
                        if (!listening) state.query = it.text
                        speech.error = null
                    },
                    readOnly = listening,
                    maxLines = 5,
                    textStyle = Mono.copy(fontSize = Mono.fontSize * 1.3f, color = if (listening) Palette.accent else Palette.foreground),
                    cursorBrush = SolidColor(Palette.accent),
                    keyboardOptions = KeyboardOptions(imeAction = if (toWeb) ImeAction.Search else ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }, onSearch = { submit() }),
                    modifier =
                        Modifier
                            .weight(1f)
                            .focusRequester(focus)
                            .onFocusChanged {
                                focused = it.isFocused
                                // Tapped (or Super+A): the panel opens, which answers with a haptic. Mid-swipe it's already showing.
                                if (it.isFocused) if (!panelShown) state.open() else tapHaptics.tick()
                            }
                            // Esc closes the app list, as Back does, before the soft keyboard can keep it to itself.
                            .onInterceptKeyBeforeSoftKeyboard { e ->
                                if (e.key != Key.Escape || !panelShown) return@onInterceptKeyBeforeSoftKeyboard false
                                if (e.type == KeyEventType.KeyUp) {
                                    focusManager.clearFocus()
                                    state.close()
                                }
                                true
                            }
                            // A hardware Enter submits; Shift+Enter starts a new line. Tab and the arrows move the highlight;
                            // with nothing typed there's none, and Up or Tab goes on into the list, to its apps.
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                val oneLine = '\n' !in text
                                when {
                                    e.key == Key.Enter && !e.isShiftPressed -> submit()
                                    text.isBlank() && panelShown && (e.key == Key.Tab || e.key == Key.DirectionUp) ->
                                        focusManager.moveFocus(if (e.key == Key.Tab) FocusDirection.Previous else FocusDirection.Up)
                                    e.key == Key.Tab -> pick(if (e.isShiftPressed) -1 else 1)
                                    e.key == Key.DirectionUp && oneLine -> pick(1)
                                    e.key == Key.DirectionDown && oneLine -> pick(-1)
                                    else -> return@onPreviewKeyEvent false
                                }
                                true
                            },
                    // Padding inside the field, so the bar's full height takes taps.
                    decorationBox = { inner ->
                        // A big, easy target: search is how this launcher gets around.
                        Box(Modifier.padding(vertical = 19.dp)) {
                        if (shown.isEmpty()) {
                            val hint =
                                when {
                                    listening -> "Listening…"
                                    speech.error != null -> speech.error.orEmpty()
                                    else -> inAppSearch(runtime, state.appSearch)?.let { "Search ${it.second.label}" } ?: if (toWeb || agent == null) "Search" else "Ask $ASSISTANT"
                                }
                            BasicText(hint, style = Mono.copy(color = Palette.muted, fontSize = Mono.fontSize * 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        inner()
                        }
                    },
                )
                MicButton(
                    listening = listening,
                    // A tap dictates into the field and stops at the next pause; another tap stops it sooner.
                    onTap = { if (speech.listening) speech.stop() else talk(hold = false) },
                    onHold = { talk(hold = true) },
                    onRelease = { if (speech.listening) speech.stop() },
                    onCancel = {
                        speech.cancel()
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    level = { level.value },
                )
            }
            }
            // Input level along the bottom edge while listening with the field (hold-to-talk); the waveform shows it otherwise.
            if (listening && !voice) {
                val accent = Palette.accent
                Box(
                    Modifier.matchParentSize().drawBehind {
                        val h = 3.dp.toPx()
                        drawRect(accent, Offset(0f, size.height - h), Size(size.width * (0.05f + 0.95f * level.value), h))
                    },
                )
            }
        }
    }
}

/**
 * A card's outline with its rounded corners on one side and the other side left open, where it meets another card:
 * the list's (open at its bottom) and the bar's while joined to it (open at its top) make one outline between them.
 */
internal fun openOutline(
    size: androidx.compose.ui.geometry.Size,
    radius: Float,
    stroke: Float,
    openTop: Boolean,
) = androidx.compose.ui.graphics.Path().apply {
    val s = stroke / 2
    val w = size.width - s
    val h = size.height - s
    val r = radius - s
    if (openTop) {
        moveTo(s, 0f)
        lineTo(s, h - r)
        arcTo(androidx.compose.ui.geometry.Rect(s, h - 2 * r, s + 2 * r, h), 180f, -90f, false)
        lineTo(w - r, h)
        arcTo(androidx.compose.ui.geometry.Rect(w - 2 * r, h - 2 * r, w, h), 90f, -90f, false)
        lineTo(w, 0f)
    } else {
        moveTo(s, size.height)
        lineTo(s, s + r)
        arcTo(androidx.compose.ui.geometry.Rect(s, s, s + 2 * r, s + 2 * r), 180f, 90f, false)
        lineTo(w - r, s)
        arcTo(androidx.compose.ui.geometry.Rect(w - 2 * r, s, w, s + 2 * r), 270f, 90f, false)
        lineTo(w, size.height)
    }
}

/**
 * The bar's card with [covered] px of a card risen out of it above (the app list, a sheet, the chat): its top corners
 * carry on that card's rounded ones at every height, so the two outlines meet as one card's and a curve never ends on a
 * square corner. Round with nothing above, square once a whole corner's height has risen.
 */
internal fun barShape(covered: Float): Shape = if (covered <= 0f) LoneBar else BarUnder(covered)

/** [barShape]'s outline [s] in from its edges, as a path to cut or draw; [open] leaves out the top edge (the seam). */
internal fun barOutlinePath(
    size: androidx.compose.ui.geometry.Size,
    radius: Float,
    covered: Float,
    s: Float = 0f,
    open: Boolean = false,
) = barPath(size, radius, covered, s, open)

/** [barShape]'s outline as a line [stroke] wide: open along the top where it meets the card above, all round alone. */
internal fun barStroke(
    size: androidx.compose.ui.geometry.Size,
    radius: Float,
    covered: Float,
    stroke: Float,
) = barPath(size, radius, covered, stroke / 2, open = covered > 0f)

private class BarUnder(
    private val covered: Float,
) : Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ) = androidx.compose.ui.graphics.Outline.Generic(barPath(size, with(density) { BarCorner.toPx() }, covered, 0f, open = false))
}

/**
 * The bar's outline, [s] in from its edges: its bottom corners round, its top ones the lower part of a corner of
 * [radius] whose top is [covered] px above it (where the card above's rounded corner began), so it goes on from that
 * curve; [open] leaves out the top edge, which is the seam.
 */
private fun barPath(
    size: androidx.compose.ui.geometry.Size,
    radius: Float,
    covered: Float,
    s: Float,
    open: Boolean,
) = androidx.compose.ui.graphics.Path().apply {
    val w = size.width - s
    val h = size.height - s
    val r = radius - s
    // How far down into the bar the corners' curve still reaches, and where it meets the top edge.
    val dip = (r - covered).coerceIn(0f, r)
    val inset = s + r - kotlin.math.sqrt(r * r - dip * dip)
    val sweep = Math.toDegrees(kotlin.math.asin((dip / r).toDouble())).toFloat()
    moveTo(inset, s)
    if (dip > 0f) arcTo(androidx.compose.ui.geometry.Rect(s, s + dip - r, s + 2 * r, s + dip + r), 180f + sweep, -sweep, false)
    lineTo(s, h - r)
    arcTo(androidx.compose.ui.geometry.Rect(s, h - 2 * r, s + 2 * r, h), 180f, -90f, false)
    lineTo(w - r, h)
    arcTo(androidx.compose.ui.geometry.Rect(w - 2 * r, h - 2 * r, w, h), 90f, -90f, false)
    lineTo(w, s + dip)
    if (dip > 0f) arcTo(androidx.compose.ui.geometry.Rect(w - 2 * r, s + dip - r, w, s + dip + r), 0f, -sweep, false)
    if (!open) close()
}


internal val BarCorner = 28.dp
private val LoneBar = RoundedCornerShape(BarCorner)

/** How long why voice didn't work stays in the field, in ms. */
private const val SPEECH_ERROR_MS = 3000L

/** How long a press on the mic waits before it counts as hold-to-talk rather than a tap or a passing swipe. */
private const val HOLD_MILLIS = 250L

/**
 * Tap to dictate, or hold to talk and release to send. Nothing starts until the press
 * is clearly one or the other: a swipe that only passes over the button (Back from
 * the screen edge, a page swipe) moves away first and is left alone.
 * Sliding well off the button while holding cancels, like voice messages in chat apps.
 */
@Composable
internal fun MicButton(
    listening: Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
    /** The voice's loudness (0..1) while listening; read only when drawing. */
    level: () -> Float = { 0f },
) {
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    val accent = Palette.accent
    Box(
        Modifier
            .size(PromptBarHeight)
            // Listening: a filled circle in a halo that swells with the voice.
            .drawBehind {
                if (!listening) return@drawBehind
                val r = size.minDimension / 2
                drawCircle(accent.copy(alpha = 0.3f), radius = r * (0.78f + 0.22f * level().coerceIn(0f, 1f)))
                drawCircle(accent, radius = r * 0.7f)
            }.pointerInput(Unit) {
                val slop = 64.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    // true: released in time (a tap). false: moved, or taken by another gesture. null: still held.
                    val early =
                        withTimeoutOrNull<Boolean>(HOLD_MILLIS) {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                                if (change.isConsumed) return@withTimeoutOrNull false
                                if (!change.pressed) return@withTimeoutOrNull true
                                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull false
                            }
                            @Suppress("UNREACHABLE_CODE")
                            false
                        }
                    when (early) {
                        true -> tap()
                        false -> return@awaitEachGesture
                        null -> {
                            hold()
                            var cancelled = false
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) {
                                    if (!cancelled) release()
                                    break
                                }
                                val p = change.position
                                val outside = p.x < -slop || p.y < -slop || p.x > size.width + slop || p.y > size.height + slop
                                if (outside && !cancelled) {
                                    cancelled = true
                                    cancel()
                                }
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { MicIcon(if (listening) Palette.background else Palette.muted) }
}

/** The microphone glyph, as AI apps' voice buttons show it. */
@Composable
internal fun MicIcon(color: Color) = Image(Icons.Mic, null, Modifier.size(24.dp), colorFilter = ColorFilter.tint(color))

/**
 * The bar while dictating, as AI apps' voice input: what's heard so far over a waveform that moves with the voice,
 * with cancel and send, on the bar's glass so it reads as the same pill. Home's search bar and the chat's both turn
 * into it on a tap of the mic.
 */
@Composable
internal fun VoiceBar(
    heard: String,
    /** The voice's loudness (0..1); read only when drawing. */
    level: () -> Float,
    onCancel: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) = Box(modifier.frame(2.dp, Palette.accent, radius = 28.dp)) {
    Glass()
    VoiceRow(heard, level, onCancel, onSend)
}

/**
 * [VoiceBar]'s inside, for a card that has its own glass: cancel, the waveform with what's heard over it (its latest
 * words, on one line), and send. Exactly the field's height, so the card around it doesn't move as voice starts.
 */
@Composable
internal fun VoiceRow(
    heard: String,
    level: () -> Float,
    onCancel: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) = Row(modifier.fillMaxWidth().height(PromptBarHeight + 16.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    RoundButton(Icons.Close, "cancel", Palette.foreground.copy(alpha = 0.08f), Palette.foreground, onCancel)
    // What's heard on its own line, the wave shrinking under it to make room, rather than the one over the other.
    val wave by animateDpAsState(if (heard.isBlank()) 32.dp else 14.dp, label = "wave")
    Column(Modifier.weight(1f).padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (heard.isNotBlank()) {
            BasicText(heard, Modifier.fillMaxWidth().padding(bottom = 6.dp), style = Mono.copy(fontSize = Mono.fontSize * 1.1f, color = Palette.foreground, textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.StartEllipsis)
        }
        Waveform(level, Modifier.fillMaxWidth().height(wave))
    }
    RoundButton(Icons.Send, "send", Palette.accent, Palette.background, onSend)
}

/**
 * The voice as a row of bars in one color, highest in the middle, swelling and settling smoothly with its loudness
 * and moving a little on their own, so it's plain the phone listens even in a pause.
 */
@Composable
internal fun Waveform(
    level: () -> Float,
    modifier: Modifier,
) {
    val color = Palette.accent
    // Smoothed loudness and time, kept in plain holders and moved each frame; the canvas reads them as it draws.
    var smooth by remember { mutableFloatStateOf(0f) }
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = (now - last) / 1e9f
                last = now
                time += dt
                // Rises quickly with the voice, falls back gently.
                val target = level().coerceIn(0f, 1f)
                val rate = if (target > smooth) 18f else 6f
                smooth += (target - smooth) * (rate * dt).coerceAtMost(1f)
            }
        }
    }
    Canvas(modifier.height(32.dp)) {
        val bars = WAVE_BARS
        val step = size.width / bars
        val w = (step * 0.42f).coerceAtMost(4.dp.toPx())
        for (i in 0 until bars) {
            // Highest in the middle, a gentle ripple across.
            val center = 1f - abs((i + 0.5f) / bars * 2f - 1f)
            val ripple = 0.75f + 0.25f * kotlin.math.sin(time * 6f + i * 0.7f)
            val h = (0.12f + 0.88f * smooth * (0.35f + 0.65f * center) * ripple) * size.height
            drawRoundRect(color, topLeft = Offset(i * step + (step - w) / 2, (size.height - h) / 2), size = Size(w, h), cornerRadius = CornerRadius(w / 2))
        }
    }
}

private const val WAVE_BARS = 28

/** A round button with a glyph, as AI apps' send and stop buttons: a 40 circle in a 48 one that takes the tap. */
@Composable
internal fun RoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    fill: androidx.compose.ui.graphics.Color,
    tint: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) = Box(
    remember { MutableInteractionSource() }.let { press ->
        Modifier.size(48.dp).pressScale(press).clip(CircleShape).clickable(press, LocalIndication.current, onClick = onClick).padding(4.dp).clip(CircleShape).background(fill)
    },
    contentAlignment = Alignment.Center,
) { Image(icon, description, Modifier.size(22.dp), colorFilter = ColorFilter.tint(tint)) }

/**
 * Where Enter sends what's typed, at the start of the bar: an agent (with Linux) or a search engine, opened in
 * the default browser, shown by its icon alone (the agent's logo, or a magnifier for the web). Tapping it lists both,
 * as a Google dropdown menu; the keyboard stays up meanwhile.
 */
@Composable
private fun AgentPicker(
    runtime: Runtime,
    linux: Boolean,
    /** An app picked to search in, shown in the agent's or engine's place. */
    app: dev.omalauncher.AndroidApp?,
    onManage: () -> Unit,
    /** Without Linux: its install sheet, which brings the agents. */
    onSetUp: () -> Unit,
    /** An agent or engine picked: where Enter goes now. */
    onPicked: () -> Unit,
) {
    val store = runtime.agents
    val agent = store.default.takeIf { linux }
    val engine = LauncherStyle.searchEngine
    var open by remember { mutableStateOf(false) }
    BackHandler(enabled = open) { open = false }
    // A tap on the pill with the menu open closes it as a tap outside it; it mustn't open it again right away.
    var closedAt by remember { mutableLongStateOf(0L) }
    // The room above the pill, in the window: a long menu scrolls in it rather than covering the bar.
    var room by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    // Named as the menu names it, for screen readers. With Linux but no agent and no engine, Enter offers to get an agent.
    val label = engine?.label ?: agent?.name ?: if (linux) "Agent" else "Web"
    Box(Modifier.onGloballyPositioned { room = it.boundsInWindow().top.toInt() }) {
        // One color, as the bar's other icons: the agent or a magnifier, and a small chevron saying it can change.
        Row(
            Modifier
                .heightIn(min = 48.dp)
                .clip(CircleShape)
                .clickable(onClickLabel = "Change where search goes") { if (SystemClock.uptimeMillis() - closedAt > 500) open = true }
                .semantics { contentDescription = label }
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The picked one's own mark, so the icon says which it is; gray, as the bar's other icons.
            when {
                app != null -> AppMark(runtime, app, Palette.muted)
                engine != null -> TargetIcon(engine.label, tint = Palette.muted)
                agent != null -> TargetIcon(ASSISTANT, tint = Palette.muted)
                else -> Image(if (linux) Icons.Agent else Icons.Search, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(Palette.muted))
            }
            // Down while closed, up while the menu is open above the bar.
            val turn by animateFloatAsState(if (open) 0f else 180f, Motion.fastSpatial(), label = "chevron")
            Image(Icons.Chevron, null, Modifier.padding(start = 2.dp).size(14.dp).graphicsLayer { rotationZ = turn }, colorFilter = ColorFilter.tint(Palette.muted))
        }
        if (open) {
            fun pick(choose: () -> Unit) {
                open = false
                choose()
            }
            // Not focusable, so the field keeps the keyboard; a tap outside or Back closes it.
            Popup(
                popupPositionProvider = AboveAnchor,
                onDismissRequest = {
                    open = false
                    closedAt = SystemClock.uptimeMillis()
                },
            ) {
                val shape = RoundedCornerShape(16.dp)
                Column(
                    Modifier
                        .width(256.dp)
                        .heightIn(max = with(density) { room.toDp() - 24.dp }.coerceAtLeast(160.dp))
                        .padding(4.dp)
                        // A hairline, as the app menus have: a shadow would be cut off at the popup's edge.
                        .border(1.dp, Palette.border, shape)
                        .clip(shape)
                        .background(Palette.popover)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp),
                ) {
                    val agents = if (linux) store.installed else emptyList()
                    if (!linux) {
                        // Agents run in Linux: the way to them, said for what it does.
                        PickerLabel("Agents")
                        PickerRow("Set up assistant", picked = false, icon = Icons.Agent) { pick(onSetUp) }
                    } else if (agents.isNotEmpty()) {
                        PickerLabel("Agents")
                        for (a in agents) {
                            // One agent is just the assistant; with more, each by its name, as they're what's picked.
                            val label = if (agents.size == 1) ASSISTANT else a.name
                            PickerRow(label, engine == null && a.bin == agent?.bin, lead = { TargetIcon(label, size = 20.dp) }) {
                                pick {
                                    store.choose(a)
                                    runtime.themes.setSearchEngine(null)
                                    onPicked()
                                }
                            }
                        }
                    }
                    // Search engines: Enter opens the results in the default browser.
                    PickerLabel("Search engines")
                    for (e in SearchEngine.entries) PickerRow(e.label, e == engine, lead = { TargetIcon(e.label, size = 20.dp) }) {
                        pick {
                            runtime.themes.setSearchEngine(e)
                            onPicked()
                        }
                    }
                    Box(Modifier.padding(vertical = 8.dp).fillMaxWidth().height(1.dp).background(Palette.border))
                    PickerRow("Search and agents", picked = false, icon = Icons.Gear) { pick(onManage) }
                }
            }
        }
    }
}

/** A group's label in a menu: accent, small, as section labels are. */
@Composable
private fun PickerLabel(text: String) =
    BasicText(text, Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 4.dp), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small, fontWeight = FontWeight.SemiBold))

/** A menu choice, 48 tall: the picked one on a tonal fill with a check, as Google's menus mark it. */
@Composable
private fun PickerRow(
    label: String,
    picked: Boolean,
    icon: ImageVector? = null,
    /** In place of [icon]: an agent's or an engine's mark. */
    lead: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (picked) Modifier.background(Palette.tonal) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (lead != null) {
            Box(Modifier.padding(end = 12.dp).size(24.dp), contentAlignment = Alignment.Center) { lead() }
        } else if (icon != null) {
            Image(icon, null, Modifier.padding(end = 12.dp).size(20.dp), colorFilter = ColorFilter.tint(Palette.foreground))
        }
        BasicText(
            label,
            Modifier.weight(1f),
            style = Mono.copy(fontSize = TextSize.Item, fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (picked) Image(Icons.Check, "picked", Modifier.padding(start = 12.dp).size(20.dp), colorFilter = ColorFilter.tint(Palette.foreground))
    }
}

/** Opens a popup just above its anchor, kept on screen: the bar sits at the bottom. */
private object AboveAnchor : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset(
        anchorBounds.left.coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0),
        (anchorBounds.top - popupContentSize.height).coerceAtLeast(0),
    )
}
