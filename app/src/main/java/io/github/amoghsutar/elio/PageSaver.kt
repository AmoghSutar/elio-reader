package io.github.amoghsutar.elio

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Saves a page by loading it once in a WebView nobody sees and keeping every file it asks for.
 * Opening the copy later replays those files, so fonts, layout and scripts behave as they did online.
 */
class PageSaver(private val context: Context, private val host: FrameLayout, private val copies: File, private val covers: Covers) {

    class Saved(val url: String, val title: String, val width: Int, val cover: Boolean)
    class Problem(message: String) : Exception(message)

    private val main = Handler(Looper.getMainLooper())
    private val background = Executors.newSingleThreadExecutor()
    private var job: Job? = null

    /** [done] is called once, on the main thread. */
    fun save(url: String, width: Int, script: String, progress: (Int) -> Unit, done: (Result<Saved>) -> Unit) {
        check(job == null)
        job = Job(url, width, script, progress) { job = null; done(it) }.also { it.start() }
    }

    fun close() {
        job?.cancel()
        job = null
        background.shutdown()
    }

    private inner class Job(val url: String, val width: Int, val script: String, val progress: (Int) -> Unit,
                            val done: (Result<Saved>) -> Unit) {
        val folder = File(copies, "saving").apply { deleteRecursively(); mkdirs() }
        val files = ConcurrentHashMap<String, SavedFile>()
        val number = AtomicInteger()
        val busy = AtomicInteger()
        val total = AtomicLong()
        @Volatile var lastActivity = 0L
        @Volatile var pageUrl = url
        @Volatile var problem: Problem? = null
        @Volatile var over = false
        var web: WebView? = null
        var started = 0L
        var touring = false
        var loaded = false

        fun start() {
            // Follow redirects first, so relative links inside the page resolve against its real address.
            background.execute {
                val first = runCatching {
                    val agent = android.webkit.WebSettings.getDefaultUserAgent(context)
                    val got = fetch(url, mapOf("User-Agent" to agent, "Accept" to "text/html,application/xhtml+xml,*/*;q=0.8"), page = true)
                        ?: throw Problem(context.getString(R.string.took_too_long))
                    checkPage(got.second)
                    got.first
                }
                main.post {
                    if (over) return@post
                    first.onSuccess { load(it) }.onFailure { finish(Result.failure(it)) }
                }
            }
        }

        fun checkPage(file: SavedFile) {
            if (file.status >= 400) throw Problem(context.getString(R.string.site_said_no, file.status))
            if (file.mime?.contains("html") != true) throw Problem(context.getString(R.string.not_a_page, file.mime))
        }

        @SuppressLint("SetJavaScriptEnabled")
        fun load(address: String) {
            started = SystemClock.uptimeMillis()
            pageUrl = address
            val w = WebView(context)
            web = w
            setUp(w)
            w.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = answer(request)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                    request.url.scheme != "https" && request.url.scheme != "http"
                override fun onPageFinished(view: WebView, url: String) { loaded = true }
            }
            inject(w, script)
            host.addView(w, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            w.loadUrl(address)
            main.postDelayed(::look, 500)
        }

        /** Runs on WebView's own threads. */
        fun answer(request: WebResourceRequest): WebResourceResponse? {
            val address = request.url.toString().substringBefore('#')
            if (over || request.method != "GET" || !address.startsWith("http")) return null
            if (request.requestHeaders.keys.any { it.equals("Range", true) }) return null     // audio and video
            busy.incrementAndGet()
            try {
                val saved = files[address] ?: fetch(address, request.requestHeaders, page = false)?.second
                if (request.isForMainFrame) {
                    pageUrl = address
                    if (saved != null) try { checkPage(saved) } catch (e: Problem) { problem = e }
                }
                return saved?.response(folder)
            } catch (e: Exception) {
                return null       // let the page try by itself
            } finally {
                lastActivity = SystemClock.uptimeMillis()
                busy.decrementAndGet()
            }
        }

        /** Downloads one file and keeps it. Returns the final address and the file. */
        fun fetch(address: String, headers: Map<String, String>, page: Boolean): Pair<String, SavedFile>? {
            var at = address
            repeat(10) {
                val c = URL(at).openConnection() as? HttpURLConnection ?: return null
                try {
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 15_000
                    c.readTimeout = 20_000
                    for ((k, v) in headers) if (k.lowercase() !in SKIP_REQUEST) c.setRequestProperty(k, v)
                    CookieManager.getInstance().getCookie(at)?.let { c.setRequestProperty("Cookie", it) }
                    val status = c.responseCode
                    c.headerFields.filterKeys { it.equals("Set-Cookie", true) }.values.flatten()
                        .forEach { CookieManager.getInstance().setCookie(at, it) }
                    if (status in 300..399) {
                        at = URL(URL(at), c.getHeaderField("Location") ?: return null).toString().substringBefore('#')
                        if (!at.startsWith("http")) return null
                        return@repeat
                    }
                    val type = c.contentType
                    val mime = type?.substringBefore(';')?.trim()?.lowercase()
                    if (mime != null && (mime.startsWith("video/") || mime.startsWith("audio/"))) return null
                    val name = "f${number.incrementAndGet()}"
                    val target = File(folder, name)
                    val body = if (status >= 400) c.errorStream else c.inputStream
                    val whole = target.outputStream().use { out -> body == null || copyLimited(body, out) }
                    if (!whole) { target.delete(); return null }
                    val charset = type?.let { Regex("charset=\"?([^\";]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.trim() }
                    val keep = c.headerFields.filterKeys { it != null && it.lowercase() !in SKIP_RESPONSE }.mapValues { it.value.joinToString(", ") }
                    // The page itself is stored under its final address, everything else under the one that was asked for.
                    val saved = SavedFile(if (page) at else address, name, mime, charset, status, keep)
                    files[saved.url] = saved
                    main.post { if (!over) progress(files.size) }
                    return at to saved
                } finally {
                    c.disconnect()
                }
            }
            return null
        }

        fun copyLimited(from: java.io.InputStream, to: java.io.OutputStream): Boolean {
            val buffer = ByteArray(64 * 1024)
            var size = 0L
            while (true) {
                val n = from.read(buffer)
                if (n < 0) return true
                size += n
                if (over || size > MAX_FILE || total.addAndGet(n.toLong()) > MAX_PAGE) return false
                to.write(buffer, 0, n)
            }
        }

        /** Every half second: start the tour once the page is up, finish once it has gone quiet. */
        fun look() {
            if (over) return
            problem?.let { return finish(Result.failure(it)) }
            val age = SystemClock.uptimeMillis() - started
            val quiet = busy.get() == 0 && SystemClock.uptimeMillis() - lastActivity > 1500
            if (!touring && (loaded && age > 1500 || age > 30_000)) {
                touring = true
                Log.i("ELIO", "save: page is up after $age ms, loaded=$loaded, busy=${busy.get()}")
                web?.evaluateJavascript("window.__elio?.tour()", null)
            }
            if (age > 120_000 && !loaded) return finish(Result.failure(Problem(context.getString(R.string.took_too_long))))
            if (!touring || !quiet && age < 120_000) { main.postDelayed(::look, 500); return }
            web?.evaluateJavascript("[!!window.__elioToured, document.title]") { r ->
                if (over) return@evaluateJavascript
                val state = runCatching { org.json.JSONArray(r) }.getOrNull()
                if (state?.optBoolean(0) == true || age > 120_000) keep(state?.optString(1).orEmpty())
                else main.postDelayed(::look, 500)
            }
        }

        /** The page is complete. Take its cover before letting it go. */
        fun keep(title: String) {
            val w = web ?: return
            Log.i("ELIO", "save complete after ${SystemClock.uptimeMillis() - started} ms, ${files.size} files")
            over = true
            w.evaluateJavascript("scrollTo({ top: 0, behavior: 'instant' })", null)
            Covers.ask(w) { addresses ->
                main.postDelayed({
                    val picture = runCatching { Covers.picture(w) }.getOrNull()
                    if (web != null) store(title, addresses, picture)
                }, 500)
            }
        }

        fun store(title: String, addresses: List<String>, picture: android.graphics.Bitmap?) {
            val address = InkStore.pageKey(pageUrl)
            val saved = files.values.toList()
            stop()
            background.execute {
                val result = runCatching {
                    check(saved.any { it.url == address }) { context.getString(R.string.took_too_long) }
                    OfflineCopy.writeIndex(folder, address, title, width, System.currentTimeMillis(), saved)
                    // Swap in the new copy as a whole. An older copy stays until this one is complete.
                    val target = File(copies, InkStore.nameFor(address))
                    val old = File(copies, "old").apply { deleteRecursively() }
                    if (target.exists()) check(target.renameTo(old)) { "storage" }
                    if (!folder.renameTo(target)) { old.renameTo(target); error("storage") }
                    old.deleteRecursively()
                    val key = InkStore.nameFor(address)
                    Saved(address, title, width, covers.download(key, addresses) || picture != null && covers.write(key, picture))
                }
                main.post { done(result) }
            }
        }

        fun stop() {
            over = true
            web?.let { host.removeView(it); it.destroy() }
            web = null
        }

        fun finish(result: Result<Saved>) {
            Log.i("ELIO", "save stopped: ${result.exceptionOrNull()}")
            stop()
            background.execute { folder.deleteRecursively() }
            done(result)
        }

        fun cancel() = stop()
    }

    companion object {
        const val MAX_FILE = 25L * 1024 * 1024
        const val MAX_PAGE = 200L * 1024 * 1024
        private val SKIP_REQUEST = setOf("accept-encoding", "if-none-match", "if-modified-since", "cookie")
        // The body is stored unpacked, and cookies belong in the cookie store.
        private val SKIP_RESPONSE = setOf("content-encoding", "content-length", "transfer-encoding", "set-cookie", "connection")

        /** Runs elio.js in every page, before the page's own scripts. */
        fun inject(web: WebView, script: String): ScriptHandler? =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
                WebViewCompat.addDocumentStartJavaScript(web, script, setOf("*")) else null

        /** The same settings for reading and saving, so a page asks for the same files both times. */
        @SuppressLint("SetJavaScriptEnabled")
        fun setUp(web: WebView) = web.settings.run {
            javaScriptEnabled = true      // needed for charts and scroll effects
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
        }
    }
}
