package dev.omalauncher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.widget.EditText
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.applySystemBars
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** The guest command a web app's desktop entry runs: `Exec=pilot-webapp /root/apps/<name>`. */
const val WEBAPP_COMMAND = "pilot-webapp"

/**
 * A web app an agent made (HTML, CSS and JS in a directory such as /root/apps/<name>), shown as an Android app: full
 * screen, its own task in Recents, Back going back through its pages. Its files are served from
 * https://<name>.pilot.invalid/ (a name that never reaches the network, so each app keeps its own storage); a built
 * app (React + shadcn/ui from pilot-new-app) is served from its dist/. Added files: /pilot-theme.css, the
 * launcher's colors and font as shadcn's theme variables; /pilot.css, the same colors with plain-HTML building
 * blocks, for apps made before; and /pilot.js, whose `pilot.run(command)` runs a Linux command once the
 * user has allowed this app to.
 */
class WebAppActivity : ComponentActivity() {
    private val runtime get() = (application as App).runtime
    private lateinit var web: WebView
    private lateinit var guestDir: String
    private lateinit var dir: File
    private lateinit var host: String
    private lateinit var root: FrameLayout

    /** The colors last served to the page, to see on return whether the launcher's theme changed meanwhile. */
    @Volatile private var served = ""
    private val name get() = intent.getStringExtra(NAME) ?: guestDir.substringAfterLast('/')

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, the process has a plain Application and no runtime, and Android
        // can still start this screen in it: close until the process restarts as itself.
        if (application !is App) {
            finish()
            return
        }
        guestDir = intent.data?.path?.trimEnd('/') ?: return finish()
        // As the guest sees it, so a guest-named folder can't serve the launcher's own files.
        dir = (runtime.proot.guestFile(guestDir) ?: return finish()).canonicalFile.let { d -> File(d, "dist").takeIf { File(it, "index.html").isFile } ?: d }
        host = guestDir.substringAfterLast('/').lowercase().replace(Regex("[^a-z0-9-]"), "-").trim('-').ifEmpty { "app" } + ".pilot.invalid"
        val background = Palette.background.toArgb()
        applySystemBars(this, Palette.isLight)
        @Suppress("DEPRECATION")
        setTaskDescription(ActivityManager.TaskDescription(name, null, background))
        web =
            WebView(this).apply {
                setBackgroundColor(background)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                webViewClient = Client()
                webChromeClient = Chrome()
                addJavascriptInterface(Bridge(), "pilotBridge")
            }
        // The app's content sits between the bars and above the keyboard.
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
        if (savedInstanceState?.let(web::restoreState) == null) web.loadUrl("https://$host/")
    }

    /** Back in front after the launcher's theme changed: the new colors, without reloading the app. */
    override fun onResume() {
        super.onResume()
        if (served.isEmpty() || served == appCss()) return
        val background = Palette.background.toArgb()
        web.setBackgroundColor(background)
        root.setBackgroundColor(background)
        applySystemBars(this, Palette.isLight)
        @Suppress("DEPRECATION")
        setTaskDescription(ActivityManager.TaskDescription(name, null, background))
        web.evaluateJavascript(
            "document.querySelectorAll('link[rel=stylesheet]').forEach(l=>{const p=new URL(l.href).pathname;" +
                "if(p=='/pilot.css'||p=='/pilot-theme.css')l.href=p+'?'+Date.now()});$darkClass",
            null,
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onDestroy() {
        // The app's commands end with it (destroy(), so proot takes its guest processes along).
        running.forEach(Process::destroy)
        // Detached first: a WebView destroyed while attached keeps parts of itself alive. Not made if there was no app.
        if (::web.isInitialized) {
            root.removeView(web)
            web.destroy()
        }
        super.onDestroy()
    }

    /** The commands the page started that are still running. */
    private val running = java.util.concurrent.ConcurrentHashMap.newKeySet<Process>()

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest,
        ): WebResourceResponse? {
            // Anything on the internet loads as in a browser; only the app's own name is served from here.
            if (request.url.host != host) return null
            return when (val path = request.url.path.orEmpty()) {
                "/pilot.css" -> text("text/css", appCss().also { served = it })
                "/pilot-theme.css" -> text("text/css", themeCss().also { served = appCss() })
                "/pilot.js" -> text("text/javascript", APP_JS + darkClass)
                "/pilot-sans.ttf" -> WebResourceResponse("font/ttf", null, resources.openRawResource(R.font.google_sans_flex))
                else -> appFile(path)
            }
        }

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            if (request.url.host == host) return false
            // Links out of the app open in the browser, so a page from the internet never gets the bridge.
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return true
        }
    }

    /** alert(), confirm() and prompt() as the app's own dialogs, titled with its name rather than its web address. */
    private inner class Chrome : WebChromeClient() {
        private fun dialog(message: String?) =
            AlertDialog.Builder(this@WebAppActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(name).setMessage(message)

        override fun onJsAlert(
            view: WebView,
            url: String?,
            message: String?,
            result: JsResult,
        ): Boolean {
            dialog(message).setPositiveButton("OK") { _, _ -> result.confirm() }.setOnCancelListener { result.cancel() }.show()
            return true
        }

        override fun onJsConfirm(
            view: WebView,
            url: String?,
            message: String?,
            result: JsResult,
        ): Boolean {
            dialog(message)
                .setPositiveButton("OK") { _, _ -> result.confirm() }
                .setNegativeButton("Cancel") { _, _ -> result.cancel() }
                .setOnCancelListener { result.cancel() }
                .show()
            return true
        }

        override fun onJsPrompt(
            view: WebView,
            url: String?,
            message: String?,
            defaultValue: String?,
            result: JsPromptResult,
        ): Boolean {
            val field = EditText(this@WebAppActivity).apply { setText(defaultValue.orEmpty()) }
            val pad = (20 * resources.displayMetrics.density).toInt()
            dialog(message)
                .setView(FrameLayout(this@WebAppActivity).apply { setPadding(pad, 0, pad, 0); addView(field) })
                .setPositiveButton("OK") { _, _ -> result.confirm(field.text.toString()) }
                .setNegativeButton("Cancel") { _, _ -> result.cancel() }
                .setOnCancelListener { result.cancel() }
                .show()
            field.requestFocus()
            return true
        }
    }

    private fun text(
        mime: String,
        body: String,
    ) = WebResourceResponse(mime, "utf-8", body.byteInputStream())

    /** A file of the app, never one outside its directory. A directory means its index.html. */
    private fun appFile(path: String): WebResourceResponse {
        val relative = path.trimStart('/').let { if (it.isEmpty() || it.endsWith("/")) it + "index.html" else it }
        val f = File(dir, relative).canonicalFile
        if (!f.path.startsWith(dir.path + File.separator) || !f.isFile) {
            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, "not found: $path".byteInputStream())
        }
        val ext = f.extension.lowercase()
        val mime =
            when (ext) {
                "js", "mjs" -> "text/javascript"
                "json" -> "application/json"
                "svg" -> "image/svg+xml"
                else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
            }
        return WebResourceResponse(mime, if (mime.startsWith("text/") || mime.endsWith("json")) "utf-8" else null, f.inputStream())
    }

    /** The launcher's look for the app: its colors as CSS variables over the building blocks in [APP_CSS]. */
    private fun appCss(): String {
        fun hex(c: Color) = "#%06x".format(c.toArgb() and 0xFFFFFF)
        val accent = Palette.accent
        val onAccent = onAccent()
        return ":root{color-scheme:${if (Palette.isLight) "light" else "dark"};" +
            "--bg:${hex(Palette.background)};--surface:${hex(Palette.surface)};--fg:${hex(Palette.foreground)};" +
            "--muted:rgba(${(Palette.foreground.red * 255).toInt()},${(Palette.foreground.green * 255).toInt()},${(Palette.foreground.blue * 255).toInt()},.6);" +
            "--border:${hex(Palette.border)};--accent:${hex(accent)};--on-accent:$onAccent;--red:${hex(Palette.red)};--green:${hex(Palette.green)}}\n" + APP_CSS
    }

    /**
     * The launcher's theme as shadcn/ui's variables. `html:root` outranks the `:root` and `.dark` blocks in the app's own
     * CSS whichever loads last, so every component takes the launcher's colors, and a theme change restyles the app.
     */
    private fun themeCss(): String {
        fun hex(c: Color) = "#%06x".format(c.toArgb() and 0xFFFFFF)
        val bg = hex(Palette.background)
        val fg = hex(Palette.foreground)
        val surface = hex(Palette.surface)
        val accent = hex(Palette.accent)
        val onAccent = onAccent()
        val tonal = hex(Palette.tonal)
        val border = hex(Palette.border)
        val muted = "color-mix(in srgb,$fg 60%,transparent)"
        val vars =
            mapOf(
                "background" to bg, "foreground" to fg, "card" to surface, "card-foreground" to fg, "popover" to surface,
                "popover-foreground" to fg, "primary" to accent, "primary-foreground" to onAccent, "secondary" to tonal,
                "secondary-foreground" to fg, "muted" to surface, "muted-foreground" to muted, "accent" to tonal,
                "accent-foreground" to fg, "destructive" to hex(Palette.red), "border" to border, "input" to border, "ring" to accent,
                "chart-1" to accent, "chart-2" to hex(Palette.green), "chart-3" to hex(Palette.red), "chart-4" to muted, "chart-5" to tonal,
                "sidebar" to surface, "sidebar-foreground" to fg, "sidebar-primary" to accent, "sidebar-primary-foreground" to onAccent,
                "sidebar-accent" to tonal, "sidebar-accent-foreground" to fg, "sidebar-border" to border, "sidebar-ring" to accent,
            )
        return "@font-face{font-family:\"Google Sans Flex\";src:url(/pilot-sans.ttf);font-weight:100 1000}\n" +
            "html:root{color-scheme:${if (Palette.isLight) "light" else "dark"};" + vars.entries.joinToString("") { (k, v) -> "--$k:$v;" } + "}\n"
    }

    /** Text on the accent: whichever of black and white reads better. */
    private fun onAccent(): String {
        val accent = Palette.accent
        return if (accent.red * 0.299f + accent.green * 0.587f + accent.blue * 0.114f > 0.6f) "#000000" else "#ffffff"
    }

    /** Puts `dark` on the page's root while the launcher's theme is dark, for components' `dark:` styles. */
    private val darkClass get() = "\ndocument.documentElement.classList.toggle('dark',${!Palette.isLight});"

    /** What the page calls through `window.pilotBridge`; its replies come back through [APP_JS]'s `_done`. */
    private inner class Bridge {
        @JavascriptInterface
        fun run(
            id: Int,
            command: String,
        ) {
            runOnUiThread {
                allowed { ok ->
                    if (!ok) return@allowed reply(id, 126, "the user didn't allow this app to run commands")
                    thread(name = "webapp-run") {
                        val (code, out) = execute(command)
                        runOnUiThread { reply(id, code, out) }
                    }
                }
            }
        }
    }

    private fun reply(
        id: Int,
        code: Int,
        out: String,
    ) {
        if (!isDestroyed) web.evaluateJavascript("pilot._done($id,$code,${JSONObject.quote(out)})", null)
    }

    /** Runs [command] in the app's directory in Linux: its exit code and output (both streams, the first megabyte). */
    private fun execute(command: String): Pair<Int, String> =
        runCatching {
            val p = runtime.proot.process("cd ${shellQuote(guestDir)} && $command").start()
            running += p
            try {
                p.outputStream.close()
                // Kept to 1 MiB as it's read, so endless output can't run the launcher out of memory; the rest is drained.
                val out = StringBuilder()
                p.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(8192)
                    while (true) {
                        val n = r.read(buf).takeIf { it >= 0 } ?: break
                        if (out.length < OUTPUT_LIMIT) out.append(buf, 0, minOf(n, OUTPUT_LIMIT - out.length))
                    }
                }
                p.waitFor() to out.toString()
            } finally {
                running -= p
            }
        }.getOrElse { 127 to (it.message ?: "couldn't run it") }

    /** Asks once per app whether it may run Linux commands, remembering a yes. */
    private fun allowed(then: (Boolean) -> Unit) {
        val prefs = getSharedPreferences("launcher", MODE_PRIVATE)
        val key = "webapp_commands:$guestDir"
        if (prefs.getBoolean(key, false)) return then(true)
        AlertDialog
            .Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Let $name run commands in Linux?")
            .setMessage("It was made on this phone. With this it can read and change your files in Linux.")
            .setPositiveButton("Allow") { _, _ ->
                prefs.edit().putBoolean(key, true).apply()
                then(true)
            }.setNegativeButton("Don't allow") { _, _ -> then(false) }
            .setOnCancelListener { then(false) }
            .show()
    }

    companion object {
        private const val OUTPUT_LIMIT = 1 shl 20

        private const val NAME = "name"

        /** Opens the web app in [guestDir] (such as /root/apps/tips), in its own task, or brings it back. */
        fun open(
            context: Context,
            guestDir: String,
            name: String? = null,
        ) {
            val intent =
                Intent(context, WebAppActivity::class.java)
                    .setData(Uri.Builder().scheme("pilot-webapp").path(guestDir).build())
                    .putExtra(NAME, name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT)
            context.startActivity(intent, LaunchOrigin.options())
        }
    }
}

/** Pads the view by the system bars and the keyboard, so a page sits between the bars and above the keyboard. */
internal fun android.view.View.padForBarsAndKeyboard() =
    setOnApplyWindowInsetsListener { v, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom)
        } else {
            @Suppress("DEPRECATION")
            v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
        }
        insets
    }

/** `pilot.run(command)`, a promise of `{code, out}`, over the bridge's callbacks; `pilot.toast(text)`. */
private const val APP_JS =
    """(()=>{const w={};let n=1;window.pilot={run(c){return new Promise(r=>{const i=n++;w[i]=r;pilotBridge.run(i,String(c))})},
_done(i,code,out){const r=w[i];delete w[i];if(r)r({code,out})},
toast(t){const d=document.createElement("div");d.className="toast";d.textContent=t;document.body.appendChild(d);setTimeout(()=>d.remove(),2500)}}})();"""

/**
 * Phone-app building blocks for agents to build with, after Google's current apps (Material 3 Expressive) in the
 * launcher's colors, the same as widgets' full screens: a large title, rounded tonal cards and lists, pill buttons, a
 * rounded-square + button, a navigation bar with a pill behind the active icon, tabs, switches, fields, chips, a
 * bottom sheet, toasts and an empty state. Colors come from the variables above.
 */
private const val APP_CSS =
    """@font-face{font-family:"Google Sans Flex";src:url(/pilot-sans.ttf);font-weight:100 1000}
:root{--tonal:color-mix(in srgb,var(--accent) 22%,var(--surface));--radius:28px}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;min-height:100%;background:var(--bg);color:var(--fg);font:16px/1.45 "Google Sans Flex",system-ui,sans-serif}
.app-bar{position:sticky;top:0;z-index:5;display:flex;align-items:center;gap:4px;min-height:72px;padding:8px 8px 8px 20px;background:var(--bg);font-size:30px;font-weight:700}
.app-bar .spacer{flex:1}
.app-bar h1{flex:1;margin:0;font-size:30px;font-weight:700;letter-spacing:-.01em;line-height:1.15;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.app-bar>button.icon:first-child{margin-left:-12px}
.content{padding:4px 16px 120px}
.title{font-size:14px;font-weight:600;color:var(--accent);margin:24px 8px 8px}
.card{background:var(--surface);border-radius:var(--radius);padding:20px;margin:12px 0}
.card.tonal{background:var(--tonal)}
.list{background:var(--surface);border-radius:var(--radius);overflow:hidden;margin:12px 0}
.list:empty{display:none}
.list>*{display:flex;align-items:center;gap:16px;min-height:64px;padding:12px 20px;color:inherit;text-decoration:none}
.list>*+*{border-top:1px solid var(--border)}
.list .grow,.grow{flex:1;min-width:0}
.list .value{margin-left:auto;color:var(--muted)}
.muted{color:var(--muted)}.small{font-size:13px}.big{font-size:48px;font-weight:700;line-height:1.05;letter-spacing:-.02em}
button,.button{font:inherit;font-weight:600;min-height:48px;padding:0 24px;border:0;border-radius:24px;background:var(--surface);color:var(--fg)}
button.primary,.button.primary{background:var(--accent);color:var(--on-accent)}
button.tonal{background:var(--tonal);color:var(--fg)}
button.text{background:none;color:var(--accent);padding:0 12px}
button.icon{width:48px;padding:0;border-radius:50%;background:none;font-size:22px;font-weight:400}
button:active{transform:scale(.97)}
.fab{position:fixed;right:20px;bottom:24px;width:64px;height:64px;border-radius:20px;border:0;background:var(--accent);color:var(--on-accent);font-size:30px;line-height:1;display:grid;place-items:center;box-shadow:0 8px 20px rgba(0,0,0,.3);z-index:6;padding:0}
.has-nav .fab{bottom:104px}.has-nav .content{padding-bottom:190px}
.bottom-nav{position:fixed;left:0;right:0;bottom:0;z-index:6;display:flex;height:80px;background:var(--surface)}
.bottom-nav>*{flex:1;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:4px;color:var(--muted);font-size:12px;font-weight:600;background:none;border:0;border-radius:0;min-height:0;padding:0}
.bottom-nav .icon{display:grid;place-items:center;width:64px;height:32px;border-radius:16px;font-size:20px}
.bottom-nav>.active{color:var(--fg)}.bottom-nav>.active .icon{background:var(--tonal)}
input,textarea,select{font:inherit;width:100%;min-height:56px;padding:14px 16px;border-radius:16px;border:1px solid var(--border);background:var(--surface);color:var(--fg)}
input:focus,textarea:focus,select:focus{outline:2px solid var(--accent);border-color:transparent}
label{display:block;margin:12px 8px 6px;color:var(--muted);font-size:13px}
input[type=checkbox],input[type=radio],input[type=range],progress{accent-color:var(--accent)}
input[type=checkbox],input[type=radio]{width:22px;height:22px;min-height:0}
input[type=range]{width:100%;min-height:0;padding:0;border:0;background:none}
input.switch{appearance:none;-webkit-appearance:none;width:52px;height:32px;min-height:0;padding:0;border:2px solid var(--muted);border-radius:16px;background:var(--surface);position:relative;flex:none}
input.switch::after{content:"";position:absolute;top:6px;left:6px;width:16px;height:16px;border-radius:50%;background:var(--muted);transition:all .15s}
input.switch:checked{background:var(--accent);border-color:var(--accent)}
input.switch:checked::after{top:2px;left:22px;width:24px;height:24px;background:var(--on-accent)}
.tabs{display:flex;gap:4px;padding:4px;border-radius:24px;background:var(--surface);margin:12px 0}
.tabs>*{flex:1;min-height:40px;border:0;border-radius:20px;background:none;color:var(--muted);padding:0 12px}
.tabs>.on{background:var(--tonal);color:var(--fg)}
.row{display:flex;align-items:center;gap:8px}.stack>*+*{margin-top:12px}
.chips{display:flex;gap:8px;overflow-x:auto;padding:4px 0}
.chip{flex:none;min-height:36px;padding:0 16px;border-radius:12px;border:1px solid var(--border);background:none;color:var(--fg);display:inline-flex;align-items:center;font-weight:500}
.chip.on{background:var(--tonal);border-color:transparent}
dialog.sheet{position:fixed;inset:auto 0 0 0;margin:0;width:100%;max-width:none;border:0;border-radius:var(--radius) var(--radius) 0 0;background:var(--surface);color:var(--fg);padding:24px 20px 32px}
dialog.sheet::backdrop{background:rgba(0,0,0,.5)}
dialog.sheet h2{margin:0 0 16px;font-size:22px}
.toast{position:fixed;left:16px;right:16px;bottom:96px;z-index:9;padding:14px 18px;border-radius:12px;background:var(--fg);color:var(--bg);font-size:14px;box-shadow:0 6px 16px rgba(0,0,0,.3)}
.empty{text-align:center;color:var(--muted);padding:64px 24px}
.danger{color:var(--red)}.ok{color:var(--green)}"""
