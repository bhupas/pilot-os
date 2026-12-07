package dev.omalauncher.widgets.lang

import java.util.Base64

/**
 * Checks a parsed widget and compiles it: names resolve to slots, expressions
 * become closures with constants folded, and every node and property is
 * validated here so the renderer never sees a malformed tree.
 */
class Compiler private constructor(
    private val ast: WidgetAst,
) {
    companion object {
        const val MAX_NODES = 500

        /** A screen has more room than a tile, so it gets its own, larger limit. */
        const val MAX_SCREEN_NODES = 1000

        /**
         * The language version this compiler implements. Widgets that need a
         * newer one declare it, `meta { owl: 2 }`, and older launchers say so
         * instead of failing on what they don't know. Bump it with every
         * addition a widget could depend on: nodes, properties, builtins.
         */
        const val LEVEL = 29
        private const val MAX_ASSET_BYTES = 2 shl 20

        fun compile(src: String): Program =
            try {
                Compiler(Parser.parse(src)).program()
            } catch (e: StackOverflowError) {
                // `((((...` or `1+1+1+...` thousands deep: parsing and compiling recurse per level.
                throw CompileError("too deeply nested", 0)
            }

        /** Nodes: their own properties, and what they may contain. */
        val KINDS: Map<String, Kind> =
            mapOf(
                "Column" to Kind(setOf("gap", "align", "justify", "scroll"), Children.UI),
                "Row" to Kind(setOf("gap", "align", "justify", "wrap"), Children.UI),
                "Flow" to Kind(setOf("gap", "align", "justify"), Children.UI),
                "Box" to Kind(setOf("align"), Children.UI),
                "Grid" to Kind(setOf("columns", "gap"), Children.UI),
                "Text" to Kind(setOf("text", "style", "color", "fontSize", "bold", "italic", "font", "align", "maxLines"), Children.NONE),
                "Image" to Kind(setOf("src", "fit", "tint"), Children.NONE),
                "Button" to Kind(setOf("text", "color"), Children.NONE),
                "Progress" to Kind(setOf("value", "max", "color", "track"), Children.NONE),
                "Ring" to Kind(setOf("value", "max", "color", "track", "thickness", "start", "sweep"), Children.NONE),
                "Sparkline" to Kind(setOf("values", "min", "max", "color", "area", "thickness"), Children.NONE),
                "Canvas" to Kind(emptySet(), Children.DRAW),
                "Shader" to Kind(setOf("code", "uniforms", "fallback"), Children.NONE),
                "Spacer" to Kind(emptySet(), Children.NONE),
                // owl 2: a live terminal (foot) inside the tile.
                "Terminal" to Kind(setOf("command", "fontSize"), Children.NONE),
                // owl 4: input.
                "Slider" to Kind(setOf("value", "min", "max", "step", "color", "track", "live"), Children.NONE),
                "Input" to Kind(setOf("text", "placeholder", "color", "fontSize", "clear", "focus", "keyboard", "password"), Children.NONE),
                // owl 9: a bottom sheet over a screen, for a form or choices; shown while it's in the tree.
                "Sheet" to Kind(setOf("title"), Children.UI),
                // owl 18: a page from the web in the tile.
                "Browser" to Kind(setOf("url", "js", "zoom"), Children.NONE),
            )

        val COMMON =
            setOf(
                "width", "height", "size", "fill", "weight", "padding", "background", "border", "borderColor",
                "radius", "opacity", "rotation", "scale", "offset", "clip", "visible",
            )

        val ANIMATABLE = setOf("opacity", "rotation", "scale", "value", "color", "background")

        private val ALIGN = setOf("start", "center", "end", "top", "bottom", "topStart", "topEnd", "bottomStart", "bottomEnd")
        private val ENUMS =
            mapOf(
                "style" to setOf("huge", "title", "body", "small", "muted", "label"),
                "align" to ALIGN,
                "justify" to setOf("start", "center", "end", "spaceBetween", "spaceAround", "spaceEvenly"),
                "fit" to setOf("contain", "cover", "fill"),
                "font" to setOf("mono", "sans", "serif", "icon"),
                "fill" to setOf("width", "height"),
                "cap" to setOf("round", "butt", "square"),
                // Input's: digits for numbers and times typed (owl 9).
                "keyboard" to setOf("text", "number"),
            )

        /** Canvas calls: positional arity, and whether they take a { } body of further calls. */
        val DRAW: Map<String, DrawOp> =
            mapOf(
                "rect" to DrawOp(4..4),
                "circle" to DrawOp(3..3),
                "arc" to DrawOp(5..5),
                "line" to DrawOp(4..4),
                "path" to DrawOp(1..1),
                "text" to DrawOp(3..3),
                "image" to DrawOp(5..5),
                "translate" to DrawOp(2..2, group = true),
                "rotate" to DrawOp(1..3, group = true),
                "scale" to DrawOp(1..4, group = true),
                "clip" to DrawOp(4..4, group = true),
                "layer" to DrawOp(1..1, group = true),
                // owl 3: pixel art from rows of letters, one color per letter.
                "sprite" to DrawOp(4..4),
                // owl 22: 3D, models seen through a camera.
                "scene" to DrawOp(1..1, group = true),
                "model" to DrawOp(1..1),
            )

        /** scene(camera)'s own options, and model(mesh)'s. */
        private val SCENE_NAMED = setOf("light", "ambient", "fog")
        private val MODEL_NAMED = setOf("at", "turn", "scale", "color", "image", "ambient", "smooth", "twoSided")

        private val DRAW_NAMED = setOf("fill", "stroke", "width", "cap", "radius", "closed", "size", "color", "align", "bold", "palette") + SCENE_NAMED + MODEL_NAMED

        /** What needs a newer language than 1, with the version: using one without `meta { owl: N }` is an error. */
        private val SINCE =
            mapOf("Terminal" to 2, "sprite" to 3) +
                listOf("Slider", "Input", "file", "android.notifications", "android.volume", "volume", "notification", "every", "at", "when", "on").associateWith { 4 } +
                // owl 5: a full-screen view of the widget.
                listOf("screen", "close", "screenWidth", "screenHeight", "optional", "linux", "android.system").associateWith { 5 } +
                // owl 6: properties, named Node.property; values in commands, quoted; the launcher's corner style.
                listOf("Input.focus", "sh", "corners").associateWith { 6 } +
                // owl 7: more of the phone, without new permissions.
                listOf("android.alarm", "android.modes", "torch", "share", "haptic").associateWith { 7 } +
                // owl 8: the phone's calendar, and dates the user types or picks, as times.
                listOf("android.calendar", "parseTime").associateWith { 8 } +
                // owl 9: adding to the phone's calendar.
                listOf("addEvent", "editEvent", "deleteEvent", "Sheet", "if in a handler", "onBack", "Input.keyboard").associateWith { 9 } +
                // From here on, a feature taken from Omalauncher keeps the level it has there, so a widget from its store
                // that declares it means the same here; a level with nothing listed has nothing new in this launcher.
                // owl 12: tokens kept encrypted, which only go into requests, and the requests that send them. post(...) is
                // Omalauncher's owl 8, which means something else here, so it comes with the secrets it sends.
                listOf(SECRET, "Input.password", "post", POST_METHOD).associateWith { 12 } +
                // owl 17: a server's own certificate trusted by its SHA-256, and WebSockets.
                listOf(HTTP_PIN, "ws", "send", ON_EACH).associateWith { 17 } +
                // owl 18: a web page in a tile, and the buttons that steer it.
                listOf("Browser", "web").associateWith { 18 } +
                // owl 22: 3D in a Canvas, the meshes it draws and the vector maths for moving them.
                listOf("scene", "model", "cube", "plane", "sphere", "cylinder", "cone", "terrain", "mesh", "parseObj", "project", "turn", "dot", "cross", "norm", "dist").associateWith { 22 } +
                // owl 29: the phone's calls, texts and contacts, and calling or texting from a tap.
                listOf("android.calls", "calls", "android.sms", "sms").associateWith { 29 }

        /** What the review lists for android.calls, android.sms and what they do. */
        const val CALLS_COMMAND = "read the phone's calls and contacts, once you allow it"
        const val CALL_COMMAND = "place phone calls when you tap"
        const val SMS_COMMAND = "read your text messages, once you allow it"
        const val SMS_SEND_COMMAND = "send text messages when you tap"

        /** calls("...") and sms("...") commands, with how many values each takes and how it's written. */
        val CALLS = mapOf("request" to (1 to "calls(\"request\")"), "call" to (2 to "calls(\"call\", number), or calls(\"call\", entry)"), "open" to (2 to "calls(\"open\", entry)"), "contact" to (2 to "calls(\"contact\", entry), or calls(\"contact\", number)"))
        val SMS = mapOf("request" to (1 to "sms(\"request\")"), "send" to (3 to "sms(\"send\", number, text), or sms(\"send\", thread, text)"), "open" to (2 to "sms(\"open\", number), or sms(\"open\", thread)"))

        /** Web views a widget may hold: each is a renderer of its own. */
        private const val MAX_BROWSERS = 2

        /** web("...") commands. */
        val WEB = setOf("back", "forward", "reload", "stop")

        /** `pin:` on http(...), post(...) or ws(...), named like this in [SINCE]. */
        const val HTTP_PIN = "pin:"

        /** `on x each { }`, named like this in [SINCE]. */
        const val ON_EACH = "on … each"

        /** `state x = null secret`, named like this in [SINCE]. */
        const val SECRET = "secret"

        /** `method:` on post(...), named like this in [SINCE]. */
        const val POST_METHOD = "method:"

        /** What post's `method:` may say. */
        val POST_METHODS = setOf("POST", "PUT", "PATCH", "DELETE")

        /**
         * A URL whose scheme and host are fixed text, ending where its path, query or fragment starts, so no value
         * can send it elsewhere: `https://x.test@evil.test` isn't, nor is `https://x.test` with a value right after it.
         */
        private val FIXED_HOST = Regex("""^(https?|wss?)://[A-Za-z0-9.-]+(:[0-9]+)?(?=[/?#]|$)""")

        // No onLongPress: long-press belongs to the home screen, which lifts the tile to move it.
        /**
         * Package managers a widget can declare in `requires`, with what a
         * package name may look like. Names end up in a shell command, so the
         * pattern is strict.
         */
        val MANAGERS = mapOf("pacman" to Regex("[a-z0-9@_+][a-z0-9@._+-]*"))

        private val HANDLER_PARAMS =
            mapOf(
                "onTap" to listOf("x", "y"), "onDrag" to listOf("dx", "dy", "x", "y"), "onChange" to listOf("value"), "onSubmit" to listOf("value"), "onDismiss" to emptyList(),
                "onNavigate" to listOf("value"), "onTitle" to listOf("value"), "onProgress" to listOf("value"),
            )

        /** Handlers only some nodes have. */
        private val HANDLER_KINDS =
            mapOf(
                "onChange" to setOf("Slider", "Input"), "onSubmit" to setOf("Input"), "onDismiss" to setOf("Sheet"),
                "onNavigate" to setOf("Browser"), "onTitle" to setOf("Browser"), "onProgress" to setOf("Browser"),
            )

        /** What triggers bind in their statements. */
        private val TRIGGER_PARAMS = mapOf("on" to listOf("value", "old"))

        /** Data only Android has; battery, media, notifications, volume, alarm, modes and calendar update as they change, device is fixed. */
        val ANDROID = setOf("battery", "device", "media", "notifications", "volume", "system", "alarm", "modes", "calendar", "calls", "sms")

        /** media("...") commands. */
        val MEDIA = setOf("toggle", "play", "pause", "next", "previous", "open")

        /** volume("...") commands; a number sets the level in percent instead. */
        val VOLUME = setOf("up", "down", "mute", "unmute", "toggle")

        /** torch("...") commands; true and false also turn it on and off. */
        val TORCH = setOf("on", "off", "toggle")

        /** notification("...", key) commands. */
        val NOTIFICATION = setOf("open", "dismiss")

        /** The tile's size, readable anywhere a declaration of the same name doesn't shadow it. */
        val TILE = setOf("cols", "rows", "tileWidth", "tileHeight", "screenWidth", "screenHeight", "corners")

        /** Whether Linux is installed and running, for widgets with `optional` sources. Shadowable like [TILE]. */
        const val LINUX = "linux"

        /** Prefixes an `optional` source's command in [Program.commands], so a reviewer (and the store) can tell. */
        const val IF_LINUX = "if Linux is installed: "

        /** Where a command has an sh(...) value, as [Program.commands] lists it. */
        const val VALUE = "‹value›"

        /** Where a command has a number, which can't be anything but digits, a dot and a sign. */
        const val NUMBER = "‹number›"

        /** Builtins that always give a number (or null, which reads as …). */
        private val NUMBERS = setOf("int", "round", "floor", "ceil", "abs", "fixed", "len", "count", "sum", "min", "max", "clamp")

        private const val MAX_SHAPES = 8

        /**
         * Whether bash reads every [VALUE] in [shape] as the quoted word sh(...) made it: not inside quotes,
         * where its own quotes would close them or `$(...)` still runs; not in a comment, which a line break
         * in it would end; and not in a heredoc, whose body expands whatever it holds.
         */
        fun quotable(shape: String): Boolean {
            if (VALUE !in shape) return true
            if ("<<" in shape) return false
            var quote: Char? = null
            var comment = false
            var i = 0
            while (i < shape.length) {
                if (shape.startsWith(VALUE, i)) {
                    if (quote != null || comment) return false
                    i += VALUE.length
                    continue
                }
                val c = shape[i]
                when {
                    comment -> if (c == '\n') comment = false
                    quote == '\'' -> if (c == '\'') quote = null
                    // " and `, and $'...', where a backslash escapes the next character.
                    quote != null -> if (c == '\\') i++ else if (c == quote || quote == '$' && c == '\'') quote = null
                    c == '\\' -> i++
                    c == '$' && shape.getOrNull(i + 1) == '\'' -> {
                        quote = '$'
                        i++
                    }
                    c == '\'' || c == '"' || c == '`' -> quote = c
                    c == '#' && (i == 0 || shape[i - 1].isWhitespace() || shape[i - 1] in ";&|(") -> comment = true
                }
                i++
            }
            return true
        }
        private val WIDGET_PROPS = setOf("size", "minSize", "page", "order", "padding", "background")
    }

    enum class Children { NONE, UI, DRAW }

    class Kind(
        val props: Set<String>,
        val children: Children,
    )

    class DrawOp(
        val arity: IntRange,
        val group: Boolean = false,
    )

    /** Compile-time mirror of an [Env] frame. Only the first [visible] names resolve (lets see earlier lets only). */
    private class Scope(
        val parent: Scope?,
        val names: List<String>,
        var visible: Int = names.size,
    )

    private class Component(
        val params: List<String>,
        val defaults: List<Ev?>,
        val body: List<WNode>,
    )

    private val root = Scope(null, emptyList())

    /** Per compile: its budget is never reset, and compiles run on several threads. */
    private val constHost = ConstHost()
    private val globals = ArrayList<Global?>()
    private val slots = HashMap<String, Int>()
    private val states = HashSet<String>()

    /** States declared `secret`: read only where [secretOk] says. */
    private val secrets = HashSet<String>()

    /** True while compiling what a secret may go into: a request's headers and body, or a check that it's set. */
    private var secretOk = false

    /** The secrets read while compiling a request's headers and body, see [sending]; null outside one. */
    private var sent: HashSet<String>? = null

    /** Each secret's servers, as `https://host:port`: it's kept only while the file sends it to these. */
    private val secretHosts = HashMap<String, MutableSet<String>>()

    private fun <T> withSecrets(f: () -> T): T {
        val was = secretOk
        secretOk = true
        try {
            return f()
        } finally {
            secretOk = was
        }
    }

    /** `token == null`: a secret read to see whether it's set, which sends it nowhere. */
    private fun <T> checking(f: () -> T): T {
        val was = sent
        sent = null
        try {
            return withSecrets(f)
        } finally {
            sent = was
        }
    }

    /**
     * A request's headers or body, which may hold secrets: those it reads are bound to the servers its [url] goes
     * to, which must be written out (see [servers]), so an edit that sends a secret elsewhere loses it.
     */
    private fun sending(
        e: Expr,
        scope: Scope,
        url: Expr,
    ): Ev {
        val was = sent
        val names = HashSet<String>()
        sent = names
        val ev =
            try {
                withSecrets { ex(e, scope) }
            } finally {
                sent = was
            }
        if (names.isNotEmpty()) {
            val hosts = servers(url, scope, names.first())
            for (n in names) secretHosts.getOrPut(n) { HashSet() } += hosts
        }
        return ev
    }

    /** Where a URL that a secret goes along with can go: each server written out, or none where it's null. */
    private fun servers(
        e: Expr,
        s: Scope,
        name: String,
    ): List<String> {
        if (e is Expr.Cond) return servers(e.a, s, name) + servers(e.b, s, name)
        if (ex(e, s).const == Null) return emptyList()
        val host = server(e, s) ?: fail("$name is a secret, so the server it goes to is written out: \"https://api.example.com/…\", not a value", e.pos)
        if (host.startsWith("http://")) fail("$name is a secret, so it goes only to an https:// server, where nothing on the way can read it", e.pos)
        if (host.startsWith("ws://")) fail("$name is a secret, so it goes only to a wss:// server, where nothing on the way can read it", e.pos)
        return listOf(host)
    }

    /** The scheme, host and port [e] starts with when they're fixed text, lowercased; null when a value could change them. */
    private fun server(
        e: Expr,
        s: Scope,
    ): String? {
        val whole = constText(e, s)
        val start = whole ?: constantStart(e, s)
        return FIXED_HOST.find(start)?.takeIf { whole != null || it.range.last + 1 < start.length }?.value?.lowercase()
    }

    /** The fixed text [e] starts with. */
    private fun constantStart(
        e: Expr,
        s: Scope,
    ): String =
        when (e) {
            is Expr.Interp -> {
                val out = StringBuilder()
                for (p in e.parts) {
                    val c = constText(p, s) ?: return out.append(constantStart(p, s)).toString()
                    out.append(c)
                }
                out.toString()
            }
            is Expr.Binary -> if (e.op == "+") constText(e.a, s)?.let { it + constantStart(e.b, s) } ?: constantStart(e.a, s) else ""
            else -> constText(e, s).orEmpty()
        }

    /** [e] as text when it's fixed. */
    private fun constText(
        e: Expr,
        s: Scope,
    ): String? {
        if (e is Expr.Interp) return e.parts.map { constText(it, s) ?: return null }.joinToString("")
        val c = ex(e, s).const
        return if (c is Str || c is Num) c.toString() else null
    }

    private val sources = HashSet<String>()
    private val components = HashMap<String, Component>()
    private val commands = LinkedHashSet<String>()

    /** The commands that are fixed text, so their programs can be read off them. */
    private val scripts = LinkedHashSet<String>()

    /** Runs anything in the guest: a cmd or stream source, a Terminal, or a run, terminal or app action. */
    private var guest = false
    private var animated = false
    private var terminal = false
    private var browser = false
    private var browsers = 0

    /** Where a handler first calls web(...), which needs a Browser. */
    private var webAt: Int? = null

    /** How many `for`s and components the nodes being compiled are in: a Browser's page is one node's. */
    private var repeated = 0

    /** Compiling a scene(...)'s body, which holds only models. */
    private var inScene = false
    private var nodes = 0
    private var maxNodes = MAX_NODES

    /** Whether nodes being compiled are the screen's (true) or the tile's (false); null in components, which can go in either. */
    private var inScreen: Boolean? = null

    /** Where a handler calls screen() or close(), which need a screen { } block. */
    private var screenAction: Int? = null

    /** The newest feature used, from [SINCE], and where: the widget must declare at least its version. */
    private var needs: Triple<Int, String, Int>? = null

    private fun since(
        feature: String,
        pos: Int,
    ) {
        val v = SINCE[feature] ?: return
        if (v > (needs?.first ?: 1)) needs = Triple(v, feature, pos)
    }

    private fun fail(
        msg: String,
        pos: Int,
    ): Nothing = throw CompileError(msg, pos)

    private fun program(): Program {
        val body = ast.body
        // Checked first: a newer widget likely uses nodes this launcher doesn't know, and would fail confusingly below.
        val metaFields = body.decls.filterIsInstance<Decl.Meta>().flatMap { it.fields }
        val levelField = metaFields.firstOrNull { it.name == "owl" }
        val level = levelField?.let { constant(it.value, "meta values").num()?.toInt() ?: fail("owl: takes a number, like owl: 1", it.pos) } ?: 1
        if (level > LEVEL) fail("this widget needs owl $level; the launcher supports up to $LEVEL, so update the launcher", levelField!!.pos)
        if (body.animations.isNotEmpty()) fail("animate belongs inside a node", body.animations[0].pos)
        for (h in body.handlers) if (h.name != "onTap") fail("a widget only takes onTap at the top level", h.pos)

        // Sources, state and assets first: lets and components may use any of them.
        for (d in body.decls) {
            if (d !is Decl.Meta && d !is Decl.Trigger && d.name in slots) fail("'${d.name}' is already declared", d.pos)
            when (d) {
                is Decl.Source -> reserve(d.name, d.pos).also { sources += d.name }
                is Decl.State ->
                    reserve(d.name, d.pos).also {
                        states += d.name
                        if (d.secret) {
                            since(SECRET, d.pos)
                            secrets += d.name
                        }
                    }
                is Decl.Asset -> reserve(d.name, d.pos)
                else -> {}
            }
        }
        for (d in body.decls) {
            when (d) {
                is Decl.Source -> globals[slots[d.name]!!] = source(d)
                is Decl.State -> globals[slots[d.name]!!] = Global.State(d.name, ex(d.init, root), d.persist, d.secret)
                is Decl.Asset -> globals[slots[d.name]!!] = asset(d)
                is Decl.Let -> {
                    val g = let(d)
                    reserve(d.name, d.pos)
                    globals[slots[d.name]!!] = g
                }
                is Decl.Component -> {
                    if (d.name in components || d.name in KINDS) fail("'${d.name}' is already a node", d.pos)
                    components[d.name] = component(d)
                }
                is Decl.Meta, is Decl.Requires, is Decl.Trigger -> {}
            }
        }
        // After every declaration, so a trigger can read lets declared below it.
        val triggers = body.decls.filterIsInstance<Decl.Trigger>().map(::trigger)

        val props = body.props.associateBy { it.name }
        for (p in body.props) if (p.name !in WIDGET_PROPS) fail("unknown widget property '${p.name}' (${WIDGET_PROPS.joinToString()})", p.pos)
        val meta = metaFields.associate { it.name to constant(it.value, "meta values") }
        val requires = requires(body.decls.filterIsInstance<Decl.Requires>().flatMap { it.fields })
        val screens = body.items.filter { it is Item.Node && it.type == "screen" }.map { it as Item.Node }
        if (screens.size > 1) fail("a widget has one screen { }", screens[1].pos)
        inScreen = false
        val rootNodes = items(body.items - screens.toSet(), root, Children.UI)
        if (rootNodes.isEmpty()) fail("a widget needs at least one node, like Text { text: \"hi\" }", 0)
        val tileNodes = nodes
        val screen = screens.firstOrNull()?.let { screen(it) }
        val onTap = body.handlers.firstOrNull()?.let { handler(it, root) }
        if (screen == null) screenAction?.let { fail("screen() and close() need a screen { } block in the widget", it) }
        // Declared, so a launcher too old for it says "update the launcher" instead of failing on an unknown name.
        needs?.let { (v, feature, pos) -> if (level < v) fail("$feature needs owl $v: add meta { owl: $v }", pos) }
        webAt?.let { if (!browser) fail("web(...) steers this file's Browser, and it has none: add Browser { url: \"https://host/page\" }", it) }

        return Program(
            name = ast.name ?: "widget",
            meta = meta,
            level = level,
            size = props["size"]?.let { cells(it) },
            minSize = props["minSize"]?.let { cells(it) } ?: (1 to 1),
            page = props["page"]?.let { constInt(it) }?.coerceAtLeast(1) ?: 1,
            order = props["order"]?.let { constInt(it) } ?: 0,
            padding = props["padding"]?.let { constant(it.value, "padding").num() } ?: 12.0,
            background = props["background"]?.let { ex(it.value, root) },
            globals = globals.map { it!! },
            root = rootNodes,
            screen = screen?.first,
            screenTitle = screen?.second,
            screenBack = screen?.third,
            onTap = onTap,
            triggers = triggers,
            commands = commands.toList(),
            secretHosts = secretHosts.mapValues { it.value.sorted() },
            requires = requires,
            needsLinux = guest || requires.isNotEmpty(),
            programs = scripts.flatMap(ShellWords::programs).toSortedSet(),
            animated = animated,
            terminal = terminal,
            browser = browser,
            nodeCount = tileNodes,
        )
    }

    /** The screen { } block: its nodes, its title if it sets one, and what Back does if it says. */
    private fun screen(n: Item.Node): Triple<List<WNode>, Ev?, Action?> {
        since("screen", n.pos)
        val body = n.body
        for (p in body.props) if (p.name != "title") fail("a screen only takes title (its nodes go inside it)", p.pos)
        for (h in body.handlers) if (h.name != "onBack") fail("a screen only takes onBack; other handlers go on the nodes inside it", h.pos)
        // Back on a screen with pages of its own: back a page, or close() on the first.
        val back =
            body.handlers.firstOrNull()?.let { h ->
                since("onBack", h.pos)
                handler(h, root, emptyList())
            }
        body.animations.firstOrNull()?.let { fail("animate belongs inside a node", it.pos) }
        nodes = 0
        maxNodes = MAX_SCREEN_NODES
        inScreen = true
        val tree = items(body.items, root, Children.UI)
        if (tree.isEmpty()) fail("a screen needs at least one node", n.pos)
        return Triple(tree, body.props.firstOrNull()?.let { ex(it.value, root) }, back)
    }

    private fun reserve(
        name: String,
        pos: Int,
    ): Int {
        if (name in Builtins.theme || name in Builtins.constants || name == "time") fail("'$name' is a built-in name", pos)
        // Lets are reserved after the first pass's check, so one named like a later state or another let gets here.
        if (name in slots) fail("'$name' is already declared", pos)
        slots[name] = globals.size
        globals += null
        return globals.size - 1
    }

    /**
     * Lists a command for the reviewer, and its text for [scripts]. Fixed text as it is; put together while
     * the widget runs, its [shapes] when every value goes in through sh(...) where quoting holds, and
     * "[what] built from widget values" when one doesn't: then it could run anything.
     */
    private fun listCommand(
        e: Expr,
        ev: Ev,
        s: Scope,
        what: String,
        prefix: String = "",
    ) {
        (ev.const as? Str)?.v?.let {
            scripts += it
            commands += prefix + it
            return
        }
        val shapes = shapes(e, s)?.takeIf { it.all(::quotable) }
        if (shapes == null) {
            commands += "$prefix$what built from widget values"
            return
        }
        for (shape in shapes) {
            // For ShellWords, a value is a word it skips, like a variable.
            scripts += shape.replace(VALUE, "\"\$v\"").replace(NUMBER, "0")
            commands += prefix + shape
        }
    }

    /**
     * What [e] can turn out as, one string per way, with each sh(...) as [VALUE] and each number as
     * [NUMBER]. Null when a value goes in any other way, or there are more than [MAX_SHAPES].
     */
    private fun shapes(
        e: Expr,
        s: Scope,
    ): List<String>? {
        ex(e, s).const?.let { c -> return if (c is Str || c is Num) listOf(c.toString()) else null }
        fun join(
            a: List<String>,
            b: List<String>,
        ) = a.flatMap { x -> b.map { x + it } }
        val out =
            when (e) {
                is Expr.Interp -> e.parts.fold(listOf("")) { acc, p -> join(acc, shapes(p, s) ?: return null) }
                is Expr.Binary -> if (e.op == "+") join(shapes(e.a, s) ?: return null, shapes(e.b, s) ?: return null) else null
                is Expr.Cond -> (shapes(e.a, s) ?: return null) + (shapes(e.b, s) ?: return null)
                is Expr.Call -> if (e.name == "sh") listOf(VALUE) else if (e.name in NUMBERS) listOf(NUMBER) else null
                else -> null
            }
        return out?.distinct()?.takeIf { it.size <= MAX_SHAPES }
    }

    private fun constant(
        e: Expr,
        what: String,
    ): Value = ex(e, root).const ?: fail("$what must be constant", e.pos)

    private fun constInt(p: Prop) = constant(p.value, p.name).num()?.toInt() ?: fail("${p.name} must be a number", p.pos)

    private fun cells(p: Prop): Pair<Int, Int> {
        val v = constant(p.value, p.name) as? Lst
        val w = v?.items?.getOrNull(0)?.num()?.toInt()
        val h = v?.items?.getOrNull(1)?.num()?.toInt()
        if (v?.items?.size != 2 || w == null || h == null) fail("${p.name} is columns x rows, like 3x2", p.pos)
        return w.coerceAtLeast(1) to h.coerceAtLeast(1)
    }

    private fun source(d: Decl.Source): Global.Source {
        val e = d.expr
        if (d.status && !(e is Expr.Call && e.name in setOf("cmd", "http", "ws"))) fail("status only works on cmd(...), http(...) and ws(...)", d.pos)
        if (d.optional) {
            if (!(e is Expr.Call && e.name in setOf("cmd", "stream", "file"))) fail("optional only works on cmd(...), stream(...) and file(...), which need Linux", d.pos)
            since("optional", d.pos)
        }
        // An optional source's command is listed as one, and doesn't make the widget need Linux.
        val listed = if (d.optional) IF_LINUX else ""
        // NaN would poll without pause (and a clock would divide by its zero interval).
        val every = d.every?.let { constant(it, "every").num() }?.takeIf { !it.isNaN() }
        val timeout = d.timeout?.let { constant(it, "timeout").num()?.toInt() } ?: 10
        return when {
            e is Expr.Call && e.name == "http" -> {
                if (e.args.size !in 1..2) fail("http(\"https://...\") takes a URL and optionally a map of headers", e.pos)
                onlyNamed(e, "pin")
                val url = ex(e.args[0], root)
                (url.const as? Str)?.v?.let { if (!it.startsWith("https://") && !it.startsWith("http://")) fail("http takes an http:// or https:// URL", e.args[0].pos) }
                listUrl("http GET", e.args[0], root)
                val headers = e.args.getOrNull(1)?.let { sending(it, root, e.args[0]) }
                Global.Source(d.name, "http", url, (every ?: 60.0).coerceAtLeast(5.0), d.json, timeout.coerceIn(1, 300), d.status, headers, pin = pin(e, url, root))
            }
            e is Expr.Call && e.name == "ws" -> {
                if (e.args.size !in 1..2) fail("ws(\"wss://...\") takes a URL and optionally a map of headers", e.pos)
                if (d.every != null || d.timeout != null) fail("ws(...) listens for messages; it takes no every or timeout", d.pos)
                onlyNamed(e, "pin")
                since("ws", e.pos)
                val url = ex(e.args[0], root)
                (url.const as? Str)?.v?.let { if (!it.startsWith("wss://") && !it.startsWith("ws://")) fail("ws takes a ws:// or wss:// URL", e.args[0].pos) }
                listUrl("websocket", e.args[0], root)
                val headers = e.args.getOrNull(1)?.let { sending(it, root, e.args[0]) }
                Global.Source(d.name, "ws", url, 0.0, d.json, 0, d.status, headers, pin = pin(e, url, root))
            }
            e is Expr.Call && e.name in setOf("cmd", "stream") -> {
                if (e.args.size != 1 || e.named.isNotEmpty()) fail("${e.name}(\"command\") takes one command", e.pos)
                val arg = ex(e.args[0], root)
                listCommand(e.args[0], arg, root, "${e.name}(…)", listed)
                if (!d.optional) guest = true
                Global.Source(d.name, e.name, arg, (every ?: 60.0).coerceAtLeast(1.0), d.json, timeout.coerceIn(1, 300), d.status, optional = d.optional)
            }
            e is Expr.Call && e.name == "file" -> {
                if (e.args.size != 1 || e.named.isNotEmpty()) fail("file(\"~/path\") takes one path", e.pos)
                if (d.every != null || d.timeout != null) fail("file(...) updates when the file changes; it takes no every or timeout", d.pos)
                val path = ex(e.args[0], root)
                (path.const as? Str)?.v?.let { if (!it.startsWith("/") && !it.startsWith("~/")) fail("file takes a path starting with / or ~/", e.args[0].pos) }
                commands += listed + "read file " + ((path.const as? Str)?.v ?: "(a path built from widget values)")
                since("file", e.pos)
                if (!d.optional) guest = true
                Global.Source(d.name, "file", path, 0.0, d.json, 0, optional = d.optional)
            }
            e is Expr.Name && e.name == "clock" -> Global.Source(d.name, "clock", null, (every ?: 1.0).coerceAtLeast(0.1), false, 0)
            e is Expr.Member && (e.e as? Expr.Name)?.name == "android" -> {
                if (e.name !in ANDROID) fail("unknown android source '${e.name}' (${ANDROID.joinToString()})", e.pos)
                since("android.${e.name}", e.pos)
                // Listed with the commands, so the store shows it before anyone installs the widget.
                if (e.name == "notifications") commands += "read Android notifications (apps, titles and text)"
                if (e.name == "calls") commands += CALLS_COMMAND
                if (e.name == "sms") commands += SMS_COMMAND
                Global.Source(d.name, "android.${e.name}", null, (every ?: 60.0).coerceAtLeast(1.0), false, 0)
            }
            else -> fail("a source is cmd(\"...\"), stream(\"...\"), http(\"...\"), ws(\"...\"), file(\"...\"), clock, or android.${ANDROID.joinToString("/")}", e.pos)
        }
    }

    private fun requires(fields: List<Prop>): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        for (f in fields) {
            val valid = MANAGERS[f.name] ?: fail("unknown package manager '${f.name}' (${MANAGERS.keys.joinToString()})", f.pos)
            val names =
                when (val v = constant(f.value, "requires")) {
                    is Str -> listOf(v.v)
                    is Lst -> v.items.map { (it as? Str)?.v ?: fail("package names are strings, like \"jq\"", f.value.pos) }
                    else -> fail("${f.name} takes a list of package names, like [\"jq\", \"curl\"]", f.value.pos)
                }
            for (n in names) if (!valid.matches(n)) fail("'$n' isn't a valid ${f.name} package name", f.value.pos)
            out.getOrPut(f.name) { mutableListOf() }.addAll(names.filter { it !in out[f.name].orEmpty() })
        }
        return out
    }

    private fun asset(d: Decl.Asset): Global.Asset {
        val bytes = runCatching { Base64.getDecoder().decode(d.base64) }.getOrElse { fail("asset '${d.name}' isn't valid base64", d.pos) }
        if (bytes.size > MAX_ASSET_BYTES) fail("asset '${d.name}' is over 2 MB", d.pos)
        return Global.Asset(d.name, bytes)
    }

    private fun let(d: Decl.Let): Global {
        val v = d.value
        if (v is Expr.Call && v.name in setOf("history", "prev")) {
            val of = v.args.getOrNull(0) ?: fail("${v.name}(value) needs a value", v.pos)
            return if (v.name == "history") {
                val keep = v.args.getOrNull(1)?.let { constant(it, "history length").num()?.toInt() } ?: 60
                Global.Sampled(d.name, ex(of, root), keep.coerceIn(2, Builtins.MAX_LIST), prev = false, persist = d.persist)
            } else {
                if (d.persist) fail("only history(...) and state persist; prev(...) refills from the next sample", d.pos)
                Global.Sampled(d.name, ex(of, root), 2, prev = true)
            }
        }
        if (d.persist) fail("a let is recomputed from what it reads; persist a state or a history(...) instead", d.pos)
        return Global.Let(d.name, ex(v, root))
    }

    private fun trigger(d: Decl.Trigger): Trigger {
        since(d.kind, d.pos)
        val expr =
            if (d.kind == "every") {
                val seconds = constant(d.expr, "every").num() ?: fail("every takes an interval, like every 10s { ... }", d.expr.pos)
                if (!(seconds >= 1)) fail("every runs at most once a second", d.expr.pos)
                Ev.of(Num(seconds))
            } else {
                ex(d.expr, root)
            }
        if (d.kind != "every" && expr.const != null) fail("${d.kind} needs a value that changes, like a state or a source", d.expr.pos)
        val each =
            if (d.each) {
                since(ON_EACH, d.pos)
                wsSlot(d.expr, root) ?: fail("on … each runs for every message of a ws(...) source, by its name: on feed each { ... }", d.expr.pos)
            } else {
                null
            }
        return Trigger(d.kind, expr, handler(Handler(d.kind, d.stmts, d.pos), root, TRIGGER_PARAMS[d.kind].orEmpty()), d.pos, each)
    }

    private fun component(d: Decl.Component): Component {
        val body = d.body
        if (body.props.isNotEmpty() || body.handlers.isNotEmpty()) fail("a component's body holds nodes; put properties on a node inside it", d.pos)
        val scope = Scope(root, d.params.map { it.first })
        val defaults = d.params.map { (_, def) -> def?.let { ex(it, root) } }
        repeated++
        try {
            return Component(d.params.map { it.first }, defaults, items(body.items, scope, Children.UI))
        } finally {
            repeated--
        }
    }

    // Items

    private fun items(
        list: List<Item>,
        scope: Scope,
        mode: Children,
    ): List<WNode> {
        val lets = list.filterIsInstance<Item.Let>()
        if (lets.isEmpty()) return list.map { item(it, scope, mode) }
        // Local lets share one frame; each sees only the ones before it.
        val frame = Scope(scope, lets.map { it.name }, visible = 0)
        val values =
            lets.map { l ->
                ex(l.value, frame).also { frame.visible++ }
            }
        val rest = list.filter { it !is Item.Let }.map { item(it, frame, mode) }
        return listOf(WNode.Lets(values, rest, lets[0].pos))
    }

    private fun noProps(
        body: Body,
        where: String,
    ) {
        body.props.firstOrNull()?.let { fail("properties can't go inside $where; use cond ? a : b on the property instead", it.pos) }
        body.handlers.firstOrNull()?.let { fail("handlers can't go inside $where", it.pos) }
        body.animations.firstOrNull()?.let { fail("animate can't go inside $where", it.pos) }
        body.decls.firstOrNull()?.let { fail("declarations belong at the top of the widget", it.pos) }
    }

    private fun item(
        it: Item,
        scope: Scope,
        mode: Children,
    ): WNode =
        when (it) {
            is Item.If -> {
                noProps(it.then, "if")
                it.orElse?.let { b -> noProps(b, "else") }
                WNode.If(ex(it.cond, scope), items(it.then.items, scope, mode), it.orElse?.let { b -> items(b.items, scope, mode) }.orEmpty(), it.pos)
            }
            is Item.For -> {
                noProps(it.body, "for")
                val list = ex(it.list, scope)
                val inner = Scope(scope, listOfNotNull(it.name, it.index ?: "\u0000index"))
                repeated++
                val body =
                    try {
                        items(it.body.items, inner, mode)
                    } finally {
                        repeated--
                    }
                WNode.For(list, it.key?.let { k -> ex(k, inner) }, body, it.pos)
            }
            is Item.Let -> error("lets are gathered by items()")
            is Item.Call -> {
                if (mode != Children.DRAW) fail("${it.call.name}(...) draws, so it goes inside a Canvas", it.pos)
                draw(it, scope)
            }
            is Item.Node -> {
                if (mode == Children.DRAW) fail("a Canvas holds drawing calls like circle(...), not nodes", it.pos)
                element(it, scope)
            }
        }

    private fun draw(
        it: Item.Call,
        scope: Scope,
    ): WNode.Draw {
        val c = it.call
        val op = DRAW[c.name] ?: fail("unknown drawing call '${c.name}' (${DRAW.keys.joinToString()})", c.pos)
        if (c.args.size !in op.arity) fail("${c.name} takes ${op.arity.first}${if (op.arity.last != op.arity.first) "-${op.arity.last}" else ""} values", c.pos)
        if (op.group && it.body == null) fail("${c.name}(...) wraps drawing calls: ${c.name}(...) { ... }", c.pos)
        if (!op.group && it.body != null) fail("${c.name}(...) takes no { } body", c.pos)
        for ((k, v) in c.named) if (k !in DRAW_NAMED) fail("unknown option '$k' (${DRAW_NAMED.joinToString()})", v.pos)
        val own = if (c.name == "scene") SCENE_NAMED else if (c.name == "model") MODEL_NAMED else null
        for ((k, v) in c.named) {
            if (own != null && k !in own) fail("${c.name} takes ${own.joinToString()}, not '$k'", v.pos)
            if (own == null && k != "color" && (k in SCENE_NAMED || k in MODEL_NAMED)) fail("'$k' is an option of scene(...) or model(...)", v.pos)
        }
        when {
            c.name == "model" && !inScene -> fail("model(...) draws in 3D, so it goes inside scene(camera) { ... }", c.pos)
            c.name == "scene" && inScene -> fail("a scene can't hold another scene", c.pos)
            inScene && c.name != "model" -> fail("a scene holds model(...) calls; draw ${c.name}(...) on the Canvas after the scene, over it", c.pos)
        }
        since(c.name, c.pos)
        nodes++
        return WNode.Draw(
            c.name,
            c.args.map { a -> ex(a, scope) },
            c.named.associate { (k, v) -> k to (enumOrNull(k, v, scope) ?: ex(v, scope)) },
            it.body?.let { b ->
                noProps(b, c.name)
                val scene = c.name == "scene"
                if (scene) inScene = true
                try {
                    items(b.items, scope, Children.DRAW)
                } finally {
                    if (scene) inScene = false
                }
            },
            it.pos,
        )
    }

    private fun element(
        n: Item.Node,
        scope: Scope,
    ): WNode {
        if (++nodes > maxNodes) fail("more than $maxNodes nodes; ${if (maxNodes == MAX_NODES) "widgets" else "screens"} should stay small", n.pos)
        if (n.type == "screen") fail("screen { } goes at the top of the widget, next to its nodes", n.pos)
        val body = n.body
        body.decls.firstOrNull()?.let { fail("declarations belong at the top of the widget", it.pos) }
        components[n.type]?.let { return use(n, it, scope) }
        val kind = KINDS[n.type] ?: fail("unknown node '${n.type}' (${(KINDS.keys + components.keys).joinToString()})", n.pos)

        val props = HashMap<String, Ev>()
        for (p in body.props) {
            if (p.name !in kind.props && p.name !in COMMON) fail("${n.type} has no property '${p.name}' (${(kind.props + COMMON).joinToString()})", p.pos)
            if (p.name in props) fail("'${p.name}' is set twice", p.pos)
            // On a tile it would raise the keyboard whenever its page shows; in a component the launcher ignores it there.
            if (p.name == "focus" && inScreen == false) fail("focus only works in a screen { }", p.pos)
            since("${n.type}.${p.name}", p.pos)
            props[p.name] = prop(p, scope)
        }
        val handlers =
            body.handlers.associate { h ->
                if (h.name !in HANDLER_PARAMS) fail("unknown handler '${h.name}' (${HANDLER_PARAMS.keys.joinToString()})", h.pos)
                HANDLER_KINDS[h.name]?.let { kinds -> if (n.type !in kinds) fail("${h.name} only works on ${kinds.joinToString(" and ")}", h.pos) }
                h.name to handler(h, scope)
            }
        val animations =
            body.animations.associate { a ->
                if (a.name !in ANIMATABLE) fail("'${a.name}' can't animate (${ANIMATABLE.joinToString()})", a.pos)
                a.name to ex(a.value, scope)
            }
        since(n.type, n.pos)
        if (n.type == "Sheet") {
            // On a tile it would cover home; and Back, a swipe down or a tap beside it must be able to close it.
            if (inScreen == false) fail("a Sheet only opens in a screen { }", n.pos)
            if ("onDismiss" !in handlers) fail("a Sheet needs onDismiss, to close it when it's swiped away or Back is pressed", n.pos)
        }
        if (n.type == "Terminal") {
            terminal = true
            val command = props["command"]
            if (command == null) {
                commands += "a terminal running the login shell"
            } else {
                listCommand(body.props.first { it.name == "command" }.value, command, scope, "Terminal command")
            }
            guest = true
        }
        if (n.type == "Browser") {
            browser = true
            if (repeated > 0) fail("a Browser can't go inside a for or a component: its page is the node's, so each copy would close the others'; write it out, two at most", n.pos)
            if (inScreen != false) fail("a Browser goes on a widget's tile, not in a screen { }", n.pos)
            if (++browsers > MAX_BROWSERS) {
                fail("a widget has room for $MAX_BROWSERS Browsers, each a web view of its own: show another page by setting a Browser's url instead", n.pos)
            }
            val url = body.props.firstOrNull { it.name == "url" } ?: fail("a Browser needs a url: \"https://host/page\"", n.pos)
            browserUrl(url.value, scope)
        }
        // Shaders get `time` whether they use it or not.
        if (n.type == "Shader") animated = true
        if (kind.children == Children.NONE && body.items.isNotEmpty()) fail("${n.type} can't hold other nodes", body.items[0].pos)
        val children =
            when (kind.children) {
                Children.NONE -> emptyList()
                Children.UI -> items(body.items, scope, Children.UI)
                Children.DRAW -> items(body.items, Scope(scope, listOf("width", "height")), Children.DRAW)
            }
        return WNode.Element(n.type, props, handlers, animations, children, n.pos)
    }

    private fun use(
        n: Item.Node,
        c: Component,
        scope: Scope,
    ): WNode {
        val body = n.body
        if (body.items.isNotEmpty()) fail("${n.type} takes no child nodes", body.items[0].pos)
        if (body.handlers.isNotEmpty() || body.animations.isNotEmpty()) fail("put handlers and animate inside the component", n.pos)
        val given = body.props.associateBy { it.name }
        for (p in body.props) if (p.name !in c.params && p.name !in COMMON) fail("${n.type} has no parameter '${p.name}' (${c.params.joinToString()})", p.pos)
        val args =
            c.params.mapIndexed { i, name ->
                given[name]?.let { ex(it.value, scope) } ?: c.defaults[i] ?: fail("${n.type} needs '$name'", n.pos)
            }
        val wrapper = body.props.filter { it.name !in c.params }.associate { it.name to prop(it, scope) }
        return WNode.Use(n.type, args, wrapper, c.body, n.pos)
    }

    private fun enumOrNull(
        name: String,
        e: Expr,
        scope: Scope,
    ): Ev? {
        val options = ENUMS[name] ?: return null
        if (e is Expr.Name && e.name in options && lookup(e.name, scope) == null) return Ev.of(Str(e.name))
        return null
    }

    private fun prop(
        p: Prop,
        scope: Scope,
    ): Ev = enumOrNull(p.name, p.value, scope) ?: ex(p.value, scope)

    private fun handler(
        h: Handler,
        scope: Scope,
        params: List<String> = HANDLER_PARAMS[h.name].orEmpty(),
    ): Action {
        val inner = Scope(scope, params)
        val outer = handlerName
        handlerName = h.name
        val stmts =
            try {
                statements(h.stmts, inner)
            } finally {
                handlerName = outer
            }
        return Action(params) { env, values ->
            val e = if (params.isEmpty()) env else env.child(*Array(params.size) { values.getOrElse(it) { Null } })
            // Handlers run from touch events: a failure is reported, never thrown into the UI.
            try {
                env.host.budget.run { stmts.forEach { it(e) } }
            } catch (x: RuntimeException) {
                env.host.report("${h.name}: ${x.message ?: x}")
            }
        }
    }

    /** A handler's statements, each run in turn against the handler's frame. */
    private fun statements(
        list: List<Stmt>,
        inner: Scope,
    ): List<(Env) -> Unit> =
            list.map { s ->
                when (s) {
                    is Stmt.If -> {
                        since("if in a handler", s.pos)
                        val cond = ex(s.cond, inner)
                        val then = statements(s.then, inner)
                        val orElse = statements(s.orElse, inner)
                        val run: (Env) -> Unit = { env -> (if (cond(env).truthy) then else orElse).forEach { it(env) } }
                        run
                    }
                    is Stmt.Assign -> {
                        val slot = slots[s.name]
                        if (slot == null || s.name !in states) {
                            fail(if (slot == null) "unknown state '${s.name}'; declare it with: state ${s.name} = ..." else "'${s.name}' isn't a state and can't be assigned", s.pos)
                        }
                        val call = s.value as? Expr.Call
                        if (call?.name == "post") return@map post(call, inner, slot)
                        if (call?.name == "run") {
                            // result = run("..."): the output arrives later, when the command finishes.
                            if (call.args.size != 1 || call.named.isNotEmpty()) fail("run takes one command", call.pos)
                            val command = ex(call.args[0], inner)
                            listCommand(call.args[0], command, inner, "run(…)")
                            guest = true
                            val run: (Env) -> Unit = { env -> env.host.runInto(command(env).toString(), slot) }
                            return@map run
                        }
                        val v = ex(s.value, inner)
                        val run: (Env) -> Unit = { env -> env.host.write(slot, v(env)) }
                        run
                    }
                    is Stmt.Do -> {
                        val call = s.call as Expr.Call
                        if (call.name == "post") return@map post(call, inner, null)
                        if (call.name == "send") return@map send(call, inner)
                        val arity = Builtins.actions[call.name] ?: fail("'${call.name}' isn't an action (${Builtins.actions.keys.joinToString()})", call.pos)
                        if (call.args.size !in arity) fail("${call.name} takes ${arity.first}-${arity.last} values", call.pos)
                        val args = call.args.map { ex(it, inner) }
                        // A command word written out is checked now, so a typo fails here instead of doing nothing.
                        val c = (args.firstOrNull()?.const as? Str)?.v
                        if (c != null) {
                            when (call.name) {
                                "media" -> if (c !in MEDIA) fail("media takes ${MEDIA.joinToString()}", call.pos)
                                "volume" -> if (c !in VOLUME && c.toDoubleOrNull() == null) fail("volume takes a level in percent, or ${VOLUME.joinToString()}", call.pos)
                                "torch" -> if (c !in TORCH) fail("torch takes true, false, ${TORCH.joinToString()}", call.pos)
                                "notification" -> if (c !in NOTIFICATION) fail("notification takes ${NOTIFICATION.joinToString()} and a notification's key", call.pos)
                                "web" -> if (c !in WEB) fail("web takes ${WEB.joinToString()}", call.pos)
                            }
                        }
                        if (call.name == "calls" || call.name == "sms") phone(call, c)
                        since(call.name, call.pos)
                        if (call.name == "screen" || call.name == "close") screenAction = screenAction ?: call.pos
                        if (call.name == "web") webAt = webAt ?: call.pos
                        if (call.name in setOf("run", "terminal", "app")) {
                            listCommand(call.args[0], args[0], inner, "${call.name}(…)")
                            // A tap on terminal(...) or app(...) without Linux offers to install it; run(...) would fail unseen.
                            if (call.name == "run") guest = true
                        }
                        val run: (Env) -> Unit = { env -> env.host.act(call.name, args.map { it(env) }) }
                        run
                    }
                }
            }

    /** `post(url, body, headers)`, and `x = post(...)` into [slot]: sent from Android, so it needs no Linux. */
    private fun post(
        call: Expr.Call,
        scope: Scope,
        slot: Int?,
    ): (Env) -> Unit {
        if (call.args.size !in 1..3) fail("post(\"https://...\", body, headers) takes a URL, optionally a body and a map of headers", call.pos)
        onlyNamed(call, "pin", "method")
        since("post", call.pos)
        val method =
            call.named.firstOrNull { it.first == "method" }?.second?.let { m ->
                since(POST_METHOD, m.pos)
                (constant(m, "method") as? Str)?.v?.uppercase()?.takeIf { it in POST_METHODS }
                    ?: fail("method: is one of ${POST_METHODS.joinToString { "\"$it\"" }}", m.pos)
            } ?: "POST"
        val url = ex(call.args[0], scope)
        (url.const as? Str)?.v?.let { if (!it.startsWith("https://") && !it.startsWith("http://")) fail("post takes an http:// or https:// URL", call.args[0].pos) }
        listUrl("http $method", call.args[0], scope)
        val body = call.args.getOrNull(1)?.let { sending(it, scope, call.args[0]) }
        val headers = call.args.getOrNull(2)?.let { sending(it, scope, call.args[0]) }
        val pin = pin(call, url, scope)
        return { env ->
            val target = url(env)
            // Like any action whose value hasn't loaded: a null URL sends nothing.
            if (target != Null) {
                val fields = (headers?.invoke(env) as? Obj)?.fields.orEmpty().mapValues { it.value.toString() }
                env.host.post(target.toString(), body?.invoke(env) ?: Null, fields, slot, method, pin?.invoke(env)?.takeIf { it != Null }?.toString())
            }
        }
    }

    /**
     * Lists a request for the reviewer: each URL it can go to when they're written out, as in
     * `token == null ? null : "https://api.example.com/x"`, else "(a URL built from widget values)".
     */
    private fun listUrl(
        what: String,
        e: Expr,
        s: Scope,
    ) {
        val urls = urls(e, s)
        if (urls == null) commands += "$what (a URL built from widget values)" else urls.forEach { commands += "$what $it" }
    }

    /** The URLs [e] can be, null where it sends nothing; null when one is put together from values. */
    private fun urls(
        e: Expr,
        s: Scope,
    ): List<String>? =
        if (e is Expr.Cond) {
            (urls(e.a, s) ?: return null) + (urls(e.b, s) ?: return null)
        } else {
            when (val c = ex(e, s).const) {
                Null -> emptyList()
                is Str -> listOf(c.v)
                else -> null
            }
        }

    /**
     * A Browser's url: https only (file:, content:, javascript: and data: say where a file is or run code, and http
     * sends the page in the clear), at a host written in the file, so the review shows where it goes.
     */
    private fun browserUrl(
        e: Expr,
        s: Scope,
    ) {
        if (e is Expr.Cond) return listOf(e.a, e.b).forEach { browserUrl(it, s) }
        val whole = constText(e, s)
        val start = whole ?: constantStart(e, s)
        if (start.startsWith("http://")) fail("a Browser loads over https only", e.pos)
        if (start.isNotEmpty() && !start.startsWith("https://")) {
            fail("a Browser loads pages from the web, so https:// only: not file:, content:, javascript: or data:", e.pos)
        }
        if (ex(e, s).const == Null) return
        if (server(e, s) == null) fail("a Browser's url is https:// at a host written in the file, \"https://host/${'$'}{path}\", not a value", e.pos)
        commands += "browser GET " + (whole ?: "$start…")
    }

    /** The handler whose statements are being compiled, or the trigger's word (`every`, `on`, ...). */
    private var handlerName: String? = null

    /**
     * calls(...) and sms(...): a call or a text only from a tap (and a text from an Input's onSubmit), never from a
     * trigger, and asking for leave only from a tap, with the source that reads what it allows declared. [word] is
     * the command, null when it's a value, which could be any of them.
     */
    private fun phone(
        call: Expr.Call,
        word: String?,
    ) {
        val forms = if (call.name == "calls") CALLS else SMS
        if (word != null) {
            val (n, usage) =
                forms[word] ?: fail(
                    if (call.name == "calls") "calls takes request, call, open or contact; the contacts are in source x = android.calls" else "sms takes request, send or open; source x = android.sms says what this launcher may read",
                    call.pos,
                )
            if (call.args.size != n) fail("it's $usage", call.pos)
        }
        val trigger = handlerName in Parser.TRIGGERS
        val name = call.name
        if (name == "calls" && (word == "call" || word == null)) {
            if (trigger) fail("calls(\"call\", …) places a phone call, so it works in onTap, not in a trigger", call.pos)
            if (handlerName != "onTap") fail("calls(\"call\", …) places a phone call, so it works only in onTap", call.pos)
            commands += CALL_COMMAND
        }
        if (name == "sms" && (word == "send" || word == null)) {
            if (trigger) fail("sms(\"send\", …) sends a text as you, so it works in onTap or an Input's onSubmit, not in a trigger", call.pos)
            if (handlerName != "onTap" && handlerName != "onSubmit") fail("sms(\"send\", …) sends a text as you, so it works only in onTap or an Input's onSubmit", call.pos)
            commands += SMS_SEND_COMMAND
        }
        if (word == "request") {
            val declared = ast.body.decls.any { d -> d is Decl.Source && (d.expr as? Expr.Member)?.let { m -> m.name == name && (m.e as? Expr.Name)?.name == "android" } == true }
            if (!declared) fail("$name(\"request\") asks for what source x = android.$name reads: declare it, then x.contactsGranted says whether it's allowed", call.pos)
            if (trigger) fail("$name(\"request\") works in onTap, not in a trigger: Android asks only when you tap", call.pos)
            if (handlerName != "onTap") fail("$name(\"request\") opens Android's question, so it works only in onTap", call.pos)
        }
        if ((word == "open" || word == "contact") && trigger) fail("$name(\"$word\", …) opens an app, so it works in a handler you touch, not in a trigger", call.pos)
    }

    /** `send(x, message)`: a message on the connection of the ws(...) source `x`. */
    private fun send(
        call: Expr.Call,
        scope: Scope,
    ): (Env) -> Unit {
        if (call.args.size != 2 || call.named.isNotEmpty()) fail("send(source, message) takes a ws(...) source and a message", call.pos)
        since("send", call.pos)
        val slot = wsSlot(call.args[0], scope) ?: fail("send's first value is a ws(...) source, by its name: send(feed, {type: \"hello\"})", call.args[0].pos)
        // A secret in the message goes where the source connects.
        val name = globals[slot]!!.name
        val url = (ast.body.decls.first { it is Decl.Source && it.name == name } as Decl.Source).expr.let { (it as Expr.Call).args[0] }
        val message = sending(call.args[1], scope, url)
        return { env -> env.host.send(slot, message(env)) }
    }

    /** The slot of the ws(...) source [e] names, if it names one. */
    private fun wsSlot(
        e: Expr,
        scope: Scope,
    ): Int? {
        val name = (e as? Expr.Name)?.name ?: return null
        val ref = lookup(name, scope) as? Ref.Slot ?: return null
        return ref.index.takeIf { (globals[it] as? Global.Source)?.kind == "ws" }
    }

    private fun onlyNamed(
        call: Expr.Call,
        vararg allowed: String,
    ) {
        for ((k, v) in call.named) if (k !in allowed) fail("${call.name} takes ${allowed.joinToString(" and ") { "$it:" }}, and no other named arguments", v.pos)
    }

    /** `pin:` is the certificate's SHA-256 as hex, colons allowed, as openssl prints it. */
    private fun pin(
        call: Expr.Call,
        url: Ev,
        scope: Scope,
    ): Ev? {
        val e = call.named.firstOrNull { it.first == "pin" }?.second ?: return null
        since(HTTP_PIN, e.pos)
        (url.const as? Str)?.v?.let { if (!it.startsWith("https://") && !it.startsWith("wss://")) fail("pin: needs an https:// or wss:// URL", call.args[0].pos) }
        val pin = ex(e, scope)
        (pin.const as? Str)?.v?.let { if (Pins.normalize(it) == null) fail("pin: is a certificate's SHA-256 as 64 hex digits, like openssl x509 -noout -fingerprint -sha256 prints it", e.pos) }
        return pin
    }

    // Expressions

    private sealed interface Ref {
        class Local(
            val depth: Int,
            val index: Int,
        ) : Ref

        class Slot(
            val index: Int,
        ) : Ref
    }

    private fun lookup(
        name: String,
        scope: Scope,
    ): Ref? {
        var s: Scope? = scope
        var depth = 0
        while (s != null) {
            val i = s.names.subList(0, s.visible).lastIndexOf(name)
            if (i >= 0) return Ref.Local(depth, i)
            depth++
            s = s.parent
        }
        return slots[name]?.let { Ref.Slot(it) }
    }

    private fun isSecret(
        e: Expr,
        s: Scope,
    ) = e is Expr.Name && e.name in secrets && lookup(e.name, s) is Ref.Slot

    private fun isUnset(e: Expr) = e is Expr.Lit && (e.value == Null || e.value == Str(""))

    private fun ex(
        e: Expr,
        s: Scope,
    ): Ev =
        when (e) {
            is Expr.Lit -> Ev.of(e.value)
            is Expr.Name -> name(e, s)
            is Expr.Interp -> {
                val parts = e.parts.map { ex(it, s) }
                // Values are trimmed (command output ends in newlines); the literal text around them isn't.
                val literal = e.parts.map { it is Expr.Lit && it.value is Str }
                fold(parts) { env -> Str(parts.withIndex().joinToString("") { (i, p) -> p(env).let { v -> if (literal[i]) v.toString() else v.text() } }) }
            }
            is Expr.ListLit -> {
                val items = e.items.map { ex(it, s) }
                fold(items) { env -> Lst(items.map { it(env) }) }
            }
            is Expr.MapLit -> {
                val keys = e.entries.map { it.first }
                val vals = e.entries.map { ex(it.second, s) }
                fold(vals) { env -> Obj(LinkedHashMap<String, Value>().apply { keys.forEachIndexed { i, k -> put(k, vals[i](env)) } }) }
            }
            is Expr.Unary -> {
                val a = ex(e.e, s)
                if (e.op == "!") {
                    fold(listOf(a)) { env -> bool(!a(env).truthy) }
                } else {
                    val slow = fold(listOf(a)) { env -> a(env).num()?.let { Num(-it) } ?: Null }
                    if (numberish(a)) fastOf(a).let { x -> numeric(slow) { env -> -x.of(env) } } else slow
                }
            }
            is Expr.Binary -> {
                // `token == null` says whether it's set, which a widget shows (sign in, or the data).
                val check = (e.op == "==" || e.op == "!=") && (isSecret(e.a, s) && isUnset(e.b) || isSecret(e.b, s) && isUnset(e.a))
                val (a, b) = if (check) checking { ex(e.a, s) to ex(e.b, s) } else ex(e.a, s) to ex(e.b, s)
                when (e.op) {
                    // Like JS: `x || "none"` gives x when it's set.
                    "&&" -> fold(listOf(a, b)) { env -> a(env).let { if (!it.truthy) it else b(env) } }
                    "||" -> fold(listOf(a, b)) { env -> a(env).let { if (it.truthy) it else b(env) } }
                    "??" -> fold(listOf(a, b)) { env -> a(env).let { if (it != Null) it else b(env) } }
                    else -> {
                        val op = Builtins.operator(e.op)
                        arithmetic(e.op, a, b, fold(listOf(a, b)) { env -> op(a(env), b(env)) })
                    }
                }
            }
            is Expr.Cond -> {
                val c = ex(e.c, s)
                val a = ex(e.a, s)
                val b = ex(e.b, s)
                when {
                    c.const != null -> if (c.const.truthy) a else b
                    // `(j < 3 ? 2 : 1) * p` stays on the fast path: each branch is already a boundary of its own.
                    numberish(a) && numberish(b) -> {
                        val x = fastOf(a)
                        val y = fastOf(b)
                        Ev(null, { env -> if (c(env).truthy) a(env) else b(env) }, Fast { env -> if (c(env).truthy) x.of(env) else y.of(env) })
                    }
                    else -> Ev(null) { env -> if (c(env).truthy) a(env) else b(env) }
                }
            }
            is Expr.Member -> {
                val o = ex(e.e, s)
                fold(listOf(o)) { env -> Builtins.member(o(env), e.name) }
            }
            is Expr.Index -> {
                val o = ex(e.e, s)
                val i = ex(e.index, s)
                fold(listOf(o, i)) { env -> Builtins.index(o(env), i(env)) }
            }
            is Expr.Call -> call(e, s)
            is Expr.Lambda -> {
                val inner = Scope(s, e.params)
                val body = ex(e.body, inner)
                val n = e.params.size
                Ev(null) { env ->
                    Fn(n) { args ->
                        env.host.budget.tick()
                        // Not env.child(*...): spreading would copy the array.
                        body(Env(env.host, env, Array<Value>(n) { args.getOrElse(it) { Null } }))
                    }
                }
            }
        }

    private fun name(
        e: Expr.Name,
        s: Scope,
    ): Ev {
        when (val ref = lookup(e.name, s)) {
            is Ref.Local -> return Ev(null) { env -> env.local(ref.depth, ref.index) }
            is Ref.Slot -> {
                // Never shown, run or copied: on screen or in Linux, it would be out.
                if (e.name in secrets) {
                    sent?.add(e.name)
                    if (!secretOk) {
                        fail(
                            "${e.name} is a secret: it goes only into http(...)'s and post(...)'s headers and body, written out in them, not through a let " +
                                "({Authorization: \"Bearer \${${e.name}}\"}), or into ${e.name} == null, != null or != \"\"",
                            e.pos,
                        )
                    }
                }
                return Ev(null) { env -> env.host.read(ref.index) }
            }
            null -> {}
        }
        Builtins.constants[e.name]?.let { return Ev.of(it) }
        if (e.name in Builtins.theme) return Ev.of(Col(e.name, 0xff888888.toInt()))
        if (e.name == "time") {
            animated = true
            return Ev(null, { env -> Num(env.host.time()) }, Fast { env -> env.host.time() })
        }
        // Not reserved: widgets that already declare `rows` or `cols` keep their own.
        if (e.name in TILE || e.name == LINUX) {
            since(e.name, e.pos)
            return Ev(null) { env -> env.host.tile(e.name) }
        }
        if (e.name in ENUMS.values.flatten()) fail("'${e.name}' isn't a value here", e.pos)
        fail("unknown name '${e.name}'", e.pos)
    }

    /** Evaluates at compile time when every input is constant. */
    private fun fold(
        inputs: List<Ev>,
        f: (Env) -> Value,
    ): Ev {
        if (inputs.all { it.const != null }) {
            return runCatching { Ev.of(f(Env.root(constHost))) }.getOrElse { Ev(null, f) }
        }
        return Ev(null, f)
    }

    private fun call(
        e: Expr.Call,
        s: Scope,
    ): Ev {
        if (e.name in Builtins.actions) fail("${e.name}(...) is an action; use it in a handler like onTap", e.pos)
        if (e.name in setOf("history", "prev")) fail("${e.name}(...) keeps samples over time, so it only works as: let x = ${e.name}(...)", e.pos)
        if (e.name in setOf("cmd", "stream", "http", "file")) fail("${e.name}(...) is a source: source x = ${e.name}(\"...\")", e.pos)
        if (e.name == "post") fail("post(...) sends from a handler: onTap: post(...), or x = post(...) for the answer", e.pos)
        val b = Builtins.all[e.name] ?: fail("unknown function '${e.name}'", e.pos)
        since(e.name, e.pos)
        if (e.named.isNotEmpty()) fail("${e.name} takes no named arguments", e.named[0].second.pos)
        if (e.args.size < b.min || e.args.size > b.max) {
            fail("${e.name} takes ${if (b.min == b.max) "${b.min}" else "${b.min}-${b.max}"} arguments, not ${e.args.size}", e.pos)
        }
        val args = e.args.map { ex(it, s) }
        val impl = b.impl
        val run: (Env) -> Value = { env ->
            env.host.budget.tick()
            try {
                impl(Args(List(args.size) { args[it](env) }, emptyMap(), env.host))
            } catch (x: WidgetError) {
                throw x
            } catch (x: RuntimeException) {
                throw WidgetError("${e.name}: ${x.message}")
            }
        }
        if (b.pure && args.all { it.const != null }) {
            return runCatching { Ev.of(run(Env.root(constHost))) }.getOrElse { x -> fail(x.message ?: "can't evaluate", e.pos) }
        }
        return numericCall(e.name, args, Ev(null, run))
    }

    // The numeric fast path; see Ev.fast. A node that has it evaluates as a
    // boundary: its children run on doubles, and the result is boxed once.

    /** Could be a number: not a constant of another kind, which would always leave the fast path. */
    private fun numberish(ev: Ev) = ev.const == null || ev.const is Num

    /** [ev]'s fast form, or reading it the general way: a number, or NaN for anything else. */
    private fun fastOf(ev: Ev): Fast =
        ev.fast ?: Fast { env ->
            val v = ev(env)
            if (v is Num) v.v else Double.NaN
        }

    /** [slow] evaluated through [fast], falling back to [slow] when an input isn't a number. */
    private fun numeric(
        slow: Ev,
        fast: Fast,
    ): Ev {
        if (slow.const != null) return slow
        return Ev(
            null,
            { env ->
                val d = fast.of(env)
                if (d.isNaN()) slow(env) else Num(d)
            },
            fast,
        )
    }

    private fun arithmetic(
        op: String,
        a: Ev,
        b: Ev,
        slow: Ev,
    ): Ev {
        if (slow.const != null || !numberish(a) || !numberish(b)) return slow
        val x = fastOf(a)
        val y = fastOf(b)
        // Same results as Builtins.operator for two numbers.
        when (op) {
            "+" -> return numeric(slow) { env -> x.of(env) + y.of(env) }
            "-" -> return numeric(slow) { env -> x.of(env) - y.of(env) }
            "*" -> return numeric(slow) { env -> x.of(env) * y.of(env) }
            // Dividing by zero gives 0, but not for a NaN: that may be a null.
            "/" -> return numeric(slow) { env ->
                val p = x.of(env)
                val q = y.of(env)
                if (q == 0.0 && !p.isNaN()) 0.0 else p / q
            }
            "%" -> return numeric(slow) { env ->
                val p = x.of(env)
                val q = y.of(env)
                if (q == 0.0 && !p.isNaN()) 0.0 else ((p % q) + q) % q
            }
        }
        // A comparison of two plain values gains nothing: Builtins.operator compares numbers unboxed already.
        if (a.fast == null && b.fast == null) return slow
        val test: ((Int) -> Boolean)? =
            when (op) {
                "<" -> { c -> c < 0 }
                "<=" -> { c -> c <= 0 }
                ">" -> { c -> c > 0 }
                ">=" -> { c -> c >= 0 }
                else -> null
            }
        if (test == null) return slow
        return Ev(null) { env ->
            val p = x.of(env)
            val q = y.of(env)
            if (p.isNaN() || q.isNaN()) slow(env) else bool(test(Builtins.order(p, q)))
        }
    }

    private fun numericCall(
        name: String,
        args: List<Ev>,
        slow: Ev,
    ): Ev {
        if (!args.all(::numberish)) return slow
        val f = args.map(::fastOf)
        val fast: Fast =
            when {
                (name == "min" || name == "max") && f.size >= 2 -> {
                    val min = name == "min"
                    Fast { env ->
                        env.host.budget.tick()
                        var acc = f[0].of(env)
                        for (i in 1 until f.size) acc = if (min) Math.min(acc, f[i].of(env)) else Math.max(acc, f[i].of(env))
                        acc
                    }
                }
                f.size == 1 && name in Builtins.numeric1 -> {
                    val g = Builtins.numeric1.getValue(name)
                    val x = f[0]
                    Fast { env ->
                        env.host.budget.tick()
                        g.of(x.of(env))
                    }
                }
                f.size == 2 && name in Builtins.numeric2 -> {
                    val g = Builtins.numeric2.getValue(name)
                    val x = f[0]
                    val y = f[1]
                    Fast { env ->
                        env.host.budget.tick()
                        g.of(x.of(env), y.of(env))
                    }
                }
                f.size == 3 && name in Builtins.numeric3 -> {
                    val g = Builtins.numeric3.getValue(name)
                    val x = f[0]
                    val y = f[1]
                    val z = f[2]
                    Fast { env ->
                        env.host.budget.tick()
                        g.of(x.of(env), y.of(env), z.of(env))
                    }
                }
                else -> return slow
            }
        return numeric(slow, fast)
    }

    /** Host for folding constants: no slots, no theme, no clock. */
    private class ConstHost : Host {
        override fun read(slot: Int) = throw IllegalStateException()

        override fun write(
            slot: Int,
            value: Value,
        ) = throw IllegalStateException()

        override fun theme(name: String): Int? = null

        override fun time() = 0.0

        override fun act(
            name: String,
            args: List<Value>,
        ) = throw IllegalStateException()

        override val budget = Budget()
    }
}
