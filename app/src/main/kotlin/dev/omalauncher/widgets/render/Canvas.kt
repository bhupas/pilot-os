package dev.omalauncher.widgets.render

import dev.omalauncher.ui.AdwaitaMono
import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import dev.omalauncher.ui.Palette
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Camera
import dev.omalauncher.widgets.lang.Mesh
import dev.omalauncher.widgets.lang.Meshes
import dev.omalauncher.widgets.lang.Scene3d
import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.Gradient
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.lang.WidgetError
import dev.omalauncher.widgets.lang.num
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.runtime.WidgetInstance

/** Drawing calls per frame; beyond this a Canvas stops and reports. */
private const val MAX_OPS = 2000

/** The most arguments a drawing call takes. */
private const val MAX_ARGS = 8

/** Plain-color brushes a Canvas keeps between frames. */
private const val MAX_SOLIDS = 256

/** Where the light of a scene without `light:` comes from: above, to the right, in front. */
private val DEFAULT_LIGHT = floatArrayOf(0.4f, 1f, 0.6f)

/** What a Canvas keeps between frames for its 3D: the scene's buffers, and its models' images as textures. */
private class Kept3d {
    val scene by lazy { Scene3d() }
    private val shaders = java.util.IdentityHashMap<android.graphics.Bitmap, android.graphics.BitmapShader>()
    val vertexPaint by lazy { android.graphics.Paint().apply { isFilterBitmap = true } }

    fun shader(bitmap: android.graphics.Bitmap): android.graphics.BitmapShader {
        if (shaders.size >= MAX_SOLIDS) shaders.clear()
        return shaders.getOrPut(bitmap) { android.graphics.BitmapShader(bitmap, android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT) }
    }
}

/**
 * Runs a Canvas's drawing calls in the draw phase only: values they read
 * trigger a redraw, never a recomposition. Coordinates are in dp.
 */
@Composable
internal fun CanvasNode(
    p: Props,
    modifier: Modifier,
) {
    val measurer = rememberTextMeasurer(32)
    val inst = p.inst
    val solids = remember { HashMap<Int, SolidColor>() }
    val kept3d = remember { Kept3d() }
    Canvas(modifier) {
        val d = density
        val env = p.env.child(Num((size.width / d).toDouble()), Num((size.height / d).toDouble()))
        val painter = Painter(inst, measurer, this, d, solids, kept3d)
        val started = System.nanoTime()
        try {
            inst.budget.run { scale(d, d, pivot = Offset.Zero) { with(painter) { paint(p.el.children, env) } } }
        } catch (e: WidgetError) {
            inst.report("Canvas: ${e.message}")
        } catch (e: RuntimeException) {
            inst.report("Canvas: $e")
        }
        inst.recordDraw(System.nanoTime() - started)
    }
}

private class Painter(
    val inst: WidgetInstance,
    val measurer: TextMeasurer,
    val outer: DrawScope,
    val density: Float,
    /** Plain-color brushes by ARGB, kept across frames: most ops fill with one of a few colors. */
    val solids: HashMap<Int, SolidColor>,
    val kept3d: Kept3d,
) {
    var ops = 0

    /** The scene(...) whose models are being drawn. */
    private var scene: Scene3d? = null

    private val at = FloatArray(3)
    private val turn = FloatArray(3)
    private val scale3 = FloatArray(3)

    /** Each nesting level's op's number arguments; see draw(). */
    private val numbersByDepth = ArrayList<FloatArray>()

    private var depth = 0

    fun eval(
        ev: dev.omalauncher.widgets.lang.Ev,
        env: Env,
    ): Value = inst.budget.run { ev(env) }

    fun DrawScope.paint(
        nodes: List<WNode>,
        env: Env,
    ) {
        // By index: an iterator per call adds up, this runs for every node of every frame.
        for (j in nodes.indices) {
            when (val n = nodes[j]) {
                is WNode.Draw -> draw(n, env)
                is WNode.If -> paint(if (eval(n.cond, env).truthy) n.then else n.orElse, env)
                is WNode.For -> {
                    val list = items(eval(n.list, env))
                    for (i in list.indices) paint(n.body, env.child(list[i], Num(i.toDouble())))
                }
                // Each let is computed once per draw, on first use.
                is WNode.Lets -> paint(n.children, env.lets(n.values))
                else -> {}
            }
        }
    }

    // Numbers first: num() returns a boxed Double?, and this runs for every coordinate of every op.
    private fun f(v: Value) = if (v is Num) v.v.toFloat() else v.num()?.toFloat() ?: 0f

    private fun solid(argb: Int): SolidColor {
        solids[argb]?.let { return it }
        // Colors animated over time would otherwise pile up.
        if (solids.size >= MAX_SOLIDS) solids.clear()
        return SolidColor(androidx.compose.ui.graphics.Color(argb)).also { solids[argb] = it }
    }

    /** Named arguments, evaluated when read: an op only pays for the ones it uses. */
    private inner class NamedArgs(
        private val evs: Map<String, dev.omalauncher.widgets.lang.Ev>,
        private val env: Env,
    ) {
        operator fun get(key: String): Value? = evs[key]?.let { eval(it, env) }
    }

    private val fillOnly = ArrayList<Pair<Brush, DrawStyle>>(2)
    private var stroke: Stroke? = null

    /** Fill, then stroke, as present. Reuses its list and the stroke style across ops; valid until the next call. */
    private fun styles(
        fill: Brush?,
        brush: Brush?,
        width: Float,
        cap: StrokeCap,
    ): List<Pair<Brush, DrawStyle>> {
        fillOnly.clear()
        fill?.let { fillOnly += it to Fill }
        if (brush != null) {
            val s = stroke?.takeIf { it.width == width && it.cap == cap } ?: Stroke(width, cap = cap).also { stroke = it }
            fillOnly += brush to s
        }
        return fillOnly
    }

    private fun brush(v: Value?): Brush? =
        when (v) {
            null -> null
            is Gradient -> {
                val colors = v.colors.map { androidx.compose.ui.graphics.Color(Builtins.argb(it, inst) ?: 0) }
                val c = v.coords
                if (v.radial) {
                    Brush.radialGradient(colors, Offset(c[0], c[1]), c[2].coerceAtLeast(0.01f))
                } else {
                    Brush.linearGradient(colors, Offset(c[0], c[1]), Offset(c[2], c[3]))
                }
            }
            else -> Builtins.argb(v, inst)?.let(::solid)
        }

    private fun DrawScope.draw(
        n: WNode.Draw,
        env: Env,
    ) {
        if (++ops > MAX_OPS) throw WidgetError("more than $MAX_OPS drawing calls in one frame")
        // A buffer per nesting level, kept across frames: an op nested in a translate, clip or layer can't overwrite
        // the numbers of the op around it.
        if (depth == numbersByDepth.size) numbersByDepth += FloatArray(MAX_ARGS)
        val v = numbersByDepth[depth++]
        try {
            drawOp(n, env, v)
        } finally {
            depth--
        }
    }

    private fun DrawScope.drawOp(
        n: WNode.Draw,
        env: Env,
        v: FloatArray,
    ) {
        // The first argument of these is a value (points, text, a src, art); every other one is a number,
        // read straight off the numeric fast path into [v].
        val values = if (n.op == "path" || n.op == "text" || n.op == "image" || n.op == "sprite" || n.op == "scene" || n.op == "model") 1 else 0
        val first = if (values > 0) eval(n.args[0], env) else Null
        for (i in values until n.args.size) v[i] = n.args[i].num(env, 0.0).toFloat()
        if (n.op == "model") return model(n, env, first)
        if (n.op == "scene") return scene(n, env, first)
        // Transforms take no paint: skip evaluating it (this runs per op, per frame).
        when (n.op) {
            "translate" -> return translate(v[0], v[1]) { paint(n.children!!, env) }
            "rotate" -> return rotate(v[0], Offset(v.opt(n, 1), v.opt(n, 2))) { paint(n.children!!, env) }
            "scale" -> {
                val sx = v[0]
                val sy = if (n.args.size > 1) v[1] else sx
                return scale(sx, sy, Offset(v.opt(n, 2), v.opt(n, 3))) { paint(n.children!!, env) }
            }
        }
        val named = NamedArgs(n.named, env)
        val width = named["width"]?.num()?.toFloat() ?: 1f
        val cap =
            when (named["cap"]?.toString()) {
                "round" -> StrokeCap.Round
                "square" -> StrokeCap.Square
                else -> StrokeCap.Butt
            }
        val stroke = brush(named["stroke"])
        val fill = brush(named["fill"]) ?: if (stroke == null) brush(named["color"]) ?: solid(Palette.foreground.toArgb()) else null
        val styles = styles(fill, stroke, width, cap)

        when (n.op) {
            "rect" -> {
                val r = CornerRadius(named["radius"]?.num()?.toFloat() ?: 0f)
                for ((b, s) in styles) drawRoundRect(b, Offset(v[0], v[1]), Size(v[2], v[3]), r, style = s)
            }
            "circle" -> for ((b, s) in styles) drawCircle(b, v[2], Offset(v[0], v[1]), style = s)
            "arc" -> {
                val r = v[2]
                val topLeft = Offset(v[0] - r, v[1] - r)
                // 0 degrees is 12 o'clock, clockwise, like a clock or a gauge.
                for ((b, s) in styles) drawArc(b, v[3] - 90f, v[4], s is Fill, topLeft, Size(2 * r, 2 * r), style = s)
            }
            "line" -> drawLine(stroke ?: fill!!, Offset(v[0], v[1]), Offset(v[2], v[3]), width, cap)
            "path" -> {
                val points = items(first).mapNotNull(::point)
                if (points.size < 2) return
                val path = Path()
                points.forEachIndexed { i, o -> if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                if (named["closed"]?.truthy == true) path.close()
                for ((b, s) in styles) {
                    // An unclosed path is a line: only fill it when asked to.
                    if (s is Fill && named["fill"] == null) continue
                    drawPath(path, b, style = s)
                }
            }
            "text" -> {
                val color = Builtins.argb(named["color"] ?: named["fill"] ?: Num(0.0), inst)?.let { androidx.compose.ui.graphics.Color(it) } ?: Palette.foreground
                val layout =
                    measurer.measure(
                        first.text(),
                        TextStyle(
                            color = color,
                            fontFamily = AdwaitaMono,
                            fontSize = textUnit(named["size"]) ?: 13.sp,
                            fontWeight = if (named["bold"]?.truthy == true) FontWeight.Bold else null,
                        ),
                    )
                val w = layout.size.width / density
                val h = layout.size.height / density
                val x =
                    when (named["align"]?.toString()) {
                        "center" -> v[1] - w / 2
                        "end" -> v[1] - w
                        else -> v[1]
                    }
                // Text is measured in pixels; undo the dp scale while drawing it.
                val y = v[2] - h / 2
                scale(1 / density, 1 / density, pivot = Offset.Zero) { drawText(layout, topLeft = Offset(x * density, y * density)) }
            }
            "image" -> {
                val bitmap = inst.image(first.toString()) ?: return
                drawImage(
                    bitmap,
                    dstOffset = IntOffset(v[1].toInt(), v[2].toInt()),
                    dstSize = IntSize(v[3].toInt(), v[4].toInt()),
                    // An alpha-only image (an app icon's silhouette, with monochrome icons) is a shape: color it like one.
                    colorFilter =
                        if (bitmap.config == ImageBitmapConfig.Alpha8) {
                            ColorFilter.tint(androidx.compose.ui.graphics.Color(named["color"]?.let { Builtins.argb(it, inst) } ?: Palette.foreground.toArgb()))
                        } else {
                            null
                        },
                )
            }
            "sprite" -> {
                val sprite = inst.sprite(first)
                ops += sprite.size - 1
                if (ops > MAX_OPS) throw WidgetError("more than $MAX_OPS drawing calls in one frame (a sprite run counts as one)")
                val x = v[1]
                val y = v[2]
                val px = v[3]
                // Without a palette every letter takes the fill; with one, letters it doesn't name aren't drawn.
                val palette = (named["palette"] as? Obj)?.fields
                val brushes = if (palette == null) null else HashMap<Char, Brush?>()
                for (i in 0 until sprite.size) {
                    val letter = sprite.letters[i]
                    val b = if (palette == null || brushes == null) fill else brushes.getOrPut(letter) { brush(palette[letter.toString()]) }
                    if (b == null) continue
                    val col = sprite.runs[3 * i]
                    val row = sprite.runs[3 * i + 1]
                    // Edges on whole device pixels: neighbouring runs meet exactly, with no seam and no overlap.
                    val left = snap(x + col * px)
                    val top = snap(y + row * px)
                    drawRect(b, Offset(left, top), Size(snap(x + (col + sprite.runs[3 * i + 2]) * px) - left, snap(y + (row + 1) * px) - top))
                }
            }
            "clip" -> clipRect(v[0], v[1], v[0] + v[2], v[1] + v[3]) { paint(n.children!!, env) }
            "layer" -> {
                val alpha = v[0].coerceIn(0f, 1f)
                drawIntoCanvas { c ->
                    c.saveLayer(Rect(Offset.Zero, size), Paint().apply { this.alpha = alpha })
                    // Restored even when a nested op throws (too many ops), or the rest of the screen draws into the layer.
                    try {
                        paint(n.children!!, env)
                    } finally {
                        c.restore()
                    }
                }
            }
        }
    }

    /** An optional number argument: 0 when it's left out. */
    /**
     * scene(camera) { model(...) }: the models' triangles, lit, fogged and sorted far to near, drawn at once with
     * drawVertices, which has no depth buffer. Coordinates are the Canvas's, in dp.
     */
    private fun DrawScope.scene(
        n: WNode.Draw,
        env: Env,
        camera: Value,
    ) {
        val named = NamedArgs(n.named, env)
        val s = kept3d.scene
        val light = named["light"]?.let { Meshes.vec3(it, 0f, FloatArray(3)) } ?: DEFAULT_LIGHT
        s.begin(Camera.of(camera), size.width / density, size.height / density, light, named["ambient"]?.num()?.toFloat() ?: 0.35f, named["fog"]?.let { Builtins.argb(it, inst) })
        scene = s
        try {
            paint(n.children!!, env)
        } finally {
            scene = null
        }
        s.finish()
        if (s.triangles == 0) return
        drawIntoCanvas { c ->
            val canvas = c.nativeCanvas
            val paint = kept3d.vertexPaint
            for (b in 0 until s.batches) {
                val t = s.batchTexture[b]
                paint.shader = if (t >= 0) s.textures[t] as android.graphics.Shader else null
                val start = s.batchStart[b]
                canvas.drawVertices(
                    android.graphics.Canvas.VertexMode.TRIANGLES,
                    s.batchCount[b] * 6,
                    s.verts,
                    start * 6,
                    // Always given, even untextured (no shader, so they're unused): hwui takes the texture pointer as
                    // the array's plus the *vertex* offset, so a null array past the first triangle is a native crash.
                    s.texs,
                    start * 6,
                    s.colors,
                    start * 3,
                    null,
                    0,
                    0,
                    paint,
                )
            }
            paint.shader = null
        }
    }

    /** model(mesh, at:, turn:, scale:, color:, image:, ...): one mesh's triangles, into the scene around it. */
    private fun model(
        n: WNode.Draw,
        env: Env,
        first: Value,
    ) {
        val s = scene ?: return
        val mesh = first as? Mesh ?: if (first == Null) return else throw WidgetError("model(...) takes a mesh, like cube() or parseObj(text), not ${first.text().take(40)}")
        val named = NamedArgs(n.named, env)
        val color = named["color"]?.let { Builtins.argb(it, inst) } ?: Palette.foreground.toArgb()
        // An OBJ file's materials, a terrain's colors: theme names follow the theme.
        val palette = if (mesh.palette.isEmpty()) null else IntArray(mesh.palette.size) { Builtins.argb(mesh.palette[it], inst) ?: color }
        var shader: android.graphics.Shader? = null
        var tw = 0f
        var th = 0f
        named["image"]?.takeIf { it != Null }?.let { src ->
            inst.image(src.toString())?.asAndroidBitmap()?.let { bitmap ->
                shader = kept3d.shader(bitmap)
                tw = bitmap.width.toFloat()
                th = bitmap.height.toFloat()
            }
        }
        s.add(
            mesh,
            Meshes.vec3(named["at"], 0f, at),
            Meshes.vec3(named["turn"], 0f, turn),
            Meshes.vec3(named["scale"], 1f, scale3),
            color,
            palette,
            named["ambient"]?.num()?.toFloat() ?: Float.NaN,
            named["smooth"]?.truthy ?: mesh.smooth,
            named["twoSided"]?.truthy == true,
            shader,
            tw,
            th,
        )
    }

    private fun FloatArray.opt(
        n: WNode.Draw,
        i: Int,
    ) = if (n.args.size > i) this[i] else 0f

    /** A dp coordinate rounded to the nearest device pixel. */
    private fun snap(v: Float) = Math.round(v * density) / density

    private fun point(v: Value): Offset? =
        when (v) {
            is Lst -> if (v.items.size >= 2) Offset(f(v.items[0]), f(v.items[1])) else null
            is Obj -> Offset(f(v.fields["x"] ?: return null), f(v.fields["y"] ?: return null))
            else -> null
        }
}

/** Declared for every shader; widget code must not declare them again. */
private const val SHADER_HEADER = "uniform float2 size;\nuniform float time;\n"

/** A full-bleed AGSL fragment shader: `half4 main(float2 fragCoord)`, redrawn every frame it reads time. */
@RequiresApi(33)
@Composable
internal fun ShaderNode(
    p: Props,
    modifier: Modifier,
) {
    val inst = p.inst
    val code = p.observe("code")?.toString().orEmpty()
    val shader = remember(code) { runCatching { RuntimeShader(SHADER_HEADER + code) }.onFailure { inst.report("Shader: ${it.message}") }.getOrNull() }
    val fallback = p.color("fallback") { Palette.surface }
    if (shader == null) {
        Spacer(modifier.drawBehind { drawRect(fallback()) })
        return
    }
    val brush = remember(shader) { ShaderBrush(shader) }
    Spacer(
        modifier.drawBehind {
            val started = System.nanoTime()
            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("time", inst.time().toFloat())
            (p.now("uniforms") as? Obj)?.fields?.forEach { (name, v) ->
                try {
                    when {
                        v is Lst -> shader.setFloatUniform(name, v.items.map { f -> f.num()?.toFloat() ?: 0f }.toFloatArray())
                        v.num() != null -> shader.setFloatUniform(name, v.num()!!.toFloat())
                        else ->
                            Builtins.argb(v, inst)?.let { c ->
                                val col = androidx.compose.ui.graphics.Color(c)
                                shader.setFloatUniform(name, col.red, col.green, col.blue, col.alpha)
                            }
                    }
                } catch (e: IllegalArgumentException) {
                    inst.report("Shader uniform '$name': ${e.message}")
                }
            }
            drawRect(brush)
            inst.recordDraw(System.nanoTime() - started)
        },
    )
}
