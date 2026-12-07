package dev.omalauncher.widgets.lang

import dev.omalauncher.widgets.market.Review
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** android.sms, android.calls and the calls and texts a widget starts (owl 29): asked for, called and texted only from a tap. */
class PhoneTest {
    private fun risks(p: Program) = Review.risks(p.commands).map { it.removePrefix("command ").substringBefore(": ") }

    @Test fun androidSmsAskedForOnATapAndSentOnlyByTheUser() {
        val src = "widget {\n meta { owl: 29 }\n source m = android.sms\n state to = \"\"\n Column { if !m.contactsGranted { Text { text: \"allow\"; onTap: sms(\"request\") } }\n Input { placeholder: \"text\"; onSubmit: sms(\"send\", to, value) }\n for t in m.threads key t.id { Text { text: t.name; onTap: to = t.address } } } }"
        val p = Compiler.compile(src)
        assertEquals("android.sms", (p.globals.single { it is Global.Source } as Global.Source).kind)
        assertEquals(listOf("read your text messages, once you allow it", "send text messages when you tap"), p.commands)
        assertEquals(
            listOf("sees your text messages, login codes too; check nothing sends them elsewhere", "sends text messages as you, which can cost money; check which numbers it texts and what it says"),
            risks(p),
        )
        assertTrue(compileError(src.replace("owl: 29", "owl: 28")).contains("needs owl 29"))
        assertTrue(compileError(src.replace("\"request\"", "\"read\"")).contains("sms takes request, send or open"))
        assertTrue(compileError(src.replace("sms(\"send\", to, value)", "sms(\"send\", to)")).contains("sms(\"send\", number, text)"))
        Compiler.compile(src.replace("onTap: to = t.address", "onTap: sms(\"send\", t, \"on my way\")"))
        assertTrue(compileError(src.replace("onTap: to = t.address", "onDrag: sms(\"send\", t, \"hi\")")).contains("works only in onTap or an Input's onSubmit"))
        assertTrue(compileError(src.replace(" Column {", " every 1m { sms(\"send\", \"123\", \"hi\") }\n Column {")).contains("not in a trigger"))
        assertTrue(compileError(src.replace(" Column {", " every 1m { sms(\"request\") }\n Column {")).contains("not in a trigger"))
        assertTrue(compileError(src.replace(" Column {", " every 1m { sms(\"open\", \"123\") }\n Column {")).contains("not in a trigger"))
        assertTrue(compileError(src.replace(" Column {", " Browser { url: \"https://x.test\"; onTitle: sms(\"send\", \"123\", value) }\n Column {")).contains("works only in onTap or an Input's onSubmit"))
        val open = Compiler.compile(src.replace("sms(\"send\", to, value)", "sms(\"open\", to)"))
        assertEquals(listOf("read your text messages, once you allow it"), open.commands)
        val computed = Compiler.compile(src.replace(" state to = \"\"\n", " state to = \"\"\n state w = \"open\"\n").replace("sms(\"send\", to, value)", "sms(w, to, value)"))
        assertTrue(computed.commands.contains("send text messages when you tap"))
        assertTrue(compileError(src.replace(" source m = android.sms\n", "").replace("!m.contactsGranted", "true").replace("for t in m.threads", "for t in []")).contains("declare it"))
    }

    @Test fun androidCallsAskedForOnATapAndCalledOnlyFromOne() {
        val src = "widget \"phone\" {\n meta { owl: 29 }\n source c = android.calls\n Column { if !c.contactsGranted { Text { text: \"allow\"; onTap: calls(\"request\") } }\n for e in c.contacts key e.contact { Text { text: e.name; onTap: calls(\"call\", e) } } } }"
        val p = Compiler.compile(src)
        assertEquals("android.calls", (p.globals.single() as Global.Source).kind)
        assertEquals(listOf("read the phone's calls and contacts, once you allow it", "place phone calls when you tap"), p.commands)
        assertTrue(compileError(src.replace("owl: 29", "owl: 28")).contains("needs owl 29"))
        assertTrue(compileError(src.replace("\"request\"", "\"dial\"")).contains("calls takes request, call, open or contact"))
        // Deleting from the call log is upstream's; this launcher can't read it.
        assertTrue(compileError(src.replace("calls(\"call\", e)", "calls(\"delete\", e)")).contains("calls takes request, call, open or contact"))
        assertTrue(compileError(src.replace("calls(\"call\", e)", "calls(\"call\")")).contains("calls(\"call\", number)"))
        assertTrue(compileError(src.replace(" Column {", " every 1m { calls(\"call\", \"123\") }\n Column {")).contains("not in a trigger"))
        assertTrue(compileError(src.replace(" Column {", " every 1m { calls(\"request\") }\n Column {")).contains("not in a trigger"))
        assertTrue(compileError(src.replace(" Column {", " Browser { url: \"https://x.test\"; onTitle: calls(\"call\", \"123\") }\n Column {")).contains("works only in onTap"))
        assertTrue(compileError(src.replace(" Column {", " Browser { url: \"https://x.test\"; onTitle: calls(\"request\") }\n Column {")).contains("works only in onTap"))
        assertTrue(compileError(src.replace(" source c = android.calls\n", "").replace("!c.contactsGranted", "true").replace("for e in c.contacts", "for e in []")).contains("declare it"))
        val open = Compiler.compile(src.replace("onTap: calls(\"call\", e)", "onTap: calls(\"contact\", e)"))
        assertEquals(listOf("read the phone's calls and contacts, once you allow it"), open.commands)
        assertEquals(
            listOf("sees who you called and were called by, and your contacts; check nothing sends them elsewhere", "places phone calls as you; check which numbers it calls and when"),
            risks(p),
        )
        val computed = Compiler.compile(src.replace(" source c = android.calls\n", " source c = android.calls\n state w = \"open\"\n").replace("calls(\"call\", e)", "calls(w, e)"))
        assertTrue(computed.commands.contains("place phone calls when you tap"))
        // A tap runs it: the host gets the command and the entry.
        val host = RecordingHost(Compiler.compile("widget {\n meta { owl: 29 }\n source c = android.calls\n Text { text: \"mum\"; onTap: calls(\"call\", \"+49 30 1234\") } }"))
        (host.program.root.single() as WNode.Element).handlers["onTap"]!!.run(Env.root(host), emptyList())
        assertEquals(listOf("calls call, +49 30 1234"), host.actions)
    }
}
