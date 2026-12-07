package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** post(...), secrets and, from owl 17, pinned certificates and WebSockets: what a widget sends from Android. */
class RequestTest {
    @Test fun postSendsFromHandlers() {
        val p =
            Compiler.compile(
                "widget {\n meta { owl: 12 }\n state id = \"a b\"\n state tok = null\n state sent = null\n" +
                    " onTap: { tok = post(\"https://x.test/token\", {code: id}, {Authorization: \"Bearer ${'$'}{id}\"}); post(\"https://x.test/s/${'$'}{id}\") }\n" +
                    " every 5s { sent = post(tok == null ? null : \"https://x.test/poll\", \"raw\") }\n Text { text: id } }",
            )
        val host = RecordingHost(p)
        host.tap()
        assertEquals(listOf("post 1 https://x.test/token {code: a b} {Authorization=Bearer a b}", "post null https://x.test/s/a b null {}"), host.actions)
        host.actions.clear()
        // A null URL sends nothing.
        p.triggers.single().action.run(Env.root(host), emptyList())
        assertEquals(emptyList<String>(), host.actions)
        assertEquals(setOf("http POST https://x.test/token", "http POST (a URL built from widget values)", "http POST https://x.test/poll"), p.commands.toSet())
        assertFalse(p.needsLinux)
        assertTrue(compileError("widget {\n meta { owl: 11 }\n onTap: post(\"https://x.test/\")\n Text { text: 1 } }").contains("post needs owl 12"))
        assertTrue(compileError("widget {\n meta { owl: 12 }\n onTap: post(\"file:///x\")\n Text { text: 1 } }").contains("http:// or https://"))
        assertTrue(compileError("widget {\n meta { owl: 12 }\n Text { text: post(\"https://x.test/\") } }").contains("sends from a handler"))
    }

    @Test fun postMethods() {
        val p =
            Compiler.compile(
                "widget {\n meta { owl: 12 }\n" +
                    " onTap: { post(\"https://x.test/items/1\", null, {}, method: \"delete\"); post(\"https://x.test/b\", {a: 1}, {}, method: \"PUT\"); post(\"https://x.test/c\", {a: 2}, {}, method: \"patch\") }\n" +
                    " Text { text: 1 } }",
            )
        val host = RecordingHost(p)
        host.tap()
        assertEquals(listOf("post null https://x.test/items/1 null {} DELETE", "post null https://x.test/b {a: 1} {} PUT", "post null https://x.test/c {a: 2} {} PATCH"), host.actions)
        assertEquals(setOf("http DELETE https://x.test/items/1", "http PUT https://x.test/b", "http PATCH https://x.test/c"), p.commands.toSet())
        val w = "widget {\n meta { owl: 12 }\n onTap: post(\"https://x.test/\", null, {}, "
        assertTrue(compileError(w + "method: \"HEAD\")\n Text { text: 1 } }").contains("method: is one of"))
        assertTrue(compileError(w + "retries: 3)\n Text { text: 1 } }").contains("no other named arguments"))
    }

    /** A secret only goes into a request's headers and body, or a check that it's set (owl 12). */
    @Test fun secretsOnlyGoIntoRequests() {
        val w = "widget {\n meta { owl: 12 }\n state token = null secret\n state out = null\n"
        val p =
            Compiler.compile(
                w + " source s = http(token == null ? null : \"https://x.test/a\", {Authorization: \"Bearer ${'$'}{token}\"})\n" +
                    " onTap: { if token == null { token = \"t\" } else { out = post(\"https://x.test/b\", {t: token}, {}) } }\n Text { text: token != \"\" ? \"in\" : \"out\" } }",
            )
        val host = RecordingHost(p)
        assertEquals("in", host.text())
        host.tap()
        host.tap()
        assertEquals(listOf("post 1 https://x.test/b {t: t} {}"), host.actions)
        assertTrue((p.globals[0] as Global.State).secret)
        for (leak in listOf("Text { text: token }", "Text { text: \"x\"; onTap: copy(token) }", "Text { text: \"x\"; onTap: run(\"echo ${'$'}{token}\") }", "Text { text: (token ?? \"\") == \"a\" }")) {
            assertTrue(leak, compileError("$w $leak }").contains("token is a secret"))
        }
        compileError(w + " on token { out = 1 }\n Text { text: 1 } }").let { assertTrue(it, it.contains("token is a secret")) }
        compileError(w + " source s = http(\"https://x.test/${'$'}{token}\")\n Text { text: 1 } }").let { assertTrue(it, it.contains("token is a secret")) }
        // Bound to the servers it goes to, which are written out, so an edit can't send it elsewhere unnoticed.
        assertEquals(mapOf("token" to listOf("https://x.test")), p.secretHosts)
        compileError(w + " state h = \"x.test\"\n source s = http(\"https://${'$'}{h}/a\", {A: token})\n Text { text: 1 } }").let { assertTrue(it, it.contains("server it goes to is written out")) }
        compileError(w + " state u = \"https://x.test\"\n onTap: post(u, {t: token})\n Text { text: 1 } }").let { assertTrue(it, it.contains("server it goes to is written out")) }
        assertEquals(listOf("https://x.test:8443"), Compiler.compile(w + " onTap: post(\"https://X.test:8443\", {t: token})\n Text { text: 1 } }").secretHosts["token"])
        compileError(w + " onTap: post(\"http://x.test/a\", {t: token})\n Text { text: 1 } }").let { assertTrue(it, it.contains("only to an https:// server")) }
        compileError(w + " onTap: post(\"https://x.test@evil.test/a\", {t: token})\n Text { text: 1 } }").let { assertTrue(it, it.contains("server it goes to is written out")) }
        val many = "${'$'}{out == null ? \"a\" : \"b\"}".repeat(4)
        for (url in listOf("\"https://x.test/${'$'}{out}\"", "\"https://x.test/$many\"")) {
            assertEquals(url, listOf("https://x.test"), Compiler.compile("$w source s = http($url, {A: token})\n Text { text: 1 } }").secretHosts["token"])
        }
        compileError(w + " source s = http(\"https://x.test${'$'}{out}\", {A: token})\n Text { text: 1 } }").let { assertTrue(it, it.contains("server it goes to is written out")) }
        compileError(w + " let auth = \"Bearer ${'$'}{token}\"\n Text { text: 1 } }").let { assertTrue(it, it.contains("not through a let")) }
        compileError("widget {\n meta { owl: 12 }\n state token = null secret persist\n Text { text: 1 } }").let { assertTrue(it, it.contains("without persist")) }
        compileError("widget {\n meta { owl: 11 }\n state token = null secret\n Text { text: 1 } }").let { assertTrue(it, it.contains("secret needs owl 12")) }
    }

    @Test fun pinnedRequests() {
        val pin = "AB:" + "cd".repeat(31)
        val p =
            Compiler.compile(
                "widget {\n meta { owl: 17 }\n source h = http(\"https://pc.lan:8759/a\", {}, pin: \"$pin\") json\n" +
                    " onTap: post(\"https://pc.lan:8759/h/1\", null, {}, method: \"delete\", pin: \"$pin\")\n" +
                    " Text { text: h } }",
            )
        val host = RecordingHost(p)
        assertEquals(pin, (p.globals[0] as Global.Source).pin!!(Env.root(host)).toString())
        host.tap()
        assertEquals(listOf("post null https://pc.lan:8759/h/1 null {} DELETE pin $pin"), host.actions)
        assertEquals(setOf("http GET https://pc.lan:8759/a", "http DELETE https://pc.lan:8759/h/1"), p.commands.toSet())
        assertEquals("ab" + "cd".repeat(31), Pins.normalize(pin))
        assertEquals(null, Pins.normalize("abcd"))
        val w = "widget {\n meta { owl: 17 }\n onTap: post(\"https://x.test/\", null, {}, "
        assertTrue(compileError("widget {\n meta { owl: 16 }\n source h = http(\"https://x.test/\", {}, pin: \"$pin\")\n Text { text: h } }").contains("needs owl 17"))
        assertTrue(compileError(w + "pin: \"abcd\")\n Text { text: 1 } }").contains("64 hex digits"))
        assertTrue(compileError("widget {\n meta { owl: 17 }\n source h = http(\"http://x.test/\", {}, pin: \"$pin\")\n Text { text: h } }").contains("pin: needs an https://"))
        assertTrue(compileError("widget {\n meta { owl: 17 }\n source h = http(\"https://x.test/\", {}, retries: 3)\n Text { text: h } }").contains("http takes pin:, and no other"))
    }

    @Test fun webSockets() {
        val pin = "ab".repeat(32)
        val p =
            Compiler.compile(
                "widget {\n meta { owl: 17 }\n state token = null secret\n state cols = 80\n" +
                    " source t = ws(token == null ? null : \"wss://pc.lan:8759/stream?viewport=1\", {Authorization: \"Bearer ${'$'}{token}\"}, pin: \"$pin\") json status\n" +
                    " source h = ws(\"ws://192.168.1.2/harnesses\")\n" +
                    " when t.open { send(t, {type: \"viewport\", columns: cols, auth: token}) }\n" +
                    " every 10s { send(h, \"ping\") }\n Text { text: t.out } }",
            )
        val t = p.globals[2] as Global.Source
        assertEquals("ws", t.kind)
        assertTrue(t.json && t.status && t.headers != null && t.pin != null)
        assertEquals(setOf("websocket wss://pc.lan:8759/stream?viewport=1", "websocket ws://192.168.1.2/harnesses"), p.commands.toSet())
        assertFalse(p.needsLinux)
        assertEquals(mapOf("token" to listOf("wss://pc.lan:8759")), p.secretHosts)
        val host = RecordingHost(p)
        host.slots[0] = Str("tk")
        p.triggers.forEach { it.action.run(Env.root(host), emptyList()) }
        assertEquals(listOf("send 2 {type: viewport, columns: 80, auth: tk}", "send 3 ping"), host.actions)

        val w = "widget {\n meta { owl: 17 }\n"
        compileError(w + " source s = ws(\"https://x.test/\")\n Text { text: s } }").let { assertTrue(it, it.contains("ws:// or wss://")) }
        compileError(w + " source s = ws(\"wss://x.test/\") every 5s\n Text { text: s } }").let { assertTrue(it, it.contains("no every or timeout")) }
        compileError(w + " source s = http(\"https://x.test/\")\n Text { text: 1; onTap: send(s, 1) } }").let { assertTrue(it, it.contains("send's first value is a ws(...) source")) }
        compileError(w + " source s = ws(\"wss://x.test/\")\n Text { text: 1; onTap: send(s) } }").let { assertTrue(it, it.contains("takes a ws(...) source and a message")) }
        compileError(w + " source s = ws(\"ws://x.test/\", {}, pin: \"$pin\")\n Text { text: s } }").let { assertTrue(it, it.contains("pin: needs an https:// or wss:// URL")) }
        compileError(w + " source s = ws(\"wss://x.test/\")\n Text { text: send(s, 1) } }").let { assertTrue(it, it.contains("is an action")) }
        compileError(w + " state k = null secret\n source s = ws(\"ws://x.test/\")\n Text { text: 1; onTap: send(s, {k: k}) } }").let { assertTrue(it, it.contains("only to a wss:// server")) }
        compileError(w + " state k = null secret\n source s = ws(\"ws://x.test/\", {A: k})\n Text { text: s } }").let { assertTrue(it, it.contains("only to a wss:// server")) }
        compileError("widget {\n meta { owl: 16 }\n source s = ws(\"wss://x.test/\")\n Text { text: s } }").let { assertTrue(it, it.contains("ws needs owl 17")) }
    }

    @Test fun onEachMessage() {
        val p =
            Compiler.compile(
                "widget {\n meta { owl: 17 }\n state n = 0\n source feed = ws(\"wss://x.test/io\")\n" +
                    " on feed each { if value == \"2\" { send(feed, \"3\") }; n = n + 1 }\n Text { text: n } }",
            )
        val tr = p.triggers.single()
        assertEquals(1, tr.each)
        val host = RecordingHost(p)
        repeat(2) { tr.action.run(Env.root(host), listOf(Str("2"), Null)) }
        tr.action.run(Env.root(host), listOf(Str("hello"), Null))
        assertEquals(listOf("send 1 3", "send 1 3"), host.actions)
        assertEquals(Num(3.0), host.slots[0])
        val w = "widget {\n meta { owl: 17 }\n"
        compileError(w + " source s = http(\"https://x.test/\")\n on s each { }\n Text { text: s } }").let { assertTrue(it, it.contains("every message of a ws(...) source")) }
        compileError(w + " source s = ws(\"wss://x.test/\")\n on s.type each { }\n Text { text: s } }").let { assertTrue(it, it.contains("every message of a ws(...) source")) }
        compileError("widget {\n meta { owl: 16 }\n source s = ws(\"wss://x.test/\")\n on s each { }\n Text { text: s } }").let { assertTrue(it, it.contains("needs owl 17")) }
    }

    @Test fun passwordFieldsNeedOwl12() {
        Compiler.compile("widget {\n meta { owl: 12 }\n state t = null secret\n Input { password: true; onSubmit: t = value } }")
        compileError("widget {\n meta { owl: 9 }\n Input { password: true } }").let { assertTrue(it, it.contains("Input.password needs owl 12")) }
    }
}
