package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.render.EmbeddedBrowser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class WidgetInstanceBrowserTest {
    private val services = Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services

    private fun widget(errors: MutableList<String>): WidgetInstance =
        WidgetInstance(Compiler.compile("widget \"browser-test\" {\n meta { owl: 18 }\n Browser { url: \"https://a.example/\" }\n}"), services, { errors += it })

    @Test fun aNodeKeepsItsPageWhileItsValuesStayTheSame() {
        val errors = ArrayList<String>()
        val w = widget(errors)
        val a = Any()
        val b = Any()

        val first = w.browser(a, "https://a.example", false, 1.0)
        val second = w.browser(b, "https://b.example", false, 1.0)
        assertSame(first, w.browser(a, "https://a.example", false, 1.0))
        assertSame(second, w.browser(b, "https://b.example", false, 1.0))
        assertTrue(errors.isEmpty())
    }

    @Test fun aChangedUrlEndsTheOldPageWithoutCountingAsANewOne() {
        val errors = ArrayList<String>()
        val w = widget(errors)
        val a = Any()
        val b = Any()

        val first = w.browser(a, "https://a.example", false, 1.0)
        w.browser(b, "https://b.example", false, 1.0)
        assertNotSame(first, w.browser(a, "https://a2.example", false, 1.0))
        assertTrue(errors.isEmpty())
    }

    @Test fun stoppingClosesThemAllSoARerenderBuildsNewOnes() {
        val errors = ArrayList<String>()
        val w = widget(errors)
        val a = Any()

        val page = w.browser(a, "https://a.example", false, 1.0)
        w.stop()
        assertNotSame(page, w.browser(a, "https://a.example", false, 1.0))
        assertTrue(errors.isEmpty())
    }

    /** Links in a page: https stays in it, another app's only from a tap in the page itself, and nothing else. */
    @Test fun linksGoOnlyWhereTheyMay() {
        assertEquals(EmbeddedBrowser.LinkGoes.PAGE, EmbeddedBrowser.linkGoes("https", tapped = false, mainFrame = false))
        for (scheme in listOf("http", "file", "content", "javascript", "data", "JavaScript")) {
            assertEquals(scheme, EmbeddedBrowser.LinkGoes.NOWHERE, EmbeddedBrowser.linkGoes(scheme, tapped = true, mainFrame = true))
        }
        assertEquals(EmbeddedBrowser.LinkGoes.OTHER_APP, EmbeddedBrowser.linkGoes("intent", tapped = true, mainFrame = true))
        assertEquals(EmbeddedBrowser.LinkGoes.NOWHERE, EmbeddedBrowser.linkGoes("intent", tapped = false, mainFrame = true))
        assertEquals(EmbeddedBrowser.LinkGoes.NOWHERE, EmbeddedBrowser.linkGoes("tel", tapped = true, mainFrame = false))
    }
}
