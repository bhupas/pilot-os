package dev.omalauncher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.graphics.asAndroidBitmap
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
        describeTask(intent.getStringExtra(NAME) ?: url.host.orEmpty(), background)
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

    /**
     * Recents and DeX's taskbar show [label] and its Linux app's icon, as a Linux window's card does, rather than
     * Pilot OS's; DeX's caption bar reads the activity's title.
     */
    private fun describeTask(
        label: String,
        background: Int,
    ) {
        val runtime = (application as App).runtime
        val icon = runtime.linuxApps.firstOrNull { it.name == label }?.let { runtime.linuxIcons[it.id]?.asAndroidBitmap() }
        val description =
            if (Build.VERSION.SDK_INT >= 37) {
                ActivityManager.TaskDescription.Builder().setLabel(label).apply { icon?.let { setIcon(Icon.createWithBitmap(it)) } }.setPrimaryColor(background).build()
            } else {
                // Builder.setIcon(Icon) is API 37+; the bitmap constructor still works before that.
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(label, icon, background)
            }
        setTaskDescription(description)
        title = label
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onDestroy() {
        // Closed (Back, or swiped away in Recents), not just rebuilt: what serves it in Linux ends too.
        if (isFinishing) intent.getStringExtra(ON_CLOSE)?.let { (application as? App)?.runtime?.launch(it) }
        // Detached first: a WebView destroyed while attached keeps parts of itself alive.
        if (::web.isInitialized) {
            root.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val NAME = "name"
        private const val ON_CLOSE = "on_close"

        /** Only a server on the phone itself: what Linux serves there, never a page from the network. */
        fun isLocal(uri: Uri) = uri.scheme == "http" && uri.host in setOf("127.0.0.1", "localhost")

        /**
         * Opens [url] (see [isLocal]) in its own task, titled [name], or brings back the one already showing it;
         * [onClose] is a guest command run once it's closed.
         */
        fun open(
            context: Context,
            url: Uri,
            name: String?,
            onClose: String? = null,
        ) {
            val intent =
                Intent(context, LocalWebActivity::class.java)
                    .setData(url)
                    .putExtra(NAME, name)
                    .putExtra(ON_CLOSE, onClose)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
            context.startActivity(intent, LaunchOrigin.options())
        }
    }
}
