package dev.omalauncher.widgets

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.net.URL

class RedirectTest {
    private val api = URL("https://api.test/v1/items")

    @Test fun headersStayOnTheServerTheWidgetWroteOut() {
        assertEquals(origin(api), origin(URL("https://API.test:443/v2/items")))
        for (other in listOf("https://evil.test/v1/items", "https://api.test:8443/v1/items", "http://api.test/v1/items")) {
            assertNotEquals(other, origin(api), origin(URL(other)))
        }
    }

    @Test fun neverFromHttpsDownToHttp() {
        assertThrows(IOException::class.java) { redirect(302, api, URL("http://api.test/v1/items")) }
        assertEquals("http", redirect(302, URL("http://a.test/"), URL("http://b.test/")).url.protocol)
        assertEquals("https", redirect(302, URL("http://a.test/"), URL("https://a.test/")).url.protocol)
    }

    @Test fun onlyToHttp() {
        assertThrows(IOException::class.java) { redirect(302, api, URL("ftp://api.test/items")) }
    }

    /** A post(...)'s body, a secret in it maybe, goes only to the server the widget wrote out. */
    @Test fun aBodyStaysOnItsServer() {
        val body = "{\"t\":1}".toByteArray()
        assertThrows(IOException::class.java) { redirect(307, api, URL("https://evil.test/"), "POST", body) }
        assertThrows(IOException::class.java) { redirect(308, api, URL("https://evil.test/"), "PUT", body) }
        redirect(307, api, URL("https://api.test/v2/items"), "POST", body).let {
            assertEquals("POST", it.method)
            assertArrayEquals(body, it.body)
        }
        // As browsers do: a 303, or a 301 or 302 after a POST, asks for the new place with a GET and no body.
        for (code in listOf(301, 302, 303)) {
            redirect(code, api, URL("https://evil.test/"), "POST", body).let {
                assertEquals("GET", it.method)
                assertNull(it.body)
            }
        }
        assertEquals("PUT", redirect(302, api, URL("https://api.test/v2"), "PUT", body).method)
    }
}
