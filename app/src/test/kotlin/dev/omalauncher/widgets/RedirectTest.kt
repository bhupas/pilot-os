package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
        assertThrows(IOException::class.java) { redirect(api, URL("http://api.test/v1/items")) }
        assertEquals("http", redirect(URL("http://a.test/"), URL("http://b.test/")).protocol)
        assertEquals("https", redirect(URL("http://a.test/"), URL("https://a.test/")).protocol)
    }

    @Test fun onlyToHttp() {
        assertThrows(IOException::class.java) { redirect(api, URL("ftp://api.test/items")) }
    }
}
