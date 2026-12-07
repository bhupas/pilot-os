package dev.omalauncher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.applySystemBars

/**
 * A page a server in Linux serves on the phone's own loopback (VS Code's `serve-web`, see linux/VsCodeWeb.kt), in a
 * window of its own in Recents and DeX's taskbar. Android's web view draws it on the GPU, which apps in Linux can't.
 * Unlike [WebAppActivity] it gets no bridge into the launcher, and links off that server open in the browser.
 */
class LocalWebActivity : ComponentActivity() {
    private lateinit var web: WebView
    private lateinit var root: FrameLayout

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, the process has a plain Application and no runtime, and Android
        // can still start this screen in it: close until the process restarts as itself.
        if (application !is App) {
            finish()
            return
        }
        val url = intent.data?.takeIf(::isLocal) ?: return finish()
        val background = Palette.background.toArgb()
        applySystemBars(this, Palette.isLight)
        @Suppress("DEPRECATION")
        setTaskDescription(ActivityManager.TaskDescription(intent.getStringExtra(NAME) ?: url.host, null, background))
        web =
            WebView(this).apply {
                setBackgroundColor(background)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                webViewClient =
                    object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest,
                        ): Boolean {
                            if (request.url.host == url.host && request.url.port == url.port) return false
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            return true
                        }
                    }
            }
        root =
            FrameLayout(this).apply {
                setBackgroundColor(background)
                addView(web)
                padForBarsAndKeyboard()
            }
        setContentView(root)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = if (web.canGoBack()) web.goBack() else finish()
            },
        )
        if (savedInstanceState?.let(web::restoreState) == null) web.loadUrl(url.toString())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onDestroy() {
        // Detached first: a WebView destroyed while attached keeps parts of itself alive.
        if (::web.isInitialized) {
            root.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val NAME = "name"

        /** Only a server on the phone itself: what Linux serves there, never a page from the network. */
        fun isLocal(uri: Uri) = uri.scheme == "http" && uri.host in setOf("127.0.0.1", "localhost")

        /** Opens [url] (see [isLocal]) in its own task, titled [name], or brings back the one already showing it. */
        fun open(
            context: Context,
            url: Uri,
            name: String?,
        ) {
            val intent =
                Intent(context, LocalWebActivity::class.java)
                    .setData(url)
                    .putExtra(NAME, name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
            context.startActivity(intent, LaunchOrigin.options())
        }
    }
}
