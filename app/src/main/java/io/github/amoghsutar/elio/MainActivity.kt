package io.github.amoghsutar.elio

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.ink.authoring.InProgressStrokesView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class MainActivity : ComponentActivity(), InkWebView.Listener {

    private sealed interface Change {
        class Drew(val stroke: InkStroke) : Change
        class Erased(val strokes: List<InkStroke>) : Change
    }

    lateinit var web: InkWebView
        private set
    private lateinit var address: EditText
    private lateinit var store: InkStore
    private val main = Handler(Looper.getMainLooper())
    private val saver = Executors.newSingleThreadExecutor()
    private val undo = ArrayDeque<Change>()
    private val erasing = mutableListOf<InkStroke>()
    private var script: ScriptHandler? = null
    private var locatePending = false

    /** Null while no page is open, or while its ink file cannot be read. Then nothing is ever saved. */
    var document: InkDocument? = null
        private set
    private var key: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always light, so the clock and battery icons must be dark.
        val bars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContentView(R.layout.main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        store = InkStore(File(filesDir, "ink"))
        address = findViewById(R.id.address)
        setUpPage()
        setUpTools()
        onBackPressedDispatcher.addCallback(this) { if (web.canGoBack()) web.goBack() else finish() }

        val start = addressFrom(intent) ?: getPreferences(MODE_PRIVATE).getString(LAST, null) ?: FIRST_PAGE
        // Wait for the first layout: the page width is needed before loading.
        web.post { open(start) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        addressFrom(intent)?.let(::open)
    }

    override fun onDestroy() {
        web.destroy()
        saver.shutdown()
        super.onDestroy()
    }

    private fun addressFrom(intent: Intent): String? =
        intent.getStringExtra(Intent.EXTRA_TEXT)?.let(InkStore::toAddress)

    // ---- the page ----

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUpPage() {
        val wetInk = InProgressStrokesView(this)
        web = InkWebView(this, wetInk)
        web.listener = this
        web.settings.apply {
            javaScriptEnabled = true      // needed for charts and scroll effects
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
        }
        // The page can only say "my layout changed". It gets no access to ink or files.
        web.addJavascriptInterface(object {
            @JavascriptInterface
            fun layoutChanged() { main.post { locateInk() } }
        }, "ElioApp")
        web.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = showInkFor(url)
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = showInkFor(url)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.scheme != "https" && request.url.scheme != "http"
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) toast(getString(R.string.load_failed, error.description))
            }
        }
        findViewById<FrameLayout>(R.id.page).apply {
            addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(wetInk, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
    }

    fun open(url: String) {
        val viewWidth = (web.width / resources.displayMetrics.density).roundToInt()
        // A page keeps the width it was first opened with, even after the screen is turned.
        val width = runCatching { store.load(InkStore.pageKey(url)) }.getOrNull()?.layoutWidth ?: viewWidth
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            val source = assets.open("elio.js").bufferedReader().use { it.readText() }
                .replace("__WIDTH__", width.toString())
                .replace("__SCALE__", String.format(Locale.ROOT, "%.4f", viewWidth.toFloat() / width))
            script?.remove()
            script = WebViewCompat.addDocumentStartJavaScript(web, source, setOf("*"))
        }
        layoutWidth = width
        web.loadUrl(url)
    }

    private var layoutWidth = 0

    private fun showInkFor(url: String) {
        if (!url.startsWith("http")) return
        address.setText(url)
        val newKey = InkStore.pageKey(url)
        if (newKey == key) return
        key = newKey
        undo.clear()
        erasing.clear()
        getPreferences(MODE_PRIVATE).edit().putString(LAST, url).apply()
        document = try {
            store.load(newKey) ?: InkDocument(newKey, layoutWidth)
        } catch (e: Exception) {
            toast(getString(R.string.ink_unreadable))
            null
        }
        // Not drawn until the page says where each paragraph is.
        document?.strokes?.forEach { it.hidden = it.anchor != null }
        refresh()
        locateInk()
    }

    // ---- ink ----

    override fun onStrokeDrawn(stroke: InkStroke) {
        val doc = document ?: return toast(getString(R.string.ink_unreadable))
        doc.strokes += stroke
        undo.addLast(Change.Drew(stroke))
        refresh()
        save()
        val first = stroke.points.first()
        val js = String.format(Locale.ROOT, "window.__elio ? __elio.find(%f, %f) : null", first.x, first.y)
        web.evaluateJavascript(js) { result ->
            val a = JSONTokener(result).nextValue() as? JSONObject ?: return@evaluateJavascript
            stroke.anchor = Anchor(a.getString("text"), a.getInt("n"), a.getDouble("x").toFloat(), a.getDouble("y").toFloat())
            if (document === doc) save()
        }
    }

    override fun onErase(pageX: Float, pageY: Float, radius: Float) {
        val doc = document ?: return
        val hit = doc.strokes.filter { it.touches(pageX, pageY, radius) }
        if (hit.isEmpty()) return
        doc.strokes.removeAll(hit.toSet())
        erasing += hit
        refresh()
    }

    override fun onEraseEnd() {
        if (erasing.isEmpty()) return
        undo.addLast(Change.Erased(erasing.toList()))
        erasing.clear()
        save()
    }

    private fun undoLast() {
        val doc = document ?: return
        when (val change = undo.removeLastOrNull() ?: return) {
            is Change.Drew -> doc.strokes.remove(change.stroke)
            is Change.Erased -> doc.strokes += change.strokes
        }
        refresh()
        locateInk()
        save()
    }

    private fun refresh() { web.strokes = document?.strokes?.toList().orEmpty() }

    /** Asks the page where the anchored paragraphs are now, and moves the ink with them. */
    private fun locateInk() {
        val doc = document ?: return
        val anchored = doc.strokes.filter { it.anchor != null }
        if (anchored.isEmpty() || locatePending) return
        locatePending = true
        val wanted = JSONArray()
        anchored.forEach { wanted.put(JSONObject().put("text", it.anchor!!.text).put("n", it.anchor!!.occurrence)) }
        web.evaluateJavascript("window.__elio && document.body ? __elio.locate($wanted) : null") { result ->
            locatePending = false
            if (document !== doc) return@evaluateJavascript locateInk()
            val places = JSONTokener(result).nextValue() as? JSONArray ?: return@evaluateJavascript
            anchored.forEachIndexed { i, stroke ->
                val anchor = stroke.anchor!!
                when (val place = places.get(i)) {
                    is JSONArray -> {
                        stroke.dx = place.getDouble(0).toFloat() - anchor.x
                        stroke.dy = place.getDouble(1).toFloat() - anchor.y
                        stroke.hidden = false
                    }
                    "hidden" -> stroke.hidden = true      // inside a closed section
                    else -> stroke.hidden = false         // text changed: show it where it was drawn
                }
            }
            web.invalidate()
        }
    }

    private fun save() {
        val doc = document ?: return
        val json = doc.toJson()
        saver.execute {
            try {
                store.save(doc.url, json)
            } catch (e: Exception) {
                main.post { toast(getString(R.string.save_failed, e.message)) }
            }
        }
    }

    // ---- toolbar ----

    private fun setUpTools() {
        val tools = mapOf(R.id.pen to Tool.PEN, R.id.eraser to Tool.ERASER, R.id.hand to Tool.HAND)
        val colours = mapOf(R.id.black to 0xFF1A1A1A.toInt(), R.id.blue to 0xFF1F4FD8.toInt(), R.id.red to 0xFFD0281E.toInt())

        fun show() {
            tools.forEach { (id, tool) -> findViewById<View>(id).isSelected = web.tool == tool }
            colours.forEach { (id, c) -> findViewById<View>(id).isSelected = web.tool == Tool.PEN && web.penColor == c }
        }
        tools.forEach { (id, tool) -> findViewById<View>(id).setOnClickListener { web.tool = tool; show() } }
        colours.forEach { (id, c) ->
            findViewById<ImageButton>(id).apply {
                setColorFilter(c)
                setOnClickListener { web.penColor = c; web.tool = Tool.PEN; show() }
            }
        }
        web.penColor = colours.getValue(R.id.blue)
        show()

        findViewById<View>(R.id.undo).setOnClickListener { undoLast() }
        findViewById<View>(R.id.open).setOnClickListener { openTyped() }
        address.setOnEditorActionListener { _, _, _ -> openTyped(); true }
    }

    private fun openTyped() {
        val url = InkStore.toAddress(address.text.toString()) ?: return toast(getString(R.string.bad_address))
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
        address.clearFocus()
        open(url)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        const val FIRST_PAGE = "https://ai-2027.com/"
        private const val LAST = "last_page"
    }
}
