package dev.omalauncher

import dev.omalauncher.widgets.lang.Pins
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** GETs [url] whole, bypassing any cache. Anything but a 200 is an [IOException]. Blocking. */
fun httpGet(
    url: String,
    connectTimeout: Int = 10_000,
    readTimeout: Int = 20_000,
): ByteArray = httpGet(url, connectTimeout, readTimeout) { it.readBytes() }

/** GETs [url], bypassing any cache, and hands its body to [read], for one too big to hold whole. Blocking. */
fun <T> httpGet(
    url: String,
    connectTimeout: Int = 10_000,
    readTimeout: Int = 20_000,
    read: (InputStream) -> T,
): T {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = connectTimeout
    c.readTimeout = readTimeout
    c.useCaches = false
    try {
        if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} for $url")
        return c.inputStream.use(read)
    } finally {
        c.disconnect()
    }
}

/**
 * Trusts only the certificate whose SHA-256 is [pin] (normalized, see [Pins]), whoever signed it and
 * whatever host it names, so a server on the LAN with a certificate of its own, at any of its
 * addresses, is reachable and nothing else answering there is. A different certificate fails the
 * handshake with a message that says the SHA-256 it had.
 */
fun HttpsURLConnection.pin(pin: String) {
    sslSocketFactory = pinnedSocketFactory(pin)
    // The handshake checked the certificate; its names don't matter.
    hostnameVerifier = HostnameVerifier { _, _ -> true }
}

/** Android reuses a pinned connection only with the same factory. */
private val pinnedFactories = ConcurrentHashMap<String, SSLSocketFactory>()

fun pinnedSocketFactory(pin: String): SSLSocketFactory = pinnedFactories.getOrPut(pin) { pinnedFactory(pin) }

private fun pinnedFactory(pin: String): SSLSocketFactory {
    val trust =
        object : X509TrustManager {
            override fun checkClientTrusted(
                chain: Array<out X509Certificate>,
                authType: String,
            ) = throw CertificateException("no client certificates")

            override fun checkServerTrusted(
                chain: Array<out X509Certificate>,
                authType: String,
            ) {
                val had = Pins.of((chain.firstOrNull() ?: throw CertificateException("no certificate")).encoded)
                if (had != pin) throw CertificateException("the server's certificate isn't the pinned one; its SHA-256 is $had")
            }

            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
    return SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }.socketFactory
}
