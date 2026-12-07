package dev.omalauncher.widgets.lang

import org.junit.Assert.fail

/** A host that runs a compiled widget's handlers and writes down what they asked for, as LangTest's does. */
internal class RecordingHost(
    val program: Program,
) : Host {
    val slots = Array<Value>(program.globals.size) { Null }
    val actions = ArrayList<String>()

    init {
        program.globals.forEachIndexed { i, g -> if (g is Global.State) slots[i] = g.init(Env.root(this)) }
    }

    override fun read(slot: Int): Value = (program.globals[slot] as? Global.Let)?.value?.invoke(Env.root(this)) ?: slots[slot]

    override fun write(
        slot: Int,
        value: Value,
    ) {
        slots[slot] = value
    }

    override fun theme(name: String): Int? = null

    override fun time() = 0.0

    override fun act(
        name: String,
        args: List<Value>,
    ) {
        actions += "$name ${args.joinToString()}"
    }

    override fun post(
        url: String,
        body: Value,
        headers: Map<String, String>,
        slot: Int?,
        method: String,
        pin: String?,
    ) {
        actions += "post $slot $url $body $headers" + (if (method != "POST") " $method" else "") + (pin?.let { " pin $it" } ?: "")
    }

    override fun send(
        slot: Int,
        message: Value,
    ) {
        actions += "send $slot $message"
    }

    override val budget = Budget(10_000)

    /** Runs the widget's onTap. */
    fun tap() = program.onTap!!.run(Env.root(this), emptyList())

    /** Evaluates the only node's text. */
    fun text() = (program.root.single() as WNode.Element).props["text"]!!(Env.root(this)).toString()
}

internal fun compileError(src: String): String =
    try {
        Compiler.compile(src)
        fail("expected a compile error")
        ""
    } catch (e: CompileError) {
        Source(src).format(e)
    }
