package dev.omalauncher.widgets.render

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.omalauncher.BuildConfig
import dev.omalauncher.ui.Palette
import kotlinx.coroutines.flow.distinctUntilChanged
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

/**
 * A Browser node's page: Android's System WebView in a tile. What a page may reach is decided here and nowhere else:
 * script and DOM storage only with `js: true`, no file or content access, no geolocation, no popups, no media that
 * plays on its own, and nothing but https in the page itself.
 *
 * A tile's page is inert until tapped, so swipes still turn home's pages and a long press still lifts the tile; once
 * tapped it takes the touches ([active]) until Back, with nothing left to go back to, or home is covered.
 */
@MainThread
class EmbeddedBrowser internal constructor(
    val url: String?,
    val js: Boolean,
    val zoom: Double,
) {
    var title by mutableStateOf<String?>(null)
        private set

    var progress by mutableFloatStateOf(0f)
        private set

    var currentUrl by mutableStateOf(url.orEmpty())
        private set

    var canGoBack by mutableStateOf(false)
        private set

    /** The page has the touches: tapped, until Back or home is covered. */
    var active by mutableStateOf(false)
        private set

    var onTitle: ((String) -> Unit)? = null

    var onNavigate: ((String) -> Unit)? = null

    var onProgress: ((Double) -> Unit)? = null

    private var view: TileWebView? = null

    /** A WebView taken out of its holder while it's in another one's is left with no size in the window, and never draws again. */
    private var holder: Any? = null

    private var closed = false

    private var seen = true

    internal fun attach(
        host: ViewGroup,
        holder: Any,
    ): TileWebView? {
        if (closed) return null
        val v =
            view ?: create(host.context)?.also {
                view = it
                BrowserPages.live += this
                load()
            } ?: return null
        if (this.holder === holder && v.parent === host) return v
        (v.parent as? ViewGroup)?.removeView(v)
        this.holder = holder
        // A view added while the tile is still being measured is drawn at the place and size the tile had before, and
        // goes on drawing there.
        host.post {
            if (this.holder !== holder || v.parent === host) return@post
            host.addView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (seen && BrowserPages.started) v.onResume()
        }
        return v
    }

    /** The System WebView throws while its package is being updated. */
    private fun create(context: Context): TileWebView? =
        try {
            TileWebView(context).also {
                configure(it)
                // WebView pauses timers for every WebView at once: one made after the last page went leaves them paused.
                if (BrowserPages.started) it.resumeTimers() else it.pauseTimers()
                it.webViewClient = Client()
                it.webChromeClient = Chrome()
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "no WebView for a Browser tile", e)
            null
        }

    /** A paused WebView's animations wait; its script does not. */
    fun detach(holder: Any) {
        if (this.holder !== holder) return
        this.holder = null
        val v = view ?: return
        (v.parent as? ViewGroup)?.removeView(v)
        v.onPause()
    }

    internal fun shown(seen: Boolean) {
        this.seen = seen
        // Covered, it lets go: the next time home shows, a swipe over it turns the page again.
        if (!seen) deactivate()
        refresh()
    }

    /** onPause alone doesn't make a page's script wait: with `js: true` it would go on running, and fetching, behind everything. */
    internal fun refresh() {
        val v = view ?: return
        // Global to every WebView in the app.
        if (BrowserPages.started) v.resumeTimers() else v.pauseTimers()
        if (seen && BrowserPages.started && holder != null) v.onResume() else v.onPause()
    }

    internal fun activate() {
        active = true
        view?.requestFocus()
    }

    internal fun deactivate() {
        if (!active) return
        active = false
        val v = view ?: return
        v.clearFocus()
        // A page's own field would otherwise leave the keyboard up over a tile that isn't typing any more.
        v.context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
    }

    /**
     * Left to the holder's removal, Android looks for another focus from the middle of Compose taking the tile apart,
     * and Compose's search for it can lay out the home pages again with nodes in them already detached, which throws
     * ("LayoutNode should be attached to an owner").
     */
    internal fun leaving() {
        val v = view ?: return
        if (!v.hasFocus()) return
        val root = v.rootView as? ViewGroup
        val was = root?.descendantFocusability
        root?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        try {
            v.clearFocus()
        } finally {
            if (root != null && was != null) root.descendantFocusability = was
        }
    }

    fun load(link: String = url.orEmpty()) {
        if (link.startsWith("https://")) view?.loadUrl(link)
    }

    fun back() {
        view?.let { if (it.canGoBack()) it.goBack() }
    }

    fun forward() {
        view?.let { if (it.canGoForward()) it.goForward() }
    }

    fun reload() {
        view?.reload()
    }

    fun stop() {
        view?.stopLoading()
    }

    fun close() {
        closed = true
        active = false
        BrowserPages.live -= this
        holder = null
        view?.let {
            // destroy() on a view the window still holds is a crash of its own.
            (it.parent as? ViewGroup)?.removeView(it)
            it.stopLoading()
            it.destroy()
        }
        view = null
    }

    private fun configure(v: WebView) {
        // WebView's debugging port setting is the process's.
        if (!debuggingSet) {
            WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
            debuggingSet = true
        }
        v.setBackgroundColor(Palette.background.toArgb())
        val s = v.settings
        s.javaScriptEnabled = js
        s.domStorageEnabled = js
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setGeolocationEnabled(false)
        // target="_blank" doesn't open a second window the tile has nowhere to draw.
        s.setSupportMultipleWindows(false)
        s.mediaPlaybackRequiresUserGesture = true
        // Pinch to zoom; the on-screen zoom buttons would cover the page.
        s.setSupportZoom(true)
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.textZoom = (zoom * 100).roundToInt().coerceIn(MIN_ZOOM_PERCENT, MAX_ZOOM_PERCENT)
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        // Every Browser tile shares this profile, so a sign-in in one is a sign-in in the others.
        CookieManager.getInstance().setAcceptThirdPartyCookies(v, false)
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            val link = request.url
            return when (linkGoes(link.scheme, request.hasGesture(), request.isForMainFrame)) {
                LinkGoes.PAGE -> false
                LinkGoes.NOWHERE -> true
                LinkGoes.OTHER_APP -> {
                    runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.toString())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    true
                }
            }
        }

        /** The app allows cleartext for its own sake, and a form posted to an http page never reaches [shouldOverrideUrlLoading]. */
        @WorkerThread
        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? =
            if (request.url.scheme.equals("http", ignoreCase = true)) {
                WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            } else {
                null
            }

        /** A page's renderer that crashed or was killed for memory kills the launcher with it, unhandled. */
        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            if (view !== this@EmbeddedBrowser.view) return true
            BrowserPages.live -= this@EmbeddedBrowser
            active = false
            holder = null
            this@EmbeddedBrowser.view = null
            canGoBack = false
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            return true
        }

        override fun onPageStarted(
            view: WebView,
            url: String?,
            favicon: Bitmap?,
        ) {
            show(url.orEmpty())
        }

        override fun doUpdateVisitedHistory(
            view: WebView,
            url: String?,
            isReload: Boolean,
        ) {
            show(url.orEmpty())
            canGoBack = view.canGoBack()
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onReceivedTitle(
            view: WebView,
            title: String?,
        ) {
            val t = title?.takeIf { it.isNotBlank() } ?: return
            this@EmbeddedBrowser.title = t
            onTitle?.invoke(t)
        }

        override fun onProgressChanged(
            view: WebView,
            newProgress: Int,
        ) {
            val p = (newProgress / 100f).coerceIn(0f, 1f)
            progress = p
            onProgress?.invoke(p.toDouble())
        }
    }

    private fun show(url: String) {
        if (url.isEmpty() || url == currentUrl) return
        currentUrl = url
        onNavigate?.invoke(url)
    }

    enum class LinkGoes { PAGE, NOWHERE, OTHER_APP }

    companion object {
        private var debuggingSet = false

        private val BLOCKED = setOf("http", "file", "content", "javascript", "data")

        /** Where a link in a page goes: https stays in it, and another app gets only a link tapped in the page itself. */
        fun linkGoes(
            scheme: String?,
            tapped: Boolean,
            mainFrame: Boolean,
        ): LinkGoes =
            when (scheme.orEmpty().lowercase()) {
                "https" -> LinkGoes.PAGE
                in BLOCKED -> LinkGoes.NOWHERE
                else -> if (tapped && mainFrame) LinkGoes.OTHER_APP else LinkGoes.NOWHERE
            }

        private const val MIN_ZOOM_PERCENT = 50
        private const val MAX_ZOOM_PERCENT = 300

        private const val TAG = "browser"
    }
}

/** WebView keeps its timers for the whole process: they wait while the launcher is in the background. */
@MainThread
internal object BrowserPages {
    val live = HashSet<EmbeddedBrowser>()

    var started = true
        private set

    fun started(on: Boolean) {
        if (on == started) return
        started = on
        live.forEach { it.refresh() }
    }
}

/** An AndroidView's touches reach its view before Compose's pointer input does, and a WebView consumes every one of them. */
internal class TileWebView(
    context: Context,
) : WebView(context) {
    var inert = true

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = !inert && super.dispatchTouchEvent(event)
}

/** A node's modifiers are detached before its children; a DisposableEffect or the AndroidView's onRelease runs after. */
private class LeavingElement(
    private val browser: EmbeddedBrowser,
) : ModifierNodeElement<LeavingNode>() {
    override fun create() = LeavingNode(browser)

    override fun update(node: LeavingNode) {
        node.browser = browser
    }

    override fun equals(other: Any?) = other is LeavingElement && other.browser === browser

    override fun hashCode() = System.identityHashCode(browser)
}

private class LeavingNode(
    var browser: EmbeddedBrowser,
) : Modifier.Node() {
    override fun onDetach() {
        browser.leaving()
    }
}

@Composable
internal fun BrowserView(
    browser: EmbeddedBrowser,
    modifier: Modifier,
    onTitle: ((String) -> Unit)? = null,
    onNavigate: ((String) -> Unit)? = null,
    onProgress: ((Double) -> Unit)? = null,
) {
    SideEffect {
        browser.onTitle = onTitle
        browser.onNavigate = onNavigate
        browser.onProgress = onProgress
    }
    val covered = LocalHomeCovered.current
    LaunchedEffect(browser, covered) {
        snapshotFlow { !covered() }.distinctUntilChanged().collect(browser::shown)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_START) BrowserPages.started(true)
                if (event == Lifecycle.Event.ON_STOP) BrowserPages.started(false)
            }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DisposableEffect(browser) { onDispose { browser.deactivate() } }
    // A tapped page takes Back for its own history first, as any web view does, and only then lets go of the tile.
    BackHandler(enabled = browser.active) { if (browser.canGoBack) browser.back() else browser.deactivate() }
    val background = Palette.background
    Box(modifier.then(LeavingElement(browser))) {
        key(browser) {
            val holder = remember { Any() }
            AndroidView(
                factory = { FrameLayout(it) },
                update = { host ->
                    browser.attach(host, holder)?.also {
                        it.setBackgroundColor(background.toArgb())
                        it.inert = !browser.active
                    }
                },
                onRelease = { browser.detach(holder) },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (!browser.active) {
            Box(Modifier.fillMaxSize().pointerInput(browser) { detectTapGestures { browser.activate() } })
        }
    }
}
