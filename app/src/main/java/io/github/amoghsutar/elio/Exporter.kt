package io.github.amoghsutar.elio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Handler
import android.os.Looper
import android.print.PagePrinter
import android.print.PrintAttributes
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.Locale
import kotlin.math.ceil

/**
 * Makes a PDF of the open page with everything written on it.
 *
 * A PDF keeps its own pages. A web page or book becomes long pages as wide as it was read, cut only between lines,
 * so nothing is laid out again and the ink stays exact.
 */
class Exporter(private val context: Context, private val host: FrameLayout, private val folder: File) {

    class Protected : Exception()

    private class Sheet(val top: Float, val width: Float, val height: Float)

    private val main = Handler(Looper.getMainLooper())

    /** [pdf] is the original file, or null for a web page or book. Main thread only. */
    fun run(web: InkWebView, pdf: File?, title: String, done: (Result<File>) -> Unit) {
        folder.deleteRecursively()
        folder.mkdirs()
        if (pdf != null) {
            web.evaluateJavascript("[innerWidth, ...[...document.querySelectorAll('.page')].map(p => [p.offsetTop, p.offsetHeight])]") { r ->
                runCatching {
                    val a = JSONArray(r)
                    val width = a.getDouble(0).toFloat()
                    check(a.length() > 1) { "the pages are not there yet" }
                    val sheets = List(a.length() - 1) { i -> a.getJSONArray(i + 1).let { Sheet(it.getDouble(0).toFloat(), width, it.getDouble(1).toFloat()) } }
                    pdf.copyTo(File(folder, "base0.pdf"), overwrite = true)
                    finish(web, sheets, 1, title, done)
                }.onFailure { done(Result.failure(it)) }
            }
            return
        }
        fun end(result: Result<File>) {
            web.evaluateJavascript("window.__elio?.paper.end()", null)
            done(result)
        }
        web.evaluateJavascript("window.__elio ? __elio.paper.start($LONGEST) : null") { r ->
            val o = runCatching { JSONTokener(r).nextValue() as JSONObject }.getOrNull() ?: return@evaluateJavascript end(Result.failure(Exception("the page is not ready")))
            val width = o.getDouble("width").toFloat()
            val cuts = o.getJSONArray("cuts").let { a -> List(a.length()) { a.getDouble(it).toFloat() } }
            val sheets = cuts.zipWithNext().map { (a, b) -> Sheet(a, width, b - a) }
            // The page reports its new layout, and the ink moves with it. Then the pages are taken one by one.
            main.postDelayed({ print(web, sheets, 0) { problem -> if (problem != null) end(Result.failure(Exception(problem))) else {
                web.evaluateJavascript("__elio.paper.slice(0, ${sheets[0].height})") { main.postDelayed({ finish(web, sheets, sheets.size, title, ::end) }, 700) }
            } } }, 900)
        }
    }

    private fun print(web: WebView, sheets: List<Sheet>, n: Int, done: (String?) -> Unit) {
        if (n == sheets.size) return done(null)
        val s = sheets[n]
        web.evaluateJavascript(String.format(Locale.ROOT, "__elio.paper.slice(%f, %f)", s.top, s.height)) {
            main.postDelayed({
                fun mils(px: Float) = ceil(px * 1000 / 96).toInt()
                val paper = PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize("ELIO", "ELIO", mils(s.width), mils(s.height)))
                    .setResolution(PrintAttributes.Resolution("ELIO", "ELIO", 300, 300)).setMinMargins(PrintAttributes.Margins.NO_MARGINS).setColorMode(PrintAttributes.COLOR_MODE_COLOR).build()
                PagePrinter.print(web.createPrintDocumentAdapter("ELIO"), paper, File(folder, "base$n.pdf")) { problem -> main.post { if (problem != null) done(problem) else print(web, sheets, n + 1, done) } }
            }, 250)
        }
    }

    private fun finish(web: InkWebView, sheets: List<Sheet>, bases: Int, title: String, done: (Result<File>) -> Unit) = runCatching {
        val marks = web.marks.filter { !it.hidden }
        val under = PdfDocument()
        val over = PdfDocument()
        val pages = JSONArray()
        var overlays = 0
        for (s in sheets) {
            val here = marks.filter { m -> web.boxOf(m).let { it.bottom > s.top && it.top < s.top + s.height } }
            val page = JSONObject().put("width", s.width.toDouble()).put("height", s.height.toDouble())
            if (here.isNotEmpty()) {
                page.put("overlay", overlays++)
                for ((file, marker) in listOf(under to true, over to false)) {
                    val p = file.startPage(PdfDocument.PageInfo.Builder(ceil(s.width).toInt(), ceil(s.height).toInt(), overlays).create())
                    p.canvas.translate(0f, -s.top)
                    here.forEach { if (marker == (it is InkStroke && it.highlighter)) draw(p.canvas, web, it) }
                    file.finishPage(p)
                }
                page.put("width", ceil(s.width).toInt()).put("height", ceil(s.height).toInt())
                page.put("comments", JSONArray().also { a -> here.filterIsInstance<Note>().filter { it.comment }.forEach { c ->
                    a.put(JSONObject().put("x", c.nowX(c.x).toDouble()).put("y", (c.nowY(c.y) - s.top).toDouble()).put("text", c.text)) } })
            }
            pages.put(page)
        }
        if (overlays > 0) {
            File(folder, "under.pdf").outputStream().use(under::writeTo)
            File(folder, "over.pdf").outputStream().use(over::writeTo)
        }
        under.close(); over.close()
        File(folder, "job.json").writeText(JSONObject().put("bases", bases).put("pages", pages).put("title", title).toString())
        join(done)
    }.onFailure { done(Result.failure(it)) }

    private fun draw(canvas: Canvas, web: InkWebView, mark: Mark) {
        canvas.save()
        if (mark is InkStroke) {
            canvas.translate(mark.nowX(0f), mark.nowY(0f))
            canvas.scale(mark.k, mark.k)
            canvas.drawPath(web.outline(mark), Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = mark.color
                // Said twice, here and in export.js: PDF readers differ in which of the two they follow.
                if (mark.highlighter) blendMode = android.graphics.BlendMode.MULTIPLY
            })
        } else if (mark is Note && !mark.comment) {      // a comment becomes a real PDF comment
            canvas.translate(mark.nowX(mark.x), mark.nowY(mark.y))
            web.layout(mark).draw(canvas)
        }
        canvas.restore()
    }

    /** The last step runs in a page of its own, with nothing on it but the files from [folder]. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun join(done: (Result<File>) -> Unit) {
        val result = File(folder, "result.pdf")
        val out = result.outputStream().buffered()
        val w = WebView(context)
        var over = false
        fun end(r: Result<File>) = main.post {
            if (over) return@post
            over = true
            runCatching { out.close() }
            host.removeView(w)
            main.postDelayed({ w.destroy() }, 500)      // not while a frame may still be drawing it
            done(r)
        }
        w.settings.javaScriptEnabled = true
        w.settings.allowFileAccess = false
        w.addJavascriptInterface(object {
            @JavascriptInterface fun part(text: String) = out.write(Base64.decode(text, Base64.DEFAULT))
            @JavascriptInterface fun done() { end(Result.success(result)) }
            @JavascriptInterface fun failed(why: String) { end(Result.failure(if (why == "protected") Protected() else Exception(why))) }
        }, "ElioExport")
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                val name = request.url.path.orEmpty().trimStart('/')
                fun give(mime: String, body: java.io.InputStream) = WebResourceResponse(mime, null, 200, "OK", emptyMap(), body)
                return runCatching {
                    when {
                        name.isEmpty() -> give("text/html", context.assets.open("pdf/export.html"))
                        name == "export.js" || name == "pdf-lib.mjs" -> give("text/javascript", context.assets.open("pdf/$name"))
                        Regex("job\\.json|base\\d+\\.pdf|under\\.pdf|over\\.pdf").matches(name) -> give("application/octet-stream", File(folder, name).inputStream())
                        else -> null
                    }
                }.getOrNull() ?: WebResourceResponse("text/plain", null, 404, "Not found", emptyMap(), "".byteInputStream())
            }
        }
        host.addView(w, FrameLayout.LayoutParams(1, 1))
        w.loadUrl("https://export.${Docs.HOST}/")
        main.postDelayed({ end(Result.failure(Exception("it took too long"))) }, 180_000)
    }

    companion object {
        /** PDF pages cannot be longer than 14,400 points, which is 19,200 page units. */
        private const val LONGEST = 19_000
    }
}
