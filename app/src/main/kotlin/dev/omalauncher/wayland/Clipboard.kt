package dev.omalauncher.wayland

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.concurrent.thread

private const val TAG = "wl.clipboard"

/** Text mime types, most preferred first: what we ask a source for, and offer Android's clipboard as. */
private val TEXT_MIMES = listOf("text/plain;charset=utf-8", "UTF8_STRING", "text/plain", "TEXT", "STRING")

/**
 * Android's clipboard limit is a binder transaction (1 MB, shared with the process's other calls); larger copies stay
 * inside Linux. The text travels as UTF-16, two bytes for each byte of ASCII read here, so this is a quarter of it.
 */
private const val MAX_MIRROR_BYTES = 256 * 1024

/** An image copied in Linux goes to Android as a file; bigger than this, it stays inside Linux. */
private const val MAX_IMAGE_BYTES = 64 * 1024 * 1024

/** Files, as file managers copy them: Dolphin, Thunar and the rest read the first, Nautilus the second. */
const val URI_LIST = "text/uri-list"
const val GNOME_FILES = "x-special/gnome-copied-files"

/** Images Android takes as a clip, most preferred first. */
private val IMAGE_MIMES = listOf("image/png", "image/jpeg", "image/webp", "image/gif", "image/bmp")

/** The system clipboard the Wayland selection is mirrored to. */
interface SystemClipboard {
    fun text(): String?

    fun setText(text: String)

    /** Changes whenever the clip does, whoever set it. */
    fun stamp(): Long

    /** What the clip offers beyond text (an image's type, files), as Wayland types; empty when Android hides it. */
    fun extraMimes(): List<String> = emptyList()

    /** Writes the clip as [mime], one of [extraMimes], to [out]. */
    fun write(
        mime: String,
        out: java.io.OutputStream,
    ) = Unit

    /** Puts an image copied in Linux on the clipboard. */
    fun setImage(
        bytes: ByteArray,
        mime: String,
    ) = Unit

    /** Puts files copied in Linux (guest paths) on the clipboard; false if Android can't reach any of them. */
    fun setFiles(guestPaths: List<String>): Boolean = false
}

/** Guest paths of a text/uri-list (or the file lines of x-special/gnome-copied-files): local files only. */
fun parseUriList(text: String): List<String> =
    text
        .lineSequence()
        .map { it.trim() }
        .filter { it.startsWith("file://") }
        .mapNotNull { runCatching { java.net.URI(it).path }.getOrNull() }
        .toList()

/** [guestPaths] as a text/uri-list, or as Nautilus's copied files when [gnome]. */
fun uriList(
    guestPaths: List<String>,
    gnome: Boolean = false,
): String {
    val uris = guestPaths.map { java.net.URI("file", "", it, null).toASCIIString() }
    return if (gnome) (listOf("copy") + uris).joinToString("\n") else uris.joinToString("") { "$it\r\n" }
}

/**
 * The clipboard selection, shared by all clients and mirrored both ways with
 * Android's. A copy in Linux keeps its [DataSource] as the selection, so pastes
 * within Linux get every type it offers, and its text goes to Android. A copy
 * in Android replaces it, offered as text. All methods run with the server locked.
 */
class Selection(
    private val server: WaylandServer,
) {
    var system: SystemClipboard? = null

    private var source: DataSource? = null

    /** Text offered ahead of the clipboard for one paste, see [insert]. */
    private var once: String? = null

    /** The system clip's [SystemClipboard.stamp] while [source] was current: a different one means Android copied since. */
    private var stamp = 0L

    fun set(source: DataSource?) {
        if (source === this.source) return
        once = null
        this.source?.cancel()
        this.source = source
        stamp = system?.stamp() ?: 0L
        if (source != null) mirror(source)
        offerToFocus()
    }

    fun sourceDestroyed(source: DataSource) {
        if (this.source !== source) return
        this.source = null
        offerToFocus()
    }

    /** Android's clipboard may have changed: it wins over a Linux selection older than it. */
    fun systemChanged() {
        if (!refresh()) offerToFocus()
    }

    /** Sends the selection to [client], which is about to get keyboard focus. */
    fun focusChanged(client: Client) {
        once = null
        refresh()
        offer(client)
    }

    /** Drops [source] if Android's clipboard changed since; returns whether the selection is unchanged. */
    private fun refresh(): Boolean {
        val src = source ?: return false
        // 0: Android hides the clip from us right now (no window of ours has focus), which says nothing about it.
        val now = system?.stamp() ?: return true
        if (now == stamp || now == 0L) return true
        source = null
        src.cancel()
        return false
    }

    /**
     * Offers [text] to the focused window for its next paste, leaving the clipboard as it is:
     * a paste key right after pastes it, then the clipboard is offered again.
     */
    fun insert(text: String) {
        once = text
        offerToFocus()
    }

    /** The paste [insert] was for has asked for its text. */
    fun inserted() {
        once = null
        offerToFocus()
    }

    fun offerToFocus() {
        server.input.keyboardFocus?.let { offer(it.client) }
    }

    fun offer(client: Client) {
        val devices = client.all(DataDevice::class.java)
        if (devices.isEmpty()) return
        val once = once
        val src = source.takeIf { once == null }
        val system = system
        // Android's clipboard is always offered: whether it has text can't be told reliably
        // here (Android hides it from a window that's just getting focus), so a paste finds out.
        val mimes =
            when {
                once != null -> TEXT_MIMES
                src != null -> src.mimes.toList()
                system != null -> TEXT_MIMES + runCatching { system.extraMimes() }.getOrDefault(emptyList())
                else -> null
            }
        for (d in devices) {
            if (mimes == null) {
                d.send(d.event(5).obj(0))
                continue
            }
            val offer = client.register(DataOffer(client, client.newServerId(), d.version, src, this, once))
            d.send(d.event(0).int(offer.id))
            for (m in mimes) offer.send(offer.event(0).string(m))
            d.send(d.event(5).obj(offer.id))
        }
    }

    /**
     * Reads [source] and puts it on Android's clipboard: copied files as files, else its text, else an image, so a
     * file manager's copy pastes as files in Android's apps and a picture copied in a browser pastes as a picture.
     */
    private fun mirror(source: DataSource) {
        val system = system ?: return
        val text = TEXT_MIMES.firstOrNull { it in source.mimes }
        val image = IMAGE_MIMES.firstOrNull { it in source.mimes } ?: source.mimes.firstOrNull { it.startsWith("image/") }
        val (mime, limit) =
            when {
                URI_LIST in source.mimes -> URI_LIST to MAX_MIRROR_BYTES
                text != null -> text to MAX_MIRROR_BYTES
                image != null -> image to MAX_IMAGE_BYTES
                else -> return
            }
        val (read, write) = ParcelFileDescriptor.createPipe()
        source.send(source.event(1).string(mime).fd(write.detachFd(), close = true))
        thread(name = "wl-clip-read", isDaemon = true) {
            val bytes =
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(read).use { readUpTo(it, limit + 1) }
                } catch (e: IOException) {
                    Log.w(TAG, "reading the selection failed", e)
                    return@thread
                }
            if (bytes.isEmpty() || bytes.size > limit) return@thread
            val files = if (mime == URI_LIST) parseUriList(String(bytes, Charsets.UTF_8)) else emptyList()
            synchronized(server) {
                if (this.source !== source) return@thread
                when {
                    files.isNotEmpty() && runCatching { system.setFiles(files) }.getOrDefault(false) -> Unit
                    mime == URI_LIST || mime == text ->
                        // A transaction too large for a busy binder buffer throws here, on a thread nothing else catches on.
                        try {
                            system.setText(String(bytes, Charsets.UTF_8))
                        } catch (e: RuntimeException) {
                            Log.w(TAG, "the selection didn't fit Android's clipboard", e)
                            return@thread
                        }
                    else -> runCatching { system.setImage(bytes, mime) }.onFailure { Log.w(TAG, "copying the image failed", it) }
                }
                stamp = system.stamp()
            }
        }
    }

    /** Writes [text], or else Android's clipboard as [mime], to [fd] for a paste, then closes it: its text, or an image or files. */
    fun paste(
        mime: String?,
        fd: Int,
        text: String? = null,
    ) {
        val system = system
        thread(name = "wl-clip-write", isDaemon = true) {
            ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.adoptFd(fd)).use { out ->
                // The client may stop reading early (EPIPE): nothing to do about it.
                if (text == null && mime != null && mime !in TEXT_MIMES) {
                    runCatching { system?.write(mime, out) }.onFailure { Log.w(TAG, "pasting $mime failed", it) }
                    return@thread
                }
                val text = text ?: runCatching { system?.text() }.getOrNull() ?: return@thread
                runCatching { out.write(text.toByteArray()) }
            }
        }
    }
}

/** Reads [input] to its end, or [limit] bytes (InputStream.readNBytes needs API 33). */
private fun readUpTo(
    input: InputStream,
    limit: Int,
): ByteArray {
    val out = ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    while (out.size() < limit) {
        val n = input.read(chunk, 0, minOf(chunk.size, limit - out.size()))
        if (n < 0) break
        out.write(chunk, 0, n)
    }
    return out.toByteArray()
}

class DataDeviceManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wl_data_device_manager"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> client.register(DataSource(client, args.newId(), version))
            1 -> {
                client.register(DataDevice(client, args.newId(), version))
                // A device made while its client has focus gets the selection right away.
                val selection = client.server.selection
                if (client.server.input.keyboardFocus?.client === client) selection.offer(client)
            }
        }
    }
}

class DataSource(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wl_data_source"

    val mimes = LinkedHashSet<String>()

    /** No longer the selection, or gone: offers made from it serve nothing. */
    var cancelled = false
        private set

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> args.string()?.let { mimes += it }
            1 -> destroy()
        }
    }

    fun cancel() {
        if (cancelled) return
        cancelled = true
        send(event(2))
    }

    override fun onDestroy() {
        cancelled = true
        client.server.selection.sourceDestroyed(this)
    }
}

class DataDevice(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wl_data_device"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            // Drag and drop isn't supported: end the drag before it starts.
            0 -> client.get<DataSource>(args.obj())?.cancel()
            1 -> {
                val source = args.obj().takeIf { it != 0 }?.let { client.get<DataSource>(it) ?: return }
                client.server.selection.set(source)
            }
            2 -> destroy()
        }
    }
}

/** The selection as offered to one client: [text] from [Selection.insert], else [source]'s data, or Android's clipboard when it's null. */
class DataOffer(
    client: Client,
    id: Int,
    version: Int,
    private val source: DataSource?,
    private val selection: Selection,
    private val text: String? = null,
) : Resource(client, id, version) {
    override val iface = "wl_data_offer"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            1 -> {
                val mime = args.string()
                val fd = args.fd()
                if (fd < 0) return
                when {
                    text != null -> {
                        selection.paste(mime, fd, text)
                        selection.inserted()
                    }
                    source == null -> selection.paste(mime, fd)
                    source.cancelled -> Native.close(fd)
                    else -> source.send(source.event(1).string(mime).fd(fd, close = true))
                }
            }
            2 -> destroy()
        }
    }
}

/** Where the guest's files are on the Android side, for copying files both ways; see [dev.omalauncher.linux.Proot]. */
interface GuestFiles {
    /** A host directory the guest can see, for files pasted from Android; emptied each start. */
    val staging: java.io.File

    fun guestPath(host: java.io.File): String?

    fun hostFile(guestPath: String): java.io.File
}

/**
 * Android's clipboard; [onChange] runs on the main thread when another app (or we) copy. Beyond text it carries
 * images and files both ways: Android's go to Linux as the image's type and as a file list (copied into [files]'
 * staging directory, since Linux can't read another app's content:// URIs), and Linux's come to Android through the
 * launcher's FileProvider.
 */
class AndroidClipboard(
    private val context: Context,
    onChange: () -> Unit,
    private val files: GuestFiles? = null,
) : SystemClipboard {
    private val manager = context.getSystemService(ClipboardManager::class.java)
    private val authority = context.packageName + ".files"

    init {
        manager.addPrimaryClipChangedListener { onChange() }
    }

    override fun text(): String? =
        manager.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()

    override fun setText(text: String) = manager.setPrimaryClip(ClipData.newPlainText("Linux", text))

    override fun stamp() = manager.primaryClipDescription?.timestamp ?: 0L

    /** The clip's content URIs, with their types; empty for text, or when Android hides the clip. */
    private fun uris(): List<Pair<android.net.Uri, String>> {
        val clip = manager.primaryClip ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { i ->
            val uri = clip.getItemAt(i).uri ?: return@mapNotNull null
            if (uri.scheme != "content" && uri.scheme != "file") return@mapNotNull null
            uri to (context.contentResolver.getType(uri) ?: "application/octet-stream")
        }
    }

    override fun extraMimes(): List<String> {
        val uris = uris()
        if (uris.isEmpty()) return emptyList()
        val image = uris.singleOrNull()?.second?.takeIf { it.startsWith("image/") }
        return listOfNotNull(image) + (if (files != null) listOf(URI_LIST, GNOME_FILES) else emptyList())
    }

    override fun write(
        mime: String,
        out: java.io.OutputStream,
    ) {
        val uris = uris()
        when (mime) {
            URI_LIST, GNOME_FILES -> {
                val paths = uris.mapNotNull { (uri, type) -> stage(uri, type) }
                if (paths.isNotEmpty()) out.write(uriList(paths, gnome = mime == GNOME_FILES).toByteArray())
            }
            else -> {
                val uri = uris.firstOrNull { it.second == mime }?.first ?: return
                context.contentResolver.openInputStream(uri)?.use { it.copyTo(out) }
            }
        }
    }

    /** Copies a pasted file (or an image the keyboard inserts) where the guest can read it; its guest path, or null. */
    fun stage(
        uri: android.net.Uri,
        type: String,
    ): String? {
        val files = files ?: return null
        val name = displayName(uri, type)
        // One directory per paste, so two files of the same name from different copies don't clash.
        val dir = java.io.File(files.staging, System.currentTimeMillis().toString(36)).apply { mkdirs() }
        val file = java.io.File(dir, name)
        context.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } } ?: return null
        return files.guestPath(file)
    }

    private fun displayName(
        uri: android.net.Uri,
        type: String,
    ): String {
        val name =
            runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: uri.lastPathSegment
        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
        val base = name?.substringAfterLast('/')?.replace(Regex("[\\u0000/]"), "_")?.takeIf { it.isNotBlank() && it != "." && it != ".." } ?: "pasted"
        return if (ext != null && '.' !in base) "$base.$ext" else base
    }

    override fun setImage(
        bytes: ByteArray,
        mime: String,
    ) {
        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "png"
        val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
        // A new name each copy: apps that cached the last image's URI don't get this one under it.
        dir.listFiles { f -> f.name.startsWith("clipboard-") }?.forEach { it.delete() }
        val file = java.io.File(dir, "clipboard-${System.currentTimeMillis().toString(36)}.$ext")
        file.writeBytes(bytes)
        val uri = androidx.core.content.FileProvider.getUriForFile(context, authority, file)
        manager.setPrimaryClip(ClipData("Linux image", arrayOf(mime), ClipData.Item(uri)))
    }

    override fun setFiles(guestPaths: List<String>): Boolean {
        val files = files ?: return false
        val uris =
            guestPaths.mapNotNull { path ->
                val host = files.hostFile(path).takeIf { it.isFile } ?: return@mapNotNull null
                runCatching { androidx.core.content.FileProvider.getUriForFile(context, authority, host) }.getOrNull()?.let { it to host }
            }
        if (uris.isEmpty()) return false
        val types =
            uris
                .map { (_, host) -> android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(host.extension.lowercase()) ?: "application/octet-stream" }
                .distinct()
                .toTypedArray()
        val clip = ClipData(if (uris.size == 1) uris[0].second.name else "${uris.size} files from Linux", types, ClipData.Item(uris[0].first))
        for ((uri, _) in uris.drop(1)) clip.addItem(ClipData.Item(uri))
        manager.setPrimaryClip(clip)
        return true
    }
}
