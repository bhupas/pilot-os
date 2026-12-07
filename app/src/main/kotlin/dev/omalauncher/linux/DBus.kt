package dev.omalauncher.linux

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.EOFException
import java.io.File
import java.io.InputStream

/**
 * Just enough of D-Bus to offer a service on the guest's session bus from the launcher ([LinuxNotifications]): signing
 * in, calls in and replies out, and reading any value a client sends. Little-endian only, as dbus-daemon on the phone
 * writes; no Unix fds.
 */
internal class DBusMessage(
    val type: Int,
    val flags: Int,
    val serial: Long,
    val path: String? = null,
    val iface: String? = null,
    val member: String? = null,
    val errorName: String? = null,
    val replySerial: Long? = null,
    val destination: String? = null,
    val sender: String? = null,
    val signature: String = "",
    /** The body's values, one per complete type in [signature]. */
    val args: List<Any?> = emptyList(),
) {
    companion object {
        const val CALL = 1
        const val RETURN = 2
        const val ERROR = 3
        const val SIGNAL = 4
        const val NO_REPLY_EXPECTED = 1
    }
}

/** Builds a message's bytes, aligned as D-Bus counts from the start of the message. */
internal class DBusOut {
    private var b = ByteArray(256)
    var size = 0
        private set

    fun bytes() = b.copyOf(size)

    private fun put(v: Int) {
        if (size == b.size) b = b.copyOf(b.size * 2)
        b[size++] = v.toByte()
    }

    fun pad(n: Int) {
        while (size % n != 0) put(0)
    }

    fun byte(v: Int) = put(v)

    fun u32(v: Long) {
        pad(4)
        for (i in 0 until 4) put((v shr (8 * i)).toInt() and 0xff)
    }

    fun str(s: String) {
        val bytes = s.toByteArray()
        u32(bytes.size.toLong())
        bytes.forEach { put(it.toInt()) }
        put(0)
    }

    fun sig(s: String) {
        put(s.length)
        s.forEach { put(it.code) }
        put(0)
    }

    /** An array whose elements align to [align]; its length counts only what [elements] write. */
    fun array(
        align: Int,
        elements: DBusOut.() -> Unit,
    ) {
        u32(0)
        val at = size - 4
        pad(align)
        val start = size
        elements()
        val length = size - start
        for (i in 0 until 4) b[at + i] = (length shr (8 * i)).toByte()
    }

    /** The values of [signature]: strings (s, o), unsigned and signed ints (u, i), and arrays of strings (as). */
    fun values(
        signature: String,
        values: List<Any?>,
    ) {
        var i = 0
        for (v in values) {
            when (signature[i]) {
                's', 'o' -> str(v as String)
                'u', 'i' -> u32((v as Number).toLong())
                'a' -> {
                    check(signature[i + 1] == 's') { "only as" }
                    @Suppress("UNCHECKED_CAST")
                    array(4) { (v as List<String>).forEach(::str) }
                    i++
                }
                else -> error("can't write ${signature[i]}")
            }
            i++
        }
    }
}

/** Reads values from a message's bytes; alignment counts from the start of the message, at [base]. */
internal class DBusIn(
    private val b: ByteArray,
    var p: Int,
    private val base: Int = 0,
) {
    fun align(n: Int) {
        p = base + (p - base + n - 1) / n * n
    }

    fun byte() = b[p++].toInt() and 0xff

    private fun uint(bytes: Int): Long {
        align(bytes)
        var v = 0L
        for (i in 0 until bytes) v = v or ((b[p + i].toLong() and 0xff) shl (8 * i))
        p += bytes
        return v
    }

    fun u32() = uint(4)

    private fun text(length: Int): String = String(b, p, length).also { p += length + 1 }

    /** Reads the complete type at [sig][i] into [out]; returns the index after it. */
    fun value(
        sig: String,
        i: Int,
        out: MutableList<Any?>,
    ): Int {
        when (val c = sig[i]) {
            '(' -> {
                align(8)
                val fields = ArrayList<Any?>()
                var j = i + 1
                while (sig[j] != ')') j = value(sig, j, fields)
                out.add(fields)
                return j + 1
            }
            'a' -> {
                val length = u32().toInt()
                align(alignment(sig[i + 1]))
                val end = p + length
                if (sig[i + 1] == '{') {
                    val map = LinkedHashMap<Any?, Any?>()
                    while (p < end) {
                        align(8)
                        val kv = ArrayList<Any?>(2)
                        value(sig, value(sig, i + 2, kv), kv)
                        map[kv[0]] = kv[1]
                    }
                    out.add(map)
                } else {
                    val items = ArrayList<Any?>()
                    while (p < end) value(sig, i + 1, items)
                    out.add(items)
                }
                return completeEnd(sig, i + 1)
            }
            'v' -> {
                val one = ArrayList<Any?>(1)
                value(text(byte()), 0, one)
                out.add(one.firstOrNull())
            }
            'y' -> out.add(byte())
            'b' -> out.add(u32() != 0L)
            'n' -> out.add(uint(2).toInt().toShort())
            'q' -> out.add(uint(2).toInt())
            'i' -> out.add(u32().toInt())
            'u', 'h' -> out.add(u32())
            'x', 't' -> out.add(uint(8))
            'd' -> out.add(Double.fromBits(uint(8)))
            's', 'o' -> out.add(text(u32().toInt()))
            'g' -> out.add(text(byte()))
            else -> throw IllegalArgumentException("unknown D-Bus type $c")
        }
        return i + 1
    }

    /** Every complete type in [sig]. */
    fun values(sig: String): List<Any?> {
        val out = ArrayList<Any?>()
        var i = 0
        while (i < sig.length) i = value(sig, i, out)
        return out
    }

    private companion object {
        fun alignment(c: Char) =
            when (c) {
                'y', 'g', 'v' -> 1
                'n', 'q' -> 2
                'x', 't', 'd', '(', '{' -> 8
                else -> 4
            }

        /** Where the complete type starting at [sig][i] ends. */
        fun completeEnd(
            sig: String,
            i: Int,
        ): Int =
            when (sig[i]) {
                'a' -> completeEnd(sig, i + 1)
                '(', '{' -> {
                    var depth = 0
                    var j = i
                    do {
                        if (sig[j] == '(' || sig[j] == '{') depth++
                        if (sig[j] == ')' || sig[j] == '}') depth--
                        j++
                    } while (depth > 0)
                    j
                }
                else -> i + 1
            }
    }
}

/** A message as bytes. */
internal fun DBusMessage.encode(): ByteArray {
    val body = DBusOut().apply { values(signature, args) }
    val out = DBusOut()
    out.byte('l'.code)
    out.byte(type)
    out.byte(flags)
    out.byte(1)
    out.u32(body.size.toLong())
    out.u32(serial)
    out.array(8) {
        fun field(
            code: Int,
            sig: String,
            write: DBusOut.() -> Unit,
        ) {
            pad(8)
            byte(code)
            sig(sig)
            write()
        }
        path?.let { field(1, "o") { str(it) } }
        iface?.let { field(2, "s") { str(it) } }
        member?.let { field(3, "s") { str(it) } }
        errorName?.let { field(4, "s") { str(it) } }
        replySerial?.let { field(5, "u") { u32(it) } }
        destination?.let { field(6, "s") { str(it) } }
        sender?.let { field(7, "s") { str(it) } }
        if (signature.isNotEmpty()) field(8, "g") { sig(signature) }
    }
    out.pad(8)
    return out.bytes() + body.bytes()
}

/** Parses one whole message; null for a big-endian one, which dbus-daemon on the phone doesn't send. */
internal fun decodeMessage(m: ByteArray): DBusMessage? {
    if (m[0] != 'l'.code.toByte()) return null
    val head = DBusIn(m, 4)
    head.u32()
    val serial = head.u32()
    val fields = DBusIn(m, 12).values("a(yv)").first() as List<*>
    val byCode = fields.associate { (it as List<*>)[0] as Int to it[1] }
    val signature = byCode[8] as String? ?: ""
    val bodyAt = DBusIn(m, 16 + (DBusIn(m, 12).u32().toInt())).apply { align(8) }.p
    return DBusMessage(
        type = m[1].toInt(),
        flags = m[2].toInt(),
        serial = serial,
        path = byCode[1] as String?,
        iface = byCode[2] as String?,
        member = byCode[3] as String?,
        errorName = byCode[4] as String?,
        replySerial = byCode[5] as Long?,
        destination = byCode[6] as String?,
        sender = byCode[7] as String?,
        signature = signature,
        args = DBusIn(m, bodyAt).values(signature),
    )
}

/** Reads one whole message off [input]. */
internal fun readMessage(input: InputStream): ByteArray {
    fun exactly(n: Int): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        while (got < n) {
            val read = input.read(buf, got, n - got)
            if (read < 0) throw EOFException()
            got += read
        }
        return buf
    }
    val fixed = exactly(16)
    val head = DBusIn(fixed, 4)
    val bodyLength = head.u32().toInt()
    head.p = 12
    // The header's fields, padded to 8, then the body.
    val headerEnd = (16 + head.u32().toInt() + 7) / 8 * 8
    return fixed + exactly(headerEnd - 16 + bodyLength)
}

/** A connection to the guest's session bus at [socket] (the host side of its path), signed in anonymously ([SessionBus]). */
internal class DBusConnection(
    socket: File,
) : AutoCloseable {
    private val s = LocalSocket().apply { connect(LocalSocketAddress(socket.path, LocalSocketAddress.Namespace.FILESYSTEM)) }
    private val input = s.inputStream
    private val output = s.outputStream
    private var serial = 0L

    init {
        output.write("\u0000AUTH ANONYMOUS\r\n".toByteArray())
        val line = StringBuilder()
        while (!line.endsWith("\r\n")) line.append(input.read().takeIf { it >= 0 }?.toChar() ?: throw EOFException())
        check(line.startsWith("OK")) { "the bus refused: $line" }
        output.write("BEGIN\r\n".toByteArray())
    }

    @Synchronized
    fun send(message: (serial: Long) -> DBusMessage): Long {
        val n = ++serial
        output.write(message(n).encode())
        output.flush()
        return n
    }

    /** Blocks for the next message; throws once the bus is gone. Not alongside another [receive]. */
    fun receive(): DBusMessage? = decodeMessage(readMessage(input))

    override fun close() = runCatching { s.close() }.let { }
}
