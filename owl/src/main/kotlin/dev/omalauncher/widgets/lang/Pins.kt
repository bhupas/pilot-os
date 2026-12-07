package dev.omalauncher.widgets.lang

import java.security.MessageDigest

/** `pin:` on a request: a server's certificate, by the SHA-256 of its DER bytes, as lowercase hex. */
object Pins {
    private val HEX = Regex("[0-9a-f]{64}")

    /** Accepts openssl's form, with colons or spaces. */
    fun normalize(pin: String): String? = pin.lowercase().filter { it != ':' && !it.isWhitespace() }.takeIf { HEX.matches(it) }

    fun of(der: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
}
