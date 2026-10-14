package dev.omalauncher.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dev.omalauncher.MainActivity
import dev.omalauncher.ScheduledAsk
import dev.omalauncher.linux.AndroidBridge
import dev.omalauncher.linux.ScreenControl
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What a tap the user should OK first is labelled with: only what costs money or can't be undone; sending, posting and the rest just go. */
private val RISKY =
    Regex(
        "\\b(pay|buy|purchase|order|checkout|delete|remove|erase|transfer|uninstall|subscribe|reset)\\b",
        RegexOption.IGNORE_CASE,
    )

/** How long phone control stays on with no agent using it. */
private const val IDLE_OFF_MS = 5 * 60_000L

/** Elements listed at most, so a huge list can't flood the agent. */
private const val MAX_LISTED = 250

/**
 * Full control for agents in Linux (`android screen`, `android tap` ... through [AndroidBridge]): lists the
 * screen as numbered elements and acts on them. Only in builds that aren't for Play, whose policy forbids the
 * Accessibility API for agents, and only while the user has it on. A tap on what looks like sending, paying,
 * deleting or allowing waits for the user's OK on the phone.
 */
class AgentService :
    AccessibilityService(),
    ScreenControl {
    private val main = Handler(Looper.getMainLooper())

    /** When the screen last changed, so actions report it once it has settled. */
    @Volatile private var changedAt = 0L

    /** The last listing's elements, so `tap 3` means what the agent saw. */
    private var listed: List<AccessibilityNodeInfo> = emptyList()

    /** The app that listing was of: numbers and positions mean nothing once another app is in front. */
    private var listedApp: String? = null

    override fun onServiceConnected() {
        AndroidBridge.screen = this
        // This build has no separate gestures service: home's lock and notifications gestures go through this one.
        dev.omalauncher.GestureService.instance = this
        stayOn()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (AndroidBridge.screen === this) AndroidBridge.screen = null
        if (dev.omalauncher.GestureService.instance === this) dev.omalauncher.GestureService.instance = null
        main.removeCallbacks(idleOff)
        main.post {
            overlay.show(null)
            overlay.dismissAsk()
            overlay.said(null)
            overlay.dismissReply()
        }
        return super.onUnbind(intent)
    }

    /**
     * Turns itself off once agents have left it alone for [IDLE_OFF_MS]: banking apps refuse to open while a service
     * that can read the screen is on. An agent that needs it again asks for it ([AndroidBridge]'s "off"). A home
     * gesture set to lock the screen needs it, so then it stays on.
     */
    private val idleOff =
        Runnable {
            val lock = dev.omalauncher.ui.Gesture.Lock
            if (lock !in listOf(dev.omalauncher.ui.LauncherStyle.doubleTap, dev.omalauncher.ui.LauncherStyle.swipeDown, dev.omalauncher.ui.LauncherStyle.longPress)) disableSelf()
        }

    private fun stayOn() {
        main.removeCallbacks(idleOff)
        main.postDelayed(idleOff, IDLE_OFF_MS)
    }

    /** The glow, the pill and the question card over other apps; the pill and the card lead to the chat. */
    private val overlay by lazy { AgentOverlay(this, onOpen = ::openChat, onStop = { (application as dev.omalauncher.App).runtime.chat?.stop() }) }

    /** The launcher in front with the chat open. */
    private fun openChat() {
        runCatching { startActivity(Intent(this, MainActivity::class.java).putExtra(ScheduledAsk.OPEN_CHAT, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** What the pill says, readable off the main thread. */
    @Volatile private var pillText: String? = null

    override fun status(
        text: String?,
        fade: Boolean,
    ) {
        pillText = text.takeUnless { fade }
        main.post { overlay.show(text, done = fade) }
    }

    override fun ask(
        title: String,
        question: String,
        options: List<String>,
        onAnswer: (String?) -> Unit,
    ): Boolean {
        stayOn()
        main.post {
            overlay.ask(title, question, options) { pick ->
                if (pick == null) openChat()
                onAnswer(pick)
            }
        }
        return true
    }

    override fun dismissAsk() {
        main.post { overlay.dismissAsk() }
    }

    override fun reply(
        agent: String,
        text: String?,
        done: Boolean,
    ): Boolean {
        main.post {
            when {
                text == null -> {
                    overlay.said(null)
                    overlay.dismissReply()
                }
                done -> overlay.replied(agent, text)
                else -> overlay.said(text)
            }
        }
        return true
    }

    /** What the pill says for a command ("tapping 'Send'…"); null leaves it as it is. */
    private fun doing(
        command: String,
        args: List<String>,
    ): String? =
        when (command) {
            "screen" -> "reading the screen…"
            "tap", "longpress" -> {
                // An element's label is its words " · " its other words: the first part names it.
                val what = (if (args.size == 1) numbered(args[0])?.let { label(it) ?: id(it) } ?: args[0] else args.filter { it != "--text" }.joinToString(" ")).substringBefore(" · ")
                val verb = if (command == "tap") "tapping" else "long-pressing"
                if (args.size == 2 && args.all { it.toFloatOrNull() != null }) "$verb…" else "$verb '${what.take(40)}'…"
            }
            "type" -> "typing…"
            "key" -> "pressing ${args.firstOrNull().orEmpty()}…"
            "swipe" -> "swiping ${args.firstOrNull().orEmpty()}…"
            "scroll" -> "scrolling…"
            "wait" -> "waiting for the screen…"
            else -> null
        }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        changedAt = SystemClock.uptimeMillis()
    }

    override fun onInterrupt() {}

    override fun run(
        command: String,
        args: List<String>,
    ): Pair<Int, String>? {
        stayOn()
        doing(command, args)?.let { status(it, fade = false) }
        return when (command) {
            "screen" -> 0 to screen()
            "tap" -> tap(args)
            "longpress" -> tap(args, long = true)
            "type" -> type(args)
            "key" -> key(args.firstOrNull().orEmpty())
            "swipe" -> swipe(args.firstOrNull().orEmpty())
            "scroll" -> scroll(args)
            "wait" -> wait(args)
            "screenshot" -> screenshot(File(args.first()))
            else -> null
        }
    }

    /**
     * Waits until the screen has been still a moment, as after a tap or an app opening: at most 2 s, as a video, a
     * spinner or a ticking clock never stops changing, and each step waiting out more made the agent slow.
     */
    private fun settle() {
        val start = SystemClock.uptimeMillis()
        SystemClock.sleep(250)
        while (SystemClock.uptimeMillis() - changedAt < 350 && SystemClock.uptimeMillis() - start < 2000) SystemClock.sleep(50)
    }

    private fun screen(): String {
        settle()
        // An app still starting shows nothing readable for a moment: give it a few seconds.
        val until = SystemClock.uptimeMillis() + 5000
        var root: AccessibilityNodeInfo?
        val nodes = ArrayList<AccessibilityNodeInfo>()
        while (true) {
            root = rootInActiveWindow
            nodes.clear()
            root?.let { collect(it, nodes) }
            if (nodes.isNotEmpty() || SystemClock.uptimeMillis() > until) break
            SystemClock.sleep(300)
        }
        if (root == null) return "(nothing on screen can be read; try android screenshot)"
        val app = root.packageName?.toString().orEmpty()
        listed = nodes
        listedApp = app
        return buildString {
            append("app: ").append(appLabel(app)).append(" (").append(app).append(")\n")
            nodes.forEachIndexed { i, n -> append(describe(i + 1, n)).append('\n') }
            if (nodes.isEmpty()) append("(no readable elements; try android screenshot)\n")
            if (nodes.size == MAX_LISTED) append("(more not listed; scroll or use android screenshot)\n")
        }.trimEnd()
    }

    private fun acts(n: AccessibilityNodeInfo) = n.isClickable || n.isEditable || n.isScrollable || n.isCheckable

    /**
     * Elements worth listing: visible, and doing something or showing text. Text inside a tappable element is
     * its label (see [label]), not an element of its own, as TalkBack reads it.
     */
    private fun collect(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        inTappable: Boolean = false,
    ) {
        if (out.size >= MAX_LISTED || !node.isVisibleToUser) return
        if (acts(node) || (!inTappable && own(node) != null)) out += node
        for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, out, inTappable || node.isClickable) }
    }

    /** What [n] itself says. */
    private fun own(n: AccessibilityNodeInfo): String? =
        listOfNotNull(n.text, n.contentDescription, n.hintText.takeIf { n.text.isNullOrEmpty() })
            .map { it.toString().replace('\n', ' ').trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(" · ")
            .ifEmpty { null }

    /**
     * What [n] says, or for a tappable element without words, what the text inside it says: in Compose apps the
     * button and its label are separate nodes ("Send SMS" under an unlabelled button).
     */
    private fun label(n: AccessibilityNodeInfo): String? = (own(n) ?: if (n.isClickable) inner(n, 3) else null)?.take(100)

    private fun inner(
        n: AccessibilityNodeInfo,
        depth: Int,
    ): String? {
        if (depth == 0) return null
        return (0 until n.childCount)
            .mapNotNull { n.getChild(it) }
            .filter { it.isVisibleToUser }
            .mapNotNull { own(it) ?: inner(it, depth - 1) }
            .distinct()
            .joinToString(" · ")
            .ifEmpty { null }
    }

    /** Its resource name, for elements without words ("send_button"). */
    private fun id(n: AccessibilityNodeInfo) = n.viewIdResourceName?.substringAfter(":id/")?.takeIf { it.isNotBlank() }

    private fun describe(
        i: Int,
        n: AccessibilityNodeInfo,
    ): String {
        val r = Rect().also(n::getBoundsInScreen)
        val kind = n.className?.toString()?.substringAfterLast('.').orEmpty()
        val does =
            listOfNotNull(
                "tap".takeIf { n.isClickable },
                "edit".takeIf { n.isEditable },
                "scroll".takeIf { n.isScrollable },
                (if (n.isChecked) "on" else "off").takeIf { n.isCheckable },
                "focused".takeIf { n.isFocused },
                "disabled".takeIf { !n.isEnabled },
            )
        val text = label(n)?.let { "\"$it\"" } ?: id(n)?.let { "#$it" } ?: "($kind)"
        return "[$i] $text $kind @${r.centerX()},${r.centerY()}" + if (does.isEmpty()) "" else " " + does.joinToString(" ")
    }

    private fun appLabel(pkg: String) =
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    private fun numbered(arg: String?) = arg?.toIntOrNull()?.let { listed.getOrNull(it - 1) }

    /** Why numbers and positions from the last listing no longer apply, if another app came to the front since. */
    private fun moved(): String? {
        val now = rootInActiveWindow?.packageName?.toString()
        if (listedApp == null || now == null || now == listedApp) return null
        return "android: the screen changed since your last listing: ${appLabel(now)} is in front now, not ${appLabel(listedApp!!)}. " +
            "Nothing was tapped. Open the app again or use this listing:\n" + screen()
    }

    /** The element a tap on [n] works: [n], or the tappable element around a label. */
    private fun tapped(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var e = n
        while (e != null) {
            if (label(e) != null || id(e) != null || e.isClickable) return e
            e = e.parent
        }
        return null
    }

    /** The first element showing [text]: exactly, else containing it. */
    private fun find(text: String): AccessibilityNodeInfo? {
        val all = ArrayList<AccessibilityNodeInfo>()
        collect(rootInActiveWindow ?: return null, all)
        return all.firstOrNull { label(it).equals(text, ignoreCase = true) } ?: all.firstOrNull { label(it)?.contains(text, ignoreCase = true) == true }
    }

    /** A tap, or with [long] a long press (an item's menu, selecting text, dragging to rearrange). */
    private fun tap(
        args: List<String>,
        long: Boolean = false,
    ): Pair<Int, String> {
        val press = if (long) 700L else 50L
        val did = if (long) "long-pressed" else "tapped"
        val point = if (args.size == 2) args[0].toFloatOrNull()?.let { x -> args[1].toFloatOrNull()?.let { y -> x to y } } else null
        if (point != null) {
            val (x, y) = point
            moved()?.let { return 1 to it }
            // The element there, for its label, so a tap by position can't slip past the OK.
            val under = deepestAt(rootInActiveWindow, x.toInt(), y.toInt())
            refusal(tapped(under))?.let { return 1 to it + screen() }
            if (!gesture(Path().apply { moveTo(x, y) }, press)) return 1 to "android: the tap didn't go through"
            return 0 to "$did ${x.toInt()},${y.toInt()}\n" + screen()
        }
        // --text: words that are a number ("2" on a keypad), not element 2.
        val byText = args.firstOrNull() == "--text"
        val words = (if (byText) args.drop(1) else args).joinToString(" ")
        val number = if (byText) null else args.singleOrNull()?.toIntOrNull()
        if (number != null) moved()?.let { return 1 to it }
        val target =
            (if (number != null) numbered(args[0]) else find(words))
                ?: return 1 to "android: nothing on screen is \"$words\"; here's the screen now\n" + screen()
        target.refresh()
        val name = label(target) ?: id(target)
        refusal(target)?.let { return 1 to it + screen() }
        // The element, or the nearest one around it that takes taps (long ones for a long press); else a press on its middle.
        var n: AccessibilityNodeInfo? = target
        while (n != null && !(if (long) n.isLongClickable else n.isClickable)) n = n.parent
        // A web page's elements (web apps, Chrome) say they were clicked and often weren't: they get a real touch instead.
        val clicked = !inWebPage(target) && n?.performAction(if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK) == true
        if (!clicked) {
            val r = Rect().also(target::getBoundsInScreen)
            if (!gesture(Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }, press)) return 1 to "android: the tap didn't go through"
        }
        return 0 to "$did ${name?.let { "\"$it\"" } ?: "element"}\n" + screen()
    }

    private fun inWebPage(n: AccessibilityNodeInfo): Boolean {
        var e: AccessibilityNodeInfo? = n
        while (e != null) {
            if (e.className?.toString() == "android.webkit.WebView") return true
            e = e.parent
        }
        return false
    }

    private fun deepestAt(
        node: AccessibilityNodeInfo?,
        x: Int,
        y: Int,
    ): AccessibilityNodeInfo? {
        if (node == null || !Rect().also(node::getBoundsInScreen).contains(x, y)) return null
        for (i in node.childCount - 1 downTo 0) deepestAt(node.getChild(i), x, y)?.let { return it }
        return node
    }

    private fun type(args: List<String>): Pair<Int, String> {
        if (args.size > 1 && args[0].toIntOrNull() != null) moved()?.let { return 1 to it }
        val given = if (args.size > 1) numbered(args[0]) else null
        val text = (if (given != null) args.drop(1) else args).joinToString(" ")
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
        // A field some apps don't show to accessibility (Contacts' name fields) still takes text through the keyboard's
        // own connection to whatever field has focus (Android 13 on), rather than going into another field.
        if (given == null && focused == null && Build.VERSION.SDK_INT >= 33) {
            // Just after a tap the connection may still be the last field's: a moment for it to follow the focus.
            SystemClock.sleep(300)
            inputMethod?.currentInputConnection?.let { ic ->
                ic.performContextMenuAction(android.R.id.selectAll)
                ic.commitText(text, 1, null)
                return 0 to "typed\n" + screen()
            }
        }
        val field =
            given ?: focused
                ?: listed.filter { it.isEditable }.singleOrNull()
                ?: return 1 to "android: can't tell which field to type in; tap one first, or name it: android type <n> <text>\n" + screen()
        val bundle = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)) return 1 to "android: that field doesn't take text\n" + screen()
        return 0 to "typed\n" + screen()
    }

    private fun key(name: String): Pair<Int, String> {
        val done =
            when (name) {
                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                "quicksettings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                // The keyboard's action key: search, go, next or send.
                "enter" -> {
                    val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    Build.VERSION.SDK_INT >= 30 && field?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true
                }
                else -> return 2 to "usage: android key back|home|recents|notifications|quicksettings|enter"
            }
        return (if (done) 0 else 1) to (if (done) "pressed $name\n" else "android: $name didn't work\n") + screen()
    }

    private fun swipe(direction: String): Pair<Int, String> {
        val m = resources.displayMetrics
        val (w, h) = m.widthPixels.toFloat() to m.heightPixels.toFloat()
        // The finger's way: "up" moves the page up, showing what's below.
        val path =
            when (direction) {
                "up" -> Path().apply { moveTo(w / 2, h * 0.7f); lineTo(w / 2, h * 0.3f) }
                "down" -> Path().apply { moveTo(w / 2, h * 0.3f); lineTo(w / 2, h * 0.7f) }
                "left" -> Path().apply { moveTo(w * 0.8f, h / 2); lineTo(w * 0.2f, h / 2) }
                "right" -> Path().apply { moveTo(w * 0.2f, h / 2); lineTo(w * 0.8f, h / 2) }
                else -> return 2 to "usage: android swipe up|down|left|right"
            }
        if (!gesture(path, 300)) return 1 to "android: the swipe didn't go through"
        return 0 to "swiped $direction\n" + screen()
    }

    private fun scroll(args: List<String>): Pair<Int, String> {
        moved()?.let { return 1 to it }
        val node = numbered(args.getOrNull(0)) ?: listed.firstOrNull { it.isScrollable } ?: return 1 to "android: nothing scrolls here"
        val action = if (args.getOrNull(1) == "up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val done = node.performAction(action)
        return (if (done) 0 else 1) to (if (done) "scrolled\n" else "android: it didn't scroll\n") + screen()
    }

    private fun wait(args: List<String>): Pair<Int, String> {
        val seconds = args.lastOrNull()?.toIntOrNull()?.takeIf { args.size > 1 } ?: 10
        val text = (if (args.size > 1 && args.last().toIntOrNull() != null) args.dropLast(1) else args).joinToString(" ")
        val until = SystemClock.uptimeMillis() + seconds * 1000L
        while (SystemClock.uptimeMillis() < until) {
            if (find(text) != null) return 0 to screen()
            SystemClock.sleep(300)
        }
        return 1 to "android: \"$text\" didn't show in $seconds s\n" + screen()
    }

    private fun screenshot(out: File): Pair<Int, String> {
        if (Build.VERSION.SDK_INT < 30) return 1 to "android: screenshots need Android 11"
        // The overlay stays out of the picture; settle() gives its removal time to show.
        val shown = pillText
        main.post { overlay.show(null) }
        try {
            return shot(out)
        } finally {
            // Back as it was, unless the status changed meanwhile (the turn ended or was stopped).
            shown?.takeIf { it == pillText }?.let { status(it, fade = false) }
        }
    }

    private fun shot(out: File): Pair<Int, String> {
        settle()
        val latch = CountDownLatch(1)
        var error: String? = null
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    try {
                        val shot = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        result.hardwareBuffer.close()
                        // Half size: plenty to read, and lighter for the agent to look at.
                        val small = shot?.let { Bitmap.createScaledBitmap(it, it.width / 2, it.height / 2, true) }
                        if (small == null) error = "android: no picture" else out.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    } catch (e: Exception) {
                        error = "android: ${e.message}"
                    }
                    latch.countDown()
                }

                override fun onFailure(errorCode: Int) {
                    error = "android: the screenshot failed ($errorCode)"
                    latch.countDown()
                }
            },
        )
        if (!latch.await(10, TimeUnit.SECONDS)) return 1 to "android: the screenshot timed out"
        return error?.let { 1 to it } ?: (0 to "saved the screen to the path given, at half size (positions there are halved)")
    }

    private fun gesture(
        path: Path,
        ms: Long,
    ): Boolean {
        // The pill lets this through, and only once that's in place does the gesture go.
        val clear = CountDownLatch(1)
        main.post {
            overlay.passThrough(true)
            clear.countDown()
        }
        clear.await(500, TimeUnit.MILLISECONDS)
        val latch = CountDownLatch(1)
        var done = false
        val sent =
            dispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(),
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        done = true
                        latch.countDown()
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) = latch.countDown()
                },
                main,
            )
        val ok = sent && latch.await(5, TimeUnit.SECONDS) && done
        main.post { overlay.passThrough(false) }
        return ok
    }

    /**
     * Null when a tap on [n] may go ahead: it doesn't look like paying, deleting or uninstalling (by its words or its
     * id), or the user OKed it on the phone. Otherwise why not, for the agent.
     */
    private fun refusal(n: AccessibilityNodeInfo?): String? {
        if (n == null) return null
        val name = label(n) ?: id(n) ?: return null
        if (!RISKY.containsMatchIn(listOfNotNull(label(n), id(n)).joinToString(" ").replace('_', ' '))) return null
        return confirm("tap \"$name\"", "tapped")
    }

    /** Asks the user on the phone to allow [action] ("tap "Send""); null if they did, else why not, for the agent. */
    private fun confirm(
        action: String,
        done: String,
    ): String? {
        val app = rootInActiveWindow?.packageName?.toString()?.let(::appLabel) ?: "this app"
        val latch = CountDownLatch(1)
        var ok = false
        var asking: AlertDialog? = null
        main.post {
            val dialog =
                AlertDialog
                    .Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Let the agent $action?")
                    .setMessage("In $app. An AI agent in Linux is using your phone for you.")
                    .setPositiveButton("Allow") { _, _ -> ok = true }
                    .setNegativeButton("Don't allow", null)
                    .setOnDismissListener { latch.countDown() }
                    .create()
            dialog.window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
            dialog.show()
            asking = dialog
        }
        // Unanswered is no.
        if (!latch.await(90, TimeUnit.SECONDS)) {
            main.post { asking?.dismiss() }
            return "android: nothing was $done: the phone asked the user to allow this ($action) and they didn't answer in 90 s\n"
        }
        return if (ok) null else "android: nothing was $done: the user chose not to allow this ($action)\n"
    }
}
