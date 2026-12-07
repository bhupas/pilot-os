package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Browser tiles and web(...) (owl 18). */
class BrowserTest {
    private val owl18 = "meta { owl: 18 }"

    private fun browserWidget(body: String) = Compiler.compile("widget {\n $owl18\n $body\n}")

    private fun browserError(body: String) = compileError("widget {\n $owl18\n $body\n}")

    @Test fun browserNeedsItsLevel() {
        assertTrue(compileError("widget {\n Browser { url: \"https://a.test/\" }\n}").contains("Browser needs owl 18: add meta { owl: 18 }"))
        assertTrue(compileError("widget {\n meta { owl: 17 }\n Browser { url: \"https://a.test/\" }\n}").contains("Browser needs owl 18"))
        assertEquals(18, browserWidget("Browser { url: \"https://a.test/\" }").level)
        assertTrue(compileError("widget {\n meta { owl: 17 }\n Text { text: \"x\"; onTap: web(\"back\") }\n}").contains("web needs owl 18"))
    }

    @Test fun browserNodeAndItsHandlers() {
        val p = browserWidget("state t = \"\"\n Browser { url: \"https://a.test/weather\"; onNavigate: t = value; onTitle: t = value; onProgress: t = value }")
        val el = p.root.single() as WNode.Element
        assertEquals("Browser", el.kind)
        assertTrue(p.browser)
        assertEquals(false, p.terminal)
        assertEquals(false, p.needsLinux)
        assertEquals(listOf("browser GET https://a.test/weather"), p.commands)
        assertEquals(listOf("value"), el.handlers["onNavigate"]!!.params)
        assertTrue(browserError("state t = \"\"\n Text { text: \"x\"; onTitle: t = value }").contains("onTitle only works on Browser"))
    }

    @Test fun browsersLoadHttpsOnlyAtAFixedHost() {
        assertTrue(browserError("Browser { }").contains("a Browser needs a url"))
        assertTrue(browserError("Browser { url: \"http://a.test/\" }").contains("a Browser loads over https only"))
        for (bad in listOf("file:///sdcard/x.html", "content://com.android.providers/x", "javascript:alert(1)", "data:text/html,hi")) {
            val e = browserError("Browser { url: \"$bad\" }")
            assertTrue(e, e.contains("a Browser loads pages from the web"))
        }
        assertTrue(browserError("state v = \"x\"\n Browser { url: \"https://${'$'}{v}/x\" }").contains("at a host written in the file"))
        assertTrue(browserError("state v = \"x\"\n Browser { url: v }").contains("at a host written in the file"))
        assertTrue(browserError("state v = \"x\"\n Browser { url: \"https://a.test${'$'}{v}\" }").contains("at a host written in the file"))
        val p = browserWidget("state v = \"x\"\n Browser { url: \"https://a.test/${'$'}{v}\"; js: true; zoom: 1.5 }")
        assertEquals(listOf("browser GET https://a.test/…"), p.commands)
        assertTrue(browserError("Browser { url: \"https://a.test/\"; tabs: 2 }").contains("Browser has no property 'tabs'"))
        assertEquals(listOf("http GET https://a.test/"), browserWidget("source s = http(\"https://a.test/\") json\n Browser { url: null }").commands)
        assertEquals(
            listOf("browser GET https://a.test/", "browser GET https://b.test/"),
            browserWidget("state b = false\n Browser { url: b ? \"https://b.test/\" : \"https://a.test/\" }").commands.sorted(),
        )
    }

    @Test fun twoBrowsersAtMost() {
        assertEquals(
            listOf("browser GET https://a.test/", "browser GET https://b.test/"),
            browserWidget("Column {\n Browser { url: \"https://a.test/\" }\n Browser { url: \"https://b.test/\" }\n }").commands,
        )
        val e = browserError("Column {\n Browser { url: \"https://a.test/\" }\n Browser { url: \"https://b.test/\" }\n Browser { url: \"https://c.test/\" }\n }")
        assertTrue(e, e.contains("a widget has room for 2 Browsers"))
        assertTrue(e, e.contains("setting a Browser's url instead"))
    }

    @Test fun aBrowserGoesOnATileOnce() {
        val page = "Browser { url: \"https://a.test/\" }"
        val inFor = browserError("state xs = [1, 2]\n Column {\n for x in xs { $page }\n }")
        assertTrue(inFor, inFor.contains("a Browser can't go inside a for or a component"))
        val inComponent = browserError("component Page() { $page }\n Page { }")
        assertTrue(inComponent, inComponent.contains("a Browser can't go inside a for or a component"))
        assertTrue(browserError("Text { text: \"x\" }\n screen { $page }").contains("a Browser goes on a widget's tile"))
    }

    @Test fun webWithoutABrowserDoesntCompile() {
        val e = browserError("Button { text: \"‹\"; onTap: web(\"back\") }")
        assertTrue(e, e.contains("web(...) steers this file's Browser, and it has none"))
        browserWidget("Column {\n Button { text: \"‹\"; onTap: web(\"back\") }\n Browser { url: \"https://a.test/\" }\n }")
    }

    @Test fun webSteersABrowser() {
        val p = browserWidget("state t = \"\"\n Browser { url: \"https://a.test/\"; onNavigate: t = value; onTap: web(\"reload\") }")
        val host = RecordingHost(p)
        val el = p.root.single() as WNode.Element
        el.handlers["onTap"]!!.run(Env.root(host), emptyList())
        assertEquals(listOf("web reload"), host.actions)
        el.handlers["onNavigate"]!!.run(Env.root(host), listOf(Str("https://a.test/next")))
        assertEquals(Str("https://a.test/next"), host.slots[0])
        assertTrue(browserError("Browser { url: \"https://a.test/\"; onTap: web(\"sideways\") }").contains("web takes back, forward, reload, stop"))
        assertTrue(browserError("Browser { url: \"https://a.test/\"; onTap: web(\"back\", 2) }").contains("web takes 1-1 values"))
    }
}
